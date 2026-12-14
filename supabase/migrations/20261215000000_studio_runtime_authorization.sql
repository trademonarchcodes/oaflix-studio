-- OAFLIX Studio runtime authorization and creator workflows.
-- Uses a non-exposed helper schema and adds only Studio-specific access paths.

create schema if not exists studio_private;
revoke all on schema studio_private from public, anon;
grant usage on schema studio_private to authenticated;

create or replace function studio_private.has_studio_role(required_role text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select (select auth.uid()) is not null
     and exists (
       select 1
       from public.studio_memberships sm
       where sm.user_id = (select auth.uid())
         and sm.status = 'active'
         and sm.role = required_role
     );
$function$;

revoke all on function studio_private.has_studio_role(text) from public, anon;
grant execute on function studio_private.has_studio_role(text) to authenticated;

-- Replace the exposed helper-backed policies with the private helper.
drop policy if exists "Studio members can read their own membership" on public.studio_memberships;
create policy "Studio members can read their own membership"
  on public.studio_memberships for select to authenticated
  using (
    user_id = (select auth.uid())
    or studio_private.has_studio_role('super_admin')
  );

drop policy if exists "Studio Super Admins insert memberships" on public.studio_memberships;
create policy "Studio Super Admins insert memberships"
  on public.studio_memberships for insert to authenticated
  with check (studio_private.has_studio_role('super_admin'));

drop policy if exists "Studio Super Admins update memberships" on public.studio_memberships;
create policy "Studio Super Admins update memberships"
  on public.studio_memberships for update to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));

grant insert, update on public.studio_memberships to authenticated;

drop policy if exists "Studio admins and assigned moderators can read assignments"
  on public.studio_submission_assignments;
create policy "Studio admins and assigned moderators can read assignments"
  on public.studio_submission_assignments for select to authenticated
  using (
    studio_private.has_studio_role('super_admin')
    or (
      moderator_id = (select auth.uid())
      and studio_private.has_studio_role('moderator')
    )
  );

drop policy if exists "Studio Super Admins manage assignments"
  on public.studio_submission_assignments;
create policy "Studio Super Admins manage assignments"
  on public.studio_submission_assignments for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));

grant insert, update, delete on public.studio_submission_assignments to authenticated;

drop policy if exists "Only Studio super admins can read audit logs"
  on public.studio_audit_logs;
create policy "Only Studio super admins can read audit logs"
  on public.studio_audit_logs for select to authenticated
  using (studio_private.has_studio_role('super_admin'));

-- Extend the existing Viewer-era submission table without altering its legacy policies.
drop policy if exists "Studio Super Admins manage submissions" on public.movie_submissions;
create policy "Studio Super Admins manage submissions"
  on public.movie_submissions for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));

drop policy if exists "Assigned Studio moderators read submissions" on public.movie_submissions;
create policy "Assigned Studio moderators read submissions"
  on public.movie_submissions for select to authenticated
  using (
    exists (
      select 1 from public.studio_submission_assignments sa
      where sa.submission_id = movie_submissions.id
        and sa.moderator_id = (select auth.uid())
    )
    and studio_private.has_studio_role('moderator')
  );

drop policy if exists "Studio creators create own submissions" on public.movie_submissions;
create policy "Studio creators create own submissions"
  on public.movie_submissions for insert to authenticated
  with check (
    publisher_id = (select auth.uid())
    and studio_private.has_studio_role('creator')
    and status in ('draft', 'pending')
  );

drop policy if exists "Studio creators update own unreviewed submissions" on public.movie_submissions;
create policy "Studio creators update own unreviewed submissions"
  on public.movie_submissions for update to authenticated
  using (
    publisher_id = (select auth.uid())
    and studio_private.has_studio_role('creator')
    and status in ('draft', 'rejected')
  )
  with check (
    publisher_id = (select auth.uid())
    and studio_private.has_studio_role('creator')
    and status in ('draft', 'pending', 'rejected')
  );

drop policy if exists "Studio Super Admins manage catalogue" on public.movies;
create policy "Studio Super Admins manage catalogue"
  on public.movies for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));

-- Immutable snapshots support review history without changing submission identity.
create table if not exists public.studio_submission_revisions (
  id uuid primary key default gen_random_uuid(),
  submission_id uuid not null references public.movie_submissions(id) on delete cascade,
  revision_number integer not null check (revision_number > 0),
  created_by uuid not null references auth.users(id) on delete restrict,
  change_summary text,
  snapshot jsonb not null,
  created_at timestamptz not null default now(),
  unique (submission_id, revision_number)
);
create index if not exists studio_submission_revisions_submission_idx
  on public.studio_submission_revisions(submission_id, revision_number desc);
alter table public.studio_submission_revisions enable row level security;

drop policy if exists "Studio members read permitted revisions" on public.studio_submission_revisions;
create policy "Studio members read permitted revisions"
  on public.studio_submission_revisions for select to authenticated
  using (
    studio_private.has_studio_role('super_admin')
    or exists (
      select 1 from public.movie_submissions ms
      where ms.id = studio_submission_revisions.submission_id and ms.publisher_id = (select auth.uid())
    )
    or exists (
      select 1 from public.studio_submission_assignments sa
      where sa.submission_id = submission_id
        and sa.moderator_id = (select auth.uid())
        and studio_private.has_studio_role('moderator')
    )
  );

grant select on public.studio_submission_revisions to authenticated;

-- Remove the old exposed authorization helper after all policies have moved.
drop function if exists public.has_studio_role(text);

comment on schema studio_private is
  'Private OAFLIX Studio authorization helpers; not exposed through the Supabase Data API.';
