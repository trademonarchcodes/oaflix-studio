-- Recipients may mark only their own Studio notifications as read.
-- Column-level privilege prevents changes to notification content or ownership.
grant update (read_at) on public.studio_notifications to authenticated;

drop policy if exists "Users can mark their own Studio notifications read" on public.studio_notifications;
create policy "Users can mark their own Studio notifications read"
  on public.studio_notifications
  for update to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));
