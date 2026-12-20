# OAFLIX database management and recovery

Studio Super Admins can view the live PostgreSQL database size, application/Auth/storage metadata/system breakdown, separate Supabase Storage object bytes, and a manually configured capacity budget. The budget is not a provider disk or billing limit. Configure it to the actual database quota from the Supabase dashboard; do not use the media quota.

## Register and configure a backup destination

1. In the Supabase dashboard, create or choose a **separate project you own** with enough Storage capacity. Review plan and egress costs first. Create a private `oaflix-backups` Storage bucket with sufficient per-file and overall limits. Do not connect production apps to it.
2. In Studio > Database management, register its 20-character project reference and label. Select Manual or Daily. This is a record only; it cannot grant access or create a project.
3. On a trusted, private runner install supported versions of Python 3, psql (Postgres 17), Supabase CLI, Docker (for CLI dump) and rclone. Store credentials in a secret manager; never put them in Git, the app, logs, chat or the backup itself.
4. Set these runner environment variables:
   - `OAFLIX_BACKUP_PROJECT_REF`: exactly the registered destination reference.
   - `OAFLIX_SOURCE_DB_URL`: source session pooler (port 5432) or direct connection URI with `sslmode=verify-full`. Provide an appropriate trusted root certificate path in `OAFLIX_PG_SSL_ROOT_CERT`. Supabase CLI also needs the CA available in its private Docker runtime. Source credentials require database dump and private queue access. No destination PostgreSQL credentials are needed for a snapshot.
   - `OAFLIX_SOURCE_REGION`, `OAFLIX_DEST_REGION`: respective Supabase Storage S3 regions.
   - `OAFLIX_SOURCE_S3_KEY`, `OAFLIX_SOURCE_S3_SECRET`, `OAFLIX_DEST_S3_KEY`, `OAFLIX_DEST_S3_SECRET`: source/destination Storage S3 credentials, securely configured on the runner.
   - `OAFLIX_RCLONE_CRYPT_PASSWORD`, `OAFLIX_RCLONE_CRYPT_SALT`: independently generated rclone-obscured crypt passwords. Keep original encryption secrets securely off both projects; loss makes the backups unrecoverable.
   - `OAFLIX_MAINTENANCE_CONFIRMED=yes` **only** for a real quiescent maintenance window (all DB writers, uploads and automated jobs paused by the operator). CLI role/schema/data dumps and media are separate operations, not a single distributed transaction.
5. Request a backup in Studio, then run `python3 scripts/database_backup_runner.py` on the configured runner. Daily mode can use a private scheduler in that maintenance window; the runner queues at most one daily operation per destination. Use one runner invocation at a time, with a monitoring alert on missed/failed jobs. The script does not pause any service itself. No cloud runner is provisioned or enabled by this code.
6. The runner creates an immutable-by-convention, run-ID-scoped **encrypted** snapshot in destination Storage. It verifies each uploaded file against the plaintext source using rclone download checks before recording `snapshot_verified`. SQL roles/schema/data and current Storage objects are included; the manifest has SQL hashes and bucket counts/visibility. The project reference constrains the fixed HTTPS destination; registry entries alone cannot direct credentials or transfers. It never deletes source data, automatically switches backend, or writes production restore commands. Failed partial snapshots are not counted as verified.
7. Backups consume destination Storage quota; monitor costs. Use retention and object protection appropriate to the plan, do not automatically delete the only verified snapshot, and protect the backup project and encryption keys independently. A verified transfer is not a tested restore.

## Recovery (operator controlled)

A snapshot is **not a live database replica**. A backup project may hold the encrypted snapshots and also host a future independently restored PostgreSQL instance. A registered destination is never automatically promoted. Open “Managed backups & restore” in Studio for native provider tools where your plan supports them.

Use an isolated clean Supabase recovery project, never the active project. Follow the official [CLI backup/restore guide](https://supabase.com/docs/guides/platform/migrating-within-supabase/backup-restore) for roles/schema/data and migration history; keep network callbacks and jobs disabled during recovery. Restore the media via Storage S3/API using the encrypted snapshot, bucket metadata and checksums (do not manually write storage.objects). Verify account login, content relationships, permissions, media, publishing and background jobs. Separately inventory and restore project Auth/provider settings, Edge Functions sources and secrets, Realtime settings, configuration, external integrations, encryption keys and app release configuration. Managed [restore to a new project](https://supabase.com/docs/guides/platform/clone-project) is plan-dependent and does not copy Storage objects or all settings.

Before cutover, freeze source writes, take a final consistent snapshot, confirm the recovery point and restore, rotate/reconfigure credentials, validate all apps and publish a separately approved coordinated backend change. Maintain a rollback plan. A live replica or seamless capacity extension is not enabled by this release.

## Verification

Private data tables enable RLS and revoke client access. The public security-invoker RPC forwards to an RLS-bypassing helper only in the non-exposed existing private schema; the helper requires an active Super Admin on every call. Registered project references are not trusted as credentials, and client access cannot forge run statuses. Only the trusted runner can set verified state. The runner and live restoration need end-to-end rehearsal with a real secondary project before relying on this feature.
