# OAFLIX Studio + Viewer — Agreed Content Platform Specification
Status: agreed scope and architecture review baseline; implementation not started.
Date: 16 December 2026

## Confirmed decisions
- AI analysis: FULL.
- AI-generated results require MANUAL creator/admin review and approval before becoming authoritative or public.
- Shorts: AI SUGGESTS clips; a human previews, edits and approves. Never auto-publish.
- Cost policy: ZERO paid AI APIs, paid per-analysis services, paid add-ons, automatic upgrades or unapproved charges. Prefer open-source tools and existing infrastructure. Queue or pause safely when free compute/storage is unavailable; never silently incur charges.
- Preserve existing Viewer accounts, authentication, movie IDs, likes, watch progress/history, reminders, notifications, playback and downloads.
- No production schema, policy, storage, Worker or app changes until the architecture and migration plan are approved.
- Studio and Viewer remain separate Android apps using the existing shared OAFLIX Supabase project.

## Six Studio content choices
1. Movies — single movie or linked multi-part movie.
2. Series — parent series, seasons and episodes.
3. Animation — animated standalone titles or animated series/episodes.
4. Short clips.
5. Courses — courses, modules, lessons and progress.
6. Sermons — individual sermons and optional collections/series.

Replace the user-facing label “Series episode” with “Series” where it is the content category/entry point; retain episode records, numbering and parent-child relationships internally.

The current movies and movie_submissions content_type constraints include movie, series, episode, documentary, short_film and movie_part. A compatibility migration is required for the six user-facing types. Do not rename the legacy movies table or break Viewer queries.

## Publishing and scheduling
- Admin can Publish Now for previously approved/scheduled content, with confirmation, authorization and audit logging.
- Keep Publish Now distinct from scheduling.
- A series parent release date gates all child episodes.
- Effective episode availability is the later of parent series release time and episode release time.
- Enforce the gate server-side for listing, playback, downloads and direct asset access; UI hiding alone is insufficient.
- Publish Now on an episode must not bypass an unreleased parent series.

## Viewer
- Add dedicated homepage section and destination named Shorts.
- Support vertical/horizontal clips; mobile-first full-screen vertical feed is preferred.
- Display approved publisher identity, captions, share/save/like and view metrics where supported by secure backend contracts.
- Viewer only receives approved, published and currently released content.

## Free AI Content Intelligence
Full analysis should propose: synopsis, short description, genre/keywords, scene summaries and timestamps, speech transcript/subtitle draft, content advisories (violence, smoking/tobacco, alcohol, strong language, sexual content, frightening/disturbing imagery and other OAFLIX-defined categories), evidence timestamps/confidence, suggested age classification, Shorts candidates, and basic media quality checks.

Preferred open-source components where compatible with existing infrastructure: FFmpeg, scene-detection tools, Whisper/Faster-Whisper-class speech recognition, and open-source/local vision and language models.

Human review rules:
- Generated metadata, subtitles, advisories and Shorts remain drafts until explicitly reviewed and approved.
- Distinguish detected, not detected and uncertain; absence of detection is not proof of absence.
- Do not claim definitive age certification or cast identity without evidence.
- Show evidence timestamps where possible.
- Analyse/clip only media the uploader is authorized to distribute.
- Keep original media; generated outputs are separate assets with provenance and review state.

Zero-cost safeguards:
- No paid AI APIs, paid per-minute analysis or paid transcoding/streaming products.
- Compute, storage and bandwidth quotas are finite; do not promise unlimited free processing.
- Use asynchronous jobs, resource limits, retry controls and queued/paused/failed states.
- Pause before quota overrun. Never auto-upgrade.
- If free compute is unavailable, leave jobs queued or offer manual handling; do not switch to a paid provider.
- The R2 Worker in the repository is documentation/planned API only; it is not deployed and no R2 bucket is provisioned.

