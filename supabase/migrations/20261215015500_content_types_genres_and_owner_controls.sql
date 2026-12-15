-- OAFLIX content types, series/episode relationships, genre management and owner controls.
alter table public.movies
  add column if not exists content_type text not null default 'movie',
  add column if not exists parent_content_id uuid references public.movies(id) on delete cascade,
  add column if not exists season_number integer,
  add column if not exists episode_number integer,
  add column if not exists part_number integer,
  add column if not exists episode_title text;

alter table public.movie_submissions
  add column if not exists content_type text not null default 'movie',
  add column if not exists parent_content_id uuid references public.movies(id) on delete set null,
  add column if not exists season_number integer,
  add column if not exists episode_number integer,
  add column if not exists part_number integer,
  add column if not exists episode_title text;

alter table public.movies drop constraint if exists movies_content_type_check;
alter table public.movies add constraint movies_content_type_check check (content_type in ('movie','series','episode','documentary','short_film','movie_part'));
alter table public.movie_submissions drop constraint if exists movie_submissions_content_type_check;
alter table public.movie_submissions add constraint movie_submissions_content_type_check check (content_type in ('movie','series','episode','documentary','short_film','movie_part'));
alter table public.movies drop constraint if exists movies_season_number_check;
alter table public.movies add constraint movies_season_number_check check (season_number is null or season_number > 0);
alter table public.movies drop constraint if exists movies_episode_number_check;
alter table public.movies add constraint movies_episode_number_check check (episode_number is null or episode_number > 0);
alter table public.movies drop constraint if exists movies_part_number_check;
alter table public.movies add constraint movies_part_number_check check (part_number is null or part_number > 0);
alter table public.movie_submissions drop constraint if exists movie_submissions_season_number_check;
alter table public.movie_submissions add constraint movie_submissions_season_number_check check (season_number is null or season_number > 0);
alter table public.movie_submissions drop constraint if exists movie_submissions_episode_number_check;
alter table public.movie_submissions add constraint movie_submissions_episode_number_check check (episode_number is null or episode_number > 0);
alter table public.movie_submissions drop constraint if exists movie_submissions_part_number_check;
alter table public.movie_submissions add constraint movie_submissions_part_number_check check (part_number is null or part_number > 0);

create index if not exists movies_parent_content_order_idx on public.movies(parent_content_id,season_number,episode_number,part_number);
create index if not exists movies_content_type_published_idx on public.movies(content_type,is_published);
create index if not exists movie_submissions_parent_content_idx on public.movie_submissions(parent_content_id);
create unique index if not exists movies_episode_sequence_unique on public.movies(parent_content_id,season_number,episode_number) where content_type='episode';
create unique index if not exists movies_part_sequence_unique on public.movies(parent_content_id,part_number) where content_type='movie_part';

create table if not exists public.content_genres (
  id uuid primary key default gen_random_uuid(),
  name text not null unique,
  is_active boolean not null default true,
  sort_order integer not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint content_genres_name_nonempty check (length(trim(name)) between 1 and 50)
);
alter table public.content_genres enable row level security;
drop policy if exists "Active content genres are readable" on public.content_genres;
create policy "Active content genres are readable" on public.content_genres for select to authenticated
  using (is_active or has_role('admin') or studio_private.has_studio_role('super_admin'));
drop policy if exists "Admins insert content genres" on public.content_genres;
create policy "Admins insert content genres" on public.content_genres for insert to authenticated
  with check (has_role('admin') or studio_private.has_studio_role('super_admin'));
drop policy if exists "Admins update content genres" on public.content_genres;
create policy "Admins update content genres" on public.content_genres for update to authenticated
  using (has_role('admin') or studio_private.has_studio_role('super_admin'))
  with check (has_role('admin') or studio_private.has_studio_role('super_admin'));
drop policy if exists "Admins delete content genres" on public.content_genres;
create policy "Admins delete content genres" on public.content_genres for delete to authenticated
  using (has_role('admin') or studio_private.has_studio_role('super_admin'));
