# Open Questions

Decisions that need human input (spec section 12) or that deviate from the spec. Each entry records the temporary assumption in effect.

| # | Question | Status | Temporary assumption / decision |
| :--- | :--- | :--- | :--- |
| 1 | Spring Boot version: spec fixes 3.2.x, project was generated on 3.5.6; upgraded to 3.5.16 (latest patch) on 2026-10-17. | **Decided** (2026-10-16, project owner) | Stay on the 3.5.x line (currently 3.5.16). 3.2.x is out of OSS support and no longer receives security fixes. Spec section 2 should be amended to "3.5.x". |
| 2 | Maven version: wrapper shipped 3.9.11, spec says 3.9.6. | **Decided** (2026-10-17, project owner) | Use the latest stable Maven, 3.10.0 (Maven 4 is still RC). Wrapper pinned to 3.10.0; enforcer requires `[3.10.0,4)`. Spring Boot 3.5 needs Maven 3.6.3+. |
| 3 | Testcontainers version: Boot 3.5.x BOM manages 1.21.x (1.21.4 in 3.5.16; 1.21.3 in 3.5.6 could not talk to Docker Engine 29). | **Decided** (2026-10-17, project owner) | Override to the latest, 2.0.5 (artifacts `testcontainers-postgresql`, `testcontainers-junit-jupiter`). Boot 3.5 is not built against 2.x; `@ServiceConnection` is verified working by the suite. If a Boot upgrade breaks it, fall back to 1.21.4 (the latest 3.5.x BOM version). |
| 4 | Where encryption keys live in production (KMS, Vault, ...). | Open | `PHI_ENCRYPTION_KEY` and `JWT_SECRET` from environment variables, behind a `KeyProvider` abstraction (Phase 5). |
| 5 | Retention periods and right-to-erasure process. | Open (legal input needed) | Soft delete only; no purge job. |
| 6 | Cloud BAA. | Open | None assumed. No third-party service receives user data. |
| 7 | Hosting and deployment targets for the dev and prod environments. | Open | Not deployed yet. Each environment must get its own database and secrets (`docs/ENVIRONMENTS.md`). |
