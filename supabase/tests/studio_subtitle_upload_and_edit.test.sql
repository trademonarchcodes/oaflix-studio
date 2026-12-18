do $test$
declare
  v_admin uuid;
  v_movie public.movies%rowtype;
  v_after public.movies%rowtype;
  v_folder text;
begin
  if not exists(select 1 from storage.buckets where id='oaflix-media' and not public and 'text/vtt'=any(allowed_mime_types)) then
    raise exception 'Private bucket does not accept WebVTT.';
  end if;
  if has_function_privilege('anon','public.studio_edit_existing_content(uuid,uuid,jsonb)','EXECUTE') then
    raise exception 'Anonymous users must not edit subtitle metadata.';
  end if;
  select user_id into v_admin from public.studio_memberships where role='super_admin' and status='active' limit 1;
  select * into v_movie from public.movies where content_type='episode' and archived_at is null limit 1;
  if v_admin is null or v_movie.id is null then raise exception 'Test requires an administrator and episode.'; end if;
  perform set_config('request.jwt.claim.sub','00000000-0000-0000-0000-000000000001',true);
  perform set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-000000000001","role":"authenticated"}',true);
  begin
    perform public.studio_edit_existing_content(null,v_movie.id,'{"subtitle_updates":[{"language":"en","path":"foreign.vtt"}]}'::jsonb);
    raise exception 'Unauthorized edit was accepted';
  exception when raise_exception then
    if sqlerrm<>'You do not have permission to edit content.' then raise; end if;
  end;
  perform set_config('request.jwt.claim.sub',v_admin::text,true);
  perform set_config('request.jwt.claims',jsonb_build_object('sub',v_admin,'role','authenticated')::text,true);
  begin
    perform public.studio_edit_existing_content(null,v_movie.id,'{"subtitle_updates":[{"language":"en","path":"foreign.vtt"}]}'::jsonb);
    raise exception 'Foreign subtitle path was accepted';
  exception when raise_exception then
    if sqlerrm<>'Choose a newly uploaded WebVTT subtitle for this title.' then raise; end if;
  end;
  v_folder := v_admin::text||'/studio/'||coalesce(v_movie.submission_id,v_movie.id)::text||'/';
  begin
    perform public.studio_edit_existing_content(null,v_movie.id,jsonb_build_object('subtitle_updates',
      jsonb_build_array(jsonb_build_object('language','en','path',v_folder||'missing-regression-fixture.vtt'))));
    raise exception 'Missing subtitle was accepted';
  exception when raise_exception then
    if sqlerrm<>'The subtitle upload has not completed.' then raise; end if;
  end;
  select * into v_after from public.movies where id=v_movie.id;
  if to_jsonb(v_after) is distinct from to_jsonb(v_movie) then raise exception 'Validation modified a published title.'; end if;
end
$test$;
select 'Private WebVTT bucket, authorization, path and missing-object checks passed' as result;
