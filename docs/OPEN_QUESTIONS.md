# Open Questions

Decisions that need human input (spec section 12) or that deviate from the spec. Each entry records the temporary assumption in effect.

| # | Question | Status | Temporary assumption / decision |
| :--- | :--- | :--- | :--- |
| 1 | Spring Boot version: spec fixes 3.2.x. | **Decided** (2026-10-17, project owner) | Spring Boot 4.1.x (Framework 7, Security 7, Hibernate 7, Jackson 3). Both 3.2 and 3.5 are out of OSS support (3.5's last OSS release was 3.5.16, June 2026), and a CRITICAL Spring Framework CVE (CVE-2026-47884) is fixed only in 7.0.9. Spec section 2 should be amended to "4.1.x". |
| 2 | Maven version: wrapper shipped 3.9.11, spec says 3.9.6. | **Decided** (2026-10-17, project owner) | Use the latest stable Maven, 3.10.0 (Maven 4 is still RC). Wrapper pinned to 3.10.0; enforcer requires `[3.10.0,4)`. Spring Boot 3.5 needs Maven 3.6.3+. |
| 3 | Testcontainers version. | Decided | 2.0.5, now managed by the Spring Boot 4.1 BOM (no override). |
| 4 | Where encryption keys live in production (KMS, Vault, ...). | Open | `PHI_ENCRYPTION_KEY` and `JWT_SECRET` from environment variables. PHI encryption goes through the `KeyProvider` interface (`EnvironmentKeyProvider`, key version 1), so a KMS-backed provider can replace it without touching entities. Every stored value starts with its key version byte; rotation means adding version 2 to the provider and re-encrypting rows in a background job (not built yet). |
| 5 | Retention periods and right-to-erasure process. | Open (legal input needed) | Soft delete only; no purge job. |
| 6 | Cloud BAA. | Open | None assumed. No third-party service receives user data. |
| 7 | Hosting and deployment targets for dev and prod. | **Decided** (2026-10-17, project owner) | Vercel, as containers (`Dockerfile.vercel`), one Vercel project per environment, deployed by GitLab CI. |
| 8 | BAA with Vercel (Pro click-through or Enterprise) before prod handles PHI. Spec section 12 requires a human to sign or assume a BAA. | Open | No BAA assumed. Prod must not receive real PHI until one is in place. |
| 9 | PostgreSQL provider for dev and prod (must support `btree_gist`; prod provider must sign a BAA). | **Decided** (2026-10-27, project owner) | Neon, one project per environment (`docs/DEPLOYMENT.md`). Prod waits for the Scale plan with HIPAA and an accepted BAA (#6). |
| 10 | Dependency scanning: spec names OWASP Dependency-Check or Dependabot. | Decided | Trivy scans the built image (OS packages and every bundled jar) and the repo (secrets, Dockerfile misconfiguration) on every pipeline. Dependabot is GitHub-only and this repo is on GitLab. |
| 11 | JVM cold start on Vercel after idle scale-down. | Open | Accept a few seconds on first request. Revisit with Spring AOT / CDS if testers report it. |
| 12 | Boot 4.1.1 manages Tomcat 11.0.24, Jackson 3.1.5 and Jackson 2.21.5, which have known HIGH/CRITICAL CVEs. | Decided | Overridden to Tomcat 11.0.26, Jackson 3.1.7 and Jackson 2 BOM 2.21.7 in `pom.xml`. Remove the overrides once a Boot release manages fixed versions. |
| 13 | PostgreSQL version: spec fixes 16. | **Decided** (2026-10-27, project owner) | PostgreSQL 18 (community support until about Nov 2030; 16 ends Nov 2028). Neon cannot change a project's major version in place, so choosing it while the databases are empty avoids a later migration of live PHI. Spec section 2 should be amended to "PostgreSQL 18". |
| 14 | How admins hand initial passwords to new providers/admins. | Open | The admin sets an initial password and shares it out of band. No forced change on first login and no email invitation yet; add a set-password-on-first-login or invite flow before prod. |
| 15 | Access tokens after suspension or role change. | Open | Access tokens stay valid until they expire (at most 15 minutes); refresh is refused immediately. Immediate revocation would need a database check per request. |
| 16 | MFA for PROVIDER and ADMIN (spec 6). | Open (TODO) | Not implemented, and nothing pretends it is: `mfa_enabled` is unused. Planned for Phase 7 if time allows. |
| 17 | Row-level security on `appointments` and `patient_profiles` (spec 7). | Partly done | `patient_profiles`: V5, owner or admin only; caller set per transaction by `RowSecurityTransactionManager` (see `DATABASE.md`). `appointments`: Phase 6. Service-layer checks remain the primary control. |
| 18 | Time zone of provider schedules (the spec's `provider_schedules` has local times but no zone). | Decided (agent, safest default) | Added `provider_profiles.time_zone` (V4, IANA id, default `UTC`, set by the admin). Booking in Phase 6 places a slot in the provider's zone. |
| 19 | Names: the schema has no display name for providers or patients, so the provider directory shows only specialty and experience. | Open | No names stored. Adding a name column is a schema decision for the owner (it is personal data, and for patients PHI-adjacent). |
| 20 | Who edits provider profiles. | Open | Admins only, because license and NPI numbers are credentials an admin verifies. Providers manage their own schedules. A provider self-edit of non-credential fields can be added later. |
| 21 | Provider access to patient profiles. | Open | None yet (403). Phase 6 can grant a provider read access to the profiles of patients with an appointment with them, in both the service layer and the RLS policy. |