## Architecture review — verified baseline
Repositories:
- Studio Android: trademonarchcodes/oaflix-studio, main.
- Viewer Android: tradem onarchcodes/oaflix-android, main.
- Studio is native Kotlin; main workflows live in android/app/src/main/java/com/devlyon/oaflixstudio/MainActivity.kt.
- Viewer is separate native Kotlin; key app/API files include MainActivity.kt and OaflixApi.kt.
- Studio build workflow: .github/workflows/android-apk.yml.

Shared backend:
- Supabase project OAFLIX, ref ucmjkynbsuwvaqtfzrcq, reported ACTIVE_HEALTHY, PostgreSQL 17.
- Shared private Supabase Storage bucket: oaflix-media.
- Existing apps use the same Supabase project and publishable client key. Never embed service-role credentials in either APK.
- Existing Edge Functions include oaflix-send-push, vidara-management and delete-account.
- oaflix-send-push is active with JWT verification disabled; inspect its internal auth/secret boundary before considering reuse. It is not assumed to be an AI job runner.
- workers/oaflix-api/README.md describes a planned R2 multipart upload/playback API and explicitly says the Worker is not deployed and no R2 bucket is provisioned.

Database and app contracts:
- public.movies is the Viewer catalogue. It currently stores publication metadata, media paths, playback/subtitle/audio tracks, content_type, parent_content_id, season/episode/part numbers and counters.
- public.movie_submissions stores creator submissions, review state, requested/approved release timestamps, parent relationships, metadata and pending media tracks.
- public.user_roles supports legacy admin/publisher/viewer roles.
- studio_memberships and Studio permission functions support super_admin, moderator and creator.
- Existing Viewer contracts include profiles, movie_likes, movie_reminders, movie_views, watch_progress, movie_downloads, viewer_notifications and push-device tables.
- Existing learning, review, archive and audit functionality should be inspected and reused rather than duplicated.
- RLS is enabled on inspected public tables. Every new table/view/function requires explicit least-privilege access design.
- Viewer loads approved/published movie rows and uses existing movie IDs for likes, reminders, progress/history, views, downloads and notifications.
- Existing series/episode and movie-part parent-child relationships already exist.
- Studio already has creator submission, moderator review, Super Admin publishing, scheduling, catalogue, learning, notifications, analytics and update workflows.
- Studio role authorization must remain backend/RLS/RPC authoritative; UI convenience role flags are not security controls.
- Current media uses private Supabase Storage. Do not migrate existing media or break playback while planning AI/Shorts assets.

## Required phases — not yet executed
1. Complete read-only audit of relevant tables, RLS, RPCs/triggers, storage policies, Edge Functions, app queries and release workflows.
2. Produce detailed schema/API/UI compatibility plan for all six types.
3. Design database-enforced parent/episode release invariants and tests.
4. Design AI job processing, runtime placement, quotas and retention within the zero-cost policy.
5. Implement Studio creator/admin UI and backend contracts.
6. Implement Viewer catalogue and Shorts UI with secure availability filters.
7. Test role permissions, publish/schedule overrides, parent gating, direct media access, AI review and Shorts approval.
8. Build both apps, regression-test login/playback/download/notifications and device layouts, then release only after verification.

## Status
This document records confirmed scope and verified architecture findings. It does not claim implementation. No production migration, policy, Edge Function, storage bucket, Worker deployment or app source change is authorized by this specification alone.


## Implementation status update — 16 December 2026
- Parent-series release embargo protection has been implemented in Supabase Storage read authorization, Viewer download-record insertion and the Viewer catalogue availability calculation.
- Push release notifications now check parent-series publication and release state (Edge Function version 7).
- Viewer Android release workflow is in progress; do not treat the updated APK as released until the workflow succeeds and the artifact is checked.
- API/provider selection for the AI analyzer is intentionally deferred to a later discussion. This does not change the agreed zero-paid-cost policy or manual approval requirement.
- The remaining Studio content-type UX, dedicated Shorts Viewer experience, Publish Now RPC for already-approved content, AI job workflow and comprehensive role/regression tests remain outstanding.
