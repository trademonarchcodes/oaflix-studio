do $test$
declare admin_id uuid; creator_id uuid; snap jsonb; fake_ref text := 'zzzzzzzzzzzzzzzzzzz1';
begin
  select user_id into admin_id from public.studio_memberships where role='super_admin' and status='active' limit 1;
  select user_id into creator_id from public.studio_memberships where role='creator' and status='active' limit 1;
  if admin_id is null or creator_id is null then raise exception 'Test requires both roles'; end if;
  perform set_config('request.jwt.claim.sub',creator_id::text,true);
  begin
    perform public.studio_database_management();
    raise exception 'Creator was incorrectly allowed';
  exception when insufficient_privilege then null; end;
  perform set_config('request.jwt.claim.sub',admin_id::text,true);
  snap := public.studio_database_management();
  if (snap->>'database_bytes')::bigint <= 0 then raise exception 'Missing live storage data'; end if;
  begin
    perform public.studio_database_management('register',jsonb_build_object('project_ref','ucmjkynbsuwvaqtfzrcq','label','Primary'));
    raise exception 'Primary accepted as backup';
  exception when invalid_parameter_value then null; end;
  begin
    snap := public.studio_database_management('register',jsonb_build_object('project_ref',fake_ref,'label','Rollback test'));
    if not exists(select 1 from jsonb_array_elements(snap->'targets') t where t->>'project_ref'=fake_ref and t->>'last_status'='registered') then raise exception 'Register failed'; end if;
    perform public.studio_database_management('request',jsonb_build_object('project_ref',fake_ref));
    snap := public.studio_database_management('request',jsonb_build_object('project_ref',fake_ref));
    if (select count(*) from studio_private.database_backup_runs where project_ref=fake_ref) <> 1 then raise exception 'Duplicate request'; end if;
    if not exists(select 1 from jsonb_array_elements(snap->'targets') t where t->>'project_ref'=fake_ref and t->>'last_status'='requested') then raise exception 'Queue failed'; end if;
    raise exception using errcode='P1234',message='Rollback test data';
  exception when sqlstate 'P1234' then null;
  end;
  if exists(select 1 from studio_private.database_backup_targets where project_ref=fake_ref) then raise exception 'Test data persisted'; end if;
  if has_function_privilege('anon','public.studio_database_management(text,jsonb)','execute') or has_table_privilege('authenticated','studio_private.database_backup_runs','update') then raise exception 'Insecure grants'; end if;
end $test$;
select 'PASS: admin read, creator denial, primary rejection, registration, request deduplication, rollback, protected status' as result;
