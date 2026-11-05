# Dialink Backend 💻

## Project Overview

Welcome to the backend repository for Dialink. This application provides the APIs and business logic that power the Dialink mobile healthcare booking experience. It is built with Spring Boot to provide a secure, scalable, and production-ready backend for user authentication, appointment management, and healthcare booking workflows.

### Key Features

- RESTful API for user registration and account management
- Secure authentication and authorization using JWT
- Appointment booking and lifecycle management for patients and healthcare providers
- Email verification, password reset, and email notifications and reminders for appointments
- Provider search by specialty and name
- Admin account management: invites, suspension and deactivation, with audit trails
- Database persistence for user and appointment records
- Validation and business logic for healthcare appointment data
- API documentation through Swagger/OpenAPI

### Technologies Used

| Component | Technology | Version |
| :--- | :--- | :--- |
| Framework | Spring Boot | 4.1.1 |
| Language | Java | 21 |
| Database | PostgreSQL | 18 |
| Build Tool | Maven (via `./mvnw`) | 3.10.0 |
| Testing | JUnit 5, Mockito, Testcontainers | Testcontainers 2.0.5 |

---

## Getting Started (Local Setup)

Follow these steps to get a local copy of the project up and running for development and testing.

### Prerequisites

You will need the following software installed on your machine:

- JDK 21 or newer
- Maven 3.10.0 (or use the bundled `./mvnw` wrapper)
- IntelliJ IDEA, VS Code with Java extensions, or another Java IDE
- A running PostgreSQL instance

### Installation and Run

1. Clone the repository:

   ```bash
   git clone <repository-url>
   cd dialink-backend
   ```

2. Configure the database:

   Ensure your PostgreSQL instance is running and update the values in `src/main/resources/application.properties` or `application.yml`:

   ```properties
   spring.datasource.url=jdbc:postgresql://localhost:5432/dialink
   spring.datasource.username=postgres
   spring.datasource.password=your-password
   spring.jpa.hibernate.ddl-auto=update
   ```

3. Build the project:

   ```bash
   mvn clean install
   ```

4. Run the application:

   ```bash
   mvn spring-boot:run
   ```

   Alternatively, run the packaged JAR:

   ```bash
   java -jar target/dialink-backend-0.0.1-SNAPSHOT.jar
   ```

The application will start on port `8080` by default unless configured otherwise.

---

## Configuration ⚙️

All secrets and connection details are read from environment variables only. Nothing sensitive is stored in `application.yml`, and the app refuses to start if a required variable is missing.

