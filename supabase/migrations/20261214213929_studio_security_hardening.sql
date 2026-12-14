-- OAFLIX Studio security hardening.
-- Requires 20261214210000_studio_permissions_foundation.sql.
-- No legacy data, roles, media buckets, or Viewer access policies are changed.

-- Remove the mutable public search_path from legacy SECURITY DEFINER analytics
-- and engagement-trigger functions. Their table/function references are already
-- schema-qualified; pg_catalog remains implicitly searched for built-ins.
alter function public.admin_dashboard_analytics()
  set search_path = '';

alter function public.publisher_dashboard_analytics()
  set search_path = '';

alter function public.sync_movie_engagement_counts()
  set search_path = '';

-- Let a recipient mark only their own Studio notification as read.
-- Column-level grant prevents clients from changing notification ownership,
-- content, type, or entity references.
grant update (read_at) on public.studio_notifications to authenticated;

drop policy if exists "Users can mark their own Studio notifications read"
  on public.studio_notifications;

create policy "Users can mark their own Studio notifications read"
  on public.studio_notifications
  for update
  to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

comment on policy "Users can mark their own Studio notifications read"
  on public.studio_notifications is
  'Column-level UPDATE grant restricts recipients to changing read_at only.';
