-- Prevent deleting a parent series/movie from cascading into its episodes or parts.
alter table public.movies drop constraint if exists movies_parent_content_id_fkey;
alter table public.movies add constraint movies_parent_content_id_fkey
  foreign key (parent_content_id) references public.movies(id) on delete restrict;

create or replace function public.studio_delete_movie_content(p_movie_id uuid)
returns text[] language plpgsql security definer set search_path to ''
as $function$
declare target public.movies%rowtype; allowed boolean:=false; paths text[];
begin
  if (select auth.uid()) is null then raise exception 'Sign in required.'; end if;
  select * into target from public.movies where id=p_movie_id for update;
  if not found then raise exception 'Content not found.'; end if;

  allowed:=public.has_role('admin') or studio_private.has_studio_role('super_admin')
    or ((public.has_role('publisher') or studio_private.has_studio_role('creator'))
      and exists(select 1 from public.movie_submissions s where s.id=target.submission_id and s.publisher_id=(select auth.uid())));
  if not allowed then raise exception 'You can only permanently delete your own published content.'; end if;

  if exists(select 1 from public.movies child where child.parent_content_id=p_movie_id) then
    raise exception 'This title still has episodes or parts. Delete those individually first; no related content has been deleted.';
  end if;

  select coalesce(array_agg(distinct path) filter(where path is not null),'{}'::text[]) into paths
  from (
    select target.poster_path as path
    union all select target.video_path
    union all select target.trailer_path
    union all select x->>'path' from jsonb_array_elements(coalesce(target.playback_sources,'[]'::jsonb)) x
    union all select x->>'path' from jsonb_array_elements(coalesce(target.subtitle_tracks,'[]'::jsonb)) x
    union all select x->>'path' from jsonb_array_elements(coalesce(target.audio_tracks,'[]'::jsonb)) x
  ) assets;

  if target.submission_id is not null then
    update public.movie_submissions
    set movie_id=null,status='rejected',
        rejection_reason='Published content permanently deleted by its owner or administrator.',
        poster_path=null,video_path=null,trailer_path=null,
        playback_sources='[]'::jsonb,subtitle_tracks='[]'::jsonb,audio_tracks='[]'::jsonb,
        updated_at=now()
    where id=target.submission_id;
  end if;

  delete from public.movies where id=p_movie_id;
  return paths;
end;
$function$;

revoke all on function public.studio_delete_movie_content(uuid) from public,anon;
grant execute on function public.studio_delete_movie_content(uuid) to authenticated;
