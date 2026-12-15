-- Extend Creator applications with work type and portfolio evidence.
-- Approval is a review state only; it never grants a Studio membership.
alter table public.creator_applications
  add column if not exists creator_type text not null default 'both',
  add column if not exists portfolio_url text;

update public.creator_applications set status = 'verified' where status = 'approved';

alter table public.creator_applications
  drop constraint if exists creator_applications_status_check;
alter table public.creator_applications
  add constraint creator_applications_status_check
  check (status in ('pending','reviewing','verified','invited','declined'));

alter table public.creator_applications
  drop constraint if exists creator_applications_creator_type_check;
alter table public.creator_applications
  add constraint creator_applications_creator_type_check
  check (creator_type in ('movies','videos','both'));
