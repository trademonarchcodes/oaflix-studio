# Spotlight walkthrough integration contract

Draft pull request. The multi-step coordinator now starts after authentication and connects to native app controls. Feature-local contextual help remains available. Do not merge or ship until the on-device checklist below is verified; a build or unit test is not an end-to-end walkthrough test. Each ID is stable across releases; completion is scoped to account and role. Only events from actual successful actions qualify. Never perform a moderation, upload, or publish operation on the user’s behalf.

## Creator (9 actions; skippable)

| Stable ID | Feature | Required completion events |
|---|---|---|
| creator.dashboard | Open dashboard | dashboard-opened |
| creator.my-content | Open own content | own-content-loaded |
| creator.create | Create a new draft | draft-created |
| creator.type | Choose content type | type-selected |
| creator.video | Attach a video | video-validated |
| creator.banners | Attach both artwork files | poster-validated, backdrop-validated |
| creator.metadata | Enter synopsis, genres and details | metadata-validated |
| creator.submit | Submit content intentionally | submission-confirmed |
| creator.track-edit | Track and edit submission | status-loaded, edit-saved |

## Admin (10 actions; skippable)

| Stable ID | Feature | Required completion events |
|---|---|---|
| admin.dashboard | Open admin dashboard | dashboard-opened |
| admin.content | Open content management | content-loaded |
| admin.review | Open a submitted title | submission-loaded |
| admin.preview | Preview video | preview-playing |
| admin.download | Download authorized video | download-saved |
| admin.decision | Approve or reject deliberately | decision-confirmed |
| admin.publish | Publish or unpublish deliberately | publication-confirmed |
| admin.edit | Edit content | edit-saved |
| admin.creators | Open creator management | creators-loaded |
| admin.analytics | Open platform analytics | analytics-loaded |

## Required release checks

- Actual control remains clickable through a dimmed screen; all other controls are blocked while the overlay is active.
- Continue only enables after successful action; cancel/failure cannot advance. Resume after app restart; invalidate ephemeral evidence if its sample/workspace is missing.
- Navigate to next actual page and scroll to the target without invoking its action automatically.
- Updates only queue new stable step IDs. Help can explicitly replay them. Never infer completion from an opened help card.
- Analyst uses an isolated bundled sample video, survives model availability and permission errors, and must never lock users before a reliable sample flow exists.
- Studio uses a safe training draft or an authorized deliberate operation. Role-limited moderator accounts must not see administrator-only steps.

Progress is saved on Continue per account and role, using stable step identifiers. A skipped optional walkthrough is remembered; Help explicitly replays it. Interrupted partial evidence is discarded rather than crediting an unfinished operation. No walkthrough invokes a moderation, publication, or submission operation automatically.
