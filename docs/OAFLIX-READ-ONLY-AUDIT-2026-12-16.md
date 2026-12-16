# OAFLIX Content Platform — Read-only Architecture & Security Audit
Date: 16 December 2026
Status: First focused audit pass complete; no production changes made.

## Scope inspected
- Supabase project `ucmjkynbsuwvaqtfzrcq` (ACTIVE_HEALTHY, PostgreSQL 17.12).
- Public and storage RLS policy catalog, relevant constraints, functions and triggers.
- `movies`, `movie_submissions`, course tables, audit and membership structures.
- Private storage bucket metadata and storage object policies.
- Active Edge Functions: `oaflix-send-push`, `vidara-management`, `delete-account`.
- Studio `MainActivity.kt`, Viewer `OaflixApi.kt` and Viewer catalogue publishing notes.

This is a focused audit of the content/release/asset/role paths, not a claim that every table, policy, UI screen, dependency or operational quota has been exhaustively tested.

## Confirmed existing foundations
- The existing `movies` catalogue and `movie_submissions` workflow already support metadata, approval, requested/approved release timestamps, private media paths, playback/subtitle/audio tracks, parent links, season/episode/part numbering and stable movie IDs.
- Existing content relationships support `series` → `episode` and `movie` → `movie_part`. The `movies.parent_content_id` FK is RESTRICT; the submission-side parent links use SET NULL.
- Studio already has creator/moderator/super-admin membership checks, assignments, notifications, course structures, audit logs, archives and review flows. Extend these instead of creating parallel systems.
- The private `oaflix-media` bucket exists. Its current allowed MIME types are MP4, WebM, QuickTime and common image formats; its configured file size limit is null. Do not loosen or migrate this bucket without a separately reviewed upload design.
- The Viewer app uses the existing movie IDs for likes, progress, history, notifications and downloads. Its API signs private Storage object URLs using the viewer session.
- No deployed R2 Worker/bucket was established by this audit. The repository documentation describes it as planned only.

## Findings requiring remediation/design

### P0 — Parent series release embargo is not enforced end-to-end
- The current Viewer API derives embargo state from the episode row's own `release_date`; it does not resolve the parent series release date when calculating availability.
- The current Storage SELECT policy for movie video objects checks `is_published`, `moderation_status` and the child row's own `release_date`, but does not check the parent series' release timestamp.
- The current push Edge Function checks a movie's own `release_date` before dispatching its notification; it does not check a parent series release date.
- Therefore an episode with an earlier release timestamp can become playable/eligible for download or have a release notification dispatched before its parent series is released. UI-only checks are insufficient.
- Required invariant: effective release timestamp for an episode is `GREATEST(parent.release_date, episode.release_date)` with explicit handling for NULL; parent must be an approved, published series. Enforce consistently in catalogue visibility, Storage signed-URL creation/object authorization, notification dispatch and download initiation/recording. Publish Now on a child must never override the parent gate.
- Add regression tests for parent future / child past, parent past / child future, null timestamps, unpublished parent, changed parent date after child approval and direct object URL attempts.

### P0 — Scheduled approval currently marks rows published immediately
- `admin_review_movie_submission` inserts/upserts approved catalogue rows with `is_published=true` even when the computed `release_date` is in the future. It sets `status='upcoming'` for future-dated rows, but the published flag is still true.
- The Viewer catalogue query filters only `is_published=true` and `moderation_status='approved'`; it does not filter future dates in SQL. The client later marks own-date embargoed items and withholds the video URL, but the catalogue row and metadata are already returned.
- Storage policy prevents a video object's signed URL only until its own release date; posters/trailers use a looser published/approved condition. Parent date is absent there too.
- Design one canonical server-side availability predicate and decide explicitly whether future releases should appear as announced/upcoming metadata while remaining unplayable. Do not conflate approval, publication/listing, release and playability.
- Publish Now should be a separate audited Super Admin operation that updates release state and notifications atomically, and must still respect parent-series embargo.

### P1 — Legacy content-type constraints do not cover the six agreed categories
- Both `movies` and `movie_submissions` currently constrain `content_type` to `movie`, `series`, `episode`, `documentary`, `short_film`, `movie_part`.
- There are no current values for `animation`, `short_clip`, `course` or `sermon` in those constraints. Courses already have separate `studio_courses`, modules, lessons, assessments, enrollments and certificates.
- Implement a compatibility mapping and schema plan before adding values. Keep legacy `episode` and `movie_part` relationships and stable IDs. Decide whether Animation is a presentation/genre attribute or a first-class content type; model Shorts and Sermons distinctly; do not force Courses into the movies table if the existing course domain already models them.

