# Deployment (GitHub Actions → Vercel)

The backend runs on Vercel as a container (`Dockerfile.vercel` + `vercel.json`). GitHub Actions (`.github/workflows/ci.yml`) tests, scans, migrates and deploys it. Vercel never deploys straight from Git (`git.deploymentEnabled: false`), so nothing reaches an environment without passing the pipeline.

## Pipeline

| Trigger | Jobs |
| :--- | :--- |
| Pull request | `test` (full suite against PostgreSQL 18 via Testcontainers), `image` (builds the image and scans its OS packages and bundled jars with Trivy), `trivy_repo` (secrets, Dockerfile misconfiguration), `secret_detection` (Gitleaks, on the new commits) and `sast` (Semgrep) |
| Push to `dev` (merged PR) | all of the above → `deploy` in the `dev` environment (migrate, then deploy) |
| Push to `main` (merged PR) | all of the above → `deploy` in the `production` environment (migrate, then deploy) |

- **Documentation never runs CI.** A change made only to Markdown files or `docs/` skips every job. On a pull request, only the small `changes` job runs: branch protection needs the checks to report, and a skipped job counts as passed. A push of only documentation to `dev` or `main` starts no run and does not redeploy. A pull request that changes only helper scripts or repo config runs just the scans. Any change to `src/`, the build files, the Docker or Vercel config or the workflow runs everything. Secrets in documentation are then caught by the GitGuardian check on pull requests and the local pre-commit scan (ggshield), not by Gitleaks or Trivy.
- Any failing test, any fixable HIGH or CRITICAL vulnerability, or any committed secret stops the pipeline before migrations run.
- A per-branch `concurrency` group serialises deploys per environment, so two merges never migrate or deploy concurrently.
- Migrations run before the deploy. A migration must therefore be compatible with the code already running (expand, then contract): add columns or tables first, and remove them in a later release.

## Why migrations run from CI, not from the app

The deployed container has only the least-privileged app role (`DB_USERNAME`). It cannot delete users or appointments, and it cannot alter or disable the append-only audit triggers. The schema-owner credentials exist only as GitHub environment secrets, readable only by the `deploy` job on `dev` and `main`. In the `dev` and `prod` profiles, in-app Flyway is disabled. Hibernate's `ddl-auto=validate` still refuses to start if the schema and code disagree.

## One-time setup

Each environment has its own Neon project, its own Vercel project and its own secrets. They never share a database, a key or a password.

| | dev | prod |
| :--- | :--- | :--- |
| Neon project | `dialink-dev` (Free plan is fine: synthetic data only) | `dialink-prod` (**Scale plan, HIPAA enabled, BAA accepted**) |
| Vercel project | `dialink-backend-dev` (serves `dialink-backend-dev.vercel.app`) | `dialink-backend-prod` (**Pro plan, BAA accepted**) |
| GitHub environment | `dev` | `production` |

### 1. Neon (PostgreSQL 18)

