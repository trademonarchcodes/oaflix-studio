-- Toggle approved catalogue publication without deleting or re-submitting media.
-- Privileged implementation stays in the non-exposed Studio schema.
create or replace function studio_private.admin_set_movie_publication(p_movie_id uuid, p_publish boolean)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_movie public.movies%rowtype;
  v_parent public.movies%rowtype;
  v_before jsonb;
  v_after jsonb;
begin
  if (select auth.uid()) is null
     or not (coalesce(public.has_role('admin'), false) or coalesce(studio_private.has_studio_role('super_admin'), false)) then
    raise exception 'Administrator access required.';
  end if;
  if p_publish is null then raise exception 'Publication action is required.'; end if;

  select * into v_movie from public.movies where id = p_movie_id for update;
  if not found then raise exception 'Catalogue title not found.'; end if;
  if v_movie.archived_at is not null then raise exception 'Restore this title from trash first.'; end if;
  if v_movie.moderation_status is distinct from 'approved' then
    raise exception 'Only approved catalogue titles can change publication status.';
  end if;

  if p_publish then
    -- Idempotent for an already released title; no duplicate release signals.
    if v_movie.is_published and (v_movie.release_date is null or v_movie.release_date <= now()) then
      return p_movie_id;
    end if;
    if v_movie.content_type in ('episode','movie_part') then
      select * into v_parent from public.movies where id = v_movie.parent_content_id for share;
      if not found or v_parent.content_type is distinct from
          (case when v_movie.content_type = 'episode' then 'series' else 'movie' end)
         or v_parent.archived_at is not null
         or v_parent.is_published is not true
         or v_parent.moderation_status is distinct from 'approved'
         or (v_parent.release_date is not null and v_parent.release_date > now()) then
        raise exception 'Publish and release the parent title before publishing this episode or part.';
      end if;
    end if;
  elsif not v_movie.is_published and not v_movie.is_featured then
    return p_movie_id;
  end if;

  v_before := jsonb_build_object('is_published',v_movie.is_published,'release_date',v_movie.release_date,
    'status',v_movie.status,'is_featured',v_movie.is_featured);

  if p_publish then
    update public.movies set is_published = true, release_date = now(),
      status = 'released', updated_at = now()
    where id = p_movie_id returning * into v_movie;
    update public.viewer_notifications set body = 'This title is now available to watch.'
    where movie_id = p_movie_id and notification_type = 'new_release';
    update public.push_notification_outbox set scheduled_for = now(),
      body = 'This title is now available to watch.', updated_at = now(), last_error = null
    where movie_id = p_movie_id and app_id = 'viewer' and status = 'pending';
  else
    -- Featured-before-publication has its own visibility path, so clear that flag too.
    -- Keep the approval, submission, original release date and all media intact.
    update public.movies set is_published = false, is_featured = false, updated_at = now()
    where id = p_movie_id returning * into v_movie;
    update public.viewer_notifications set body = 'This title is currently unavailable.'
    where movie_id = p_movie_id and notification_type = 'new_release';
    update public.push_notification_outbox set status = 'skipped', updated_at = now(),
      last_error = 'Title unpublished by administrator'
    where movie_id = p_movie_id and app_id = 'viewer' and status in ('pending','queued');
  end if;

  v_after := jsonb_build_object('is_published',v_movie.is_published,'release_date',v_movie.release_date,
    'status',v_movie.status,'is_featured',v_movie.is_featured);
  insert into public.studio_audit_logs(actor_id,action,entity_type,entity_id,before_data,after_data,metadata)
  values ((select auth.uid()), case when p_publish then 'publish_now' else 'unpublish' end,
    'movie',p_movie_id::text,v_before,v_after,jsonb_build_object('source','Studio Library publication control'));
  return p_movie_id;
end;
$$;

revoke all on function studio_private.admin_set_movie_publication(uuid,boolean) from public, anon;
grant execute on function studio_private.admin_set_movie_publication(uuid,boolean) to authenticated, service_role;

create or replace function public.admin_set_movie_publication(p_movie_id uuid, p_publish boolean)
returns uuid
language sql
security invoker
set search_path = ''
as $$
  select studio_private.admin_set_movie_publication(p_movie_id, p_publish);
$$;
revoke all on function public.admin_set_movie_publication(uuid,boolean) from public, anon;
grant execute on function public.admin_set_movie_publication(uuid,boolean) to authenticated, service_role;