grant select,insert,update,delete on public.content_genres to authenticated;

insert into public.content_genres(name,sort_order)
select distinct trim(g),row_number() over(order by trim(g))::integer
from public.movies m cross join lateral unnest(m.genres) g
where trim(g)<>'' on conflict(name) do nothing;
insert into public.content_genres(name,sort_order) values
('Action',10),('Adventure',20),('Animation',30),('Comedy',40),('Crime',50),
('Documentary',60),('Drama',70),('Family',80),('Fantasy',90),('Horror',100),
('Mystery',110),('Romance',120),('Thriller',130),('Nollywood',140)
on conflict(name) do nothing;

drop policy if exists "Publishers can read own approved movies" on public.movies;
create policy "Publishers can read own approved movies" on public.movies for select to authenticated
  using (exists(select 1 from public.movie_submissions s where s.id=movies.submission_id and s.publisher_id=(select auth.uid())) and has_role('publisher'));
drop policy if exists "Publishers manage own approved movies" on public.movies;
create policy "Publishers manage own approved movies" on public.movies for update to authenticated
  using (exists(select 1 from public.movie_submissions s where s.id=movies.submission_id and s.publisher_id=(select auth.uid())) and has_role('publisher'))
  with check (exists(select 1 from public.movie_submissions s where s.id=movies.submission_id and s.publisher_id=(select auth.uid())) and has_role('publisher'));
drop policy if exists "Studio creators read own approved movies" on public.movies;
create policy "Studio creators read own approved movies" on public.movies for select to authenticated
  using (exists(select 1 from public.movie_submissions s where s.id=movies.submission_id and s.publisher_id=(select auth.uid())) and studio_private.has_studio_role('creator'));
drop policy if exists "Studio creators update own approved movies" on public.movies;
create policy "Studio creators update own approved movies" on public.movies for update to authenticated
  using (exists(select 1 from public.movie_submissions s where s.id=movies.submission_id and s.publisher_id=(select auth.uid())) and studio_private.has_studio_role('creator'))
  with check (exists(select 1 from public.movie_submissions s where s.id=movies.submission_id and s.publisher_id=(select auth.uid())) and studio_private.has_studio_role('creator'));

