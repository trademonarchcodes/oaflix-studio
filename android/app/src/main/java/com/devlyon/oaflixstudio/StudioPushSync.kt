package com.devlyon.oaflixstudio

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object StudioPushSync {
    private const val BASE = "https://ucmjkynbsuwvaqtfzrcq.supabase.co"
    private const val API_KEY = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP"
    private const val PREFS = "studio_session"

    private fun call(path: String, method: String, access: String?, body: JSONObject? = null): Pair<Int, String> {
        val connection = (URL(BASE + path).openConnection() as HttpURLConnection)
        connection.requestMethod = method
        connection.connectTimeout = 12000
        connection.readTimeout = 15000
        connection.setRequestProperty("apikey", API_KEY)
        connection.setRequestProperty("Accept", "application/json")
        if (!access.isNullOrBlank()) connection.setRequestProperty("Authorization", "Bearer $access")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (method == "POST" && path.startsWith("/rest/v1/")) connection.setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
            body.toString().byteInputStream().use { it.copyTo(connection.outputStream) }
        }
        val status = connection.responseCode
        val response = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        connection.disconnect()
        return status to response
    }

    private fun validSession(context: Context): Pair<String, String>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var access = prefs.getString("access", "").orEmpty()
        val refresh = prefs.getString("refresh", "").orEmpty()
        if (access.isBlank()) return null
        var user = call("/auth/v1/user", "GET", access)
        if (user.first == 401 && refresh.isNotBlank()) {
            val refreshed = call("/auth/v1/token?grant_type=refresh_token", "POST", null, JSONObject().put("refresh_token", refresh))
            if (refreshed.first !in 200..299) return null
            val session = JSONObject(refreshed.second)
            access = session.optString("access_token")
            prefs.edit().putString("access", access).putString("refresh", session.optString("refresh_token", refresh)).apply()
            user = call("/auth/v1/user", "GET", access)
        }
        if (user.first !in 200..299) return null
        return access to JSONObject(user.second).optString("id")
    }

    fun register(context: Context, fcmToken: String) {
        if (fcmToken.isBlank()) return
        val session = validSession(context) ?: return
        val (access, userId) = session
        if (userId.isBlank()) return
        val row = JSONObject()
            .put("user_id", userId)
            .put("app_id", "studio")
            .put("fcm_token", fcmToken)
            .put("platform", "android")
            .put("updated_at", java.time.Instant.now().toString())
        val result = call("/rest/v1/push_device_tokens?on_conflict=app_id,fcm_token", "POST", access, row)
        if (result.first in 200..299) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("fcm_token", fcmToken).apply()
    }

    fun unregister(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fcmToken = prefs.getString("fcm_token", "").orEmpty()
        if (fcmToken.isBlank()) return
        val session = validSession(context) ?: return
        val (access, userId) = session
        val filter = java.net.URLEncoder.encode(fcmToken, "UTF-8")
        call("/rest/v1/push_device_tokens?app_id=eq.studio&user_id=eq.$userId&fcm_token=eq.$filter", "DELETE", access)
        prefs.edit().remove("fcm_token").apply()
    }
}