### P1 — Push delivery is not a reusable AI/job-processing service
- `oaflix-send-push` has `verify_jwt=false`, but its handler requires a high-entropy `x-oaflix-push-secret`, validates queue IDs, claims queued rows and uses service-role access internally. Keep that webhook boundary private; do not repurpose it for arbitrary analysis jobs.
- It verifies current publication and own release date only; add parent gating to its release-notification decision.
- `vidara-management` is an authenticated, membership-checked integration with an external Vidara API and a configured provider secret. It is not a free/open-source AI runtime and must not be used for AI analysis or transcoding under the agreed zero-paid-cost rule.
- No AI job runner, local model runtime, queue worker or R2 deployment was verified. The free-only plan therefore needs a separate runtime/capacity decision before promising automated analysis. No paid fallback or automatic upgrade.

### P1 — Policy duplication and review needed
- Supabase security checks report multiple permissive policies on several exposed tables, including `movies`, `movie_views`, `user_roles`, course tables and `video_intros`. PostgreSQL ORs permissive policies, so duplicated policies can broaden access unexpectedly and make later changes difficult to reason about.
- Storage has overlapping upload/delete/read policies for the same `oaflix-media` bucket and Studio paths. Consolidate only after policy-by-policy behavior tests; avoid broadening creator/moderator access.
- `publisher_invitations` and `push_notification_outbox` have RLS enabled with no table policies. This may be intentional if all access is through narrowly granted RPC/service-role paths; verify grants and RPC boundaries before changing.
- Preserve the Studio role model: active `studio_memberships` roles and server-side permission functions are authoritative. Never trust UI-only role checks or user-editable metadata for authorization.

### P2 — Storage and performance guardrails
- `oaflix-media` is private and currently has no bucket-level file size limit. Before enabling AI uploads/derived clips, define per-role limits, supported formats, duration/resolution limits, quota accounting, retention and cleanup. Keep existing video paths intact.
- Supabase checks also surfaced unindexed foreign keys and unused-index notices. These are not a reason to change indexes blindly; validate query plans and workload before optimization.
- Multiple-permissive-policy warnings should be resolved with explicit tests, not by deleting policies wholesale.

## Recommended implementation sequence after architecture review
1. Define the canonical release predicate and tests, including parent series gate.
2. Design a single audited Publish Now RPC and notification behavior.
3. Define compatibility schema/API mapping for the six Studio choices and existing course domain.
4. Design Shorts as human-approved derivative assets with ownership/distribution rights and private storage.
5. Select a zero-cost AI runtime only if actual free compute is available; otherwise queue/pause jobs. Keep analysis outputs as drafts with evidence/confidence and manual approval.
6. Consolidate RLS/storage policies with role-matrix tests.
7. Implement Studio UI and Viewer Shorts/catalogue changes in separate staged commits; build and regression-test both apps before release.

## Safety boundary
This audit was read-only. No production database schema, RLS policy, Storage object, Edge Function, Worker, APK or live app behavior was changed. No new service, paid provider, project or bucket was created.


### P1 — Exposed SECURITY DEFINER RPC grants need explicit review
- Supabase security checks returned no critical findings, but reported 6 `SECURITY DEFINER` functions callable by `anon` and 22 callable by `authenticated` through the exposed `public` RPC schema. The list includes internal notification trigger functions as well as intentionally callable admin RPCs.
- This is not proof of an exploitable privilege escalation: some callable functions enforce role checks internally, and some are trigger helpers that should not be API entry points at all. However, every function must be classified as (a) intentionally callable and internally authorized, (b) trigger-only/internal, or (c) service-only. Revoke default/public EXECUTE or move internal functions to a non-exposed schema where appropriate, while preserving the app's legitimate RPC contracts.
- Do not mass-revoke or change function security modes before checking Studio/Viewer call sites and trigger dependencies. Test anonymous, ordinary viewer, creator, moderator, publisher and Super Admin identities against every retained RPC.
- The project also reports leaked-password protection disabled. This is a separate Auth hardening recommendation and should be reviewed with the account owner before changing sign-in behavior.


## Verification addendum — 16 December 2026, 09:00 WAT

A second focused pass queried the live policy catalog and retrieved the deployed `oaflix-send-push` source.

