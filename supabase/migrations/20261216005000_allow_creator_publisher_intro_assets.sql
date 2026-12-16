-- Allow creator-owned publisher intros already covered by the video_intros RLS policy.
alter table public.video_intros
  drop constraint if exists video_intros_intro_kind_check;

alter table public.video_intros
  add constraint video_intros_intro_kind_check
  check (intro_kind = any (array['brand'::text, 'recap'::text, 'trailer'::text, 'other'::text, 'publisher'::text]));