1. Sign up at neon.com directly, **not** through the Vercel Marketplace. The Marketplace integration copies the owner credentials into Vercel, and the deployed app must never have them.
2. Create the project with **Postgres 18**, region **AWS US East 1 (N. Virginia)** (next to Vercel's default `iad1`), and only the Postgres service turned on. A Neon project's region and major version cannot be changed later.
3. In the project's **SQL Editor**, create the app role. Generate the password first with `openssl rand -base64 24`:

   ```sql
   CREATE ROLE dialink_app LOGIN PASSWORD '<generated password>';
   ```

   Create it **with SQL, not the Neon console**. Console-created roles join `neon_superuser`, which can bypass row security and create roles. `V3` only checks the role's own superuser/bypass-RLS flags, not that membership, so this step matters. Keep the password in your password manager.
4. Note the two `neondb_owner` connection strings under **Connect**: **direct** (pooling off) for migrations, and **pooled** (pooling on, host contains `-pooler`) for the app.

### 2. Vercel

Create the project (`npx vercel@62.1.0 project add dialink-backend-dev`). Keep **Settings → Functions → Function Region** on **Washington, D.C. (`iad1`)**, matching Neon's N. Virginia region. Collect:

- the **Project ID** (Project Settings → General)
- the **Team ID** (Team Settings → General)
- a **token** (Account Settings → Tokens, scoped to the team, with an expiry)

Testers' mobile builds need to reach the dev API, so do not enable Vercel Deployment Protection on it unless the app can send the bypass header.

### 3. Variables: run the setup script

First create the GitHub environment (**Settings → Environments → New environment**, named `dev` or `production`) and set **Deployment branches and tags** to the selected branch only (`dev` or `main`), so no other branch can read its secrets. For `production`, also add yourself as a **required reviewer** once the account is on a paid plan (GitHub Free does not offer reviewers on private repositories).

With `npx vercel@62.1.0 login` and `gh auth login` done, run:

```bash
scripts/setup-environment.sh dev
```

It asks for the two Neon connection strings, the app-role password, the Vercel project ID, the Vercel token and the team ID, then checks that all seven CI secrets the workflow reads are set in the GitHub environment. With `GITHUB_ONLY=1` it skips the pooled string and the app-role password, which only Vercel needs. Secret input is hidden and passed to the CLIs on stdin, so nothing is echoed, saved to shell history or written to disk. `DRY_RUN=1` shows what it would set without changing anything. `GITHUB_ONLY=1` writes only the GitHub secrets and leaves Vercel untouched; use it for an environment that already runs, because a normal dev run generates new `JWT_SECRET` and `PHI_ENCRYPTION_KEY` values and the old encrypted dev data would become unreadable.

**Vercel project (runtime, app role only):**

| Variable | Value |
| :--- | :--- |
| `SPRING_PROFILES_ACTIVE` | `dev` / `prod` |
| `PORT` | `8080` |
| `DB_URL` | pooled host, `jdbc:postgresql://<host>/neondb?sslmode=require` |
| `DB_USERNAME` / `DB_PASSWORD` | `dialink_app` and its password |
| `JWT_SECRET` | dev: generated by the script; prod: from the password manager |
| `PHI_ENCRYPTION_KEY` | dev: generated by the script; prod: from the password manager |
| `CORS_ALLOWED_ORIGINS` | optional; comma-separated `https://` origins of the web apps if they call the API cross-origin (`npx vercel@62.1.0 env add CORS_ALLOWED_ORIGINS production`). A wildcard stops startup |
| `WEB_BASE_URL` | optional; the web app's address once it exists, for invite links (add with `npx vercel@62.1.0 env add WEB_BASE_URL production`) |
| `PATIENT_LINK_BASE_URL` | optional; where patients' email links open (the mobile app's universal-link domain). Defaults to `WEB_BASE_URL` |
| `GOOGLE_CLIENT_IDS` | optional; the Google OAuth **Web** and **iOS** client IDs, comma-separated (Android tokens carry the Web client ID). Unset turns Google sign-in off. See *Google sign-in* below |
| `EMAIL_PROVIDER` | dev: leave unset, it defaults to `log` (emails, links included, appear in the Vercel runtime logs); prod: `smtp`. See *Email (Amazon SES)* below |
| `EMAIL_FROM`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD` | with `smtp` only |

**GitHub environment secrets (migrations and deploy, in both `dev` and `production`):**

| Name | Value |
| :--- | :--- |
| `VERCEL_TOKEN` | Vercel token |
| `VERCEL_ORG_ID` | Vercel team ID |
| `VERCEL_PROJECT_ID` | that environment's Vercel project ID |
| `FLYWAY_URL` | direct host, `jdbc:postgresql://<host>/neondb?sslmode=require` |
| `FLYWAY_USER` | `neondb_owner` |
| `FLYWAY_PASSWORD` | owner password |
| `FLYWAY_PLACEHOLDERS_APP_DB_ROLE` | `dialink_app` |

The Vercel token sits in each environment rather than in repository secrets, so a workflow change on a feature branch cannot read it.

The owner credentials go to GitHub only; the app role goes to Vercel only. Never paste secrets into chat, issues or commits.

### 4. First admin account

Only an admin can create provider and admin accounts, so the first admin comes from a one-off script. It runs the app once **on your machine**, with no web server, connected as the restricted `dialink_app` role, creates the admin, and exits. It does nothing if an admin already exists.

```bash
scripts/bootstrap-admin.sh
```

It asks for the environment's pooled connection string (only its host and database are used), the `dialink_app` password, and the new admin's email, first and last name, and password (at least 12 characters, entered twice, hidden). Every later provider and admin is **invited** by an admin through the API instead (see the README). Never set `BOOTSTRAP_ADMIN_EMAIL` or `BOOTSTRAP_ADMIN_PASSWORD` on Vercel.

### 5. Email (Amazon SES)

