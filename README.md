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

Cloudflare R2 is the selected private media destination, but R2 is not enabled on the Cloudflare account yet. No bucket or OAFLIX API Worker is deployed. Video and cover upload, private asset playback, and final movie approval remain unavailable until R2 is enabled and the Worker is implemented and tested. Existing Viewer playback continues to use its current Supabase Storage path.

## OAFLIX LEARN limitations

Course authoring and the protected course data model are in place. Learner-facing course delivery, secure quiz grading, lesson completion tracking and automatic certificate issuance still require the Viewer-side learning experience and trusted server-side completion workflow. Certificates cannot be issued directly by browser clients.

## Still to complete before production launch

1. Enable R2 in the Cloudflare Dashboard without enabling a paid plan or automatic upgrade.
2. Implement and deploy the private R2 multipart upload and authorized playback Worker.
3. Complete dual-source playback compatibility testing before any Viewer media migration.
4. Finish the learner-facing OAFLIX LEARN experience, assessment grading and certificate issuance workflow.
5. Complete device/browser testing and configure the final Cloudflare Pages deployment.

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
