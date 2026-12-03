# Upgrade and rollback

Reviewed learning adds Flyway V6 without editing earlier migrations. Upgrade software and schema together. Take a PostgreSQL backup and retain the old application, native/runtime artifact manifests and model configuration before the first launch. Software packages deliberately exclude database contents and credentials.

1. Wait until Management shows zero active and queued requests. Stop or restart through the owned launcher/admin control. Stop does not stop the shared PostgreSQL server.
2. Back up the application database using your PostgreSQL backup policy. Verify the backup is readable; store it privately outside the release directory.
3. Extract the new package into a fresh folder, verify its transport checksum and run `start-portable.ps1 -VerifyIntegrity -PlanOnly`. Preserve the original extraction as the previous version.
4. Configure application database credentials on the target, select verified model files, and update saved administration paths when relocating. PostgreSQL administrator credentials are used only by the explicit database setup command. Initial application administrator seed credentials are separate and required on the first boot of a fresh application database.
5. Start the application. Flyway upgrades the existing application schema to V6. Check migration logs, guest chat, administrator access, Configuration readiness and Learning switches. Capture/examples/training default off.
6. Smoke test a synthetic request and opt-in review if desired. Confirm history retains capture provenance and corrected output is not silently substituted for the original message.

The compact runtime has no compiler and is created on the build machine. Source developers still use the full pinned JDK and Node to rebuild artifacts. Installed operators use the packaged Java runtime and Spring-served UI at port 8080.

## Rollback

Do not remove rows from Flyway history or edit an applied V6 migration. Older application versions may not understand V6 or its new metadata. A full rollback uses the previous software/configuration plus a verified pre-upgrade database backup restored into an explicitly selected application database. Restoring over a live database loses post-backup writes and requires a separately approved recovery operation; first test restoration in an isolated database. PostgreSQL server upgrades or shared database changes are not part of application rollback.

Model rollback is independent: the previous GGUF remains on disk and can be selected/activated through Configuration. Runtime identity changes invalidate exact cache identities. Optional trained outputs remain candidates; the application does not activate them after questions or after training jobs.

If review/capture must be suspended, turn those switches off. Owners can still withdraw existing feedback, and administrators can archive it. Revoked dataset downloads are denied; operators must stop using any already downloaded copies. Immutable audit/review records intentionally remain for accountability.
