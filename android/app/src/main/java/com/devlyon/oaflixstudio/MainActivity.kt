package com.devlyon.oaflixstudio

import android.app.Activity
import android.os.Bundle
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val base = "https://ucmjkynbsuwvaqtfzrcq.supabase.co"
    private val key = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP"
    private val prefs by lazy { getSharedPreferences("studio_session", Context.MODE_PRIVATE) }
    private var token = ""
    private var userId = ""
    private var userEmail = ""
    private var role = ""
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var nav: LinearLayout
    private var currentTab = "Overview"
    private val bg = Color.rgb(9, 9, 12)
    private val panel = Color.rgb(22, 22, 28)
    private val red = Color.rgb(231, 36, 57)
    private val muted = Color.rgb(157, 159, 170)
    private val white = Color.WHITE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        showIntro()
        thread {
            Thread.sleep(2100)
            runOnUiThread {
                token = prefs.getString("access", "") ?: ""
                if (token.isNotBlank()) verifySession() else showLogin()
            }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(value: String, size: Float, color: Int = white, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(Typeface.create("sans-serif-bold", Typeface.NORMAL))
            setPadding(0, dp(4), 0, dp(4))
        }
    private fun button(label: String, action: () -> Unit, primary: Boolean = false): TextView =
        TextView(this).apply {
            text = label; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(white); setPadding(dp(16), dp(13), dp(16), dp(13))
            setBackgroundColor(if (primary) red else Color.rgb(42, 42, 50))
            setOnClickListener { action() }
        }
    private fun shell() {
        root = column().apply { setBackgroundColor(bg) }
        setContentView(root)
    }
    private fun showIntro() {
        shell()
        val box = column().apply { gravity = Gravity.CENTER; setPadding(dp(28), 0, dp(28), 0) }
        val mark = text("O", 64f, red, true).apply { gravity = Gravity.CENTER }
        val word = text("OAFLIX", 31f, white, true).apply { gravity = Gravity.CENTER; letterSpacing = .12f }
        val studio = text("S T U D I O", 12f, red, true).apply { gravity = Gravity.CENTER }
        val line = View(this).apply { setBackgroundColor(red) }
        box.addView(mark); box.addView(word); box.addView(studio)
        box.addView(Space(this), LinearLayout.LayoutParams(1, dp(24)))
        box.addView(line, LinearLayout.LayoutParams(dp(58), dp(3)).apply { gravity = Gravity.CENTER })
        box.addView(text("YOUR CREATIVE CONTROL ROOM", 10f, muted, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(18), 0, 0)
        })
        root.addView(box, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    private fun request(path: String, method: String = "GET", body: JSONObject? = null, auth: Boolean = true): Pair<Int,String> {
        val c = (URL(base + path).openConnection() as HttpURLConnection)
        c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("apikey", key); c.setRequestProperty("Accept", "application/json")
        if (auth && token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val status = c.responseCode
        val stream = if (status in 200..299) c.inputStream else c.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        return status to response
    }
    private fun showLogin(message: String = "") {
        shell()
        val wrap = column().apply { setPadding(dp(26), dp(44), dp(26), dp(24)) }
        wrap.addView(text("OAFLIX  /  STUDIO", 12f, red, true))
        wrap.addView(text("Welcome back.", 32f, white, true).apply { setPadding(0, dp(36), 0, dp(4)) })
        wrap.addView(text("Sign in to your secure creator workspace.", 15f, muted))
        val email = EditText(this).apply {
            hint = "Email address"; setTextColor(white); setHintTextColor(muted)
            setSingleLine(); setPadding(dp(14), dp(14), dp(14), dp(14))
            setBackgroundColor(panel); inputType = 33
        }
        val pass = EditText(this).apply {
            hint = "Password"; setTextColor(white); setHintTextColor(muted)
            setSingleLine(); setPadding(dp(14), dp(14), dp(14), dp(14))
            setBackgroundColor(panel); inputType = 129
        }
        wrap.addView(email, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(30) })
        wrap.addView(pass, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(14) })
        val status = text(message, 13f, red)
        wrap.addView(status)
        wrap.addView(button("SIGN IN TO STUDIO", {
            val e = email.text.toString().trim(); val p = pass.text.toString()
            if (e.isBlank() || p.isBlank()) { status.text = "Enter your email and password."; return@button }
            status.setTextColor(muted); status.text = "Securely signing in…"
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(pass.windowToken, 0)
            thread {
                try {
                    val payload = JSONObject().put("email", e).put("password", p)
                    val (s, raw) = request("/auth/v1/token?grant_type=password", "POST", payload, false)
                    val data = JSONObject(raw)
                    if (s !in 200..299) throw Exception(data.optString("msg", data.optString("message", "Sign in failed.")))
                    token = data.getString("access_token")
                    prefs.edit().putString("access", token).putString("refresh", data.optString("refresh_token")).apply()
                    userEmail = e
                    verifySession()
                } catch (ex: Exception) { runOnUiThread { status.setTextColor(red); status.text = ex.message ?: "Unable to sign in." } }
            }
        }, true).apply { setPadding(0, dp(17), 0, dp(17)) }, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(20) })
        wrap.addView(text("INVITE-ONLY ACCESS", 10f, muted, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(24), 0, 0) })
        root.addView(wrap, LinearLayout.LayoutParams(-1, -1))
    }
    private fun verifySession() {
        thread {
            try {
                val (us, userRaw) = request("/auth/v1/user")
                if (us !in 200..299) throw Exception("Session expired")
                val user = JSONObject(userRaw); userId = user.getString("id")
                userEmail = user.optString("email", userEmail)
                val path = "/rest/v1/studio_memberships?select=role,status&user_id=eq.$userId&limit=1"
                val (ms, memberships) = request(path)
                val rows = JSONArray(memberships)
                if (ms !in 200..299 || rows.length() == 0) throw Exception("No active Studio membership was found.")
                val m = rows.getJSONObject(0)
                if (m.optString("status") != "active") throw Exception("Your Studio membership is not active.")
                role = m.optString("role", "creator")
                runOnUiThread { showDashboard() }
            } catch (e: Exception) {
                token = ""; prefs.edit().clear().apply()
                runOnUiThread { showLogin(e.message ?: "Studio access could not be verified.") }
            }
        }
    }
    private fun card(title: String, value: String, note: String) {
        val c = column().apply { setPadding(dp(16), dp(14), dp(16), dp(14)); setBackgroundColor(panel) }
        c.addView(text(title.uppercase(), 10f, muted, true))
        c.addView(text(value, 27f, white, true).apply { setPadding(0, dp(7), 0, 0) })
        c.addView(text(note, 11f, muted))
        content.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }
    private fun showDashboard() {
        shell()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(15), dp(20), dp(15))
        }
        val brand = column()
        brand.addView(text("OAFLIX", 19f, white, true))
        brand.addView(text("STUDIO", 9f, red, true))
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("●  SECURE", 10f, Color.rgb(105, 207, 142), true))
        root.addView(header)
        val scroller = ScrollView(this)
        content = column().apply { setPadding(dp(20), dp(14), dp(20), dp(24)) }
        scroller.addView(content)
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(15, 15, 20))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            elevation = dp(12).toFloat()
        }
        root.addView(nav, LinearLayout.LayoutParams(-1, dp(82)))
        renderTab("Overview")
        buildNav()
        loadOverview()
    }
    private fun buildNav() {
        nav.removeAllViews()
        val items = listOf(
            Triple("Home", "⌂", "Overview"),
            Triple("Library", "▣", "Library"),
            Triple("Reviews", "✓", "Reviews"),
            Triple("Learn", "✦", "Learn"),
            Triple("More", "☰", "More")
        )
        items.forEach { (item, symbol, destination) ->
            val selected = (item == "Home" && currentTab == "Overview") || item == currentTab
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(5), dp(3), dp(5))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(15).toFloat()
                    setColor(if (selected) Color.rgb(61, 20, 30) else Color.TRANSPARENT)
                    if (selected) setStroke(dp(1), Color.rgb(112, 31, 49))
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { currentTab = destination; renderTab(currentTab); buildNav() }
            }
            val icon = TextView(this).apply {
                text = symbol; textSize = 24f; gravity = Gravity.CENTER
                setTextColor(if (selected) Color.rgb(255, 83, 105) else Color.rgb(177, 179, 190))
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                includeFontPadding = false
            }
            val label = TextView(this).apply {
                text = item; textSize = 10.5f; gravity = Gravity.CENTER
                setTextColor(if (selected) white else muted)
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                includeFontPadding = false
                setPadding(0, dp(3), 0, 0)
            }
            tile.addView(icon); tile.addView(label)
            nav.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
    }
    private fun renderTab(tab: String) {
        content.removeAllViews()
        when (tab) {
            "Overview" -> {
                content.addView(text("YOUR CONTROL ROOM", 10f, red, true))
                content.addView(text("Good to see you.", 29f, white, true))
                content.addView(text("$userEmail  •  ${role.replace('_',' ').uppercase()}", 12f, muted))
                content.addView(text("Your OAFLIX workspace, at a glance.", 14f, muted).apply { setPadding(0, dp(4), 0, dp(20)) })
                card("Published titles", "…", "Loading catalogue")
                card("Pending reviews", "…", "Submission queue")
                card("Studio members", "…", "Active workspace access")
                card("Notifications", "…", "Unread updates")
                content.addView(text("QUICK ACTIONS", 10f, red, true).apply { setPadding(0, dp(18), 0, dp(10)) })
                content.addView(button("＋  Upload content", { openTab("Library") }, true))
                content.addView(button("Review submissions", { openTab("Reviews") }).apply { setPadding(0, dp(16), 0, dp(16)) })
                content.addView(button("View notifications", { openTab("More") }).apply { setPadding(0, dp(16), 0, dp(16)) })
            }
            "Library" -> {
                heading("Content Library", "Your catalogue and media workspace")
                loadList("/rest/v1/movies?select=*&order=created_at.desc&limit=30", "No titles are available yet.")
                content.addView(button("Open Studio web uploader", { Toast.makeText(this, "Native upload workflow is being added; existing secure web uploader remains available in your browser.", Toast.LENGTH_LONG).show() }))
            }
            "Reviews" -> {
                heading("Submission Reviews", "Creator submissions awaiting moderation")
                loadList("/rest/v1/movie_submissions?select=*&order=created_at.desc&limit=30", "There are no submissions to show.")
            }
            "Learn" -> {
                heading("OAFLIX LEARN", "Courses, lessons and learning activity")
                if (role == "creator" || role == "super_admin") {
                    content.addView(button("＋  CREATE COURSE", { showCreateCourse() }, true), LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(14) })
                }
                loadList("/rest/v1/studio_courses?select=*&order=created_at.desc&limit=30", "No courses have been created yet.")
            }
            else -> {
                heading("More", "Your Studio tools and account")
                content.addView(text("NOTIFICATIONS", 10f, red, true))
                loadNotifications()
                content.addView(button("Check for app updates", { checkForUpdate() }, true))
                content.addView(button("Sign out", {
                    token = ""; prefs.edit().clear().apply(); showLogin()
                }))
                content.addView(text("OAFLIX Studio for Android • Native app preview", 10f, muted))
            }
        }
    }
    private fun showCreateCourse() {
        val form = column().apply { setPadding(dp(20), dp(18), dp(20), dp(18)); setBackgroundColor(panel) }
        val titleInput = EditText(this).apply {
            hint = "Course title"; setTextColor(white); setHintTextColor(muted)
            setSingleLine(); setPadding(dp(12), dp(12), dp(12), dp(12)); setBackgroundColor(Color.rgb(35,35,43))
        }
        val descriptionInput = EditText(this).apply {
            hint = "Short course description"; setTextColor(white); setHintTextColor(muted)
            minLines = 3; gravity = Gravity.TOP; setPadding(dp(12), dp(12), dp(12), dp(12)); setBackgroundColor(Color.rgb(35,35,43))
        }
        val level = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("beginner", "intermediate", "advanced", "all-levels"))
        }
        val status = text("", 12f, red)
        form.addView(text("NEW COURSE", 11f, red, true))
        form.addView(titleInput, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) })
        form.addView(descriptionInput, LinearLayout.LayoutParams(-1, dp(104)).apply { topMargin = dp(10) })
        form.addView(text("COURSE LEVEL", 10f, muted, true).apply { setPadding(0, dp(12), 0, dp(4)) })
        form.addView(level)
        form.addView(status)
        form.addView(button("SAVE COURSE DRAFT", {
            val titleValue = titleInput.text.toString().trim()
            if (titleValue.isBlank()) { status.text = "A course title is required."; return@button }
            val slug = titleValue.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') +
                "-" + System.currentTimeMillis().toString().takeLast(6)
            status.setTextColor(muted); status.text = "Saving secure course draft…"
            thread {
                try {
                    val payload = JSONObject()
                        .put("title", titleValue)
                        .put("slug", slug)
                        .put("description", descriptionInput.text.toString().trim())
                        .put("level", level.selectedItem.toString())
                        .put("status", "draft")
                        .put("created_by", userId)
                    val result = request("/rest/v1/studio_courses", "POST", payload)
                    runOnUiThread {
                        if (result.first in 200..299) {
                            Toast.makeText(this, "Course draft created.", Toast.LENGTH_SHORT).show()
                            renderTab("Learn")
                        } else {
                            status.setTextColor(red)
                            status.text = "Could not save course: " + result.second.take(220)
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { status.setTextColor(red); status.text = e.message ?: "Course save failed." }
                }
            }
        }, true), LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(14) })
        content.addView(form, 0)
    }
    private fun heading(title: String, subtitle: String) {
        content.addView(text("OAFLIX STUDIO", 10f, red, true))
        content.addView(text(title, 27f, white, true))
        content.addView(text(subtitle, 13f, muted).apply { setPadding(0, 0, 0, dp(18)) })
    }
    private fun openTab(tab: String) { currentTab = tab; renderTab(tab); buildNav() }
    private fun loadOverview() {
        val paths = listOf(
            "/rest/v1/movies?select=id&limit=1",
            "/rest/v1/movie_submissions?select=id&limit=1",
            "/rest/v1/studio_memberships?select=id&status=eq.active&limit=1",
            "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null&limit=1"
        )
        thread {
            val counts = paths.map { p ->
                try {
                    val c = (URL(base + p).openConnection() as HttpURLConnection)
                    c.setRequestProperty("apikey", key); c.setRequestProperty("Authorization", "Bearer $token")
                    c.setRequestProperty("Prefer", "count=exact"); c.setRequestProperty("Range", "0-0")
                    c.connect(); val range = c.getHeaderField("Content-Range") ?: ""
                    c.disconnect(); range.substringAfter('/').toIntOrNull()?.toString() ?: "—"
                } catch (_: Exception) { "—" }
            }
            runOnUiThread {
                if (currentTab == "Overview" && content.childCount >= 8) {
                    val labels = listOf("Published titles", "Pending reviews", "Studio members", "Notifications")
                    for (i in counts.indices) {
                        val card = content.getChildAt(4+i) as? LinearLayout ?: continue
                        if (card.childCount > 1) (card.getChildAt(1) as TextView).text = counts[i]
                    }
                }
            }
        }
    }
    private fun loadList(path: String, empty: String) {
        val loading = text("Loading secure Studio data…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val (status, raw) = request(path)
                val arr = JSONArray(raw)
                runOnUiThread {
                    content.removeView(loading)
                    if (status !in 200..299) { content.addView(text("Unable to load this section. Check your access and connection.", 13f, red)); return@runOnUiThread }
                    if (arr.length() == 0) content.addView(text(empty, 14f, muted))
                    for (i in 0 until arr.length()) {
                        val row = arr.getJSONObject(i)
                        val title = row.optString("title", row.optString("name", "Untitled item"))
                        val statusText = row.optString("status", row.optString("is_published", ""))
                        val c = column().apply { setPadding(dp(14), dp(12), dp(14), dp(12)); setBackgroundColor(panel) }
                        c.addView(text(title, 15f, white, true))
                        c.addView(text(statusText, 11f, muted))
                        content.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { content.removeView(loading); content.addView(text("Connection error. Pull down or revisit this section to retry.", 13f, red)) }
            }
        }
    }
    private fun loadNotifications() {
        val loading = text("Loading your private notifications…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/studio_notifications?select=id,title,body,notification_type,created_at,read_at&user_id=eq.$userId&order=created_at.desc&limit=50")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) { content.addView(text("Unable to load notifications.", 13f, red)); return@runOnUiThread }
                    val unread = (0 until rows.length()).count { rows.getJSONObject(it).isNull("read_at") }
                    content.addView(text(unread.toString() + " UNREAD  •  " + rows.length() + " TOTAL", 10f, red, true))
                    if (rows.length() == 0) content.addView(text("You're all caught up.", 14f, muted))
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val id = row.optString("id")
                        val fresh = row.isNull("read_at")
                        val item = column().apply { setPadding(dp(15), dp(13), dp(15), dp(13)); setBackgroundColor(if (fresh) Color.rgb(38,24,29) else panel); setOnClickListener { if (fresh) markNotificationRead(id, this) } }
                        val titleLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        titleLine.addView(text(row.optString("title", "Studio update"), 15f, white, true), LinearLayout.LayoutParams(0,-2,1f))
                        if (fresh) titleLine.addView(text("NEW", 9f, red, true))
                        item.addView(titleLine)
                        item.addView(text(row.optString("body", ""), 12f, muted))
                        item.addView(text(row.optString("notification_type", "UPDATE").replace('_',' ').uppercase(), 9f, muted))
                        if (fresh) item.addView(text("Tap to mark as read", 10f, red))
                        content.addView(item, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(9) })
                    }
                }
            } catch (_: Exception) { runOnUiThread { content.removeView(loading); content.addView(text("Connection error while loading notifications.", 13f, red)) } }
        }
    }
    private fun markNotificationRead(id: String, item: LinearLayout) {
        thread {
            try {
                val body = JSONObject().put("read_at", java.time.Instant.now().toString())
                val result = request("/rest/v1/studio_notifications?id=eq.$id&user_id=eq.$userId", "PATCH", body)
                runOnUiThread {
                    if (result.first in 200..299) {
                        item.setBackgroundColor(panel)
                        val titleLine = item.getChildAt(0) as? LinearLayout
                        if (titleLine != null && titleLine.childCount > 1) titleLine.removeViewAt(1)
                        if (item.childCount > 3) item.removeViewAt(3)
                        Toast.makeText(this, "Marked as read", Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(this, "Could not mark as read. Check permissions.", Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) { runOnUiThread { Toast.makeText(this, "Could not update notification.", Toast.LENGTH_LONG).show() } }
        }
    }
    private fun checkForUpdate() {
        Toast.makeText(this, "Checking the OAFLIX Studio release channel…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val c = (URL("https://api.github.com/repos/trademonarchcodes/oaflix-studio/releases/latest").openConnection() as HttpURLConnection)
                c.setRequestProperty("Accept", "application/vnd.github+json")
                val raw = c.inputStream.bufferedReader().use { it.readText() }; c.disconnect()
                val release = JSONObject(raw)
                val tag = release.optString("tag_name", "latest")
                runOnUiThread { Toast.makeText(this, "Latest release: $tag. APK installation is offered when a signed release is published.", Toast.LENGTH_LONG).show() }
            } catch (_: Exception) { runOnUiThread { Toast.makeText(this, "No published Android release was found yet.", Toast.LENGTH_LONG).show() } }
        }
    }
    override fun onBackPressed() {
        if (::content.isInitialized && currentTab != "Overview") openTab("Overview") else super.onBackPressed()
    }
}
