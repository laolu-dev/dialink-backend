# Environments and Promotion

Dialink runs as two deployed environments, so testers can try new features without risking production.

| | dev | prod |
| :--- | :--- | :--- |
| Purpose | Testers exercise new features | Real patients and providers |
| Built from branch | `dev` | `main` |
| Spring profile | `SPRING_PROFILES_ACTIVE=dev` | `SPRING_PROFILES_ACTIVE=prod` |
| Database | Its own PostgreSQL database | Its own PostgreSQL database |
| Secrets | Its own `JWT_SECRET`, `PHI_ENCRYPTION_KEY`, DB credentials | Its own, never reused anywhere else |
| Data | Synthetic test data only, **never real PHI** | Real data |
| API docs (Swagger UI) | Public | Disabled |
| Security controls | Identical to prod | Full |
| Hosting | Vercel project `dialink-backend-dev` (`dialink-backend-dev.vercel.app`) | Vercel project `dialink-backend-prod` |

A third profile, `local`, is for a developer laptop: readable logs, debug logging, Swagger on.

Exactly one of `local`, `dev` or `prod` must be active. The app refuses to start with none, or with more than one, so a deployment can never run with the wrong settings by accident.

## Why dev and prod never share anything

- **Separate databases.** A bad migration or a tester's data cannot touch production records, and production PHI is never visible to testers.
- **Separate `JWT_SECRET`.** A token issued by dev is rejected by prod, so a tester's account cannot be used against production.
- **Separate `PHI_ENCRYPTION_KEY`.** A dev database dump can never decrypt production data, and the reverse also holds.
- **No production data copies into dev.** If realistic data is needed, generate it. Do not copy it from prod.

## Promotion flow

```
feat/<topic> ──PR──▶ dev ──(testers verify)──PR──▶ main
                      │                              │
                      ▼                              ▼
               dev environment                prod environment
```

1. Cut a branch from `dev`, the default branch on GitHub: `feat/...`, `fix/...` or `chore/...`.
2. Open a pull request into `dev`. CI must pass, including the Testcontainers suite.
3. Merging deploys to the **dev** environment. The pipeline applies any new migrations to the dev database first (see [DEPLOYMENT.md](DEPLOYMENT.md)).
4. Testers verify the feature on dev.
5. When dev is stable, open a pull request from `dev` into `main`.
6. Merging deploys to **prod**. The same migrations that already ran on dev now run on prod.

Hotfixes branch from `main` (`fix/...`), merge into `main`, then merge `main` back into `dev` so the branches don't diverge.

## Migrations across environments

Flyway migrations are forward-only and immutable. Because every migration runs on dev before prod, a migration that fails on dev never reaches production. Never edit a migration after it has run on dev; add a new version instead.

## Per-environment settings

- Access tokens carry a per-environment issuer (`iss`), checked on every request, as defence in depth behind the separate `JWT_SECRET`.
- `CORS_ALLOWED_ORIGINS` is set per environment; a wildcard stops startup.
- Email, Google sign-in and link settings (`EMAIL_PROVIDER`, `GOOGLE_CLIENT_IDS`, `PATIENT_LINK_BASE_URL`) are per environment too: use separate SES settings and separate Google OAuth clients for dev and prod ([DEPLOYMENT.md](DEPLOYMENT.md)).
