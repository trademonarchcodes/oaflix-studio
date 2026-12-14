-- Allow course owners to read their course structure after submitting it for review.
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
        or c.created_by = (select auth.uid())
        or studio_private.has_studio_role('super_admin')
      )
  );
$function$;
revoke all on function studio_private.can_view_course(uuid) from public, anon;
grant execute on function studio_private.can_view_course(uuid) to authenticated;
