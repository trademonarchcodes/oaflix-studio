create or replace function public.studio_creator_analytics()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare result jsonb;
begin
  if (select auth.uid()) is null
     or not (studio_private.has_studio_role('creator') or studio_private.has_studio_role('super_admin')) then
    raise exception 'Active Studio membership required.';
  end if;

  with creator_movies as (
    select m.id, m.views_count, m.likes_count, m.downloads_count
    from public.movies m
    join public.movie_submissions s on s.id = m.submission_id
    where s.publisher_id = (select auth.uid()) and m.is_published = true
  ),
  progress as (
    select wp.position_ms, wp.duration_ms
    from public.watch_progress wp
    join creator_movies cm on cm.id = wp.movie_id
    where wp.duration_ms > 0
  )
  select jsonb_build_object(
    'published_titles', (select count(*) from creator_movies),
    'views', (select count(*) from public.movie_views v join creator_movies cm on cm.id = v.movie_id),
    'plays', (select coalesce(sum(cm.views_count),0) from creator_movies cm),
    'downloads', (select coalesce(sum(cm.downloads_count),0) from creator_movies cm),
    'likes', (select coalesce(sum(cm.likes_count),0) from creator_movies cm),
    'active_progress', (select count(*) from progress),
    'average_completion_percent', (select coalesce(round(avg(100.0 * least(position_ms, duration_ms) / duration_ms)),0) from progress)
  ) into result;
  return result;
end;
$$;
revoke all on function public.studio_creator_analytics() from public, anon;
grant execute on function public.studio_creator_analytics() to authenticated;