-- Allow creators to maintain their own unapproved submissions; moderation remains separate.
drop policy if exists "Studio creators update own unreviewed submissions" on public.movie_submissions;
create policy "Studio creators update own unreviewed submissions" on public.movie_submissions
for update to authenticated
using (publisher_id=(select auth.uid()) and studio_private.has_studio_role('creator') and status in ('draft','pending','rejected'))
with check (publisher_id=(select auth.uid()) and studio_private.has_studio_role('creator') and status in ('draft','pending','rejected'));

drop policy if exists "Studio creators delete own unapproved submissions" on public.movie_submissions;
create policy "Studio creators delete own unapproved submissions" on public.movie_submissions
for delete to authenticated
using (publisher_id=(select auth.uid()) and studio_private.has_studio_role('creator') and status in ('draft','pending','rejected'));

-- Reserve the official brand intro library for Super Admins.
drop policy if exists "Studio Super Admins manage intro library" on public.video_intros;
create policy "Studio Super Admins manage intro library" on public.video_intros
for all to authenticated
using (studio_private.has_studio_role('super_admin'))
with check (studio_private.has_studio_role('super_admin'));
drop policy if exists "Studio Super Admins can read inactive intros" on public.video_intros;
create policy "Studio Super Admins can read inactive intros" on public.video_intros
for select to authenticated using (studio_private.has_studio_role('super_admin'));
grant select,insert,update,delete on public.video_intros to authenticated;
