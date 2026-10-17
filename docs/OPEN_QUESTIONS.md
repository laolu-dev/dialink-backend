# Open Questions

Decisions that need human input (spec section 12) or that deviate from the spec. Each entry records the temporary assumption in effect.

| # | Question | Status | Temporary assumption / decision |
| :--- | :--- | :--- | :--- |
| 1 | Spring Boot version: spec fixes 3.2.x, project was generated on 3.5.6. | **Decided** (2026-10-16, project owner) | Stay on 3.5.6. 3.2.x is out of OSS support and no longer receives security fixes. Spec section 2 should be amended to "3.5.x". |
| 2 | Maven version: wrapper shipped 3.9.11, spec says 3.9.6. | **Decided** (2026-10-17, project owner) | Use the latest stable Maven, 3.10.0 (Maven 4 is still RC). Wrapper pinned to 3.10.0; enforcer requires `[3.10.0,4)`. Spring Boot 3.5 needs Maven 3.6.3+. |
| 3 | Testcontainers version: Boot 3.5.6 manages 1.21.3, which cannot talk to Docker Engine 29. | Decided | Override to 1.21.4. Remove the override when the Boot BOM catches up. |
| 4 | Where encryption keys live in production (KMS, Vault, ...). | Open | `PHI_ENCRYPTION_KEY` and `JWT_SECRET` from environment variables, behind a `KeyProvider` abstraction (Phase 5). |
| 5 | Retention periods and right-to-erasure process. | Open (legal input needed) | Soft delete only; no purge job. |
| 6 | Cloud BAA. | Open | None assumed. No third-party service receives user data. |
