# Database Operations

## Roles

Production uses two PostgreSQL roles. Neither is a superuser.

| Role | Used by | Owns schema | Privileges |
| :--- | :--- | :--- | :--- |
| `dialink_owner` (example name) | Flyway migrations only | yes | DDL on `public` |
| `dialink_app` (example name) | the running application | no | Granted by `V3__app_role_grants.sql` (below) |

Grants applied to the app role:

| Tables | Privileges | Why |
| :--- | :--- | :--- |
| `users`, `patient_profiles`, `provider_profiles`, `appointments` | `SELECT, INSERT, UPDATE` | Soft delete only. The app cannot hard delete. |
| `provider_schedules`, `refresh_tokens`, `idempotency_keys` | `SELECT, INSERT, UPDATE, DELETE` | Operational data the app prunes |
| `appointment_audit_log` | `SELECT, INSERT` | Append-only. A trigger also blocks `UPDATE`, `DELETE` and `TRUNCATE` for every role, including the owner. |

Because the app role does not own `appointment_audit_log`, it cannot drop or disable the append-only triggers.

### Provisioning (run once as an administrator)

```sql
CREATE ROLE dialink_owner LOGIN PASSWORD '<from secret store>' NOSUPERUSER NOCREATEROLE;
CREATE ROLE dialink_app   LOGIN PASSWORD '<from secret store>' NOSUPERUSER NOCREATEROLE NOCREATEDB NOBYPASSRLS;
CREATE DATABASE dialink OWNER dialink_owner;
\c dialink
CREATE EXTENSION IF NOT EXISTS btree_gist;   -- needs superuser or a trusted-extension setup
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
ALTER SCHEMA public OWNER TO dialink_owner;
```

### Who runs migrations

- **dev and prod:** the CI `deploy` job runs the Flyway CLI as the owner role (`FLYWAY_USER`), with `FLYWAY_PLACEHOLDERS_APP_DB_ROLE` naming the app role. In-app Flyway is disabled in these profiles, and the deployed app only knows the app role (`DB_USERNAME`). See [DEPLOYMENT.md](DEPLOYMENT.md).
- **local:** the app runs Flyway on startup. To mirror production locally, set `SPRING_FLYWAY_USER` and `SPRING_FLYWAY_PASSWORD` to an owner role. If they are unset, Flyway runs as `DB_USERNAME`, and V3 skips the grants because owner and app are the same role.

V3 fails the migration if the app role does not exist or is a superuser.

### Adding tables

`V3` only covers the tables that exist when it runs. Every later migration that creates a table must also grant the app role the narrowest privileges it needs, using the `${app_db_role}` placeholder.

## Migrations

- Location: `src/main/resources/db/migration`, named `V<n>__<description>.sql`.
- On dev and prod, CI applies new migrations to the database before each deploy, and the app does not migrate at startup ([DEPLOYMENT.md](DEPLOYMENT.md)). Tests and local runs apply them at startup. Hibernate runs with `ddl-auto=validate` and never changes the schema.
- `flyway clean` is disabled in every profile.
- Never edit a migration that has been applied anywhere. Add a new version instead.

## Field-level encryption

`patient_profiles.date_of_birth`, `address_encrypted`, `emergency_contact` and `appointments.reason` are encrypted by the application before they reach the database (spec 5.3):

- AES-256-GCM with a random 96-bit nonce per value, key from `PHI_ENCRYPTION_KEY`.
- Stored as `key version (1 byte) || nonce (12) || ciphertext || tag (16)`. Equal values encrypt differently, so they cannot be matched or searched in SQL.
- JPA converters in `com.tmdc.dialink.crypto` do the work; entities never see bytes. Keys come from the `KeyProvider` interface, so a KMS can replace the environment variable later.
- The same encryption protects `mfa_credentials.secret` (authenticator secrets of providers and admins) and `email_outbox.body` (queued emails, which can hold a single-use link). MFA recovery codes, challenge tokens and email-link tokens (`account_tokens`) are stored only as SHA-256 hashes.
- **Losing `PHI_ENCRYPTION_KEY` makes these columns unrecoverable**, and a database backup is useless without it. Changing the key in an environment without re-encrypting breaks every existing profile read.
- **Key rotation:** the old key goes into `PHI_PREVIOUS_KEYS` (read only) and `PhiReencryption` rewrites every value with the new key in batches. It runs every 10 minutes while a key is retired. The steps are in [SECURITY.md](SECURITY.md#phi_encryption_key-encrypts-phi-and-mfa-secrets). To see how many values each key version holds, run as the owner, for example: `SELECT get_byte(reason, 0) AS key_version, count(*) FROM appointments WHERE reason IS NOT NULL GROUP BY 1;`

## Row-level security

Spec section 7 suggests RLS on `appointments` and `patient_profiles` as defense in depth. Service-layer ownership checks remain the primary control; RLS catches a check that is missing or wrong.

- **`patient_profiles` (V5, V8):** a row is visible and writable only when `dialink.user_id` is its patient, or `dialink.role` is `ADMIN`. A `PROVIDER` may also read (not write) it while the patient has an appointment with them that is neither cancelled nor deleted.
- **`appointments` (V8):** visible and updatable by its patient, its provider (through `provider_profiles.user_id`) and admins. Inserts only by the patient themselves or an admin. Constraints ignore RLS, so the double-booking exclusion constraint still sees appointments the caller cannot.
- **How the caller is set:** `RowSecurityTransactionManager` replaces Boot's transaction manager. At the start of every transaction it runs `set_config('dialink.user_id', ?, true)` and `set_config('dialink.role', ?, true)` from the validated access token. `true` makes them transaction-local (the same as `SET LOCAL`), so they end with the transaction and never reach the next user of a pooled connection, which is also what Neon's transaction-mode pooler requires.
- **No token, no rows:** outside a request (startup, the admin bootstrap) both settings are empty and the policy hides every row.
- **`SYSTEM` (V13):** the PHI re-encryption job sets `dialink.role = 'SYSTEM'` for its own transactions only. V13's policies let that role read and update both tables, and the `updated_at` trigger leaves the timestamp unchanged for its writes, because re-encrypting is not an edit. No access token can carry `SYSTEM`: roles come from `users.role`, which allows only `PATIENT`, `PROVIDER` and `ADMIN`.
- Only the app role is subject to RLS. The schema owner bypasses it, which is why the integration tests check the policies over a separate connection as `dialink_app` (`RowSecurityTest`, `AppointmentRowSecurityTest`).
- **`provider_busy_ranges(provider, from, to)` (V9):** the free-slots endpoint must know which of a provider's slots are taken, but RLS hides other patients' appointments from a patient. This `SECURITY DEFINER` function runs as the schema owner and returns only the start and end times of active appointments (never patient, reason or id), for at most 32 days per call. Only the app role may execute it.
- **Overlaps:** two exclusion constraints, `no_provider_overlap` (V2) and `no_patient_overlap` (V9), stop a provider or a patient from holding overlapping active appointments.
- `appointment_audit_log` and `account_status_audit_log` (V16) have no RLS: the app can only insert and read them (grants), only admins read them, through `GET /api/v1/appointments/{id}/audit` and `GET /api/v1/users/{id}/status-history` (checked in the service layer), and a trigger blocks changes for everyone.
