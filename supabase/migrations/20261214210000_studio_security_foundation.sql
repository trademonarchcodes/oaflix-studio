-- OAFLIX Studio foundation: isolated roles, review assignments, revisions, audit and notifications.
-- Additive only: legacy Viewer roles, tables, storage buckets and policies remain in place.

begin;

create schema if not exists studio_private;
revoke all on schema studio_private from public;

create table if not exists public.studio_memberships (
  user_id uuid primary key references auth.users(id) on delete cascade,
  role text not null check (role in ('super_admin', 'moderator', 'creator')),
  is_active boolean not null default true,
  created_by uuid references auth.users(id) on delete set null,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

comment on table public.studio_memberships is
  'OAFLIX Studio-only roles. Kept separate from legacy public.user_roles so Viewer authorization is unchanged.';

-- Map only existing administrators and publishers. Ordinary viewers are never promoted.
insert into public.studio_memberships (user_id, role, created_by)
select user_id,
       case role when 'admin' then 'super_admin' when 'publisher' then 'creator' end,
       user_id
from public.user_roles
where role in ('admin', 'publisher')
on conflict (user_id) do nothing;

create table if not exists public.studio_submission_assignments (
  id uuid primary key default gen_random_uuid(),
  submission_id uuid not null references public.movie_submissions(id) on delete cascade,
  moderator_id uuid not null references auth.users(id) on delete cascade,
  assigned_by uuid not null references auth.users(id) on delete restrict,
  assigned_at timestamptz not null default now(),
  due_at timestamptz,
  notes text,
  unique (submission_id, moderator_id)
);

create index if not exists studio_submission_assignments_moderator_idx
  on public.studio_submission_assignments (moderator_id, assigned_at desc);
create index if not exists studio_submission_assignments_submission_idx
  on public.studio_submission_assignments (submission_id);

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
  on public.studio_submission_revisions (submission_id, revision_number desc);

create table if not exists public.studio_audit_logs (
  id uuid primary key default gen_random_uuid(),
  actor_id uuid references auth.users(id) on delete set null,
  action text not null,
  entity_type text not null,
  entity_id text,
  before_state jsonb,
  after_state jsonb,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists studio_audit_logs_created_at_idx
  on public.studio_audit_logs (created_at desc);
create index if not exists studio_audit_logs_entity_idx
  on public.studio_audit_logs (entity_type, entity_id, created_at desc);

create table if not exists public.studio_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  notification_type text not null,
  title text not null,
  body text not null default '',
  entity_type text,
  entity_id text,
  read_at timestamptz,
  created_at timestamptz not null default now()
);

create index if not exists studio_notifications_user_unread_idx
  on public.studio_notifications (user_id, created_at desc) where read_at is null;

-- Private authorization helpers: not exposed through the Supabase Data API.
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
         and sm.role = required_role
         and sm.is_active = true
     );
$function$;

create or replace function studio_private.is_assigned_moderator(target_submission_id uuid)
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
       join public.studio_submission_assignments sa
         on sa.moderator_id = sm.user_id
       where sm.user_id = (select auth.uid())
         and sm.role = 'moderator'
         and sm.is_active = true
         and sa.submission_id = target_submission_id
     );
$function$;

revoke all on function studio_private.has_studio_role(text) from public;
revoke all on function studio_private.is_assigned_moderator(uuid) from public;
grant usage on schema studio_private to authenticated;
grant execute on function studio_private.has_studio_role(text) to authenticated;
grant execute on function studio_private.is_assigned_moderator(uuid) to authenticated;

alter table public.studio_memberships enable row level security;
alter table public.studio_submission_assignments enable row level security;
alter table public.studio_submission_revisions enable row level security;
alter table public.studio_audit_logs enable row level security;
alter table public.studio_notifications enable row level security;

-- Membership directory: users see their own Studio role; Super Admins administer memberships.
drop policy if exists "Studio users read own membership" on public.studio_memberships;
create policy "Studio users read own membership"
on public.studio_memberships for select to authenticated
using (user_id = (select auth.uid()) or studio_private.has_studio_role('super_admin'));

drop policy if exists "Studio Super Admins insert memberships" on public.studio_memberships;
create policy "Studio Super Admins insert memberships"
on public.studio_memberships for insert to authenticated
with check (studio_private.has_studio_role('super_admin'));