create or replace function public.admin_review_movie_submission(p_submission_id uuid,p_decision text,p_release_at timestamptz default null,p_admin_notes text default null)
returns uuid language plpgsql security definer set search_path to ''
as $function$
declare s public.movie_submissions%rowtype; scheduled_at timestamptz; created_movie_id uuid; parent_type text;
begin
  if (select auth.uid()) is null or not (public.has_role('admin') or studio_private.has_studio_role('super_admin')) then raise exception 'Administrator access required.'; end if;
  if p_decision not in ('approved','rejected') then raise exception 'Decision must be approved or rejected.'; end if;
  select * into s from public.movie_submissions where id=p_submission_id for update;
  if not found then raise exception 'Submission not found.'; end if;
  if s.status not in ('pending','rejected') then raise exception 'This submission is not awaiting review.'; end if;
  if p_decision='rejected' then
    update public.movie_submissions set status='rejected',admin_notes=coalesce(p_admin_notes,''),rejection_reason=coalesce(p_admin_notes,''),reviewed_by=(select auth.uid()),reviewed_at=now(),updated_at=now() where id=p_submission_id;
    return null;
  end if;
  if s.content_type not in ('movie','series','episode','documentary','short_film','movie_part') then raise exception 'Choose a valid content type before approval.'; end if;
  if s.poster_path is null then raise exception 'A cover artwork is required before approval.'; end if;
  if s.content_type<>'series' and s.video_path is null then raise exception 'A video file is required before approval.'; end if;
  if s.content_type in ('episode','movie_part') then
    if s.parent_content_id is null then raise exception 'Choose the parent series or movie first.'; end if;
    select content_type into parent_type from public.movies where id=s.parent_content_id and is_published=true;
    if s.content_type='episode' and parent_type is distinct from 'series' then raise exception 'Episodes must belong to a published series.'; end if;
    if s.content_type='movie_part' and parent_type is distinct from 'movie' then raise exception 'Movie parts must belong to a published single movie.'; end if;
    if not exists(select 1 from public.user_roles ur where ur.user_id=s.publisher_id and ur.role='admin')
       and not exists(select 1 from public.studio_memberships sm where sm.user_id=s.publisher_id and sm.role='super_admin')
       and not exists(select 1 from public.movies parent join public.movie_submissions parent_submission on parent_submission.id=parent.submission_id where parent.id=s.parent_content_id and parent_submission.publisher_id=s.publisher_id)
    then raise exception 'Publishers can only attach episodes or parts to their own parent titles.'; end if;
  elsif s.parent_content_id is not null then raise exception 'Only episodes and movie parts can have a parent title.'; end if;
  if s.content_type='episode' and (s.season_number is null or s.episode_number is null) then raise exception 'Season and episode numbers are required.'; end if;
  if s.content_type='movie_part' and s.part_number is null then raise exception 'Part number is required.'; end if;
  if p_release_at is not null and p_release_at between now()-interval '5 minutes' and now()+interval '1 minute' then scheduled_at:=now();
  elsif p_release_at is not null and p_release_at between now()+interval '6 days 23 hours 55 minutes' and now()+interval '7 days 5 minutes' then scheduled_at:=now()+interval '7 days';
  else scheduled_at:=coalesce(p_release_at,s.requested_release_at,now()+interval '7 days'); end if;
  if scheduled_at<now() then raise exception 'Release time cannot be in the past.'; end if;
  insert into public.movies(title,synopsis,poster_path,video_path,trailer_path,genres,producer,director,cast_names,release_date,status,is_featured,is_published,runtime_minutes,content_rating,moderation_status,approved_by,approved_at,submission_id,playback_sources,subtitle_tracks,audio_tracks,intro_start_seconds,intro_end_seconds,content_type,parent_content_id,season_number,episode_number,part_number,episode_title)
  values(upper(s.title),coalesce(s.synopsis,''),s.poster_path,s.video_path,s.trailer_path,s.genres,s.producer,s.director,s.cast_names,scheduled_at,case when scheduled_at<=now()+interval '1 minute' then 'released' else 'upcoming' end,false,true,s.runtime_minutes,s.content_rating,'approved',(select auth.uid()),now(),s.id,coalesce(s.playback_sources,'[]'::jsonb),coalesce(s.subtitle_tracks,'[]'::jsonb),coalesce(s.audio_tracks,'[]'::jsonb),s.intro_start_seconds,s.intro_end_seconds,s.content_type,s.parent_content_id,s.season_number,s.episode_number,s.part_number,s.episode_title)
  on conflict(submission_id) where submission_id is not null do update set
    title=excluded.title,synopsis=excluded.synopsis,poster_path=excluded.poster_path,video_path=excluded.video_path,trailer_path=excluded.trailer_path,genres=excluded.genres,producer=excluded.producer,director=excluded.director,cast_names=excluded.cast_names,release_date=excluded.release_date,status=excluded.status,is_published=true,moderation_status='approved',approved_by=excluded.approved_by,approved_at=excluded.approved_at,playback_sources=excluded.playback_sources,subtitle_tracks=excluded.subtitle_tracks,audio_tracks=excluded.audio_tracks,intro_start_seconds=excluded.intro_start_seconds,intro_end_seconds=excluded.intro_end_seconds,content_type=excluded.content_type,parent_content_id=excluded.parent_content_id,season_number=excluded.season_number,episode_number=excluded.episode_number,part_number=excluded.part_number,episode_title=excluded.episode_title,updated_at=now()
  returning id into created_movie_id;
  update public.movie_submissions set status='approved',approved_release_at=scheduled_at,admin_notes=coalesce(p_admin_notes,''),reviewed_by=(select auth.uid()),reviewed_at=now(),movie_id=created_movie_id,updated_at=now() where id=p_submission_id;
  return created_movie_id;
