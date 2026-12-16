ALTER TABLE public.viewer_notifications
  DROP CONSTRAINT IF EXISTS viewer_notifications_user_movie_key;

ALTER TABLE public.viewer_notifications
  ADD CONSTRAINT viewer_notifications_user_movie_notification_type_key
  UNIQUE (user_id, movie_id, notification_type);

CREATE OR REPLACE FUNCTION public.enqueue_due_movie_reminders()
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
DECLARE
  v_inserted integer := 0;
BEGIN
  INSERT INTO public.viewer_notifications
    (user_id, movie_id, title, body, notification_type, entity_type, entity_id)
  SELECT
    r.user_id,
    m.id,
    'Now Streaming: ' || m.title,
    CASE
      WHEN m.content_type = 'episode' THEN 'The new episode is now available to watch.'
      ELSE 'The title you asked to be reminded about is now available to watch.'
    END,
    'release_reminder',
    'movie',
    m.id::text
  FROM public.movie_reminders r
  JOIN public.movies m ON m.id = r.movie_id
  LEFT JOIN public.movies parent ON parent.id = m.parent_content_id
  WHERE m.is_published IS TRUE
    AND m.moderation_status = 'approved'
    AND (m.release_date IS NULL OR m.release_date <= now())
    AND (
      m.content_type <> 'episode'
      OR (
        parent.id IS NOT NULL
        AND parent.content_type = 'series'
        AND parent.is_published IS TRUE
        AND parent.moderation_status = 'approved'
        AND (parent.release_date IS NULL OR parent.release_date <= now())
      )
    )
  ON CONFLICT (user_id, movie_id, notification_type) DO NOTHING;

  GET DIAGNOSTICS v_inserted = ROW_COUNT;
  RETURN v_inserted;
END;
$function$;

REVOKE ALL ON FUNCTION public.enqueue_due_movie_reminders() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.enqueue_due_movie_reminders() FROM anon;
REVOKE ALL ON FUNCTION public.enqueue_due_movie_reminders() FROM authenticated;

DO $schedule$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM cron.job WHERE jobname = 'oaflix-release-reminders'
  ) THEN
    PERFORM cron.schedule(
      'oaflix-release-reminders',
      '* * * * *',
      'SELECT public.enqueue_due_movie_reminders();'
    );
  END IF;
END;
$schedule$;
