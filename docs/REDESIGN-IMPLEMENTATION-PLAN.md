# OAFLIX Studio — UI/UX Redesign Blueprint

Status: design specification only; no application code, backend, database, or permissions changed.

## 1. Non-negotiable preservation rules

- Preserve the existing native Android application and package identity.
- Current implementation is Kotlin Android Views in `MainActivity.kt`; do not assume Jetpack Compose.
- Preserve Supabase authentication, membership lookup, API contracts, storage bucket, upload pipeline, Media3 processing, submission states, publishing RPCs, and existing parent-child content relationships.
- Do not rename tables, columns, RPCs, storage paths, or roles.
- Do not replay migrations or make production database changes as part of a visual redesign.
- Do not ship service-role credentials or management secrets in the APK.
- Keep Viewer, Creator, Moderator, and Super Admin responsibilities distinct.
- No feature is considered removed merely because it is not in the redesigned primary navigation; secondary features must remain reachable.
- User preference: finish the complete redesign before beginning the comprehensive test pass. Use code review and safe change control during implementation, then perform one consolidated end-to-end verification cycle.

## 2. Verified current implementation baseline

- Native Kotlin Android application.
- Main UI and workflows are currently concentrated in `android/app/src/main/java/com/devlyon/oaflixstudio/MainActivity.kt`.
- Existing navigation is a bottom navigation bar.
- Existing brand palette is cinematic near-black, oxblood surfaces, signal red, white and muted rose.
- Existing Studio membership roles include `super_admin`, `moderator`, and `creator`.
- Existing `isAdmin` convenience property returns true for both `super_admin` and `moderator`. This is a presentation shortcut and must not be used as the final role authorization model.
- Membership is read from `studio_memberships`; active status is checked before dashboard access.
- Shared private media bucket is `oaflix-media`.
- Current app contains Creator, review/admin, genre, learning, notification, update and content-management workflows.
- Current build workflow publishes a debug APK; it is not a production-signed release.

## 3. Visual direction

Use the supplied reference-image family as a blended design system:

- Primary dashboard composition: Audience Overview reference — spacious editorial dashboard, prominent hero area, layered panels and refined analytics.
- Analytics language: Netflix-inspired black/red analytics reference — clear charts, filters, performance summaries and compact data labels.
- Navigation language: administration reference — structured vertical sidebar on larger screens, clear grouped destinations and active-state indicator.
- Activity language: dark dashboard/activity reference — submission timeline, notification feed and recent operational events.
- Brand: OAFLIX signal red on deep charcoal/black; restrained warm gradients; white primary text; muted secondary text; semantic green/amber/red only for statuses.
- Premium visual details: consistent spacing scale, clear typography hierarchy, subtle borders, controlled elevation, polished icons, restrained transitions.
- Avoid clutter, huge logos, excessive glass effects, random gradients, cramped cards and generic template styling.

## 4. Role-specific application experiences

### A. Creator workspace

Purpose: submit and manage the creator's own content.

Primary navigation:
1. Overview
2. My Content
3. Submit
4. Learning
5. Notifications
6. Profile / More

Overview:
- Welcome and creator identity.
- Quick actions: Submit Movie, Submit Series, Submit Episode.
- Own submission counts by status, sourced from real data.
- Recent submissions and next actions.
- Creator-specific performance only where reliable data already exists.

My Content:
- Own drafts, pending, approved, rejected and published submissions.
- Search and filter by content type and status.
- Clear status explanations and rejection reasons.
- Resume/edit only where the existing workflow permits it.

Submit:
- Movie, series, episode, documentary, short film and movie-part paths supported by existing implementation.
- Preserve all existing fields, validation, draft saving and submission behaviour.
- Preserve parent series/movie selection and episode numbering.
- Preserve publisher intro selection and timing fields.
- Preserve poster, original video, rendition, subtitle and alternate-audio selection/upload.

Learning:
- Preserve existing course, module, lesson and assessment functionality.

Notifications:
- Preserve personal notification listing and read-state behaviour.

Profile / More:
- Account, support, app updates, settings already present, and sign out.

### B. Moderator workspace

Purpose: review only submissions assigned to that moderator.

Primary navigation:
1. Review Overview
2. Assigned Queue
3. Notifications
4. Profile / More

Overview:
- Assigned items awaiting review.
- Review workload and completed reviews only where data exists.
- Recent assigned activity.

Assigned Queue:
- Only submissions the moderator is authorized to review.
- Submission details, assets and revision history only within authorized scope.
- Review actions strictly limited to the existing moderator permission contract.
- No Super Admin-only publishing, user management, genre management or platform settings.

Important: the current UI convenience flag groups moderators with administrators. Replace that presentation shortcut with explicit role-specific navigation and capability checks, while keeping backend authorization authoritative.

### C. Super Admin workspace

Purpose: platform-wide publishing and Studio administration.

