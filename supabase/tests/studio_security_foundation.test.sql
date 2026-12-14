-- Run after 20261214210000_studio_security_foundation.sql in a disposable/staging database.
-- Assertions only; this file does not mutate application data.

do $tests$
begin
  if exists (
    select 1
    from public.user_roles ur
    join public.studio_memberships sm on sm.user_id = ur.user_id
    where ur.role = 'viewer'
  ) then
    raise exception 'Viewer accounts must not receive Studio memberships automatically';
  end if;

  if exists (
    select 1
    from public.user_roles ur
    left join public.studio_memberships sm on sm.user_id = ur.user_id
    where ur.role = 'admin'
      and (sm.user_id is null or sm.role <> 'super_admin')
  ) then
    raise exception 'Every legacy admin must be mapped to Studio super_admin';
  end if;

  if exists (
    select 1
    from public.user_roles ur
    left join public.studio_memberships sm on sm.user_id = ur.user_id
    where ur.role = 'publisher'
      and (sm.user_id is null or sm.role <> 'creator')
  ) then
    raise exception 'Every legacy publisher must be mapped to Studio creator';
  end if;

  if not (
    select relrowsecurity
    from pg_class
    where oid = 'public.studio_memberships'::regclass
  ) then
    raise exception 'RLS must be enabled on studio_memberships';
  end if;

  if not (
    select relrowsecurity
    from pg_class
    where oid = 'public.studio_submission_assignments'::regclass
  ) then
    raise exception 'RLS must be enabled on studio_submission_assignments';
  end if;

  if has_function_privilege('anon', 'studio_private.has_studio_role(text)', 'EXECUTE') then
    raise exception 'Anonymous users must not execute Studio authorization helpers';
  end if;

  if not has_function_privilege('authenticated', 'studio_private.has_studio_role(text)', 'EXECUTE') then
    raise exception 'Authenticated role must be able to evaluate Studio RLS helper';
  end if;

  if exists (
    select 1
    from pg_policies
    where schemaname = 'public'
      and tablename = 'studio_submission_assignments'
      and roles @> array['authenticated']::name[]
      and cmd in ('INSERT', 'UPDATE', 'DELETE', 'ALL')
      and policyname <> 'Studio Super Admins manage assignments'
  ) then
    raise exception 'Moderators must not have write policies for assignments';
  end if;

  if exists (
    select 1
    from pg_policies
    where schemaname = 'public'
      and tablename = 'studio_submission_revisions'
      and roles @> array['authenticated']::name[]
      and cmd in ('UPDATE', 'DELETE', 'ALL')
  ) then
    raise exception 'Submission revisions must be immutable through client RLS';
  end if;
end
$tests$;

select 'OAFLIX Studio security foundation assertions passed' as test_result;
