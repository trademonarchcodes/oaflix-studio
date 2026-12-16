-- Add the agreed standalone animation, short-clip and sermon categories.
alter table public.movies drop constraint if exists movies_content_type_check;
alter table public.movies add constraint movies_content_type_check
  check (content_type in ('movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon'));
alter table public.movie_submissions drop constraint if exists movie_submissions_content_type_check;
alter table public.movie_submissions add constraint movie_submissions_content_type_check
  check (content_type in ('movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon'));

-- Keep the existing approval RPC behavior and authorization intact while extending its allow-list.
do $migration$
declare v_definition text;
begin
  v_definition := pg_get_functiondef('public.admin_review_movie_submission(uuid,text,timestamp with time zone,text)'::regprocedure);
  v_definition := replace(
    v_definition,
    $old$'movie','series','episode','documentary','short_film','movie_part'$old$,
    $new$'movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon'$new$
  );
  execute v_definition;
end
$migration$;
