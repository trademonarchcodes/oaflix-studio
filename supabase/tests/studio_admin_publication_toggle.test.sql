-- Tests run without committing changes to live catalogue records.
do $test$
declare
  v_admin uuid;
  v_initial public.movies%rowtype;
  v_changed public.movies%rowtype;
begin
  if has_function_privilege('anon','public.admin_set_movie_publication(uuid,boolean)','EXECUTE')
     or has_function_privilege('anon','studio_private.admin_set_movie_publication(uuid,boolean)','EXECUTE')
     or not has_function_privilege('authenticated','public.admin_set_movie_publication(uuid,boolean)','EXECUTE') then
    raise exception 'Publication action permissions are incorrect.';
  end if;

  perform set_config('request.jwt.claim.sub','00000000-0000-0000-0000-000000000001',true);
  perform set_config('request.jwt.claims','{"sub":"00000000-0000-0000-0000-000000000001","role":"authenticated"}',true);
  begin
    perform public.admin_set_movie_publication('00000000-0000-0000-0000-000000000001',false);
    raise exception 'Unauthorized caller was not rejected';
  exception when raise_exception then
    if sqlerrm <> 'Administrator access required.' then raise; end if;
  end;

  select user_id into v_admin from public.studio_memberships
  where role='super_admin' and status='active' limit 1;
  select m.* into v_initial from public.movies m
  where m.archived_at is null and m.is_published and m.moderation_status='approved'
    and public.oaflix_movie_is_playable(m.id) and m.content_type in ('movie','episode','series')
  order by case when m.content_type='episode' then 0 when m.content_type='movie' then 1 else 2 end limit 1;
  if v_admin is null or v_initial.id is null then
    raise exception 'Publication integration test requires an existing active admin and released title.';
  end if;
  perform set_config('request.jwt.claim.sub',v_admin::text,true);
  perform set_config('request.jwt.claims',jsonb_build_object('sub',v_admin,'role','authenticated')::text,true);

  -- The deliberate exception rolls back both actions and all related notification/audit changes.
  begin
    perform public.admin_set_movie_publication(v_initial.id,false);
    select * into v_changed from public.movies where id=v_initial.id;
    if v_changed.is_published or v_changed.is_featured or v_changed.moderation_status <> 'approved'
        or public.oaflix_movie_is_playable(v_initial.id)
        or (to_jsonb(v_changed) - array['is_published','is_featured','updated_at']) is distinct from
           (to_jsonb(v_initial) - array['is_published','is_featured','updated_at']) then
      raise exception 'Unpublish failed or changed protected catalogue details.';
    end if;
    perform public.admin_set_movie_publication(v_initial.id,true);
    select * into v_changed from public.movies where id=v_initial.id;
    if not v_changed.is_published or v_changed.status <> 'released' or not public.oaflix_movie_is_playable(v_initial.id)
       or (to_jsonb(v_changed) - array['is_published','is_featured','release_date','status','updated_at']) is distinct from
          (to_jsonb(v_initial) - array['is_published','is_featured','release_date','status','updated_at']) then
      raise exception 'Republish failed or changed protected catalogue details.';
    end if;
    raise sqlstate 'ZX001' using message='Rollback successful integration test';
  exception when sqlstate 'ZX001' then null;
  end;
  select * into v_changed from public.movies where id=v_initial.id;
  if to_jsonb(v_changed) is distinct from to_jsonb(v_initial) then
    raise exception 'Publication integration test did not roll back.';
  end if;
end;
$test$;
select 'Publication permission, unpublish, republish, media preservation and rollback checks passed' as result;
