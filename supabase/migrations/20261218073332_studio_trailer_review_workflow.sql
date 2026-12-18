-- Creator trailer replacements wait for an administrative decision. Film identity and release are never changed.
create table if not exists public.studio_trailer_reviews (
 id uuid primary key default gen_random_uuid(),
 submission_id uuid not null references public.movie_submissions(id) on delete cascade,
 creator_id uuid not null references auth.users(id) on delete cascade,
 title text not null,
 trailer_path text not null,
 status text not null default 'pending' check(status in ('pending','approved','rejected','superseded')),
 created_at timestamptz not null default now(),
 reviewed_at timestamptz,
 reviewed_by uuid references auth.users(id)
);
create unique index if not exists studio_trailer_one_pending_per_title on public.studio_trailer_reviews(submission_id) where status='pending';
create index if not exists studio_trailer_reviews_creator_idx on public.studio_trailer_reviews(creator_id,created_at desc);
alter table public.studio_trailer_reviews enable row level security;
revoke all on table public.studio_trailer_reviews from public, anon, authenticated;
grant select on table public.studio_trailer_reviews to authenticated;
create policy "Trailers owner and admin read" on public.studio_trailer_reviews
 for select to authenticated using (
  (creator_id=(select auth.uid()) and (studio_private.has_studio_role('creator') or public.has_role('publisher')))
  or studio_private.has_studio_role('super_admin') or public.has_role('admin')
 );

create or replace function studio_private.review_trailer(p_review_id uuid,p_decision text) returns jsonb
language plpgsql security definer set search_path='' as $$
declare actor uuid:=auth.uid(); r public.studio_trailer_reviews%rowtype; sid uuid; s public.movie_submissions%rowtype;
begin
 if actor is null or not (coalesce(studio_private.has_studio_role('super_admin'),false) or coalesce(public.has_role('admin'),false)) then raise exception 'Administrator required.'; end if;
 if p_decision is null or p_decision not in ('approved','rejected') then raise exception 'Invalid review decision.'; end if;
 select submission_id into sid from public.studio_trailer_reviews where id=p_review_id;
 if not found then raise exception 'Trailer not found.'; end if;
 -- Lock the parent before the review, in the same order as content editing.
 select * into s from public.movie_submissions where id=sid for update;
 if not found or s.archived_at is not null then raise exception 'Restore this content before reviewing its trailer.'; end if;
 select * into r from public.studio_trailer_reviews where id=p_review_id and submission_id=sid for update;
 if not found or r.status<>'pending' then raise exception 'This trailer is no longer awaiting review.'; end if;
 if p_decision='approved' then
  if not exists(select 1 from storage.objects where bucket_id='oaflix-media' and name=r.trailer_path and metadata->>'mimetype' in ('video/mp4','video/webm','video/quicktime')) then raise exception 'The uploaded trailer is missing.'; end if;
  update public.movie_submissions set trailer_path=r.trailer_path,updated_at=now() where id=sid;
  update public.movies set trailer_path=r.trailer_path,updated_at=now() where submission_id=sid and archived_at is null;
 end if;
 update public.studio_trailer_reviews set status=p_decision,reviewed_by=actor,reviewed_at=now() where id=p_review_id;
 return jsonb_build_object('review_id',p_review_id,'status',p_decision);
end $$;
revoke all on function studio_private.review_trailer(uuid,text) from public, anon;
grant execute on function studio_private.review_trailer(uuid,text) to authenticated;
create or replace function public.studio_review_trailer(p_review_id uuid,p_decision text) returns jsonb
language sql security invoker set search_path='' as $$ select studio_private.review_trailer(p_review_id,p_decision); $$;
revoke all on function public.studio_review_trailer(uuid,text) from public, anon;
grant execute on function public.studio_review_trailer(uuid,text) to authenticated;

-- Prevent direct publisher API updates from bypassing the trailer review on catalogue movies.
create or replace function studio_private.protect_published_trailer() returns trigger
language plpgsql security invoker set search_path='' as $$
begin
 if new.trailer_path is distinct from old.trailer_path and current_user in ('authenticated','anon')
 and not (coalesce(studio_private.has_studio_role('super_admin'),false) or coalesce(public.has_role('admin'),false))
 then raise exception 'Submit the trailer for administrator approval.'; end if;
 return new;
