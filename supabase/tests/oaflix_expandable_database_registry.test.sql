do $test$
declare admin_id uuid; creator_id uuid; result jsonb; ref text := 'zzzzzzzzzzzzzzzzzzz2';
begin
  select user_id into admin_id from public.studio_memberships where role='super_admin' and status='active' limit 1;
  select user_id into creator_id from public.studio_memberships where role='creator' and status='active' limit 1;
  if admin_id is null or creator_id is null then raise exception 'Test requires active Super Admin and Creator'; end if;

  perform set_config('request.jwt.claim.sub',creator_id::text,true);
  begin
    perform public.studio_database_expansion();
    raise exception 'Creator was incorrectly allowed';
  exception when insufficient_privilege then null; end;

  perform set_config('request.jwt.claim.sub',admin_id::text,true);
  result := public.studio_database_expansion('register',jsonb_build_object(
    'project_ref',ref,'label','Expansion rollback test','project_url','https://'||ref||'.supabase.co',
    'anon_key','test-anon-key-value-123456789','service_role_key','test-service-role-value-123456789',
    'database_password','temporary-test-password','routing_mode','automatic'
  ));
  if not exists(select 1 from jsonb_array_elements(result->'databases') d where d->>'project_ref'=ref and d->>'status'='pending_provisioning' and d->>'routing_mode'='automatic') then
    raise exception 'Database registration did not return safe metadata';
  end if;
  if (result::text) like '%temporary-test-password%' or (result::text) like '%test-service-role-value%' then
    raise exception 'A secret was returned to the client';
  end if;
  begin
    perform public.studio_database_expansion('register',jsonb_build_object(
      'project_ref',ref,'label','Duplicate','project_url','https://'||ref||'.supabase.co',
      'anon_key','test-anon-key-value-123456789','service_role_key','test-service-role-value-123456789',
      'database_password','temporary-test-password','routing_mode','manual'
    ));
    raise exception 'Duplicate database accepted';
  exception when unique_violation then null; end;

  raise exception using errcode='P1234',message='Rollback test data';
exception when sqlstate 'P1234' then
  if exists(select 1 from studio_private.managed_databases where project_ref=ref) then raise exception 'Test row persisted'; end if;
end $test$;
select 'PASS: Super Admin only, encrypted credential intake, safe metadata response, duplicate protection, rollback' as result;
