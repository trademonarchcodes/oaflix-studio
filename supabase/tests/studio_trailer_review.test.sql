do $test$
declare creator uuid; administrator uuid; sid uuid:=gen_random_uuid(); mid uuid:=gen_random_uuid(); rid uuid:=gen_random_uuid(); path text; refused boolean:=false; scheduled timestamptz:=now()+interval '10 days';
begin
 select user_id into creator from public.studio_memberships where role='creator' and status='active' limit 1;
 select user_id into administrator from public.studio_memberships where role='super_admin' and status='active' limit 1;
 select name into path from storage.objects where bucket_id='oaflix-media' and metadata->>'mimetype' in ('video/mp4','video/webm','video/quicktime') limit 1;
 if creator is null or administrator is null or path is null then raise exception 'Missing test fixtures'; end if;
 begin
  insert into public.movie_submissions(id,publisher_id,title,producer,status) values(sid,creator,'TRAILER TEST ONLY','TEST','draft');
  insert into public.movies(id,submission_id,title,producer,release_date,status,is_published,moderation_status) values(mid,sid,'TRAILER TEST ONLY','TEST',scheduled,'upcoming',true,'approved');
  update public.movie_submissions set movie_id=mid,status='approved' where id=sid;
  insert into public.studio_trailer_reviews(id,submission_id,creator_id,title,trailer_path) values(rid,sid,creator,'TRAILER TEST ONLY',path);
  if (select trailer_path from public.movies where id=mid) is not null then raise exception 'Pending trailer is visible'; end if;
  perform set_config('request.jwt.claim.sub',creator::text,true);
  perform set_config('request.jwt.claims',jsonb_build_object('sub',creator,'role','authenticated')::text,true);
  begin perform public.studio_review_trailer(rid,'approved'); exception when others then refused:=true; end;
  if not refused then raise exception 'Creator approved own trailer'; end if;
  perform set_config('request.jwt.claim.sub',administrator::text,true);
  perform set_config('request.jwt.claims',jsonb_build_object('sub',administrator,'role','authenticated')::text,true);
  perform public.studio_review_trailer(rid,'approved');
  if not exists(select 1 from public.movies where id=mid and trailer_path=path and release_date=scheduled and status='upcoming') then raise exception 'Approval failed'; end if;
  if not exists(select 1 from public.movie_submissions where id=sid and trailer_path=path and status='approved') then raise exception 'Submission not synced'; end if;
  raise exception using errcode='ZX001',message='Rollback trailer test';
 exception when sqlstate 'ZX001' then null;
 end;
end $test$;