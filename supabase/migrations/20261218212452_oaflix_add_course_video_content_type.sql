-- Allow standalone educational videos through the existing submission and approval flow.
-- This does not change OAFLIX Learn course outlines, permissions, or release scheduling.
alter table public.movies drop constraint movies_content_type_check;
alter table public.movies add constraint movies_content_type_check
  check (content_type in ('movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon','course'));
alter table public.movie_submissions drop constraint movie_submissions_content_type_check;
alter table public.movie_submissions add constraint movie_submissions_content_type_check
  check (content_type in ('movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon','course'));

do $migration$
declare
  v_definition text;
  v_updated text;
begin
  v_definition := pg_get_functiondef('public.admin_review_movie_submission(uuid,text,timestamp with time zone,text)'::regprocedure);
  v_updated := replace(
    v_definition,
    $old$'movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon'$old$,
    $new$'movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon','course'$new$
  );
  if v_updated = v_definition then
    raise exception 'Approval allow-list changed; review the migration before applying.';
  end if;
  execute v_updated;
end
$migration$;
