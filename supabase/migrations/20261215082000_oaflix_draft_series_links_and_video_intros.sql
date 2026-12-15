-- OAFLIX draft-series linking and reusable pre-roll intro library.
alter table public.movie_submissions
  add column if not exists parent_submission_id uuid references public.movie_submissions(id) on delete set null,
  add column if not exists intro_id uuid;
alter table public.movies add column if not exists intro_id uuid;

create index if not exists movie_submissions_parent_submission_idx on public.movie_submissions(parent_submission_id);
create index if not exists movies_intro_id_idx on public.movies(intro_id);

create table if not exists public.video_intros (
  id uuid primary key default gen_random_uuid(),
  title text not null,
  intro_kind text not null default 'brand' check (intro_kind in ('brand','recap','trailer','other')),
  storage_path text not null unique,
  is_active boolean not null default true,
  is_default boolean not null default false,
  created_by uuid not null references auth.users(id) on delete restrict,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  constraint video_intros_title_nonempty check (length(trim(title)) between 1 and 120)
);
alter table public.video_intros enable row level security;
drop policy if exists "Active OAFLIX intros readable by signed-in viewers" on public.video_intros;
create policy "Active OAFLIX intros readable by signed-in viewers" on public.video_intros
  for select to authenticated using (is_active or public.has_role('admin'));
drop policy if exists "OAFLIX admins manage intro library" on public.video_intros;
create policy "OAFLIX admins manage intro library" on public.video_intros
  for all to authenticated using (public.has_role('admin')) with check (public.has_role('admin'));
grant select,insert,update,delete on public.video_intros to authenticated;

alter table public.movies add constraint movies_intro_id_fkey
  foreign key (intro_id) references public.video_intros(id) on delete set null;
alter table public.movie_submissions add constraint movie_submissions_intro_id_fkey
  foreign key (intro_id) references public.video_intros(id) on delete set null;
create unique index if not exists video_intros_one_active_default
  on public.video_intros(is_default) where is_default = true and is_active = true;

drop policy if exists "OAFLIX viewers read platform intro media" on storage.objects;
create policy "OAFLIX viewers read platform intro media" on storage.objects
  for select to authenticated using (bucket_id='oaflix-media' and (storage.foldername(name))[3]='platform-intros');

create or replace function public.sync_oaflix_submission_relationships()
returns trigger language plpgsql security definer set search_path = ''
as $function$
begin
  if new.movie_id is not null then
    update public.movies set intro_id = new.intro_id where id = new.movie_id;
  end if;
  if new.content_type = 'series' and new.status = 'approved' and new.movie_id is not null then
    update public.movie_submissions
      set parent_content_id = new.movie_id, parent_submission_id = null, updated_at = now()
      where parent_submission_id = new.id and content_type = 'episode' and parent_content_id is null;
  end if;
  return new;
end;
$function$;
drop trigger if exists sync_oaflix_submission_relationships on public.movie_submissions;
create trigger sync_oaflix_submission_relationships after update of movie_id,status,intro_id
  on public.movie_submissions for each row execute function public.sync_oaflix_submission_relationships();

create or replace function public.resolve_oaflix_episode_parent()
returns trigger language plpgsql security definer set search_path = ''
as $function$
declare resolved_parent uuid;
begin
  if new.content_type = 'episode' and new.parent_submission_id is not null then
    select movie_id into resolved_parent from public.movie_submissions
      where id = new.parent_submission_id and content_type = 'series' and status = 'approved';
    if resolved_parent is not null then
      new.parent_content_id := resolved_parent;
      new.parent_submission_id := null;
    end if;
  end if;
  return new;
end;
$function$;
drop trigger if exists resolve_oaflix_episode_parent on public.movie_submissions;
create trigger resolve_oaflix_episode_parent before insert or update of parent_submission_id,content_type
  on public.movie_submissions for each row execute function public.resolve_oaflix_episode_parent();

alter table public.movie_submissions drop constraint if exists movie_submissions_parent_link_check;
alter table public.movie_submissions add constraint movie_submissions_parent_link_check
  check (not (parent_content_id is not null and parent_submission_id is not null));
