-- Ensure every website-created Creator auth account enters the Admin application queue.
create or replace function studio_private.notify_studio_super_admins_of_viewer_submission()
returns trigger language plpgsql security definer set search_path = ''
as $function$
declare v_title text; v_body text; v_type text; v_entity text;
begin
  if (select auth.uid()) is not null and new.user_id is distinct from (select auth.uid()) then
    raise exception 'Submission owner does not match the authenticated viewer';
  end if;
  if tg_table_name = 'creator_applications' then
    v_title := 'New Creator application'; v_body := new.applicant_name || ' has requested Creator access.';
    v_type := 'creator_application'; v_entity := 'creator_application';
  else
    v_title := 'New Viewer feedback'; v_body := 'A viewer sent ' || lower(new.category) || ' feedback: ' || new.subject;
    v_type := 'viewer_feedback'; v_entity := 'viewer_feedback';
  end if;
  insert into public.studio_notifications(user_id, notification_type, title, body, entity_type, entity_id)
  select sm.user_id, v_type, v_title, v_body, v_entity, new.id::text
  from public.studio_memberships sm where sm.role = 'super_admin' and sm.status = 'active';
  return new;
end; $function$;

create or replace function studio_private.capture_creator_signup_application()
returns trigger language plpgsql security definer set search_path = ''
as $$
declare v_name text;
begin
  if coalesce(new.raw_user_meta_data->>'account_type','') <> 'creator' then return new; end if;
  v_name := coalesce(nullif(trim(new.raw_user_meta_data->>'full_name'), ''), split_part(coalesce(new.email,''),'@',1), 'Creator applicant');
  insert into public.creator_applications(user_id, applicant_name, email, status, creator_type)
  select new.id, v_name, new.email, 'pending', 'both'
  where not exists (select 1 from public.creator_applications ca where ca.user_id = new.id);
  return new;
end; $$;
revoke all on function studio_private.capture_creator_signup_application() from public, anon, authenticated;
drop trigger if exists manifest_creator_signup_application on auth.users;
create trigger manifest_creator_signup_application after insert on auth.users
for each row execute function studio_private.capture_creator_signup_application();

insert into public.creator_applications(user_id, applicant_name, email, status, creator_type)
select u.id, coalesce(nullif(trim(u.raw_user_meta_data->>'full_name'), ''), split_part(coalesce(u.email,''),'@','1'), 'Creator applicant'),
       u.email, 'pending', 'both'
from auth.users u
where coalesce(u.raw_user_meta_data->>'account_type','') = 'creator'
and not exists (select 1 from public.creator_applications ca where ca.user_id = u.id);

create or replace function public.studio_grant_creator_access(p_application_id uuid)
returns jsonb language plpgsql security definer set search_path = ''
as $$
declare v_app public.creator_applications%rowtype; v_role text;
begin
  if not studio_private.has_studio_role('super_admin') then raise exception 'Only an active Studio Super Admin can grant Creator access'; end if;
  select * into v_app from public.creator_applications where id = p_application_id for update;
  if not found then raise exception 'Creator application not found'; end if;
  if v_app.status = 'declined' then raise exception 'Declined applications cannot be activated'; end if;
  select role into v_role from public.studio_memberships where user_id = v_app.user_id;
  if v_role is not null and v_role <> 'creator' then raise exception 'This account already has a privileged Studio role; no changes were made'; end if;
  insert into public.studio_memberships(user_id, role, status, created_by)
  values (v_app.user_id, 'creator', 'active', (select auth.uid()))
  on conflict (user_id) do update set status = 'active', updated_at = now()
  where public.studio_memberships.role = 'creator';
  update public.creator_applications set status = 'verified', reviewed_at = now(), reviewed_by = (select auth.uid())
  where id = p_application_id;
  return jsonb_build_object('success', true, 'user_id', v_app.user_id, 'role', 'creator', 'status', 'active');
end; $$;
revoke all on function public.studio_grant_creator_access(uuid) from public, anon;
grant execute on function public.studio_grant_creator_access(uuid) to authenticated;