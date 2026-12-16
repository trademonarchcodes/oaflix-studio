-- OAFLIX: enforce parent-series release embargo for protected media and downloads.
-- Apply only after review of this migration and its matching Viewer/Edge Function changes.
-- Upcoming catalogue metadata remains separately governed by existing catalogue policy.

create or replace function public.oaflix_movie_is_playable(p_movie_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1
    from public.movies m
    where m.id = p_movie_id
      and m.is_published is true
      and m.moderation_status = 'approved'
      and (m.release_date is null or m.release_date <= now())
      and (
        m.content_type is distinct from 'episode'
        or exists (
          select 1
          from public.movies parent
          where parent.id = m.parent_content_id
            and parent.content_type = 'series'
            and parent.is_published is true
            and parent.moderation_status = 'approved'
            and (parent.release_date is null or parent.release_date <= now())
        )
      )
  );
$$;

revoke all on function public.oaflix_movie_is_playable(uuid) from public, anon;
grant execute on function public.oaflix_movie_is_playable(uuid) to authenticated, service_role;

drop policy if exists "Viewers record their own movie downloads" on public.movie_downloads;
create policy "Viewers record their own released movie downloads"
  on public.movie_downloads
  for insert to authenticated
  with check (
    user_id = (select auth.uid())
    and public.oaflix_movie_is_playable(movie_id)
  );

drop policy if exists "OAFLIX users read authorized media" on storage.objects;
create policy "OAFLIX users read authorized media"
  on storage.objects
  for select to authenticated
  using (
    bucket_id = 'oaflix-media'
    and (
      public.has_role('admin')
      or (
        (storage.foldername(name))[1] = (select auth.uid())::text
        and public.has_role('publisher')
      )
      or exists (
        select 1 from public.movies m
        where (m.poster_path = objects.name or m.trailer_path = objects.name)
          and m.is_published is true
          and m.moderation_status = 'approved'
      )
      or exists (
        select 1 from public.movies m
        where m.video_path = objects.name
          and public.oaflix_movie_is_playable(m.id)
      )
      or exists (
        select 1
        from public.movies m
        cross join lateral jsonb_array_elements(coalesce(m.playback_sources, '[]'::jsonb)) rendition
        where rendition->>'path' = objects.name
          and public.oaflix_movie_is_playable(m.id)
      )
      or exists (
        select 1
        from public.movies m
        cross join lateral jsonb_array_elements(coalesce(m.subtitle_tracks, '[]'::jsonb)) subtitle
        where subtitle->>'path' = objects.name
          and public.oaflix_movie_is_playable(m.id)
      )
      or exists (
        select 1
        from public.movies m
        cross join lateral jsonb_array_elements(coalesce(m.audio_tracks, '[]'::jsonb)) audio
        where audio->>'path' = objects.name
          and public.oaflix_movie_is_playable(m.id)
      )
    )
  );

comment on function public.oaflix_movie_is_playable(uuid) is
  'Canonical server-side playability check. Episodes require an approved, published parent series whose release date has elapsed, as well as their own release date.';