drop policy if exists "Studio Super Admins update memberships" on public.studio_memberships;
create policy "Studio Super Admins update memberships"
on public.studio_memberships for update to authenticated
using (studio_private.has_studio_role('super_admin'))
with check (studio_private.has_studio_role('super_admin'));

-- Moderators can see only assignments addressed to them. Super Admins can administer all.
drop policy if exists "Studio Super Admins manage assignments" on public.studio_submission_assignments;
create policy "Studio Super Admins manage assignments"
on public.studio_submission_assignments for all to authenticated
using (studio_private.has_studio_role('super_admin'))
with check (studio_private.has_studio_role('super_admin'));

drop policy if exists "Moderators read own assignments" on public.studio_submission_assignments;
create policy "Moderators read own assignments"
on public.studio_submission_assignments for select to authenticated
using (moderator_id = (select auth.uid())
       and studio_private.has_studio_role('moderator'));

-- Revisions are immutable to creators and moderators; only Super Admins can add revisions.
drop policy if exists "Studio members read permitted revisions" on public.studio_submission_revisions;
create policy "Studio members read permitted revisions"
on public.studio_submission_revisions for select to authenticated
using (
  studio_private.has_studio_role('super_admin')
  or exists (
    select 1 from public.movie_submissions ms
    where ms.id = submission_id and ms.publisher_id = (select auth.uid())
  )
  or studio_private.is_assigned_moderator(submission_id)
);

drop policy if exists "Studio Super Admins create revisions" on public.studio_submission_revisions;
create policy "Studio Super Admins create revisions"
on public.studio_submission_revisions for insert to authenticated
with check (
  studio_private.has_studio_role('super_admin')
  and created_by = (select auth.uid())
);

-- Audit trail: Super Admins may read and append; no client-side update/delete policy exists.
drop policy if exists "Studio Super Admins read audit logs" on public.studio_audit_logs;
create policy "Studio Super Admins read audit logs"
on public.studio_audit_logs for select to authenticated
using (studio_private.has_studio_role('super_admin'));

drop policy if exists "Studio Super Admins append audit logs" on public.studio_audit_logs;
create policy "Studio Super Admins append audit logs"
on public.studio_audit_logs for insert to authenticated
with check (
  studio_private.has_studio_role('super_admin')
  and (actor_id is null or actor_id = (select auth.uid()))
);

-- Notifications are private to their recipient. Only the read timestamp is updateable.
drop policy if exists "Studio users read own notifications" on public.studio_notifications;
create policy "Studio users read own notifications"
on public.studio_notifications for select to authenticated
using (user_id = (select auth.uid()));

drop policy if exists "Studio users mark own notifications read" on public.studio_notifications;
create policy "Studio users mark own notifications read"
on public.studio_notifications for update to authenticated
using (user_id = (select auth.uid()))
with check (user_id = (select auth.uid()));

grant select on public.studio_memberships to authenticated;
grant insert, update on public.studio_memberships to authenticated;
grant select, insert, update, delete on public.studio_submission_assignments to authenticated;
grant select, insert on public.studio_submission_revisions to authenticated;
grant select, insert on public.studio_audit_logs to authenticated;
grant select on public.studio_notifications to authenticated;
grant update (read_at) on public.studio_notifications to authenticated;

-- Extend submission access without removing or weakening any Viewer-era policies.
drop policy if exists "Studio Super Admins manage submissions" on public.movie_submissions;
create policy "Studio Super Admins manage submissions"
on public.movie_submissions for all to authenticated
using (studio_private.has_studio_role('super_admin'))
with check (studio_private.has_studio_role('super_admin'));

drop policy if exists "Assigned Studio moderators read submissions" on public.movie_submissions;
create policy "Assigned Studio moderators read submissions"
on public.movie_submissions for select to authenticated
using (studio_private.is_assigned_moderator(id));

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

-- A Studio Super Admin may manage the catalogue independently of the legacy Viewer admin role.
drop policy if exists "Studio Super Admins manage catalogue" on public.movies;
create policy "Studio Super Admins manage catalogue"
on public.movies for all to authenticated
using (studio_private.has_studio_role('super_admin'))
with check (studio_private.has_studio_role('super_admin'));

commit;
