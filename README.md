# OAFLIX Studio

OAFLIX Studio is the creator and administration workspace for OAFLIX. It is a separate web application sharing the existing Supabase authentication and Viewer data.

## Current implementation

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
- Additive Studio RLS foundation and immutable submission revision storage.
- GitHub Actions checks for JavaScript syntax and patch hygiene.

## Storage status

Cloudflare R2 is the selected private media destination, but R2 is not enabled on the Cloudflare account yet. No bucket or OAFLIX API Worker is deployed. The media upload and asset playback controls remain intentionally unavailable until R2 is enabled and the Worker is implemented and tested. Existing Viewer playback continues to use its current Supabase Storage path.

## Still to complete before production launch

1. Enable R2 in the Cloudflare Dashboard without enabling a paid plan or automatic upgrade.
2. Implement and deploy the private R2 multipart upload and authorized playback Worker.
3. Complete dual-source playback compatibility testing before any Viewer media migration.
4. Build OAFLIX LEARN course, lesson, assessment and certificate management.
5. Build archive/restore with preserved movie IDs, engagement history and a verified backup strategy.
6. Complete device/browser testing and configure the final Cloudflare Pages deployment.

## Security safeguards

- Studio permissions are isolated from legacy Viewer roles.
- Viewer accounts are not automatically granted Studio access.
- Unpublished media remains private.
- No service-role keys or Cloudflare secrets are shipped to the browser.
- Moderator access is limited to assigned submissions; moderators cannot approve or publish.
- Do not delete existing media until a verified backup and restore process exists.
- No automatic paid upgrade is enabled.

## Local preview

Serve this directory with a static HTTP server and open index.html. Backend access requires the configured Supabase project and a valid Studio membership.
