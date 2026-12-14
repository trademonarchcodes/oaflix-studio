drop policy if exists "Studio creators upload own media" on storage.objects;
create policy "Studio creators and admins upload Studio media"
  on storage.objects for insert to authenticated
  with check (
    bucket_id = 'oaflix-media'
    and (storage.foldername(name))[1] = (select auth.uid())::text
    and (storage.foldername(name))[2] = 'studio'
    and (
      studio_private.has_studio_role('creator')
      or studio_private.has_studio_role('super_admin')
    )
  );