| Environment Variable | Required | Description |
| :--- | :--- | :--- |
| `DB_URL` | yes | JDBC URL, e.g. `jdbc:postgresql://localhost:5432/dialink` |
| `DB_USERNAME` | yes | Database user (must not be a superuser in production) |
| `DB_PASSWORD` | yes | Database password |
| `JWT_SECRET` | yes | Key used to sign access tokens (generate with `openssl rand -base64 64`) |
| `PHI_ENCRYPTION_KEY` | yes | Base64-encoded 32-byte AES key for PHI field encryption (`openssl rand -base64 32`) |
| `PHI_ENCRYPTION_KEY_VERSION` / `PHI_PREVIOUS_KEYS` | rotation only | Version number of `PHI_ENCRYPTION_KEY` (default 1), and retired keys still needed for reading (`1:<key>`). Only set during a key rotation (see `docs/SECURITY.md`) |
| `SPRING_FLYWAY_USER` / `SPRING_FLYWAY_PASSWORD` | local only | Optional schema-owner credentials for in-app migrations on a laptop. In dev and prod, CI runs migrations and the app never holds owner credentials (see `docs/DEPLOYMENT.md`) |
| `WEB_BASE_URL` | no | The admin/provider web app's address, e.g. `https://admin.example.com`. Invite links point at `<WEB_BASE_URL>/accept-invite`. If unset, the admin receives the bare invite token instead of a link |
| `CORS_ALLOWED_ORIGINS` | no | Comma-separated browser origins of the admin/provider web apps, e.g. `https://admin.example.com`. Exact `https://` origins only (plain `http` only for `localhost`); a wildcard or path stops startup. Empty (default): no cross-origin access. Not needed when the web app proxies `/api/*` on its own domain |
| `TRACING_EXPORT_ENABLED` | no | `true` sends traces to `TRACING_OTLP_ENDPOINT`. Default `false`: spans are still created, so logs carry `traceId`/`spanId`, but nothing leaves the app. Sending traces to a service is a third party receiving data (`docs/OPEN_QUESTIONS.md` #31) |
| `TRACING_OTLP_ENDPOINT` | with export | Full OTLP/HTTP traces URL of the tracing service, e.g. `https://otlp.example.com/v1/traces`. Auth headers go in secret env vars `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_HEADERS_<NAME>` (e.g. `..._AUTHORIZATION`) |
| `TRACING_SAMPLING_PROBABILITY` | no | Share of requests traced, `0.0` to `1.0`, default `0.1` |
| `EMAIL_PROVIDER` | no | How email is sent (`docs/OPEN_QUESTIONS.md` #22). `none` (default): nothing is sent, and invite links are returned to the admin. `log`: each email, links included, is written to the app log instead of sent; for local and dev only (the app refuses to start with it in prod). `smtp`: sent through Amazon SES's SMTP interface (see `docs/DEPLOYMENT.md`) |
| `EMAIL_FROM` | with `smtp` | Sender, e.g. `Dialink <no-reply@dialink.example>`; the domain must be verified in SES |
| `SMTP_HOST` / `SMTP_PORT` / `SMTP_USERNAME` / `SMTP_PASSWORD` | with `smtp` | SES SMTP endpoint (`email-smtp.<region>.amazonaws.com`), port `587` (STARTTLS is required), and the SMTP credentials of an IAM user that may only send email |
| `GOOGLE_CLIENT_IDS` | no | The Google OAuth **Web** and **iOS** client IDs, comma-separated (Android tokens carry the Web client ID). Unset turns Google sign-in off (`docs/DEPLOYMENT.md`) |
| `PATIENT_LINK_BASE_URL` | no | Where patients' email links open, e.g. the mobile app's universal-link domain `https://app.example.com`. Verification links point at `<PATIENT_LINK_BASE_URL>/verify-email#token=…`. Defaults to `WEB_BASE_URL`; with neither, the email holds a code to type into the app |
| `PORT` / `SERVER_PORT` | no | HTTP port, default `8080` (`PORT` is what Vercel sets) |
| `SPRING_PROFILES_ACTIVE` | yes | Exactly one of `local`, `dev`, `prod`; the app refuses to start otherwise |

### Profiles and environments

| Profile | Where | Notes |
| :--- | :--- | :--- |
| `local` | Developer laptop | Plain-text logs with request ID, debug logging, Swagger UI on |
| `dev` | Deployed testers' environment (`dev` branch) | JSON logs, Swagger UI on, own database and secrets, synthetic data only |
| `prod` | Production (`main` branch) | JSON logs, API docs disabled |
| `test` | Automated tests | Testcontainers database, secrets generated per run |

Changes flow `feat/*` → `dev` → `main`. See [docs/ENVIRONMENTS.md](docs/ENVIRONMENTS.md) for the promotion process and why dev and prod never share databases or secrets.

To run locally:

```bash
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

### Database migrations

The schema is managed only by Flyway (`src/main/resources/db/migration`). Hibernate validates against it and never alters it. Migrations run automatically on startup.

- `V1__core_schema.sql`: users, patient and provider profiles, schedules, refresh tokens, idempotency keys
- `V2__appointments_constraints.sql`: appointments with a database-level no-double-booking exclusion constraint, and the append-only audit log
- `V3__app_role_grants.sql`: least-privilege grants for the application role

To create a fresh local database:

```bash
createdb dialink
```

Then start the app. Migrations apply on boot. Role setup, grants and rules for adding migrations are in [docs/DATABASE.md](docs/DATABASE.md).

### Errors and request IDs

Every error response is RFC 7807 `application/problem+json` with a `requestId` field. Send `X-Request-Id` to correlate a request; one is generated if absent and is always echoed back in the response header. Log lines carry the `requestId` and, for signed-in requests, the caller's `userId` (never names, emails or health data).

### Rate limits

The public auth endpoints are limited per minute, counted in the database so the limit holds across every running instance. Over the limit the API returns `429` (`urn:dialink:problem:rate-limited`) with a `Retry-After` header in seconds.

| Endpoint | Limit per minute |
| :--- | :--- |
| `POST /auth/login` | 5 per account (whatever the IP) and 20 per IP |
| `POST /auth/signup` | 5 per IP |
| `POST /auth/google` | 20 per IP (shared with login) |
| `POST /auth/refresh` | 30 per IP |
| `POST /auth/accept-invite` | 10 per IP |
| `POST /auth/verify-email` | 10 per IP |
| `POST /auth/verify-email/resend` | 3 per account |
| `POST /auth/forgot-password` | 5 per IP, and 3 per email address |
| `POST /auth/reset-password` | 10 per IP |
| `POST /auth/change-password` | 5 per account |

Per-IP limits are higher than the per-account one because mobile carriers share one IP between many users. Values are `dialink.rate-limits.*` (`RateLimitProperties`).

### Health and metrics

`GET /actuator/health` (with `/liveness` and `/readiness`) and `GET /actuator/info` are public and return no details. `GET /actuator/metrics` requires an admin access token. No other actuator endpoint is exposed.

### Tracing

Every request gets a W3C trace (`traceparent` headers are honoured and propagated), and log lines carry `traceId` and `spanId`. Span names use route templates (`/api/v1/appointments/{id}`), never bodies. Export over OTLP is off until a tracing service is chosen; turning it on is configuration only (`TRACING_*` variables above). Metrics and logs are never pushed over OTLP.

Threat model, key rotation and incident response: [docs/SECURITY.md](docs/SECURITY.md).

### Security headers

Every response carries `Content-Security-Policy` (nothing may load or frame an API response), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` and `Referrer-Policy: no-referrer`, plus `Strict-Transport-Security` (one year, subdomains) on HTTPS. TLS ends at Vercel's edge, which redirects plain HTTP to HTTPS, so the app never serves PHI over plain HTTP.

---

## API Documentation and Endpoints 📑

The application exposes a RESTful API for the mobile client. Swagger/OpenAPI documentation is available once the app is running. Building the patient app? Start with [docs/MOBILE_CLIENT.md](docs/MOBILE_CLIENT.md): the endpoints it uses, error handling, token storage, email links and Google sign-in setup.

| Method | Endpoint | Who may call it | Status |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/signup` | public (always creates a patient) | live |
| `POST` | `/api/v1/auth/login` | public | live |
| `POST` | `/api/v1/auth/refresh` | public (refresh token) | live |
| `POST` | `/api/v1/auth/logout` | public (refresh token) | live |
| `POST` | `/api/v1/auth/logout-all` | any signed-in user | live |
| `POST` | `/api/v1/auth/accept-invite` | public (invite token) | live |
| `POST` | `/api/v1/auth/google` | public (Google ID token): patients sign in or sign up with Google | live |
| `DELETE` | `/api/v1/auth/google` | any signed-in user: unlinks Google (refused without a password) | live |
| `POST` | `/api/v1/auth/verify-email` | public (token from the signup email): confirms the address | live |
| `POST` | `/api/v1/auth/verify-email/resend` | any signed-in user whose address is not confirmed | live |
| `POST` | `/api/v1/auth/forgot-password` | public: emails a reset link (always `202`) | live |
| `POST` | `/api/v1/auth/reset-password` | public (token from the reset email) | live |
| `POST` | `/api/v1/auth/change-password` | any signed-in user, with the current password | live |
| `POST` | `/api/v1/auth/mfa/enroll` | public (MFA token from login): start authenticator setup | live |
| `POST` | `/api/v1/auth/mfa/confirm` | public (MFA token): finish setup and sign in | live |
| `POST` | `/api/v1/auth/mfa/verify` | public (MFA token): authenticator or recovery code, sign in | live |
| `POST` | `/api/v1/auth/mfa/recovery-codes` | signed-in provider or admin, with a current code | live |
| `GET` | `/api/v1/users` | admin | live |
| `GET` | `/api/v1/users/{id}` | yourself; admin: anyone | live |
| `PATCH` | `/api/v1/users/{id}` | yourself (name, phone); admin: anyone | live |
| `POST` | `/api/v1/users` | admin: invites an account of any role (the only way to create providers and admins) | live |
| `POST` | `/api/v1/users/{id}/mfa/reset` | admin, for another provider or admin (lost phone) | live |
| `POST` | `/api/v1/users/{id}/invite` | admin: new invite link for an account that has not accepted yet | live |
| `POST` | `/api/v1/users/{id}/suspend` | admin, for anyone but themselves | live |
| `POST` | `/api/v1/users/{id}/reactivate` | admin: a suspended account becomes active again | live |
| `POST` | `/api/v1/users/{id}/deactivate` | admin: closes an account for good (or withdraws an invite) | live |
| `GET` | `/api/v1/users/{id}/status-history` | admin: who changed the account's status, and when | live |
| `GET` | `/api/v1/users/{id}/patient-profile` | the patient themselves, a provider they have an appointment with (not cancelled), admin | live |
| `PUT` | `/api/v1/users/{id}/patient-profile` | the patient themselves, admin (201 on creation, then 200) | live |
| `GET` | `/api/v1/providers` | any signed-in user (bookable providers only); optional `specialty` and `name` filters | live |
| `GET` | `/api/v1/providers/specialties` | any signed-in user: the specialties of bookable providers | live |
| `GET` | `/api/v1/providers/{id}` | any signed-in user; license and NPI shown to admin and the provider only | live |
| `POST` | `/api/v1/providers` | admin (attaches a profile to a PROVIDER account) | live |
| `PUT` | `/api/v1/providers/{id}` | admin | live |
| `GET` | `/api/v1/providers/{id}/schedules` | any signed-in user | live |
| `GET` | `/api/v1/providers/{id}/availability` | any signed-in user: free slots (`from`, `to` dates, at most 31 days) | live |
| `POST` | `/api/v1/providers/{id}/schedules` | that provider, admin | live |
| `PUT` | `/api/v1/providers/{id}/schedules/{scheduleId}` | that provider, admin | live |
| `DELETE` | `/api/v1/providers/{id}/schedules/{scheduleId}` | that provider, admin | live |
| `POST` | `/api/v1/appointments` | patient (as themselves), admin (for a named patient); accepts `Idempotency-Key` | live |
| `GET` | `/api/v1/appointments` | admin | live |
| `GET` | `/api/v1/appointments/user/{userId}` | yourself (a patient's bookings, or a provider's appointments); admin: anyone | live |
| `GET` | `/api/v1/appointments/{id}` | its patient, its provider, admin | live |
| `GET` | `/api/v1/appointments/{id}/audit` | admin: every status change, with who, when, request id and IP | live |
| `PATCH` | `/api/v1/appointments/{id}/confirm` | its provider, admin | live |
| `PATCH` | `/api/v1/appointments/{id}/cancel` | its patient, its provider, admin | live |
| `PATCH` | `/api/v1/appointments/{id}/complete` | its provider, admin (once started) | live |
| `PATCH` | `/api/v1/appointments/{id}/no-show` | its provider, admin (once started) | live |
| `PATCH` | `/api/v1/appointments/{id}/reschedule` | its patient, admin (before it starts) | live |
| `DELETE` | `/api/v1/appointments/{id}` | its patient while still `REQUESTED`; admin (soft delete) | live |

A resource that belongs to someone else returns **404**, exactly like one that does not exist, so ids cannot be probed. The exception is a provider's schedule: providers are publicly listed, so changing someone else's schedule is a plain **403**.

Patient date of birth, address and emergency contact are encrypted in the database (see [docs/DATABASE.md](docs/DATABASE.md)). Schedule windows are weekly local times in the provider's `timeZone` (an IANA id such as `Africa/Lagos`); overlapping windows on the same day are rejected with 409. List endpoints take `page` and `size` (maximum 100) and return `{ items, page, size, totalElements }`.

### Appointments

- **Booking:** `POST /api/v1/appointments` with `{ "providerId", "startTime", "reason"? }` (admins add `"patientId"`). `startTime` is ISO-8601 with an offset and must be a slot on the provider's schedule: inside a window for that weekday, in the provider's `timeZone`, on the grid (window start plus whole slots). The end time is the start plus the window's `slotMinutes`. The reason is encrypted at rest. Errors: `422` for a start in the past (`start-in-past`), off the schedule (`outside-schedule`) or an unknown provider; `409 slot-unavailable` if the slot is taken.
- **Limits:** a slot must start at least **2 hours** and at most **90 days** ahead (`422 too-soon`, `too-far-ahead`). A patient may hold **5** upcoming appointments (requested or confirmed), at most **2** with one provider (`409 booking-limit`, `provider-booking-limit`); admins booking for a patient are exempt from these two counts. A patient can never hold two overlapping appointments, even with different providers (`409 patient-overlap`, enforced by the database).
- **Finding a provider:** `GET /api/v1/providers?specialty=cardio&name=okafor` filters bookable providers; each filter matches anywhere in the specialty or the full name, ignoring case (`%` and `_` are taken literally). `GET /api/v1/providers/specialties` lists the specialties for a filter menu.
- **Free slots:** `GET /api/v1/providers/{id}/availability?from=2026-11-02&to=2026-11-08` lists the slots that can be booked right now (paginated, earliest first). Dates are in the provider's time zone and default to today; taken slots are left out without saying who holds them.
- **Rescheduling:** `PATCH /api/v1/appointments/{id}/reschedule` with `{ "startTime" }` moves the appointment to another free slot with the same provider, before it starts. The old appointment is cancelled and a new `REQUESTED` one (with `rescheduledFrom` set) is booked in one step: if the new slot is taken or any rule refuses it, nothing changes. Returns `201` with the new appointment; the provider confirms the new time. To change provider, cancel and book again.
- **No double booking:** a database exclusion constraint lets only one active (`REQUESTED` or `CONFIRMED`) appointment hold a provider's time. Twenty simultaneous bookings of one slot produce one `201` and nineteen `409`s (`AppointmentConcurrencyTest`, run 20 times per build).
- **Retries:** send `Idempotency-Key: <uuid>` on `POST /api/v1/appointments`. Repeating the same request with the same key within 24 hours returns the original appointment with `201` and `Idempotent-Replayed: true` instead of booking twice. The same key with a different request is `422 idempotency-key-reused`. A request that failed stores nothing, so it can simply be retried.
- **Lifecycle:** `REQUESTED → CONFIRMED → COMPLETED`, `REQUESTED → CANCELLED`, `CONFIRMED → CANCELLED`, `CONFIRMED → NO_SHOW`. Anything else is `409 invalid-transition`. Completed and no-show need the start time to have passed. `DELETE` hides the appointment and cancels it if still active; patients may only delete a `REQUESTED` one (cancel a confirmed one instead).
- **Notifications (email):** the provider is told of a new request or a moved one; the patient is told when it is confirmed, and when an admin books or moves it for them; a cancellation (or a delete of an active appointment) is told to whoever did not do it. Each confirmed patient gets a reminder **24 hours** before the start (once; confirming inside those 24 hours counts as the reminder). Emails carry names and the time in the provider's time zone only, never the reason or the specialty.
- **Audit:** every status change, and every delete, writes a row to `appointment_audit_log` (old and new status, who, when, request id, client IP) in the same transaction. The table is append-only in the database. Admins read it with `GET /api/v1/appointments/{id}/audit`.
- Lists are newest start time first and leave out deleted appointments.

### Authentication

1. `POST /api/v1/auth/signup` with `{ "email", "password", "firstName", "lastName", "phone"? }` creates a **patient** account. Passwords must be 12 to 128 characters. Provider and admin accounts are created by an admin, never through signup (see *Invitations* below).
   - Signup emails a link to confirm the address (`<PATIENT_LINK_BASE_URL>/verify-email#token=…`, single use, valid **48 hours**). The app reads the token from the fragment and calls `POST /api/v1/auth/verify-email` with `{ "token" }`.
   - Until then the patient can sign in and browse, but booking returns `403 email-not-verified`. `GET /api/v1/users/{id}` shows `emailVerified`. `POST /api/v1/auth/verify-email/resend` sends a new link and cancels the old one. Admins may book for a patient whose address is not confirmed yet.
2. `POST /api/v1/auth/login` returns:
   - `accessToken`: a JWT valid for 15 minutes. Send it as `Authorization: Bearer <token>`.
   - `refreshToken`: an opaque token valid for 14 days.
3. `POST /api/v1/auth/refresh` with `{ "refreshToken" }` returns a **new** pair, and the old refresh token stops working. Presenting an already-rotated refresh token is treated as theft and signs the user out everywhere. A token that was ended by signing out, a password change or an MFA reset is simply refused.
4. `POST /api/v1/auth/logout` with `{ "refreshToken" }` ends that session. `POST /api/v1/auth/logout-all` (authenticated) ends every session.
5. **Forgotten password:** `POST /api/v1/auth/forgot-password` with `{ "email" }` always answers `202`, so it never reveals whether an account exists. An active account gets a link (`<PATIENT_LINK_BASE_URL or WEB_BASE_URL>/reset-password#token=…`, single use, valid **30 minutes**, only the newest works). `POST /api/v1/auth/reset-password` with `{ "token", "password" }` sets the new password, confirms the address and ends every session. Providers and admins still enter their authenticator code at the next sign-in.
6. **Changing the password:** `POST /api/v1/auth/change-password` (authenticated) with `{ "currentPassword", "newPassword" }` ends every session, including this one, and returns a new token pair for this device (web clients get the cookie). A wrong current password is `400 wrong-password`.
7. Both send a "your password was changed" email.
8. **Google sign-in (patients only):** the app signs in with Google on the device and sends `POST /api/v1/auth/google` with `{ "idToken" }`. The response is the same token pair as `login`: `201` when a new patient account was created, `200` otherwise.
   - A Google account used before always opens the same Dialink account, even if its email changes.
   - Otherwise Google must have verified the address (`401 google-email-not-verified` if not). An existing patient with that address is linked and their address counts as confirmed; a new address gets a patient account with a confirmed address and **no password** (`forgot-password` sets one). Names come from Google.
   - **Unlinking:** `DELETE /api/v1/auth/google` (signed in) removes the link and emails a notice. It is refused with `409 password-required` while the account has no password, so nobody locks themselves out; `409 google-not-linked` if there is nothing to unlink. `GET /api/v1/users/{id}` shows `passwordSet` and `googleLinked`.
   - Providers and admins get `403 google-sign-in-patients-only`: they sign in with a password and their authenticator. A suspended or deactivated account gets `401`. An account already linked to a different Google account gets `409 google-account-conflict`.

**MFA for providers and admins (required).** For them, `login` returns no tokens but `{ "mfaRequired": "ENROLL" | "VERIFY", "mfaToken", "expiresIn" }` (10 minutes):

- `ENROLL` (first sign-in): `POST /auth/mfa/enroll` with `{ "mfaToken" }` returns `secret` and `otpauthUri` (show it as a QR code for an authenticator app). `POST /auth/mfa/confirm` with `{ "mfaToken", "code" }` signs in and returns 10 `recoveryCodes`, shown once.
- `VERIFY`: `POST /auth/mfa/verify` with `{ "mfaToken", "code" }`, or `{ "mfaToken", "recoveryCode" }` if the phone is lost (each recovery code works once).
- Codes are 6-digit TOTP (30 s). Each code works once; 5 wrong codes end the step (sign in again). Web clients send `X-Dialink-Client: web` on `confirm`/`verify` to get the refresh cookie.
- Lost phone and no recovery codes: another admin calls `POST /api/v1/users/{id}/mfa/reset`; the person sets up a new authenticator at the next sign-in. Admins cannot reset their own.
- Until the web app exists, set up your own account's MFA on dev with `/usr/bin/python3 scripts/mfa-setup.py` (shows the setup key and recovery codes in your terminal only).

Patients sign in with a password or with Google (see step 8 above), without an authenticator.

Access tokens are also checked against the account on every request: suspending, deleting or changing the role of an account, signing out everywhere, or resetting someone's MFA stops their access tokens immediately, not when they expire.

Failed logins always return the same `401`, whether the email is unknown, the password is wrong, or the account is suspended or has not accepted its invite. Tokens from one environment are rejected by the others.

### Invitations (providers and admins)

1. An admin calls `POST /api/v1/users` with `{ "email", "firstName", "lastName", "role", "phone"? }`. There is no password: the account is `INVITED` and cannot sign in.
2. With `EMAIL_PROVIDER=smtp` the link (`<WEB_BASE_URL>/accept-invite#token=…`, valid for **72 hours**, **single use**) is emailed and the response says `invite.emailed: true`. Otherwise the response contains `invite.acceptUrl` and the admin sends it to the person themselves. `POST /api/v1/users/{id}/invite` issues a new link and cancels the old one.
3. The web app's accept-invite page reads the token from the URL fragment and calls `POST /api/v1/auth/accept-invite` with `{ "token", "password" }`. The account becomes active and the person signs in normally. The admin never knows the password.

### Suspending and closing accounts

- `POST /api/v1/users/{id}/suspend` (ACTIVE → SUSPENDED) is temporary; `POST /api/v1/users/{id}/reactivate` undoes it. `POST /api/v1/users/{id}/deactivate` (from ACTIVE, SUSPENDED or INVITED) is final, for someone who has left or an invite that will not be accepted. Anything else is `409 invalid-status-change`.
- Suspending or deactivating ends every session at once and cancels the account's upcoming appointments (as patient or as provider), each with an audit row by the admin; the other side is emailed. Appointments already under way are left for the provider to close. A suspended or deactivated provider leaves the directory. The response says how many appointments were cancelled.
- Reactivating does not bring cancelled appointments back. A deactivated account and its history are kept, and its email address stays taken.
- Admins cannot change their own status. Every change is written to the append-only `account_status_audit_log` (`GET /api/v1/users/{id}/status-history`).

### Web clients (admin and provider apps)

Browser clients send the header `X-Dialink-Client: web` on `login`, `refresh` and `logout`. The refresh token is then **not** in the response body: it is set as a cookie (`dialink_refresh`, `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth`) that page scripts cannot read, so an XSS bug cannot steal it. Keep the access token in memory only (not `localStorage`), and call `refresh` with the header and no body to get a new one. The mobile app keeps using the JSON body and is unaffected.

The cookie only works when the web app and the API are on the **same site**: either under one registrable domain (`admin.example.com` and `api.example.com`), or with the web app proxying `/api/*` to the backend (a Vercel rewrite). Two separate `*.vercel.app` hostnames are different sites, and browsers will not send the cookie between them.

### Accessing API Documentation

- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

---

## Testing 🧪

The project includes unit and integration tests for service and controller logic.

### Running Tests

Tests run against a real PostgreSQL 18 container via Testcontainers, so Docker must be running. The build requires JDK 21 (enforced).

```bash
./mvnw test
```

### Smoke-testing a deployed environment

`scripts/smoke-dev.py` checks a running API end to end over HTTP: invites, MFA, email confirmation, passwords (forgot, a bad reset link, change), Google sign-in and unlinking, provider setup and search, booking, retries, limits, free slots, rescheduling, the appointment lifecycle and its audit trail, patient profiles, who can see what, and suspending and reactivating an account. Run it after a deploy:

```bash
/usr/bin/python3 scripts/smoke-dev.py
```

It asks for an admin email, password and current authenticator code in the terminal (the admin must have run `scripts/mfa-setup.py` once); the password is not shown and nothing secret is printed, so the output can be shared. It enrols the synthetic providers it creates in MFA itself. Use `--base-url http://localhost:8080` for a local run. It only runs against dev or localhost, creates new synthetic `smoke-…@example.com` accounts each time and deactivates them at the end (they stay in the database, as accounts are soft-deleted only), and signs out only the sessions it opened. A reset link only reaches an inbox (on dev, the log), so a full password reset is not checked; change-password is. Python standard library only; on macOS use `/usr/bin/python3` if another Python reports certificate errors.

---

## Deployment 🚀

The backend is deployed to Vercel as a container by GitHub Actions:

- Pull requests run the tests and security scans.
- Merging into `dev` migrates the dev database and deploys the testers' environment.
- Merging into `main` does the same for production.

See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) for the pipeline and one-time setup, and [docs/ENVIRONMENTS.md](docs/ENVIRONMENTS.md) for the promotion flow.

To build and run the production image locally:

```bash
docker build -f Dockerfile.vercel -t dialink .
```

---

## Contributing

Please read `CONTRIBUTING.md` for details on the contribution workflow and pull request process.

## License

This project is licensed under the MIT License. See the `LICENSE.md` file for details.

## Contact

- Team Name: Dialink
- Project Link: <repository-url>
