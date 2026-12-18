do $test$
declare creator uuid; admin_id uuid; sid uuid:=gen_random_uuid(); mid uuid:=gen_random_uuid(); result jsonb; original_release timestamptz:=now()-interval '2 days'; denied boolean;
begin
 select user_id into creator from public.studio_memberships where role='creator' limit 1;
 select user_id into admin_id from public.studio_memberships where role='super_admin' limit 1;
 if creator is null or admin_id is null then raise exception 'Missing test identities'; end if;
 begin
  insert into public.movie_submissions(id,publisher_id,title,producer,status) values(sid,creator,'TEST ONLY','TEST','draft');
  perform set_config('request.jwt.claim.sub',creator::text,true);
  perform set_config('request.jwt.claims',jsonb_build_object('sub',creator,'role','authenticated')::text,true);
  result:=public.studio_edit_existing_content(sid,null,'{"title":"Draft edit","genres":["Drama"]}');
  if (select title from public.movie_submissions where id=sid) <> 'DRAFT EDIT' or not (result->>'saved')::boolean then raise exception 'Draft edit failed'; end if;
  insert into public.movies(id,submission_id,title,producer,release_date,status,is_published,moderation_status) values(mid,sid,'TEST ONLY','TEST',original_release,'released',true,'approved');
  update public.movie_submissions set movie_id=mid,status='approved' where id=sid;
  result:=public.studio_edit_existing_content(sid,null,'{"title":"Published edit","synopsis":"Updated","genres":["Faith-based"]}');
  if not exists(select 1 from public.movies where id=mid and title='PUBLISHED EDIT' and release_date=original_release and is_published and status='released' and moderation_status='approved' and genres=array['Faith-based']) then raise exception 'Published edit failed'; end if;
  if not exists(select 1 from public.movie_submissions where id=sid and title='PUBLISHED EDIT' and status='approved') then raise exception 'Submission sync failed'; end if;
  denied:=false;
  begin perform public.studio_edit_existing_content(sid,null,'{"status":"pending"}'); exception when others then denied:=true; end;
  if not denied then raise exception 'Protected field accepted'; end if;
  denied:=false;
  begin perform public.studio_edit_existing_content(sid,null,jsonb_build_object('poster_path',creator::text || '/studio/' || sid::text || '/missing.png')); exception when others then denied:=true; end;
  if not denied then raise exception 'Missing upload accepted'; end if;
  perform set_config('request.jwt.claim.sub',admin_id::text,true);
  perform set_config('request.jwt.claims',jsonb_build_object('sub',admin_id,'role','authenticated')::text,true);
  result:=public.studio_edit_existing_content(null,mid,'{"synopsis":"Admin edit"}');
  if (select synopsis from public.movies where id=mid) <> 'Admin edit' then raise exception 'Admin edit failed'; end if;
  raise exception using errcode='ZX001',message='Rollback fixture';
 exception when sqlstate 'ZX001' then null;
 end;
end $test$;