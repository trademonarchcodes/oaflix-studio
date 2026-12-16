do $tests$
begin
  if to_regprocedure('public.admin_publish_movie_now(uuid)') is null then
    raise exception 'Publish Now RPC is missing';
  end if;
  if has_function_privilege('anon','public.admin_publish_movie_now(uuid)','EXECUTE') then
    raise exception 'Anonymous users must not execute Publish Now';
  end if;
  if not has_function_privilege('authenticated','public.admin_publish_movie_now(uuid)','EXECUTE') then
    raise exception 'Authenticated clients must be able to call the role-checked Publish Now RPC';
  end if;
end
$tests$;
select 'OAFLIX Publish Now authorization checks passed' as test_result;