end;
$function$;
revoke all on function public.admin_review_movie_submission(uuid,text,timestamptz,text) from public,anon;
grant execute on function public.admin_review_movie_submission(uuid,text,timestamptz,text) to authenticated;

create or replace function public.studio_delete_movie_content(p_movie_id uuid)
returns text[] language plpgsql security definer set search_path to ''
as $function$
declare target public.movies%rowtype; allowed boolean:=false; paths text[];
begin
  if (select auth.uid()) is null then raise exception 'Sign in required.'; end if;
  select * into target from public.movies where id=p_movie_id;
  if not found then raise exception 'Content not found.'; end if;
  allowed:=public.has_role('admin') or studio_private.has_studio_role('super_admin')
    or ((public.has_role('publisher') or studio_private.has_studio_role('creator'))
      and exists(select 1 from public.movie_submissions s where s.id=target.submission_id and s.publisher_id=(select auth.uid())));
  if not allowed then raise exception 'You can only permanently delete your own published content.'; end if;
  with recursive related(id,parent_content_id,submission_id,poster_path,video_path,trailer_path,playback_sources,subtitle_tracks,audio_tracks) as (
    select m.id,m.parent_content_id,m.submission_id,m.poster_path,m.video_path,m.trailer_path,m.playback_sources,m.subtitle_tracks,m.audio_tracks from public.movies m where m.id=p_movie_id
    union all
    select child.id,child.parent_content_id,child.submission_id,child.poster_path,child.video_path,child.trailer_path,child.playback_sources,child.subtitle_tracks,child.audio_tracks from public.movies child join related parent on child.parent_content_id=parent.id
  )
  select coalesce(array_agg(distinct path) filter(where path is not null),'{}'::text[]) into paths
  from related r cross join lateral (
    select r.poster_path as path union all select r.video_path union all select r.trailer_path
    union all select x->>'path' from jsonb_array_elements(coalesce(r.playback_sources,'[]'::jsonb)) x
    union all select x->>'path' from jsonb_array_elements(coalesce(r.subtitle_tracks,'[]'::jsonb)) x
    union all select x->>'path' from jsonb_array_elements(coalesce(r.audio_tracks,'[]'::jsonb)) x
  ) asset;
  update public.movie_submissions s set movie_id=null,status='rejected',rejection_reason='Content permanently deleted by its owner or administrator.',poster_path=null,video_path=null,trailer_path=null,playback_sources='[]'::jsonb,subtitle_tracks='[]'::jsonb,audio_tracks='[]'::jsonb,updated_at=now()
  where s.id in (with recursive ids(id) as (select p_movie_id union all select m.id from public.movies m join ids i on m.parent_content_id=i.id)
    select submission_id from public.movies where id in (select id from ids) and submission_id is not null);
  delete from public.movies where id=p_movie_id or parent_content_id=p_movie_id;
  return paths;
end;
$function$;
revoke all on function public.studio_delete_movie_content(uuid) from public,anon;
grant execute on function public.studio_delete_movie_content(uuid) to authenticated;

-- Allow legacy OAFLIX admins to replace or permanently remove media in the Studio namespace.
drop policy if exists "OAFLIX admins delete all Studio media" on storage.objects;
create policy "OAFLIX admins delete all Studio media" on storage.objects
  for delete to authenticated using (bucket_id='oaflix-media' and (storage.foldername(name))[2]='studio' and has_role('admin'));
drop policy if exists "OAFLIX admins upload Studio media" on storage.objects;
create policy "OAFLIX admins upload Studio media" on storage.objects
  for insert to authenticated with check (bucket_id='oaflix-media' and (storage.foldername(name))[2]='studio' and has_role('admin'));
