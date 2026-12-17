create table if not exists studio_private.movie_watch_events (
  id bigint generated always as identity primary key,
  user_id uuid not null,
  movie_id uuid not null references public.movies(id) on delete cascade,
  watched_ms bigint not null check (watched_ms > 0),
  watched_at timestamptz not null default now()
);
create index if not exists movie_watch_events_weekly_idx
  on studio_private.movie_watch_events (watched_at desc, movie_id);

create or replace function studio_private.capture_watch_progress_time()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
declare elapsed_ms bigint;
begin
  if tg_op = 'UPDATE' then
    elapsed_ms := greatest(0, least(
      (extract(epoch from (new.updated_at - old.updated_at)) * 1000)::bigint,
      45000
    ));
    if elapsed_ms > 0 and new.position_ms > 0 then
      insert into studio_private.movie_watch_events(user_id, movie_id, watched_ms, watched_at)
      values (new.user_id, new.movie_id, elapsed_ms, new.updated_at);
    end if;
  end if;
  return new;
end;
$function$;

drop trigger if exists capture_movie_watch_progress_time on public.watch_progress;
create trigger capture_movie_watch_progress_time
after update on public.watch_progress
for each row execute function studio_private.capture_watch_progress_time();

create or replace function public.oaflix_weekly_top10()
returns table (
  movie_id uuid,
  weekly_views bigint,
  weekly_watch_seconds bigint,
  weekly_likes bigint,
  score numeric
)
language plpgsql
stable
security definer
set search_path = ''
as $function$
begin
  if (select auth.uid()) is null then raise exception 'Sign in required.'; end if;
  return query
  with eligible as (
    select m.id, m.created_at
    from public.movies m
    where m.is_published is true
      and m.moderation_status = 'approved'
      and m.release_date <= now()
      and m.content_type in ('movie', 'series')
  ),
  weekly_views as (
    select v.movie_id, count(*)::bigint as total
    from public.movie_views v join eligible e on e.id = v.movie_id
    where v.created_at >= now() - interval '7 days' group by v.movie_id
  ),
  weekly_watch as (
    select w.movie_id, (sum(w.watched_ms) / 1000)::bigint as total_seconds
    from studio_private.movie_watch_events w join eligible e on e.id = w.movie_id
    where w.watched_at >= now() - interval '7 days' group by w.movie_id
  ),
  weekly_likes as (
    select l.movie_id, count(*)::bigint as total
    from public.movie_likes l join eligible e on e.id = l.movie_id
    where l.created_at >= now() - interval '7 days' group by l.movie_id
  )
  select e.id, coalesce(v.total, 0), coalesce(w.total_seconds, 0), coalesce(l.total, 0),
    (coalesce(v.total, 0) * 5 + coalesce(w.total_seconds, 0)::numeric / 60 + coalesce(l.total, 0) * 3)::numeric
  from eligible e
  left join weekly_views v on v.movie_id = e.id
  left join weekly_watch w on w.movie_id = e.id
  left join weekly_likes l on l.movie_id = e.id
  order by 5 desc, coalesce(v.total, 0) desc, coalesce(w.total_seconds, 0) desc,
    coalesce(l.total, 0) desc, e.created_at desc
  limit 10;
end;
$function$;
revoke all on function public.oaflix_weekly_top10() from public, anon;
grant execute on function public.oaflix_weekly_top10() to authenticated;