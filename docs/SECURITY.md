# Security

How Dialink protects patient data, how to rotate keys, and what to do in an incident. Decisions and open items are in [OPEN_QUESTIONS.md](OPEN_QUESTIONS.md); database controls in [DATABASE.md](DATABASE.md); environments and secrets in [DEPLOYMENT.md](DEPLOYMENT.md).

**Reporting a vulnerability:** email `<security contact — to be set>` (see *Contacts* below). Do not open a public issue.

## Threat model

### What we protect

| Asset | Where | Protection |
| :--- | :--- | :--- |
| Health information (PHI): date of birth, address, emergency contact, appointment reasons | `patient_profiles`, `appointments.reason` | AES-256-GCM at the application layer, per-value nonce, key version byte; ciphertext in the database and in backups |
| Who sees whom: appointments, provider–patient relationships | `appointments`, `appointment_audit_log` | Service-layer ownership checks, PostgreSQL row-level security, 404 for other people's records |
| Credentials: passwords, MFA secrets, recovery codes, emailed links | `users`, `mfa_*`, `account_tokens`, `email_outbox` | Argon2id passwords; MFA secrets encrypted like PHI; recovery codes, refresh tokens, invite, email-link and MFA challenge tokens stored only as SHA-256; queued email bodies (which hold links) encrypted like PHI and deleted a day after sending |
| Sessions | access and refresh tokens | 15-minute JWTs checked against the account on every request; rotating 14-day refresh tokens with reuse detection |
| Keys | `JWT_SECRET`, `PHI_ENCRYPTION_KEY`, database passwords | Environment variables in Vercel and GitHub environment secrets (limited to the deploy branch); never in the repo, logs or chat |
| The audit trail | `appointment_audit_log`, `account_status_audit_log` | Append-only: the app role can only insert and read, and a trigger blocks changes for everyone |

### Who might attack, and how we respond

