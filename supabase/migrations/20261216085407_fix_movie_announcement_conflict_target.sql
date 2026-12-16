CREATE OR REPLACE FUNCTION public.notify_viewers_of_published_movie()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO ''
AS $function$
BEGIN
  IF NEW.is_published IS TRUE
     AND NEW.moderation_status = 'approved'
     AND (TG_OP = 'INSERT' OR OLD.is_published IS DISTINCT FROM TRUE OR OLD.moderation_status IS DISTINCT FROM 'approved') THEN
    INSERT INTO public.viewer_notifications
      (user_id, movie_id, title, body, notification_type, entity_type, entity_id)
    SELECT p.user_id, NEW.id, 'New on OAFLIX: ' || NEW.title,
      CASE
        WHEN NEW.release_date IS NOT NULL AND NEW.release_date > now()
          THEN 'A new title has been announced for ' || to_char(NEW.release_date AT TIME ZONE 'UTC', 'Mon DD, YYYY') || '.'
        ELSE 'A new title is now available to watch.'
      END,
      'new_release', 'movie', NEW.id::text
    FROM public.profiles p
    WHERE p.user_id IS NOT NULL
    ON CONFLICT (user_id, notification_type, entity_id) DO UPDATE
      SET title = EXCLUDED.title,
          body = EXCLUDED.body,
          movie_id = EXCLUDED.movie_id,
          entity_type = EXCLUDED.entity_type;
  END IF;
  RETURN NEW;
END;
$function$;
