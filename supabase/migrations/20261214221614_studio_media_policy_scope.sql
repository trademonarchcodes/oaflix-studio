-- Restrict Studio Super Admin visibility to Studio-owned paths only.
-- This prevents the new policy from broadening access to legacy Viewer media.
drop policy if exists "Studio members read own media and admins read all" on storage.objects;
create policy "Studio members read own media and admins read all"
  on storage.objects for select to authenticated
  using (
    bucket_id = 'oaflix-media'
    and (storage.foldername(name))[2] = 'studio'
    and (
      studio_private.has_studio_role('super_admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and studio_private.has_studio_role('creator')
      )
    )
  );

drop policy if exists "Studio members update own media and admins manage all" on storage.objects;
create policy "Studio members update own media and admins manage all"
  on storage.objects for update to authenticated
  using (
    bucket_id = 'oaflix-media'
    and (storage.foldername(name))[2] = 'studio'
    and (
      studio_private.has_studio_role('super_admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and studio_private.has_studio_role('creator')
      )
    )
  )
  with check (
    bucket_id = 'oaflix-media'
    and (storage.foldername(name))[2] = 'studio'
    and (
      studio_private.has_studio_role('super_admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and studio_private.has_studio_role('creator')
      )
    )
  );

drop policy if exists "Studio members delete own media and admins manage all" on storage.objects;
create policy "Studio members delete own media and admins manage all"
  on storage.objects for delete to authenticated
  using (
    bucket_id = 'oaflix-media'
    and (storage.foldername(name))[2] = 'studio'
    and (
      studio_private.has_studio_role('super_admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and studio_private.has_studio_role('creator')
      )
    )
  );
