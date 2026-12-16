# Open Questions

Decisions that need human input (spec section 12) or that deviate from the spec. Each entry records the temporary assumption in effect. Work that is decided but not done yet is under [Open tasks](#open-tasks) at the end.

| # | Question | Status | Temporary assumption / decision |
| :--- | :--- | :--- | :--- |
| 1 | Spring Boot version: spec fixes 3.2.x. | **Decided** (2026-10-17, project owner) | Spring Boot 4.1.x (Framework 7, Security 7, Hibernate 7, Jackson 3). Both 3.2 and 3.5 are out of OSS support (3.5's last OSS release was 3.5.16, June 2026), and a CRITICAL Spring Framework CVE (CVE-2026-47884) is fixed only in 7.0.9. Spec section 2 should be amended to "4.1.x". |
| 2 | Maven version: wrapper shipped 3.9.11, spec says 3.9.6. | **Decided** (2026-10-17, project owner) | Use the latest stable Maven, 3.10.0 (Maven 4 is still RC). Wrapper pinned to 3.10.0; enforcer requires `[3.10.0,4)`. Spring Boot 3.5 needs Maven 3.6.3+. |
| 3 | Testcontainers version. | Decided | 2.0.5, now managed by the Spring Boot 4.1 BOM (no override). |
| 4 | Where encryption keys live in production (KMS, Vault, ...). | Open | `PHI_ENCRYPTION_KEY` and `JWT_SECRET` from environment variables. PHI encryption goes through the `KeyProvider` interface (`EnvironmentKeyProvider`, key version 1), so a KMS-backed provider can replace it without touching entities. Every stored value starts with its key version byte. **Rotation built** (2026-10-30, project owner): `PHI_ENCRYPTION_KEY_VERSION` numbers the current key and `PHI_PREVIOUS_KEYS` holds retired keys for reading; `PhiReencryption` moves values to the current key, running as an RLS `SYSTEM` role (V13). Procedure in `SECURITY.md`. Still open: whether production keys move to a KMS. |
| 5 | Retention periods and right-to-erasure process. | Open (legal input needed; project owner: follow the legal requirements, Nigeria first) | Launch country: Nigeria, so the Nigeria Data Protection Act 2023 applies, plus any rules on keeping medical records. A lawyer must confirm: how long appointment records, patient profiles and the audit log must be kept; what an erasure request may remove and what must be kept. Until then: soft delete only, nothing purged. Once confirmed, build configurable retention periods, a purge/anonymise job, and an erasure request flow that keeps legally required records. |
| 6 | Cloud BAA. | Open | None assumed. No third-party service receives user data. |
| 7 | Hosting and deployment targets for dev and prod. | **Decided** (2026-10-17, project owner) | Vercel, as containers (`Dockerfile.vercel`), one Vercel project per environment, deployed by CI. CI moved from GitLab to GitHub Actions on 2026-10-30 (project owner), after GitLab's free compute minutes ran out. |
| 8 | BAA with Vercel (Pro click-through or Enterprise) before prod handles PHI. Spec section 12 requires a human to sign or assume a BAA. | Open | No BAA assumed. Prod must not receive real PHI until one is in place. |
| 9 | PostgreSQL provider for dev and prod (must support `btree_gist`; prod provider must sign a BAA). | **Decided** (2026-10-27, project owner) | Neon, one project per environment (`docs/DEPLOYMENT.md`). Prod waits for the Scale plan with HIPAA and an accepted BAA (#6). |
| 10 | Dependency scanning: spec names OWASP Dependency-Check or Dependabot. | Decided | Trivy scans the built image (OS packages and every bundled jar) and the repo (secrets, Dockerfile misconfiguration) on every pipeline. Since the move to GitHub, Dependabot alerts are also on (2026-10-30, project owner): they flag vulnerable Maven dependencies between pipeline runs. Dependabot pull requests are not enabled. |
| 11 | JVM cold start on Vercel after idle scale-down. | **Decided** (2026-10-28, project owner): faster startup, then make Vercel wait | Measured: about 24 s to start on Vercel, and some requests during startup get a 500 because Vercel has no readiness setting for containers. Step 1 (done): a class-data-sharing archive built into the image (about 28 % faster locally). Step 2, if 500s remain: an in-image gate that holds connections until the app is ready. **Step 2 not needed for now** (measured on dev 2026-10-31, with step 1 deployed): 7 cold starts of 17 to 23 s and 17 requests from outside, none answered with a 5xx; Vercel held each request until the app was listening. Concurrent requests to an idle app each started their own instance (6 at once), and an idle instance stopped about 35 s after its last request. Re-check if 500s show up in the logs. Keeping the app warm with a ping stays the fallback for prod, where a 20 s first request is too slow. It is also what keeps appointment reminders and email retries on time, since those jobs run only while an instance is up (2026-10-31). |
| 12 | Boot 4.1.1 manages Tomcat 11.0.24, Jackson 3.1.5 and Jackson 2.21.5, which have known HIGH/CRITICAL CVEs. | Decided | Overridden to Tomcat 11.0.26, Jackson 3.1.7 and Jackson 2 BOM 2.21.7 in `pom.xml`. Remove the overrides once a Boot release manages fixed versions. |
| 13 | PostgreSQL version: spec fixes 16. | **Decided** (2026-10-27, project owner) | PostgreSQL 18 (community support until about Nov 2030; 16 ends Nov 2028). Neon cannot change a project's major version in place, so choosing it while the databases are empty avoids a later migration of live PHI. Spec section 2 should be amended to "PostgreSQL 18". |
| 14 | How admins hand initial passwords to new providers/admins. | **Decided** (2026-10-27, project owner) | Invites: the admin creates an `INVITED` account with no password; the person sets their own through a single-use link valid 72 hours (`InviteService`). Until email is set up (#22) the admin passes the link on. |
| 15 | Access tokens after suspension or role change. | **Decided** (2026-10-28, project owner): option c | Every request checks the account behind the token (one primary-key read): it must exist, be ACTIVE and have the role the token claims, and the token's version (`tv` claim) must match `users.token_version`. Signing out everywhere, an MFA reset or a detected stolen refresh token increments the version, so earlier access tokens stop working at once. |
| 16 | MFA for PROVIDER and ADMIN (spec 6). | **Decided** (2026-10-28, project owner): required | TOTP authenticator apps (not SMS), required for every provider and admin; enrolment is forced at the next sign-in and V11 ended their existing sessions once. 10 single-use recovery codes (80 bits, stored hashed); secret encrypted like PHI; codes cannot be replayed; 5 wrong codes end a sign-in step; admins reset others' MFA, never their own. Patients: password, or Google sign-in (#37); no MFA. |
| 17 | Row-level security on `appointments` and `patient_profiles` (spec 7). | Decided | Both tables (V5, V8); caller set per transaction by `RowSecurityTransactionManager` (see `DATABASE.md`). Service-layer checks remain the primary control. |
| 18 | Time zone of provider schedules (the spec's `provider_schedules` has local times but no zone). | **Decided** (2026-10-27, project owner) | Added `provider_profiles.time_zone` (V4, IANA id, default `UTC`, set by the admin). Booking in Phase 6 places a slot in the provider's zone. |
| 19 | Names: the schema has no display name for providers or patients. | **Decided** (2026-10-27, project owner) | `users.first_name`/`last_name` (V6), **plain text** like email and phone, never logged; required for new accounts. Encrypting patient names was considered and rejected: it would block search while email and phone stay readable. |
| 20 | Who edits provider profiles. | **Decided** (2026-10-27, project owner) | Admins only, because license and NPI numbers are credentials an admin verifies. Providers manage their own schedules. A provider self-edit of non-credential fields can be added later. |
| 21 | Provider access to patient profiles. | **Decided** (2026-10-27, project owner) | A provider may read (never write) the profile of a patient with an appointment with them that is not cancelled or deleted, in the service layer and the RLS policy (V8). Past (completed, no-show) appointments keep the access; a time limit after the last appointment could be added. |
| 22 | Email provider for invites (and later patient emails). A third party that receives user data (spec 12). | **Decided** (2026-10-27, project owner): Amazon SES, set up later | Covered by the AWS BAA. Until configured, `EMAIL_PROVIDER=none` returns invite links to the admin. Emails must never contain health information. Resend was considered but cannot sign a BAA. **Built** (2026-10-31, project owner): sent over SES's SMTP interface (`EMAIL_PROVIDER=smtp`) through a transactional outbox with retries; dev uses `EMAIL_PROVIDER=log` (links in the log, refused in prod) until SES is set up. Email only for v1; SMS and push can be added behind the same interface. Patients confirm their address before booking (they can sign in and browse first). |
| 23 | Browser sessions for the admin/provider web app. | **Decided** (2026-10-27, project owner) | Refresh token in an `HttpOnly; Secure; SameSite=Strict` cookie for clients sending `X-Dialink-Client: web`; the cookie is only read with that header (CSRF guard). Requires the web app and API on the same site (shared domain or a proxy rewrite). CORS for the web origins comes with Phase 7. |
| 24 | What "the slot must fall inside a schedule window" means (spec 8). | **Decided** (2026-10-28, project owner) | The start must be on the window's slot grid (window start plus whole slots, whole minutes) and the slot must end within the window, in the provider's time zone. A slot keeps its real length across a daylight-saving change. Providers set the slot length per schedule window (5 to 240 minutes); no separate start interval is needed. |
| 25 | What the idempotency store keeps (spec 8: "returns the stored response"). | **Decided** (2026-10-28, project owner) | Only the appointment id and status code, never the response body, because the body contains the reason (PHI) and `idempotency_keys.response_body` is not encrypted. A replay re-reads the appointment, so it shows its current status. The request hash is an HMAC keyed from the PHI key, not a bare SHA-256, so a short reason cannot be confirmed by guessing. Failed requests store nothing. |
| 26 | Expired idempotency keys. | Decided | Expired keys are ignored, and an hourly job (`MaintenanceJobs`) deletes keys older than 24 hours and rate-limit counters older than a day. It runs on every instance; the deletes are idempotent. |
| 27 | Who may cancel, and audit rows for deletes (spec 8 lists `DELETE` but no cancel endpoint). | **Decided** (2026-10-27, project owner) | `PATCH .../cancel` for the patient, the provider and admins, while `REQUESTED` or `CONFIRMED`. Patients may only `DELETE` a `REQUESTED` appointment. Deleting an already finished appointment writes an audit row with equal old and new status, so the deletion is on record. |
| 28 | Booking limits not in the spec: how far ahead, how many active bookings per patient, overlapping bookings for one patient with different providers, rescheduling. | **Decided** (2026-10-27, project owner) | Start between 2 hours and 90 days ahead; at most 5 upcoming appointments per patient and 2 with one provider (admins exempt from the counts); no overlapping appointments for one patient (V9 constraint). Rescheduling moves to another free slot with the same provider in one transaction (patient or admin, before the start); free slots come from `GET /providers/{id}/availability`. Values in `BookingLimits`. |
| 29 | Hosting region for prod, given patients mainly in Nigeria. | Open (decide before prod) | Dev runs in the US (Vercel and Neon, N. Virginia): about 0.15 s network round trip from Lagos on every request (measured 2026-10-28; about 0.3 s per request on a reused connection). Neon has no African region; Frankfurt or London for both the app and the database would roughly halve it. Choose while prod is empty: Neon cannot move a project between regions in place. |
| 30 | Rate-limit values (spec 11 gives "for example 5 login attempts per minute per IP and per account"). | **Decided** (2026-10-28, project owner) | Login: 5 per minute per account, 20 per IP; signup 5, refresh 30, accept-invite 10 per minute per IP. Per-IP limits are higher than the example because Nigerian mobile carriers put many users behind one IP (carrier-grade NAT), and a strict per-IP limit would lock out unrelated users; the per-account limit is what stops password guessing. Counted in Postgres so the limit holds across instances. Adjustable in `RateLimitProperties`. |
| 31 | Tracing service (spec 11: OpenTelemetry tracing). A third party receiving data, and for prod it needs a BAA. | **Decided for now** (2026-10-28, project owner): built, export off | Spans and trace ids in logs work; OTLP export is off until a service is chosen (needs an account and setup). Turning it on is configuration only: `TRACING_EXPORT_ENABLED`, `TRACING_OTLP_ENDPOINT` and a header env var. Spans carry route templates and ids, never bodies or PHI. |
| 32 | Video consultations. | **Decided** (2026-10-31, project owner): v2 | v1 books a time only; the visit happens outside the app. A video provider is a third party receiving PHI and needs a BAA. |
| 33 | Payments (Paystack, Flutterwave or other). | Open (project owner: business model not decided) | Nothing is charged in v1. Decide who pays (patient, provider, insurer), when (at booking, after the visit) and whether cancellations cost anything before choosing a provider. |
| 34 | Chat or messaging between patients and providers. | Open (product decision) | Not in v1. Messages would be PHI: encrypted at rest, covered by RLS, and their notifications must not contain the text. |
| 35 | File uploads (lab results, IDs). | Open (product decision) | Not in v1. Needs object storage under a BAA, malware scanning, size and type limits, and encrypted, access-checked downloads. |
| 36 | Notification channels beyond email (SMS, push). | **Decided for now** (2026-10-31, project owner): email only for v1 | Email goes through the outbox (#22). SMS (e.g. Termii) or push (FCM) can be added behind the same interface; each is a third party receiving user data, and messages must stay free of health information. |
| 37 | Signing in with Google. | **Decided** (2026-10-31, project owner): patients only, mobile only | `POST /auth/google` takes the ID token from Google Sign-In on the device, checked against the Android and iOS client IDs (`GOOGLE_CLIENT_IDS`). An existing patient with the same Google-verified address is linked automatically; a new address gets a patient account with no password. Providers and admins keep password plus authenticator. Google receives nothing from Dialink, so no BAA is needed. Android ID tokens carry the **Web** client ID as their audience (the app passes it as `serverClientId`; the Android client only registers the package and signing key), and iOS tokens carry the iOS client ID, so `GOOGLE_CLIENT_IDS` lists the Web and iOS client IDs; a future web app uses the same Web client ID. Unlinking: `DELETE /auth/google`, refused while the account has no password (built 2026-11-01). |

## Open tasks

Work that is decided but not done, as of 2026-12-16. Remove a row when it is done.

### Setup (project owner)

| Task | Why | How |
| :--- | :--- | :--- |
| Create Google OAuth clients and set `GOOGLE_CLIENT_IDS` on dev | Google sign-in answers `404 google-sign-in-disabled` until then (#37) | `DEPLOYMENT.md` section 6: a **Web** client (its ID is what Android tokens carry), an Android client (package and SHA-1) and an iOS client; list the Web and iOS client IDs |
| Set up Amazon SES and switch email to `smtp` | Dev only writes emails to the logs; prod must send them (#22) | `DEPLOYMENT.md` section 5 |
| Set `PATIENT_LINK_BASE_URL` | Email links hold only a code until the mobile app's link domain is set | Once the mobile app has its universal-link / App Links domain |
| Fill in the incident contacts | `SECURITY.md` still has placeholders | `SECURITY.md`, *Incident response* |

### Before prod (dev → main stays blocked until these are done)

| Task | Reference |
| :--- | :--- |
| BAAs with Vercel, Neon and AWS (needs funding) | #6, #8, #9 |
| Keep-warm ping, so reminders and email retries run on time | #11 |
| Choose the prod region (Frankfurt or London halves the round trip from Lagos; Neon cannot move a project later) | #29 |
| Decide whether encryption keys move to a KMS | #4 |
| Choose a tracing service and turn on export | #31 |
| Separate Google OAuth clients for prod | #37 |

### Waiting on decisions

| Task | Reference |
| :--- | :--- |
| Retention periods, purge job and patient account deletion (lawyer) | #5 |
| Payments (business model) | #33 |
| Chat between patients and providers | #34 |
| File uploads | #35 |
| Video consultations (v2) | #32 |

### Mobile app (separate session)

| Task |
| :--- |
| Email links: verify-email and reset-password from the URL fragment, with a paste-the-code fallback |
| `emailVerified`, the resend action, and `403 email-not-verified` when booking |
| Forgot, reset and change password screens (store the new tokens after a change) |
| Google Sign-In (ID token to `POST /auth/google`), and unlinking it |
| Provider search and the specialty filter |

### Backend

| Task | Notes |
| :--- | :--- |
| Find out why a cold start on dev returned a 500 | On 2026-11-16 the first request after dev had idled (`/actuator/health`) got a 500 after about 31 s; the next three got 200. The 2026-10-31 measurement saw no 5xx (#11). Needs the Vercel runtime logs of a failing request |
| Linking a Google account with a different address while signed in | Not planned yet; today linking happens automatically only for the same Google-verified address |
