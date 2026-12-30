// Cloudflare Pages Function: proxy the latest official signed Studio APK.
// The browser downloads from the Studio website URL; GitHub is only the upstream file source.
export async function onRequest({ request }) {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return new Response("Method not allowed", {
      status: 405,
      headers: { Allow: "GET, HEAD" }
    });
  }

  const upstreamUrl = "https://github.com/trademonarchcodes/oaflix-studio/releases/latest/download/MANIFEST-Studio-Android.apk";
  const upstreamHeaders = new Headers();
  const range = request.headers.get("Range");
  const ifRange = request.headers.get("If-Range");
  if (range) upstreamHeaders.set("Range", range);
  if (ifRange) upstreamHeaders.set("If-Range", ifRange);

  let upstream;
  try {
    upstream = await fetch(upstreamUrl, {
      method: request.method,
      headers: upstreamHeaders,
      redirect: "follow",
      cf: { cacheTtl: 300, cacheEverything: true }
    });
  } catch {
    return new Response("The official Studio download is temporarily unavailable. Please try again shortly.", {
      status: 502,
      headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" }
    });
  }

  if (!upstream.ok) {
    return new Response("The latest official Studio APK could not be retrieved.", {
      status: upstream.status === 404 ? 404 : 502,
      headers: { "Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store" }
    });
  }

  const headers = new Headers(upstream.headers);
  headers.set("Content-Type", "application/vnd.android.package-archive");
  headers.set("Content-Disposition", 'attachment; filename="Manifest-Studio.apk"');
  headers.set("Cache-Control", "public, max-age=300, s-maxage=3600, stale-while-revalidate=86400");
  headers.set("X-Content-Type-Options", "nosniff");
  headers.set("Content-Security-Policy", "default-src 'none'");
  return new Response(request.method === "HEAD" ? null : upstream.body, {
    status: upstream.status,
    statusText: upstream.statusText,
    headers
  });
}