### Confirmed release-control gaps
- The live Storage policy named `OAFLIX users read authorized media` grants video-object SELECT when the matching movie is published, approved and its own `release_date` is null or elapsed. It does not join or check `parent_content_id` for a series release gate.
- The same policy grants poster/trailer SELECT for published and approved rows without any release-date check. This is a separate early-metadata exposure to decide deliberately (upcoming artwork may be intended, but must not reveal restricted assets).
- The deployed `oaflix-send-push` function (version 6, JWT verification disabled) does check a viewer movie's `is_published`, `moderation_status` and own `release_date`, but its query does not fetch `parent_content_id` or the parent series release state. It can therefore dispatch an episode notification before the parent series release date.
- Its webhook boundary is a high-entropy `x-oaflix-push-secret`, queue-ID validation and service-role access. Keep that endpoint private; do not reuse it as an AI job endpoint.
- The `movies` and `movie_submissions` CHECK constraints both still enumerate only `movie`, `series`, `episode`, `documentary`, `short_film`, `movie_part`. They do not yet accept the new requested categories.
- `oaflix-media` remains private and has no configured bucket-level file size limit. Upload quotas and derived-asset limits must be designed before enabling analysis outputs.

### Important permission-audit qualification
The first-pass note about callable SECURITY DEFINER RPC counts is a Supabase advisor warning, not a completed per-function grant inventory. A later exploratory SQL query did not correctly resolve PostgreSQL routine grant identities, so its empty grant arrays must not be interpreted as evidence that no grants exist. Before any permission change, query `pg_proc.proacl` / `aclexplode` for exact EXECUTE privileges and cross-check trigger dependencies and app RPC call sites. No blanket revoke is safe.

### Immediate remediation design
1. Define one canonical server-side function/predicate for effective release eligibility, resolving parent series and checking that it is published and approved.
2. Use that same predicate in Viewer catalogue/playback URL issuance, Storage object access, download authorization and push queue dispatch.
3. Keep upcoming catalogue metadata as a separately explicit product decision; do not expose video/audio/subtitle assets early.
4. Implement Publish Now as a separately authorized, audited operation. It must reject or defer a child episode when its parent series is not yet released.
5. Validate with direct object URL attempts and role-matrix tests, not only UI tests.

No production changes were made during this verification pass.


## Implementation update — 16 December 2026

The first P0 parent-series embargo remediation has now been implemented:
- Added `public.oaflix_movie_is_playable(uuid)` as a stable server-side predicate. It requires the episode itself and its parent series to be approved, published and within their release windows.
- Replaced the authenticated Storage SELECT policy for `oaflix-media` to apply that predicate to main video, alternate playback renditions, subtitle tracks and audio tracks. Existing admin, publisher-own-folder, poster and trailer access branches were preserved.
- Replaced the Viewer download INSERT policy so a viewer can only record a download for a currently playable title.
- Applied the migration to Supabase project `ucmjkynbsuwvaqtfzrcq`. Structural checks passed, and the Supabase critical-security issue query returned no findings.
- Updated Viewer `OaflixApi.movies()` to resolve its self-referenced parent series and mark an episode unavailable when the parent is missing, unpublished, unapproved or not yet released. Android release workflow is running; its APK is not yet verified.
- Updated and deployed `oaflix-send-push` Edge Function version 7. Episode release notifications are rescheduled to the parent series release time, or skipped when the parent is absent/unavailable.

### Remaining work — not represented as complete
- Publish Now for already approved/scheduled catalogue items needs its own audited RPC and explicit role checks; the current review RPC only handles the submission approval path.
- Studio UI still exposes only Movie and Series episode in the creator submission type selector. The six-category UX and the existing course workflow need an integrated design.
- Animation, Short clips and Sermons need compatible schema and Viewer presentation; Courses should continue to use the existing `studio_courses` domain.
- Dedicated Shorts feed, clip candidates, AI analysis job/result records, manual review screens and local/free processing runtime are not implemented.
- The broader RPC grant inventory, all table/policy paths and role-matrix testing remain incomplete.

No claim is made that the full OAFLIX content platform is finished.


## Build verification update — 16 December 2026

- Studio production-signed Android build completed successfully for commit `5055c76bc0ce58e9aa940fb3bd7d1249b9bd310a`; release `studio-android-build-184` was published with APK signature/package verification completed.
- Viewer signed release build completed successfully for commit `9daf4bcf20aa29eab5fb5b5ff38b4a5e7d131d0a`; release `v1.3.35` was published after APK verification.
- A subsequent Viewer commit adds dedicated Animation and Sermons home rails; its release workflow is still running and must be checked separately before distributing that build.
- Studio submission UI now includes Movie, Series, Episode in a Series, Movie Part, Animation, Short Clip and Sermon. Courses remain in the existing OAFLIX Learn course/module/lesson system rather than being duplicated as movie submissions.
- The database allow-list and existing `admin_review_movie_submission` RPC now accept Animation, Short Clip and Sermon. The Publish Now action is present in the Studio UI and calls a role-checked, audited RPC.

AI analysis and AI-generated Shorts candidate processing are intentionally not marked complete. The requested provider/runtime decision is deferred until the user discussion; no paid API or paid fallback has been added. Full role-matrix and device-level regression testing also remains necessary.
