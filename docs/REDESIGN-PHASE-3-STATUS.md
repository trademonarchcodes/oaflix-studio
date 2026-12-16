# OAFLIX Studio dashboard redesign — implementation status

Branch: `main`

The Studio-only redesign is actively being implemented in place. This is a progress record, not a claim that every screen or regression check is complete.

## Implemented

- Reworked the Super Admin overview into an OAFLIX creator-platform command centre.
- Added Super Admin-only Audience & Views analytics using existing `movie_views` events written by OAFLIX Viewer.
- Analytics distinguishes distinct signed-in Viewer accounts from total recorded movie-view events, includes average views per viewer, a seven-day trend and top-viewed titles.
- Improved analytics pagination so datasets larger than one page are read even when an exact count header is unavailable.
- Added role-specific overview content for Super Admins, Moderators and Creators.
- Kept responsive navigation: a left sidebar on wide layouts and bottom navigation on phones.
- Added a complete set of role-aware quick destinations inside the More screen, so phone users can reach Analytics, Catalogue, Reviews, Creator Management, Applications, Feedback and Genres without needing a wide-screen sidebar.
- Added a searchable published-content catalogue with live filtering by title, producer, format and synopsis.
- Enriched published-title cards with synopsis, format, producer, release date and direct metadata-edit controls.
- Improved Creator submission cards with clearer project hierarchy and status treatment.
- Retained existing review, upload, course/learning, notification, creator membership, app-update and authentication operations.

## Architecture and safety boundaries

- These changes are limited to `trademonarchcodes/oaflix-studio`.
- OAFLIX Viewer source and release pipeline have not been modified.
- No Supabase schema, tables, columns, policies, storage buckets or records were changed for this UI work.
- No synthetic community activity, audience numbers, posts or testimonials were introduced. The current schema does not expose a creator social-feed data source, so a live social feed must not be fabricated.
- Creator applications remain separate from Studio memberships. Verifying an application does not create or activate a Creator account; the separate Creator registration and manual membership activation flow remains intact.
- Existing upload and review backend operations have been retained.

## Remaining work before calling the redesign complete

- Continue the visual pass over the submission form, media selection/progress states, review queue, Creator Management, Genres, Learning, Notifications and app-update screens.
- Improve creator and moderator list/detail experiences while preserving existing role permissions.
- Finish tablet/wide-screen spacing and accessibility checks.
- Run the latest Android compile and production-signed release workflow, then inspect its result.
- Perform role-by-role navigation and data-access regression checks.

## Build status

- The previous analytics-only source revision passed compile, signing verification and official release publication.
- Newer dashboard/catalogue commits are queued or running through the production build workflow. They must pass compile and signing verification before their APK is distributed.


## Dashboard reference rebuild — 16 December 2026

Work is now being carried on the isolated `redesign/dashboard-rebuild` branch and tracked in draft PR #14.

### Implemented in this pass

- Replaced the prior overview composition with separate Super Admin, Moderator and Creator dashboard entry points.
- Added OAFLIX's existing embedded official brand artwork to the top bar and navigation.
- Reworked the dashboard palette to the supplied black / charcoal / OAFLIX-red direction.
- Enabled a slide-out navigation drawer for all roles on compact screens and a persistent sidebar on wide screens.
- Expanded role-specific navigation using only destinations already supported by the application.
- Added database-backed Super Admin metrics: distinct signed-in viewers, active creator memberships, published movie/series titles and summed recorded view counters.
- Added Creator dashboard metrics from the existing `studio_creator_analytics` RPC and the creator's own submission records.
- Kept approved submissions distinct from actually published titles.
- Added creator submission status distribution using the real status values returned for the creator's own records.
- Added a recent activity panel backed by the signed-in user's Studio notifications.
- Added global content search with creator ownership filtering and moderator assignment filtering.
- Added 7-day, 30-day, 90-day and custom date-range filters to the Super Admin audience trend.
- Added profile menu actions for profile, settings, app updates and sign-out.

### Backend and data safety

- No Supabase schema, RLS policy, storage bucket, Edge Function or database record was modified.
- All new dashboard reads use existing authenticated API access and existing tables/RPCs.
- Creator search is constrained to the current publisher ID.
- Moderator search is constrained to assigned submission IDs.
- The dashboard does not fabricate historical growth percentages, announcements, or unavailable statistics.

### Remaining before acceptance

- The supplied reference's poster-artwork cards, full announcement workflow, and all remaining admin navigation groups need to be implemented only where a supported backend workflow exists.
- Continue redesigning and regression-testing the existing Library, Reviews, Creator Management, Applications, Feedback, Genres, upload, series, notification, settings and update screens.
- Validate chart date filtering against large datasets and timezone boundaries.
- Complete Android phone/tablet/wide-screen layout QA and accessibility checks.
- Obtain a successful Android compile result, then run the official signed release workflow only after the full redesign passes QA.

This is an active implementation record. It does not claim the redesign is finished or production-ready.


### Additional implementation updates

- Replaced the audience activity bars with a custom red line/area chart that groups real events into seven date buckets for the selected 7/30/90/custom range.
- Added poster thumbnails to Super Admin top-performing titles and published catalogue cards using the existing `poster_url` values.
- Added a Super Admin feature/unfeature action backed by the existing `movies.is_featured` field.
- Updated Creator performance totals so approved submissions are not counted as published unless their linked movie record is actually live.
- Expanded the Creator overview to include the creator's own published catalogue artwork.
- Refined the compact header, mobile profile dropdown, desktop four-column metric grid and small-phone drawer width.
- Changed the shared button and panel defaults toward the reference's neutral charcoal surfaces.

The signed production APK is still intentionally withheld until the remaining screens and the latest compile/QA checks are complete.


- Added a Super Admin read-only Audit Logs screen using the existing `studio_audit_logs` table; its existing RLS policy limits reads to Super Admins.
- Added direct Audit Logs navigation and a More-tools shortcut.
- Added featured/unfeatured controls backed by the existing `movies.is_featured` field, available only to Super Admins.
- Admin Total Viewers and Total Plays now use the selected analytics date range; creator/title totals remain current platform-state counts.
- Fixed custom analytics ranges shorter than seven days so chart buckets do not duplicate events.
- Confirmed the existing push Edge Function is a queue consumer requiring a server-side secret and a queue ID. The current Viewer notification schema requires a movie ID, so a general platform announcement cannot safely be bolted onto the existing release-notification path without a separate authorized announcement design. No insecure client-side service-role access was introduced.
