-- Shorts enter the admin queue and publish as soon as they are approved.
-- Ignore any requested release timestamp for short_clip submissions.
do $migration$
declare
  v_definition text;
  v_old text := $old$if p_release_at is not null and p_release_at between now()-interval '5 minutes' and now()+interval '1 minute' then scheduled_at:=now();
  elsif p_release_at is not null and p_release_at between now()+interval '6 days 23 hours 55 minutes' and now()+interval '7 days 5 minutes' then scheduled_at:=now()+interval '7 days';
  else scheduled_at:=coalesce(p_release_at,s.requested_release_at,now()+interval '7 days'); end if;$old$;
  v_new text := $new$if s.content_type = 'short_clip' then
    scheduled_at := now();
  elsif p_release_at is not null and p_release_at between now()-interval '5 minutes' and now()+interval '1 minute' then scheduled_at:=now();
  elsif p_release_at is not null and p_release_at between now()+interval '6 days 23 hours 55 minutes' and now()+interval '7 days 5 minutes' then scheduled_at:=now()+interval '7 days';
  else scheduled_at:=coalesce(p_release_at,s.requested_release_at,now()+interval '7 days'); end if;$new$;
begin
  v_definition := pg_get_functiondef('public.admin_review_movie_submission(uuid,text,timestamp with time zone,text)'::regprocedure);
  if position(v_old in v_definition) = 0 then
    if position('if s.content_type = ''short_clip'' then' in v_definition) > 0 then return; end if;
    raise exception 'Could not locate the release scheduling block.';
  end if;
  v_definition := replace(v_definition, v_old, v_new);
  execute v_definition;
end
$migration$;
