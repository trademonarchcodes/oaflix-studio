package com.devlyon.oaflixstudio

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Authenticated catalog and short-lived private storage links. Never logs credentials or links. */
internal class PromoCatalog(private val token: String, private val user: String, private val admin: Boolean) {
    private val base = "https://ucmjkynbsuwvaqtfzrcq.supabase.co"
    private val key = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP"
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun request(path: String, body: JSONObject? = null): String {
        require(token.isNotBlank() && user.isNotBlank()) { "Sign in to Studio again." }
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15000; connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("apikey", key)
            connection.setRequestProperty("Authorization", "Bearer " + token)
            if (body != null) {
                connection.requestMethod = "POST"; connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            require(code in 200..299) { "Studio catalog request failed (HTTP " + code + ")." }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }
    fun list(): List<PromoPlanner.Group> {
        val rows = mutableListOf<PromoPlanner.Source>()
        var offset = 0
        while (true) {
            check(!Thread.currentThread().isInterrupted)
            val scope = if (admin) "" else "&publisher_id=eq." + encode(user)
            val json = JSONArray(request("/rest/v1/movie_submissions?select=id,title,synopsis,content_type,video_path,parent_content_id,parent_submission_id,movie_id,season_number,episode_number,part_number&archived_at=is.null&status=in.(draft,pending,approved,published)&content_type=in.(movie,series,episode,movie_part)&order=id.asc&limit=200&offset=" + offset + scope))
            for (i in 0 until json.length()) {
                val row = json.getJSONObject(i)
                fun str(key: String) = if (row.isNull(key)) "" else row.optString(key)
                rows += PromoPlanner.Source(str("id"), str("title"), str("content_type"),
                    str("parent_submission_id").ifBlank { str("parent_content_id") }, str("movie_id"),
                    row.optInt("season_number"), row.optInt("episode_number"), row.optInt("part_number"),
                    str("video_path"), str("synopsis"))
            }
            if (json.length() < 200) break
            offset += json.length()
        }
        return PromoPlanner.groups(rows)
    }
    private fun signed(path: String): String {
        val encoded = path.trimStart('/').split('/').joinToString("/") { encode(it) }
        val json = JSONObject(request("/storage/v1/object/sign/oaflix-media/" + encoded, JSONObject().put("expiresIn", 3600)))
        val signed = json.optString("signedURL").ifBlank { json.optString("signedUrl") }
        require(signed.isNotBlank()) { "No secure media link available." }
        val relative = "/" + signed.trimStart('/')
        val url = when {
            signed.startsWith("https://") -> signed
            relative.startsWith("/storage/v1/") -> base + relative
            else -> base + "/storage/v1" + relative
        }
        val parsed = Uri.parse(url)
        require(parsed.scheme == "https" && parsed.host == Uri.parse(base).host) { "Invalid secure media link." }
        return url
    }
    fun download(path: String, target: File, remainingBudget: Long) {
        val connection = URL(signed(path)).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15000; connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            val code = connection.responseCode
            require(code in 200..299) { "Could not download the selected source (HTTP " + code + ")." }
            val cap = minOf(remainingBudget, (target.parentFile?.usableSpace ?: 0L) - 128L * 1024 * 1024)
            require(cap > 0 && (connection.contentLength < 0 || connection.contentLength.toLong() <= cap)) {
                "Not enough cache space. Select fewer uploads or use local videos."
            }
            var total = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        check(!Thread.currentThread().isInterrupted) { "Cancelled." }
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= cap) { "Cache limit reached. Select fewer uploads." }
                        output.write(buffer, 0, count)
                    }
                }
            }
            require(total > 0) { "The selected media file is empty." }
        } catch (e: Exception) {
            target.delete(); throw e
        } finally { connection.disconnect() }
    }
}
