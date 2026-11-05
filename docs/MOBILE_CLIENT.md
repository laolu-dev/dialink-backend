# Mobile client guide (patient app)

For whoever builds the **patient mobile app**. It lists what changed in the backend for v1, the API the app uses, and the setup and decisions the app depends on. Last updated 2026-11-05. The `README.md` is the full reference; keep this file current when the API changes.

---

## 1. What changed in the backend (v1 push)

| Area | Change | What the app must do |
| :--- | :--- | :--- |
| Email verification | Signup emails a link to confirm the address. Unconfirmed patients can sign in and browse, but **booking returns `403 email-not-verified`**. | Show the state, handle the link, offer "resend", handle the 403. |
| Passwords | Forgot password (emailed link), reset password, change password while signed in. | New screens; handle the reset link; store new tokens after a change. |
| Notifications | Emails for booking, confirmation, cancellation and moves, plus a reminder 24 h before a confirmed appointment. | Nothing: all server side. No push notifications in v1. |
| Account status | Admins can suspend or deactivate accounts. Sessions end at once. | Treat a `401` on any call (and a failed refresh) as "signed out". |
| Provider search | `GET /providers?specialty=&name=` and `GET /providers/specialties`. | Search box and specialty filter. |
| Google sign-in | `POST /auth/google` with a Google ID token, for patients. **On dev** (PR #12), but **off** until `GOOGLE_CLIENT_IDS` is set: until then dev answers `404 google-sign-in-disabled`. Unlinking (`DELETE /auth/google`) and the `passwordSet` / `googleLinked` fields are on dev too (PR #13). | Add Google Sign-In and unlinking (section 4). |
| Refresh tokens | A token ended by sign-out or a password change is now simply refused (`401`). It no longer signs the user out everywhere. | Nothing new: on a `401` from refresh, send the user to sign in. |

Not in v1 (do not build UI for these yet): video visits (v2), payments, chat, file uploads, push or SMS notifications, patient account deletion.

---

## 2. Environments and configuration

| | Dev | Prod |
| :--- | :--- | :--- |
| Base URL | `https://dialink-backend-dev.vercel.app` | not deployed yet |
| API prefix | `/api/v1` | `/api/v1` |
| OpenAPI | `/v3/api-docs`, Swagger UI at `/swagger-ui.html` | off |
| Email | **not sent**: written to the Vercel logs (`EMAIL_PROVIDER=log`) | Amazon SES once set up |
| Google sign-in | off until `GOOGLE_CLIENT_IDS` is set | needs its own client IDs |

Things to know when testing on dev:

- **Cold starts:** the first request after a quiet spell can take **about 20 seconds**. Use a network timeout of at least 30 s, and show a loading state rather than an error.
- **Email links on dev:** links are not emailed. Ask the project owner for the link from the Vercel logs. Alternatively, use an account an admin invited: accepting an invite confirms the address, so it can book straight away.
- **Data:** dev holds test data only. Never enter real patient information.
- Tokens from dev do not work on prod, and the reverse.

Backend settings the app depends on (the project owner sets these on Vercel):

| Variable | Purpose | Value the app needs |
| :--- | :--- | :--- |
| `PATIENT_LINK_BASE_URL` | Where verification and reset links in patients' emails open. | The app's universal-link / App Links domain, e.g. `https://app.dialink.example`. **Not set yet.** |
| `GOOGLE_CLIENT_IDS` | Which Google OAuth clients may sign in. | The **Web** and **iOS** OAuth client IDs, comma-separated (Android tokens carry the Web client ID). **Not set yet.** |

---

## 3. Conventions for every call

- **JSON** in and out. Send `Content-Type: application/json`.
- **Auth header:** `Authorization: Bearer <accessToken>` on every call that is not public.
- **Errors** are RFC 7807 `application/problem+json`:
  ```json
  { "type": "urn:dialink:problem:email-not-verified", "title": "...", "status": 403, "detail": "..." }
  ```
  Branch on the slug after `urn:dialink:problem:`, never on `title` or `detail`. Validation errors are `400`.
- **Not yours = 404.** Another person's appointment, profile or user record returns `404`, exactly like one that does not exist.
- **Rate limits:** `429` with a `Retry-After` header in seconds. Show "try again in N seconds".
- **Pagination:** list endpoints take `page` (from 0) and `size` (at most 100) and return `{ "items": [...], "page", "size", "totalElements" }`.
- **Times:** send ISO-8601 with an offset (`2026-11-02T09:30:00+01:00`). Responses are UTC instants (`2026-11-02T08:30:00Z`). Show appointment times in the **provider's `timeZone`** (an IANA id, e.g. `Africa/Lagos`), which is also what emails use.
- **Phone numbers:** E.164 (`+2348012345678`).
- **Your own user id** is the `sub` claim of the access token (a UUID). The `role` claim is `PATIENT`, `PROVIDER` or `ADMIN`. There is no `/users/me`: use `GET /users/{sub}`.

---

## 4. Authentication

### Tokens

`login`, `google`, `refresh`, `change-password` and the MFA steps all return the same `TokenResponse`:

```json
{
  "accessToken": "eyJ...",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "refreshToken": "opaque-string",
  "refreshExpiresIn": 1209600
}
```

- **Access token:** valid 15 minutes. Keep it in memory.
- **Refresh token:** valid 14 days. Store it in the secure store (Keychain / Android Keystore), never in plain preferences.
- **Rotation:** `POST /auth/refresh` returns a **new pair**, and the old refresh token stops working. Always save the new one. Do refreshes one at a time: two parallel refreshes with the same token count as theft and sign the user out everywhere. Use a single in-flight refresh that other requests wait on.
- **A `401` on any call** means the access token expired or the account was signed out, suspended or deactivated. Refresh once. If refresh also returns `401`, clear the tokens and go to sign in.
- **Mobile sends no `X-Dialink-Client` header.** That header is for the web app, which gets its refresh token as a cookie.

### Sign up (email and password)

`POST /api/v1/auth/signup` (public)

```json
{ "email": "ada@example.com", "password": "at least 12 chars", "firstName": "Ada", "lastName": "Obi", "phone": "+2348012345678" }
```

- `phone` is optional. Passwords are 12 to 128 characters.
- `201` returns the user: `{ id, email, firstName, lastName, role: "PATIENT", emailVerified: false, createdAt }`. No tokens: call `login` next.
- `409` if the email is already registered.
- Signup emails a confirmation link (see *Email links* below).

### Sign in

`POST /api/v1/auth/login` (public): `{ "email", "password" }` returns `200` with a `TokenResponse`, or `401 invalid-credentials`.

- The same `401` covers an unknown email, a wrong password, and a suspended or not yet activated account. Show one message: "Email or password is incorrect."
- Providers and admins get `{ "mfaRequired": "ENROLL" | "VERIFY", "mfaToken", "expiresIn" }` instead of tokens. The patient app can tell them to use the provider/admin app.

### Sign in with Google (patients)

`POST /api/v1/auth/google` (public)

```json
{ "idToken": "<the ID token from Google Sign-In on the device>" }
```

| Response | Meaning | App action |
| :--- | :--- | :--- |
| `201` + `TokenResponse` | A new patient account was created (address confirmed, no password). | Signed in; a good place for onboarding or the profile screen. |
| `200` + `TokenResponse` | Signed in to an existing account. If an email/password patient already had this address, Google is now linked to it. | Signed in. |
| `401 invalid-google-token` | The token is bad, expired or for another app, or the account is suspended or deactivated. | "Google sign-in failed." |
| `401 google-email-not-verified` | Google has not verified this Google account's address. | Explain; offer email sign-up. |
| `403 google-sign-in-patients-only` | The address belongs to a provider or admin. | "Use your email, password and authenticator." |
| `404 google-sign-in-disabled` | The backend has no Google client IDs configured. | Hide the Google button, or show "not available". |
| `409 google-account-conflict` | This Dialink account is already linked to a different Google account. | "Sign in with the Google account you used before, or with your password." |

Notes:

- Send the **ID token**, not the access token or server auth code. Request the `openid`, `email` and `profile` scopes.
- **Which client ID goes where** (this trips people up):
  - **Android** (Credential Manager, `GetGoogleIdOption` / `GetSignInWithGoogleOption`): pass the **Web** client ID as `setServerClientId(...)`. The token's `aud` is then the Web client ID. The Android OAuth client is still required, but only to register the package name and SHA-1. Its ID never appears in the token.
  - **iOS** (GoogleSignIn SDK): configure the **iOS** client ID (`GIDClientID`). The token's `aud` is the iOS client ID.
  - The backend accepts a token only if its `aud` is in `GOOGLE_CLIENT_IDS`, which holds the Web and iOS client IDs. A wrong ID gives `401 invalid-google-token`.
- A Google account always opens the same Dialink account, even if its email changes later.
- A patient created through Google has **no password**. "Forgot password" sets one if they want email sign-in too. "Change password" returns `400 wrong-password` for them, because there is no current password, so hide that option or route it to "forgot password".
- Names come from Google. The patient can edit them with `PATCH /users/{id}`.

### Unlink Google

`DELETE /api/v1/auth/google` (signed in) removes the Google link from the account and returns `204`. A "Google sign-in was removed" email is sent.

- `409 password-required`: the account has no password, so unlinking would lock the patient out. Send them through "forgot password" first, then unlink.
- `409 google-not-linked`: there is nothing to unlink.
- Signing in with Google again later links it again automatically, if the Google address matches the account's address.
- `GET /api/v1/users/{id}` returns `passwordSet` and `googleLinked`. Use them to decide whether to show "Unlink Google", "Change password" or "Set a password".

### Email links (verification and password reset)

Links look like:

```
<PATIENT_LINK_BASE_URL>/verify-email#token=<token>
<PATIENT_LINK_BASE_URL>/reset-password#token=<token>
```

- The token is in the **URL fragment** (`#token=`), so it never reaches a server log. Read it from the fragment.
- Set up universal links (iOS, `apple-app-site-association`) and App Links (Android, `assetlinks.json`) on the `PATIENT_LINK_BASE_URL` domain for the paths `/verify-email` and `/reset-password`. That domain needs a small web page or fallback for people who open the link on a computer.
- Until `PATIENT_LINK_BASE_URL` is set, the email contains the bare code with "enter this code in the app". Support pasting a code as a fallback.

**Confirm the address:** `POST /api/v1/auth/verify-email` (public) with `{ "token" }` returns `204`, or `400 invalid-verification-link` (unknown, expired after **48 h**, or already used).

**Send a new link:** `POST /api/v1/auth/verify-email/resend` (signed in) returns `204`, or `409` if the address is already confirmed. Earlier links stop working. Limit: 3 per account per minute.

**Is the address confirmed?** `GET /api/v1/users/{id}` returns `emailVerified`. Re-read it after the user comes back from the link.

### Forgot and reset password

1. `POST /api/v1/auth/forgot-password` with `{ "email" }` **always** returns `202`, whether or not the account exists. Show "If an account exists, we've emailed a link."
2. The link (single use, valid **30 minutes**, only the newest works) opens the app.
3. `POST /api/v1/auth/reset-password` with `{ "token", "password" }` returns `204`. The password is changed, the address counts as confirmed, and **every session ends**. Send the user to sign in. A bad link gives `400 invalid-reset-link`.

### Change password (signed in)

`POST /api/v1/auth/change-password` with `{ "currentPassword", "newPassword" }` returns `200` and a **new `TokenResponse`**.

- **Replace both stored tokens** with the ones returned. Every other session, including the old tokens on this device, has ended.
- `400 wrong-password` if the current password is wrong.
- A "your password was changed" email is sent.

### Sign out

- `POST /api/v1/auth/logout` with `{ "refreshToken" }` returns `204`. Then delete the stored tokens.
- `POST /api/v1/auth/logout-all` (signed in) returns `204`: signs out on every device.

---

## 5. Patient endpoints

### Your account

- `GET /api/v1/users/{id}` returns `{ id, email, firstName, lastName, phone, role, status, mfaEnabled, emailVerified, passwordSet, googleLinked, createdAt }`.
- `PATCH /api/v1/users/{id}` with any of `{ "firstName", "lastName", "phone" }` updates them. The email cannot be changed.

### Patient profile (health details, encrypted at rest)

- `GET /api/v1/users/{id}/patient-profile` returns `404` until one is saved.
- `PUT /api/v1/users/{id}/patient-profile` returns `201` the first time, then `200`.

```json
{
  "dateOfBirth": "1990-04-12",
  "gender": "female",
  "address": "12 Example Street, Lagos",
  "emergencyContact": { "name": "Chidi Obi", "phone": "+2348012345678", "relationship": "brother" }
}
```

### Finding a provider

- `GET /api/v1/providers?specialty=cardio&name=okafor&page=0&size=20`: both filters are optional, case-insensitive and match anywhere. Each item is `{ id, firstName, lastName, specialty, yearsExperience, timeZone }`.
- `GET /api/v1/providers/specialties` returns a list of specialty strings, for a filter menu.
- `GET /api/v1/providers/{id}` returns one provider.
- `GET /api/v1/providers/{id}/availability?from=2026-11-02&to=2026-11-08` returns free slots `{ startTime, endTime }`, paginated and earliest first.
  - The dates are in the provider's time zone, and the range can be at most 31 days.
  - Only slots that can be booked right now are listed: at least 2 h ahead, and not taken.

### Booking

`POST /api/v1/appointments`

```json
{ "providerId": "uuid", "startTime": "2026-11-03T10:00:00+01:00", "reason": "optional, up to 1000 characters" }
```

- Send an **`Idempotency-Key`** header (a fresh UUID per booking attempt, reused on retries). A retry with the same key returns the same appointment instead of booking twice.
- `201` returns the appointment (see *Appointment shape* below), with status `REQUESTED`. The provider must confirm it.
- Use a `startTime` taken from `availability`.

| Error | Meaning |
| :--- | :--- |
| `403 email-not-verified` | The address is not confirmed. Show "Confirm your email to book" and a resend button. |
| `409 slot-unavailable` | Someone took the slot. Refresh availability. |
| `409 booking-limit` | The patient already has 5 upcoming appointments. |
| `409 provider-booking-limit` | The patient already has 2 upcoming appointments with this provider. |
| `409 patient-overlap` | The patient already has an appointment at that time. |
| `422 too-soon` / `too-far-ahead` | The slot must start between 2 h and 90 days from now. |
| `422 outside-schedule` / `start-in-past` / `unknown-provider` | Not a valid slot. |
| `422 idempotency-key-reused` | The same key was sent with a different request. |

### Your appointments

- `GET /api/v1/appointments/user/{yourUserId}?page=0&size=20` lists them, newest start first.
- `GET /api/v1/appointments/{id}` returns one appointment.
- `PATCH /api/v1/appointments/{id}/cancel` cancels a `REQUESTED` or `CONFIRMED` appointment. It returns `200`, or `409 invalid-transition`.
- `PATCH /api/v1/appointments/{id}/reschedule` with `{ "startTime" }`, before the appointment starts:
  - It returns `201` with a **new** appointment (`REQUESTED`, with `rescheduledFrom` pointing at the old one), and cancels the old one.
  - If the move is refused, nothing changes.
  - To change provider, cancel and book again.
- `DELETE /api/v1/appointments/{id}` works only while the appointment is `REQUESTED` and returns `204`. Otherwise it returns `409 not-deletable`: cancel instead.

**Appointment shape:**

```json
{
  "id": "uuid",
  "patient": { "id": "uuid", "firstName": "Ada", "lastName": "Obi" },
  "provider": { "id": "provider-profile-uuid", "firstName": "Chidi", "lastName": "Okafor", "specialty": "Cardiology" },
  "startTime": "2026-11-03T09:00:00Z",
  "endTime": "2026-11-03T09:30:00Z",
  "status": "REQUESTED",
  "reason": "...",
  "rescheduledFrom": null,
  "createdAt": "...",
  "updatedAt": "..."
}
```

Statuses are `REQUESTED`, `CONFIRMED`, `CANCELLED`, `COMPLETED` and `NO_SHOW`. Only the provider confirms, completes or marks a no-show.

---

## 6. Rate limits the app can hit

| Endpoint | Limit per minute |
| :--- | :--- |
| `login` | 5 per account, 20 per IP |
| `google` | 20 per IP (shared with login) |
| `signup` | 5 per IP |
| `refresh` | 30 per IP |
| `verify-email` | 10 per IP |
| `verify-email/resend` | 3 per account |
| `forgot-password` | 5 per IP, 3 per email address |
| `reset-password` | 10 per IP |
| `change-password` | 5 per account |

---

## 7. Setup checklist

**Google Cloud (project owner, with the app's identifiers).** Steps are in `docs/DEPLOYMENT.md` section 6 of the backend repo.

- [ ] Set up the OAuth consent screen (app name, support email, `openid`, `email` and `profile` scopes).
- [ ] Create a **Web application** OAuth client. Its ID is what the Android app passes as `serverClientId`, and what Android tokens carry.
- [ ] Create an **Android** OAuth client: the package name and the SHA-1 of the signing certificate. Debug, release and Play App Signing keys each need their SHA-1. This only registers the app.
- [ ] Create an **iOS** OAuth client: the bundle ID. Add its reversed client ID as a URL scheme in the iOS app.
- [ ] Use separate clients (or at least separate entries) for dev and prod builds.
- [ ] Give the **Web** and **iOS** client IDs to the project owner, who sets `GOOGLE_CLIENT_IDS` on the Vercel project. Client IDs are not secrets.

**Deep links.**

- [ ] Choose the link domain and give it to the project owner for `PATIENT_LINK_BASE_URL`.
- [ ] Host `/.well-known/apple-app-site-association` and `/.well-known/assetlinks.json` on it for `/verify-email` and `/reset-password`.
- [ ] Handle the token in the URL fragment, plus a "paste the code" fallback.

**App behaviour.**

- [ ] Network timeout of at least 30 s (cold starts).
- [ ] Refresh token in the secure store; one in-flight refresh at a time; save the new refresh token after every refresh.
- [ ] A `401` after a refresh attempt clears the session and goes to sign in.
- [ ] Show `emailVerified`, the "resend" action, and the `403 email-not-verified` message when booking.
- [ ] Replace both tokens after a password change. After a reset, go to sign in.
- [ ] Send an `Idempotency-Key` on booking.
- [ ] Show times in the provider's `timeZone`.
- [ ] Branch on problem `type` slugs, not messages.

---

## 8. Decisions already made (do not reopen in the app)

| Decision | Detail |
| :--- | :--- |
| Patients confirm their email before booking | They can sign in and browse first. Admins can book for them meanwhile. |
| Google sign-in is for patients only, mobile only | Providers and admins use password plus an authenticator app. No web client ID yet. |
| Google links to an existing patient automatically | When Google has verified the address. |
| Unlinking Google | `DELETE /auth/google`, refused while the account has no password. |
| Notifications are email only in v1 | No push or SMS. Emails never contain the reason or the specialty. |
| Reminder | One email 24 h before a confirmed appointment. |
| A suspended or deactivated account | Signed out at once. Its upcoming appointments are cancelled and the other side is emailed. |
| Booking rules | 2 h to 90 days ahead; 5 upcoming per patient, 2 per provider; no overlaps. |
| Not in v1 | Video (v2), payments, chat, file uploads, account deletion (waiting on legal advice). |
