CREATE OR REPLACE FUNCTION public.studio_list_orphan_submission_media_paths()
 RETURNS text[]
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO ''
AS $function$
declare paths text[];
begin
  if (select auth.uid()) is null or not studio_private.has_studio_role('super_admin') then raise exception 'Super Admin access required.'; end if;
  select coalesce(array_agg(distinct o.name), array[]::text[])
    into paths
    from storage.objects o
    where o.bucket_id='oaflix-media'
      and o.name ~ '^[0-9a-fA-F-]{36}/studio/[0-9a-fA-F-]{36}/'
      -- Never erase files in the folder of an active upload, draft, or existing title.
      and o.created_at < now() - interval '24 hours'
      and not exists (select 1 from public.movie_submissions s where split_part(o.name,'/',3)=s.id::text)
      and not exists (select 1 from public.movies m where split_part(o.name,'/',3)=m.id::text or split_part(o.name,'/',3)=m.submission_id::text)
      and not exists (
        select 1 from public.movie_submissions s
        where s.poster_path=o.name or s.backdrop_path=o.name or s.video_path=o.name or s.trailer_path=o.name
          or exists (select 1 from jsonb_array_elements(coalesce(s.playback_sources,'[]'::jsonb)) x where x->>'path'=o.name)
          or exists (select 1 from jsonb_array_elements(coalesce(s.subtitle_tracks,'[]'::jsonb)) x where x->>'path'=o.name)
          or exists (select 1 from jsonb_array_elements(coalesce(s.audio_tracks,'[]'::jsonb)) x where x->>'path'=o.name)
      )
      and not exists (
        select 1 from public.movies m
        where m.poster_path=o.name or m.backdrop_path=o.name or m.video_path=o.name or m.trailer_path=o.name
          or exists (select 1 from jsonb_array_elements(coalesce(m.playback_sources,'[]'::jsonb)) x where x->>'path'=o.name)
          or exists (select 1 from jsonb_array_elements(coalesce(m.subtitle_tracks,'[]'::jsonb)) x where x->>'path'=o.name)
          or exists (select 1 from jsonb_array_elements(coalesce(m.audio_tracks,'[]'::jsonb)) x where x->>'path'=o.name)
      )
      and not exists (select 1 from public.video_intros vi where vi.storage_path=o.name);
  return paths;
end;
$function$;

create policy "OAFLIX viewers read published clean backdrops" on storage.objects
for select to authenticated
using (
 bucket_id='oaflix-media' and exists (
   select 1 from public.movies m where m.backdrop_path=objects.name and m.archived_at is null
     and m.is_published=true and m.moderation_status='approved'
 )
);
create or replace function public.studio_replace_featured_backdrop(p_movie_id uuid,p_backdrop_path text)
returns void language plpgsql security definer set search_path='' as $$
declare target public.movies%rowtype; submission public.movie_submissions%rowtype; actor uuid:=(select auth.uid()); prefix text;
begin
 if actor is null then raise exception 'Sign in required.';end if;
 select * into target from public.movies where id=p_movie_id for update;
 if not found or target.archived_at is not null then raise exception 'Active title not found.';end if;
 if target.submission_id is not null then
   select * into submission from public.movie_submissions where id=target.submission_id for update;
 end if;
 if not (public.has_role('admin') or studio_private.has_studio_role('super_admin') or
    ((public.has_role('publisher') or studio_private.has_studio_role('creator')) and submission.publisher_id=actor)) then
   raise exception 'You may only replace artwork for your own content.';
 end if;
 prefix:=actor::text||'/studio/'||coalesce(target.submission_id,target.id)::text||'/featured-backdrop-';
 if p_backdrop_path is null or left(p_backdrop_path,length(prefix))<>prefix
   or substring(p_backdrop_path from length(prefix)+1) !~ '^[0-9a-fA-F-]{36}\.(jpg|png|webp)$' then
   raise exception 'Upload a new clean landscape backdrop first.';
 end if;
 if not exists(select 1 from storage.objects o where o.bucket_id='oaflix-media' and o.name=p_backdrop_path
    and o.metadata->>'mimetype' in ('image/jpeg','image/png','image/webp')
    and case when (o.metadata->>'size')~'^[0-9]+$' then (o.metadata->>'size')::bigint between 1 and 10485760 else false end) then
    raise exception 'The uploaded backdrop was not found or is not a supported image.';
 end if;
 if target.submission_id is not null then
   update public.movie_submissions set backdrop_path=p_backdrop_path where id=target.submission_id;
 end if;
 update public.movies set backdrop_path=p_backdrop_path,backdrop_url=null,updated_at=now() where id=p_movie_id;
end;
$$;
revoke all on function public.studio_replace_featured_backdrop(uuid,text) from public,anon;
grant execute on function public.studio_replace_featured_backdrop(uuid,text) to authenticated,service_role;
