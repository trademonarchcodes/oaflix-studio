-- OAFLIX Viewer release alerts and safe Studio media cleanup.
-- Storage files are deleted through the Supabase Storage API by Studio.
-- Database RPCs enumerate media paths and remove metadata only after file deletion.

create table if not exists public.viewer_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  movie_id uuid not null references public.movies(id) on delete cascade,
  title text not null,
  body text not null default '',
  notification_type text not null default 'new_release',
  created_at timestamptz not null default now(),
  read_at timestamptz,
  unique(user_id, movie_id)
);
alter table public.viewer_notifications enable row level security;

create table if not exists public.movie_downloads (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  movie_id uuid not null references public.movies(id) on delete cascade,
  created_at timestamptz not null default now()
);
alter table public.movie_downloads enable row level security;
alter table public.viewer_notifications add column if not exists entity_type text;
alter table public.viewer_notifications add column if not exists entity_id text;
create unique index if not exists viewer_notifications_user_type_entity_uidx
  on public.viewer_notifications(user_id, notification_type, entity_id);
grant select, update on public.viewer_notifications to authenticated;
drop policy if exists "Viewers read their own release notifications" on public.viewer_notifications;
create policy "Viewers read their own release notifications"
  on public.viewer_notifications for select to authenticated
  using (user_id = (select auth.uid()));
drop policy if exists "Viewers mark their own release notifications read" on public.viewer_notifications;
create policy "Viewers mark their own release notifications read"
  on public.viewer_notifications for update to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

create or replace function public.notify_viewers_of_published_movie()
returns trigger language plpgsql security definer set search_path = ''
as $$
begin
  if new.is_published is true and new.moderation_status = 'approved'
     and (tg_op = 'INSERT' or old.is_published is distinct from true or old.moderation_status is distinct from 'approved') then
    insert into public.viewer_notifications
      (user_id, movie_id, title, body, notification_type, entity_type, entity_id)
    select p.user_id, new.id, 'New on OAFLIX: ' || new.title,
      case when new.release_date is not null and new.release_date > now()
        then 'A new title has been announced for ' || to_char(new.release_date at time zone 'UTC', 'Mon DD, YYYY') || '.'
        else 'A new title is now available to watch.' end,
      'new_release', 'movie', new.id::text
    from public.profiles p
    where p.user_id is not null
    on conflict (user_id, movie_id) do update
      set title=excluded.title, body=excluded.body, entity_type=excluded.entity_type, entity_id=excluded.entity_id;
  end if;
  return new;
end;
$$;
revoke all on function public.notify_viewers_of_published_movie() from public, anon, authenticated;
grant execute on function public.notify_viewers_of_published_movie() to service_role;

alter table public.movies add column if not exists downloads_count bigint not null default 0;
drop policy if exists "Viewers record their own movie downloads" on public.movie_downloads;
create policy "Viewers record their own movie downloads"
  on public.movie_downloads for insert to authenticated
  with check (user_id = (select auth.uid()));
grant insert on public.movie_downloads to authenticated;
create or replace function public.increment_movie_download_count()
returns trigger language plpgsql security definer set search_path = ''
as $$
begin
  update public.movies set downloads_count=downloads_count+1 where id=new.movie_id;
  return new;
end;
$$;
revoke all on function public.increment_movie_download_count() from public, anon, authenticated;
grant execute on function public.increment_movie_download_count() to service_role;
drop trigger if exists movie_download_count_increment on public.movie_downloads;
create trigger movie_download_count_increment after insert on public.movie_downloads
  for each row execute function public.increment_movie_download_count();
drop index if exists public.movie_downloads_movie_created_idx;

drop policy if exists "Creators can upload their own publisher intros" on public.video_intros;
create policy "Creators can upload their own publisher intros"
  on public.video_intros for insert to authenticated
  with check (created_by=(select auth.uid()) and intro_kind='publisher'
    and is_active=true and is_default=false and studio_private.has_studio_role('creator'));

create or replace function public.studio_submission_media_paths(p_submission_id uuid)
returns text[] language plpgsql security definer set search_path = ''
as $$
declare s public.movie_submissions%rowtype; paths text[]; prefix text; intro_path text;
begin
  if (select auth.uid()) is null then raise exception 'Authentication required.'; end if;
  select * into s from public.movie_submissions where id=p_submission_id;
  if not found then return array[]::text[]; end if;
  if studio_private.has_studio_role('super_admin') then
    if s.status<>'rejected' then raise exception 'Only rejected submissions can be purged by Super Admin.'; end if;
  elsif studio_private.has_studio_role('creator') then
    if s.publisher_id<>(select auth.uid()) or s.status not in ('draft','pending','rejected') then
      raise exception 'You can only clean up your own unapproved submission.';
    end if;
  else raise exception 'Studio access required.'; end if;
  prefix:=s.publisher_id::text||'/studio/'||s.id::text||'/';
  select coalesce(array_agg(distinct o.name),array[]::text[]) into paths
    from storage.objects o where o.bucket_id='oaflix-media' and o.name like prefix||'%';
  if s.intro_id is not null
     and not exists(select 1 from public.movie_submissions x where x.intro_id=s.intro_id and x.id<>s.id)
     and not exists(select 1 from public.movies m where m.intro_id=s.intro_id and m.submission_id is distinct from s.id) then
    select storage_path into intro_path from public.video_intros
      where id=s.intro_id and created_by=s.publisher_id and intro_kind='publisher';
    if intro_path is not null and not (intro_path=any(paths)) then paths:=array_append(paths,intro_path); end if;
  end if;
  return paths;
