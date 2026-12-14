-- OAFLIX Studio: reversible archive ledger and OAFLIX LEARN authoring foundation.
-- Archive never deletes movie rows or media objects. It only removes a title from the Viewer catalogue.

create table if not exists public.studio_archived_movies (
  id uuid primary key default gen_random_uuid(),
  movie_id uuid not null references public.movies(id) on delete restrict,
  archived_by uuid not null references auth.users(id) on delete restrict,
  archived_at timestamptz not null default now(),
  reason text,
  previous_is_published boolean not null,
  previous_status text not null,
  movie_snapshot jsonb not null,
  restored_by uuid references auth.users(id) on delete set null,
  restored_at timestamptz
);
create unique index if not exists studio_archived_movies_one_active_idx
  on public.studio_archived_movies(movie_id) where restored_at is null;
create index if not exists studio_archived_movies_archived_at_idx
  on public.studio_archived_movies(archived_at desc);
alter table public.studio_archived_movies enable row level security;

drop policy if exists "Studio Super Admins manage archive ledger" on public.studio_archived_movies;
create policy "Studio Super Admins manage archive ledger"
  on public.studio_archived_movies for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));
grant select, insert, update on public.studio_archived_movies to authenticated;

create or replace function public.studio_archive_movie(p_movie_id uuid, p_reason text default null)
returns uuid
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  movie_record public.movies%rowtype;
  new_archive_id uuid;
begin
  if not studio_private.has_studio_role('super_admin') then
    raise exception 'Studio Super Admin access required.';
  end if;
  select * into movie_record
  from public.movies
  where id = p_movie_id
  for update;
  if not found then
    raise exception 'Movie not found.';
  end if;
  if exists (
    select 1 from public.studio_archived_movies a
    where a.movie_id = p_movie_id and a.restored_at is null
  ) then
    raise exception 'This movie is already archived.';
  end if;
  insert into public.studio_archived_movies(
    movie_id, archived_by, reason, previous_is_published, previous_status, movie_snapshot
  )
  values (
    movie_record.id, (select auth.uid()), nullif(trim(p_reason), ''),
    movie_record.is_published, movie_record.status, to_jsonb(movie_record)
  )
  returning id into new_archive_id;
  update public.movies
  set is_published = false, updated_at = now()
  where id = p_movie_id;
  return new_archive_id;
end;
$function$;

create or replace function public.studio_restore_movie(p_archive_id uuid)
returns uuid
language plpgsql
security invoker
set search_path = ''
as $function$
declare
  archive_record public.studio_archived_movies%rowtype;
begin
  if not studio_private.has_studio_role('super_admin') then
    raise exception 'Studio Super Admin access required.';
  end if;
  select * into archive_record
  from public.studio_archived_movies
  where id = p_archive_id and restored_at is null
  for update;
  if not found then
    raise exception 'Active archive record not found.';
  end if;
  update public.movies
  set is_published = archive_record.previous_is_published,
      status = archive_record.previous_status,
      updated_at = now()
  where id = archive_record.movie_id;
  if not found then
    raise exception 'Original movie record no longer exists; restore was stopped.';
  end if;
  update public.studio_archived_movies
  set restored_at = now(), restored_by = (select auth.uid())
  where id = p_archive_id;
  return archive_record.movie_id;
end;
$function$;

revoke all on function public.studio_archive_movie(uuid, text) from public, anon;
revoke all on function public.studio_restore_movie(uuid) from public, anon;
grant execute on function public.studio_archive_movie(uuid, text) to authenticated;
grant execute on function public.studio_restore_movie(uuid) to authenticated;

create table if not exists public.studio_courses (
  id uuid primary key default gen_random_uuid(),
  title text not null check (length(trim(title)) > 0),
  slug text not null unique check (slug ~ '^[a-z0-9]+(?:-[a-z0-9]+)*$'),
  description text not null default '',
  level text not null default 'beginner' check (level in ('beginner','intermediate','advanced','all-levels')),
  status text not null default 'draft' check (status in ('draft','submitted','approved','published','rejected','archived')),
  certificate_enabled boolean not null default true,
  created_by uuid not null references auth.users(id) on delete restrict,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  published_at timestamptz
);
create index if not exists studio_courses_creator_status_idx
  on public.studio_courses(created_by, status, updated_at desc);
alter table public.studio_courses enable row level security;

