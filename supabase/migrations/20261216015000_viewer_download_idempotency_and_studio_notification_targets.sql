-- Viewer download events are keyed by Android DownloadManager IDs so polling is idempotent.
alter table public.movie_downloads add column if not exists download_id bigint;
alter table public.movie_downloads alter column download_id set not null;
create unique index if not exists movie_downloads_user_download_id_uidx
  on public.movie_downloads(user_id, download_id);

-- Use the existing downloads_count trigger defined in the Viewer release/media migration.
drop trigger if exists movie_downloads_increment_count on public.movie_downloads;
drop function if exists public.increment_movie_download_count_from_event();

-- Creators can see the download events for titles they own; viewers can only insert their own events.
drop policy if exists "Creators read downloads of their own titles" on public.movie_downloads;
create policy "Creators read downloads of their own titles"
on public.movie_downloads for select to authenticated
using (
  exists (
    select 1 from public.movies m
    join public.movie_submissions s on s.id = m.submission_id
    where m.id = movie_downloads.movie_id
      and s.publisher_id = (select auth.uid())
  )
  or studio_private.has_studio_role('super_admin')
);
grant select, insert on public.movie_downloads to authenticated;

-- Allow Studio analytics to inspect play events for a creator's published titles.
drop policy if exists "Creators read plays for their own titles" on public.movie_views;
create policy "Creators read plays for their own titles"
on public.movie_views for select to authenticated
using (
  exists (
    select 1 from public.movies m
    join public.movie_submissions s on s.id = m.submission_id
    where m.id = movie_views.movie_id
      and s.publisher_id = (select auth.uid())
  )
  or studio_private.has_studio_role('super_admin')
);

-- Every Studio alert carries its destination section; read counters can then be derived from unread alerts.
alter table public.studio_notifications add column if not exists target_tab text;
create or replace function public.set_studio_notification_target_tab()
returns trigger
language plpgsql
security definer
set search_path = public, pg_temp
as $$
begin
  new.target_tab := case
    when new.notification_type = 'content_submission' then 'Reviews'
    when new.notification_type in ('submission_approved','submission_published','submission_rejected') then 'Library'
    when new.notification_type = 'creator_application' then 'Applications'
    when new.notification_type = 'viewer_feedback' then 'Feedback'
    when new.notification_type like 'application_%' then 'Profile'
    else coalesce(new.target_tab,'Profile')
  end;
  return new;
end;
$$;
drop trigger if exists studio_notification_target_tab on public.studio_notifications;
create trigger studio_notification_target_tab
before insert on public.studio_notifications
for each row execute function public.set_studio_notification_target_tab();
update public.studio_notifications
set target_tab = case
  when notification_type = 'content_submission' then 'Reviews'
  when notification_type in ('submission_approved','submission_published','submission_rejected') then 'Library'
  when notification_type = 'creator_application' then 'Applications'
  when notification_type = 'viewer_feedback' then 'Feedback'
  when notification_type like 'application_%' then 'Profile'
  else coalesce(target_tab,'Profile')
end
where target_tab is null;
