-- Restrict repeated screen-tap likes to the OAFLIX owner account.
-- The resulting likes still increment movies.likes_count and are visible to all viewers.

drop policy if exists "Viewers can add short tap likes for themselves" on public.short_like_events;

create policy "OAFLIX owner can add repeated Shorts tap likes"
on public.short_like_events
for insert
to authenticated
with check (
  auth.uid() = user_id
  and lower(coalesce(auth.jwt() ->> 'email', '')) = 'trademonarchofficial@gmail.com'
  and exists (
    select 1
    from public.movies m
    where m.id = short_like_events.movie_id
      and m.content_type = 'short_clip'
      and m.is_published = true
      and m.moderation_status = 'approved'
      and m.archived_at is null
  )
);
