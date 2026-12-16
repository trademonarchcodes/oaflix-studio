-- Audited Super Admin action to release an already-approved scheduled catalogue title immediately.
create or replace function public.admin_publish_movie_now(p_movie_id uuid)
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
     or not (public.has_role('admin') or studio_private.has_studio_role('super_admin')) then
    raise exception 'Administrator access required.';
  end if;

  select * into v_movie
  from public.movies
  where id = p_movie_id
  for update;

  if not found then raise exception 'Catalogue title not found.'; end if;
  if v_movie.is_published is not true or v_movie.moderation_status <> 'approved' then
    raise exception 'Only already-published and approved titles can be released now.';
  end if;
  if v_movie.release_date is null or v_movie.release_date <= now() then
    raise exception 'This title is already available.';
  end if;

  if v_movie.content_type = 'episode' then
    select * into v_parent
    from public.movies
    where id = v_movie.parent_content_id
    for share;
    if not found
       or v_parent.content_type <> 'series'
       or v_parent.is_published is not true
       or v_parent.moderation_status <> 'approved' then
      raise exception 'The parent series must be approved and published before this episode can be released.';
    end if;
    if v_parent.release_date is not null and v_parent.release_date > now() then
      raise exception 'This episode cannot be released before its parent series. Parent release: %', v_parent.release_date;
    end if;
  end if;

  v_before := jsonb_build_object(
    'release_date', v_movie.release_date,
    'status', v_movie.status,
    'is_published', v_movie.is_published,
    'moderation_status', v_movie.moderation_status
  );

  update public.movies
  set release_date = now(),
      status = 'released',
      updated_at = now()
  where id = p_movie_id
  returning * into v_movie;

  v_after := jsonb_build_object(
    'release_date', v_movie.release_date,
    'status', v_movie.status,
    'is_published', v_movie.is_published,
    'moderation_status', v_movie.moderation_status
  );

  insert into public.studio_audit_logs(actor_id, action, entity_type, entity_id, before_data, after_data, metadata)
  values ((select auth.uid()), 'publish_now', 'movie', p_movie_id::text, v_before, v_after,
    jsonb_build_object('reason', 'Super Admin released a previously scheduled title immediately'));

  update public.viewer_notifications
  set body = 'This title is now available to watch.'
  where movie_id = p_movie_id;

  update public.push_notification_outbox
  set scheduled_for = now(),
      body = 'This title is now available to watch.',
      updated_at = now(),
      last_error = null
  where movie_id = p_movie_id
    and app_id = 'viewer'
    and status = 'pending';

  return p_movie_id;
end;
$$;

revoke all on function public.admin_publish_movie_now(uuid) from public, anon;
grant execute on function public.admin_publish_movie_now(uuid) to authenticated, service_role;
