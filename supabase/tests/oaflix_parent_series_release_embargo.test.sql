-- Structural and data-invariant checks for the OAFLIX parent-series release embargo migration.
do $tests$
begin
  if to_regprocedure('public.oaflix_movie_is_playable(uuid)') is null then
    raise exception 'Canonical OAFLIX playability predicate is missing';
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname='storage' and tablename='objects'
      and policyname='OAFLIX users read authorized media'
      and qual ilike '%oaflix_movie_is_playable%'
  ) then
    raise exception 'Storage video policy does not enforce canonical playability';
  end if;

  if not exists (
    select 1 from pg_policies
    where schemaname='public' and tablename='movie_downloads'
      and policyname='Viewers record their own released movie downloads'
      and with_check ilike '%oaflix_movie_is_playable%'
  ) then
    raise exception 'Download insert policy does not enforce canonical playability';
  end if;

  if exists (
    select 1
    from public.movies episode
    left join public.movies parent on parent.id=episode.parent_content_id
    where episode.content_type='episode'
      and episode.is_published is true
      and episode.moderation_status='approved'
      and (episode.release_date is null or episode.release_date<=now())
      and (
        parent.id is null
        or parent.content_type is distinct from 'series'
        or parent.is_published is not true
        or parent.moderation_status is distinct from 'approved'
        or (parent.release_date is not null and parent.release_date>now())
      )
      and public.oaflix_movie_is_playable(episode.id) is true
  ) then
    raise exception 'An episode is playable before its parent series release';
  end if;
end
$tests$;
select 'OAFLIX parent-series release embargo checks passed' as test_result;
