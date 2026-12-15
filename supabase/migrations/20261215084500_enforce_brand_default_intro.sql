-- The platform default is reserved for the official OAFLIX brand opening.
-- Publisher trailers, recaps and other publisher intros are always optional/skippable.
alter table public.video_intros
  drop constraint if exists video_intros_default_must_be_brand;

alter table public.video_intros
  add constraint video_intros_default_must_be_brand
  check (not is_default or intro_kind = 'brand');
