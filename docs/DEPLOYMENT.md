# Deployment (GitLab CI/CD → Vercel)

The backend runs on Vercel as a container (`Dockerfile.vercel` + `vercel.json`). GitLab CI tests, scans, migrates and deploys it. Vercel never deploys straight from Git (`git.deploymentEnabled: false`), so nothing reaches an environment without passing the pipeline.

## Pipeline

| Trigger | Jobs |
| :--- | :--- |
| Merge request | `test` (full suite against PostgreSQL 16 via Testcontainers), `build_image`, `trivy_image` (OS packages and bundled jars), `trivy_repo` (secrets, Dockerfile misconfiguration), GitLab Secret Detection and SAST |
| Push to `dev` (merged MR) | all of the above → `migrate_dev` → `deploy_dev` |
| Push to `main` (merged MR) | all of the above → `migrate_prod` → `deploy_prod` |

- Any failing test, any fixable HIGH or CRITICAL vulnerability, or any committed secret stops the pipeline before migrations run.
- `resource_group` serialises deploys per environment, so two merges never migrate or deploy concurrently.
- Migrations run before the deploy. A migration must therefore be compatible with the code already running (expand, then contract): add columns or tables first, and remove them in a later release.

## Why migrations run from CI, not from the app

The deployed container has only the least-privileged app role (`DB_USERNAME`). It cannot delete users or appointments, and it cannot alter or disable the append-only audit triggers. The schema-owner credentials exist only in GitLab's protected CI variables and are used by the `migrate_*` jobs. In the `dev` and `prod` profiles, in-app Flyway is disabled. Hibernate's `ddl-auto=validate` still refuses to start if the schema and code disagree.

## One-time setup

### 1. Databases

Create one PostgreSQL 16 database per environment, never shared, each with an owner role and an app role, as described in [DATABASE.md](DATABASE.md). The provider must support `btree_gist`. For prod, it must also sign a BAA (see `OPEN_QUESTIONS.md`).

### 2. Vercel projects

Create two Vercel projects, for example `dialink-dev` and `dialink-prod`. Separate projects keep secrets, domains, logs and access fully isolated. In each project, set these environment variables for the **Production** target, since each project's "production" deployment is that environment:

| Variable | dev project | prod project |
| :--- | :--- | :--- |
| `SPRING_PROFILES_ACTIVE` | `dev` | `prod` |
| `DB_URL` | dev JDBC URL (with `sslmode=require`) | prod JDBC URL (with `sslmode=require`) |
| `DB_USERNAME` / `DB_PASSWORD` | dev **app** role | prod **app** role |
| `JWT_SECRET` | `openssl rand -base64 64` | a different value |
| `PHI_ENCRYPTION_KEY` | `openssl rand -base64 32` | a different value |
| `PORT` | `8080` | `8080` |

Do not give Vercel the owner credentials.

Testers' mobile builds need to reach the dev API, so do not enable Vercel Deployment Protection on it unless the app can send the bypass header.

### 3. GitLab CI/CD variables

Go to **Settings → CI/CD → Variables**. Mark every variable **Protected** and **Masked**. Protected variables are exposed only to the protected `dev` and `main` branches, never to feature-branch or MR pipelines.

| Key | Environment scope | Value |
| :--- | :--- | :--- |
| `VERCEL_TOKEN` | All | Vercel access token, scoped to the team |
| `VERCEL_ORG_ID` | All | Vercel team ID |
| `VERCEL_PROJECT_ID` | `dev` | ID of `dialink-dev` |
| `VERCEL_PROJECT_ID` | `production` | ID of `dialink-prod` |
| `FLYWAY_URL` | `dev` / `production` | that environment's JDBC URL |
| `FLYWAY_USER` / `FLYWAY_PASSWORD` | `dev` / `production` | that environment's **owner** role |
| `FLYWAY_PLACEHOLDERS_APP_DB_ROLE` | `dev` / `production` | that environment's app role name |

Enter secret values only in GitLab's UI or your own terminal. Never commit them, and never paste them into chat or issues.

## Runtime notes

- **Cold starts.** Vercel scales an idle container down (after 5 minutes in production). The first request afterwards waits for the JVM and Spring to start, a few seconds. Startup tuning (Spring AOT / class data sharing) is a possible later improvement.
- **Stateless.** Nothing on the container's disk survives. All state lives in PostgreSQL.
- **Shutdown.** Vercel sends `SIGTERM` with a 30-second grace period. Spring drains in-flight requests for up to 20 seconds.
- **Client IPs.** The app trusts `X-Forwarded-*` from Vercel's proxy (`forward-headers-strategy: framework`), so audit rows and rate limits see the real client IP.
