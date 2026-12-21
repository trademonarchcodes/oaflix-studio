-- Record every tap on an approved, published OAFLIX Short as an additional like.
-- Keep movie_likes unchanged: that table still represents the viewer's saved Like button state.

create table if not exists public.short_like_events (
  id uuid primary key default gen_random_uuid(),
  movie_id uuid not null references public.movies(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now()
);

alter table public.short_like_events enable row level security;
revoke all on public.short_like_events from anon, authenticated;
grant insert on public.short_like_events to authenticated;

drop policy if exists "Viewers can add short tap likes for themselves" on public.short_like_events;
create policy "Viewers can add short tap likes for themselves"
on public.short_like_events
for insert
to authenticated
with check (
  (select auth.uid()) = user_id
  and exists (
    select 1
    from public.movies m
    where m.id = movie_id
      and m.content_type = 'short_clip'
      and m.is_published = true
      and m.moderation_status = 'approved'
      and m.archived_at is null
  )
);

create index if not exists short_like_events_movie_created_idx
on public.short_like_events (movie_id, created_at desc);

create or replace function studio_private.increment_short_tap_like_count()
returns trigger
language plpgsql
security definer
set search_path = pg_catalog, public
as $$
begin
  update public.movies
  set likes_count = likes_count + 1
  where id = new.movie_id
    and content_type = 'short_clip';
  return new;
end;
$$;

revoke all on function studio_private.increment_short_tap_like_count() from public, anon, authenticated;

drop trigger if exists short_like_events_increment_count on public.short_like_events;
create trigger short_like_events_increment_count
after insert on public.short_like_events
for each row
execute function studio_private.increment_short_tap_like_count();
