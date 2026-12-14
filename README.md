# OAFLIX Studio

OAFLIX Studio is the creator and administration workspace for the OAFLIX platform. It is a separate application that shares the existing Supabase authentication and platform data with OAFLIX Viewer.

## Development status

The `foundation/studio-shell` branch contains the first responsive UI shell:
- Dark graphite interface with OAFLIX red accents.
- Responsive desktop sidebar and mobile navigation drawer.
- Initial routes for Overview, Content Library, Upload, Reviews, Publishing, Media Library, OAFLIX LEARN, Creators & Users, Analytics, Archive & Restore, and Settings.
- Explicit setup states instead of fabricated live metrics or mock records.

This branch is a development foundation, not a production-ready or deployed Studio.

## Integration safeguards

- Keep existing Viewer authentication and user identities intact.
- Preserve the current `admin`, `publisher`, and `viewer` behavior while introducing Studio-specific authorization.
- Do not grant Moderator publishing or role-management capabilities.
- Enforce authorization in database policies and trusted server-side endpoints, not only in the interface.
- Keep unpublished media private.
- Keep the existing Supabase Storage playback path working until an R2 compatibility path is implemented and tested.
- Do not expose Supabase service-role credentials or Cloudflare secrets in browser code.
- Archive content without deleting its movie ID or engagement history.
- Do not remove existing media until a verified backup/restore process exists.

## Planned foundation

1. Additive database migration for Studio identities, creator profiles, assignments, revisions, review records and audit events.
2. Authorization helpers and RLS policies with backward compatibility for Viewer.
3. Cloudflare Worker API for R2 upload authorization and private playback.
4. Studio feature modules and live data integration.
5. Viewer compatibility testing, upload/playback tests and deployment checks.

## Local preview

Serve this directory with any static HTTP server and open `index.html`. The current UI shell uses plain HTML, CSS and JavaScript modules. Backend features are intentionally not enabled until their database and server-side permission layers are ready.
