-- Run after the OAFLIX Studio runtime authorization migration.
do $tests$
begin
  if to_regprocedure('public.has_studio_role(text)') is not null then
    raise exception 'Exposed public Studio role helper must be removed';
  end if;
  if has_function_privilege('anon', 'studio_private.has_studio_role(text)', 'EXECUTE') then
    raise exception 'Anonymous users must not execute the private Studio role helper';
  end if;
  if not has_function_privilege('authenticated', 'studio_private.has_studio_role(text)', 'EXECUTE') then
    raise exception 'Authenticated users must be able to evaluate Studio RLS';
  end if;
  if exists (
    select 1 from public.user_roles ur
    join public.studio_memberships sm on sm.user_id = ur.user_id
    where ur.role = 'viewer'
  ) then
    raise exception 'Legacy Viewer users must not be promoted automatically';
  end if;
  if not (select relrowsecurity from pg_class where oid='public.studio_memberships'::regclass) then
    raise exception 'Studio memberships must have RLS enabled';
  end if;
  if not (select relrowsecurity from pg_class where oid='public.studio_submission_revisions'::regclass) then
    raise exception 'Submission revisions must have RLS enabled';
  end if;
  if exists (
    select 1 from pg_policies
    where schemaname='public'
      and tablename='studio_submission_revisions'
      and cmd in ('UPDATE','DELETE','ALL')
      and roles @> array['authenticated']::name[]
  ) then
    raise exception 'Submission revision snapshots must remain immutable to clients';
  end if;
end
$tests$;
select 'OAFLIX Studio runtime authorization checks passed' as test_result;
