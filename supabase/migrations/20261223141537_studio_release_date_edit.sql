-- Extend the existing protected editor with explicit release schedule fields; do not change approval or publication permissions.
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
  subtitle_item jsonb;
  subtitle_language text;
  subtitle_languages text[] := array[]::text[];
  subtitle_label text;
  subtitle_size text;
  merged_subtitles jsonb;
  new_release_at timestamptz;
  release_field text;
  before_release_at timestamptz;
  release_notice text;
begin
  if actor is null then raise exception 'Sign in first.'; end if;
  admin := coalesce(public.has_role('admin'),false) or coalesce(studio_private.has_studio_role('super_admin'),false);
  if not admin and not (coalesce(public.has_role('publisher'),false) or coalesce(studio_private.has_studio_role('creator'),false)) then
    raise exception 'You do not have permission to edit content.';
  end if;
  if (sid is null) = (mid is null) then raise exception 'Choose exactly one existing title.'; end if;
  if p_changes is null or jsonb_typeof(p_changes) <> 'object' or p_changes = '{}'::jsonb then raise exception 'No changes supplied.'; end if;
  if exists(select 1 from jsonb_object_keys(p_changes) as x(key) where x.key not in ('title','producer','synopsis','genres','content_warnings','director','cast_names','runtime_minutes','content_rating','episode_title','poster_path','backdrop_path','video_path','trailer_path','subtitle_updates','requested_release_at','release_date')) then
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
  -- Pending submissions edit their preferred date only; catalogue titles edit the
  -- actual schedule. Route/ownership checks above apply to both, including linked IDs.
  if p_changes ? 'requested_release_at' or p_changes ? 'release_date' then
    if (p_changes ? 'requested_release_at') and (p_changes ? 'release_date') then
      raise exception 'Choose one release date field.';
    end if;
    release_field := case when p_changes ? 'release_date' then 'release_date' else 'requested_release_at' end;
    if (mid is null and release_field <> 'requested_release_at') or
       (mid is not null and release_field <> 'release_date') then
      raise exception 'The title review status has changed. Reopen the editor.';
    end if;
    if jsonb_typeof(p_changes->release_field) is distinct from 'string' then
      raise exception 'Choose a valid release date.';
    end if;
    new_release_at := (p_changes->>release_field)::timestamptz;
    if not isfinite(new_release_at) then raise exception 'Choose a valid release date.'; end if;
    before_release_at := case when mid is null then s.requested_release_at else m.release_date end;
    if new_release_at is not distinct from before_release_at then
      p_changes := p_changes - release_field;
      release_field := null;
    else
      if mid is not null and (m.moderation_status is distinct from 'approved' or m.content_type = 'short_clip') then
        raise exception 'Only approved full-length catalogue titles can change the release schedule.';
      end if;
      if mid is null and s.status not in ('draft','pending','rejected') then
        raise exception 'Reopen the editor to view the current catalogue schedule.';
      end if;
      if new_release_at <= now() then raise exception 'Choose a future release date.'; end if;
      if (mid is null or not admin) and new_release_at < now()+interval '7 days' then
        raise exception 'Requested release dates must be at least seven days in the future.';
      end if;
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
  if p_changes ? 'subtitle_updates' then
    if coalesce(m.content_type,s.content_type)='series' then
      raise exception 'Attach subtitles to the individual episode, not the series parent.';
    end if;
    if jsonb_typeof(p_changes->'subtitle_updates') is distinct from 'array' then
      raise exception 'Subtitle updates must be an array.';
    end if;
    if jsonb_array_length(p_changes->'subtitle_updates') not between 1 and 4 then
      raise exception 'Select one to four subtitle languages.';
    end if;
    merged_subtitles := coalesce(m.subtitle_tracks,s.subtitle_tracks,'[]'::jsonb);
    for subtitle_item in select value from jsonb_array_elements(p_changes->'subtitle_updates') loop
      if jsonb_typeof(subtitle_item) is distinct from 'object' then raise exception 'Invalid subtitle track.'; end if;
      subtitle_language := subtitle_item->>'language';
      if subtitle_language is null or subtitle_language not in ('en','fr','yo','es') or subtitle_language=any(subtitle_languages) then
        raise exception 'Choose a supported, unique subtitle language.';
      end if;
      subtitle_languages := array_append(subtitle_languages,subtitle_language);
      subtitle_label := case subtitle_language when 'en' then 'English' when 'fr' then 'French' when 'yo' then 'Yoruba' else 'Spanish' end;
      media_path := subtitle_item->>'path';
      if media_path is null or not starts_with(media_path,actor::text || '/studio/' || coalesce(sid,mid)::text || '/')
         or right(lower(media_path),4)<>'.vtt' then
        raise exception 'Choose a newly uploaded WebVTT subtitle for this title.';
      end if;
      select o.metadata->>'mimetype',o.metadata->>'size' into mime,subtitle_size
        from storage.objects o where o.bucket_id='oaflix-media' and o.name=media_path;
      if not found then raise exception 'The subtitle upload has not completed.'; end if;
      if split_part(lower(coalesce(mime,'')),';',1)<>'text/vtt' then raise exception 'Subtitle file must be WebVTT.'; end if;
      if subtitle_size is null or subtitle_size !~ '^[0-9]+$' then raise exception 'Subtitle size could not be confirmed.'; end if;
      if subtitle_size::numeric not between 1 and 2097152 then raise exception 'Subtitle file must be 2 MB or smaller.'; end if;
      -- Replace only this language, including old human-readable codes.
      select coalesce(jsonb_agg(t.value order by t.ordinality),'[]'::jsonb) into merged_subtitles
      from jsonb_array_elements(merged_subtitles) with ordinality t(value,ordinality)
      where case lower(regexp_replace(trim(coalesce(t.value->>'language','')),'[-_].*$',''))
        when 'english' then 'en' when 'eng' then 'en'
        when 'french' then 'fr' when 'fra' then 'fr' when 'fre' then 'fr'
        when 'yoruba' then 'yo' when 'yor' then 'yo' when 'yorùbá' then 'yo'
        when 'spanish' then 'es' when 'spa' then 'es'
        else lower(regexp_replace(trim(coalesce(t.value->>'language','')),'[-_].*$',''))
      end is distinct from subtitle_language;
      merged_subtitles := merged_subtitles || jsonb_build_array(jsonb_build_object(
        'label',subtitle_label,'language',subtitle_language,'path',media_path,'kind','subtitles'));
    end loop;
  end if;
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
      subtitle_tracks=case when p_changes ? 'subtitle_updates' then merged_subtitles else subtitle_tracks end,
      requested_release_at=case when release_field = 'requested_release_at' then new_release_at else requested_release_at end,
      approved_release_at=case when release_field = 'release_date' then new_release_at else approved_release_at end,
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
      subtitle_tracks=case when p_changes ? 'subtitle_updates' then merged_subtitles else subtitle_tracks end,
      release_date=case when release_field = 'release_date' then new_release_at else release_date end,
      status=case when release_field = 'release_date' and is_published then 'upcoming' else status end,
      updated_at=now() where id=mid;
  end if;
  if release_field = 'release_date' and m.is_published then
    release_notice := 'This title is scheduled for ' || to_char(new_release_at at time zone 'UTC','Mon DD, YYYY') || '.';
    update public.viewer_notifications set body=release_notice
      where movie_id=mid and notification_type='new_release';
    -- Already delivered notifications are not resent. Pending messages follow the new schedule.
    update public.push_notification_outbox set scheduled_for=new_release_at,
      body=case when notification_type='new_release' then release_notice else body end,
      updated_at=now(),last_error=null
      where movie_id=mid and app_id='viewer' and status in ('pending','queued')
        and notification_type in ('new_release','release_reminder');
  end if;
  if release_field is not null then
    insert into public.studio_audit_logs(actor_id,action,entity_type,entity_id,before_data,after_data,metadata)
    values (actor,'edit_release_date',case when mid is null then 'movie_submission' else 'movie' end,
      coalesce(mid,sid)::text,jsonb_build_object(release_field,before_release_at),
      jsonb_build_object(release_field,new_release_at),jsonb_build_object('source','Studio content editor'));
  end if;
  return jsonb_build_object('submission_id',sid,'movie_id',mid,'saved',true,'trailer_review_id',trailer_review);
end;
$function$
