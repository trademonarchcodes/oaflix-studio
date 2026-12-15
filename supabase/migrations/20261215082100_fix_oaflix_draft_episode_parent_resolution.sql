create or replace function public.sync_oaflix_submission_relationships()
returns trigger language plpgsql security definer set search_path = ''
as $function$
begin
  if new.movie_id is not null then update public.movies set intro_id = new.intro_id where id = new.movie_id; end if;
  if new.content_type = 'series' and new.status = 'approved' and new.movie_id is not null then
    update public.movie_submissions set parent_content_id = new.movie_id, parent_submission_id = null, updated_at = now()
    where parent_submission_id = new.id and content_type = 'episode' and parent_content_id is null;
  end if;
  return new;
end;
$function$;
create or replace function public.resolve_oaflix_episode_parent()
returns trigger language plpgsql security definer set search_path = ''
as $function$
declare resolved_parent uuid;
begin
  if new.content_type = 'episode' and new.parent_submission_id is not null then
    select movie_id into resolved_parent from public.movie_submissions
      where id = new.parent_submission_id and content_type = 'series' and status = 'approved';
    if resolved_parent is not null then new.parent_content_id := resolved_parent; new.parent_submission_id := null; end if;
  end if;
  return new;
end;
$function$;
