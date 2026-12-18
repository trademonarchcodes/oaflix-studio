const PROJECT_ID = "oaflix-646ed";
const SUPABASE_URL = Deno.env.get("SUPABASE_URL") ?? "";
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
const FIREBASE_SERVICE_ACCOUNT_JSON = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON") ?? "";
const WEBHOOK_SECRET = Deno.env.get("OAFLIX_PUSH_WEBHOOK_SECRET") ?? "";

type QueueRow = {
  id: string;
  app_id: "viewer" | "studio";
  source_notification_id: string;
  user_id: string;
  notification_type: string;
  title: string;
  body: string;
  movie_id: string | null;
  entity_type: string | null;
  entity_id: string | null;
  target_tab: string | null;
  status: string;
};

function json(data: unknown, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

async function adminRequest(path: string, init: RequestInit = {}) {
  return await fetch(`${SUPABASE_URL}/rest/v1/${path}`, {
    ...init,
    headers: {
      apikey: SERVICE_ROLE_KEY,
      Authorization: `Bearer ${SERVICE_ROLE_KEY}`,
      "Content-Type": "application/json",
      ...(init.headers ?? {}),
    },
  });
}

// Sign only the uploaded titled poster. Keep the private media bucket private.
async function signNotificationPoster(path: unknown): Promise<string | null> {
  if (typeof path !== "string" || !path || path.startsWith("/") || path.split("/").some(p => !p || p === "." || p === "..")) return null;
  try {
    const encoded = path.split("/").map(encodeURIComponent).join("/");
    const response = await fetch(`${SUPABASE_URL}/storage/v1/object/sign/oaflix-media/${encoded}`, {
      method: "POST",
      headers: { apikey: SERVICE_ROLE_KEY, Authorization: `Bearer ${SERVICE_ROLE_KEY}`, "Content-Type": "application/json" },
      body: JSON.stringify({ expiresIn: 43200 }),
      signal: AbortSignal.timeout(4500),
    });
    if (!response.ok) return null;
    const result = await response.json();
    const signed = result.signedURL ?? result.signedUrl;
    if (typeof signed !== "string" || !signed) return null;
    const url = signed.startsWith("https://") ? new URL(signed)
      : new URL(signed.startsWith("/storage/v1/") ? signed : "/storage/v1/" + signed.replace(/^\//, ""), SUPABASE_URL);
    if (url.protocol !== "https:" || url.origin !== new URL(SUPABASE_URL).origin || !url.pathname.startsWith("/storage/v1/object/sign/oaflix-media/")) return null;
    return url.href.length <= 1700 ? url.href : null;
  } catch {
    // Artwork failure must never stop the underlying release notification.
    return null;
  }
}

function base64Url(input: string | Uint8Array): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

async function firebaseAccessToken() {
  const account = JSON.parse(FIREBASE_SERVICE_ACCOUNT_JSON);
  if (account.project_id !== PROJECT_ID || !account.client_email || !account.private_key) {
    throw new Error("Firebase service account does not belong to the configured OAFLIX project.");
  }
  const now = Math.floor(Date.now() / 1000);
  const assertionHeader = base64Url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const assertionClaims = base64Url(JSON.stringify({
    iss: account.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: account.token_uri || "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const unsigned = `${assertionHeader}.${assertionClaims}`;
  const pem = account.private_key.replace(/-----BEGIN PRIVATE KEY-----/g, "").replace(/-----END PRIVATE KEY-----/g, "").replace(/\s/g, "");
  const binary = atob(pem);
  const keyBytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
  const privateKey = await crypto.subtle.importKey(
    "pkcs8", keyBytes,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false, ["sign"],
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5", privateKey, new TextEncoder().encode(unsigned),
  ));
  const assertion = `${unsigned}.${base64Url(signature)}`;
  const response = await fetch(account.token_uri || "https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  const result = await response.json();
  if (!response.ok || !result.access_token) {
    throw new Error("Google OAuth token exchange failed: " + JSON.stringify(result).slice(0, 500));
  }
  return result.access_token as string;
}

async function updateQueue(id: string, patch: Record<string, unknown>) {
  await adminRequest(`push_notification_outbox?id=eq.${encodeURIComponent(id)}`, {
    method: "PATCH",
    headers: { Prefer: "return=minimal" },
    body: JSON.stringify({ ...patch, updated_at: new Date().toISOString() }),
  });
}

Deno.serve(async (request: Request) => {
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);
  if (!WEBHOOK_SECRET || request.headers.get("x-oaflix-push-secret") !== WEBHOOK_SECRET) {
    return json({ error: "Unauthorized" }, 401);
  }
  if (!SUPABASE_URL || !SERVICE_ROLE_KEY || !FIREBASE_SERVICE_ACCOUNT_JSON) {
    return json({ error: "Push service secrets are not configured." }, 503);
  }

  let body: { queue_id?: string };
  try { body = await request.json(); } catch { return json({ error: "Invalid JSON body." }, 400); }
  const queueId = body.queue_id ?? "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(queueId)) {
    return json({ error: "A valid queue_id is required." }, 400);
  }

  const queueResponse = await adminRequest(
    `push_notification_outbox?id=eq.${encodeURIComponent(queueId)}&select=*&limit=1`,
  );
  if (!queueResponse.ok) return json({ error: "Could not read push queue." }, 500);
  const rows = await queueResponse.json() as QueueRow[];
  const item = rows[0];
  if (!item) return json({ status: "not_found" }, 404);
  if (item.status !== "queued") return json({ status: "already_processed", queue_status: item.status });

  const claimResponse = await adminRequest(
    `push_notification_outbox?id=eq.${encodeURIComponent(queueId)}&status=eq.queued`,
    {
      method: "PATCH",
      headers: { Prefer: "return=representation" },
      body: JSON.stringify({ status: "processing", updated_at: new Date().toISOString() }),
    },
  );
  if (!claimResponse.ok) return json({ error: "Could not claim push queue item." }, 500);
  const claimed = await claimResponse.json();
  if (!Array.isArray(claimed) || claimed.length === 0) return json({ status: "already_claimed" });

  try {
    let notificationBody = item.body;
    let posterPath: string | null = null;
    if (item.app_id === "viewer" && item.movie_id) {
      const movieResponse = await adminRequest(
        `movies?id=eq.${encodeURIComponent(item.movie_id)}&select=is_published,moderation_status,release_date,content_type,parent_content_id,poster_path,archived_at&limit=1`,
      );
      if (!movieResponse.ok) throw new Error("Could not verify the published Viewer title.");
      const movieRows = await movieResponse.json();
      const movie = movieRows[0];
      if (!movie || movie.archived_at || movie.is_published !== true || movie.moderation_status !== "approved") {
        await updateQueue(queueId, { status: "skipped", last_error: "Title is no longer published and approved.", dispatched_at: new Date().toISOString() });
        return json({ status: "skipped", reason: "title_not_published" });
      }
      if (movie.release_date && Date.parse(movie.release_date) > Date.now()) {
        await updateQueue(queueId, { status: "pending", scheduled_for: movie.release_date, last_error: null });
        return json({ status: "rescheduled", scheduled_for: movie.release_date });
      }
      if (movie.content_type === "episode") {
        if (!movie.parent_content_id) {
          await updateQueue(queueId, { status: "skipped", last_error: "Episode has no approved parent series.", dispatched_at: new Date().toISOString() });
          return json({ status: "skipped", reason: "episode_parent_missing" });
        }
        const parentResponse = await adminRequest(
          `movies?id=eq.${encodeURIComponent(movie.parent_content_id)}&select=is_published,moderation_status,release_date,content_type&limit=1`,
        );
        if (!parentResponse.ok) throw new Error("Could not verify the parent series release.");
        const parentRows = await parentResponse.json();
        const parent = parentRows[0];
        if (!parent || parent.content_type !== "series" || parent.is_published !== true || parent.moderation_status !== "approved") {
          await updateQueue(queueId, { status: "skipped", last_error: "Parent series is not published and approved.", dispatched_at: new Date().toISOString() });
          return json({ status: "skipped", reason: "parent_series_unavailable" });
        }
        if (parent.release_date && Date.parse(parent.release_date) > Date.now()) {
          await updateQueue(queueId, { status: "pending", scheduled_for: parent.release_date, last_error: null });
          return json({ status: "rescheduled", scheduled_for: parent.release_date, reason: "parent_series_embargo" });
        }
      }
      // Approval announcements are inbox-only. Actual release pushes are generated
      // separately for explicit Remind Me subscriptions at release time.
      if (item.notification_type === "new_release") {
        await updateQueue(queueId, {
          status: "skipped",
          last_error: "Approval announcement; release pushes are opt-in only.",
          dispatched_at: new Date().toISOString(),
        });
        return json({ status: "skipped", reason: "announcement_not_release_reminder" });
      }
      if (item.notification_type === "release_reminder") {
        const reminderResponse = await adminRequest(
          `movie_reminders?movie_id=eq.${encodeURIComponent(item.movie_id)}&user_id=eq.${encodeURIComponent(item.user_id)}&select=movie_id&limit=1`,
        );
        if (!reminderResponse.ok) throw new Error("Could not verify the viewer's release reminder.");
        const reminders = await reminderResponse.json();
        if (!Array.isArray(reminders) || reminders.length === 0) {
          await updateQueue(queueId, {
            status: "skipped",
            last_error: "Viewer cancelled this release reminder before delivery.",
            dispatched_at: new Date().toISOString(),
          });
          return json({ status: "skipped", reason: "reminder_cancelled" });
        }
      }
      posterPath = movie.poster_path ?? null;
      notificationBody = movie.content_type === "episode"
        ? "A new episode is now available to watch."
        : "A new title is now available to watch.";
    }

    const category = item.app_id === "viewer"
      ? (["new_release", "release_reminder"].includes(item.notification_type) ? "new_releases" : item.notification_type)
      : "studio_updates";
    const preferenceResponse = await adminRequest(
      `push_notification_preferences?user_id=eq.${encodeURIComponent(item.user_id)}&app_id=eq.${item.app_id}&category=eq.${encodeURIComponent(category)}&select=enabled&limit=1`,
    );
    if (!preferenceResponse.ok) throw new Error("Could not verify recipient notification preferences.");
    const preferences = await preferenceResponse.json();
    if (Array.isArray(preferences) && preferences[0]?.enabled === false) {
      await updateQueue(queueId, { status: "skipped", last_error: "Recipient disabled this notification category.", dispatched_at: new Date().toISOString() });
      return json({ status: "skipped", reason: "preference_disabled" });
    }

    const tokensResponse = await adminRequest(
      `push_device_tokens?user_id=eq.${encodeURIComponent(item.user_id)}&app_id=eq.${item.app_id}&select=id,fcm_token`,
    );
    if (!tokensResponse.ok) throw new Error("Could not load recipient device registrations.");
    const devices = await tokensResponse.json() as Array<{ id: string; fcm_token: string }>;
    if (devices.length === 0) {
      await updateQueue(queueId, { status: "skipped", last_error: "No registered devices for this app.", dispatched_at: new Date().toISOString() });
      return json({ status: "skipped", reason: "no_devices" });
    }

    // Studio publication alerts may use the creator's own titled poster.
    if (item.app_id === "studio" && ["submission_approved", "submission_published"].includes(item.notification_type)
      && item.entity_type === "movie_submission" && item.entity_id) {
      try {
        const response = await adminRequest(`movie_submissions?id=eq.${encodeURIComponent(item.entity_id)}&publisher_id=eq.${encodeURIComponent(item.user_id)}&select=poster_path,archived_at,status&limit=1`);
        if (response.ok) {
          const rows = await response.json();
          if (rows[0] && !rows[0].archived_at && ["approved", "published"].includes(rows[0].status)) posterPath = rows[0].poster_path ?? null;
        }
      } catch { /* Text alerts are still useful if the artwork is unavailable. */ }
    }
    const imageUrl = await signNotificationPoster(posterPath);
    const accessToken = await firebaseAccessToken();
    const data: Record<string, string> = {
      app_id: item.app_id,
      notification_id: item.source_notification_id,
      notification_type: item.notification_type,
      title: item.title,
      body: notificationBody,
    };
    if (item.movie_id) data.movie_id = item.movie_id;
    if (item.entity_type) data.entity_type = item.entity_type;
    if (item.entity_id) data.entity_id = item.entity_id;
    if (item.target_tab) data.target_tab = item.target_tab;
    if (imageUrl) data.notification_image_url = imageUrl;
    // Artwork-bearing messages are rendered by the Android service, including when the app is backgrounded.
    // Android can then downsample large private poster files instead of relying on FCM’s 1 MB image limit.
    const renderInApp = (item.app_id === "viewer" && !!item.movie_id) || !!imageUrl;

    let sent = 0;
    let failed = 0;
    for (const device of devices) {
      const fcmResponse = await fetch(
        `https://fcm.googleapis.com/v1/projects/${PROJECT_ID}/messages:send`,
        {
          method: "POST",
          headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token: device.fcm_token,
              ...(renderInApp ? {} : { notification: { title: item.title, body: notificationBody } }),
              data,
              android: {
                priority: "HIGH",
                ...(renderInApp ? { ttl: "21600s" } : {
                  notification: {
                    channel_id: item.app_id === "viewer" ? "oaflix_releases_v2" : "oaflix_studio_updates_v2",
                    sound: "default",
                  },
                }),
              },
            },
          }),
        },
      );
      if (fcmResponse.ok) {
        sent++;
      } else {
        failed++;
        const failure = await fcmResponse.json().catch(() => ({}));
        const errorText = JSON.stringify(failure).slice(0, 800);
        const unregistered = failure?.error?.details?.some(
          (detail: Record<string, unknown>) => detail.errorCode === "UNREGISTERED",
        );
        if (unregistered) {
          await adminRequest(
            `push_device_tokens?id=eq.${encodeURIComponent(device.id)}`,
            { method: "DELETE" },
          );
        }
        console.error("FCM delivery failed for a registered device:", errorText);
      }
    }

    await updateQueue(queueId, {
      status: failed === 0 ? "sent" : (sent > 0 ? "failed" : "failed"),
      last_error: failed ? `${failed} device delivery attempt(s) failed.` : null,
      dispatched_at: new Date().toISOString(),
    });
    return json({ status: failed === 0 ? "sent" : "partial_failure", sent, failed, devices: devices.length });
  } catch (error) {
    await updateQueue(queueId, { status: "failed", last_error: String(error).slice(0, 1000) });
    console.error("OAFLIX push dispatch failed:", error);
    return json({ error: "Push dispatch failed." }, 500);
  }
});