create or replace function studio_private.can_manage_course(target_course_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select (select auth.uid()) is not null and exists (
    select 1 from public.studio_courses c
    where c.id = target_course_id
      and (
        studio_private.has_studio_role('super_admin')
        or (
          c.created_by = (select auth.uid())
          and studio_private.has_studio_role('creator')
          and c.status in ('draft','rejected')
        )
      )
  );
$function$;

create or replace function studio_private.can_view_course(target_course_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select (select auth.uid()) is not null and exists (
    select 1 from public.studio_courses c
    where c.id = target_course_id
      and (
        c.status = 'published'
        or studio_private.can_manage_course(c.id)
      )
  );
$function$;

create table if not exists public.studio_course_modules (
  id uuid primary key default gen_random_uuid(),
  course_id uuid not null references public.studio_courses(id) on delete cascade,
  title text not null check (length(trim(title)) > 0),
  summary text not null default '',
  position integer not null default 0 check (position >= 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists studio_course_modules_order_idx
  on public.studio_course_modules(course_id, position);
alter table public.studio_course_modules enable row level security;

create or replace function studio_private.can_manage_module(target_module_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1 from public.studio_course_modules m
    where m.id = target_module_id
      and studio_private.can_manage_course(m.course_id)
  );
$function$;

create or replace function studio_private.can_view_module(target_module_id uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1 from public.studio_course_modules m
    where m.id = target_module_id
      and studio_private.can_view_course(m.course_id)
  );
$function$;

create table if not exists public.studio_course_lessons (
  id uuid primary key default gen_random_uuid(),
  module_id uuid not null references public.studio_course_modules(id) on delete cascade,
  title text not null check (length(trim(title)) > 0),
  content_type text not null default 'text' check (content_type in ('text','video','resource','quiz')),
  body text not null default '',
  media_path text,
  duration_minutes integer check (duration_minutes is null or duration_minutes > 0),
  is_preview boolean not null default false,
  position integer not null default 0 check (position >= 0),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists studio_course_lessons_order_idx
  on public.studio_course_lessons(module_id, position);
alter table public.studio_course_lessons enable row level security;

create table if not exists public.studio_course_assessments (
  id uuid primary key default gen_random_uuid(),
  course_id uuid not null references public.studio_courses(id) on delete cascade,
  title text not null check (length(trim(title)) > 0),
  instructions text not null default '',
  passing_score integer not null default 70 check (passing_score between 1 and 100),
  questions jsonb not null default '[]'::jsonb check (jsonb_typeof(questions) = 'array'),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists studio_course_assessments_course_idx
  on public.studio_course_assessments(course_id);
alter table public.studio_course_assessments enable row level security;

create table if not exists public.studio_course_enrollments (
  id uuid primary key default gen_random_uuid(),
  course_id uuid not null references public.studio_courses(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  status text not null default 'enrolled' check (status in ('enrolled','completed','cancelled')),
  progress_percent numeric(5,2) not null default 0 check (progress_percent between 0 and 100),
  enrolled_at timestamptz not null default now(),
  completed_at timestamptz,
  unique(course_id, user_id)
);
create index if not exists studio_course_enrollments_user_idx
  on public.studio_course_enrollments(user_id, enrolled_at desc);
alter table public.studio_course_enrollments enable row level security;

create table if not exists public.studio_course_certificates (
  id uuid primary key default gen_random_uuid(),
  course_id uuid not null references public.studio_courses(id) on delete restrict,
  user_id uuid not null references auth.users(id) on delete restrict,
  certificate_number text not null unique,
  verification_code text not null unique,
  issued_at timestamptz not null default now(),
  issued_by uuid references auth.users(id) on delete set null,
  metadata jsonb not null default '{}'::jsonb
);
create index if not exists studio_course_certificates_user_idx
  on public.studio_course_certificates(user_id, issued_at desc);
alter table public.studio_course_certificates enable row level security;

-- Course owners can edit their own draft/rejected courses; only Super Admins can publish.
drop policy if exists "Studio members read permitted courses" on public.studio_courses;
create policy "Studio members read permitted courses"
  on public.studio_courses for select to authenticated
  using (
    status = 'published'
    or created_by = (select auth.uid())
    or studio_private.has_studio_role('super_admin')
  );
drop policy if exists "Studio Super Admins manage courses" on public.studio_courses;
create policy "Studio Super Admins manage courses"
  on public.studio_courses for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));
drop policy if exists "Studio creators create courses" on public.studio_courses;
create policy "Studio creators create courses"
  on public.studio_courses for insert to authenticated
  with check (
    created_by = (select auth.uid())
    and studio_private.has_studio_role('creator')
    and status = 'draft'
  );
drop policy if exists "Studio creators update own draft courses" on public.studio_courses;
create policy "Studio creators update own draft courses"
  on public.studio_courses for update to authenticated
  using (
    created_by = (select auth.uid())
    and studio_private.has_studio_role('creator')
    and status in ('draft','rejected')
  )
  with check (
    created_by = (select auth.uid())
    and studio_private.has_studio_role('creator')
    and status in ('draft','rejected','submitted')
  );

drop policy if exists "Studio members read permitted modules" on public.studio_course_modules;
create policy "Studio members read permitted modules"
  on public.studio_course_modules for select to authenticated
  using (studio_private.can_view_course(course_id));
drop policy if exists "Studio members manage permitted modules" on public.studio_course_modules;
create policy "Studio members manage permitted modules"
  on public.studio_course_modules for all to authenticated
  using (studio_private.can_manage_course(course_id))
  with check (studio_private.can_manage_course(course_id));

drop policy if exists "Studio members read permitted lessons" on public.studio_course_lessons;
create policy "Studio members read permitted lessons"
  on public.studio_course_lessons for select to authenticated
  using (studio_private.can_view_module(module_id));
drop policy if exists "Studio members manage permitted lessons" on public.studio_course_lessons;
create policy "Studio members manage permitted lessons"
  on public.studio_course_lessons for all to authenticated
  using (studio_private.can_manage_module(module_id))
  with check (studio_private.can_manage_module(module_id));

drop policy if exists "Studio members read permitted assessments" on public.studio_course_assessments;
create policy "Studio members read permitted assessments"
  on public.studio_course_assessments for select to authenticated
  using (
    studio_private.has_studio_role('super_admin')
    or exists (
      select 1 from public.studio_courses c
      where c.id = course_id
        and (c.status = 'published' or c.created_by = (select auth.uid()))
    )
  );
drop policy if exists "Studio members manage permitted assessments" on public.studio_course_assessments;
create policy "Studio members manage permitted assessments"
  on public.studio_course_assessments for all to authenticated
  using (studio_private.can_manage_course(course_id))
  with check (studio_private.can_manage_course(course_id));

drop policy if exists "Users read own course enrollments" on public.studio_course_enrollments;
create policy "Users read own course enrollments"
  on public.studio_course_enrollments for select to authenticated
  using (
    user_id = (select auth.uid())
    or studio_private.has_studio_role('super_admin')
  );
drop policy if exists "Users enroll in published courses" on public.studio_course_enrollments;
create policy "Users enroll in published courses"
  on public.studio_course_enrollments for insert to authenticated
  with check (
    user_id = (select auth.uid())
    and exists (
      select 1 from public.studio_courses c
      where c.id = course_id and c.status = 'published'
    )
  );

drop policy if exists "Users read own course certificates" on public.studio_course_certificates;
create policy "Users read own course certificates"
  on public.studio_course_certificates for select to authenticated
  using (
    user_id = (select auth.uid())
    or studio_private.has_studio_role('super_admin')
  );

-- No browser role can issue certificates or forge assessment results.
grant select, insert, update on public.studio_courses to authenticated;
grant select, insert, update, delete on public.studio_course_modules to authenticated;
grant select, insert, update, delete on public.studio_course_lessons to authenticated;
grant select, insert, update, delete on public.studio_course_assessments to authenticated;
grant select, insert on public.studio_course_enrollments to authenticated;
grant select on public.studio_course_certificates to authenticated;

revoke all on function studio_private.can_manage_course(uuid) from public, anon;
revoke all on function studio_private.can_view_course(uuid) from public, anon;
revoke all on function studio_private.can_manage_module(uuid) from public, anon;
revoke all on function studio_private.can_view_module(uuid) from public, anon;
grant usage on schema studio_private to authenticated;
grant execute on function studio_private.can_manage_course(uuid) to authenticated;
grant execute on function studio_private.can_view_course(uuid) to authenticated;
grant execute on function studio_private.can_manage_module(uuid) to authenticated;
grant execute on function studio_private.can_view_module(uuid) to authenticated;

comment on table public.studio_archived_movies is
  'Reversible archive ledger. Movie rows, IDs, engagement records and media objects are preserved.';
comment on table public.studio_courses is
  'OAFLIX LEARN course authoring. Only Super Admins can publish courses.';
comment on table public.studio_course_certificates is
  'Certificate registry; issuing is reserved for trusted server-side completion workflows.';
