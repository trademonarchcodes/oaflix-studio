alter table public.movies add column if not exists content_warnings text[] not null default '{}'::text[];

CREATE OR REPLACE FUNCTION public.admin_review_movie_submission(p_submission_id uuid, p_decision text, p_release_at timestamp with time zone DEFAULT NULL::timestamp with time zone, p_admin_notes text DEFAULT NULL::text)
 RETURNS uuid
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare s public.movie_submissions%rowtype; scheduled_at timestamptz; created_movie_id uuid; parent_type text; resolved_parent uuid;
begin
  if (select auth.uid()) is null or not (public.has_role('admin') or studio_private.has_studio_role('super_admin')) then raise exception 'Administrator access required.'; end if;
  if p_decision not in ('approved','rejected') then raise exception 'Decision must be approved or rejected.'; end if;
  select * into s from public.movie_submissions where id=p_submission_id for update;
  if not found then raise exception 'Submission not found.'; end if;
  if s.status not in ('pending','rejected') then raise exception 'This submission is not awaiting review.'; end if;
  if p_decision='rejected' then
    update public.movie_submissions set status='rejected',admin_notes=coalesce(p_admin_notes,''),rejection_reason=coalesce(p_admin_notes,''),reviewed_by=(select auth.uid()),reviewed_at=now(),updated_at=now() where id=p_submission_id;
    return null;
  end if;
  if s.content_type not in ('movie','series','episode','documentary','short_film','movie_part','animation','short_clip','sermon') then raise exception 'Choose a valid content type before approval.'; end if;
  if s.poster_path is null then raise exception 'A cover artwork is required before approval.'; end if;
  if s.content_type<>'series' and s.video_path is null then raise exception 'A video file is required before approval.'; end if;
  if s.content_type = 'episode' and s.parent_submission_id is not null then
    select movie_id into resolved_parent from public.movie_submissions
      where id=s.parent_submission_id and content_type='series' and status='approved';
    if resolved_parent is null then
      raise exception 'Your episode is linked to its series, but the series must be published first. Approve the series, then approve this episode.';
    end if;
    update public.movie_submissions set parent_content_id=resolved_parent,parent_submission_id=null,updated_at=now() where id=s.id;
    s.parent_content_id:=resolved_parent;
    s.parent_submission_id:=null;
  end if;
  if s.content_type in ('episode','movie_part') then
    if s.parent_content_id is null then raise exception 'Choose the parent series or movie first.'; end if;
    select content_type into parent_type from public.movies where id=s.parent_content_id and is_published=true;
    if s.content_type='episode' and parent_type is distinct from 'series' then raise exception 'Episodes must belong to a published series.'; end if;
    if s.content_type='movie_part' and parent_type is distinct from 'movie' then raise exception 'Movie parts must belong to a published single movie.'; end if;
    if not exists(select 1 from public.user_roles ur where ur.user_id=s.publisher_id and ur.role='admin')
       and not exists(select 1 from public.studio_memberships sm where sm.user_id=s.publisher_id and sm.role='super_admin')
       and not exists(select 1 from public.movies parent join public.movie_submissions parent_submission on parent_submission.id=parent.submission_id where parent.id=s.parent_content_id and parent_submission.publisher_id=s.publisher_id)
    then raise exception 'Publishers can only attach episodes or parts to their own parent titles.'; end if;
  elsif s.parent_content_id is not null then raise exception 'Only episodes and movie parts can have a parent title.'; end if;
  if s.content_type='episode' and (s.season_number is null or s.episode_number is null) then raise exception 'Season and episode numbers are required.'; end if;
  if s.content_type='movie_part' and s.part_number is null then raise exception 'Part number is required.'; end if;
  if p_release_at is not null and p_release_at between now()-interval '5 minutes' and now()+interval '1 minute' then scheduled_at:=now();
  elsif p_release_at is not null and p_release_at between now()+interval '6 days 23 hours 55 minutes' and now()+interval '7 days 5 minutes' then scheduled_at:=now()+interval '7 days';
  else scheduled_at:=coalesce(p_release_at,s.requested_release_at,now()+interval '7 days'); end if;
  if scheduled_at<now() then raise exception 'Release time cannot be in the past.'; end if;
  insert into public.movies(title,synopsis,content_warnings,poster_path,video_path,trailer_path,genres,producer,director,cast_names,release_date,status,is_featured,is_published,runtime_minutes,content_rating,moderation_status,approved_by,approved_at,submission_id,playback_sources,subtitle_tracks,audio_tracks,intro_start_seconds,intro_end_seconds,content_type,parent_content_id,season_number,episode_number,part_number,episode_title)
  values(upper(s.title),coalesce(s.synopsis,''),coalesce(s.content_warnings,'{}'::text[]),s.poster_path,s.video_path,s.trailer_path,s.genres,s.producer,s.director,s.cast_names,scheduled_at,case when scheduled_at<=now()+interval '1 minute' then 'released' else 'upcoming' end,false,true,s.runtime_minutes,s.content_rating,'approved',(select auth.uid()),now(),s.id,coalesce(s.playback_sources,'[]'::jsonb),coalesce(s.subtitle_tracks,'[]'::jsonb),coalesce(s.audio_tracks,'[]'::jsonb),s.intro_start_seconds,s.intro_end_seconds,s.content_type,s.parent_content_id,s.season_number,s.episode_number,s.part_number,s.episode_title)
  on conflict(submission_id) where submission_id is not null do update set
    title=excluded.title,synopsis=excluded.synopsis,content_warnings=excluded.content_warnings,poster_path=excluded.poster_path,video_path=excluded.video_path,trailer_path=excluded.trailer_path,genres=excluded.genres,producer=excluded.producer,director=excluded.director,cast_names=excluded.cast_names,release_date=excluded.release_date,status=excluded.status,is_published=true,moderation_status='approved',approved_by=excluded.approved_by,approved_at=excluded.approved_at,playback_sources=excluded.playback_sources,subtitle_tracks=excluded.subtitle_tracks,audio_tracks=excluded.audio_tracks,intro_start_seconds=excluded.intro_start_seconds,intro_end_seconds=excluded.intro_end_seconds,content_type=excluded.content_type,parent_content_id=excluded.parent_content_id,season_number=excluded.season_number,episode_number=excluded.episode_number,part_number=excluded.part_number,episode_title=excluded.episode_title,updated_at=now()
  returning id into created_movie_id;
  update public.movie_submissions set status='approved',approved_release_at=scheduled_at,admin_notes=coalesce(p_admin_notes,''),reviewed_by=(select auth.uid()),reviewed_at=now(),movie_id=created_movie_id,updated_at=now() where id=p_submission_id;
  return created_movie_id;
end;
$function$

