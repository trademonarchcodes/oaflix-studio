revoke all on function public.studio_delete_own_submission(uuid) from public, anon;
revoke all on function public.studio_purge_rejected_submission(uuid) from public, anon;
grant execute on function public.studio_delete_own_submission(uuid) to authenticated;
grant execute on function public.studio_purge_rejected_submission(uuid) to authenticated;