Primary navigation:
1. Command Centre
2. Review Queue
3. Content Library
4. Creators & Access
5. Genres
6. Analytics
7. Notifications
8. More / Settings

Command Centre:
- Platform-level overview.
- Published catalogue, pending reviews, active creators and other available metrics.
- Recent submission activity.
- Quick actions into review queue and content library.

Review Queue:
- All submissions the Super Admin is authorized to review.
- Detail, revisions, approve/publish now, schedule and reject with reason.
- Preserve existing scheduling and approval semantics.

Content Library:
- Published movies, series, episodes and other supported content types.
- Search, filter, edit and delete using existing safe operations.
- Preserve series/episode and movie-part relationships.

Creators & Access:
- Existing membership management.
- Role/status management within existing supported permissions.
- Do not expose credentials or private account data.

Genres:
- Preserve existing create/edit/delete behaviour.

Analytics:
- Display only real metrics available from the backend.
- Distinguish catalogue totals, submissions and viewing metrics.
- Do not invent trends, audience counts or performance values.

Notifications / More:
- Preserve notifications, learning administration, app updates and other existing modules.
- Archive, restore, moderator assignment and audit-log capabilities must not be silently discarded; expose them only if current supported workflows and permissions are confirmed.

## 5. Responsive navigation and layout

Phone:
- Compact top app bar with OAFLIX Studio identity, role badge and notification affordance.
- Bottom navigation for the most-used role-specific destinations.
- Secondary destinations in a structured More screen.
- Forms remain single-column with comfortable touch targets and sticky primary actions where appropriate.

Tablet / large screens:
- Persistent collapsible left sidebar.
- Main content uses a wider responsive grid.
- Details and preview panels can use two-column layouts.
- Forms may use two columns only when field order and readability remain clear.

All screen sizes:
- Respect system insets, keyboard and scrolling.
- Avoid clipped forms, squeezed dashboards and horizontal overflow.
- Maintain readable text and accessible contrast.

## 6. Shared component system

Create reusable UI components in the existing architecture (or a carefully introduced UI package) for:
- App shell and role-aware navigation.
- Top bar and role badge.
- Section headers and page titles.
- Metric cards.
- Hero/quick-action panel.
- Submission status chips.
- Content list rows and poster thumbnails.
- Form fields, dropdowns and validation messages.
- Upload cards with progress/error/success states.
- Empty, loading and error states.
- Confirmation dialogs and destructive-action warnings.
- Notification and activity rows.

Keep business operations separate from presentation where feasible, without rewriting the current backend behaviour.

## 7. Screen implementation order

1. Shared design tokens, app shell and responsive navigation.
2. Super Admin command centre and its navigation.
3. Moderator review workspace.
4. Creator overview and navigation.
5. Creator My Content and submission forms.
6. Admin review queue and submission detail.
7. Content library and editing.
8. Creator membership and genre management.
9. Learning, notifications, updates and remaining existing modules.
10. Tablet/responsive refinement and visual polish.

This is an implementation order, not a request to test each phase separately. The user prefers the full redesign to be completed before the consolidated test pass.

## 8. Final consolidated test plan

After the full redesign is complete:

- Build debug APK and resolve compilation issues.
- Verify role resolution for Creator, Moderator and Super Admin.
- Verify each role sees only its intended destinations and actions.
- Verify authentication/session handling.
- Verify movie, series, episode, documentary, short film and movie-part submission paths.
- Verify drafts, editing eligibility and status tracking.
- Verify parent-series selection and episode relationships.
- Verify poster/video/rendition/subtitle/audio upload and error handling.
- Verify approval, scheduled publishing and rejection reason.
- Verify published content editing and safe deletion.
- Verify Creator membership and genre management.
- Verify Learning, notifications, updates and secondary modules.
- Verify offline/network failure, empty states, keyboard, scrolling and small-screen/tablet layouts.
- Review Supabase RLS and backend authorization separately; hiding UI controls is not security.
- Publish an APK only after build and release asset are verified. Clearly identify debug versus production signing.

## 9. Known issues / explicit follow-up

- Current `isAdmin` grouping includes moderators. Role-specific UI must be made explicit.
- The submission-revision RLS policy previously identified for review must be verified against the live schema before changing moderator revision access.
- Repository migration filenames/history differ from the live migration history; do not replay migrations blindly.
- Current GitHub Actions workflow publishes a debug APK. Production signing availability must be verified before promising a production-signed build.
- Current app is a large single Activity. A full Compose migration is not authorized by this redesign brief; retain current native Views unless a separately justified, incremental architecture change is approved.
- The visual redesign must not be represented as complete until all existing workflows are accounted for and the consolidated test pass is finished.

## 10. Definition of done

The redesign is complete only when all three role experiences are visually distinct, all existing features remain reachable, the responsive design matches the supplied reference direction, all backend contracts remain intact, the consolidated regression pass succeeds, and the resulting APK/release is verified.
