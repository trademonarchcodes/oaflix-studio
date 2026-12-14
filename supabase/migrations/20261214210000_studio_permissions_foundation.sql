-- OAFLIX Studio foundation: isolated Studio permissions and operational records.
-- Additive only: preserves legacy user_roles, movies, submissions, storage buckets and Viewer policies.

create table if not exists public.studio_memberships (
  user_id uuid primary key references auth.users(id) on delete cascade,
  role text not null check (role in ('super_admin', 'moderator', 'creator')),
  status text not null default 'active' check (status in ('active', 'suspended')),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  created_by uuid null references auth.users(id) on delete set null
);

create index if not exists studio_memberships_role_status_idx
  on public.studio_memberships(role, status);

-- Studio membership lookup is isolated from the legacy Viewer role system.
create or replace function public.has_studio_role(required_role text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $function$
  select exists (
    select 1
    from public.studio_memberships sm
    where sm.user_id = (select auth.uid())
      and sm.status = 'active'
      and sm.role = required_role
  );
$function$;

revoke all on function public.has_studio_role(text) from public;
grant execute on function public.has_studio_role(text) to authenticated;

alter table public.studio_memberships enable row level security;

drop policy if exists "Studio members can read their own membership" on public.studio_memberships;
create policy "Studio members can read their own membership"
  on public.studio_memberships
  for select
  to authenticated
  using (
    user_id = (select auth.uid())
    or public.has_studio_role('super_admin')
  );

-- Assignment records reference the existing submission IDs; no submission data is copied.
create table if not exists public.studio_submission_assignments (
  id uuid primary key default gen_random_uuid(),
  submission_id uuid not null references public.movie_submissions(id) on delete cascade,
  moderator_id uuid not null references auth.users(id) on delete restrict,
  assigned_by uuid not null references auth.users(id) on delete restrict,
  assigned_at timestamptz not null default now(),
  due_at timestamptz null,
  status text not null default 'assigned'
    check (status in ('assigned', 'in_review', 'completed', 'reassigned')),
  unique (submission_id)
);

create index if not exists studio_submission_assignments_moderator_idx
  on public.studio_submission_assignments(moderator_id, status);
create index if not exists studio_submission_assignments_submission_idx
  on public.studio_submission_assignments(submission_id);

alter table public.studio_submission_assignments enable row level security;

drop policy if exists "Studio admins and assigned moderators can read assignments"
  on public.studio_submission_assignments;
create policy "Studio admins and assigned moderators can read assignments"
  on public.studio_submission_assignments
  for select
  to authenticated
  using (
    public.has_studio_role('super_admin')
    or (
      moderator_id = (select auth.uid())
      and public.has_studio_role('moderator')
    )
  );

-- Audit log writes are reserved for trusted server-side operations.
create table if not exists public.studio_audit_logs (
  id bigint generated always as identity primary key,
  actor_id uuid null references auth.users(id) on delete set null,
  action text not null,
  entity_type text not null,
  entity_id text null,
  before_data jsonb null,
  after_data jsonb null,
  metadata jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists studio_audit_logs_created_at_idx
  on public.studio_audit_logs(created_at desc);
create index if not exists studio_audit_logs_entity_idx
  on public.studio_audit_logs(entity_type, entity_id);

alter table public.studio_audit_logs enable row level security;

drop policy if exists "Only Studio super admins can read audit logs"
  on public.studio_audit_logs;
create policy "Only Studio super admins can read audit logs"
  on public.studio_audit_logs
  for select
  to authenticated
  using (public.has_studio_role('super_admin'));

-- Notifications are private to the recipient. Creation and privileged changes
-- are performed by trusted server-side code, not by arbitrary clients.
create table if not exists public.studio_notifications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  notification_type text not null,
  title text not null,
  body text not null default '',
  entity_type text null,
  entity_id text null,
  created_at timestamptz not null default now(),
  read_at timestamptz null
);

create index if not exists studio_notifications_user_created_idx
  on public.studio_notifications(user_id, created_at desc);

-- Authenticated clients may read only rows permitted by the RLS policies below.
grant select on public.studio_memberships to authenticated;
grant select on public.studio_submission_assignments to authenticated;
grant select on public.studio_audit_logs to authenticated;
grant select on public.studio_notifications to authenticated;

alter table public.studio_notifications enable row level security;

drop policy if exists "Users can read their own Studio notifications"
  on public.studio_notifications;
create policy "Users can read their own Studio notifications"
  on public.studio_notifications
  for select
  to authenticated
  using (user_id = (select auth.uid()));

-- Bootstrap only existing OAFLIX admins and publishers. Viewer accounts are not
-- granted Studio access. Existing legacy roles are never modified.
insert into public.studio_memberships(user_id, role, status)
select ur.user_id,
       case ur.role
         when 'admin' then 'super_admin'
         when 'publisher' then 'creator'
       end,
       'active'
from public.user_roles ur
where ur.role in ('admin', 'publisher')
on conflict (user_id) do nothing;

comment on table public.studio_memberships is
  'Studio-only permissions; intentionally separate from legacy OAFLIX Viewer roles.';
comment on table public.studio_submission_assignments is
  'Moderator assignments for existing movie submissions; final approval remains Super Admin-only.';
comment on table public.studio_audit_logs is
  'Append-only operational audit history written by trusted server-side services.';
comment on table public.studio_notifications is
  'Private OAFLIX Studio notifications addressed to individual users.';
