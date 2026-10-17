# Open Questions

Decisions that need human input (spec section 12) or that deviate from the spec. Each entry records the temporary assumption in effect.

| # | Question | Status | Temporary assumption / decision |
| :--- | :--- | :--- | :--- |
| 1 | Spring Boot version: spec fixes 3.2.x. | **Decided** (2026-10-17, project owner) | Spring Boot 4.1.x (Framework 7, Security 7, Hibernate 7, Jackson 3). Both 3.2 and 3.5 are out of OSS support (3.5's last OSS release was 3.5.16, June 2026), and a CRITICAL Spring Framework CVE (CVE-2026-47884) is fixed only in 7.0.9. Spec section 2 should be amended to "4.1.x". |
| 2 | Maven version: wrapper shipped 3.9.11, spec says 3.9.6. | **Decided** (2026-10-17, project owner) | Use the latest stable Maven, 3.10.0 (Maven 4 is still RC). Wrapper pinned to 3.10.0; enforcer requires `[3.10.0,4)`. Spring Boot 3.5 needs Maven 3.6.3+. |
| 3 | Testcontainers version. | Decided | 2.0.5, now managed by the Spring Boot 4.1 BOM (no override). |
| 4 | Where encryption keys live in production (KMS, Vault, ...). | Open | `PHI_ENCRYPTION_KEY` and `JWT_SECRET` from environment variables, behind a `KeyProvider` abstraction (Phase 5). |
| 5 | Retention periods and right-to-erasure process. | Open (legal input needed) | Soft delete only; no purge job. |
| 6 | Cloud BAA. | Open | None assumed. No third-party service receives user data. |
| 7 | Hosting and deployment targets for the dev and prod environments. | Open | Not deployed yet. Each environment must get its own database and secrets (`docs/ENVIRONMENTS.md`). |
| 12 | Boot 4.1.1 manages Tomcat 11.0.24, Jackson 3.1.5 and Jackson 2.21.5, which have known HIGH/CRITICAL CVEs. | Decided | Overridden to Tomcat 11.0.26, Jackson 3.1.7 and Jackson 2 BOM 2.21.7 in `pom.xml`. Remove the overrides once a Boot release manages fixed versions. |
