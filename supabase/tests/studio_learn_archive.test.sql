-- OAFLIX Studio Learn and Archive regression checks.
do $tests$
declare
  table_name text;
begin
  foreach table_name in array array[
    'studio_archived_movies',
    'studio_courses',
    'studio_course_modules',
    'studio_course_lessons',
    'studio_course_assessments',
    'studio_course_enrollments',
    'studio_course_certificates'
  ] loop
    if not (
      select c.relrowsecurity
      from pg_class c
      where c.oid = format('public.%I', table_name)::regclass
    ) then
      raise exception 'RLS is not enabled on %', table_name;
    end if;
  end loop;

  if has_function_privilege('anon', 'public.studio_archive_movie(uuid,text)', 'EXECUTE')
     or has_function_privilege('anon', 'public.studio_restore_movie(uuid)', 'EXECUTE') then
    raise exception 'Anonymous users must not execute archive operations';
  end if;

  if has_function_privilege('authenticated', 'public.studio_course_certificates', 'INSERT') then
    raise exception 'Browser clients must not issue certificates directly';
  end if;

  if has_function_privilege('authenticated', 'studio_private.can_manage_course(uuid)', 'EXECUTE') = false then
    raise exception 'Authenticated role must evaluate course ownership policies';
  end if;
end
$tests$;
select 'OAFLIX Studio Learn and Archive checks passed' as test_result;
