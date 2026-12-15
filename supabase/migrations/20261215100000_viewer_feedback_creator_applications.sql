-- Viewer feedback and creator applications, with private Super Admin notifications.
-- Viewer clients can submit only their own records. Only active Studio Super Admins can review them.

create table if not exists public.viewer_feedback (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  category text not null default 'general' check (category in ('general','suggestion','problem','playback','account')),
  subject text not null,
  message text not null,
  status text not null default 'new' check (status in ('new','reviewed','resolved','closed')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz null,
  reviewed_by uuid null references auth.users(id) on delete set null
);

create index if not exists viewer_feedback_created_idx on public.viewer_feedback(created_at desc);
alter table public.viewer_feedback enable row level security;
grant insert, select on public.viewer_feedback to authenticated;
drop policy if exists "Viewers can submit feedback" on public.viewer_feedback;
create policy "Viewers can submit feedback" on public.viewer_feedback
  for insert to authenticated with check (user_id = (select auth.uid()));
drop policy if exists "Viewers can read their own feedback" on public.viewer_feedback;
create policy "Viewers can read their own feedback" on public.viewer_feedback
  for select to authenticated using (user_id = (select auth.uid()));
drop policy if exists "Studio Super Admins can review viewer feedback" on public.viewer_feedback;
create policy "Studio Super Admins can review viewer feedback" on public.viewer_feedback
  for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));
grant update (status, reviewed_at, reviewed_by) on public.viewer_feedback to authenticated;

create table if not exists public.creator_applications (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  applicant_name text not null,
  whatsapp_number text null,
  phone_number text null,
  email text null,
  introduction text null,
  status text not null default 'pending' check (status in ('pending','reviewing','approved','declined')),
  created_at timestamptz not null default now(),
  reviewed_at timestamptz null,
  reviewed_by uuid null references auth.users(id) on delete set null,
  constraint creator_application_contact_required check (
    nullif(trim(coalesce(whatsapp_number,'')), '') is not null
    or nullif(trim(coalesce(phone_number,'')), '') is not null
    or nullif(trim(coalesce(email,'')), '') is not null
  )
);

create index if not exists creator_applications_created_idx on public.creator_applications(created_at desc);
create index if not exists creator_applications_status_idx on public.creator_applications(status, created_at desc);
alter table public.creator_applications enable row level security;
grant insert, select on public.creator_applications to authenticated;
drop policy if exists "Viewers can submit creator applications" on public.creator_applications;
create policy "Viewers can submit creator applications" on public.creator_applications
  for insert to authenticated with check (user_id = (select auth.uid()));
drop policy if exists "Viewers can read their own creator applications" on public.creator_applications;
create policy "Viewers can read their own creator applications" on public.creator_applications
  for select to authenticated using (user_id = (select auth.uid()));
drop policy if exists "Studio Super Admins can review creator applications" on public.creator_applications;
create policy "Studio Super Admins can review creator applications" on public.creator_applications
  for all to authenticated
  using (studio_private.has_studio_role('super_admin'))
  with check (studio_private.has_studio_role('super_admin'));
grant update (status, reviewed_at, reviewed_by) on public.creator_applications to authenticated;

create schema if not exists studio_private;

create or replace function studio_studio_private.notify_studio_super_admins_of_viewer_submission()
returns trigger
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_title text;
  v_body text;
  v_type text;
  v_entity text;
begin
  if new.user_id is distinct from (select auth.uid()) then
    raise exception 'Submission owner does not match the authenticated viewer';
  end if;

  if tg_table_name = 'creator_applications' then
    v_title := 'New Creator application';
    v_body := new.applicant_name || ' has requested Creator access.';
    v_type := 'creator_application';
    v_entity := 'creator_application';
  else
    v_title := 'New Viewer feedback';
    v_body := 'A viewer sent ' || lower(new.category) || ' feedback: ' || new.subject;
    v_type := 'viewer_feedback';
    v_entity := 'viewer_feedback';
  end if;

  insert into public.studio_notifications(user_id, notification_type, title, body, entity_type, entity_id)
  select sm.user_id, v_type, v_title, v_body, v_entity, new.id::text
  from public.studio_memberships sm
  where sm.role = 'super_admin' and sm.status = 'active';

  return new;
end;
$function$;

drop trigger if exists notify_super_admins_creator_application on public.creator_applications;
create trigger notify_super_admins_creator_application
  after insert on public.creator_applications
  for each row execute function studio_private.notify_studio_super_admins_of_viewer_submission();

drop trigger if exists notify_super_admins_viewer_feedback on public.viewer_feedback;
create trigger notify_super_admins_viewer_feedback
  after insert on public.viewer_feedback
  for each row execute function studio_private.notify_studio_super_admins_of_viewer_submission();

revoke all on schema studio_private from public, anon, authenticated;
revoke all on function studio_private.notify_studio_super_admins_of_viewer_submission() from public, anon, authenticated;
