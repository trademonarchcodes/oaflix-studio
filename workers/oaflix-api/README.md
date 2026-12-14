# OAFLIX API — R2 upload service

This directory documents the Worker boundary for OAFLIX Studio. The Worker is not deployed and no R2 bucket is provisioned by this change.

## Security boundary

- Accept a Supabase access token only in the Authorization bearer header.
- Validate the token against the configured Supabase Auth user endpoint before trusting a user ID.
- Read the caller's active `studio_memberships` row using the caller's JWT so database RLS remains in force.
- Never accept a caller-supplied object key, owner ID, role, or bucket name as authority.
- Generate object keys server-side under a creator-scoped prefix.
- Keep the R2 bucket private. No public bucket or public `r2.dev` URL for unpublished media.
- Keep Supabase service-role keys and R2 S3 credentials out of browser code and Git.

## Planned API contract

| Route | Access | Purpose |
| --- | --- | --- |
| `GET /v1/studio/me` | Active Studio member | Return the authenticated identity and Studio role. |
| `POST /v1/uploads` | Creator or Super Admin | Validate declared content type and size, create a multipart upload, persist its owner/key/upload ID and expiry. |
| `PUT /v1/uploads/:id/parts/:partNumber` | Upload owner or Super Admin | Stream one part to R2; return the R2 part ETag. |
| `POST /v1/uploads/:id/complete` | Upload owner or Super Admin | Validate part list, complete multipart upload, verify object metadata, then mark asset uploaded. |
| `DELETE /v1/uploads/:id` | Upload owner or Super Admin | Abort incomplete multipart upload and mark it aborted. |
| `POST /v1/assets/:id/playback` | Authorized Studio member or entitled Viewer | Authorize asset visibility before returning short-lived playback access. |

## Upload safety rules

1. Enforce an allowlist of media MIME types and configured per-role file-size ceilings.
2. Use opaque server-generated object keys; do not put filenames or user input into bucket paths.
3. Persist upload ownership and R2 multipart identifiers before accepting parts.
4. Validate part numbers, count, ETags, total expected size and upload expiry at completion.
5. Do not mark a content asset ready until R2 completion and metadata verification succeed.
6. Abort expired multipart uploads and clean up incomplete object state.
7. Apply per-user concurrent-upload and daily-byte limits. Reject work before it can create billable overages.
8. Never stream an unbounded upload through memory; pass request streams to R2 multipart operations.
9. Log metadata and outcome, never bearer tokens, secrets, or media contents.

## Resume behavior

The client persists the upload ID and completed part numbers/ETags. After a browser restart, it may need the user to reselect the original local file; the server cannot silently reacquire a browser file handle. The client resumes only after confirming that the selected file matches the original size and checksum metadata.

## Playback and Viewer compatibility

Existing Viewer playback continues to use the current private Supabase Storage bucket until a dual-source playback path is implemented and tested. New R2 assets are not made visible to Viewer by this document. Playback must preserve HTTP Range behavior for seeking and must authorize access before reading private objects.

## Cost guardrails

- No paid Stream/transcoding service is required by this design.
- R2 remains private and usage is monitored against the current free allowance.
- Hard application quotas stop new uploads when storage or operation budgets are reached.
- Billing must be checked before provisioning. A free allowance is finite and does not guarantee $0 at arbitrary usage.
- No automatic paid upgrade is enabled by application code.

## Implementation status

This is an API contract only. No Worker deployment, bucket creation, R2 credentials, upload route, or production database migration is performed by this commit.