end;
$$;
revoke all on function public.studio_submission_media_paths(uuid) from public, anon;
grant execute on function public.studio_submission_media_paths(uuid) to authenticated;

create or replace function public.studio_purge_rejected_submission(p_submission_id uuid)
returns void language plpgsql security definer set search_path = ''
as $$
declare s public.movie_submissions%rowtype;
begin
  if (select auth.uid()) is null or not studio_private.has_studio_role('super_admin') then raise exception 'Super Admin access required.'; end if;
  select * into s from public.movie_submissions where id=p_submission_id for update;
  if not found then return; end if;
  if s.status<>'rejected' then raise exception 'Only rejected submissions can be purged.'; end if;
  if exists(select 1 from public.movie_submissions c where c.parent_submission_id=s.id) then
    raise exception 'This series still has linked episode submissions. Remove or reject those episodes first.';
  end if;
  if s.movie_id is not null and exists(select 1 from public.movies m where m.id=s.movie_id and m.is_published=true) then
    raise exception 'A published catalogue title cannot be purged as a rejected submission.';
  end if;
  if s.intro_id is not null
     and not exists(select 1 from public.movie_submissions x where x.intro_id=s.intro_id and x.id<>s.id)
     and not exists(select 1 from public.movies m where m.intro_id=s.intro_id and m.submission_id is distinct from s.id) then
    delete from public.video_intros where id=s.intro_id and created_by=s.publisher_id and intro_kind='publisher';
  end if;
  if s.movie_id is not null then delete from public.movies where id=s.movie_id and is_published=false; end if;
  delete from public.studio_submission_assignments where submission_id=s.id;
  delete from public.studio_notifications where entity_id=s.id::text and user_id is distinct from s.publisher_id;
  delete from public.movie_submissions where id=s.id;
end;
$$;
revoke all on function public.studio_purge_rejected_submission(uuid) from public, anon;
grant execute on function public.studio_purge_rejected_submission(uuid) to authenticated;

create or replace function public.studio_delete_own_submission(p_submission_id uuid)
returns void language plpgsql security definer set search_path = ''
as $$
declare s public.movie_submissions%rowtype;
begin
  if (select auth.uid()) is null or not studio_private.has_studio_role('creator') then raise exception 'Active creator access required.'; end if;
  select * into s from public.movie_submissions where id=p_submission_id for update;
  if not found then return; end if;
  if s.publisher_id<>(select auth.uid()) then raise exception 'You can only delete your own submission.'; end if;
  if s.status not in ('draft','pending','rejected') then raise exception 'Only unapproved submissions can be deleted.'; end if;
  if exists(select 1 from public.movie_submissions c where c.parent_submission_id=s.id) then
    raise exception 'This series still has linked episode submissions. Delete those episodes first.';
  end if;
  if s.intro_id is not null
     and not exists(select 1 from public.movie_submissions x where x.intro_id=s.intro_id and x.id<>s.id)
     and not exists(select 1 from public.movies m where m.intro_id=s.intro_id and m.submission_id is distinct from s.id) then
    delete from public.video_intros where id=s.intro_id and created_by=s.publisher_id and intro_kind='publisher';
  end if;
  if s.movie_id is not null then delete from public.movies where id=s.movie_id and is_published=false; end if;
  delete from public.studio_submission_assignments where submission_id=s.id;
  delete from public.studio_notifications where user_id=s.publisher_id and entity_id=s.id::text;
  delete from public.movie_submissions where id=s.id;
end;
$$;
revoke all on function public.studio_delete_own_submission(uuid) from public, anon;
grant execute on function public.studio_delete_own_submission(uuid) to authenticated;

create or replace function public.studio_list_orphan_submission_media_paths()
returns text[] language plpgsql security definer set search_path = ''
as $$
declare paths text[];
begin
  if (select auth.uid()) is null or not studio_private.has_studio_role('super_admin') then raise exception 'Super Admin access required.'; end if;
  select coalesce(array_agg(distinct o.name),array[]::text[]) into paths
  from storage.objects o
  where o.bucket_id='oaflix-media'
    and o.name ~ '^[0-9a-fA-F-]{36}/studio/[0-9a-fA-F-]{36}/'
    and not exists(
      select 1 from public.movie_submissions s
      where s.poster_path=o.name or s.video_path=o.name or s.trailer_path=o.name
        or exists(select 1 from jsonb_array_elements(coalesce(s.playback_sources,'[]'::jsonb)) x where x->>'path'=o.name)
        or exists(select 1 from jsonb_array_elements(coalesce(s.subtitle_tracks,'[]'::jsonb)) x where x->>'path'=o.name)
        or exists(select 1 from jsonb_array_elements(coalesce(s.audio_tracks,'[]'::jsonb)) x where x->>'path'=o.name))
    and not exists(
      select 1 from public.movies m
      where m.poster_path=o.name or m.video_path=o.name or m.trailer_path=o.name
        or exists(select 1 from jsonb_array_elements(coalesce(m.playback_sources,'[]'::jsonb)) x where x->>'path'=o.name)
        or exists(select 1 from jsonb_array_elements(coalesce(m.subtitle_tracks,'[]'::jsonb)) x where x->>'path'=o.name)
        or exists(select 1 from jsonb_array_elements(coalesce(m.audio_tracks,'[]'::jsonb)) x where x->>'path'=o.name))
    and not exists(select 1 from public.video_intros vi where vi.storage_path=o.name);
  return paths;
end;
$$;
revoke all on function public.studio_list_orphan_submission_media_paths() from public, anon;
grant execute on function public.studio_list_orphan_submission_media_paths() to authenticated;
