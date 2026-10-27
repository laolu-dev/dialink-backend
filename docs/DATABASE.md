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

- **dev and prod:** the GitLab `migrate_*` jobs run the Flyway CLI as the owner role (`FLYWAY_USER`), with `FLYWAY_PLACEHOLDERS_APP_DB_ROLE` naming the app role. In-app Flyway is disabled in these profiles, and the deployed app only knows the app role (`DB_USERNAME`). See [DEPLOYMENT.md](DEPLOYMENT.md).
- **local:** the app runs Flyway on startup. To mirror production locally, set `SPRING_FLYWAY_USER` and `SPRING_FLYWAY_PASSWORD` to an owner role. If they are unset, Flyway runs as `DB_USERNAME`, and V3 skips the grants because owner and app are the same role.

V3 fails the migration if the app role does not exist or is a superuser.

### Adding tables

`V3` only covers the tables that exist when it runs. Every later migration that creates a table must also grant the app role the narrowest privileges it needs, using the `${app_db_role}` placeholder.

## Migrations

- Location: `src/main/resources/db/migration`, named `V<n>__<description>.sql`.
- Applied automatically at startup. Hibernate runs with `ddl-auto=validate` and never changes the schema.
- `flyway clean` is disabled in every profile.
- Never edit a migration that has been applied anywhere. Add a new version instead.

## Row-level security

Spec section 7 suggests RLS on `appointments` and `patient_profiles` as defense in depth. Those tables get their first endpoints in Phases 5 and 6, so RLS is added there, with the per-request user id set through `SET LOCAL` at the start of each transaction. Until then, ownership checks in the service layer are the primary control (see `UserService`, covered by `AuthorizationMatrixTest`).