end $$;
revoke all on function studio_private.protect_published_trailer() from public, anon, authenticated;
drop trigger if exists studio_protect_published_trailer on public.movies;
create trigger studio_protect_published_trailer before update of trailer_path on public.movies
 for each row execute function studio_private.protect_published_trailer();

CREATE OR REPLACE FUNCTION studio_private.edit_existing_content(p_submission_id uuid, p_movie_id uuid, p_changes jsonb)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare
  actor uuid := auth.uid();
  admin boolean := false;
  s public.movie_submissions%rowtype;
  m public.movies%rowtype;
  ns public.movie_submissions%rowtype;
  nm public.movies%rowtype;
  sid uuid := p_submission_id;
  mid uuid := p_movie_id;
  k text;
  media_path text;
  mime text;
  sources jsonb;
  trailer_review uuid;
begin
  if actor is null then raise exception 'Sign in first.'; end if;
  admin := coalesce(public.has_role('admin'),false) or coalesce(studio_private.has_studio_role('super_admin'),false);
  if not admin and not (coalesce(public.has_role('publisher'),false) or coalesce(studio_private.has_studio_role('creator'),false)) then
    raise exception 'You do not have permission to edit content.';
  end if;
  if (sid is null) = (mid is null) then raise exception 'Choose exactly one existing title.'; end if;
  if p_changes is null or jsonb_typeof(p_changes) <> 'object' or p_changes = '{}'::jsonb then raise exception 'No changes supplied.'; end if;
  if exists(select 1 from jsonb_object_keys(p_changes) as x(key) where x.key not in ('title','producer','synopsis','genres','content_warnings','director','cast_names','runtime_minutes','content_rating','episode_title','poster_path','backdrop_path','video_path','trailer_path')) then
    raise exception 'Only editable content fields may be changed.';
  end if;
  if mid is not null then
    select submission_id into sid from public.movies where id=mid;
    if not found then raise exception 'Content not found or not editable.'; end if;
  end if;
  if sid is not null then
    select * into s from public.movie_submissions where id=sid for update;
    if not found or s.archived_at is not null or (not admin and s.publisher_id is distinct from actor) then
      raise exception 'Content not found or not editable.';
    end if;
    if mid is null then mid := s.movie_id; end if;
    if mid is null then
      select id into mid from public.movies where submission_id=sid;
    end if;
  elsif not admin then raise exception 'Content not found or not editable.';
  end if;
  if mid is not null then
    select * into m from public.movies where id=mid for update;
    if not found or m.archived_at is not null or m.submission_id is distinct from sid then
      raise exception 'Content not found or not editable.';
    end if;
  end if;
  if p_changes ? 'title' then
    if coalesce(trim(p_changes->>'title'),'')='' then raise exception 'A title is required.'; end if;
    p_changes := jsonb_set(p_changes,'{title}',to_jsonb(upper(trim(p_changes->>'title'))));
  end if;
  if p_changes ? 'producer' and coalesce(trim(p_changes->>'producer'),'')='' then raise exception 'A producer is required.'; end if;
  if p_changes ? 'runtime_minutes' and (p_changes->>'runtime_minutes')::integer <= 0 then raise exception 'Runtime must be positive.'; end if;
  foreach k in array array['poster_path','backdrop_path','video_path','trailer_path'] loop
    if not (p_changes ? k) then continue; end if;
    media_path := p_changes->>k;
    if media_path is null or not (
      starts_with(media_path,actor::text || '/studio/' || coalesce(sid,mid)::text || '/')
      or starts_with(media_path,actor::text || '/' || coalesce(sid,mid)::text || '/')
    ) then raise exception 'Choose a newly uploaded replacement file.'; end if;
    select o.metadata->>'mimetype' into mime from storage.objects o where o.bucket_id='oaflix-media' and o.name=media_path;
    if not found then raise exception 'The replacement upload has not completed.'; end if;
    if k in ('poster_path','backdrop_path') and coalesce(mime,'') not in ('image/jpeg','image/png','image/webp') then raise exception 'Artwork must be JPG, PNG or WebP.'; end if;
    if k in ('video_path','trailer_path') and coalesce(mime,'') not in ('video/mp4','video/webm','video/quicktime') then raise exception 'Video must be MP4, WebM or MOV.'; end if;
  end loop;
  if p_changes ? 'trailer_path' and not admin then
    -- Publish only after an admin previews and approves the replacement.
    update public.studio_trailer_reviews set status='superseded',reviewed_at=now() where submission_id=sid and status='pending';
    insert into public.studio_trailer_reviews(submission_id,creator_id,title,trailer_path)
      values(sid,actor,coalesce(p_changes->>'title',m.title,s.title),p_changes->>'trailer_path')
      returning id into trailer_review;
    p_changes:=p_changes-'trailer_path';
  end if;
  if p_changes ? 'video_path' then
    if coalesce(m.content_type,s.content_type)='series' then raise exception 'Edit individual episodes to replace series videos.'; end if;
    sources := jsonb_build_array(jsonb_build_object('label','Original','height',null,'path',p_changes->>'video_path','default',true));
  end if;
  if sid is not null then
    ns := jsonb_populate_record(s,p_changes);
    update public.movie_submissions set
      title=case when p_changes ? 'title' then ns.title else title end,
      producer=case when p_changes ? 'producer' then ns.producer else producer end,
      synopsis=case when p_changes ? 'synopsis' then ns.synopsis else synopsis end,
      genres=case when p_changes ? 'genres' then ns.genres else genres end,
      content_warnings=case when p_changes ? 'content_warnings' then ns.content_warnings else content_warnings end,
      director=case when p_changes ? 'director' then ns.director else director end,
      cast_names=case when p_changes ? 'cast_names' then ns.cast_names else cast_names end,
      runtime_minutes=case when p_changes ? 'runtime_minutes' then ns.runtime_minutes else runtime_minutes end,
      content_rating=case when p_changes ? 'content_rating' then ns.content_rating else content_rating end,
      episode_title=case when p_changes ? 'episode_title' then ns.episode_title else episode_title end,
      poster_path=case when p_changes ? 'poster_path' then ns.poster_path else poster_path end,
      backdrop_path=case when p_changes ? 'backdrop_path' then ns.backdrop_path else backdrop_path end,
      video_path=case when p_changes ? 'video_path' then ns.video_path else video_path end,
      trailer_path=case when p_changes ? 'trailer_path' then ns.trailer_path else trailer_path end,
      description=case when p_changes ? 'synopsis' then ns.synopsis else description end,
      playback_sources=case when p_changes ? 'video_path' then sources else playback_sources end,
      audio_tracks=case when p_changes ? 'video_path' then '[]'::jsonb else audio_tracks end,
      updated_at=now() where id=sid;
  end if;
  if mid is not null then
    nm := jsonb_populate_record(m,p_changes);
    update public.movies set
      title=case when p_changes ? 'title' then nm.title else title end,
      producer=case when p_changes ? 'producer' then nm.producer else producer end,
      synopsis=case when p_changes ? 'synopsis' then nm.synopsis else synopsis end,
      genres=case when p_changes ? 'genres' then nm.genres else genres end,
      content_warnings=case when p_changes ? 'content_warnings' then nm.content_warnings else content_warnings end,
      director=case when p_changes ? 'director' then nm.director else director end,
      cast_names=case when p_changes ? 'cast_names' then nm.cast_names else cast_names end,
      runtime_minutes=case when p_changes ? 'runtime_minutes' then nm.runtime_minutes else runtime_minutes end,
      content_rating=case when p_changes ? 'content_rating' then nm.content_rating else content_rating end,
      episode_title=case when p_changes ? 'episode_title' then nm.episode_title else episode_title end,
      poster_path=case when p_changes ? 'poster_path' then nm.poster_path else poster_path end,
      backdrop_path=case when p_changes ? 'backdrop_path' then nm.backdrop_path else backdrop_path end,
      video_path=case when p_changes ? 'video_path' then nm.video_path else video_path end,
      trailer_path=case when p_changes ? 'trailer_path' then nm.trailer_path else trailer_path end,
      poster_url=case when p_changes ? 'poster_path' then null else poster_url end,
      backdrop_url=case when p_changes ? 'backdrop_path' then null else backdrop_url end,
      video_url=case when p_changes ? 'video_path' then null else video_url end,
      playback_sources=case when p_changes ? 'video_path' then sources else playback_sources end,
      audio_tracks=case when p_changes ? 'video_path' then '[]'::jsonb else audio_tracks end,
      updated_at=now() where id=mid;
  end if;
  return jsonb_build_object('submission_id',sid,'movie_id',mid,'saved',true,'trailer_review_id',trailer_review);
end;
$function$
;