Until SES is set up, dev runs with `EMAIL_PROVIDER=log` (the dev profile's default): nothing is sent, and each email (verification and reset links included) is written to the Vercel runtime log. Dev holds no real people, so that is acceptable there; the app refuses `log` in prod.

To send real email (SES is the chosen provider, OPEN_QUESTIONS #22):

1. In the AWS console (the region closest to the app, e.g. `us-east-1`), open **SES → Identities** and verify the sending domain. Add the DKIM and MAIL FROM DNS records it shows.
2. Request **production access** for the account (new accounts can only send to verified addresses).
3. **SES → SMTP settings → Create SMTP credentials.** This creates an IAM user that may only send email. Store the credentials in your password manager.
4. Set the Vercel variables for that environment: `EMAIL_PROVIDER=smtp`, `EMAIL_FROM` (e.g. `Dialink <no-reply@your-domain>`), `SMTP_HOST=email-smtp.<region>.amazonaws.com`, `SMTP_PORT=587`, `SMTP_USERNAME`, `SMTP_PASSWORD`. Redeploy.
5. Before prod holds real people, accept the AWS BAA and use only HIPAA-eligible services (OPEN_QUESTIONS #6).

Emails are queued in `email_outbox` in the same transaction as the change they report, sent straight after, and retried with back-off (1, 4, 9 … minutes, 8 attempts) if SES fails. An SMTP outage never marks the app unhealthy.

### 6. Google sign-in (patients)

The mobile app signs in with Google on the device and sends the ID token to `POST /api/v1/auth/google`; the API checks it against Google's public keys and the client IDs below. No client secret is needed, and nothing is sent to Google.

1. In the Google Cloud console, create (or pick) a project and set up the **OAuth consent screen** (app name, support email, the `openid`, `email` and `profile` scopes).
2. **APIs & Services → Credentials → Create credentials → OAuth client ID**, three times:
   - **Web application** (no redirect URIs needed). The Android app passes this ID as `serverClientId`, and Android ID tokens carry it as their audience. A future web app uses it too.
   - **Android:** the package name and the SHA-1 fingerprint of each signing certificate (debug, release, Play App Signing). This only registers the app; its ID never appears in a token.
   - **iOS:** the bundle ID. iOS ID tokens carry this ID as their audience.
3. Set `GOOGLE_CLIENT_IDS` on the Vercel project to the **Web** and **iOS** client IDs, comma-separated (client IDs are not secrets). Redeploy. Use separate clients for dev and prod.

Without `GOOGLE_CLIENT_IDS` the endpoint answers `404 google-sign-in-disabled`.

## Production: deferred until funded

Prod requires paid plans (HIPAA-covered Neon, Vercel Pro) that are not in place yet. Until they are:

- **No real patient data anywhere.** Dev holds synthetic test accounts only, and testers must not enter real health information.
- **Do not merge `dev` into `main`.** Without the `production` secrets, the `deploy` job fails on `main`, so nothing half-configured can go live by accident.
- The empty `dialink-backend-prod` Vercel project can stay as it is; do not add variables to it yet.

When funding is in place, in this order:

1. **Neon:** upgrade the organization to **Scale**, enable HIPAA in the organization settings, and accept the BAA ([Neon HIPAA](https://neon.com/docs/security/hipaa)). Keep dev in a separate free organization so prod's access list and billing stay separate.
2. **Neon:** create `dialink-prod` exactly as in step 1 above (Postgres 18, N. Virginia, app role created with SQL). Set point-in-time recovery to the longest window the plan allows (at least 7 days); the overall retention period is a legal decision (`OPEN_QUESTIONS.md` #5).
3. **Vercel:** move the team to **Pro** and accept the BAA.
4. **Secrets:** generate the prod `JWT_SECRET` (`openssl rand -base64 64`) and `PHI_ENCRYPTION_KEY` (`openssl rand -base64 32`) **into your password manager first**, with a backup. Losing the PHI key makes encrypted patient data unrecoverable.
5. **Accounts:** enable two-factor authentication on Neon, Vercel, GitHub and the password manager. Keep prod access to the smallest possible group.
6. **Variables:** `scripts/setup-environment.sh production`, then `scripts/bootstrap-admin.sh` with the prod values.
7. **Readiness:** Phases 4 to 7 merged (authorization, PHI encryption, appointments with audit, rate limiting and hardening), a custom prod domain attached to the `dialink-backend-prod` Vercel project, and the open legal questions answered.
8. **Release:** open a pull request from `dev` into `main`.

## Runtime notes

- **Cold starts.** Vercel scales an idle container down after 5 minutes (production) and starts it again on the next request. Before class data sharing, the app took about 24 s to start there (4 s on a laptop), and Vercel sometimes answered requests that arrived meanwhile with a 500 (`could not connect to $PORT`) instead of holding them; it has no readiness setting for containers. The image now ships a class-data archive (CDS) recorded at build time, which cut startup by about 28 % locally. If 500s during startup remain, the next step is a small gate in the image that accepts connections at once and holds them until the app is ready; keeping the app warm with a ping is the fallback (OPEN_QUESTIONS #11).
- **Background jobs need a running instance.** Email retries (every minute), appointment reminders (every 5 minutes) and cleanup run inside the app, so they only run while an instance is up. Emails themselves go out straight after the request that caused them. On dev, reminders may be late after a quiet spell; prod needs the keep-warm ping (OPEN_QUESTIONS #11) so reminders go out on time. Every job is safe on several instances at once.
- **Stateless.** Nothing on the container's disk survives. All state lives in PostgreSQL.
- **Shutdown.** Vercel sends `SIGTERM` with a 30-second grace period. Spring drains in-flight requests for up to 20 seconds.
- **Client IPs.** The app trusts `X-Forwarded-*` from Vercel's proxy (`forward-headers-strategy: framework`), so audit rows and rate limits see the real client IP.
