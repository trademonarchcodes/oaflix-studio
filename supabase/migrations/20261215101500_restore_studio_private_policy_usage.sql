-- The Viewer submission migration creates its notification trigger in studio_private.
-- Preserve authenticated access needed by existing Studio RLS role-check functions.
grant usage on schema studio_private to authenticated;