| Threat | Example | Controls |
| :--- | :--- | :--- |
| Password guessing and credential stuffing | Bots trying leaked passwords | Rate limits (5 sign-ins per minute per account, 20 per IP), identical errors and timing for unknown email and wrong password, MFA required for providers and admins |
| Stolen session | Token taken from a device or browser | Short access tokens; web refresh token in an `HttpOnly; Secure; SameSite=Strict` cookie; reuse of a rotated refresh token ends every session; sign out everywhere, MFA reset and every password change or reset end access tokens at once (token version) |
| Account takeover through Google sign-in | A forged or replayed ID token, a token issued to another app, an unverified Google address | The token's signature (Google's keys), issuer, audience (our client IDs only) and expiry are checked; an address is trusted only if Google has verified it; accounts are linked by Google's stable subject id, not the email; providers and admins cannot use Google |
| Account takeover through password reset | Guessing reset links, discovering accounts | Reset links are 256-bit, single use, valid 30 minutes and stored only as hashes; `forgot-password` always answers `202`; rate limits per IP and per address; every password change is announced by email |
| Patient reading another patient's data (IDOR) | Changing an id in the URL | Ownership in the service layer and RLS in the database; unknown and other people's ids give the same 404 |
| A provider exceeding their role | Reading patients they don't treat | Providers see only their own appointments, and a patient's profile only while they have an active appointment (service layer and RLS) |
| Compromised or malicious admin | Bulk export, quiet edits | MFA required; admins cannot reset their own MFA; audit log of every appointment change with user, request id and IP; append-only audit table |
| Suspended or departed staff | Keeps using a session | Admins suspend or deactivate the account: its sessions end at once (every request re-checks status and role), its upcoming appointments are cancelled, and the change is recorded in the append-only `account_status_audit_log` |
| Database leak or backup theft | Dump of the database | PHI and MFA secrets are ciphertext; secrets are hashes; the key is not in the database |
| SQL injection, mass assignment | Crafted input | JPA with bound parameters only; DTOs with Bean Validation; unknown JSON fields rejected |
| Browser attacks on the web apps | XSS, clickjacking, CSRF | API responses carry a deny-all CSP, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy: no-referrer`; refresh cookie only honoured with the `X-Dialink-Client: web` header; CORS allow-list of exact origins |
| Information leaks | Stack traces, PHI in logs or email | RFC 7807 errors without internals; logs carry only request id, trace id and user id; PHI-bearing objects mask `toString`; emails never contain health information (no reason, no specialty, nothing from the patient profile) |
| Fake or hijacked signups | Registering with someone else's address | Patients confirm their address by an emailed single-use link before they can book; links expire (48 hours) and only the newest works |
| Double booking and replayed requests | Two patients, one slot; retried POSTs | Database exclusion constraints; `Idempotency-Key` with keyed request hashes |
| Supply chain | Vulnerable dependency or base image | Trivy scans the repo and the built image, Semgrep SAST and secret detection on every pipeline; Dependabot alerts between pipelines; distroless non-root runtime image |
| Traffic floods (DDoS) | Overwhelming the app | Absorbed at Vercel's edge; app-level rate limits on the costly auth endpoints |

### Trust boundaries

- **Internet → Vercel edge:** TLS terminates at Vercel, which redirects plain HTTP to HTTPS and sends HSTS; the app also sends HSTS on HTTPS requests. The app never serves PHI over plain HTTP.
- **Vercel → app container:** the app trusts `X-Forwarded-*` from Vercel only in the `dev` and `prod` profiles (client IP for audit and rate limits).
- **App → Neon:** TLS (`sslmode=require`), as the least-privileged `dialink_app` role. It is not the owner, not a superuser and cannot bypass RLS. Migrations run from CI as the owner, never from the app.
- **Third parties receiving data:** none in production yet. Email goes to Amazon SES once `EMAIL_PROVIDER=smtp` is set, and receives only names, addresses, times and links, never health information. SES and tracing export each need a BAA before production (OPEN_QUESTIONS #6, #8, #22, #31). `EMAIL_PROVIDER=log` writes links to the log, so the app refuses it in prod.

### Known gaps (see OPEN_QUESTIONS)

- Keys come from environment variables, not a key management service (#4). PHI key rotation is built, but a person starts it (see *Key rotation*).
- Retention periods and the erasure process await legal advice for Nigeria (#5).
- No BAAs yet, so production must not hold real patient data (#6, #8).
- Patients sign in with a password or with Google (#37); MFA is required only for providers and admins (#16). Google sign-in is refused for providers and admins.

## Key rotation

Rotate on a schedule (suggested yearly) and immediately if a key may have leaked. Use `scripts/setup-environment.sh` or the Vercel and GitHub settings; never paste a key into chat, an issue or a commit. Generate values on a trusted machine.

### `JWT_SECRET` (signs access tokens)

Impact: every access token becomes invalid at once; apps get a new one with their refresh token (refresh tokens are not JWTs and keep working), so nobody has to sign in again.

1. `openssl rand -base64 64`
2. Set it as `JWT_SECRET` in the Vercel project (Production environment of that project).
3. Redeploy: re-run the `deploy` job of the latest pipeline on that environment's branch (`dev` or `main`).
4. Check: `/actuator/health` is `UP`, and a sign-in and an authenticated request work.

To also end every refresh token (for example after a breach), additionally run, as the schema owner:
`UPDATE refresh_tokens SET revoked = true WHERE NOT revoked; UPDATE users SET token_version = token_version + 1;`

### `PHI_ENCRYPTION_KEY` (encrypts PHI and MFA secrets)

**Do not simply replace this key: existing ciphertext would become unreadable.** Every stored value starts with the version of the key that wrote it. During a rotation the app reads with the old and new keys and writes only with the new one, and a background job moves every value to the new key (OPEN_QUESTIONS #4). Three environment variables control it:

| Variable | Meaning |
| :--- | :--- |
| `PHI_ENCRYPTION_KEY` | The current key: every new value is written with it. |
| `PHI_ENCRYPTION_KEY_VERSION` | Its version number, 1 to 255 (default 1). Each number is used once, ever. |
| `PHI_PREVIOUS_KEYS` | Retired keys, read only: `version:key`, comma-separated, for example `1:<old key>`. Empty between rotations. |

Steps, in the environment's Vercel project:

1. Generate the new key on a trusted machine (`openssl rand -base64 32`) and save it in the password manager next to the current one.
2. Set all three variables before redeploying. With the current key at version 1:
   - `PHI_PREVIOUS_KEYS` = `1:` followed by the current value of `PHI_ENCRYPTION_KEY`
   - `PHI_ENCRYPTION_KEY` = the new key
   - `PHI_ENCRYPTION_KEY_VERSION` = `2`
3. Redeploy: re-run the `deploy` job. From now on, new writes use version 2 and both versions can be read.
4. Wait for the job. It runs one minute after the app starts, then every 10 minutes while the app is running. Vercel stops an idle app, so open `/actuator/health` now and then until the job is done. Each run writes a line to the Vercel runtime logs:
   `PHI re-encryption: 120 values moved to key version 2, 0 left on retired keys, 0 failed`
5. When a run reports **0 left and 0 failed**, delete `PHI_PREVIOUS_KEYS` and redeploy. Keep the old key in the password manager until every database backup taken before the rotation has expired, because those backups still hold values written with it.

If a run reports failures, the log names the table, column and row id of each value it could not read. **Do not remove the old key** until those are explained. The values are skipped, and the old key is still needed to read them.

If the current key may have leaked: treat it as an incident and rotate at once. Backups taken earlier can still be read with the leaked key.

**Losing this key makes all PHI unrecoverable.** Keep the production key in the password manager with a second, offline copy.

### Database passwords

- **App role (`dialink_app`):** set a new password in the Neon console (or as the owner: `ALTER ROLE dialink_app PASSWORD '…'` in the Neon SQL editor), update `DB_PASSWORD` in Vercel (`scripts/setup-environment.sh` or the dashboard), redeploy. Requests fail until the deploy finishes; do it at a quiet time.
- **Owner (`neondb_owner`):** reset in the Neon console and update the `FLYWAY_PASSWORD` secret in that GitHub environment. The app is unaffected.

### Vercel and GitHub tokens

Revoke and recreate `VERCEL_TOKEN` in Vercel, then update the `VERCEL_TOKEN` secret in each GitHub environment. Personal access tokens of team members are revoked in their own settings.

## Incident response

Use this when patient data, credentials or keys may be exposed, or the service is being abused.

### Contacts

| Role | Name | How to reach |
| :--- | :--- | :--- |
| Incident lead (project owner) | `<to be set>` | `<phone / email>` |
| Engineering on call | `<to be set>` | `<phone / email>` |
| Data protection officer / legal counsel (Nigeria) | `<to be set>` | `<phone / email>` |
| Neon support | — | Neon console → Support |
| Vercel support | — | Vercel dashboard → Help |

### Steps

1. **Contain** (minutes):
   - One account compromised: an admin resets their MFA (`POST /api/v1/users/{id}/mfa/reset`), which also ends all their sessions; or suspend the account (`users.status = 'SUSPENDED'`), which cuts off their tokens on the next request.
   - Many sessions or the signing key at risk: rotate `JWT_SECRET` and run the "end every refresh token" SQL above.
   - A key or password leaked: rotate it (above).
   - Abuse from specific IPs: block them in the Vercel firewall.
2. **Preserve evidence:** export the relevant `appointment_audit_log` rows and Vercel runtime logs (they carry request id, trace id and user id) before they age out. Do not delete data.
3. **Assess:** what data, how many people, since when. Logs never contain PHI, so assess from the audit log and database.
4. **Notify:** if personal data was breached, the Nigeria Data Protection Act 2023 requires notifying the Nigeria Data Protection Commission promptly (within 72 hours of becoming aware) and, where the risk to people is high, the people affected. Confirm the exact duties with counsel. If US patients are ever served, HIPAA breach notification rules also apply.
5. **Recover and learn:** fix the cause, confirm with the smoke test (`scripts/smoke-dev.py` on dev), and write a short blameless review: timeline, cause, what changed.

## Spec 11 checklist

| Item | Status | Where |
| :--- | :--- | :--- |
| TLS in front of the app, HSTS, no plaintext HTTP in production | Done | Vercel edge TLS and HTTP→HTTPS redirect; HSTS from Vercel and the app (`SecurityConfig`) |
| `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer` | Done | `SecurityConfig`, tested in `HardeningTest` |
| CORS explicit allow-list, no wildcard | Done | `CORS_ALLOWED_ORIGINS`; a wildcard stops startup (`CorsProperties`) |
| Rate limits on login, signup and refresh, 429 with `Retry-After` | Done | `RateLimiter` (also accept-invite and MFA), `RateLimitTest` |
| Swagger UI and `/v3/api-docs` off or protected in production | Done | Off in the `prod` profile (`ProdEnvironmentTest`) |
| Actuator: only health and info public; metrics protected | Done | Metrics admin-only; nothing else exposed (`HardeningTest`) |
| Structured logs with request id and user id, no PHI or secrets | Done | ECS JSON logs with `requestId`, `userId`, `traceId`; masked `toString` on PHI and secret DTOs |
| OpenTelemetry tracing, sampling from the environment | Done | `TRACING_SAMPLING_PROBABILITY`; export off until a service is chosen (#31) |
| CI: build, tests, dependency scanning, image scanning on every pull request | Done | GitHub Actions: tests, Trivy repo and image scans (dependencies via the image), Semgrep, secret detection (#10) |
| Minimal base image, non-root user, read-only filesystem where possible | Done | Distroless Java 21, uid 65532, no shell; the app writes nothing to disk beyond the JVM's temp files; Vercel manages the filesystem |
| `docs/SECURITY.md`: threat model, key rotation, incident contacts | Done | This file; contacts to be filled in |
