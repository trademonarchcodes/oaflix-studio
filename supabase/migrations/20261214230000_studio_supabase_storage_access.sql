-- Studio uploads use the existing private OAFLIX media bucket.
-- Keep all legacy Viewer policies intact; these are additive Studio-only policies.
drop policy if exists "Studio members read own media and admins read all" on storage.objects;
create policy "Studio members read own media and admins read all"
  on storage.objects for select to authenticated
  using (
    bucket_id = 'oaflix-media'
    and (
      studio_private.has_studio_role('super_admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and studio_private.has_studio_role('creator')
      )
    )
  );

drop policy if exists "Studio creators upload own media" on storage.objects;
create policy "Studio creators upload own media"
  on storage.objects for insert to authenticated
  with check (
    bucket_id = 'oaflix-media'
    and (storage.foldername(name))[1] = (select auth.uid())::text
    and studio_private.has_studio_role('creator')
  );

drop policy if exists "Studio members update own media and admins manage all" on storage.objects;
create policy "Studio members update own media and admins manage all"
  on storage.objects for update to authenticated
  using (
    bucket_id = 'oaflix-media'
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
    and (
      studio_private.has_studio_role('super_admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and studio_private.has_studio_role('creator')
      )
    )
  );
