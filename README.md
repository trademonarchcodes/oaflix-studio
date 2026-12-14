# OAFLIX Studio

OAFLIX Studio is the creator and administration workspace for OAFLIX. It is a separate web application sharing the existing Supabase authentication and Viewer data.

## Implemented and database-verified

- Premium dark responsive workspace with desktop sidebar and mobile drawer.
- Supabase sign-in using existing OAFLIX accounts; access is gated by a separate Studio membership.
- Role-aware navigation for Super Admin, Moderator and Creator.
- Live overview metrics and recent submissions.
- Content Library connected to the existing Viewer catalogue.
- Creator metadata drafts saved to the existing movie submissions table.
- Review queue connected to the existing secure review RPC; approval is blocked until both video and cover assets exist.
- Publishing controls for approved titles.
- Analytics connected to the existing Viewer engagement RPCs.
- Super Admin membership management for existing OAFLIX accounts.
- Reversible movie archive and restore. The movie row, ID, metadata, engagement history and media object are preserved; archive only hides the title from Viewer.
- OAFLIX LEARN course, module, lesson and assessment-outline authoring with role-based RLS. Creators can prepare and submit courses; only Super Admins can publish.
- Course enrollment and certificate registry tables with restricted certificate issuance privileges.
- GitHub Actions checks for JavaScript syntax and patch hygiene.

## Storage status

Studio movie and artwork uploads now use the existing private Supabase Storage bucket `oaflix-media`. The new Storage RLS policies are additive and limited to paths under `<user-id>/studio/`; they do not grant Studio users access to legacy Viewer media folders. Creators and Super Admins can upload to their own Studio folder, creators can read/manage their own Studio assets, and Super Admins can browse/manage Studio assets across creators.

- Video uploads use resumable TUS transfers with live progress and retry support.
- A submission is only moved into the review queue after both artwork and video uploads complete.
- Failed paired uploads attempt to remove any completed partial asset while retaining the metadata draft.
- The app enforces a 50 MB per-file ceiling (and 10 MB for artwork) to remain compatible with the Supabase Free plan limit. Actual project/global limits may be lower.
- Supabase Free currently includes 1 GB storage and 5 GB cached plus 5 GB uncached egress. These are shared project/organization quotas, not dedicated Studio allowances. Monitor usage; no paid plan or automatic upgrade is enabled.
- Existing Viewer media paths and access policies remain unchanged. Newly approved titles retain their storage object paths in the same bucket so Viewer playback can authorize published assets using its existing movie-based policy.

Full-length movie uploads may exceed the Free plan's 50 MB per-file limit and are therefore not supported on this no-upgrade setup. This is suitable for posters, trailers, previews and compressed short-form videos, not an unrestricted full-film library.

## OAFLIX LEARN limitations

Course authoring and the protected course data model are in place. Learner-facing course delivery, secure quiz grading, lesson completion tracking and automatic certificate issuance still require the Viewer-side learning experience and trusted server-side completion workflow. Certificates cannot be issued directly by browser clients.

## Still to complete before production launch

1. Complete real browser/device tests for the new resumable Supabase upload and Viewer playback path.
2. Add a storage-usage dashboard and hard-stop behavior based on actual project quota, not a guessed quota.
3. Finish the learner-facing OAFLIX LEARN experience, assessment grading and certificate issuance workflow.
4. Complete device/browser testing and configure the final Cloudflare Pages deployment.

## Security safeguards

- Studio permissions are isolated from legacy Viewer roles.
- Viewer accounts are not automatically granted Studio access.
- Unpublished media remains private.
- No service-role keys or Cloudflare secrets are shipped to the browser.
- Moderator access is limited to assigned submissions; moderators cannot approve or publish.
- Archive and restore preserve existing media and engagement records; no archive action deletes storage objects.
- No automatic paid upgrade is enabled.

## Local preview

Serve this directory with a static HTTP server and open index.html. Backend access requires the configured Supabase project and a valid Studio membership.
