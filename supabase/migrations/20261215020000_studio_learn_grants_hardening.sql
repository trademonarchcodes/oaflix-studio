-- Tighten default grants on OAFLIX Studio Learn and Archive tables.
revoke all on public.studio_archived_movies from anon, authenticated;
revoke all on public.studio_courses from anon, authenticated;
revoke all on public.studio_course_modules from anon, authenticated;
revoke all on public.studio_course_lessons from anon, authenticated;
revoke all on public.studio_course_assessments from anon, authenticated;
revoke all on public.studio_course_enrollments from anon, authenticated;
revoke all on public.studio_course_certificates from anon, authenticated;

grant select, insert, update on public.studio_archived_movies to authenticated;
grant select, insert, update on public.studio_courses to authenticated;
grant select, insert, update, delete on public.studio_course_modules to authenticated;
grant select, insert, update, delete on public.studio_course_lessons to authenticated;
grant select, insert, update, delete on public.studio_course_assessments to authenticated;
grant select, insert on public.studio_course_enrollments to authenticated;
grant select on public.studio_course_certificates to authenticated;
