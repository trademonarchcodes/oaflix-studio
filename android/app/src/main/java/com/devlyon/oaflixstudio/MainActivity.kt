package com.devlyon.oaflixstudio

import android.app.Activity
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import android.app.AlertDialog
import com.devlyon.oaflixstudio.BuildConfig
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Bundle
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.app.DatePickerDialog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import android.os.Handler
import android.os.Looper
import java.io.File

private data class VideoDimensions(val width: Int, val height: Int, val orientation: String, val aspectRatio: Double)

class MainActivity : Activity() {
    private val base = "https://ucmjkynbsuwvaqtfzrcq.supabase.co"
    private val key = "sb_publishable_M-YFR6WlHVbmPQiq6GY3Yg_-6ec8GOP"
    private val prefs by lazy { getSharedPreferences("studio_session", Context.MODE_PRIVATE) }
    private val workDraftPrefs by lazy { getSharedPreferences("studio_work_in_progress", Context.MODE_PRIVATE) }
    private var persistSubmissionDraft: (() -> Unit)? = null
    private var activeSubmissionDraftKey: String? = null
    private var pickerDraftKey: String? = null
    private var restoreSubmissionTab: String? = null
    private var restoreSubmissionOwner: String? = null
    private var token = ""
    private var userId = ""
    private var pendingPushTargetTab = ""
    private var pendingPushNotificationId = ""
    private var userEmail = ""
    private var role = ""
    private lateinit var root: android.widget.FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var nav: LinearLayout
    private var currentTab = "Overview"
    private var firstRun: FirstRunOnboarding? = null
    private var firstRunIdentity = ""
    private var restoredFirstRunSession = false
    private var guidedSession:WalkthroughSession?=null
    private var guidedIdentity=""
    private var guidedStep:String?=null
    private var guideWasActive=false
    private var guidedLayer:FeatureSpotlight?=null
    private var guidedTarget:View?=null
    private var guideStrip:LinearLayout?=null
    private var guideStripSignature=""
    private var guideHost:android.widget.FrameLayout?=null
    private var guideTipHidden=false
    private var guideDashboardRequested=false
    private data class GuideTarget(val step:String,val target:View,val title:String,val instruction:String,val available:()->Boolean)
    private val guideTargets=mutableListOf<GuideTarget>()
    private fun clearGuideHighlight() {
        guidedLayer?.remove(); guidedLayer=null; guidedTarget=null
    }
    private fun setupWalkthrough() {
        val identity="$role:$userId"
        if (guidedIdentity==identity && guidedSession!=null) return
        clearGuideHighlight();guideTargets.clear();guidedIdentity=identity;guideTipHidden=false
        guidedSession=when {
            userId.isBlank() -> null
            isSuperAdmin -> WalkthroughSession(this,userId,"studio.admin",adminWalkthroughSteps,true){onWalkthroughChanged()}
            isCreator -> WalkthroughSession(this,userId,"studio.creator",creatorWalkthroughSteps,true){onWalkthroughChanged()}
            else -> null
        }
        guidedStep=guidedSession?.current;guideWasActive=guidedSession?.active==true
    }
    private fun guideRoute(step:String?):String?=when(step) {
        "creator.dashboard","admin.dashboard" -> "Overview"
        "creator.my-content","creator.track-edit" -> "My Submissions"
        "creator.create" -> "Submit"
        "creator.type","creator.video","creator.banners","creator.metadata","creator.submit" -> "Upload Content"
        "admin.content","admin.publish","admin.edit" -> "Library"
        "admin.review","admin.preview","admin.download","admin.decision" -> "Reviews"
        "admin.creators" -> "Creators"
        "admin.analytics" -> "Analytics"
        "admin.database" -> "Database Management"
        else -> null
    }
    private fun guideOnRequiredTab(step:String):Boolean =
        currentTab==guideRoute(step) || (step=="creator.create" && currentTab=="Upload Content")
    private fun registerWalkthrough(step:String,target:View,title:String,instruction:String,available:()->Boolean={true}) {
        if (guidedSession?.current==null) return
        guideTargets.removeAll { it.step==step && it.target===target }
        guideTargets.add(GuideTarget(step,target,title,instruction,available))
        target.post{showWalkthroughTarget()}
    }
    private fun guideRecord(step:String,event:String){guidedSession?.record(step,event)}
    private fun guideLoaded(step:String,event:String,anchor:View?=content.getChildAt(0)) {
        if (guidedSession?.current!=step) return
        if (anchor!=null) registerWalkthrough(step,anchor,walkthroughTip(step).title,walkthroughTip(step).instruction)
        guideRecord(step,event)
    }
    private fun pickGuideTarget(step:String):GuideTarget? {
        guideTargets.removeAll { !it.target.isAttachedToWindow && it.target.parent==null }
        return guideTargets.firstOrNull { it.step==step && it.available() && it.target.isAttachedToWindow && it.target.isShown }
    }
    private fun onWalkthroughChanged() {
        val guide=guidedSession ?: return
        val next=guide.current
        val moved=next!=guidedStep
        val resumed=guide.active && !guideWasActive
        guidedStep=next;guideWasActive=guide.active
        if (moved || resumed) { clearGuideHighlight();guideTipHidden=false;guideDashboardRequested=false }
        if (!guide.active || guide.complete) clearGuideHighlight()
        refreshGuideStrip()
        if (next==null) {
            if (moved) firstRun?.synchronize(false,true)
            return
        }
        if (!guide.active || !::content.isInitialized) return
        if ((moved || resumed) && !guide.complete && !guideOnRequiredTab(next)) {
            guideRoute(next)?.let{openTab(it)}
        } else content.post{showWalkthroughTarget()}
    }
    private fun findGuideFeature() {
        val guide=guidedSession ?: return
        val step=guide.current ?: return
        if (guide.paused) { guide.resume();return }
        if (guide.complete) return
        guideTipHidden=false;clearGuideHighlight()
        if (!guideOnRequiredTab(step)) {
            guideRoute(step)?.let { openTab(it) }
        } else if (pickGuideTarget(step)==null) {
            refreshCurrentTab()
        } else showWalkthroughTarget()
    }
    private fun refreshGuideStrip() {
        val strip=guideStrip ?: return
        val guide=guidedSession
        val step=guide?.current
        val signature=listOf(step,guide?.paused,guide?.complete,guide?.completedCount,guide?.skippedCount,guideTipHidden,guidedTarget!=null,currentTab).joinToString("|")
        if(signature==guideStripSignature && strip.childCount>0) return
        guideStripSignature=signature
        strip.removeAllViews()
        if (guide==null || step==null) { strip.visibility=View.GONE;return }
        strip.visibility=View.VISIBLE
        val tip=walkthroughTip(step)
        val heading=text("GUIDE "+guide.number+"/"+guide.total+" · "+tip.title,12f,white,true)
        strip.addView(heading)
        val progress=android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            max=guide.total;progress=guide.completedCount+guide.skippedCount
            progressTintList=android.content.res.ColorStateList.valueOf(redSoft)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        strip.addView(progress,LinearLayout.LayoutParams(-1,dp(4)).apply{topMargin=dp(4);bottomMargin=dp(4)})
        val status=when {
            guide.paused -> "Paused · your progress is saved. Resume whenever you want."
            guide.complete -> "✓ Action completed. Continue to the next step."
            !guideOnRequiredTab(step) -> "Return to "+(guideRoute(step) ?: "this feature")+" to continue."
            guidedTarget==null || guideTipHidden -> tip.instruction
            else -> "Follow the highlighted tip. You can scroll and use the screen normally."
        }
        strip.addView(text(status,11f,if(guide.complete&&!guide.paused) Color.rgb(110,220,150) else muted).apply{maxLines=3})
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        fun control(label:String, primary:Boolean=false, action:()->Unit) {
            row.addView(button(label,action,primary).apply {
                textSize=12f;setPadding(dp(8),dp(6),dp(8),dp(6));minHeight=dp(44)
            },LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=dp(4)})
        }
        when {
            guide.paused -> control("Resume",true){guide.resume()}
            guide.complete -> control("Continue",true){guide.advance()}
            guidedTarget==null || guideTipHidden || !guideOnRequiredTab(step) -> control("Find step",true){findGuideFeature()}
            else -> control("Pause"){guide.pause()}
        }
        control("Guide options"){showGuideOptions()}
        strip.addView(row,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)})
    }
    private fun showGuideOptions() {
        val guide=guidedSession ?: return
        val panel=column().apply{setPadding(dp(20),dp(4),dp(20),dp(12))}
        guide.current?.let {
            val tip=walkthroughTip(it)
            panel.addView(text(tip.title,19f,white,true))
            panel.addView(text(tip.instruction,14f,muted))
        }
        panel.addView(text(guide.completedCount.toString()+" completed · "+guide.skippedCount+" skipped · "+guide.total+" total",12f,muted))
        val options=AlertDialog.Builder(this).setTitle("Interactive walkthrough")
            .setView(ScrollView(this).apply{addView(panel)})
            .setPositiveButton("Close",null).create()
        fun item(label:String, primary:Boolean=false, action:()->Unit) {
            panel.addView(button(label,{options.dismiss();action()},primary),LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(7)})
        }
        if (guide.current!=null) {
            if (guide.paused) item("Resume saved step",true){guide.resume()}
            else {
                if (guide.complete) item("Continue to next step",true){guide.advance()}
                else item("Find highlighted feature",true){findGuideFeature()}
                item("Pause & continue later"){guide.pause()}
            }
            item("Skip only this step") { AlertDialog.Builder(this).setTitle("Skip this step?")
                .setMessage("Only this step will be skipped. Your completed actions are retained.")
                .setNegativeButton("Keep practising",null).setPositiveButton("Skip step"){_,_->guide.skipStep()}.show() }
            item("Skip remaining walkthrough") { AlertDialog.Builder(this).setTitle("Skip remaining steps?")
                .setMessage("This ends the current walkthrough without marking unfinished steps completed. You can retry skipped steps in Help Centre.")
                .setNegativeButton("Keep guide",null).setPositiveButton("Skip remaining"){_,_->guide.skip()}.show() }
        }
        if (guide.skippedCount>0) item("Resume skipped steps"){guide.retrySkipped();findGuideFeature()}
        item("Restart entire walkthrough") { AlertDialog.Builder(this).setTitle("Restart this guide?")
            .setMessage("This resets the tutorial checklist for this role only. It does not change your MANIFEST content or account.")
            .setNegativeButton("Keep progress",null).setPositiveButton("Restart"){_,_->guide.replay();findGuideFeature()}.show() }
        panel.addView(text("ALL STEPS",12f,redSoft,true).apply{setPadding(0,dp(14),0,dp(5))})
        guide.stepIds().forEachIndexed { index,id ->
            panel.addView(text((index+1).toString()+". "+walkthroughTip(id).title+" · "+guide.status(id),13f,white,true)
                .apply{setPadding(0,dp(8),0,dp(2))})
            panel.addView(text(walkthroughTip(id).instruction,11f,muted))
        }
        options.show()
    }
    private fun showWalkthroughTarget() {
        val guide=guidedSession ?: return
        val step=guide.current ?: return
        if (guidedIdentity!="$role:$userId" || isDestroyed || isFinishing) return
        if (!guide.active || guide.complete || guideTipHidden || !guideOnRequiredTab(step)) {
            clearGuideHighlight();refreshGuideStrip();return
        }
        val picked=pickGuideTarget(step)
        if (picked==null) {clearGuideHighlight();refreshGuideStrip();return}
        if (guidedTarget===picked.target && guidedLayer!=null) return
        clearGuideHighlight()
        val host=guideHost ?: return
        val target=picked.target
        target.post {
            if(guidedTarget===target && target.isAttachedToWindow)
                target.requestRectangleOnScreen(android.graphics.Rect(0,0,target.width,minOf(target.height,dp(140))),true)
        }
        val layer=FeatureSpotlight(host,{
            val visible=android.graphics.Rect()
            if(!target.isAttachedToWindow || !target.isShown || !target.getLocalVisibleRect(visible)) null else {
                val position=IntArray(2);target.getLocationInWindow(position)
                android.graphics.RectF(visible).apply { offset(position[0].toFloat(),position[1].toFloat()) }
            }
        },"Step "+guide.number+" · "+picked.title,picked.instruction,redSoft,passThroughOutsidePanel=true,
            onHideTip={guideTipHidden=true;clearGuideHighlight();refreshGuideStrip()}){guide.advance()}
        guidedTarget=target;guidedLayer=layer;layer.install();refreshGuideStrip()
        target.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){
                v.removeOnAttachStateChangeListener(this)
                if(guidedTarget===target){clearGuideHighlight();v.post{showWalkthroughTarget()};refreshGuideStrip()}
            }
        })
    }
    private fun validateWalkthroughMedia(uri:Uri,step:String,event:String,video:Boolean) {
        if(guidedSession?.current!=step)return
        val owner=userId
        thread {
            val valid=runCatching {
                val size=fileSize(uri);val mime=fileMime(uri).orEmpty()
                if(video) {
                    require(mime.startsWith("video/") && size in 1L..2L*1024*1024*1024)
                    val dimensions=readVideoDimensions(uri)
                    require(dimensions.width>0 && dimensions.height>0)
                } else require(mime in listOf("image/jpeg","image/png","image/webp") && size in 1L..10L*1024*1024)
            }.isSuccess
            runOnUiThread{
                if(userId!=owner || guidedSession?.current!=step)return@runOnUiThread
                val stillSelected=when(event){"video-validated"->selectedVideoUri==uri;"poster-validated"->selectedPosterUri==uri;else->selectedBackdropUri==uri}
                if(valid && stillSelected) guideRecord(step,event)
                else if(!valid) Toast.makeText(this,"This file could not be validated. Choose a supported file and try again.",Toast.LENGTH_LONG).show()
            }
        }
    }
    private val tabHistory = mutableListOf<String>()
    private var isWideLayout = false
    private var dashboardRangeDays = 7
    private var dashboardRangeStart: java.time.LocalDate? = null
    private var dashboardRangeEnd: java.time.LocalDate? = null

    private val useSidebar: Boolean get() = true
    private var sidebarExpanded = true
    private var drawerScrim: View? = null
    private val metricValueViews = mutableMapOf<String, TextView>()
    private var selectedPosterUri: Uri? = null
    private var seriesCoverStatus: TextView? = null
    private var seriesBackdropStatus: TextView? = null
    private var selectedSeriesPosterUri: Uri? = null
    private var selectedSeriesBackdropUri: Uri? = null
    private val seriesPosterPickerCode = 4202
    private val seriesBackdropPickerCode = 4203
    @Suppress("DEPRECATION")
    private val playStoreInstalled: Boolean get() = runCatching {
        if (Build.VERSION.SDK_INT >= 30) packageManager.getInstallSourceInfo(packageName).installingPackageName == "com.android.vending"
        else packageManager.getInstallerPackageName(packageName) == "com.android.vending"
    }.getOrDefault(false)
    private val playUpdateManager: AppUpdateManager by lazy { AppUpdateManagerFactory.create(this) }
    private var playUpdateInfo: AppUpdateInfo? = null
    private val playUpdateRequestCode = 8410
    private var studioDownloadManager: DownloadManager? = null
    private var studioDownloadId: Long = -1L
    private var analystDownloadId: Long = -1L
    private var pendingAnalystInstallUri: Uri? = null
    private val analystDownloadProgressHandler = Handler(Looper.getMainLooper())
    private val analystDownloadProgressRunnable = object : Runnable {
        override fun run() {
            val id = analystDownloadId
            val manager = studioDownloadManager
            if (id < 0L || manager == null) return
            manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                if (!cursor.moveToFirst()) return
                val state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                when (state) {
                    DownloadManager.STATUS_FAILED -> {
                        analystDownloadProgressHandler.removeCallbacks(this)
                        postStudioUpdateNotification("Analyst APK download failed", null, false, "Manifest Ai", 5211)
                        return
                    }
                    DownloadManager.STATUS_SUCCESSFUL -> { analystDownloadProgressHandler.removeCallbacks(this); return }
                    else -> {
                        val percent = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 99) else 0
                        postStudioUpdateNotification("Downloading Manifest Ai… $percent%", percent, true, "Manifest Ai", 5211)
                    }
                }
            }
            analystDownloadProgressHandler.postDelayed(this, 700L)
        }
    }
    private val studioUpdateProgressHandler = Handler(Looper.getMainLooper())
    private val studioUpdateProgressRunnable = object : Runnable {
        override fun run() {
            val id = studioDownloadId
            val manager = studioDownloadManager
            if (id < 0L || manager == null) return
            manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
                if (!cursor.moveToFirst()) return
                val state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                when (state) {
                    DownloadManager.STATUS_FAILED -> {
                        studioUpdateProgressHandler.removeCallbacks(this)
                        postStudioUpdateNotification("Studio update download failed", null, false)
                        runOnUiThread { updateStatusText?.text = "Download failed. Check your connection and try again." }
                        return
                    }
                    DownloadManager.STATUS_SUCCESSFUL -> { studioUpdateProgressHandler.removeCallbacks(this); return }
                    else -> {
                        val percent = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 99) else 0
                        postStudioUpdateNotification("Downloading $latestStudioTag", percent, true)
                        runOnUiThread { updateStatusText?.text = "Downloading $latestStudioTag… $percent%" }
                    }
                }
            }
            studioUpdateProgressHandler.postDelayed(this, 700L)
        }
    }

    private fun postStudioUpdateNotification(message: String, progress: Int?, ongoing: Boolean, appTitle: String = "Manifest Studio", notificationId: Int = 5210) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ensureStudioNotificationChannel()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) android.app.Notification.Builder(this, "oaflix_studio_updates") else android.app.Notification.Builder(this)
        builder.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(appTitle).setContentText(message).setOngoing(ongoing).setOnlyAlertOnce(true)
        if (progress != null) builder.setProgress(100, progress.coerceIn(0, 100), false)
        getSystemService(android.app.NotificationManager::class.java).notify(notificationId, builder.build())
    }
    private var latestStudioApkUrl: String = ""
    private var latestStudioTag: String = ""
    private var latestStudioBuild: Int = 0
    private var latestStudioMandatory: Boolean = false
    private var mandatoryUpdatePending: Boolean = false
    private var latestStudioForcedByDeferrals: Boolean = false
    private var pendingStudioInstallUri: Uri? = null
    private var updateStatusText: TextView? = null
    private var updateActionButton: TextView? = null
    private var notificationBellBadge: TextView? = null
    private var unreadNotificationCount = 0
    private var submissionInProgress = false
    private var seriesCreationInProgress = false
    private var preferredEpisodeParentKey: String? = null
    private var refreshActionButton: TextView? = null
    private val notificationRefreshHandler = Handler(Looper.getMainLooper())
    private val notificationRefreshRunnable = object : Runnable {
        override fun run() {
            if (token.isBlank() || !::root.isInitialized || firstRun?.blocksApp == true) return
            refreshTabCounters()
            refreshNotificationBell()
            if (currentTab == "Notifications") {
                renderTab("Notifications")
                buildNav()
            }
            notificationRefreshHandler.postDelayed(this, 45_000L)
        }
    }
    private val tabCountBadges = mutableMapOf<String, TextView>()
    private val tabCountValues = mutableMapOf<String, Int>()
    private val studioDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val completedId = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
            if (completedId == analystDownloadId) {
                analystDownloadProgressHandler.removeCallbacks(analystDownloadProgressRunnable)
                val analystUri = studioDownloadManager?.getUriForDownloadedFile(analystDownloadId)
                if (analystUri == null) {
                    postStudioUpdateNotification("Analyst APK download failed", null, false, "Manifest Ai", 5211)
                    return
                }
                postStudioUpdateNotification("APK downloaded. Ready to install.", 100, false, "Manifest Ai", 5211)
                pendingAnalystInstallUri = analystUri
                runOnUiThread { installAnalystApkIfAllowed() }
                return
            }
            if (completedId != studioDownloadId) return
            studioUpdateProgressHandler.removeCallbacks(studioUpdateProgressRunnable)
            val uri = studioDownloadManager?.getUriForDownloadedFile(studioDownloadId)
            if (uri == null) {
                postStudioUpdateNotification("Studio update download failed", null, false)
                runOnUiThread { updateStatusText?.text = "Download failed. Check your connection and try again." }
                return
            }
            postStudioUpdateNotification("Update downloaded. Ready to install.", 100, false)
            pendingStudioInstallUri = uri
            runOnUiThread {
                updateStatusText?.text = "Update downloaded. Preparing Android installer…"
                installStudioUpdateIfAllowed()
            }
        }
    }
    private var selectedVideoUri: Uri? = null
    private var selectedTrailerUri: Uri? = null
    private var trailerFileStatus: TextView? = null
    private val trailerPickerCode = 4214
    private val generatedTrailerCode = 4215
    private val shortSubmissionCode = 7305
    private var selectedBackdropUri: Uri? = null
    private var selectedPublisherIntroUri: Uri? = null
    private var publisherIntroFileStatus: TextView? = null
    private var selectedRecapUri: Uri? = null
    private var recapFileStatus: TextView? = null
    private val recapPickerCode = 4205
    private var selectedBrandIntroUri: Uri? = null
    private var brandIntroFileStatus: TextView? = null
    private val brandIntroPickerCode = 4199
    private val publisherIntroPickerCode = 4201
    private val renditionUris = linkedMapOf<String, Uri>()
    private val subtitleUris = linkedMapOf<String, Uri>()
    private val submissionSubtitleStatusViews = mutableMapOf<String, TextView>()
    private val audioUris = linkedMapOf<String, Uri>()
    private lateinit var posterFileStatus: TextView
    private lateinit var backdropFileStatus: TextView
    private lateinit var videoFileStatus: TextView
    private val posterPickerCode = 4101
    private val backdropPickerCode = 4107
    private val replaceFeaturedBackdropPickerCode = 4204
    private var featuredBackdropTarget: Pair<String, String>? = null
    private val editMediaPickerCodes = mapOf("poster_path" to 4210, "backdrop_path" to 4211, "video_path" to 4212, "trailer_path" to 4213,
        "subtitle_en" to 4214, "subtitle_fr" to 4215, "subtitle_yo" to 4216, "subtitle_es" to 4217)
    private var editMediaPickerResult: ((String, Uri) -> Unit)? = null
    private val videoPickerCode = 4102
    private val renditionPickerCodes = mapOf("1080p" to 4103, "720p" to 4104, "480p" to 4105, "360p" to 4106)
    private val subtitlePickerCodes = mapOf("English" to 4110, "French" to 4111, "Yoruba" to 4112, "Spanish" to 4113)
    private val audioPickerCodes = mapOf("English" to 4120, "French" to 4121, "Yoruba" to 4122)
    // Manifest Studio design tokens: charcoal foundations, signal red and cool neutral typography.
    private val bg = Color.rgb(8, 8, 9)
    private val panel = Color.rgb(24, 24, 28)
    private val panelRaised = Color.rgb(31, 31, 36)
    private val red = Color.rgb(215, 25, 32)
    private val redSoft = Color.rgb(255, 94, 101)
    private val muted = Color.rgb(161, 161, 170)
    private val white = Color.rgb(255, 255, 255)
    private val displayFace = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val bodyFace = Typeface.create("sans-serif", Typeface.NORMAL)
    private val isSuperAdmin: Boolean get() = role == "super_admin"
    private val isModerator: Boolean get() = role == "moderator"
    private val isCreator: Boolean get() = role == "creator"
    // Kept for legacy data-loading paths; role-specific screens use explicit checks.

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickerDraftKey = savedInstanceState?.getString("studio_picker_draft")
        restoreSubmissionTab = savedInstanceState?.getString("studio_submission_tab")
        restoreSubmissionOwner = savedInstanceState?.getString("studio_submission_owner")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                "oaflix_studio_updates_v2",
                "Studio activity alerts",
                android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Heads-up alerts for Studio activity, creator and admin updates" }
            getSystemService(android.app.NotificationManager::class.java).createNotificationChannel(channel)
        }
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        pendingPushTargetTab = intent?.getStringExtra("push_target_tab").orEmpty()
        pendingPushNotificationId = intent?.getStringExtra("push_notification_id").orEmpty()
        showIntro()
        studioDownloadManager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val downloadFilter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(studioDownloadReceiver, downloadFilter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(studioDownloadReceiver, downloadFilter)
        thread {
            Thread.sleep(2100)
            runOnUiThread {
                token = prefs.getString("access", "") ?: ""
                restoredFirstRunSession = token.isNotBlank()
                if (token.isNotBlank()) verifySession() else showLogin()
                checkForUpdate(silent = true)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        persistSubmissionDraft?.invoke()
        outState.putString("studio_picker_draft", pickerDraftKey)
        if (currentTab in listOf("Upload Content", "Add Episode")) {
            outState.putString("studio_submission_tab", currentTab)
            outState.putString("studio_submission_owner", userId)
        } else {
            outState.putString("studio_submission_tab", restoreSubmissionTab)
            outState.putString("studio_submission_owner", restoreSubmissionOwner)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingPushTargetTab = intent.getStringExtra("push_target_tab").orEmpty()
        pendingPushNotificationId = intent.getStringExtra("push_notification_id").orEmpty()
        if (token.isNotBlank() && ::root.isInitialized) handlePendingPushNavigation()
    }

    override fun onStart() {
        super.onStart()
        if (token.isNotBlank() && ::root.isInitialized && firstRun?.blocksApp != true) startNotificationRefresh()
    }

    override fun onStop() {
        persistSubmissionDraft?.invoke()
        notificationRefreshHandler.removeCallbacks(notificationRefreshRunnable)
        super.onStop()
    }

    private fun signOutStudio() {
        firstRun?.dismiss(); firstRun=null; firstRunIdentity=""; restoredFirstRunSession=false
        clearGuideHighlight();guidedSession=null;guidedIdentity="";guideTargets.clear();guideStrip=null;guideHost=null;guideWasActive=false
        thread {
            runCatching { StudioPushSync.unregister(applicationContext) }
            runOnUiThread {
                token = ""
                userId = ""
                role = ""
                prefs.edit().clear().apply()
                runCatching { com.google.firebase.messaging.FirebaseMessaging.getInstance().deleteToken() }
                tabHistory.clear()
                showLogin()
            }
        }
    }

    private fun handlePendingPushNavigation() {
        if (firstRun?.stage?.let { it < 6 } == true) return
        val target = pendingPushTargetTab
        val allowed = when {
            isSuperAdmin -> setOf("Overview", "Library", "Reviews", "Approved", "Creators", "Creator Access", "Analytics", "Database Management", "Applications", "Feedback", "Genres", "Audit Logs", "Brand Intro", "Submit", "Series", "Upload Content", "Add Episode", "Learn", "Notifications", "Profile", "Account Profile", "My Studio", "Settings", "Analyst", "Update", "Shorts Editor", "Trailer AI")
            isModerator -> setOf("Overview", "Reviews", "Notifications", "Profile", "Account Profile", "My Studio", "Settings", "Analyst", "Update", "Shorts Editor", "Trailer AI")
            else -> setOf("Overview", "Library", "Submit", "Series", "Upload Content", "Add Episode", "My Submissions", "Learn", "Notifications", "Profile", "Account Profile", "My Studio", "Settings", "Analyst", "Update", "Shorts Editor", "Trailer AI")
        }
        if (target.isNotBlank() || pendingPushNotificationId.isNotBlank()) openTab(if (target.isBlank() || target !in allowed) "Notifications" else target)
        val notificationId = pendingPushNotificationId
        if (notificationId.isNotBlank()) {
            thread {
                runCatching {
                    request("/rest/v1/studio_notifications?id=eq.$notificationId&user_id=eq.$userId", "PATCH", JSONObject().put("read_at", java.time.Instant.now().toString()))
                }
            }
        }
        pendingPushTargetTab = ""
        pendingPushNotificationId = ""
    }

    private fun startNotificationRefresh() {
        notificationRefreshHandler.removeCallbacks(notificationRefreshRunnable)
        notificationRefreshHandler.postDelayed(notificationRefreshRunnable, 45_000L)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun text(value: String, size: Float, color: Int = white, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value; textSize = size; setTextColor(color)
            setTypeface(if (bold) displayFace else bodyFace)
            setPadding(0, dp(4), 0, dp(4))
        }
    private fun button(label: String, action: () -> Unit, primary: Boolean = false): TextView =
        TextView(this).apply {
            text = label; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(white); setPadding(dp(16), dp(13), dp(16), dp(13))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (primary) red else Color.rgb(31, 31, 36))
                setStroke(dp(1), if (primary) Color.rgb(255, 91, 101) else Color.rgb(62, 62, 70))
            }
            elevation = dp(if (primary) 3 else 1).toFloat()
            isClickable = true; isFocusable = true
            setOnClickListener { action() }
        }
    private fun shell() {
        clearGuideHighlight();guideStrip=null;guideHost=null;guideStripSignature=""
        root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(bg)
        }
        val shellBackground = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(8, 9, 12), Color.rgb(15, 16, 21), Color.rgb(9, 10, 13)))
        root.background = shellBackground
        setContentView(root)
    }
    private fun showIntro() {
        shell()
        val box = column().apply { gravity = Gravity.CENTER; setPadding(dp(28), 0, dp(28), 0) }
        val wordmark = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        "MANIFEST".forEachIndexed { index, letter ->
            val glyph = text(letter.toString(), 49f, red, true).apply {
                gravity = Gravity.CENTER
                alpha = 0f
                translationY = dp(15).toFloat()
                letterSpacing = .035f
            }
            wordmark.addView(glyph, LinearLayout.LayoutParams(-2, -2))
            glyph.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 115L)
                .setDuration(260L)
                .start()
        }
        val studio = text("STUDIO", 10f, redSoft, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = .34f
            setPadding(0, dp(7), 0, 0)
        }
        box.addView(wordmark)
        box.addView(studio)
        root.addView(box, android.widget.FrameLayout.LayoutParams(-1, -1))
    }
    private fun request(path: String, method: String = "GET", body: JSONObject? = null, auth: Boolean = true, onServerTime: ((Long) -> Unit)? = null): Pair<Int,String> {
        val c = (URL(base + path).openConnection() as HttpURLConnection)
        c.requestMethod = method; c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("apikey", key); c.setRequestProperty("Accept", "application/json")
        if (auth && token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            c.doOutput = true; c.setRequestProperty("Content-Type", "application/json")
            if (method in listOf("POST", "PATCH") && path.startsWith("/rest/v1/") && (path.contains("?select=") || path.contains("&select="))) {
                c.setRequestProperty("Prefer", "return=representation")
            }
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val status = c.responseCode
        if (onServerTime != null) {
            val serverTime = c.getHeaderFieldDate("Date", -1L)
            if (serverTime >= 0L) onServerTime(serverTime)
        }
        val stream = if (status in 200..299) c.inputStream else c.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        return status to response
    }
    private fun friendlyBackendMessage(raw: String, fallback: String): String {
        val safeFallback = fallback.ifBlank { "Something went wrong. Please try again." }
        val value = raw.trim()
        val lower = value.lowercase(Locale.ROOT)
        return when {
            value.isBlank() -> safeFallback
            listOf("timeout", "timed out", "unable to resolve host", "unknownhost", "connection reset", "failed to connect", "network").any { lower.contains(it) } ->
                "We couldn't connect. Check your internet connection and try again."
            lower.contains("requested release dates must be at least seven days") ->
                "Choose a preferred release date at least seven days ahead. Select eight days or later to allow time for the upload."
            lower.contains("invalid login credentials") ->
                "The email or password is incorrect. Please check your details and try again."
            listOf("401", "unauthorized", "jwt", "token expired").any { lower.contains(it) } ->
                "Your session may have expired. Please sign in again."
            listOf("403", "permission denied", "row-level security", "rls", "not allowed").any { lower.contains(it) } ->
                "You don't have permission to complete this action. Please contact the MANIFEST team if you need help."
            listOf("413", "payload too large", "file too large", "quota").any { lower.contains(it) } ->
                "The file is too large to upload. Choose a smaller file and try again."
            listOf("duplicate key", "unique constraint", "already exists").any { lower.contains(it) } ->
                "This item may already exist. Check your Library before trying again."
            listOf("pgrst", "postgrest", "postgres", "sqlstate", "supabase", "http ", "storageapi", "violates", "foreign key", "{", "stack trace").any { lower.contains(it) } ->
                safeFallback
            else -> value.take(220)
        }
    }

    private fun friendlyErrorMessage(error: Throwable?, fallback: String): String =
        friendlyBackendMessage(error?.message.orEmpty(), fallback)

    private fun showLogin(message: String = "") {
        firstRun?.dismiss(); firstRun=null; firstRunIdentity=""; restoredFirstRunSession=false
        shell()
        val wrap = column().apply { setPadding(dp(26), dp(44), dp(26), dp(24)) }
        wrap.addView(text("MANIFEST  /  STUDIO", 12f, red, true))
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
            setBackgroundColor(panel); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        var passwordVisible = false
        val passwordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = surface(panel, Color.rgb(75, 37, 40))
            addView(pass, LinearLayout.LayoutParams(0, dp(54), 1f))
            val eye = TextView(this@MainActivity).apply {
                text = "👀"; textSize = 20f; gravity = Gravity.CENTER
                setTextColor(white); setPadding(dp(12), 0, dp(14), 0)
                contentDescription = "Show password"
                isClickable = true; isFocusable = true
                setOnClickListener {
                    passwordVisible = !passwordVisible
                    val cursor = pass.selectionStart.coerceAtLeast(0)
                    pass.inputType = if (passwordVisible)
                        android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    pass.setSelection(cursor.coerceAtMost(pass.text.length))
                    text = if (passwordVisible) "🙈" else "👀"
                    contentDescription = if (passwordVisible) "Hide password" else "Show password"
                }
            }
            addView(eye, LinearLayout.LayoutParams(dp(52), -1))
        }
        wrap.addView(email, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(30) })
        wrap.addView(passwordRow, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(14) })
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
                } catch (ex: Exception) { runOnUiThread { status.setTextColor(red); status.text = friendlyErrorMessage(ex, "Unable to sign in.") } }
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
                runOnUiThread { showLogin(friendlyErrorMessage(e, "Studio access could not be verified.")) }
            }
        }
    }
    private fun card(title: String, value: String, note: String) {
        val c = column().apply {
            setPadding(dp(17), dp(15), dp(17), dp(15))
            background = surface(panel, Color.rgb(73, 42, 47))
            elevation = dp(2).toFloat()
        }
        c.addView(text(title.uppercase(), 10f, muted, true))
        c.addView(text(value, 27f, white, true).apply { setPadding(0, dp(7), 0, 0) })
        c.addView(text(note, 11f, muted))
        content.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }
    private fun surface(color: Int = panel, stroke: Int = Color.rgb(60, 60, 68)): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(17).toFloat()
            setColor(color)
            setStroke(dp(1), stroke)
        }

    private fun ensureStudioNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager.createNotificationChannel(android.app.NotificationChannel(
                "oaflix_studio_updates", "Studio updates", android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Creator, moderation and administrator notifications" })
        }
    }

    private fun showDashboard() {
        ensureStudioNotificationChannel()
        setupWalkthrough()
        val identity = "$role:$userId"
        if (firstRunIdentity != identity || firstRun == null) {
            firstRun?.dismiss()
            firstRunIdentity = identity
            val guideRole = when {
                isSuperAdmin -> "studio.admin"
                isCreator -> "studio.creator"
                else -> "studio.$role"
            }
            firstRun = FirstRunOnboarding(this, userId, guideRole,
                FirstRunOnboarding.isExistingRestoredInstall(this, restoredFirstRunSession)) {
                if (firstRun?.blocksApp == false && !isDestroyed && !isFinishing) showDashboard()
            }
        }
        firstRun?.synchronize(guidedSession?.current != null, true)
        if (firstRun?.blocksApp == true) return
        shell()
        isWideLayout = resources.configuration.screenWidthDp >= 600
        
        val workspace = column().apply { setBackgroundColor(bg) }
        val header = LinearLayout(this).apply {
            orientation = if (isWideLayout) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if (isWideLayout) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
            setPadding(if (isWideLayout) dp(22) else dp(12), if (isWideLayout) dp(16) else dp(9), if (isWideLayout) dp(22) else dp(12), if (isWideLayout) dp(13) else dp(8))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(25, 13, 17), Color.rgb(12, 10, 12)))
        }
        val headerTop = if (isWideLayout) header else LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerActions = if (isWideLayout) header else LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        brand.addView(OaflixBrandMark.wordmark(this, if (isWideLayout) 150 else 120, if (isWideLayout) 30 else 24), LinearLayout.LayoutParams(dp(if (isWideLayout) 150 else 120), dp(if (isWideLayout) 30 else 24)))
        val brandCaption = column().apply { setPadding(dp(8), 0, 0, 0) }
        brandCaption.addView(text("STUDIO  /  " + when { isSuperAdmin -> "ADMIN"; isModerator -> "MODERATION"; else -> "CREATOR" }, 7f, redSoft, true).apply { letterSpacing = .06f })
        brand.addView(brandCaption)
        if (useSidebar) {
            val menu = TextView(this).apply {
                text = "☰"; textSize = 27f; gravity = Gravity.CENTER
                setTextColor(white); typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                contentDescription = "Open navigation menu"
                setPadding(dp(10), dp(4), dp(14), dp(4))
                isClickable = true; isFocusable = true
                setOnClickListener { if (isWideLayout) toggleAdminDrawer(!sidebarExpanded) else toggleAdminDrawer(true) }
            }
            headerTop.addView(menu, LinearLayout.LayoutParams(dp(if (isWideLayout) 52 else 40), dp(44)))
        }
        headerTop.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val rolePill = TextView(this).apply {
            text = "●  " + role.replace('_',' ').uppercase()
            textSize = 9f; setTextColor(redSoft); gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8)); background = surface(panelRaised, Color.rgb(93, 38, 43))
            typeface = bodyFace
        }
        rolePill.visibility = if (isWideLayout) View.VISIBLE else View.GONE
        rolePill.isClickable = true
        rolePill.isFocusable = true
        rolePill.setOnClickListener { showProfileMenu(rolePill) }
        if (isWideLayout) headerTop.addView(rolePill)
        if (isWideLayout) {
            headerActions.addView(button("⌕  Search", { showGlobalSearchDialog() }), LinearLayout.LayoutParams(dp(142), dp(42)).apply { leftMargin = dp(10) })
        } else {
            headerActions.addView(button("⌕", { showGlobalSearchDialog() }), LinearLayout.LayoutParams(dp(36), dp(38)).apply { leftMargin = dp(3) })
            val profileButton = TextView(this).apply {
                text = "♙"; textSize = 18f; gravity = Gravity.CENTER
                setTextColor(white); background = surface(panelRaised, Color.rgb(60, 60, 68))
                isClickable = true; isFocusable = true
                setOnClickListener { showProfileMenu(this) }
            }
            headerActions.addView(profileButton, LinearLayout.LayoutParams(dp(36), dp(38)).apply { leftMargin = dp(3) })
        }
        refreshActionButton = button("↻", { refreshCurrentTab() }).apply {
            contentDescription = "Refresh current section"
            textSize = 21f
            setPadding(0, 0, 0, 0)
        }
        headerActions.addView(refreshActionButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(4) })
        val bellWrap = android.widget.FrameLayout(this).apply {
            isClickable = true; isFocusable = true
            contentDescription = "Open notifications"
            setOnClickListener { openTab("Notifications") }
        }
        val bell = TextView(this).apply {
            text = "🔔"; textSize = 23f; gravity = Gravity.CENTER
            setTextColor(white); contentDescription = "Notifications"
        }
        bellWrap.addView(bell, android.widget.FrameLayout.LayoutParams(dp(if (isWideLayout) 48 else 40), dp(if (isWideLayout) 48 else 40)))
        val bellBadge = TextView(this).apply {
            text = ""; textSize = 9f; gravity = Gravity.CENTER
            setTextColor(white); setPadding(dp(4), 0, dp(4), 0)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(red); setStroke(dp(1), bg) }
            visibility = View.GONE
        }
        notificationBellBadge = bellBadge
        bellWrap.addView(bellBadge, android.widget.FrameLayout.LayoutParams(dp(19), dp(19), Gravity.TOP or Gravity.END))
        headerActions.addView(bellWrap, LinearLayout.LayoutParams(dp(if (isWideLayout) 48 else 40), dp(if (isWideLayout) 48 else 40)).apply { leftMargin = dp(if (isWideLayout) 8 else 3) })
        if (isWideLayout) workspace.addView(header) else {
            header.addView(headerTop, LinearLayout.LayoutParams(-1, -2))
            header.addView(headerActions, LinearLayout.LayoutParams(-1, dp(44)))
            workspace.addView(header)
        }
        workspace.addView(View(this).apply { setBackgroundColor(Color.rgb(115, 31, 43)) }, LinearLayout.LayoutParams(-1, dp(1)))
        val guideBar=column().apply {
            setPadding(dp(12),dp(6),dp(12),dp(6));setBackgroundColor(Color.rgb(24,19,23))
            visibility=View.GONE
        }
        guideStrip=guideBar;guideStripSignature=""
        workspace.addView(guideBar,LinearLayout.LayoutParams(-1,-2))
        val scroller = ScrollView(this).apply { clipToPadding = false; isFillViewport = true }
        content = column().apply { setPadding(if (isWideLayout) dp(30) else dp(20), dp(24), if (isWideLayout) dp(30) else dp(20), dp(34)) }
        scroller.addView(content)
        val guideContainer=android.widget.FrameLayout(this)
        guideContainer.addView(scroller,android.widget.FrameLayout.LayoutParams(-1,-1))
        guideHost=guideContainer
        workspace.addView(guideContainer, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply {
            orientation = if (useSidebar) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (useSidebar) Gravity.TOP else Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(if (useSidebar) Color.rgb(17, 18, 22) else Color.rgb(43, 43, 47),
                    if (useSidebar) Color.rgb(10, 11, 14) else Color.rgb(35, 35, 39))).apply {
                cornerRadius = dp(if (useSidebar) 0 else 36).toFloat()
                if (!useSidebar) setStroke(dp(1), Color.rgb(64, 64, 70))
            }
            setPadding(dp(if (useSidebar) 8 else 10), dp(if (useSidebar) 14 else 7), dp(if (useSidebar) 8 else 10), dp(if (useSidebar) 14 else 7))
            elevation = dp(18).toFloat()
        }
        if (useSidebar && isWideLayout) {
            sidebarExpanded = true
            val desktopShell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(bg)
            }
            nav.visibility = View.VISIBLE
            nav.elevation = dp(12).toFloat()
            desktopShell.addView(nav, LinearLayout.LayoutParams(dp(264), -1))
            desktopShell.addView(workspace, LinearLayout.LayoutParams(0, -1, 1f))
            root.addView(desktopShell, android.widget.FrameLayout.LayoutParams(-1, -1))
        } else if (useSidebar) {
            root.addView(workspace, android.widget.FrameLayout.LayoutParams(-1, -1))
            sidebarExpanded = true
            nav.visibility = View.GONE
            val scrim = View(this).apply {
                setBackgroundColor(0x99000000.toInt())
                visibility = View.GONE
                isClickable = true
                setOnClickListener { toggleAdminDrawer(false) }
            }
            root.addView(scrim, android.widget.FrameLayout.LayoutParams(-1, -1))
            drawerScrim = scrim
            root.addView(nav, android.widget.FrameLayout.LayoutParams(dp(if (resources.configuration.screenWidthDp < 340) 260 else 292), -1, Gravity.START or Gravity.TOP))
            nav.elevation = dp(28).toFloat()
        } else {
            root.addView(workspace, android.widget.FrameLayout.LayoutParams(-1, -1))
            workspace.addView(nav, LinearLayout.LayoutParams(-1, dp(76)))
        }
        currentTab = restoreSubmissionTab?.takeIf {
            restoreSubmissionOwner == userId && (isCreator || isSuperAdmin) &&
                it in listOf("Upload Content", "Add Episode")
        } ?: "Overview"
        restoreSubmissionTab = null
        restoreSubmissionOwner = null
        if(guidedSession?.active==true && guidedSession?.complete!=true) guideRoute(guidedSession?.current)?.let { currentTab=it }
        renderTab(currentTab)
        buildNav()
        refreshTabCounters()
        refreshNotificationBell()
        if (currentTab == "Overview") loadOverview()
        startNotificationRefresh()
        com.google.firebase.messaging.FirebaseMessaging.getInstance().token.addOnSuccessListener { fcmToken ->
            Thread { runCatching { StudioPushSync.register(applicationContext, fcmToken) } }.start()
        }
        if (pendingPushTargetTab.isNotBlank() || pendingPushNotificationId.isNotBlank()) handlePendingPushNavigation()
    }

    private fun toggleAdminDrawer(show: Boolean) {
        if (isWideLayout && useSidebar) {
            sidebarExpanded = show
            nav.layoutParams = nav.layoutParams.apply { width = dp(if (show) 264 else 82) }
            nav.requestLayout()
            buildNav()
        } else {
            nav.visibility = if (show) View.VISIBLE else View.GONE
            drawerScrim?.visibility = if (show) View.VISIBLE else View.GONE
        }
    }

    private fun buildNav() {
        nav.removeAllViews()
        if (useSidebar) {
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(16)) }
            val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            brand.addView(OaflixBrandMark.image(this, if (sidebarExpanded) 42 else 36),
                LinearLayout.LayoutParams(dp(if (sidebarExpanded) 42 else 36), dp(if (sidebarExpanded) 42 else 36)))
            if (sidebarExpanded) {
                val caption = column().apply { setPadding(dp(7), 0, 0, 0) }
                caption.addView(text("MANIFEST", 16f, white, true))
                caption.addView(text("STUDIO", 8f, redSoft, true).apply { letterSpacing = .2f })
                brand.addView(caption)
            }
            top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
            val toggle = TextView(this).apply {
                text = "✕"; textSize = 21f; gravity = Gravity.CENTER; setTextColor(white)
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                background = GradientDrawable().apply { cornerRadius = dp(11).toFloat(); setColor(Color.rgb(48, 49, 56)); setStroke(dp(1), Color.rgb(83, 84, 94)) }
                isClickable = true; isFocusable = true; contentDescription = "Close navigation menu"
                setOnClickListener { toggleAdminDrawer(false) }
            }
            top.addView(toggle, LinearLayout.LayoutParams(dp(40), dp(40)))
            nav.addView(top, LinearLayout.LayoutParams(-1, -2))
            nav.addView(View(this).apply { setBackgroundColor(Color.rgb(86, 34, 41)) }, LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(14) })
        } else if (isWideLayout) {
            val brand = column().apply { setPadding(dp(12), dp(8), dp(8), dp(24)) }
            brand.addView(text("MANIFEST", 22f, white, true).apply { letterSpacing = .1f })
            brand.addView(text("STUDIO", 9f, redSoft, true).apply { letterSpacing = .28f })
            nav.addView(brand, LinearLayout.LayoutParams(-1, -2))
            nav.addView(View(this).apply { setBackgroundColor(Color.rgb(86, 34, 41)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(14) })
        }
        // Keep the brand/header fixed while the complete role-specific menu scrolls independently.
        val menuItems = column()
        if (useSidebar) {
            val menuScroll = ScrollView(this).apply {
                isFillViewport = false
                clipToPadding = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                isVerticalScrollBarEnabled = true
                setPadding(0, 0, 0, dp(12))
                descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                addView(menuItems, ViewGroup.LayoutParams(-1, -2))
            }
            nav.addView(menuScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        } else {
            nav.addView(menuItems, LinearLayout.LayoutParams(-1, -1))
        }
        // Keep Sign out pinned at the bottom of the sidebar, separate from the scrolling navigation.
        if (useSidebar) {
            nav.addView(View(this).apply { setBackgroundColor(Color.rgb(63, 38, 43)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                })
            val signOutTile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(7), dp(7), dp(8), dp(7))
                background = GradientDrawable().apply {
                    cornerRadius = dp(15).toFloat()
                    setColor(Color.rgb(48, 19, 25))
                    setStroke(dp(1), Color.rgb(119, 48, 59))
                }
                isClickable = true
                isFocusable = true
                contentDescription = "Sign out of Manifest Studio"
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Sign out?")
                        .setMessage("Are you sure you want to sign out of Manifest Studio?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Sign out") { _, _ -> signOutStudio() }
                        .show()
                }
            }
            val signOutIcon = TextView(this).apply {
                text = "⇥"
                textSize = 23f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(255, 164, 164))
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                includeFontPadding = false
            }
            signOutTile.addView(signOutIcon, LinearLayout.LayoutParams(dp(42), dp(42)))
            if (sidebarExpanded) {
                signOutTile.addView(TextView(this).apply {
                    text = "Sign out"
                    textSize = 11.5f
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    setTextColor(Color.rgb(255, 190, 190))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    includeFontPadding = false
                    setPadding(dp(11), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            nav.addView(signOutTile, LinearLayout.LayoutParams(-1, dp(54)).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
                topMargin = dp(2)
            })
        }
        val items = when {
            isSuperAdmin -> listOf(
                Triple("Overview", "⌂", "Overview"),
                Triple("Review Queue", "✓", "Reviews"),
                Triple("Content Library", "▣", "Library"),
                Triple("Approved Titles", "◉", "Approved"),
                Triple("Creators", "♙", "Creators"),
                Triple("Creator Access", "🔑", "Creator Access"),
                Triple("Applications", "✦", "Applications"),
                Triple("Feedback", "✉", "Feedback"),
                Triple("Platform Analytics", "▥", "Analytics"),
                Triple("Database Management", "◉", "Database Management"),
                Triple("Genres", "≡", "Genres"),
                Triple("Audit Logs", "▤", "Audit Logs"),
                Triple("Brand Intro", "▶", "Brand Intro"),
                Triple("Shorts · Upload / Generate", "✂", "Shorts Editor"),
                Triple("Trailer AI", "▶", "Trailer AI"),
                Triple("My Profile", "♙", "Profile"),
                Triple("Settings", "⚙", "Settings"),
                Triple("Manifest Ai", "◈", "Analyst"),
                Triple("App Updates", "↻", "Update")
            )
            isModerator -> listOf(
                Triple("Overview", "⌂", "Overview"),
                Triple("Assigned Reviews", "✓", "Reviews"),
                Triple("Notifications", "✉", "Notifications"),
                Triple("My Profile", "♙", "Profile"),
                Triple("Settings", "⚙", "Settings"),
                Triple("Manifest Ai", "◈", "Analyst"),
                Triple("App Updates", "↻", "Update")
            )
            else -> listOf(
                Triple("Overview", "⌂", "Overview"),
                Triple("My Content", "▣", "Library"),
                Triple("Upload Movie", "＋", "Upload Content"),
                Triple("Shorts · Upload / Generate", "✂", "Shorts Editor"),
                Triple("Trailer AI", "▶", "Trailer AI"),
                Triple("My Series", "▤", "Series"),
                Triple("Add Episode to This Series", "＋", "Add Episode"),
                Triple("My Submissions", "▤", "My Submissions"),
                Triple("Analytics", "▥", "My Studio"),
                Triple("Notifications", "✉", "Notifications"),
                Triple("My Profile", "♙", "Profile"),
                Triple("Settings", "⚙", "Settings"),
                Triple("Manifest Ai", "◈", "Analyst"),
                Triple("App Updates", "↻", "Update")
            )
        }
        items.forEachIndexed { index, (item, symbol, destination) ->
            if (isWideLayout && sidebarExpanded) {
                val groupTitle = when {
                    isSuperAdmin -> when (index) {
                        1 -> "CONTENT MANAGEMENT"
                        4 -> "PEOPLE & COMMUNITY"
                        7 -> "ANALYTICS"
                        8 -> "PLATFORM CONTROL"
                        12 -> "ACCOUNT"
                        else -> null
                    }
                    isModerator -> when (index) {
                        1 -> "MODERATION"
                        3 -> "ACCOUNT"
                        else -> null
                    }
                    else -> when (index) {
                        1 -> "MY WORKSPACE"
                        5 -> "PERFORMANCE"
                        6 -> "ACCOUNT"
                        else -> null
                    }
                }
                if (groupTitle != null) menuItems.addView(text(groupTitle, 8f, muted, true).apply {
                    letterSpacing = .12f
                    setPadding(dp(9), dp(11), 0, dp(5))
                }, LinearLayout.LayoutParams(-1, -2))
            }
            val selected = if (currentTab in setOf("Account Profile", "My Studio")) destination == "Profile" else currentTab == destination
            val tile = LinearLayout(this).apply {
                orientation = if (useSidebar) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                gravity = if (useSidebar) Gravity.CENTER_VERTICAL else Gravity.CENTER
                setPadding(if (useSidebar) dp(7) else dp(4), if (useSidebar) dp(7) else dp(7), if (useSidebar) dp(8) else dp(4), if (useSidebar) dp(7) else dp(7))
                background = if (selected) GradientDrawable().apply {
                    cornerRadius = dp(if (useSidebar) 15 else 34).toFloat()
                    setColor(if (useSidebar) Color.rgb(57, 22, 29) else Color.rgb(63, 63, 68))
                    setStroke(dp(1), if (useSidebar) Color.rgb(135, 42, 54) else Color.rgb(85, 85, 91))
                } else GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = dp(28).toFloat() }
                isClickable = true; isFocusable = true
                setOnClickListener { openTab(destination) }
            }
            val icon = TextView(this).apply {
                text = symbol; textSize = if (useSidebar) 23f else 25f; gravity = Gravity.CENTER
                setTextColor(if (selected) white else Color.rgb(205, 205, 212))
                typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
                includeFontPadding = false
            }
            val label = TextView(this).apply {
                text = item; textSize = if (useSidebar) 11.5f else 9.5f
                gravity = if (useSidebar) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
                visibility = if (useSidebar && !sidebarExpanded) View.GONE else View.VISIBLE
                setTextColor(if (selected) white else muted)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                includeFontPadding = false
                setPadding(if (useSidebar) dp(11) else 0, if (useSidebar) 0 else dp(4), 0, 0)
            }
            tile.addView(icon, LinearLayout.LayoutParams(dp(42), if (useSidebar) dp(42) else dp(29)))
            tile.addView(label, if (useSidebar) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-2, -2))
            val badge = TextView(this).apply {
                text = tabCountValues[destination]?.let { if (it > 99) "99+" else it.toString() } ?: ""
                textSize = 9f; gravity = Gravity.CENTER; setTextColor(white)
                setPadding(dp(6), dp(3), dp(6), dp(3))
                background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(red) }
                visibility = if ((tabCountValues[destination] ?: 0) > 0) View.VISIBLE else View.GONE
            }
            tabCountBadges[destination] = badge
            tile.addView(badge, LinearLayout.LayoutParams(-2, -2).apply {
                if (useSidebar) leftMargin = dp(6) else topMargin = dp(1)
            })
            menuItems.addView(tile, if (useSidebar) {
                LinearLayout.LayoutParams(-1, dp(if (sidebarExpanded) 47 else 50)).apply { bottomMargin = dp(5) }
            } else {
                LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
            })
        }
    }

    private fun sectionLabel(value: String) {
        content.addView(text(value.uppercase(), 9f, redSoft, true).apply {
            letterSpacing = .18f; setPadding(0, dp(20), 0, dp(10))
        })
    }

    private fun heroPanel(kicker: String, title: String, copy: String, action: String, destination: String) {
        val box = column().apply {
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(64, 13, 22), Color.rgb(35, 18, 24), Color.rgb(23, 23, 30))).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.rgb(111, 43, 53))
            }
        }
        box.addView(text(kicker.uppercase(), 9f, Color.rgb(255, 164, 164), true).apply { letterSpacing = .18f })
        box.addView(text(title, 27f, white, true).apply { setPadding(0, dp(11), 0, dp(6)) })
        box.addView(text(copy, 12f, Color.rgb(220, 194, 194)).apply { setPadding(0, 0, 0, dp(16)) })
        box.addView(button(action, { openTab(destination) }, true).apply {
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(red) }
            gravity = Gravity.CENTER; setPadding(dp(16), dp(13), dp(16), dp(13))
        }, LinearLayout.LayoutParams(-1, dp(48)))
        content.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun metricCard(title: String, value: String, note: String): LinearLayout {
        val c = column().apply {
            setPadding(dp(17), dp(16), dp(17), dp(16))
            background = surface(panel, Color.rgb(52, 55, 64))
            elevation = dp(2).toFloat()
        }
        c.addView(text(title.uppercase(), 8.5f, muted, true).apply { letterSpacing = .08f })
        val number = text(value, 25f, white, true).apply { setPadding(0, dp(8), 0, dp(2)) }
        metricValueViews[title] = number
        c.addView(number)
        c.addView(text(note, 10f, muted))
        return c
    }

    private fun metricRow(a: Triple<String,String,String>, b: Triple<String,String,String>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(metricCard(a.first, a.second, a.third), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
        row.addView(metricCard(b.first, b.second, b.third), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
        content.addView(row, LinearLayout.LayoutParams(-1, -2))
    }



    private fun showProfileMenu(anchor: View) {
        val menu = android.widget.PopupMenu(this, anchor)
        menu.menu.add("My profile").setOnMenuItemClickListener { openTab("Profile"); true }
        menu.menu.add("Settings").setOnMenuItemClickListener { openTab("Settings"); true }
        menu.menu.add("App updates").setOnMenuItemClickListener { openTab("Update"); true }
        menu.menu.add("Sign out").setOnMenuItemClickListener { signOutStudio(); true }
        menu.show()
    }

    private fun showGlobalSearchDialog() {
        val wrap = column().apply { setPadding(dp(8), dp(8), dp(8), dp(4)) }
        val query = EditText(this).apply {
            hint = if (isCreator) "Search my titles…" else "Search titles and submissions…"
            setTextColor(white); setHintTextColor(muted); setSingleLine(true)
            setPadding(dp(13), dp(12), dp(13), dp(12)); background = surface(panelRaised)
        }
        val status = text("Search the content you are authorized to access.", 10f, muted)
        val results = column()
        wrap.addView(query, LinearLayout.LayoutParams(-1, dp(50)))
        wrap.addView(status)
        wrap.addView(results)
        val dialog = AlertDialog.Builder(this).setTitle("Manifest Studio search")
            .setView(wrap).setNegativeButton("CLOSE", null).create()
        val searchButton = button("SEARCH", {
            val term = query.text.toString().trim()
            if (term.length < 2) { status.text = "Enter at least two characters."; return@button }
            status.text = "Searching secure Studio records…"
            results.removeAllViews()
            thread {
                try {
                    val encoded = java.net.URLEncoder.encode(term, "UTF-8").replace("+", "%20")
                    val (code, raw) = if (isCreator) {
                        request("/rest/v1/movie_submissions?select=id,title,content_type,status&publisher_id=eq.$userId&title=ilike.*$encoded*&order=created_at.desc&limit=15")
                    } else if (isModerator) {
                        val (assignmentCode, assignmentRaw) = request("/rest/v1/studio_submission_assignments?select=submission_id&moderator_id=eq.$userId&limit=500")
                        if (assignmentCode !in 200..299) throw Exception("Your assigned records could not be searched.")
                        val assignments = JSONArray(assignmentRaw)
                        val assignedIds = (0 until assignments.length()).mapNotNull { assignments.optJSONObject(it)?.optString("submission_id")?.takeIf { id -> id.isNotBlank() && id != "null" } }
                        if (assignedIds.isEmpty()) 200 to "[]" else {
                            val idFilter = assignedIds.joinToString(",")
                            request("/rest/v1/movie_submissions?select=id,title,content_type,status&id=in.($idFilter)&title=ilike.*$encoded*&order=created_at.desc&limit=15")
                        }
                    } else {
                        request("/rest/v1/movies?select=id,title,content_type,is_published&title=ilike.*$encoded*&order=updated_at.desc&limit=15")
                    }
                    if (code !in 200..299) throw Exception("Search could not be completed.")
                    val rows = JSONArray(raw)
                    runOnUiThread {
                        results.removeAllViews()
                        status.text = if (rows.length() == 0) "No matching content found." else "${rows.length()} result(s)"
                        for (i in 0 until rows.length()) {
                            val row = rows.getJSONObject(i)
                            val item = button(row.optString("title", "Untitled") + "  ·  " +
                                row.optString("content_type", "content").replace('_',' ') + "  ›", {
                                    dialog.dismiss()
                                    openTab(if (isCreator) "Library" else if (isModerator) "Reviews" else "Library")
                                })
                            results.addView(item, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(5) })
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { status.text = friendlyErrorMessage(e, "Search failed. Try again.") }
                }
            }
        }, true)
        wrap.addView(searchButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(9) })
        dialog.show()
    }

    /**
     * Cinematic dashboard layout matching the supplied Manifest Studio reference.
     * Existing loaders remain the source of truth for every displayed metric and list.
     */
    private fun referencePanel(title: String, subtitle: String = ""): LinearLayout {
        val panelView = column().apply {
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = surface(Color.rgb(18, 18, 22), Color.rgb(48, 48, 55))
            elevation = dp(2).toFloat()
        }
        panelView.addView(text(title, 15f, white, true))
        if (subtitle.isNotBlank()) panelView.addView(text(subtitle, 10f, muted))
        return panelView
    }

    private fun referenceMetricGrid(items: List<Triple<String, String, String>>) {
        items.chunked(if (isWideLayout && resources.configuration.screenWidthDp >= 1000) 4 else 2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { index, item ->
                val tile = column().apply {
                    setPadding(dp(14), dp(13), dp(12), dp(13))
                    background = surface(Color.rgb(22, 22, 27), Color.rgb(49, 49, 57))
                    elevation = dp(2).toFloat()
                }
                tile.addView(text(item.first.uppercase(), 8.5f, muted, true).apply { letterSpacing = .05f })
                val valueView = text(item.second, 25f, white, true).apply { setPadding(0, dp(7), 0, dp(1)) }
                metricValueViews[item.first] = valueView
                tile.addView(valueView)
                tile.addView(text(item.third, 9.5f, muted))
                row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (index > 0) leftMargin = dp(5)
                    if (index < pair.lastIndex) rightMargin = dp(5)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
        }
    }

    private fun referenceQuickAction(label: String, symbol: String, destination: String, parent: LinearLayout = content) {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.rgb(177, 18, 28))
                setStroke(dp(1), Color.rgb(216, 42, 51))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { openTab(destination) }
        }
        tile.addView(text(symbol, 19f, white, true), LinearLayout.LayoutParams(dp(34), -2))
        tile.addView(text(label, 12f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        tile.addView(text("›", 22f, white, true))
        parent.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
    }


    private fun applyDashboardRange(days: Int) {
        dashboardRangeDays = days
        dashboardRangeStart = null
        dashboardRangeEnd = null
        renderTab("Overview")
        buildNav()
    }

    private fun showCustomDashboardRange() {
        val today = java.time.LocalDate.now()
        val startSeed = dashboardRangeStart ?: today.minusDays(29)
        val startCalendar = Calendar.getInstance().apply {
            set(startSeed.year, startSeed.monthValue - 1, startSeed.dayOfMonth)
        }
        DatePickerDialog(this, { _, sy, sm, sd ->
            val start = java.time.LocalDate.of(sy, sm + 1, sd)
            val endSeed = dashboardRangeEnd ?: today
            val endCalendar = Calendar.getInstance().apply {
                set(endSeed.year, endSeed.monthValue - 1, endSeed.dayOfMonth)
            }
            DatePickerDialog(this, { _, ey, em, ed ->
                val end = java.time.LocalDate.of(ey, em + 1, ed)
                if (end.isBefore(start)) {
                    Toast.makeText(this, "End date must be on or after the start date.", Toast.LENGTH_LONG).show()
                    return@DatePickerDialog
                }
                dashboardRangeStart = start
                dashboardRangeEnd = end
                dashboardRangeDays = (java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt() + 1).coerceAtLeast(1)
                renderTab("Overview")
                buildNav()
            }, endCalendar.get(Calendar.YEAR), endCalendar.get(Calendar.MONTH), endCalendar.get(Calendar.DAY_OF_MONTH)).apply {
                datePicker.minDate = start.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                datePicker.maxDate = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            }.show()
        }, startCalendar.get(Calendar.YEAR), startCalendar.get(Calendar.MONTH), startCalendar.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.show()
    }

    private fun addDashboardRangeFilters(parent: LinearLayout = content) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        listOf(7, 30, 90).forEach { days ->
            val active = dashboardRangeStart == null && dashboardRangeDays == days
            val label = when (days) { 7 -> "7D"; 30 -> "30D"; else -> "90D" }
            val chip = button(label, { applyDashboardRange(days) }, active)
            row.addView(chip, LinearLayout.LayoutParams(0, dp(39), 1f).apply { rightMargin = dp(5) })
        }
        val custom = button("CUSTOM", { showCustomDashboardRange() }, dashboardRangeStart != null)
        row.addView(custom, LinearLayout.LayoutParams(0, dp(39), 1.25f))
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
    }

    private fun referenceLineChart(values: List<Int>, labels: List<String>): View {
        return object : View(this) {
            private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(54, 54, 62)
                strokeWidth = dp(1).toFloat()
            }
            private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = red
                style = Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 110, 116) }
            private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = muted
                textSize = dp(9).toFloat()
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (values.isEmpty()) return
                val left = dp(28).toFloat()
                val right = (width - dp(8)).toFloat()
                val top = dp(10).toFloat()
                val bottom = (height - dp(25)).toFloat()
                val plotHeight = (bottom - top).coerceAtLeast(dp(20).toFloat())
                val plotWidth = (right - left).coerceAtLeast(dp(20).toFloat())
                for (grid in 0..3) {
                    val y = top + plotHeight * grid / 3f
                    canvas.drawLine(left, y, right, y, gridPaint)
                }
                val maximum = (values.maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
                val points = values.mapIndexed { index, value ->
                    val x = if (values.size == 1) left else left + plotWidth * index / (values.size - 1).toFloat()
                    val y = bottom - (value / maximum) * plotHeight
                    x to y
                }
                val line = Path().apply {
                    points.forEachIndexed { index, point ->
                        if (index == 0) moveTo(point.first, point.second) else lineTo(point.first, point.second)
                    }
                }
                val fill = Path().apply {
                    moveTo(points.first().first, bottom)
                    points.forEach { lineTo(it.first, it.second) }
                    lineTo(points.last().first, bottom)
                    close()
                }
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(left, top, left, bottom,
                        intArrayOf(Color.argb(105, 215, 25, 32), Color.argb(5, 215, 25, 32)),
                        null, Shader.TileMode.CLAMP)
                }
                canvas.drawPath(fill, fillPaint)
                canvas.drawPath(line, linePaint)
                points.forEach { canvas.drawCircle(it.first, it.second, dp(3).toFloat(), dotPaint) }
                labels.forEachIndexed { index, label ->
                    val x = if (labels.size == 1) left else left + plotWidth * index / (labels.size - 1).toFloat()
                    val textWidth = labelPaint.measureText(label)
                    canvas.drawText(label, (x - textWidth / 2).coerceIn(left, right - textWidth), height - dp(5).toFloat(), labelPaint)
                }
            }
        }
    }

    private fun loadAdminReferenceMetrics() {
        val loading = listOf("Total viewers", "Active creators", "Movies & series", "Total plays")
        loading.forEach { metricValueViews[it]?.text = "…" }
        thread {
            try {
                fun exactCount(path: String): Int {
                    val connection = (URL(base + path).openConnection() as HttpURLConnection)
                    connection.connectTimeout = 15000
                    connection.readTimeout = 20000
                    connection.setRequestProperty("apikey", key)
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("Prefer", "count=exact")
                    connection.setRequestProperty("Range", "0-0")
                    val code = connection.responseCode
                    val range = connection.getHeaderField("Content-Range").orEmpty()
                    val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    connection.disconnect()
                    if (code !in 200..299) throw Exception("Dashboard count unavailable.")
                    return range.substringAfter('/').toIntOrNull() ?: JSONArray(raw).length()
                }
                val viewers = linkedSetOf<String>()
                val rangeToday = java.time.LocalDate.now()
                val rangeStart = dashboardRangeStart ?: rangeToday.minusDays((dashboardRangeDays - 1).toLong())
                val rangeEnd = dashboardRangeEnd ?: rangeToday
                var totalPlays = 0
                var observed = 0
                var exactTotal = false
                var offset = 0
                val pageSize = 1000
                var pageCount: Int
                do {
                    val viewerPath = "/rest/v1/movie_views?select=user_id&created_at=gte.$rangeStart" +
                        "T00:00:00&created_at=lte.$rangeEnd" + "T23:59:59&order=created_at.desc"
                    val connection = (URL(base + viewerPath).openConnection() as HttpURLConnection)
                    connection.connectTimeout = 15000
                    connection.readTimeout = 20000
                    connection.setRequestProperty("apikey", key)
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("Prefer", "count=exact")
                    connection.setRequestProperty("Range", "$offset-${offset + pageSize - 1}")
                    val code = connection.responseCode
                    val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() }.orEmpty()
                    if (code !in 200..299) throw Exception("Viewer totals unavailable.")
                    val range = connection.getHeaderField("Content-Range").orEmpty()
                    val total = range.substringAfter('/').toIntOrNull()
                    if (offset == 0 && total != null) {
                        totalPlays = total
                        exactTotal = true
                    }
                    val page = JSONArray(raw)
                    observed += page.length()
                    for (i in 0 until page.length()) {
                        val id = page.optJSONObject(i)?.optString("user_id").orEmpty()
                        if (id.isNotBlank() && id != "null") viewers.add(id)
                    }
                    connection.disconnect()
                    pageCount = page.length()
                    offset += pageCount
                } while (pageCount == pageSize && (!exactTotal || offset < totalPlays))
                if (!exactTotal) totalPlays = observed
                val creators = exactCount("/rest/v1/studio_memberships?select=id&role=eq.creator&status=eq.active")
                val titles = exactCount("/rest/v1/movies?select=id&is_published=eq.true&content_type=in.(movie,series)")
                runOnUiThread {
                    if (currentTab == "Overview") {
                        metricValueViews["Total viewers"]?.text = viewers.size.toString()
                        metricValueViews["Active creators"]?.text = creators.toString()
                        metricValueViews["Movies & series"]?.text = titles.toString()
                        metricValueViews["Total plays"]?.text = totalPlays.toString()
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (currentTab == "Overview") loading.forEach { metricValueViews[it]?.text = "—" }
                }
            }
        }
    }

    private fun referenceDonutChart(values: List<Pair<String, Int>>): View {
        return object : View(this) {
            private val colors = listOf(
                Color.rgb(34, 197, 112), Color.rgb(244, 153, 50),
                Color.rgb(235, 75, 78), Color.rgb(180, 60, 65), Color.rgb(112, 112, 124)
            )
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(15).toFloat(); strokeCap = Paint.Cap.BUTT }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val total = values.sumOf { it.second }.coerceAtLeast(1)
                val diameter = minOf(width, height).toFloat() - dp(24)
                val left = (width - diameter) / 2f
                val top = (height - diameter) / 2f
                val bounds = android.graphics.RectF(left, top, left + diameter, top + diameter)
                paint.color = Color.rgb(43, 43, 49)
                canvas.drawArc(bounds, 0f, 360f, false, paint)
                var angle = -90f
                values.forEachIndexed { index, entry ->
                    if (entry.second > 0) {
                        val sweep = 360f * entry.second / total
                        paint.color = colors[index % colors.size]
                        canvas.drawArc(bounds, angle, sweep, false, paint)
                        angle += sweep
                    }
                }
            }
        }
    }

    private fun loadCreatorReferenceMetrics(statusHost: LinearLayout, performanceHost: LinearLayout) {
        thread {
            try {
                val analyticsResult = request("/rest/v1/rpc/studio_creator_analytics", "POST", JSONObject())
                val submissionResult = request("/rest/v1/movie_submissions?select=id,status&publisher_id=eq.$userId&limit=500")
                if (analyticsResult.first !in 200..299 || submissionResult.first !in 200..299) {
                    throw Exception("Creator metrics unavailable")
                }
                val analytics = JSONObject(analyticsResult.second)
                val rows = JSONArray(submissionResult.second)
                var approved = 0
                var pending = 0
                var changes = 0
                var rejected = 0
                var drafts = 0
                val ownSubmissionIds = linkedSetOf<String>()
                for (i in 0 until rows.length()) {
                    val submission = rows.optJSONObject(i) ?: continue
                    val submissionId = submission.optString("id")
                    if (submissionId.isNotBlank() && submissionId != "null") ownSubmissionIds.add(submissionId)
                    when (submission.optString("status")) {
                        "approved" -> approved++
                        "pending", "reviewing" -> pending++
                        "changes_requested" -> changes++
                        "rejected" -> rejected++
                        else -> drafts++
                    }
                }
                var published = 0
                val movieIds = mutableListOf<String>()
                if (ownSubmissionIds.isNotEmpty()) {
                    val idFilter = ownSubmissionIds.joinToString(",")
                    val publishedResult = request("/rest/v1/movies?select=id&is_published=eq.true&submission_id=in.($idFilter)&limit=1000")
                    if (publishedResult.first !in 200..299) throw Exception("Published title count unavailable")
                    val publishedRows = JSONArray(publishedResult.second)
                    published = publishedRows.length()
                    for (i in 0 until publishedRows.length()) {
                        publishedRows.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }?.let { movieIds.add(it) }
                    }
                }
                val chartCounts = IntArray(4)
                if (movieIds.isNotEmpty()) {
                    val since = java.time.LocalDate.now().minusDays(29).toString() + "T00:00:00"
                    val ids = movieIds.joinToString(",")
                    val viewsResult = request("/rest/v1/movie_views?select=created_at&movie_id=in.($ids)&created_at=gte.$since&order=created_at.asc&limit=10000")
                    if (viewsResult.first !in 200..299) throw Exception("Creator view history unavailable")
                    val viewRows = JSONArray(viewsResult.second)
                    val today = java.time.LocalDate.now()
                    for (i in 0 until viewRows.length()) {
                        val date = viewRows.optJSONObject(i)?.optString("created_at").orEmpty().take(10)
                        val parsed = runCatching { java.time.LocalDate.parse(date) }.getOrNull() ?: continue
                        val daysAgo = java.time.temporal.ChronoUnit.DAYS.between(parsed, today).toInt()
                        val bucket = (29 - daysAgo).coerceIn(0, 29) / 7
                        chartCounts[bucket.coerceIn(0, 3)]++
                    }
                }
                val views = analytics.optLong("views", 0L)
                val plays = analytics.optLong("plays", 0L)
                val likes = analytics.optLong("likes", 0L)
                runOnUiThread {
                    if (currentTab != "Overview") return@runOnUiThread
                    metricValueViews["Published titles"]?.text = published.toString()
                    metricValueViews["Total views"]?.text = views.toString()
                    metricValueViews["Total plays"]?.text = plays.toString()
                    metricValueViews["Likes"]?.text = likes.toString()

                    statusHost.removeAllViews()
                    val values = listOf(
                        "Approved" to approved, "Under review" to pending,
                        "Changes requested" to changes, "Rejected" to rejected, "Drafts" to drafts
                    )
                    val statusRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    statusRow.addView(referenceDonutChart(values), LinearLayout.LayoutParams(dp(126), dp(126)).apply { rightMargin = dp(12) })
                    val legend = column()
                    val legendColors = listOf(Color.rgb(34,197,112), Color.rgb(244,153,50), Color.rgb(235,75,78), Color.rgb(180,60,65), Color.rgb(112,112,124))
                    values.forEachIndexed { index, (label, count) ->
                        val item = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        item.addView(View(this).apply { background = GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setColor(legendColors[index]) } },
                            LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(6) })
                        item.addView(text(label, 9f, muted), LinearLayout.LayoutParams(0, -2, 1f))
                        item.addView(text(count.toString(), 10f, white, true))
                        legend.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
                    }
                    statusRow.addView(legend, LinearLayout.LayoutParams(0, -2, 1f))
                    statusHost.addView(statusRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

                    performanceHost.removeAllViews()
                    performanceHost.addView(text("Views over the last 30 days", 10f, muted).apply { setPadding(0, dp(3), 0, dp(7)) })
                    if (movieIds.isEmpty() || chartCounts.sum() == 0) {
                        performanceHost.addView(text("No recorded views in this period yet.", 11f, muted).apply { setPadding(0, dp(18), 0, dp(18)) })
                    } else {
                        performanceHost.addView(referenceLineChart(chartCounts.toList(), listOf("WEEK 1", "WEEK 2", "WEEK 3", "WEEK 4")),
                            LinearLayout.LayoutParams(-1, dp(150)))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (currentTab == "Overview") {
                        statusHost.addView(text("Submission status is temporarily unavailable.", 11f, muted))
                        performanceHost.addView(text("Creator performance is temporarily unavailable.", 11f, muted))
                    }
                }
            }
        }
    }

    private fun loadAuditLogs() {
        val loading = text("Loading administrative audit history…", 12f, muted)
        content.addView(loading)
        thread {
            try {
                val (code, raw) = request("/rest/v1/studio_audit_logs?select=id,actor_id,action,entity_type,entity_id,metadata,created_at&order=created_at.desc&limit=100")
                if (code !in 200..299) throw Exception("Audit history could not be loaded.")
                val rows = JSONArray(raw)
                runOnUiThread {
                    content.removeView(loading)
                    if (rows.length() == 0) content.addView(text("No audit events have been recorded yet.", 12f, muted))
                    for (i in 0 until rows.length()) {
                        val row = rows.optJSONObject(i) ?: continue
                        val tile = column().apply {
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            background = surface(panel, Color.rgb(58, 58, 65))
                        }
                        tile.addView(text(row.optString("action", "Platform action").replace('_', ' ').uppercase(), 10f, redSoft, true))
                        tile.addView(text(row.optString("entity_type", "platform").replace('_', ' ') + " · " +
                            row.optString("entity_id", "—"), 11f, white, true))
                        tile.addView(text("Actor: " + row.optString("actor_id", "system").take(8) +
                            "  ·  " + row.optString("created_at", "").replace("T", " ").take(16), 9f, muted))
                        val metadata = row.optJSONObject("metadata")
                        if (metadata != null && metadata.length() > 0) tile.addView(text(metadata.toString(), 9f, muted).apply { maxLines = 2 })
                        content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { content.removeView(loading); content.addView(text(friendlyErrorMessage(e, "Audit history unavailable."), 12f, red)) }
            }
        }
    }

    private fun loadReferenceRecentActivity(parent: LinearLayout = content) {
        val panelView = referencePanel("RECENT ACTIVITY", "Latest updates from your Studio inbox")
        panelView.addView(text("Loading recent activity…", 10f, muted))
        parent.addView(panelView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        thread {
            try {
                val activity = mutableListOf<Triple<String, String, String>>()
                val notificationResult = request("/rest/v1/studio_notifications?select=title,body,created_at,target_tab&user_id=eq.$userId&order=created_at.desc&limit=8")
                if (notificationResult.first !in 200..299) throw Exception("Notifications unavailable")
                val notifications = JSONArray(notificationResult.second)
                for (i in 0 until notifications.length()) {
                    val item = notifications.optJSONObject(i) ?: continue
                    activity.add(Triple(
                        item.optString("created_at"),
                        item.optString("title", "Studio update"),
                        item.optString("body", "") + "|target:" + item.optString("target_tab", "Notifications")
                    ))
                }
                if (isSuperAdmin) {
                    val submissions = request("/rest/v1/movie_submissions?select=title,status,created_at&order=created_at.desc&limit=8")
                    val applications = request("/rest/v1/creator_applications?select=applicant_name,status,created_at&order=created_at.desc&limit=8")
                    if (submissions.first !in 200..299 || applications.first !in 200..299) throw Exception("Platform activity unavailable")
                    val submissionRows = JSONArray(submissions.second)
                    for (i in 0 until submissionRows.length()) {
                        val item = submissionRows.optJSONObject(i) ?: continue
                        activity.add(Triple(item.optString("created_at"), "Submission · " + item.optString("title", "Untitled"),
                            "Status: " + item.optString("status", "unknown") + "|target:Reviews"))
                    }
                    val applicationRows = JSONArray(applications.second)
                    for (i in 0 until applicationRows.length()) {
                        val item = applicationRows.optJSONObject(i) ?: continue
                        activity.add(Triple(item.optString("created_at"), "Creator application · " + item.optString("applicant_name", "Applicant"),
                            "Status: " + item.optString("status", "pending") + "|target:Applications"))
                    }
                }
                val latest = activity.sortedByDescending { it.first }.take(6)
                runOnUiThread {
                    if (currentTab != "Overview") return@runOnUiThread
                    panelView.removeAllViews()
                    panelView.addView(text("RECENT ACTIVITY", 9f, redSoft, true))
                    if (latest.isEmpty()) panelView.addView(text("No recent activity yet.", 11f, muted))
                    for (item in latest) {
                        val bodyParts = item.third.split("|target:")
                        val target = bodyParts.getOrNull(1).orEmpty()
                        val line = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(0, dp(8), 0, dp(8))
                            isClickable = true
                            setOnClickListener { openTab(if (target.isBlank() || target == "null") "Notifications" else target) }
                        }
                        line.addView(text(item.second, 11f, white, true))
                        line.addView(text(bodyParts.firstOrNull().orEmpty(), 10f, muted))
                        panelView.addView(line)
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { if (currentTab == "Overview") { panelView.removeAllViews(); panelView.addView(text("Recent activity could not be loaded.", 11f, muted)) } }
            }
        }
    }

    private fun databaseManagement(parent: LinearLayout, detail: Boolean) {
        if (!isSuperAdmin) return
        val owner = userId
        val card = column().apply {
            setPadding(dp(16),dp(14),dp(16),dp(14))
            background = surface(panel, Color.rgb(66,58,62))
        }
        parent.addView(card, LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8); bottomMargin=dp(12) })
        card.addView(text("Database storage",19f,white,true))
        card.addView(text("Checking live database usage…",12f,muted))
        fun load(action: String = "overview", payload: JSONObject = JSONObject(), userRefresh: Boolean = false) {
            if (!isSuperAdmin || userId != owner) return
            if (action != "overview") {
                card.removeAllViews()
                card.addView(text("Saving database management changes…",13f,muted))
            }
            thread {
                val result = runCatching {
                    check(isSuperAdmin && userId == owner)
                    val (status,raw) = request("/rest/v1/rpc/studio_database_management","POST",
                        JSONObject().put("p_action",action).put("p_payload",payload))
                    check(status in 200..299) { "Database service request failed ($status)." }
                    JSONObject(raw)
                }
                runOnUiThread {
                    if (!isSuperAdmin || userId != owner || !card.isAttachedToWindow) return@runOnUiThread
                    card.removeAllViews()
                    card.addView(text("Database storage",19f,white,true))
                    result.fold(onSuccess = { data ->
                        if(detail && guidedSession?.current=="admin.database") {
                            val refresh=button("REFRESH LIVE DATABASE USAGE",{load(userRefresh=true)},true)
                            card.addView(refresh)
                            registerWalkthrough("admin.database",refresh,"Database storage","Refresh live database usage and inspect the chart. This does not change any data.")
                            if(userRefresh) guideRecord("admin.database","database-usage-refreshed")
                        }
                        val used = data.getLong("database_bytes")
                        val capacity = if(data.isNull("capacity_bytes")) null else data.getLong("capacity_bytes")
                        val parts = listOf("content_bytes","auth_bytes","storage_metadata_bytes","other_bytes").map { data.optLong(it,0) }
                        val ring = DatabaseUsageRing(this,used,capacity,parts).apply {
                            contentDescription = "Database used: ${DatabaseUsage.bytes(used)}. " +
                                (capacity?.let { "Capacity budget ${DatabaseUsage.bytes(it)}" } ?: "Capacity not configured")
                        }
                        card.addView(ring, LinearLayout.LayoutParams(dp(174),dp(174)).apply { gravity=Gravity.CENTER_HORIZONTAL; topMargin=dp(8) })
                        val percent = DatabaseUsage.percent(used,capacity)
                        card.addView(text(if(capacity == null) "Capacity budget not configured" else "Budget: ${DatabaseUsage.bytes(capacity)} • Available: ${DatabaseUsage.bytes((capacity-used).coerceAtLeast(0L))}",13f,muted))
                        if(percent != null && percent >= 80) card.addView(text("Database usage is above 80% of the configured budget.",12f,redSoft,true))
                        val names = listOf("Application data","Auth data","Storage metadata","System and other")
                        val colors = listOf(red,Color.rgb(246,160,70),Color.rgb(101,161,213),muted)
                        names.forEachIndexed { i,name -> card.addView(text("●  $name   ${DatabaseUsage.bytes(parts[i])}",12f,colors[i])) }
                        card.addView(text("Media files (separate): ${DatabaseUsage.bytes(data.optLong("media_bytes"))}" + if(data.optLong("media_unknown_objects")>0) " (partial)" else "",13f,white,true))
                        card.addView(text("Database size excludes file contents and is not server disk usage.",11f,muted))
                        card.addView(text("Measured: "+data.optString("measured_at").take(19).replace('T',' ')+" UTC",10f,muted))
                        if (!detail) {
                            card.addView(button("DATABASE MANAGEMENT",{openTab("Database Management")},true))
                        } else {
                            card.addView(button("SET DATABASE CAPACITY BUDGET",{
                                val field=EditText(this).apply {
                                    hint="Capacity in MB";inputType=android.text.InputType.TYPE_CLASS_NUMBER
                                    capacity?.let { setText((it/1_000_000L).toString()) }
                                }
                                AlertDialog.Builder(this).setTitle("Database capacity budget").setMessage("Enter the quota shown in your Supabase dashboard. This is a monitoring budget, not a plan upgrade. Leave blank to clear.").setView(field)
                                    .setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
                                        val value=field.text.toString().trim()
                                        val number=value.toLongOrNull()
                                        if(value.isEmpty()) load("capacity",JSONObject().put("capacity_bytes",JSONObject.NULL))
                                        else if(number!=null && number in 1..9_000_000_000_000L) load("capacity",JSONObject().put("capacity_bytes",number*1_000_000L))
                                        else Toast.makeText(this,"Enter a valid positive capacity.",Toast.LENGTH_LONG).show()
                                    }.show()
                            }))
                            card.addView(text("Backup destinations",18f,white,true))
                            card.addView(text("Register an independent project. Credentials and backup workers are configured securely outside the app. Registration alone is not a backup.",12f,muted))
                            val targets=data.optJSONArray("targets") ?: JSONArray()
                            if(targets.length()==0) card.addView(text("No backup destination registered.",13f,muted))
                            for(i in 0 until targets.length()) {
                                val t=targets.getJSONObject(i);val ref=t.optString("project_ref")
                                val target=column().apply { setPadding(dp(10),dp(10),dp(10),dp(10));background=surface(panelRaised,Color.rgb(62,62,70)) }
                                target.addView(text(t.optString("label"),15f,white,true));target.addView(text(ref,11f,muted))
                                target.addView(text(when(t.optString("last_status")) {
                                    "requested" -> "Backup requested · waiting for configured runner"
                                    "running" -> "Runner is processing the backup"
                                    "snapshot_verified" -> "Snapshot transfer verified · restore not tested"
                                    "failed" -> "Backup failed · check runner"
                                    else -> "Registered · no verified backup"
                                },12f,white))
                                target.addView(text("Schedule: "+t.optString("schedule").replaceFirstChar { it.uppercase() }+" (requires configured runner)",11f,muted))
                                if(!t.isNull("last_verified_at")) target.addView(text("Last verified snapshot: "+t.optString("last_verified_at").take(19).replace('T',' ')+" UTC",11f,muted))
                                if(DatabaseUsage.validRef(ref)) {
                                    if(t.optString("last_status") !in listOf("requested","running"))
                                        target.addView(button("REQUEST BACKUP",{
                                            AlertDialog.Builder(this).setTitle("Request backup?").setMessage("Queue an encrypted backup snapshot for this project. This will not switch or overwrite either database.").setNegativeButton("Cancel",null).setPositiveButton("Request"){_,_->load("request",JSONObject().put("project_ref",ref))}.show()
                                        },true))
                                    target.addView(button("OPEN DESTINATION DASHBOARD",{openDatabaseDashboard(ref)}))
                                }
                                card.addView(target,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(9)})
                            }
                            card.addView(button("ADD BACKUP DATABASE",{
                                val fields=column().apply { setPadding(dp(20),0,dp(20),0) }
                                val name=EditText(this).apply { hint="Destination label";isSingleLine=true }
                                val ref=EditText(this).apply { hint="20-character Supabase project ref";isSingleLine=true }
                                val daily=CheckBox(this).apply {text="Daily schedule (requires runner)"}
                                fields.addView(name);fields.addView(ref);fields.addView(daily)
                                AlertDialog.Builder(this).setTitle("Register a backup database").setMessage("Use a separate project that you control. Do not enter passwords, keys or connection strings.").setView(fields)
                                    .setNegativeButton("Cancel",null).setPositiveButton("Register"){_,_->
                                        val value=ref.text.toString().trim().lowercase(Locale.ROOT);val label=name.text.toString().trim()
                                        if(DatabaseUsage.validRef(value) && label.length in 1..80) load("register",JSONObject().put("project_ref",value).put("label",label).put("schedule",if(daily.isChecked)"daily" else "manual"))
                                        else Toast.makeText(this,"Enter a valid separate project reference and label.",Toast.LENGTH_LONG).show()
                                    }.show()
                            },true))
                            card.addView(button("MANAGED BACKUPS & RESTORE",{openDatabaseDashboard("ucmjkynbsuwvaqtfzrcq",true)}))
                            card.addView(text("Recovery requires a verified database restore, media copy and separate Auth/settings/Edge Function configuration. Never switch live apps until tested.",12f,muted))
                        }
                        card.addView(button("REFRESH",{load(userRefresh=true)}))
                    },onFailure={
                        card.addView(text("Could not load or save database management. Check your connection and Super Admin membership.",13f,redSoft))
                        card.addView(button("RETRY",{load()}))
                    })
                }
            }
        }
        load()
    }

    private fun openDatabaseDashboard(ref: String, backups: Boolean = false) {
        if(!isSuperAdmin || !(DatabaseUsage.validRef(ref) || ref == "ucmjkynbsuwvaqtfzrcq")) return
        val path = if(backups) "/database/backups" else ""
        runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://supabase.com/dashboard/project/"+ref+path))) }
            .onFailure { Toast.makeText(this,"Could not open Supabase dashboard.",Toast.LENGTH_SHORT).show() }
    }

    private fun renderReferenceOverview() {
        val step=if(isSuperAdmin) "admin.dashboard" else "creator.dashboard"
        if(guidedSession?.current==step) {
            val button=button("OPEN DASHBOARD & REFRESH",{
                guideDashboardRequested=true
                loadOverview()
            },true)
            content.addView(button)
            registerWalkthrough(step,button,"Dashboard","Open the real dashboard and refresh its metrics.")
        }
        content.addView(text(if (isSuperAdmin) "ADMIN DASHBOARD" else if (isModerator) "MODERATOR DASHBOARD" else "CREATOR DASHBOARD", 9f, redSoft, true).apply { letterSpacing = .2f })
        content.addView(text(if (isSuperAdmin) "Admin Dashboard" else if (isModerator) "Review Dashboard" else "Creator Dashboard", 29f, white, true).apply { setPadding(0, dp(5), 0, dp(2)) })
        content.addView(text("Welcome back, " + when {
            isSuperAdmin -> "Super Admin!"
            isModerator -> "Moderator!"
            else -> "Creator!"
        }, 13f, muted).apply { setPadding(0, 0, 0, dp(16)) })

        when {
            isSuperAdmin -> {
                sectionLabel("PLATFORM OVERVIEW")
                referenceMetricGrid(listOf(
                    Triple("Total viewers", "…", "Distinct viewers in selected range"),
                    Triple("Active creators", "…", "Active creator memberships"),
                    Triple("Movies & series", "…", "Published titles"),
                    Triple("Total plays", "…", "Recorded plays in selected range")
                ))
                loadAdminReferenceMetrics()
                databaseManagement(content,false)
                val dashboardWide = resources.configuration.screenWidthDp >= 760
                val performanceAndActions = LinearLayout(this).apply { orientation = if (dashboardWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.TOP }
                val performanceColumn = column()
                val actionsColumn = column()
                performanceColumn.addView(text("PLATFORM PERFORMANCE", 9f, redSoft, true))
                addDashboardRangeFilters(performanceColumn)
                loadAdminAudienceSnapshot(performanceColumn)
                actionsColumn.addView(text("QUICK ACTIONS", 9f, redSoft, true))
                listOf(
                    Triple("Add movie", "＋", "Submit"),
                    Triple("Add series", "▤", "Series"),
                    Triple("Review submissions", "✓", "Reviews"),
                    Triple("Manage creators", "♙", "Creators")
                ).forEach { referenceQuickAction(it.first, it.second, it.third, actionsColumn) }
                if (dashboardWide) {
                    performanceAndActions.addView(performanceColumn, LinearLayout.LayoutParams(0, -2, 1.75f).apply { rightMargin = dp(8) })
                    performanceAndActions.addView(actionsColumn, LinearLayout.LayoutParams(0, -2, 1f))
                } else {
                    performanceAndActions.addView(performanceColumn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    performanceAndActions.addView(actionsColumn, LinearLayout.LayoutParams(-1, -2))
                }
                content.addView(performanceAndActions, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                val lowerPanels = LinearLayout(this).apply { orientation = if (dashboardWide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.TOP }
                val activityColumn = column()
                val topContentColumn = column()
                loadReferenceRecentActivity(activityColumn)
                topContentColumn.addView(text("TOP PERFORMING CONTENT", 9f, redSoft, true))
                loadAdminContentPerformance(topContentColumn)
                if (dashboardWide) {
                    lowerPanels.addView(activityColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
                    lowerPanels.addView(topContentColumn, LinearLayout.LayoutParams(0, -2, 1f))
                } else {
                    lowerPanels.addView(activityColumn, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    lowerPanels.addView(topContentColumn, LinearLayout.LayoutParams(-1, -2))
                }
                content.addView(lowerPanels, LinearLayout.LayoutParams(-1, -2))
            }
            isModerator -> {
                sectionLabel("YOUR REVIEW DESK")
                referenceMetricGrid(listOf(
                    Triple("Assigned reviews", "…", "Submissions assigned to you"),
                    Triple("Unread updates", unreadNotificationCount.toString(), "Your Studio inbox")
                ))
                loadOverview()
                referenceQuickAction("Open assigned reviews", "✓", "Reviews")
                loadReferenceRecentActivity()
            }
            else -> {
                sectionLabel("CREATOR OVERVIEW")
                referenceMetricGrid(listOf(
                    Triple("Published titles", "…", "Your approved work"),
                    Triple("Total views", "…", "Audience reach"),
                    Triple("Total plays", "…", "Recorded plays"),
                    Triple("Likes", "…", "Audience appreciation")
                ))
                val creatorInsightRow = LinearLayout(this).apply {
                    orientation = if (resources.configuration.screenWidthDp >= 760) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                    gravity = Gravity.TOP
                }
                val performancePanel = referencePanel("YOUR PERFORMANCE", "Recorded views across your published titles · last 30 days")
                val submissionPanel = referencePanel("SUBMISSION STATUS", "Your projects by their actual review state")
                loadCreatorReferenceMetrics(submissionPanel, performancePanel)
                if (resources.configuration.screenWidthDp >= 760) {
                    creatorInsightRow.addView(performancePanel, LinearLayout.LayoutParams(0, -2, 1.25f).apply { rightMargin = dp(8) })
                    creatorInsightRow.addView(submissionPanel, LinearLayout.LayoutParams(0, -2, 1f))
                } else {
                    creatorInsightRow.addView(performancePanel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                    creatorInsightRow.addView(submissionPanel, LinearLayout.LayoutParams(-1, -2))
                }
                content.addView(creatorInsightRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
                sectionLabel("YOUR CONTENT")
                loadCreatorSubmissions()
                loadReferenceRecentActivity()
            }
        }
    }

    private fun renderTab(tab: String) {
        persistSubmissionDraft?.invoke()
        persistSubmissionDraft = null
        activeSubmissionDraftKey = null
        metricValueViews.clear()
        clearGuideHighlight();guideTargets.clear()
        content.removeAllViews()
        refreshGuideStrip()
        guideCompletions.clear()
        activeGuides.clear()
        featureSpotlight?.remove()
        featureSpotlight = null
        when (tab) {
            "Overview" -> renderReferenceOverview()
            "Database Management" -> {
                if(isSuperAdmin) { addSubpageBackButton(); heading("Database management","Monitor storage and manage independent backup destinations."); databaseManagement(content,true) }
                else heading("Restricted section","Super Admin authorization required.")
            }
            "Library" -> {
                if (isSuperAdmin) {
                    heading("The catalogue", "The complete MANIFEST content library, including Trash")
                    loadPublishedMovies()
                    sectionLabel("DRAFTS & UNAPPROVED SUBMISSIONS")
                    loadCreatorSubmissions(adminAll = true)
                    content.addView(button("＋  CREATE A SUBMISSION", { openTab("Submit") }, true))
                } else if (isCreator) {
                    heading("My content", "Your titles, including content moved to Trash.")
                    loadPublishedMovies()
                } else {
                    heading("Restricted section", "Your role does not include catalogue management.")
                }
            }
            "My Submissions" -> {
                if (isCreator) {
                    heading("My submissions", "Drafts, reviews and moderation decisions for your own projects.")
                    loadCreatorSubmissions()
                } else {
                    heading("Restricted section", "Your role does not include creator submissions.")
                }
            }
            "Reviews" -> {
                heading("Review queue", "Creator submissions awaiting moderation")
                loadReviewQueue()
            }
            "Approved" -> {
                heading("Approved titles", "Submissions that have passed review and are approved for the MANIFEST catalogue.")
                loadApprovedQueue()
            }
            "Notifications" -> {
                addSubpageBackButton()
                heading("Notifications", "Your Manifest Studio updates, review decisions and account alerts.")
                loadNotifications()
            }
            "Profile" -> {
                addSubpageBackButton()
                heading("My Profile", "Your account, Studio performance and personal settings.")
                val identity = column().apply { setPadding(dp(16), dp(15), dp(16), dp(15)); background = surface(panel, Color.rgb(75, 37, 40)) }
                identity.addView(text("SIGNED IN AS", 9f, redSoft, true))
                identity.addView(text(userEmail, 15f, white, true).apply { setPadding(0, dp(6), 0, dp(3)) })
                identity.addView(text(role.replace('_',' ').uppercase(), 10f, muted))
                content.addView(identity, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
                actionTile("♙", "Profile", "Your account identity and membership", "Account Profile")
                actionTile("◷", "My Studio", "Views, plays, downloads, likes and progress", "My Studio")
                actionTile("⚙", "Settings", "Studio preferences and sign out", "Settings")
                actionTile("↻", "Update", "Check and install the latest Studio release", "Update")
            }
            "Account Profile" -> {
                addSubpageBackButton()
                heading("Profile", "Your Manifest Studio account information.")
                card("Account email", userEmail, "Signed-in account")
                card("Studio role", role.replace('_',' ').uppercase(), "Access level")
                card("Account ID", userId.take(8) + "…", "Your secure account identifier")
            }
            "My Studio" -> {
                addSubpageBackButton()
                heading("My Studio", "Track the performance and progress of your published work.")
                loadCreatorStudioMetrics()
            }
            "More" -> renderMore()
            "Settings" -> renderSettings()
            "Help Centre" -> renderHelpCentre()
            "Analyst" -> {
                addSubpageBackButton()
                heading("Manifest Ai", "Your dedicated video intelligence workspace.")
                val analystApp = column().apply {
                    setPadding(dp(18), dp(18), dp(18), dp(18))
                    background = surface(panel, Color.rgb(67, 48, 53))
                }
                analystApp.addView(text("MANIFEST ANALYST", 11f, redSoft, true))
                analystApp.addView(text("VIDEO INTELLIGENCE. BUILT FOR CREATORS.", 19f, white, true).apply { setPadding(0, dp(8), 0, dp(6)) })
                analystApp.addView(text("Download the companion app for transcription, scene analysis, subtitle editing, content insights and Shorts recommendations.", 12f, muted).apply { setPadding(0, 0, 0, dp(16)) })
                analystApp.addView(button("DOWNLOAD MANIFEST ANALYST APK", { downloadAnalystApk() }, true), LinearLayout.LayoutParams(-1, dp(50)))
                analystApp.addView(text("The latest signed Analyst APK will download to your device. Android will ask you to approve installation if needed.", 10f, muted).apply { setPadding(0, dp(10), 0, 0) })
                content.addView(analystApp, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            }
            "Update" -> {
                addSubpageBackButton()
                heading("Studio updates", "Keep Manifest Studio current and secure.")
                val updateCard = column().apply { setPadding(dp(16), dp(16), dp(16), dp(16)); background = surface(panel, Color.rgb(93, 38, 43)) }
                updateCard.addView(text("MANIFEST STUDIO", 10f, redSoft, true))
                updateCard.addView(text("Version ${BuildConfig.VERSION_NAME}", 20f, white, true).apply { setPadding(0, dp(5), 0, dp(3)) })
                updateCard.addView(text("Installed build ${BuildConfig.VERSION_CODE}", 10f, muted))
                updateStatusText = text("Check for the latest Studio release.", 11f, muted).apply { setPadding(0, dp(10), 0, dp(8)) }
                updateCard.addView(updateStatusText)
                updateCard.addView(button("CHECK FOR UPDATES", { checkForUpdate() }, true), LinearLayout.LayoutParams(-1, dp(48)))
                content.addView(updateCard)
            }
            "Creators" -> {
                heading("Creator community", "Membership, roles and access controls")
                if (isSuperAdmin) loadCreators() else content.addView(text("Only Super Admins can manage creator access.", 12f, muted))
            }
            "Brand Intro" -> {
                heading("Official MANIFEST opening", "Manage the branded intro that plays before films in Manifest Cinema.")
                if (isSuperAdmin) loadBrandIntroManager() else content.addView(text("Only Super Admins can manage the official MANIFEST intro.", 12f, muted))
            }
            "Applications" -> {
                heading("Creator applications", "Review, contact and verify people applying to join MANIFEST.")
                if (isSuperAdmin) loadAdminQueue("creator_applications") else content.addView(text("Only Super Admins can review applications.", 12f, muted))
            }
            "Creator Access" -> {
                heading("Creator access", "A dedicated workspace to grant or manage Creator membership.")
                if (isSuperAdmin) {
                    content.addView(text("Review applications separately, then grant approved applicants access here. Granting access activates their existing Studio account; it does not create an Admin account.", 12f, muted).apply { setPadding(0, 0, 0, dp(12)) })
                    content.addView(button("OPEN APPLICATION REVIEW", { openTab("Applications") }, false), LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(10) })
                    loadAdminQueue("creator_applications", "", true)
                } else content.addView(text("Only Super Admins can grant Creator access.", 12f, muted))
            }
            "Feedback" -> {
                heading("Viewer feedback", "Suggestions, reports and feedback submitted from Manifest Cinema")
                if (isSuperAdmin) loadAdminQueue("viewer_feedback") else content.addView(text("Only Super Admins can review viewer feedback.", 12f, muted))
            }
            "Analytics" -> {
                heading("Audience intelligence", "Understand unique viewers, total plays and repeat engagement across MANIFEST.")
                if (isSuperAdmin) loadAudienceAnalytics()
                else content.addView(text("Audience analytics are reserved for Super Admins.", 12f, muted))
            }
            "Genres" -> {
                heading("Genre management", "Manage the optional reference list; publishers can type their own genres")
                if (isSuperAdmin) loadGenres() else content.addView(text("Only Super Admins can manage genres.", 12f, muted))
            }
            "Audit Logs" -> {
                heading("Security & audit logs", "A read-only record of administrative actions and platform changes.")
                if (isSuperAdmin) loadAuditLogs() else content.addView(text("Only Super Admins can view audit logs.", 12f, muted))
            }
            "Submit" -> {
                heading("Create or upload content", "Create your series first, then upload its individual episodes.")
                actionTile("▤", "Create a series", "Set up the series, artwork and seasons", "Series")
                actionTile("＋", "Add Episode to This Series", "Choose an existing series and season", "Add Episode")
                actionTile("↑", "Upload a movie", "Upload the main video, artwork and optional separate intro", "Upload Content")
                actionTile("✂", "Upload or generate a Short", "Submit a finished vertical MP4 or create a narrated promo", "Shorts Editor")
            }
            "Upload Content" -> {
                addSubpageBackButton()
                heading("Upload a movie", "Upload a movie with its artwork and video.")
                showNativeSubmissionForm()
            }
            "Add Episode" -> {
                addSubpageBackButton()
                heading("Add Episode to This Series", "Choose an existing series and one of its seasons.")
                showNativeSubmissionForm(forceEpisode = true)
            }
            "Series" -> {
                addSubpageBackButton()
                heading("My Series", "Create a series with its own seasons and artwork.")
                sectionLabel("CREATE SERIES")
                content.addView(text("POSTER WITH TITLE · Portrait 2:3 · 1000 × 1500 px · Required", 11f, redSoft, true))
                val coverStatus = text(selectedSeriesPosterUri?.let { displayFile(it) } ?: "No poster selected.", 10f, muted)
                seriesCoverStatus = coverStatus
                content.addView(button("CHOOSE SERIES POSTER", { chooseSubmissionFile(seriesPosterPickerCode, "image/*") }))
                content.addView(coverStatus)
                content.addView(text("BACKDROP WITHOUT TITLE · Landscape 16:9 · 1920 × 1080 px · Required", 11f, redSoft, true))
                val backdropStatus = text(selectedSeriesBackdropUri?.let { displayFile(it) } ?: "No backdrop selected.", 10f, muted)
                seriesBackdropStatus = backdropStatus
                content.addView(button("CHOOSE SERIES BACKDROP", { chooseSubmissionFile(seriesBackdropPickerCode, "image/*") }))
                content.addView(backdropStatus)
                content.addView(button("＋  CREATE SERIES", {
                    createSeriesDraft { _, name -> showSubmissionSuccess(name) }
                }, true), LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8); bottomMargin = dp(14) })
                sectionLabel("YOUR SERIES")
                loadCreatorSeries()
            }
            "Shorts Editor" -> {
                heading("MANIFEST Shorts", "Upload a finished Short or make a narrated promo from your existing movies, series episodes and movie parts.")
                if (isSuperAdmin || isCreator) {
                    content.addView(button("↑  UPLOAD SHORT", { launchShorts("upload") }, true))
                    content.addView(text("Choose a ready-made vertical MP4 and submit it for review.", 12f, muted))
                    content.addView(button("✦  GENERATE NARRATED SHORT", { launchShorts("generate") }, true))
                    content.addView(text("Select uploaded videos, edit the suggested clip ranges and narration, then render an MP4 on your device.", 12f, muted))
                    content.addView(button("✂  TRIM A LOCAL VIDEO", { launchShorts("trim") }))
                } else content.addView(text("Shorts creation is available to Creators and Super Admins.", 12f, muted))
            }
            "Trailer AI" -> {
                heading("MANIFEST Trailer AI", "Import an Analyst plan, generate and review your trailer, then submit it for approval.")
                startActivityForResult(Intent(this, TrailerAiActivity::class.java), generatedTrailerCode)
            }
            "Learn" -> {
                heading("MANIFEST LEARN", "Courses and creative development")
                if (role == "creator" || role == "super_admin") {
                    content.addView(button("＋  CREATE COURSE", { showCreateCourse() }, true), LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(14) })
                }
                loadCourses()
            }
            else -> {
                heading("My Studio", "Your profile, performance, settings and app updates.")
                if (isSuperAdmin) {
                    sectionLabel("Platform command tools")
                    actionTile("◷", "Audience & views", "Real Viewer activity, audience reach and top titles", "Analytics")
                    actionTile("▣", "Content library", "Manage published titles and catalogue metadata", "Library")
                    actionTile("✂", "Upload or generate a Short", "Upload a vertical MP4 or generate a narrated promo", "Shorts Editor")
                    actionTile("✓", "Review centre", "Process submissions and publishing decisions", "Reviews")
                    actionTile("♙", "Creator network", "Manage active memberships and Studio access", "Creators")
                    actionTile("🔑", "Creator access", "Grant access to verified applicants in its own workspace", "Creator Access")
                    actionTile("✦", "Creator applications", "Review, verify and invite applicants", "Applications")
                    actionTile("✉", "Viewer feedback", "Read suggestions, reports and viewer messages", "Feedback")
                    actionTile("≡", "Genre management", "Maintain the catalogue's active genre list", "Genres")
                } else if (isModerator) {
                    sectionLabel("Review workspace")
                    actionTile("✓", "Assigned review queue", "Continue with submissions assigned to you", "Reviews")
                } else {
                    sectionLabel("Creator toolkit")
                    actionTile("▣", "My films", "Track drafts, submissions and published work", "Library")
                    actionTile("▤", "My series", "Create series titles separately from episode uploads", "Series")
                    actionTile("＋", "Submit a film", "Prepare your next project for MANIFEST", "Submit")
                    actionTile("✂", "Upload or generate a Short", "Upload a vertical MP4 or generate a narrated promo", "Shorts Editor")
                    actionTile("✦", "MANIFEST Learn", "Explore courses and creative development", "Learn")
                }
                sectionLabel("Your account")
                actionTile("♙", "My profile", "Edit your creator profile and contact information", "Profile")
                actionTile("◈", "My Studio", "Track views, plays, downloads, likes and watch progress", "My Studio")
                actionTile("⚙", "Settings", "Account and notification preferences", "Settings")
                actionTile("↻", "App updates", "Check for the latest Manifest Studio version", "Updates")
                content.addView(button("SIGN OUT", {
                    token = ""; prefs.edit().clear().apply(); showLogin()
                }))
                content.addView(text("Manifest Studio • Designed for the people behind the stories.", 10f, muted).apply { setPadding(0, dp(16), 0, 0) })
            }
        }
    }


    // Contextual, optional guidance: never triggers a submission or moderation action.
    private val guideCompletions = mutableMapOf<String, () -> Unit>()
    private var featureSpotlight: FeatureSpotlight? = null
    private val activeGuides = mutableSetOf<String>()

    private fun completeFeatureGuide(id: String) { guideCompletions[id]?.invoke() }

    private fun addFeatureGuide(parent: LinearLayout, id: String, title: String, detail: String, instruction: String, target: View) {
        val seen = getSharedPreferences("oaflix_feature_hints_v1", MODE_PRIVATE)
        val first = !seen.getBoolean(id, false)
        seen.edit().putBoolean(id, true).apply()
        val card = column().apply { setPadding(dp(10), dp(7), dp(10), dp(7)); background = surface(panel, Color.rgb(67, 48, 53)) }
        val body = column()
        val head = button("Help: $title", {}, false)
        body.addView(text(detail, 12f, muted))
        body.addView(button("TRY IT", {
            if(guidedSession?.active==true) guidedSession?.pause()
            featureSpotlight?.remove()
            val host = window.decorView as? android.view.ViewGroup
            if (host != null) {
                target.requestRectangleOnScreen(android.graphics.Rect(0, 0, target.width, target.height), true)
                val overlay = FeatureSpotlight(host, {
                    if (!target.isShown || !target.isAttachedToWindow) null else {
                        val location = IntArray(2)
                        target.getLocationInWindow(location)
                        android.graphics.RectF(location[0].toFloat(), location[1].toFloat(), (location[0] + target.width).toFloat(), (location[1] + target.height).toFloat())
                    }
                }, title, instruction, redSoft) {
                    featureSpotlight?.remove()
                    featureSpotlight = null
                    activeGuides.clear()
                }
                featureSpotlight = overlay
                activeGuides.clear()
                activeGuides.add(id)
                guideCompletions[id] = { if (featureSpotlight === overlay) overlay.finishAction() }
                target.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {
                        v.removeOnAttachStateChangeListener(this)
                        guideCompletions.remove(id)
                        if (featureSpotlight === overlay) { overlay.remove(); featureSpotlight = null }
                    }
                })
                overlay.install()
            }
        }, false))
        card.addView(head); card.addView(body)
        body.visibility = if (first) View.VISIBLE else View.GONE
        head.setOnClickListener { body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7); bottomMargin = dp(7) })
    }

    private fun renderHelpCentre() {
        addSubpageBackButton()
        heading("Help Centre", "Browse explanations and open the tools you use. Guidance is optional.")
        guidedSession?.let { guide ->
            content.addView(text("Your guide progress is saved independently of your content.",12f,muted))
            if(guide.current!=null) content.addView(button(if(guide.paused) "RESUME SAVED GUIDE" else "RETURN TO CURRENT STEP",{
                if(guide.paused) guide.resume() else findGuideFeature()
            },true))
            content.addView(button("GUIDE PROGRESS & OPTIONS",{showGuideOptions()},true))
        }
        if (isCreator || isSuperAdmin) {
            actionTile("?", "Prepare a submission", "Choose type, metadata, separate poster and backdrop, and your main video. File-picker practice is available inside Upload Content.", "Submit")
            actionTile("?", "Series & episodes", "Create the parent series and its seasons, then upload episodes under the correct parent.", "Series")
        }
        if (isModerator || isSuperAdmin)
            actionTile("?", "Review content", "Open the review queue, inspect metadata and preview private media before making an intentional decision. No examples approve or reject content.", "Reviews")
        if (isCreator) actionTile("?", "Track submissions", "See drafts, pending reviews and decisions for your own projects.", "My Submissions")
        actionTile("?", "Notifications", "Open your inbox for review decisions and workspace alerts.", "Notifications")
        actionTile("?", "Analyst preparation", "Use Analyst to inspect videos and prepare subtitles or clips before explicitly uploading them.", "Analyst")
        actionTile("?", "Settings", "Return to account preferences, notification controls and updates.", "Settings")
    }

    private fun renderMore() {
        addSubpageBackButton()
        heading("More", "Your role-based tools, account controls and additional Studio workspaces.")
        if (isSuperAdmin) {
            sectionLabel("PLATFORM MANAGEMENT")
            actionTile("✓", "Approved content", "View titles approved for the catalogue", "Approved")
            actionTile("✂", "Upload or generate a Short", "Upload a vertical MP4 or generate a narrated promo", "Shorts Editor")
            actionTile("♙", "Creator management", "Manage active creator memberships and roles", "Creators")
            actionTile("🔑", "Creator access", "Grant access to verified applicants in a dedicated workspace", "Creator Access")
            actionTile("✦", "Creator applications", "Review creator access requests", "Applications")
            actionTile("✉", "Viewer feedback", "Read reports, suggestions and viewer messages", "Feedback")
            actionTile("≡", "Genres", "Manage content categories", "Genres")
            actionTile("▤", "Audit logs", "Review administrative actions and security events", "Audit Logs")
            actionTile("✦", "Featured titles", "Manage titles promoted on Manifest Cinema", "Library")
            actionTile("▶", "Brand intro", "Manage the official MANIFEST opening video", "Brand Intro")
            actionTile("▥", "Analytics", "Audience reach and content performance", "Analytics")
        } else if (isModerator) {
            sectionLabel("MODERATION")
            actionTile("✓", "Assigned review queue", "Review only work assigned to your account", "Reviews")
        } else {
            sectionLabel("CREATOR WORKSPACE")
            actionTile("▤", "My series", "Create and manage your series and episodes", "Series")
            actionTile("✂", "Upload or generate a Short", "Upload a vertical MP4 or generate a narrated promo", "Shorts Editor")
            actionTile("✦", "MANIFEST Learn", "Courses and creative development", "Learn")
            actionTile("◷", "My Studio", "Views, plays, downloads and engagement", "My Studio")
        }
        sectionLabel("ACCOUNT & PREFERENCES")
        actionTile("♙", "My profile", "Account identity and Studio membership", "Profile")
        actionTile("⚙", "Settings", "Security, notifications, storage and app preferences", "Settings")
        actionTile("↻", "App updates", "Check for the latest signed Studio release", "Update")
    }

    private fun renderSettings() {
        addSubpageBackButton()
        heading("Settings", "Your account, security, notifications and app preferences.")
        actionTile("?", "Help Centre", "Feature explanations and optional hands-on guidance", "Help Centre")
        sectionLabel("ACCOUNT")
        actionTile("♙", "Account profile", "View your signed-in identity and Studio role", "Account Profile")
        actionTile("◷", "Creator performance", "Your Studio activity and published-content metrics", "My Studio")

        sectionLabel("SECURITY")
        val security = column().apply {
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = surface(panel, Color.rgb(67, 48, 53))
        }
        security.addView(text("PASSWORD & SIGN-IN", 9f, redSoft, true))
        security.addView(text("Change your Manifest Studio password securely through your active Supabase session.", 11f, muted).apply {
            setPadding(0, dp(6), 0, dp(12))
        })
        security.addView(button("CHANGE PASSWORD", { showPasswordChangeDialog() }, true), LinearLayout.LayoutParams(-1, dp(46)))
        content.addView(security, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        sectionLabel("NOTIFICATIONS")
        val notifications = column().apply {
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = surface(panel, Color.rgb(67, 48, 53))
        }
        notifications.addView(text("STUDIO ALERTS", 9f, redSoft, true))
        notifications.addView(text("Review decisions, creator updates and platform alerts appear in your Studio inbox. Android controls whether push alerts may appear on this device.", 11f, muted).apply {
            setPadding(0, dp(6), 0, dp(12))
        })
        notifications.addView(button("OPEN ANDROID NOTIFICATION SETTINGS", {
            try {
                val intent = if (Build.VERSION.SDK_INT >= 26) {
                    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                } else {
                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                }
                startActivity(intent)
            } catch (_: Exception) {
                Toast.makeText(this, "Unable to open Android notification settings.", Toast.LENGTH_SHORT).show()
            }
        }), LinearLayout.LayoutParams(-1, dp(46)))
        notifications.addView(button("VIEW STUDIO INBOX", { openTab("Notifications") }), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        content.addView(notifications, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        sectionLabel("APPEARANCE")
        card("Studio appearance", "Cinematic dark", "Manifest Studio currently uses its consistent dark interface across all roles and screens.")
        sectionLabel("STORAGE")
        val storage = column().apply {
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = surface(panel, Color.rgb(67, 48, 53))
        }
        storage.addView(text("TEMPORARY APP CACHE", 9f, redSoft, true))
        storage.addView(text("Clear temporary cached files only. Your account, submissions, uploaded media and downloaded release files are not deleted.", 11f, muted).apply {
            setPadding(0, dp(6), 0, dp(12))
        })
        storage.addView(button("CLEAR TEMPORARY CACHE", {
            AlertDialog.Builder(this)
                .setTitle("Clear temporary cache?")
                .setMessage("This removes temporary app cache files only. Your account and Studio content remain untouched.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("CLEAR") { _, _ ->
                    val cleared = runCatching {
                        val a = cacheDir.deleteRecursively()
                        val b = externalCacheDir?.deleteRecursively() ?: true
                        a || b
                    }.getOrDefault(false)
                    Toast.makeText(this, if (cleared) "Temporary cache cleared." else "No temporary cache needed clearing.", Toast.LENGTH_SHORT).show()
                }.show()
        }), LinearLayout.LayoutParams(-1, dp(46)))
        content.addView(storage, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        sectionLabel("HELP & ABOUT")
        actionTile("↻", "App updates", "Check for the latest signed Studio release", "Update")
        card("App version", "${BuildConfig.VERSION_NAME}", "Build ${BuildConfig.VERSION_CODE} • ${packageName}")
        card("Signed-in account", userEmail, "Role: ${role.replace('_', ' ').uppercase()}")

        if (isSuperAdmin) {
            sectionLabel("ADMINISTRATION")
            actionTile("♙", "Creator management", "Manage active Studio memberships and roles", "Creators")
            actionTile("🔑", "Grant Creator access", "Approve verified applications from a dedicated access page", "Creator Access")
            actionTile("✦", "Creator applications", "Review requests to join the creator community", "Applications")
            actionTile("✉", "Viewer feedback", "Review viewer reports and suggestions", "Feedback")
            actionTile("≡", "Genres", "Manage the catalogue genre list", "Genres")
            actionTile("▶", "Brand intro", "Manage the official MANIFEST opening video", "Brand Intro")
            actionTile("▥", "Audience analytics", "View real audience and content performance", "Analytics")
        } else if (isModerator) {
            sectionLabel("MODERATION ACCESS")
            actionTile("✓", "Assigned review queue", "Open only the submissions assigned to you", "Reviews")
        }

        sectionLabel("SESSION")
        content.addView(button("SIGN OUT OF MANIFEST STUDIO", { signOutStudio() }, true),
            LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(2) })
        content.addView(text("Your role and access are verified against your active Studio membership when you sign in.", 10f, muted).apply {
            setPadding(0, dp(12), 0, 0)
        })
    }

    private fun showPasswordChangeDialog() {
        val wrap = column().apply { setPadding(dp(8), dp(8), dp(8), dp(4)) }
        val password = EditText(this).apply {
            hint = "New password"
            setTextColor(white); setHintTextColor(muted)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = surface(panel, Color.rgb(75, 37, 40))
        }
        val confirm = EditText(this).apply {
            hint = "Confirm new password"
            setTextColor(white); setHintTextColor(muted)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = surface(panel, Color.rgb(75, 37, 40))
        }
        val status = text("Use at least 8 characters.", 10f, muted)
        wrap.addView(password, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(9) })
        wrap.addView(confirm, LinearLayout.LayoutParams(-1, dp(52)))
        wrap.addView(status)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Change password")
            .setView(wrap)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("UPDATE PASSWORD", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val next = password.text.toString()
                if (next.length < 8) {
                    status.setTextColor(redSoft); status.text = "Password must contain at least 8 characters."
                } else if (next != confirm.text.toString()) {
                    status.setTextColor(redSoft); status.text = "The passwords do not match."
                } else {
                    status.setTextColor(muted); status.text = "Updating your password securely…"
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                    thread {
                        val result = runCatching {
                            val (code, body) = request("/auth/v1/user", "PUT", JSONObject().put("password", next))
                            if (code !in 200..299) throw Exception(runCatching { JSONObject(body).optString("message", "Password update failed.") }.getOrDefault("Password update failed."))
                        }
                        runOnUiThread {
                            if (result.isSuccess) {
                                dialog.dismiss()
                                Toast.makeText(this, "Password updated successfully.", Toast.LENGTH_LONG).show()
                            } else {
                                status.setTextColor(redSoft)
                                status.text = friendlyBackendMessage(result.exceptionOrNull()?.message.orEmpty(), "Password update failed. Please try again.")
                                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun actionTile(symbol: String, title: String, subtitle: String, destination: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(15), dp(14), dp(15))
            background = surface(panel, Color.rgb(57, 42, 46))
            isClickable = true; isFocusable = true
            setOnClickListener {
                val completeProfile = currentTab == "Settings" && destination == "Account Profile" && "account-profile" in activeGuides
                openTab(destination)
                if(destination=="Upload Content" && guidedSession?.current=="creator.create") {persistSubmissionDraft?.invoke();guideRecord("creator.create","draft-created")}
                if (completeProfile && currentTab == destination) Toast.makeText(this@MainActivity, "Profile opened. Practice complete.", Toast.LENGTH_SHORT).show()
            }
        }
        val icon = TextView(this).apply {
            text = symbol; textSize = 19f; gravity = Gravity.CENTER
            setTextColor(redSoft); background = surface(Color.rgb(39, 25, 29), Color.rgb(89, 42, 49))
            minWidth = dp(46); minHeight = dp(46)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        row.addView(icon)
        val words = column().apply { setPadding(dp(14), 0, dp(8), 0) }
        words.addView(text(title, 14f, white, true))
        words.addView(text(subtitle, 11f, muted).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(text("›", 25f, redSoft, true))
        if (currentTab == "Settings" && destination == "Account Profile")
            addFeatureGuide(content, "account-profile", "Find account details", "Account profile shows your signed-in identity and Studio role. It does not change your membership.", "Tap the highlighted Account profile card.", row)
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        if(destination=="Upload Content") registerWalkthrough("creator.create",row,"Create draft","Open the locally saved upload draft form.")
    }


    // Genres are free text. Remember values per publisher and reuse saved submissions
    // as suggestions; selection from a global admin list is no longer required.
    private fun rememberGenres(values: List<String>, owner: String = userId) {
        if (owner.isBlank() || values.isEmpty()) return
        val key = "genre_history_$owner"
        val stored = runCatching { JSONArray(workDraftPrefs.getString(key, "[]") ?: "[]") }.getOrDefault(JSONArray())
        val previous = (0 until stored.length()).map { stored.optString(it) }
        val merged = StudioGenreText.unique(values + previous).take(250)
        workDraftPrefs.edit().putString(key, JSONArray(merged).toString()).apply()
    }

    private fun genreTextField(initial: String = ""): MultiAutoCompleteTextView {
        val owner = userId
        val field = MultiAutoCompleteTextView(this).apply {
            hint = "Type genres, separated by commas"
            setTextColor(white); setHintTextColor(muted)
            setPadding(dp(13), dp(12), dp(13), dp(12))
            setBackground(surface(panelRaised, Color.rgb(78, 43, 46)))
            setSingleLine(true)
            setTokenizer(MultiAutoCompleteTextView.CommaTokenizer())
            threshold = 1
            setText(initial)
        }
        fun refreshSuggestions() {
            val stored = runCatching { JSONArray(workDraftPrefs.getString("genre_history_$owner", "[]") ?: "[]") }.getOrDefault(JSONArray())
            val names = StudioGenreText.unique((0 until stored.length()).map { stored.optString(it) })
            field.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, names))
        }
        refreshSuggestions()
        // Bring back genres from previous submissions on a new device, without
        // touching another publisher's submissions or modifying the shared genre list.
        if (owner.isNotBlank()) thread {
            runCatching {
                val (code, raw) = request("/rest/v1/movie_submissions?select=genres&publisher_id=eq.$owner&order=created_at.desc&limit=250")
                if (code in 200..299) {
                    val rows = JSONArray(raw)
                    val names = (0 until rows.length()).flatMap { index ->
                        val array = rows.optJSONObject(index)?.optJSONArray("genres") ?: JSONArray()
                        (0 until array.length()).map { array.optString(it) }
                    }
                    runOnUiThread {
                        if (userId == owner) {
                            rememberGenres(names, owner)
                            refreshSuggestions()
                        }
                    }
                }
            }
        }
        return field
    }

    private fun showNativeSubmissionForm(forceEpisode: Boolean = false) {
        val draftKey = if (forceEpisode) "episode_submission_$userId" else "submission_$userId"
        activeSubmissionDraftKey = draftKey
        val savedDraft = runCatching { JSONObject(workDraftPrefs.getString(draftKey, "{}") ?: "{}") }.getOrDefault(JSONObject())
        val savedParentKey = savedDraft.optString("parentKey").takeIf { it.isNotBlank() }
        var preferredParent = if (forceEpisode) preferredEpisodeParentKey ?: savedParentKey else savedParentKey
        var preferredSeason = if (preferredParent == savedParentKey) savedDraft.optInt("season", 0) else 0
        if (forceEpisode) preferredEpisodeParentKey = null
        val form = column().apply {
            setPadding(dp(16), dp(16), dp(16), dp(18))
            background = surface(panel, Color.rgb(75, 37, 40))
        }
        fun field(hintText: String, multiline: Boolean = false): EditText = EditText(this).apply {
            hint = hintText
            setTextColor(white); setHintTextColor(muted)
            setPadding(dp(13), dp(12), dp(13), dp(12))
            setBackground(surface(panelRaised, Color.rgb(78, 43, 46)))
            if (multiline) { minLines = 3; gravity = Gravity.TOP } else setSingleLine(true)
        }
        val titleInput = field("Film / programme title")
        val producerInput = field("Producer / studio")
        val directorInput = field("Director (optional)")
        val runtimeInput = field("Runtime in minutes (optional)")
        runtimeInput.inputType = 2
        val introStartInput = field("Intro start time in seconds (optional)").apply { inputType = 2 }
        val introEndInput = field("Intro end time in seconds (optional)").apply { inputType = 2 }
        val recapStartInput = field("Recap start time in seconds (optional)").apply { inputType = 2 }
        val recapEndInput = field("Recap end time in seconds (optional)").apply { inputType = 2 }
        val contentWarningsInput = field("Content advisories (e.g. violence, smoking, faith-based themes)", true)
        val synopsisInput = field("Full synopsis", true)
        val genresInput = genreTextField()
        val ratingInput = field("Content rating (e.g. 13+)")
        val contentType = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                if (forceEpisode) listOf("Add Episode to This Series") else listOf("Movie", "Add Episode to This Series", "Movie Part", "Animation", "Sermon", "Course"))
        }
        val parentTitle = Spinner(this)
        val parentLabel = text("SELECT A SERIES FOR THIS EPISODE", 9f, muted, true).apply { setPadding(0, dp(7), 0, dp(4)) }
        val parentLoadStatus = text("Loading available parent titles…", 10f, muted)
        var refreshParentsButton: View? = null
        val introAsset = Spinner(this)
        val introAssets = mutableListOf<Pair<String,String>>()
        val recapAsset = Spinner(this)
        val recapAssets = mutableListOf<Pair<String,String>>()
        var preferredIntroId = savedDraft.optString("introAssetId")
        var preferredRecapId = savedDraft.optString("recapAssetId")
        var openingLibraryLoaded = false
        val recapStatus = text("No recap video selected.", 10f, muted)
        recapFileStatus = recapStatus
        val introAssetStatus = text("Loading intro library…", 10f, muted)
        val publisherIntroStatus = text("No creator intro video selected.", 10f, muted)
        publisherIntroFileStatus = publisherIntroStatus
        val seasonLabel = text("SELECT SEASON", 9f, muted, true).apply { setPadding(0, dp(7), 0, dp(4)) }
        val seasonPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Choose season"))
            isEnabled = false
        }
        val seasonCounts = mutableMapOf<String, Int>()
        val allParentTitles = linkedMapOf<String, String>()
        var parentsLoaded = false
        var seasonParentKey: String? = null
        val episodeInput = field("Episode number").apply { inputType = 2 }
        val partInput = field("Part number").apply { inputType = 2 }
        val episodeTitleInput = field("Episode / part title (optional)")
        val parentTitles = mutableListOf<Pair<String,String>>()
        var requestedReleaseAt: String? = null
        val releaseDateStatus = text("No preferred release date selected", 11f, muted)
        form.addView(text("NEW SUBMISSION", 10f, redSoft, true).apply { letterSpacing = .18f })
        form.addView(text("Tell us about your title.", 21f, white, true).apply { setPadding(0, dp(5), 0, dp(4)) })
        form.addView(text("Save a draft as you work, or upload your assets and send the complete package for review.", 11f, muted).apply {
            setLineSpacing(dp(2).toFloat(), 1f); setPadding(0, 0, 0, dp(13))
        })
        form.addView(text(if (forceEpisode) "ADD EPISODE TO SERIES" else "01  /  CONTENT STRUCTURE", 9f, redSoft, true).apply { setPadding(0, dp(8), 0, dp(5)) })
        if (!forceEpisode) {
            form.addView(text("CONTENT TYPE", 9f, muted, true).apply { setPadding(0, dp(7), 0, dp(4)) })
            val typeGroup=column()
            typeGroup.addView(contentType,LinearLayout.LayoutParams(-1,dp(52)))
            val confirmType=button("CONFIRM CONTENT TYPE",{persistSubmissionDraft?.invoke();guideRecord("creator.type","type-selected")},true)
            if(guidedSession?.current in creatorWalkthroughSteps.map{it.id}) typeGroup.addView(confirmType)
            form.addView(typeGroup)
            registerWalkthrough("creator.type",typeGroup,"Choose content type",walkthroughTip("creator.type").instruction)
        } else form.addView(text("This episode will be attached to the series you selected.", 11f, muted))
        form.addView(parentLabel)
        form.addView(parentTitle, LinearLayout.LayoutParams(-1, dp(52)))
        form.addView(parentLoadStatus)
        form.addView(seasonLabel)
        form.addView(seasonPicker, LinearLayout.LayoutParams(-1, dp(52)))
        listOf(episodeInput, partInput, episodeTitleInput).forEach { form.addView(it, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(7) }) }
        form.addView(text("OPTIONAL OPENING SEGMENTS", 10f, redSoft, true).apply { setPadding(0, dp(14), 0, dp(5)) })
        form.addView(text("Add a separate video or mark the start and end seconds within your main video. The official MANIFEST opening is separate.", 11f, muted))
        fun addOpeningGroup(label: String, help: String, asset: Spinner, fileStatus: TextView, pickerCode: Int,
                            start: EditText, end: EditText, clear: () -> Unit) {
            val group = column().apply {
                setBackground(surface(panelRaised, Color.rgb(78, 43, 46)))
                setPadding(dp(13), dp(12), dp(13), dp(12))
            }
            group.addView(text(label, 15f, white, true))
            group.addView(text(help, 11f, muted))
            group.addView(asset, LinearLayout.LayoutParams(-1, dp(52)))
            group.addView(button("CHOOSE SEPARATE " + label.uppercase(Locale.US) + " VIDEO", { chooseSubmissionFile(pickerCode, "video/*") }))
            group.addView(fileStatus)
            group.addView(button("REMOVE SELECTED FILE", { clear(); persistSubmissionDraft?.invoke() }))
            group.addView(text("TIMING IN MAIN VIDEO · SECONDS", 9f, redSoft, true).apply { setPadding(0, dp(12), 0, 0) })
            listOf(start, end).forEach { group.addView(it, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(7) }) }
            form.addView(group, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        addOpeningGroup("Recap", "Previously on… · Skip Recap appears at the top right.", recapAsset, recapStatus, recapPickerCode, recapStartInput, recapEndInput) {
            selectedRecapUri = null; recapStatus.tag = null; recapStatus.text = "No recap video selected."
        }
        addOpeningGroup("Intro", "Opening titles or theme · Skip Intro appears at the bottom left.", introAsset, publisherIntroStatus, publisherIntroPickerCode, introStartInput, introEndInput) {
            selectedPublisherIntroUri = null; publisherIntroStatus.tag = null; publisherIntroStatus.text = "No creator intro video selected."
        }
        form.addView(introAssetStatus)
        fun syncTypeFields() {
            val selectedType = contentType.selectedItem?.toString().orEmpty()
            val isSeriesEpisode = forceEpisode || selectedType == "Add Episode to This Series"
            val isMoviePart = selectedType == "Movie Part"
            val needsParent = isSeriesEpisode || isMoviePart
            parentLabel.text = if (isSeriesEpisode) "SELECT SERIES FOR THIS EPISODE" else "SELECT PARENT MOVIE FOR THIS PART"
            parentLabel.visibility = if (needsParent) View.VISIBLE else View.GONE
            parentTitle.visibility = if (needsParent) View.VISIBLE else View.GONE
            parentLoadStatus.visibility = if (needsParent) View.VISIBLE else View.GONE
            refreshParentsButton?.visibility = if (needsParent) View.VISIBLE else View.GONE
            parentTitle.isEnabled = needsParent
            seasonLabel.visibility = if (isSeriesEpisode) View.VISIBLE else View.GONE
            seasonPicker.visibility = if (isSeriesEpisode) View.VISIBLE else View.GONE
            episodeInput.visibility = if (isSeriesEpisode) View.VISIBLE else View.GONE
            partInput.visibility = if (isMoviePart) View.VISIBLE else View.GONE
            episodeTitleInput.visibility = if (needsParent) View.VISIBLE else View.GONE
            titleInput.hint = when {
                isSeriesEpisode -> "Episode title"
                selectedType == "Course" -> "Course title"
                else -> "Film / programme title"
            }
        }
        fun syncSeasonChoices() {
            val key = parentTitles.getOrNull(parentTitle.selectedItemPosition - 1)?.first
            val count = key?.let { seasonCounts[it] } ?: 0
            val oldSelection = if (key != null && key == seasonParentKey) seasonPicker.selectedItemPosition else 0
            val restored = if (key != null && key == preferredParent) preferredSeason else 0
            seasonParentKey = key
            seasonPicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
                listOf("Choose season") + (1..count).map { "Season $it" })
            seasonPicker.isEnabled = count > 0
            seasonPicker.setSelection((if (restored > 0) restored else oldSelection).coerceIn(0, count), false)
            if (key != null && key == preferredParent) { preferredParent = null; preferredSeason = 0 }
        }
        fun refreshParentOptions() {
            if (!parentsLoaded) return
            val episode = forceEpisode || contentType.selectedItem?.toString() == "Add Episode to This Series"
            val moviePart = contentType.selectedItem?.toString() == "Movie Part"
            val previous = parentTitles.getOrNull(parentTitle.selectedItemPosition - 1)?.first ?: preferredParent
            parentTitles.clear()
            parentTitles.addAll(allParentTitles.entries.filter {
                (episode && (it.key.startsWith("submission:") || it.key.startsWith("series:"))) ||
                (moviePart && it.key.startsWith("movie:"))
            }.sortedBy { it.value.lowercase(Locale.ROOT) }.map { it.key to it.value })
            val labels = listOf(if (episode) "Choose series" else "Choose parent movie") + parentTitles.map { (key, value) ->
                value + (if (key.startsWith("submission:")) " · Draft / pending" else "")
            }
            parentTitle.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            parentTitle.setSelection((parentTitles.indexOfFirst { it.first == previous } + 1).coerceAtLeast(0), false)
            parentTitle.minimumHeight = dp(52)
            parentLoadStatus.text = if (parentTitles.isEmpty()) {
                if (episode) "No series available. Create one in My Series first." else "No published movies available."
            } else if (episode) "Select your series, then choose its season." else "Select the parent movie."
            syncSeasonChoices()
        }
        fun loadParentTitles() {
            parentLoadStatus.text = "Refreshing parent titles…"
            thread {
                try {
                    val found = linkedMapOf<String, String>()
                    val counts = mutableMapOf<String, Int>()
                    val ownerFilter = if (isSuperAdmin) "" else "&publisher_id=eq.$userId"
                    val (seriesCode, seriesRaw) = request("/rest/v1/movie_submissions?select=id,title,movie_id,status,season_count&content_type=eq.series&archived_at=is.null&status=in.(draft,pending,approved)&order=title.asc&limit=500$ownerFilter")
                    if (seriesCode !in 200..299) throw Exception("Series submissions lookup failed ($seriesCode): " + seriesRaw.take(140))
                    val seriesRows = JSONArray(seriesRaw)
                    for (i in 0 until seriesRows.length()) {
                        val row = seriesRows.getJSONObject(i)
                        val submissionId = row.optString("id")
                        if (submissionId.isBlank()) continue
                        val publishedMovieId = row.optString("movie_id")
                        val key = if (publishedMovieId.isNotBlank() && publishedMovieId != "null") "series:" + publishedMovieId else "submission:" + submissionId
                        found[key] = row.optString("title", "Untitled series")
                        counts[key] = row.optInt("season_count", 1).coerceAtLeast(1)
                    }
                    // Administrators can also add episodes to older catalogue-only series.
                    if (isSuperAdmin) {
                        val (publishedSeriesCode, publishedSeriesRaw) = request("/rest/v1/movies?select=id,title&content_type=eq.series&archived_at=is.null&order=title.asc&limit=500")
                        if (publishedSeriesCode !in 200..299) throw Exception("Published series lookup failed ($publishedSeriesCode)")
                        val publishedSeriesRows = JSONArray(publishedSeriesRaw)
                        val legacyKeys = mutableSetOf<String>()
                        for (i in 0 until publishedSeriesRows.length()) {
                            val row = publishedSeriesRows.getJSONObject(i)
                            val id = row.optString("id")
                            val key = "series:" + id
                            if (id.isNotBlank() && !found.containsKey(key)) {
                                found[key] = row.optString("title", "Untitled series")
                                counts[key] = 1
                                legacyKeys.add(key)
                            }
                        }
                        if (legacyKeys.isNotEmpty()) {
                            val (episodeCode, episodeRaw) = request("/rest/v1/movies?select=parent_content_id,season_number&content_type=eq.episode&order=season_number.desc.nullslast&limit=1000")
                            if (episodeCode in 200..299) {
                                val episodes = JSONArray(episodeRaw)
                                for (i in 0 until episodes.length()) {
                                    val row = episodes.getJSONObject(i)
                                    val key = "series:" + row.optString("parent_content_id")
                                    if (key in legacyKeys) counts[key] = maxOf(counts[key] ?: 1, row.optInt("season_number", 1))
                                }
                            }
                        }
                    }
                    if (!forceEpisode) {
                        val (movieCode, movieRaw) = request("/rest/v1/movies?select=id,title&content_type=eq.movie&is_published=eq.true&order=title.asc&limit=500")
                        if (movieCode !in 200..299) throw Exception("Movie lookup failed ($movieCode): " + movieRaw.take(140))
                        val movieRows = JSONArray(movieRaw)
                        for (i in 0 until movieRows.length()) {
                            val row = movieRows.getJSONObject(i)
                            val id = row.optString("id")
                            if (id.isNotBlank()) found["movie:" + id] = row.optString("title", "Untitled movie")
                        }
                    }
                    runOnUiThread {
                        allParentTitles.clear()
                        allParentTitles.putAll(found)
                        seasonCounts.clear()
                        seasonCounts.putAll(counts)
                        parentsLoaded = true
                        refreshParentOptions()
                        syncTypeFields()
                    }
                } catch (e: Exception) {
                    runOnUiThread { parentLoadStatus.text = "Could not load parent titles: " + friendlyErrorMessage(e, "Please refresh and try again.") }
                }
                try {
                    val (introCode, introRaw) = request("/rest/v1/video_intros?select=id,title,intro_kind&is_active=eq.true&intro_kind=neq.brand&order=title.asc&limit=200")
                    if (introCode !in 200..299) throw Exception("Intro library unavailable")
                    val introRows = JSONArray(introRaw)
                    val introFound = mutableListOf<Pair<String,String>>()
                    val recapFound = mutableListOf<Pair<String,String>>()
                    for (i in 0 until introRows.length()) {
                        val row = introRows.getJSONObject(i)
                        val id = row.optString("id")
                        if (id.isNotBlank()) {
                            val item = id to row.optString("title")
                            if (row.optString("intro_kind") == "recap") recapFound.add(item) else introFound.add(item)
                        }
                    }
                    runOnUiThread {
                        openingLibraryLoaded = false
                        introAssets.clear()
                        introAssets.addAll(introFound)
                        recapAssets.clear()
                        recapAssets.addAll(recapFound)
                        introAsset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
                            listOf("No separate intro") + introAssets.map { it.second })
                        recapAsset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
                            listOf("No separate recap") + recapAssets.map { it.second })
                        introAsset.setSelection((introAssets.indexOfFirst { it.first == preferredIntroId } + 1).coerceAtLeast(0))
                        recapAsset.setSelection((recapAssets.indexOfFirst { it.first == preferredRecapId } + 1).coerceAtLeast(0))
                        openingLibraryLoaded = true
                        introAssetStatus.text = "Opening library: ${recapAssets.size} recap(s), ${introAssets.size} intro(s)."
                    }
                } catch (_: Exception) {
                    runOnUiThread { introAssetStatus.text = "Optional intro library unavailable. You can still submit your title." }
                }
            }
        }
        refreshParentsButton = button("REFRESH SERIES / MOVIE PARTS", { loadParentTitles() }, false)
        form.addView(refreshParentsButton)
        loadParentTitles()
        form.addView(text("02  /  TITLE DETAILS", 9f, redSoft, true).apply { setPadding(0, dp(16), 0, dp(2)) })
        form.addView(text("Add the information viewers will see on MANIFEST.", 11f, muted).apply { setPadding(0, 0, 0, dp(4)) })
        val guideMetadata=column()
        listOf(titleInput, producerInput, directorInput, runtimeInput, contentWarningsInput, synopsisInput, genresInput, ratingInput).forEach { input ->
            guideMetadata.addView(input, LinearLayout.LayoutParams(-1, if (input === synopsisInput || input === contentWarningsInput) dp(96) else dp(52)).apply { topMargin = dp(9) })
        }
        if(guidedSession?.current in creatorWalkthroughSteps.map{it.id}) {
            val confirmMetadata=button("REVIEW & VALIDATE METADATA",{
                if(titleInput.text.isBlank() || producerInput.text.isBlank() || synopsisInput.text.isBlank() || StudioGenreText.parse(genresInput.text.toString()).isEmpty()) {
                    Toast.makeText(this,"Enter title, producer, synopsis and at least one genre.",Toast.LENGTH_LONG).show()
                } else {persistSubmissionDraft?.invoke();guideRecord("creator.metadata","metadata-validated")}
            },true)
            guideMetadata.addView(confirmMetadata)
        }
        form.addView(guideMetadata)
        registerWalkthrough("creator.metadata",guideMetadata,"Enter title details",walkthroughTip("creator.metadata").instruction)
        syncTypeFields()
        contentType.post { syncTypeFields() }
        posterFileStatus = text("No cover artwork selected · 2:3 portrait · 1000×1500 recommended", 11f, muted)
        backdropFileStatus = text("No featured backdrop selected · 16:9 landscape · 1920×1080 recommended", 11f, muted)
        videoFileStatus = text("No video selected", 11f, muted)
        form.addView(text("03  /  RELEASE & MEDIA", 9f, redSoft, true).apply { setPadding(0, dp(16), 0, dp(7)) })
        form.addView(text("MANIFEST is landscape-first for full-length titles. Portrait or square uploads for films and episodes are automatically converted to 16:9 landscape with padding as needed to keep the complete original picture visible. Shorts stay portrait.", 11f, muted).apply { setPadding(0, 0, 0, dp(5)) })
        form.addView(text("PREFERRED RELEASE DATE · AT LEAST 7 DAYS AHEAD", 9f, muted, true).apply { setPadding(0, dp(10), 0, dp(3)) })
        form.addView(text("Choose eight days or later so there is enough time to finish uploading before the seven-day review window.", 11f, muted))
        form.addView(button("CHOOSE PREFERRED RELEASE DATE", {
            val today = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 8) }
            DatePickerDialog(this, { _, year, month, day ->
                val chosen = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year); set(Calendar.MONTH, month); set(Calendar.DAY_OF_MONTH, day)
                    set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }
                requestedReleaseAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(chosen.time)
                releaseDateStatus.text = "Requested: " + SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(chosen.time) + " (12:00 local time)"
            }, today.get(Calendar.YEAR), today.get(Calendar.MONTH), today.get(Calendar.DAY_OF_MONTH)).apply {
                datePicker.minDate = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_YEAR, 8)
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }.show()
        }))
        form.addView(releaseDateStatus)
        form.addView(text("REQUIRED IMAGE 1 · POSTER ARTWORK · WITH TITLE", 11f, redSoft, true).apply { setPadding(0, dp(12), 0, dp(3)) })
        form.addView(text("Portrait 2:3 · Recommended size: 1000 × 1500 px · JPG, PNG or WebP · Max 10 MB. The movie/series title must appear on this artwork.", 10f, muted))
        val guidePoster = button("CHOOSE POSTER ARTWORK (REQUIRED)", { chooseSubmissionFile(posterPickerCode, "image/*") })
        addFeatureGuide(form, "choose-poster", "Poster artwork", "Choose portrait artwork (2:3) with the title. The featured backdrop is a separate, landscape image without text.", "Select an image with the highlighted picker. Nothing is uploaded yet.", guidePoster)
        form.addView(guidePoster)
        form.addView(posterFileStatus)
        form.addView(text("REQUIRED IMAGE 2 · FEATURED BACKDROP · NO TITLE", 11f, redSoft, true).apply { setPadding(0, dp(12), 0, dp(3)) })
        form.addView(text("Landscape 16:9 · Recommended size: 1920 × 1080 px · JPG, PNG or WebP · Max 10 MB. Do NOT place the movie/series title or text on this image.", 10f, muted))
        val guideBackdrop=button("CHOOSE FEATURED BACKDROP (REQUIRED)", { chooseSubmissionFile(backdropPickerCode, "image/*") })
        form.addView(guideBackdrop)
        form.addView(backdropFileStatus)
        val guideVideo = button("CHOOSE VIDEO FILE", { chooseSubmissionFile(videoPickerCode, "video/*") })
        addFeatureGuide(form, "choose-video", "Attach the main video", "Choose your prepared full-length landscape video. Portrait formats are intended for Shorts; Analyst can prepare a separate landscape MP4.", "Select a video with the highlighted picker. Nothing is submitted automatically.", guideVideo)
        form.addView(guideVideo)
        form.addView(videoFileStatus)
        registerWalkthrough("creator.video",guideVideo,"Attach main video",walkthroughTip("creator.video").instruction)
        registerWalkthrough("creator.banners",guidePoster,"Artwork 1 of 2 · Poster","Choose a portrait poster with the title. When it validates, the guide will highlight your separate backdrop."){guidedSession?.has("poster-validated")==false}
        registerWalkthrough("creator.banners",guideBackdrop,"Artwork 2 of 2 · Backdrop","Choose a landscape image without title/text. Once both images are validated, Continue appears in the guide bar."){guidedSession?.has("poster-validated")==true}
        form.addView(text("OPTIONAL TRAILER", 11f, redSoft, true).apply { setPadding(0, dp(12), 0, dp(3)) })
        form.addView(text("Upload your finished promotional trailer. It will be reviewed with this title before viewers can watch it.", 11f, muted))
        val trailerStatus = text("No trailer selected", 11f, muted)
        trailerFileStatus = trailerStatus
        form.addView(button("CHOOSE TRAILER VIDEO", { chooseSubmissionFile(trailerPickerCode, "video/*") }))
        form.addView(trailerStatus)
        form.addView(button("REMOVE TRAILER SELECTION", {
            selectedTrailerUri = null; trailerStatus.tag = null; trailerStatus.text = "No trailer selected"; persistSubmissionDraft?.invoke()
        }, true))
        form.addView(text("OPTIONAL VIDEO QUALITIES", 9f, redSoft, true).apply { setPadding(0, dp(14), 0, dp(3)) })
        val renditionStatus = mutableMapOf<String, TextView>()
        renditionPickerCodes.forEach { (quality, code) ->
            val label = text("$quality: not added", 10f, muted)
            renditionStatus[quality] = label
            form.addView(button("ADD $quality VERSION", { chooseSubmissionFile(code, "video/*") }))
            form.addView(label)
        }
        form.addView(text("SUBTITLE TRACKS · SRT OR WEBVTT", 9f, redSoft, true).apply { setPadding(0, dp(14), 0, dp(3)) })
        form.addView(text("Upload subtitles for this movie or episode. Analyst exports both .srt and .vtt; SRT files are converted to WebVTT automatically so the Viewer can play them.", 10f, muted).apply { setPadding(0, 0, 0, dp(5)) })
        submissionSubtitleStatusViews.clear()
        subtitlePickerCodes.forEach { (language, code) ->
            val label = text("$language subtitles: not added", 10f, muted)
            submissionSubtitleStatusViews[language] = label
            form.addView(button("UPLOAD $language SUBTITLES (.SRT / .VTT)", { chooseSubmissionFile(code, "*/*") }))
            form.addView(label)
        }
        form.addView(text("OPTIONAL ALTERNATE AUDIO (FULL VIDEO FILES)", 9f, redSoft, true).apply { setPadding(0, dp(14), 0, dp(3)) })
        val audioStatus = mutableMapOf<String, TextView>()
        audioPickerCodes.forEach { (language, code) ->
            val label = text("$language audio: not added", 10f, muted)
            audioStatus[language] = label
            form.addView(button("ADD $language AUDIO", { chooseSubmissionFile(code, "video/*") }))
            form.addView(label)
        }
        form.addView(text("Artwork: max 10 MB. Video: max 50 MB per file on the current Free-plan setup. Large full-length films are not supported on this limit.", 10f, muted))
        // Restore saved text and document selections when the creator returns to this form.
        titleInput.setText(savedDraft.optString("title"))
        producerInput.setText(savedDraft.optString("producer"))
        directorInput.setText(savedDraft.optString("director"))
        runtimeInput.setText(savedDraft.optString("runtime"))
        introStartInput.setText(savedDraft.optString("introStart"))
        introEndInput.setText(savedDraft.optString("introEnd"))
        recapStartInput.setText(savedDraft.optString("recapStart"))
        recapEndInput.setText(savedDraft.optString("recapEnd"))
        contentWarningsInput.setText(savedDraft.optJSONArray("contentWarnings")?.let { a -> (0 until a.length()).joinToString("\n") { a.optString(it) } } ?: savedDraft.optString("contentWarnings"))
        synopsisInput.setText(savedDraft.optString("synopsis"))
        genresInput.setText(savedDraft.optString("genres"))
        ratingInput.setText(savedDraft.optString("rating"))
        episodeInput.setText(savedDraft.optString("episode"))
        partInput.setText(savedDraft.optString("part"))
        episodeTitleInput.setText(savedDraft.optString("episodeTitle"))
        val restoredType = savedDraft.optInt("contentType", 0).coerceIn(0, contentType.count - 1)
        contentType.setSelection(if (forceEpisode) 0 else if (restoredType == 1 && !savedDraft.has("parentKey")) 0 else restoredType)
        syncTypeFields()
        requestedReleaseAt = savedDraft.optString("releaseAt").takeIf { it.isNotBlank() }
        if (!requestedReleaseAt.isNullOrBlank()) releaseDateStatus.text = "Preferred release date restored."
        fun restoreUri(value: String): Uri? = runCatching {
            // A document reference is enough to restore a draft. Do not open media
            // providers or native codecs while rebuilding the screen.
            if (value.isBlank()) null else Uri.parse(value)
        }.getOrNull()
        selectedPosterUri = restoreUri(savedDraft.optString("posterUri"))
        selectedBackdropUri = restoreUri(savedDraft.optString("backdropUri"))
        selectedVideoUri = restoreUri(savedDraft.optString("videoUri"))
        selectedTrailerUri = restoreUri(savedDraft.optString("trailerUri"))
        selectedTrailerUri?.let { showPickedFile(it, trailerFileStatus, video = true) }
        selectedPublisherIntroUri = restoreUri(savedDraft.optString("publisherIntroUri"))
        selectedRecapUri = restoreUri(savedDraft.optString("recapUri"))
        selectedRecapUri?.let { showPickedFile(it, recapStatus, video = true) }
        selectedPosterUri?.let { showPickedFile(it, posterFileStatus) }
        selectedBackdropUri?.let { showPickedFile(it, backdropFileStatus) }
        selectedVideoUri?.let { showPickedFile(it, videoFileStatus, video = true) }
        selectedPublisherIntroUri?.let { showPickedFile(it, publisherIntroStatus, video = true) }
        // Track selections belong to this form; never leak a previous episode\u2019s subtitle into another title.
        subtitleUris.clear()
        subtitlePickerCodes.keys.forEach { language ->
            restoreUri(savedDraft.optString("subtitleUri_$language"))?.let { uri ->
                subtitleUris[language] = uri
                showPickedFile(uri, submissionSubtitleStatusViews[language], prefix = "$language subtitles selected: ")
            }
        }
        fun persistDraftNow() {
            val snapshot = JSONObject()
                .put("title", titleInput.text.toString()).put("producer", producerInput.text.toString())
                .put("director", directorInput.text.toString()).put("runtime", runtimeInput.text.toString())
                .put("introStart", introStartInput.text.toString()).put("introEnd", introEndInput.text.toString())
                .put("recapStart", recapStartInput.text.toString()).put("recapEnd", recapEndInput.text.toString())
                .put("introAssetId", if (openingLibraryLoaded) introAssets.getOrNull(introAsset.selectedItemPosition - 1)?.first.orEmpty() else preferredIntroId)
                .put("recapAssetId", if (openingLibraryLoaded) recapAssets.getOrNull(recapAsset.selectedItemPosition - 1)?.first.orEmpty() else preferredRecapId)
                .put("recapUri", selectedRecapUri?.toString().orEmpty())
                .put("contentWarnings", contentWarningsInput.text.toString()).put("synopsis", synopsisInput.text.toString()).put("genres", genresInput.text.toString())
                .put("rating", ratingInput.text.toString()).put("season", if (parentsLoaded) seasonPicker.selectedItemPosition.coerceAtLeast(0) else preferredSeason)
                .put("parentKey", (if (parentsLoaded) parentTitles.getOrNull(parentTitle.selectedItemPosition - 1)?.first else preferredParent).orEmpty())
                .put("episode", episodeInput.text.toString()).put("part", partInput.text.toString())
                .put("episodeTitle", episodeTitleInput.text.toString()).put("contentType", contentType.selectedItemPosition)
                .put("releaseAt", requestedReleaseAt.orEmpty())
                .put("posterUri", selectedPosterUri?.toString().orEmpty())
                .put("backdropUri", selectedBackdropUri?.toString().orEmpty())
                .put("videoUri", selectedVideoUri?.toString().orEmpty())
                .put("trailerUri", selectedTrailerUri?.toString().orEmpty())
                .put("publisherIntroUri", selectedPublisherIntroUri?.toString().orEmpty())
            subtitleUris.forEach { (language, uri) -> snapshot.put("subtitleUri_$language", uri.toString()) }
            workDraftPrefs.edit().putString(draftKey, snapshot.toString()).apply()
        }
        persistSubmissionDraft = { persistDraftNow() }
        listOf(titleInput, producerInput, directorInput, runtimeInput, introStartInput, introEndInput, recapStartInput, recapEndInput,
            contentWarningsInput, synopsisInput, genresInput, ratingInput, episodeInput, partInput, episodeTitleInput).forEach { input ->
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { persistDraftNow() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        listOf(introAsset, recapAsset).forEach { spinner ->
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (openingLibraryLoaded) {
                        preferredIntroId = introAssets.getOrNull(introAsset.selectedItemPosition - 1)?.first.orEmpty()
                        preferredRecapId = recapAssets.getOrNull(recapAsset.selectedItemPosition - 1)?.first.orEmpty()
                        persistDraftNow()
                    }
                }
            }
        }
        contentType.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                syncTypeFields()
                refreshParentOptions()
                persistDraftNow()
            }
        }
        parentTitle.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (seasonParentKey != parentTitles.getOrNull(parentTitle.selectedItemPosition - 1)?.first) syncSeasonChoices()
                if (parentsLoaded) persistDraftNow()
            }
        }
        seasonPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { if (parentsLoaded) persistDraftNow() }
        }
        val status = text("", 12f, red)
        form.addView(status)
        lateinit var submissionButtons: List<TextView>
        submissionButtons = listOf(
            button("SAVE METADATA DRAFT", {
                saveNativeSubmission(titleInput, producerInput, directorInput, runtimeInput, introStartInput, introEndInput, recapStartInput, recapEndInput, contentWarningsInput, synopsisInput, genresInput, ratingInput, status, false, requestedReleaseAt, contentType, parentTitle, parentTitles, introAsset, introAssets, recapAsset, recapAssets, seasonPicker, episodeInput, partInput, episodeTitleInput, submissionButtons, draftKey, forceEpisode)
            }),
            button("UPLOAD & SUBMIT FOR REVIEW", {
                fun submitIntentionally() { saveNativeSubmission(titleInput, producerInput, directorInput, runtimeInput, introStartInput, introEndInput, recapStartInput, recapEndInput, contentWarningsInput, synopsisInput, genresInput, ratingInput, status, true, requestedReleaseAt, contentType, parentTitle, parentTitles, introAsset, introAssets, recapAsset, recapAssets, seasonPicker, episodeInput, partInput, episodeTitleInput, submissionButtons, draftKey, forceEpisode) }
                if(guidedSession?.current=="creator.submit") AlertDialog.Builder(this).setTitle("Submit this real title?").setMessage("Only continue if you intend to send this content for MANIFEST review.").setNegativeButton("Cancel",null).setPositiveButton("Submit"){_,_->submitIntentionally()}.show() else submitIntentionally()
            }, true)
        )
        form.addView(submissionButtons[0])
        form.addView(submissionButtons[1])
        content.addView(form)
        if(guidedSession?.current=="creator.create") {
            val startDraft=button("SAVE LOCAL GUIDE DRAFT",{persistSubmissionDraft?.invoke();guideRecord("creator.create","draft-created")},true)
            form.addView(startDraft,0)
            registerWalkthrough("creator.create",startDraft,"Start a draft","Tap Save local guide draft. Nothing is submitted.")
        }
        registerWalkthrough("creator.submit",submissionButtons[1],"Submit for review",walkthroughTip("creator.submit").instruction)
    }

    private fun createSeriesDraft(onCreated: (String, String) -> Unit) {
        val poster = selectedSeriesPosterUri
        val backdrop = selectedSeriesBackdropUri
        if (poster == null || backdrop == null) {
            Toast.makeText(this, "Both images are required: poster WITH title (1000 × 1500 px, 2:3) and featured backdrop WITHOUT title (1920 × 1080 px, 16:9). Select both before creating the series.", Toast.LENGTH_LONG).show()
            return
        }
        val posterMime = fileMime(poster) ?: ""
        val backdropMime = fileMime(backdrop) ?: ""
        if (posterMime !in listOf("image/jpeg", "image/png", "image/webp") || fileSize(poster) > 10L * 1024 * 1024) {
            Toast.makeText(this, "Poster artwork must be JPG, PNG or WebP and no larger than 10 MB.", Toast.LENGTH_LONG).show()
            return
        }
        if (backdropMime !in listOf("image/jpeg", "image/png", "image/webp") || fileSize(backdrop) > 10L * 1024 * 1024) {
            Toast.makeText(this, "Featured backdrop must be JPG, PNG or WebP and no larger than 10 MB.", Toast.LENGTH_LONG).show()
            return
        }
        val wrap = column().apply { setPadding(dp(8), dp(6), dp(8), dp(6)) }
        fun input(hintText: String, multiline: Boolean = false) = EditText(this).apply {
            hint = hintText; setTextColor(white); setHintTextColor(muted)
            setPadding(dp(12), dp(10), dp(12), dp(10)); setBackground(surface(panelRaised))
            if (multiline) { minLines = 3; gravity = Gravity.TOP } else setSingleLine(true)
        }
        val seriesTitle = input("Series title")
        val producer = input("Producer / studio")
        val synopsis = input("Series synopsis", true)
        val genresInput = genreTextField()
        wrap.addView(text("CREATE A SERIES TITLE", 10f, redSoft, true))
        wrap.addView(text("Set up the series before uploading individual episodes.", 11f, muted))
        wrap.addView(seriesTitle); wrap.addView(producer); wrap.addView(synopsis)
        wrap.addView(genresInput, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })
        wrap.addView(text("NUMBER OF SEASONS", 10f, muted, true))
        val seasonCountPicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                (1..100).map { "$it season" + if (it == 1) "" else "s" })
        }
        wrap.addView(seasonCountPicker, LinearLayout.LayoutParams(-1, dp(52)))
        val dialog = AlertDialog.Builder(this).setTitle("New series")
            .setView(ScrollView(this).apply { addView(wrap) }).setNegativeButton("Cancel", null)
            .setPositiveButton("CREATE SERIES", null).create()
        dialog.setOnShowListener {
            val submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            submit.setOnClickListener {
                if (seriesCreationInProgress) return@setOnClickListener
                val name = seriesTitle.text.toString().trim()
                val producerName = producer.text.toString().trim()
                if (name.isBlank() || producerName.isBlank()) {
                    Toast.makeText(this, "Series title and producer are required.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val selectedSeasonCount = seasonCountPicker.selectedItemPosition + 1
                val typedGenres = StudioGenreText.parse(genresInput.text.toString())
                rememberGenres(typedGenres)
                seriesCreationInProgress = true
                submit.isEnabled = false
                submit.text = "SUBMITTING…"
                thread {
                    try {
                        val payload = JSONObject()
                            .put("publisher_id", userId)
                            .put("title", name)
                            .put("producer", producerName)
                            .put("synopsis", synopsis.text.toString().trim())
                            .put("description", synopsis.text.toString().trim())
                            .put("genres", JSONArray(typedGenres))
                            .put("cast_names", JSONArray())
                            .put("content_warnings", JSONArray())
                            .put("content_type", "series")
                            .put("season_count", selectedSeasonCount)
                            .put("status", "draft")
                            .put("playback_sources", JSONArray())
                            .put("subtitle_tracks", JSONArray())
                            .put("audio_tracks", JSONArray())
                        val (createdCode, createdRaw) = request("/rest/v1/movie_submissions?select=id", "POST", payload)
                        if (createdCode !in 200..299) throw Exception("Could not create series: " + createdRaw.take(180))
                        val id = JSONArray(createdRaw).getJSONObject(0).getString("id")
                        val basePath = "$userId/studio/$id"
                        val extension = when (posterMime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                        val (uploadCode, uploadRaw) = uploadStudioObject(poster, "$basePath/poster.$extension", posterMime)
                        if (uploadCode !in 200..299) throw Exception("Series poster upload failed: " + uploadRaw.take(160))
                        val backdropExtension = when (backdropMime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                        val backdropPath = "$basePath/backdrop.$backdropExtension"
                        val (backdropCode, backdropRaw) = uploadStudioObject(backdrop, backdropPath, backdropMime)
                        if (backdropCode !in 200..299) throw Exception("Series featured backdrop upload failed: " + backdropRaw.take(160))
                        finishSubmissionForReview(id, JSONObject().put("poster_path", "$basePath/poster.$extension").put("backdrop_path", backdropPath).put("status", "pending"))
                        runOnUiThread {
                            seriesCreationInProgress = false
                            submit.text = "SUBMITTED ✓"
                            selectedSeriesPosterUri = null
                            selectedSeriesBackdropUri = null
                            seriesCoverStatus?.text = "No series poster selected."
                            seriesBackdropStatus?.text = "No series backdrop selected."
                            dialog.dismiss()
                            onCreated(id, name)
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            seriesCreationInProgress = false
                            submit.isEnabled = true
                            submit.text = "CHECK MY SUBMISSIONS"
                            submit.setOnClickListener { dialog.dismiss(); openTab("My Submissions") }
                            Toast.makeText(this, friendlyErrorMessage(e, "We couldn't confirm that the series was created. Check My Submissions before trying again."), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun chooseSubmissionFile(requestCode: Int, mime: String) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        // Save the draft before Android backgrounds or recreates this activity.
        persistSubmissionDraft?.invoke()
        pickerDraftKey = activeSubmissionDraftKey
        try {
            startActivityForResult(intent, requestCode)
        } catch (failure: Exception) {
            pickerDraftKey = null
            Toast.makeText(this, "Could not open the file picker. Please try again.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated by Android, retained for compatibility with the current minimal Activity project")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == shortSubmissionCode) {
            if (resultCode == RESULT_OK) showSubmissionSuccess(data?.getStringExtra("short_submission_title").orEmpty())
            return
        }
        if (requestCode == generatedTrailerCode) {
            if (resultCode == RESULT_OK) {
                val path = data?.getStringExtra("trailer_cache_path")
                if (!path.isNullOrBlank()) {
                    val file = runCatching { File(path).canonicalFile }.getOrNull()
                    if (file != null && file.isFile && file.parentFile == cacheDir.canonicalFile && file.name.startsWith("oa-trailer-") && file.name.endsWith(".mp4")) {
                        chooseTrailerDestination(Uri.fromFile(file))
                    } else Toast.makeText(this, "Generated trailer file was not found.", Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        val targetDraft = pickerDraftKey
        pickerDraftKey = null
        if (resultCode != RESULT_OK) {
            if (requestCode == replaceFeaturedBackdropPickerCode) featuredBackdropTarget = null
            return
        }
        val uri = data?.data ?: return
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        // Android can deliver the picker result before the restored activity has
        // finished verifying its session and rendering the submission form.
        val draftField = when (requestCode) {
            videoPickerCode -> "videoUri"
            trailerPickerCode -> "trailerUri"
            posterPickerCode -> "posterUri"
            backdropPickerCode -> "backdropUri"
            publisherIntroPickerCode -> "publisherIntroUri"
            recapPickerCode -> "recapUri"
            else -> subtitlePickerCodes.entries.firstOrNull { it.value == requestCode }?.let { "subtitleUri_" + it.key }
        }
        if (targetDraft != null && draftField != null && targetDraft != activeSubmissionDraftKey) {
            val snapshot = runCatching { JSONObject(workDraftPrefs.getString(targetDraft, "{}") ?: "{}") }.getOrDefault(JSONObject())
            workDraftPrefs.edit().putString(targetDraft, snapshot.put(draftField, uri.toString()).toString()).apply()
            return
        }
        editMediaPickerCodes.entries.firstOrNull { it.value == requestCode }?.let { entry ->
            val callback = editMediaPickerResult
            if (callback != null) callback(entry.key, uri)
            else Toast.makeText(this, "The editor was closed. Reopen it and select the file again.", Toast.LENGTH_LONG).show()
            return
        }
        if (requestCode == replaceFeaturedBackdropPickerCode) {
            val target = featuredBackdropTarget
            featuredBackdropTarget = null
            if (target != null) replaceFeaturedBackdrop(target.first, target.second, uri)
            return
        } else if (requestCode == seriesPosterPickerCode) {
            selectedSeriesPosterUri = uri
            showPickedFile(uri, seriesCoverStatus)
            return
        } else if (requestCode == seriesBackdropPickerCode) {
            selectedSeriesBackdropUri = uri
            showPickedFile(uri, seriesBackdropStatus)
            return
        } else if (requestCode == recapPickerCode) {
            selectedRecapUri = uri
            showPickedFile(uri, recapFileStatus, video = true)
        } else if (requestCode == publisherIntroPickerCode) {
            selectedPublisherIntroUri = uri
            showPickedFile(uri, publisherIntroFileStatus, video = true)
        } else if (requestCode == backdropPickerCode) {
            selectedBackdropUri = uri
            if (::backdropFileStatus.isInitialized) showPickedFile(uri, backdropFileStatus)
            validateWalkthroughMedia(uri,"creator.banners","backdrop-validated",false)
        } else if (requestCode == posterPickerCode) {
            selectedPosterUri = uri
            if (::posterFileStatus.isInitialized) showPickedFile(uri, posterFileStatus)
            completeFeatureGuide("choose-poster")
            validateWalkthroughMedia(uri,"creator.banners","poster-validated",false)
        } else if (requestCode == trailerPickerCode) {
            selectedTrailerUri = uri
            showPickedFile(uri, trailerFileStatus, video = true)
        } else if (requestCode == videoPickerCode) {
            selectedVideoUri = uri
            // No metadata retriever, frame decode, file copy or preview on selection.
            // Validate orientation later, when the user explicitly submits.
            if (::videoFileStatus.isInitialized) showPickedFile(uri, videoFileStatus, video = true)
            completeFeatureGuide("choose-video")
            validateWalkthroughMedia(uri,"creator.video","video-validated",true)
        } else if (requestCode == brandIntroPickerCode) {
            selectedBrandIntroUri = uri
            showPickedFile(uri, brandIntroFileStatus, video = true)
        } else {
            renditionPickerCodes.entries.firstOrNull { it.value == requestCode }?.let { renditionUris[it.key] = uri }
            subtitlePickerCodes.entries.firstOrNull { it.value == requestCode }?.let {
                subtitleUris[it.key] = uri
                showPickedFile(uri, submissionSubtitleStatusViews[it.key], prefix = it.key + " subtitles selected: ")
            }
            audioPickerCodes.entries.firstOrNull { it.value == requestCode }?.let { audioUris[it.key] = uri }
            if (::posterFileStatus.isInitialized) {
                val selected = renditionPickerCodes.entries.firstOrNull { it.value == requestCode }?.key
                    ?: subtitlePickerCodes.entries.firstOrNull { it.value == requestCode }?.key
                    ?: audioPickerCodes.entries.firstOrNull { it.value == requestCode }?.key
                if (selected != null) Toast.makeText(this, "$selected track selected.", Toast.LENGTH_SHORT).show()
            }
        }
        persistSubmissionDraft?.invoke()
    }

    private fun chooseTrailerDestination(uri: Uri) {
        if (!isCreator && !isSuperAdmin) { Toast.makeText(this, "Creator or admin access required.", Toast.LENGTH_LONG).show(); return }
        thread {
            try {
                val owner = if (isSuperAdmin) "" else "&publisher_id=eq.$userId"
                val result = request("/rest/v1/movie_submissions?select=id,title,status,content_type&archived_at=is.null&order=created_at.desc&limit=200$owner")
                if (result.first !in 200..299) throw Exception(friendlyBackendMessage(result.second, "Could not load your titles."))
                val rows = JSONArray(result.second)
                val titles = (0 until rows.length()).map { rows.getJSONObject(it) }
                runOnUiThread {
                    if (titles.isEmpty()) {
                        Toast.makeText(this, "Create or submit your film or series first. You can save the trailer from Trailer AI.", Toast.LENGTH_LONG).show()
                        return@runOnUiThread
                    }
                    AlertDialog.Builder(this).setTitle("Choose trailer destination")
                        .setItems(titles.map { it.optString("title") + " · " + it.optString("content_type") + " · " + it.optString("status") }.toTypedArray()) { _, index ->
                            val target = titles[index]
                            AlertDialog.Builder(this).setTitle(if (isSuperAdmin) "Approve and attach trailer?" else "Submit trailer for review?")
                                .setMessage("Attach this reviewed trailer to " + target.optString("title") + ". The main content release schedule remains unchanged.")
                                .setNegativeButton("Cancel", null).setPositiveButton(if (isSuperAdmin) "Approve and attach" else "Submit for approval") { _, _ ->
                                    val progress = text("Preparing trailer upload…", 12f, muted).apply { setPadding(dp(20), dp(18), dp(20), dp(18)) }
                                    val dialog = AlertDialog.Builder(this).setTitle("Trailer upload").setView(progress).setCancelable(false).create()
                                    dialog.show()
                                    thread {
                                        try {
                                            val prepared = compressVideoForUpload(uri, progress, fitLandscape = true)
                                            val path = "$userId/studio/${target.optString("id")}/trailer-ai-${java.util.UUID.randomUUID()}.mp4"
                                            val uploaded = try { uploadStudioObject(prepared, path, "video/mp4") }
                                                finally { if (prepared != uri) prepared.path?.let { File(it).delete() } }
                                            if (uploaded.first !in 200..299) throw Exception(friendlyBackendMessage(uploaded.second, "Trailer upload failed."))
                                            runOnUiThread { progress.text = "Confirming trailer submission…" }
                                            val payload = JSONObject().put("p_submission_id", target.optString("id")).put("p_movie_id", JSONObject.NULL)
                                                .put("p_changes", JSONObject().put("trailer_path", path))
                                            val confirmed = request("/rest/v1/rpc/studio_edit_existing_content", "POST", payload)
                                            if (confirmed.first !in 200..299 || !runCatching { JSONObject(confirmed.second).optBoolean("saved") }.getOrDefault(false))
                                                throw Exception(friendlyBackendMessage(confirmed.second, "Trailer could not be confirmed."))
                                            runOnUiThread {
                                                dialog.dismiss()
                                                Toast.makeText(this, if (isSuperAdmin) "Trailer approved and attached." else "Trailer submitted for administrator approval.", Toast.LENGTH_LONG).show()
                                                openTab(if (isSuperAdmin) "Library" else "My Submissions")
                                            }
                                        } catch (e: Exception) { runOnUiThread {
                                            dialog.dismiss()
                                            AlertDialog.Builder(this).setTitle("Trailer not confirmed").setMessage(friendlyErrorMessage(e, "Upload or submission failed. Your generated trailer is retained."))
                                                .setNegativeButton("Close", null).setPositiveButton("Retry") { _, _ -> chooseTrailerDestination(uri) }.show()
                                        } }
                                    }
                                }.show()
                        }.setNegativeButton("Cancel", null).show()
                }
            } catch (e: Exception) { runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not choose a trailer title."), Toast.LENGTH_LONG).show() } }
        }
    }

    private fun displayFile(uri: Uri): String = StudioDocumentInfo.displayName(contentResolver, uri)

    private fun showPickedFile(uri: Uri, label: TextView?, video: Boolean = false, prefix: String = "") {
        if (label == null) return
        val suffix = if (video) " · Checked during upload" else ""
        label.tag = uri
        label.text = prefix + "File selected" + suffix
        // Only ask for name and size off the UI thread. Providers may be slow,
        // throw, or omit metadata (for example cloud-backed documents).
        thread {
            val description = displayFile(uri)
            runOnUiThread {
                if (!isDestroyed && !isFinishing && label.tag == uri) label.text = prefix + description + suffix
            }
        }
    }

    private fun readVideoDimensions(uri: Uri): VideoDimensions {
        val info = StudioVideoCompressionClient(applicationContext).inspect(uri)
        return VideoDimensions(info.width, info.height, info.orientation, info.aspectRatio)
    }

    private fun fileSize(uri: Uri): Long = StudioDocumentInfo.fileSize(contentResolver, uri)

    private fun fileMime(uri: Uri): String? = runCatching { contentResolver.getType(uri) }.getOrNull()

    private fun compressVideoForUpload(source: Uri, status: TextView, fitLandscape: Boolean = false): Uri {
        runOnUiThread { status.text = "Preparing video in the separate video worker…" }
        return StudioVideoCompressionClient(applicationContext).prepare(source, fitLandscape) { progress ->
            runOnUiThread { if (!isDestroyed && !isFinishing) status.text = progress }
        }
    }

    private fun uploadStudioObject(uri: Uri, objectPath: String, mimeOverride: String? = null): Pair<Int, String> {
        val mime = mimeOverride ?: fileMime(uri) ?: "application/octet-stream"
        val encodedPath = objectPath.split("/").joinToString("/") {
            java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val c = (URL("$base/storage/v1/object/oaflix-media/$encodedPath").openConnection() as HttpURLConnection)
        c.requestMethod = "POST"
        c.connectTimeout = 20000; c.readTimeout = 120000
        c.doOutput = true
        c.setRequestProperty("apikey", key)
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", mime)
        c.setRequestProperty("x-upsert", "false")
        c.setRequestProperty("cache-control", "3600")
        try {
            val length = fileSize(uri)
            // Without either streaming mode HttpURLConnection can buffer the
            // entire request body in RAM if the provider does not report a size.
            if (length > 0) c.setFixedLengthStreamingMode(length)
            else c.setChunkedStreamingMode(64 * 1024)
            contentResolver.openInputStream(uri).use { input ->
                if (input == null) throw Exception("The selected file could not be opened. Select it again and retry.")
                c.outputStream.use { output -> input.copyTo(output, 64 * 1024) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to response
        } finally {
            c.disconnect()
        }
    }

    // Subtitle files are deliberately handled as small text documents, not video.
    private fun saveSubtitleToTitle(uri: Uri, language: String, folder: String, id: String, isMovie: Boolean) {
        val limit = StudioSubtitleText.MAX_BYTES
        if (fileSize(uri) > limit) throw Exception("Subtitle file must be 2 MB or smaller.")
        val original = contentResolver.openInputStream(uri)?.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (output.size() + n > limit) throw Exception("Subtitle file must be 2 MB or smaller.")
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        } ?: throw Exception("Could not read the subtitle file. Select it again.")
        val converted = try {
            StudioSubtitleText.toWebVtt(original.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            throw Exception("Invalid SRT or WebVTT subtitle: " + (e.message ?: "Choose a UTF-8 subtitle file."))
        }
        val bytes = converted.toByteArray(Charsets.UTF_8)
        if (bytes.size > limit) throw Exception("Converted subtitle must be 2 MB or smaller.")
        val temp = File.createTempFile("subtitle-$language-", ".vtt", cacheDir)
        val path = "$folder/subtitles-$language-${java.util.UUID.randomUUID()}.vtt"
        try {
            temp.writeBytes(bytes)
            val uploaded = uploadStudioObject(Uri.fromFile(temp), path, "text/vtt")
            if (uploaded.first !in 200..299) throw Exception(friendlyBackendMessage(uploaded.second, "Subtitle upload failed."))
            val updates = JSONArray().put(JSONObject().put("language", language).put("path", path))
            val payload = JSONObject().put("p_submission_id", if (isMovie) JSONObject.NULL else id)
                .put("p_movie_id", if (isMovie) id else JSONObject.NULL)
                .put("p_changes", JSONObject().put("subtitle_updates", updates))
            val saved = request("/rest/v1/rpc/studio_edit_existing_content", "POST", payload)
            if (saved.first !in 200..299 || !runCatching { JSONObject(saved.second).optBoolean("saved") }.getOrDefault(false))
                throw Exception(friendlyBackendMessage(saved.second, "Could not confirm the subtitle link."))
        } finally {
            temp.delete()
        }
    }

    private fun signedReviewVideoUrl(objectPath: String, expiresIn: Int): String {
        val path = objectPath.trim().removePrefix("/")
        require(path.isNotBlank() && path != "null") { "No uploaded video is available." }
        val encodedPath = path.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val (status, raw) = request("/storage/v1/object/sign/oaflix-media/$encodedPath", "POST", JSONObject().put("expiresIn", expiresIn))
        if (status !in 200..299) throw Exception("Secure video link could not be created (HTTP $status).")
        val json = JSONObject(raw)
        val signed = json.optString("signedURL").ifBlank { json.optString("signedUrl") }
        if (signed.isBlank()) throw Exception("The secure video link was missing.")
        val relative = "/" + signed.trimStart('/')
        val url = when {
            signed.startsWith("https://") -> signed
            relative.startsWith("/storage/v1/") -> base.trimEnd('/') + relative
            else -> base.trimEnd('/') + "/storage/v1" + relative
        }
        val parsed = Uri.parse(url)
        if (parsed.scheme != "https" || parsed.host != Uri.parse(base).host) throw Exception("Invalid secure review URL.")
        return url
    }

    private fun previewPrivateVideo(objectPath: String, title: String) {
        if (!isSuperAdmin && !isModerator) return
        if (objectPath.isBlank() || objectPath == "null") {
            Toast.makeText(this, "No uploaded video is attached to this submission.", Toast.LENGTH_LONG).show()
            return
        }
        val previewOwner = userId
        thread {
            try {
                val previewUrl = signedReviewVideoUrl(objectPath, 900)
                runOnUiThread {
                    if ((!isSuperAdmin && !isModerator) || userId != previewOwner || isFinishing || isDestroyed) return@runOnUiThread
                    val playerView = androidx.media3.ui.PlayerView(this)
                    playerView.useController = true
                    playerView.setShowBuffering(androidx.media3.ui.PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    playerView.layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(240)
                    )
                    val dialog = AlertDialog.Builder(this)
                        .setTitle("Private preview: $title")
                        .setView(playerView)
                        .setNegativeButton("Close", null)
                        .create()
                    val player = androidx.media3.exoplayer.ExoPlayer.Builder(this).build()
                    playerView.player = player
                    player.addListener(object : androidx.media3.common.Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == androidx.media3.common.Player.STATE_READY &&
                                player.playWhenReady && player.currentPosition >= 0 &&
                                guidedSession?.current == "admin.preview") {
                                guideRecord("admin.preview", "preview-playing")
                            }
                        }
                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            Toast.makeText(
                                this@MainActivity,
                                "This uploaded video could not be decoded on this device. Check that it is MP4 with H.264 video and AAC audio.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    })
                    dialog.setOnShowListener {
                        dialog.window?.setLayout(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(previewUrl))
                        player.prepare()
                        player.playWhenReady = true
                    }
                    dialog.setOnDismissListener {
                        playerView.player = null
                        player.release()
                    }
                    dialog.show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this, friendlyErrorMessage(e, "Could not open the secure video preview."), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun downloadReviewVideo(objectPath: String, title: String) {
        if (!isSuperAdmin) return
        val owner = userId
        AlertDialog.Builder(this).setTitle("Download private review copy?")
            .setMessage("Save a creator's uploaded video to this device for authorized offline review. Keep the file private and delete it when the review is complete.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Download") { _, _ ->
                if (!isSuperAdmin || userId != owner) return@setPositiveButton
                thread {
                    try {
                        val url = signedReviewVideoUrl(objectPath, 3600)
                        runOnUiThread {
                            if (!isSuperAdmin || userId != owner) return@runOnUiThread
                            try {
                                val ext = objectPath.substringAfterLast('.', "").lowercase(Locale.US).takeIf { it in listOf("mp4", "mov", "webm", "mkv", "avi", "m4v") } ?: "mp4"
                                val mime = when (ext) {
                                    "mov" -> "video/quicktime"
                                    "webm" -> "video/webm"
                                    "mkv" -> "video/x-matroska"
                                    "avi" -> "video/x-msvideo"
                                    else -> "video/mp4"
                                }
                                val safeTitle = title.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).trim('_', '.').ifBlank { "submission" }
                                val fileName = "MANIFEST-review-$safeTitle-${System.currentTimeMillis()}.$ext"
                                val request = DownloadManager.Request(Uri.parse(url))
                                    .setTitle("MANIFEST private review")
                                    .setDescription("Downloading authorized review copy")
                                    .setMimeType(mime)
                                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                    .setAllowedOverMetered(true).setAllowedOverRoaming(false)
                                if (Build.VERSION.SDK_INT >= 29) {
                                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                                } else {
                                    request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, fileName)
                                }
                                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                val downloadId=manager.enqueue(request)
                                if(guidedSession?.current=="admin.download") {
                                    fun checkDownload(){
                                        if(isDestroyed || isFinishing || !isSuperAdmin || userId!=owner || guidedSession?.current!="admin.download") return
                                        val status=runCatching{manager.query(DownloadManager.Query().setFilterById(downloadId)).use{cursor->if(cursor.moveToFirst())cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else DownloadManager.STATUS_FAILED}}.getOrDefault(DownloadManager.STATUS_FAILED)
                                        if(status==DownloadManager.STATUS_SUCCESSFUL) guideRecord("admin.download","download-saved")
                                        else if(status==DownloadManager.STATUS_FAILED) Toast.makeText(this,"Download failed; retry the authorized download.",Toast.LENGTH_LONG).show()
                                        else content.postDelayed({checkDownload()},1000)
                                    }
                                    content.postDelayed({checkDownload()},1000)
                                }
                                Toast.makeText(this, "Review download started. Open the completed download from Android notifications.", Toast.LENGTH_LONG).show()
                            } catch (e: Exception) { Toast.makeText(this, friendlyErrorMessage(e, "Could not start the review download."), Toast.LENGTH_LONG).show() }
                        }
                    } catch (e: Exception) {
                        runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not authorize the review download."), Toast.LENGTH_LONG).show() }
                    }
                }
            }.show()
    }
    // A successful PATCH response or a matching server row is the only signal that review submission finished.
    /** Confirm the uploaded paths while the submission remains a draft. */
    private fun saveUploadedSubmissionMedia(id: String, update: JSONObject) {
        val (code, body) = request("/rest/v1/movie_submissions?id=eq.$id&status=eq.draft&archived_at=is.null&select=id,status", "PATCH", update)
        val row = if (code in 200..299) runCatching { JSONArray(body).optJSONObject(0) }.getOrNull() else null
        if (row == null || row.optString("id") != id || row.optString("status") != "draft")
            throw Exception("Uploaded media could not be linked to your draft: " + body.take(180))
    }

    private fun finishSubmissionForReview(id: String, update: JSONObject, draftOnly: Boolean = false) {
        var failure: Exception? = null
        try {
            val filter = if (draftOnly) "&status=eq.draft&archived_at=is.null" else ""
            val (code, body) = request("/rest/v1/movie_submissions?id=eq.$id$filter&select=id,status", "PATCH", update)
            if (code in 200..299) {
                val row = runCatching { JSONArray(body).optJSONObject(0) }.getOrNull()
                if (row != null && row.optString("id") == id && row.optString("status") in listOf("pending", "approved", "rejected", "published")) return
            } else failure = Exception("Could not enter review: " + body.take(180))
        } catch (e: Exception) { failure = e }
        // A timeout after the server commits must not show a false failure or encourage duplicate uploads.
        repeat(2) { attempt ->
            if (attempt > 0) Thread.sleep(500)
            val verified = runCatching {
                val (code, raw) = request("/rest/v1/movie_submissions?id=eq.$id&select=id,status")
                code in 200..299 && JSONArray(raw).optJSONObject(0)?.let {
                    it.optString("id") == id && it.optString("status") in listOf("pending", "approved", "rejected", "published")
                } == true
            }.getOrDefault(false)
            if (verified) return
        }
        throw failure ?: Exception("This upload has not been confirmed in the review queue.")
    }

    /** Called only after the server confirms entry into the review workflow. */
    private fun launchShorts(mode: String) {
        if (!isSuperAdmin && !isCreator) return
        startActivityForResult(Intent(this, StudioShortsEditorActivity::class.java)
            .putExtra("studio_access_token", token)
            .putExtra("studio_user_id", userId)
            .putExtra("studio_super_admin", isSuperAdmin)
            .putExtra("shorts_mode", mode), shortSubmissionCode)
    }

    private fun showSubmissionSuccess(title:String) {
        if (isDestroyed || isFinishing || userId.isBlank()) return
        val destination=if(isSuperAdmin) "Reviews" else "My Submissions"
        openTab(destination)
        AlertDialog.Builder(this).setTitle("Submission successful")
            .setMessage(title.trim().ifBlank{"Your content"}+" was submitted successfully. You can now track its review status in "+destination+".")
            .setPositiveButton("Done",null).show()
    }

    private fun saveNativeSubmission(
        titleInput: EditText, producerInput: EditText, directorInput: EditText,
        runtimeInput: EditText, introStartInput: EditText, introEndInput: EditText, recapStartInput: EditText, recapEndInput: EditText, contentWarningsInput: EditText, synopsisInput: EditText, genresInput: EditText,
        ratingInput: EditText, status: TextView, upload: Boolean, requestedReleaseAt: String?, contentType: Spinner, parentTitle: Spinner, parentTitles: List<Pair<String,String>>, introAsset: Spinner, introAssets: List<Pair<String,String>>, recapAsset: Spinner, recapAssets: List<Pair<String,String>>, seasonPicker: Spinner, episodeInput: EditText, partInput: EditText, episodeTitleInput: EditText, actionButtons: List<TextView>, draftKey: String, forceEpisode: Boolean
    ) {
        if (submissionInProgress) return
        val titleValue = titleInput.text.toString().trim()
        val producerValue = producerInput.text.toString().trim()
        val typedGenres = StudioGenreText.parse(genresInput.text.toString())
        rememberGenres(typedGenres)
        val type = when {
            forceEpisode -> "episode"
            else -> when (contentType.selectedItem?.toString()) {
            "Add Episode to This Series" -> "episode"
            "Movie Part" -> "movie_part"
            "Animation" -> "animation"
            "Sermon" -> "sermon"
            "Course" -> "course"
            else -> "movie"
            }
        }
        val parentKey = parentTitles.getOrNull(parentTitle.selectedItemPosition - 1)?.first
        val parentContentId = parentKey?.takeIf { it.startsWith("movie:") || it.startsWith("series:") }?.substringAfter(":")
        val parentSubmissionId = parentKey?.takeIf { it.startsWith("submission:") }?.removePrefix("submission:")
        val introId = introAssets.getOrNull(introAsset.selectedItemPosition - 1)?.first
        val publisherIntro = selectedPublisherIntroUri
        val recapId = recapAssets.getOrNull(recapAsset.selectedItemPosition - 1)?.first
        val separateRecap = selectedRecapUri
        fun parseTiming(start: EditText, end: EditText): Pair<Int, Int>? {
            val startText = start.text.toString().trim()
            val endText = end.text.toString().trim()
            if (startText.isEmpty() && endText.isEmpty()) return null
            val from = startText.toIntOrNull() ?: if (startText.isEmpty()) 0 else -1
            val endValue = endText.toIntOrNull() ?: -1
            require(from >= 0 && endValue > from)
            return from to endValue
        }
        val introTiming: Pair<Int, Int>?
        val recapTiming: Pair<Int, Int>?
        try {
            introTiming = parseTiming(introStartInput, introEndInput)
            recapTiming = parseTiming(recapStartInput, recapEndInput)
        } catch (_: IllegalArgumentException) {
            status.text = "Enter valid whole seconds: each end time must be greater than its start."; return
        }
        if (introTiming != null && recapTiming != null &&
            introTiming.first < recapTiming.second && recapTiming.first < introTiming.second) {
            status.text = "Recap and intro timings must not overlap."; return
        }
        val seasonNo = seasonPicker.selectedItemPosition.takeIf { it > 0 }
        val episodeNo = episodeInput.text.toString().toIntOrNull()
        val partNo = partInput.text.toString().toIntOrNull()
        if (type == "episode" && (parentKey == null || !(parentKey.startsWith("submission:") || parentKey.startsWith("series:")) || seasonNo == null || episodeNo == null || episodeNo < 1)) { status.text = "Choose an existing series, select its season and enter a positive episode number."; return }
        if (type == "movie_part" && (parentKey == null || !parentKey.startsWith("movie:") || parentContentId == null || partNo == null)) { status.text = "Choose a published single movie and enter the part number."; return }
        // A series is a publishable parent title: submit it with artwork and metadata only.
        // Episodes are submitted separately and may link to this series while it is still a draft.
        if (titleValue.isBlank() || producerValue.isBlank()) {
            status.text = if (type == "course") "Course title and producer are required." else "Film title and producer are required."; return
        }
        val poster = selectedPosterUri
        val backdrop = selectedBackdropUri
        val video = selectedVideoUri
        val trailer = selectedTrailerUri
        if (upload && trailer != null && (fileMime(trailer) !in listOf("video/mp4", "video/webm", "video/quicktime") || fileSize(trailer) > 2L * 1024 * 1024 * 1024)) {
            status.text = "Trailer must be MP4, WebM or MOV and no larger than 2 GB."; return
        }
        if (upload && (poster == null || backdrop == null || (video == null && type != "series"))) {
            status.text = "Both images are compulsory: add poster artwork WITH title (2:3 portrait, 1000 × 1500 px) AND featured backdrop WITHOUT title/text (16:9 landscape, 1920 × 1080 px). Also add the video for non-series submissions."; return
        }
        if (upload && requestedReleaseAt.isNullOrBlank()) {
            status.text = "Choose your preferred release date before submitting."; return
        }
        if (!requestedReleaseAt.isNullOrBlank() &&
            !StudioDraftReviewPolicy.releaseAllowed(requestedReleaseAt, java.time.Instant.now())) {
            status.setTextColor(red)
            status.text = "Choose a preferred release date at least seven days ahead. Select eight days or later to allow time for your upload."
            return
        }
        if (upload) {
            val posterSize = fileSize(poster!!)
            val backdropSize = fileSize(backdrop!!)
            val videoSize = video?.let { fileSize(it) } ?: 0L
            if (posterSize > 10L * 1024 * 1024) { status.text = "Poster artwork must be 10 MB or smaller."; return }
            if (backdropSize > 10L * 1024 * 1024) { status.text = "Featured backdrop must be 10 MB or smaller."; return }
            if (videoSize > 2L * 1024 * 1024 * 1024) { status.text = "Selected video is too large to process on this device (maximum 2 GB)."; return }
            val posterType = fileMime(poster) ?: ""
            val backdropType = fileMime(backdrop) ?: ""
            val videoType = video?.let { fileMime(it) } ?: ""
            if (posterType !in listOf("image/jpeg", "image/png", "image/webp")) { status.text = "Poster artwork must be JPG, PNG or WebP."; return }
            if (backdropType !in listOf("image/jpeg", "image/png", "image/webp")) { status.text = "Featured backdrop must be JPG, PNG or WebP."; return }
            if (type != "series" && videoType !in listOf("video/mp4", "video/webm", "video/quicktime")) { status.text = "Video must be MP4, WebM or MOV."; return }
            for ((label, opening) in listOf("Intro" to publisherIntro, "Recap" to separateRecap)) {
                if (opening == null) continue
                val mime = fileMime(opening) ?: ""
                if (mime !in listOf("video/mp4", "video/webm", "video/quicktime") || fileSize(opening) > 2L * 1024 * 1024 * 1024) {
                    status.text = "$label must be MP4, WebM or MOV and no larger than 2 GB."; return
                }
            }
        }
        val initialButtonLabels = actionButtons.map { it.text.toString() }
        val selectedRenditions = renditionUris.toMap()
        val selectedAudio = audioUris.toMap()
        val selectedSubtitles = subtitleUris.toMap()
        submissionInProgress = true
        actionButtons.forEachIndexed { index, actionButton ->
            actionButton.isEnabled = false
            actionButton.alpha = 0.72f
            actionButton.text = if (upload && index == 1) "SUBMITTING…" else if (!upload && index == 0) "SAVING…" else actionButton.text.toString()
        }
        status.setTextColor(muted)
        status.text = if (upload) "Submitting your submission… Please keep Manifest Studio open." else "Saving your draft…"
        thread {
            // Check video metadata only when submitting, off the UI thread and
            // before creating any server-side draft. Validation failure is retryable.
            try {
                if (upload && type != "series" && video != null) {
                    runOnUiThread { status.text = "Checking selected video…" }
                    val expectedOrientation = if (type == "short_clip") "Portrait" else "Landscape"
                    val dimensions = readVideoDimensions(video)
                    if (type == "short_clip" && dimensions.orientation != expectedOrientation)
                        throw Exception("Short Clips must be portrait (vertical). Please upload a vertical 9:16 video.")
                    for ((quality, uri) in selectedRenditions) {
                        if (readVideoDimensions(uri).orientation != expectedOrientation)
                            throw Exception("$quality version must also be $expectedOrientation to match the main video.")
                    }
                    for ((language, uri) in selectedAudio) {
                        if (readVideoDimensions(uri).orientation != expectedOrientation)
                            throw Exception("$language alternate video must also be $expectedOrientation to match the main video.")
                    }
                }
            } catch (failure: Exception) {
                runOnUiThread {
                    submissionInProgress = false
                    actionButtons.forEachIndexed { index, button ->
                        button.isEnabled = true; button.alpha = 1f; button.text = initialButtonLabels[index]
                    }
                    status.setTextColor(red)
                    status.text = friendlyErrorMessage(failure, "Could not read the selected video. Choose a readable MP4, WebM or MOV file and retry.")
                }
                return@thread
            }
            var confirmedDraftId: String? = null
            var creationRejected = false
            try {
                val payload = JSONObject()
                    .put("publisher_id", userId)
                    .put("title", titleValue)
                    .put("producer", producerValue)
                    .put("content_warnings", JSONArray(contentWarningsInput.text.toString().split(Regex("[\\n,]")).map { it.trim() }.filter { it.isNotBlank() }))
                    .put("synopsis", synopsisInput.text.toString().trim())
                    .put("director", directorInput.text.toString().trim().ifBlank { JSONObject.NULL })
                    .put("runtime_minutes", runtimeInput.text.toString().trim().toIntOrNull() ?: JSONObject.NULL)
                    .put("intro_start_seconds", introTiming?.first ?: JSONObject.NULL)
                    .put("intro_end_seconds", introTiming?.second ?: JSONObject.NULL)
                    .put("recap_start_seconds", recapTiming?.first ?: JSONObject.NULL)
                    .put("recap_end_seconds", recapTiming?.second ?: JSONObject.NULL)
                    .put("recap_id", recapId ?: JSONObject.NULL)
                    .put("genres", JSONArray(typedGenres))
                    .put("content_rating", ratingInput.text.toString().trim().ifBlank { JSONObject.NULL })
                    .put("content_type", type)
                    .put("parent_content_id", if (type == "episode" || type == "movie_part") parentContentId ?: JSONObject.NULL else JSONObject.NULL)
                    .put("parent_submission_id", if (type == "episode") parentSubmissionId ?: JSONObject.NULL else JSONObject.NULL)
                    .put("intro_id", introId ?: JSONObject.NULL)
                    .put("season_number", if (type == "episode") seasonNo ?: JSONObject.NULL else JSONObject.NULL).put("episode_number", if (type == "episode") episodeNo ?: JSONObject.NULL else JSONObject.NULL)
                    .put("part_number", partNo ?: JSONObject.NULL).put("episode_title", episodeTitleInput.text.toString().trim().ifBlank { JSONObject.NULL })
                    .put("requested_release_at", requestedReleaseAt ?: JSONObject.NULL)
                    .put("playback_sources", JSONArray())
                    .put("subtitle_tracks", JSONArray())
                    .put("audio_tracks", JSONArray())
                    .put("status", "draft")
                val (createCode, createRaw) = request("/rest/v1/movie_submissions?select=id", "POST", payload)
                if (createCode !in 200..299) {
                    creationRejected = createCode in listOf(400, 401, 403, 404, 409, 422, 429)
                    throw Exception("Could not save submission: " + createRaw.take(220))
                }
                val submissionId = JSONArray(createRaw).getJSONObject(0).getString("id")
                confirmedDraftId = submissionId
                val basePath = "$userId/studio/$submissionId"
                // Store subtitle tracks before the heavyweight video worker starts. If video preparation fails, the server draft retains every confirmed subtitle.
                if (type != "series") selectedSubtitles.forEach { (language, uri) ->
                    runOnUiThread { status.text = "Uploading $language subtitles…" }
                    saveSubtitleToTitle(uri, StudioSubtitleText.languageCode(language), basePath, submissionId, false)
                }
                if (upload) {
                    runOnUiThread { status.text = "Uploading cover artwork…" }
                    val posterName = "poster." + (fileMime(poster!!) ?: "image/jpeg").substringAfter("/").replace("jpeg", "jpg")
                    val (posterCode, posterRaw) = uploadStudioObject(poster, "$basePath/$posterName")
                    if (posterCode !in 200..299) throw Exception("Cover upload failed: " + posterRaw.take(180))
                    saveUploadedSubmissionMedia(submissionId, JSONObject().put("poster_path", "$basePath/$posterName"))
                    runOnUiThread { status.text = "Uploading featured backdrop…" }
                    val backdropMime = fileMime(backdrop!!) ?: "image/jpeg"
                    val backdropExtension = when (backdropMime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                    val backdropPath = "$basePath/backdrop.$backdropExtension"
                    val (backdropCode, backdropRaw) = uploadStudioObject(backdrop, backdropPath, backdropMime)
                    if (backdropCode !in 200..299) throw Exception("Featured backdrop upload failed: " + backdropRaw.take(180))
                    saveUploadedSubmissionMedia(submissionId, JSONObject().put("backdrop_path", backdropPath))
                    var videoName: String? = null
                    var uploadedVideoDimensions: VideoDimensions? = null
                    if (video != null) {
                        val requiredOrientation = if (type == "short_clip") "portrait" else "landscape"
                        val uploadVideo = compressVideoForUpload(video, status, fitLandscape = requiredOrientation == "landscape")
                        val wasCompressed = uploadVideo != video
                        val videoDimensions = readVideoDimensions(uploadVideo)
                        uploadedVideoDimensions = videoDimensions
                        if (videoDimensions.orientation.lowercase(Locale.US) != requiredOrientation) {
                            if (wasCompressed) uploadVideo.path?.let { File(it).delete() }
                            throw Exception("The prepared upload no longer matches the required $requiredOrientation orientation. Please choose a different source video.")
                        }
                        val uploadMime = if (wasCompressed) "video/mp4" else (fileMime(uploadVideo) ?: "video/mp4")
                        runOnUiThread { status.text = "Uploading video (${"%.1f".format(fileSize(uploadVideo) / 1_000_000.0)} MB)… keep the app open." }
                        videoName = "video." + uploadMime.substringAfter("/").replace("quicktime", "mov")
                        val (videoCode, videoRaw) = uploadStudioObject(uploadVideo, "$basePath/$videoName", uploadMime)
                        if (wasCompressed) uploadVideo.path?.let { File(it).delete() }
                        if (videoCode !in 200..299) throw Exception("Video upload failed: " + videoRaw.take(180))
                        val videoPath = "$basePath/$videoName"
                        val originalSource = JSONObject().put("label", "Original").put("height", JSONObject.NULL)
                            .put("path", videoPath).put("default", true).put("width", videoDimensions.width)
                            .put("height_pixels", videoDimensions.height).put("orientation", videoDimensions.orientation.lowercase(Locale.US))
                            .put("aspect_ratio", videoDimensions.aspectRatio)
                        saveUploadedSubmissionMedia(submissionId, JSONObject().put("video_path", videoPath)
                            .put("playback_sources", JSONArray().put(originalSource)))
                    }
                    fun uploadOpening(uri: Uri?, label: String, kind: String, column: String): String? {
                        if (uri == null) return null
                        val prepared = compressVideoForUpload(uri, status)
                        val temporary = prepared != uri
                        try {
                            val mime = if (temporary) "video/mp4" else (fileMime(prepared) ?: "video/mp4")
                            val extension = mime.substringAfter("/").replace("quicktime", "mov")
                            val path = "$basePath/creator-$label-${System.currentTimeMillis()}.$extension"
                            runOnUiThread { status.text = "Uploading your separate $label…" }
                            val uploaded = uploadStudioObject(prepared, path, mime)
                            if (uploaded.first !in 200..299) throw Exception("$label upload failed: " + uploaded.second.take(160))
                            val record = JSONObject()
                                .put("title", "$titleValue · " + label.replaceFirstChar { it.uppercase() })
                                .put("intro_kind", kind).put("storage_path", path)
                                .put("is_active", true).put("is_default", false).put("created_by", userId)
                            val (code, raw) = request("/rest/v1/video_intros?select=id", "POST", record)
                            if (code !in 200..299) throw Exception("$label was uploaded but could not be registered: " + raw.take(160))
                            val id = JSONArray(raw).getJSONObject(0).getString("id")
                            saveUploadedSubmissionMedia(submissionId, JSONObject().put(column, id))
                            return id
                        } finally { if (temporary) prepared.path?.let { File(it).delete() } }
                    }
                    val uploadedPublisherIntroId = uploadOpening(publisherIntro, "intro", "publisher", "intro_id")
                    val uploadedRecapId = uploadOpening(separateRecap, "recap", "recap", "recap_id")
                    val renditionJson = JSONArray()
                    if (videoName != null) {
                        val dimensions = uploadedVideoDimensions ?: throw Exception("Uploaded video dimensions are unavailable.")
                        renditionJson.put(
                            JSONObject()
                                .put("label", "Original")
                                .put("height", JSONObject.NULL)
                                .put("path", "$basePath/$videoName")
                                .put("default", true)
                                .put("width", dimensions.width)
                                .put("height_pixels", dimensions.height)
                                .put("orientation", dimensions.orientation.lowercase(Locale.US))
                                .put("aspect_ratio", dimensions.aspectRatio)
                        )
                    }
                    selectedRenditions.forEach { (quality, uri) ->
                        val height = quality.removeSuffix("p").toInt()
                        val mime = fileMime(uri) ?: "video/mp4"
                        if (fileSize(uri) > 45_000_000L) throw Exception("$quality video must be 45 MB or smaller.")
                        val name = "video-$quality." + mime.substringAfter("/").replace("quicktime", "mov")
                        runOnUiThread { status.text = "Uploading $quality version…" }
                        val (code, raw) = uploadStudioObject(uri, "$basePath/$name")
                        if (code !in 200..299) throw Exception("$quality upload failed: " + raw.take(140))
                        renditionJson.put(JSONObject().put("label", quality).put("height", height).put("path", "$basePath/$name").put("default", false))
                    }
                    val audioJson = JSONArray()
                    selectedAudio.forEach { (language, uri) ->
                        if (fileSize(uri) > 50L * 1024 * 1024) throw Exception("$language audio video must be 50 MB or smaller.")
                        val mime = fileMime(uri) ?: "video/mp4"
                        val name = "audio-$language." + mime.substringAfter("/").replace("quicktime", "mov")
                        runOnUiThread { status.text = "Uploading $language alternate audio…" }
                        val (audioCode, raw) = uploadStudioObject(uri, "$basePath/$name")
                        if (audioCode !in 200..299) throw Exception("$language audio upload failed: " + raw.take(140))
                        audioJson.put(JSONObject().put("label", language).put("language", language.lowercase()).put("path", "$basePath/$name"))
                    }
                    var trailerPath: String? = null
                    if (trailer != null) {
                        runOnUiThread { status.text = "Preparing trailer for review…" }
                        val prepared = compressVideoForUpload(trailer, status, fitLandscape = true)
                        val temporary = prepared != trailer
                        try {
                            val mime = if (temporary) "video/mp4" else fileMime(prepared) ?: "video/mp4"
                            val path = "$basePath/trailer.${mime.substringAfter("/").replace("quicktime", "mov")}"
                            runOnUiThread { status.text = "Uploading trailer…" }
                            val uploaded = uploadStudioObject(prepared, path, mime)
                            if (uploaded.first !in 200..299) throw Exception("Trailer upload failed: " + uploaded.second.take(140))
                            trailerPath = path
                        } finally { if (temporary) prepared.path?.let { File(it).delete() } }
                    }
                    val update = JSONObject().put("poster_path", "$basePath/$posterName")
                        .put("trailer_path", trailerPath ?: JSONObject.NULL)
                        .put("video_path", videoName?.let { "$basePath/$it" } ?: JSONObject.NULL)
                        .put("intro_id", uploadedPublisherIntroId ?: introId ?: JSONObject.NULL)
                        .put("recap_id", uploadedRecapId ?: recapId ?: JSONObject.NULL)
                        .put("playback_sources", renditionJson)
                        .put("audio_tracks", audioJson)
                    // Commit uploaded media independently of the status transition. If the
                    // release date expires during a long upload, the existing draft remains complete.
                    saveUploadedSubmissionMedia(submissionId, update)
                    runOnUiThread {
                        status.text = "All files uploaded. Confirming submission…"
                        actionButtons.lastOrNull()?.text = "FINALIZING…"
                    }
                    finishSubmissionForReview(submissionId, JSONObject().put("status", "pending"), draftOnly = true)
                }
                runOnUiThread {
                    submissionInProgress = false
                    actionButtons.forEach { actionButton ->
                        actionButton.isEnabled = false
                        actionButton.alpha = 0.72f
                    }
                    val completedButton = if (upload) actionButtons.lastOrNull() else actionButtons.firstOrNull()
                    completedButton?.apply {
                        text = if (upload) "SUBMITTED ✓ · VIEW MY SUBMISSIONS" else "DRAFT SAVED ✓ · VIEW MY SUBMISSIONS"
                        isEnabled = true
                        alpha = 1f
                        setOnClickListener { openTab(if (isSuperAdmin) if(upload) "Reviews" else "Library" else "My Submissions") }
                    }
                    if (!upload) Toast.makeText(this, "Draft saved.", Toast.LENGTH_LONG).show()
                    status.setTextColor(Color.rgb(110, 220, 150))
                    status.text = if (upload) "Submission received. View My Submissions for its current review status." else "Draft saved. Open My Submissions to continue later."
                    if(upload) guideRecord("creator.submit","submission-confirmed")
                    workDraftPrefs.edit().remove(draftKey).apply()
                    persistSubmissionDraft = null
                    activeSubmissionDraftKey = null
                    subtitleUris.clear()
                    submissionSubtitleStatusViews.forEach { (language, view) ->
                        view.tag = null; view.text = if (language in selectedSubtitles && type != "series") "$language subtitles: saved to title" else "$language subtitles: not added"
                    }
                    if (upload) {
                        selectedPosterUri = null; selectedVideoUri = null; selectedPublisherIntroUri = null; selectedRecapUri = null; selectedBackdropUri = null
                        selectedTrailerUri = null; trailerFileStatus?.tag = null; trailerFileStatus?.text = "No trailer selected"
                        if (::backdropFileStatus.isInitialized) backdropFileStatus.text = "No featured backdrop selected"
                        renditionUris.clear(); subtitleUris.clear(); audioUris.clear()
                        submissionSubtitleStatusViews.values.forEach { it.text = "Subtitle file: not added" }
                        posterFileStatus.tag = null; videoFileStatus.tag = null; backdropFileStatus.tag = null
                        posterFileStatus.text = "No cover artwork selected"; videoFileStatus.text = "No video selected"
                        publisherIntroFileStatus?.tag = null; publisherIntroFileStatus?.text = "No creator intro video selected."
                        recapFileStatus?.tag = null; recapFileStatus?.text = "No recap video selected."
                        // The server has confirmed review status; navigate before presenting success.
                        showSubmissionSuccess(titleValue)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    submissionInProgress = false
                    status.setTextColor(red)
                    val reason = friendlyErrorMessage(e, "Video upload not confirmed.")
                    if (creationRejected && confirmedDraftId == null) {
                        // A definitive 4xx response means there is no server draft to open.
                        actionButtons.forEachIndexed { index, button ->
                            button.isEnabled = true; button.alpha = 1f; button.text = initialButtonLabels[index]
                        }
                        status.text = reason + " Your form is intact. Correct the issue and retry."
                        Toast.makeText(this, "Submission could not be created. Your form is still available.", Toast.LENGTH_LONG).show()
                    } else {
                        actionButtons.forEach { it.isEnabled = false; it.alpha = 0.72f }
                        actionButtons.lastOrNull()?.apply {
                            isEnabled = true
                            alpha = 1f
                            text = "OPEN DRAFTS / CHECK SUBMISSIONS"
                            setOnClickListener { openTab(if (isSuperAdmin) "Library" else "My Submissions") }
                        }
                        status.text = reason + if (confirmedDraftId != null) " Open your existing draft to finish submission without re-uploading confirmed files."
                            else " Check your submissions before retrying; the server response was not confirmed."
                        Toast.makeText(this, "Check your submissions before retrying.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun loadPublishedMovies() {
        val search = EditText(this).apply {
            hint = "Search titles, producers or formats"
            setTextColor(white); setHintTextColor(muted)
            textSize = 13f; setSingleLine(true)
            setPadding(dp(15), dp(12), dp(15), dp(12))
            background = surface(panel, Color.rgb(68, 54, 59))
        }
        content.addView(search, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(10) })
        val resultCount = text("LOADING CATALOGUE…", 9f, muted, true)
        content.addView(resultCount)
        val results = column()
        content.addView(results, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val loading = text("Loading published content…", 12f, muted)
        results.addView(loading)
        thread {
            try {
                // RLS limits creator/publisher results to their own approved titles.
                val ownerFilter = if (isCreator && !isSuperAdmin) {
                    val owned = request("/rest/v1/movie_submissions?select=id&publisher_id=eq.$userId&limit=1000")
                    if (owned.first !in 200..299) throw Exception(owned.second)
                    val ownedRows = JSONArray(owned.second)
                    val ids = (0 until ownedRows.length()).map { ownedRows.getJSONObject(it).optString("id") }.filter { it.isNotBlank() }
                    if (ids.isEmpty()) "&id=eq.00000000-0000-0000-0000-000000000000" else "&submission_id=in.(" + ids.joinToString(",") + ")"
                } else ""
                val path = "/rest/v1/movies?select=*&order=archived_at.desc.nullsfirst,created_at.desc&limit=100$ownerFilter"
                var catalogueServerTime: Long? = null
                val result = request(path, onServerTime = { catalogueServerTime = it })
                if (result.first !in 200..299) throw Exception(result.second)
                val rows = JSONArray(result.second)
                runOnUiThread {
                    results.removeView(loading)
                    fun renderMatches(queryValue: String) {
                        results.removeAllViews()
                        val query = queryValue.trim().lowercase(Locale.ROOT)
                        val matches = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { row ->
                            query.isBlank() || listOf("title", "producer", "content_type", "synopsis")
                                .any { row.optString(it, "").lowercase(Locale.ROOT).contains(query) }
                        }
                        resultCount.text = matches.size.toString() + " OF " + rows.length() + " TITLES · INCLUDING TRASH"
                        if (matches.isEmpty()) {
                            val empty = column().apply {
                                gravity = Gravity.CENTER; setPadding(dp(20), dp(26), dp(20), dp(26))
                                background = surface(panel, Color.rgb(58, 48, 53))
                            }
                            empty.addView(text(if (rows.length() == 0) "YOUR CATALOGUE IS READY" else "NO MATCHES FOUND", 10f, white, true))
                            empty.addView(text(if (rows.length() == 0) "Published titles will appear here when content is approved." else "Try another title, producer or content format.", 11f, muted).apply { gravity = Gravity.CENTER })
                            results.addView(empty)
                            return
                        }
                        matches.forEach { row ->
                            val id = row.optString("id")
                            val archived = !row.isNull("archived_at") && row.optString("archived_at").isNotBlank()
                            val tile = column().apply {
                                setPadding(dp(15), dp(14), dp(15), dp(14))
                                background = surface(panel, Color.rgb(57, 48, 53))
                            }
                            val release = row.optString("release_date", "").takeUnless { it.isBlank() || it == "null" }
                            val publication = StudioPublicationPolicy.state(
                                row.optBoolean("is_published"), row.optString("status"), release, catalogueServerTime
                            )
                            tile.addView(text(if (archived) "IN TRASH" else publication.statusLabel, 9f, redSoft, true).apply { letterSpacing = .14f })
                            val posterUrl = row.optString("poster_url", "")
                            if (posterUrl.isNotBlank() && posterUrl != "null") {
                                val poster = ImageView(this).apply {
                                    scaleType = ImageView.ScaleType.CENTER_CROP
                                    background = surface(Color.rgb(35, 35, 40), Color.rgb(58, 58, 65))
                                    clipToOutline = true
                                    contentDescription = row.optString("title", "Content") + " poster"
                                }
                                loadReferencePoster(poster, posterUrl)
                                tile.addView(poster, LinearLayout.LayoutParams(dp(78), dp(112)).apply { topMargin = dp(8); bottomMargin = dp(7) })
                            }
                            tile.addView(text(row.optString("title", "Untitled"), 17f, white, true).apply { setPadding(0, dp(5), 0, dp(3)) })
                            val meta = listOf(
                                row.optString("content_type", "movie").replace('_',' ').uppercase(),
                                row.optString("producer")
                            ).filter { it.isNotBlank() }.joinToString("  •  ")
                            tile.addView(text(meta, 10f, muted))
                            val synopsis = row.optString("synopsis", "")
                            if (synopsis.isNotBlank()) tile.addView(text(synopsis, 11f, Color.rgb(193, 198, 207)).apply {
                                maxLines = 3; setPadding(0, dp(7), 0, dp(8))
                            })
                            if (release != null) tile.addView(text("RELEASE DATE  •  " + release.take(10), 9f, muted, true))
                            if (!archived && isSuperAdmin && row.optString("moderation_status") == "approved") {
                                val publish = publication != StudioPublicationPolicy.PUBLISHED
                                lateinit var publicationButton: TextView
                                publicationButton = button(publication.actionLabel, {
                                    val actionLabel = publication.actionLabel
                                    val title = row.optString("title", "this title")
                                    val explanation = when {
                                        publish -> "Make this approved title available now. Episodes and parts require their parent title to be released first."
                                        row.optString("content_type") == "series" -> "Hide this series from MANIFEST and prevent playback of its episodes until the series is published again. Your videos, artwork and approvals will be kept."
                                        else -> "Hide this title from MANIFEST without deleting any videos, artwork or approval details. You can publish it again anytime."
                                    }
                                    AlertDialog.Builder(this)
                                        .setTitle(if (publish) "Publish $title now?" else "Unpublish $title?")
                                        .setMessage(explanation)
                                        .setNegativeButton("Cancel", null)
                                        .setPositiveButton(actionLabel) { _, _ ->
                                            publicationButton.isEnabled = false
                                            publicationButton.text = if (publish) "PUBLISHING…" else "UNPUBLISHING…"
                                            thread {
                                                try {
                                                    val (publishCode, publishRaw) = request(
                                                        "/rest/v1/rpc/admin_set_movie_publication", "POST",
                                                        JSONObject().put("p_movie_id", id).put("p_publish", publish)
                                                    )
                                                    if (publishCode !in 200..299) throw Exception(
                                                        runCatching { JSONObject(publishRaw).optString("message") }.getOrNull()
                                                            ?.takeIf { it.isNotBlank() } ?: friendlyBackendMessage(publishRaw, "Could not change publication status.")
                                                    )
                                                    runOnUiThread {
                                                        Toast.makeText(this, if (publish) "Title published." else "Title unpublished. Media is kept.", Toast.LENGTH_LONG).show()
                                                        guideRecord("admin.publish","publication-confirmed")
                                                        if (currentTab == "Library" && results.isAttachedToWindow) openTab("Library")
                                                    }
                                                } catch (e: Exception) {
                                                    runOnUiThread {
                                                        publicationButton.isEnabled = true
                                                        publicationButton.text = actionLabel
                                                        Toast.makeText(this, friendlyErrorMessage(e, "Could not change publication status."), Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            }
                                        }.show()
                                }, true)
                                registerWalkthrough("admin.publish",publicationButton,"Publication","Confirm a real publication change only if intended. You may skip.")
                                    tile.addView(publicationButton)
                            }
                            if (!archived) {
                                val editButton=button("EDIT DETAILS / REPLACE MEDIA", { openExistingContentEditor(id, true, "Library") }, true)
                                tile.addView(editButton);registerWalkthrough("admin.edit",editButton,"Edit content","Open the authorized editor and save a genuine change.")
                                tile.addView(button("CONTENT TYPE / RELATIONSHIPS", { showEditPublishedMovie(row) }, true))
                                tile.addView(button("REPLACE FEATURED BACKDROP (NO TITLE)", {
                                    val folder = row.optString("submission_id").takeIf { it.isNotBlank() && it != "null" } ?: id
                                    AlertDialog.Builder(this).setTitle("Replace featured backdrop?")
                                        .setMessage("Select a clean landscape image WITHOUT title or text. Your titled poster and video will stay unchanged.")
                                        .setNegativeButton("Cancel", null).setPositiveButton("Choose image") { _, _ ->
                                            featuredBackdropTarget = id to folder
                                            chooseSubmissionFile(replaceFeaturedBackdropPickerCode, "image/*")
                                        }.show()
                                }))
                            }
                            if (!archived && isSuperAdmin) {
                                val featuredNow = row.optBoolean("is_featured", false)
                                tile.addView(button(if (featuredNow) "REMOVE FROM FEATURED" else "FEATURE ON MANIFEST", {
                                    thread {
                                        try {
                                            val (featureCode, featureRaw) = request("/rest/v1/movies?id=eq.$id", "PATCH",
                                                JSONObject().put("is_featured", !featuredNow))
                                            if (featureCode !in 200..299) throw Exception(featureRaw.take(180))
                                            runOnUiThread {
                                                Toast.makeText(this, if (featuredNow) "Removed from featured titles." else "Added to featured titles.", Toast.LENGTH_SHORT).show()
                                                openTab("Library")
                                            }
                                        } catch (e: Exception) {
                                            runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not update featured status."), Toast.LENGTH_LONG).show() }
                                        }
                                    }
                                }))
                            }
                            tile.addView(button(if (archived) "RESTORE FROM TRASH" else "MOVE TO TRASH (TEMPORARY DELETE)", {
                                manageContentTrash(id, true, archived, "Library", row.optString("title"))
                            }, true))
                            tile.addView(button("DELETE PERMANENTLY", {
                                permanentlyDeleteContent(id, true, "Library", row.optString("title"))
                            }))
                            results.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
                        }
                    }
                    renderMatches("")
                    if(currentTab=="Library") {
                        guideLoaded("admin.content","content-loaded",resultCount)
                        if(guidedSession?.current=="admin.publish" && guidedSession?.complete==true) registerWalkthrough("admin.publish",resultCount,"Publication confirmed","The catalogue has refreshed after the confirmed change.")
                    }
                    search.addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderMatches(s?.toString() ?: "") }
                        override fun afterTextChanged(s: android.text.Editable?) {}
                    })
                }
            } catch (e: Exception) {
                runOnUiThread {
                    results.removeView(loading)
                    resultCount.text = "CATALOGUE UNAVAILABLE"
                    results.addView(text("Published content unavailable: " + (friendlyErrorMessage(e, "")), 12f, red))
                }
            }
        }
    }

    private fun replaceFeaturedBackdrop(movieId: String, folder: String, uri: Uri) {
        val mime = fileMime(uri).orEmpty()
        if (mime !in listOf("image/jpeg", "image/png", "image/webp") || fileSize(uri) !in 1L..(10L * 1024 * 1024)) {
            Toast.makeText(this, "Choose a JPG, PNG or WebP image up to 10 MB.", Toast.LENGTH_LONG).show()
            return
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) } }
        if (bounds.outWidth <= bounds.outHeight || bounds.outHeight <= 0) {
            Toast.makeText(this, "The featured image must be landscape (16:9 recommended).", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(this, "Uploading replacement featured image…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
                val path = "$userId/studio/$folder/featured-backdrop-${java.util.UUID.randomUUID()}.$ext"
                val (uploadCode, uploadRaw) = uploadStudioObject(uri, path, mime)
                if (uploadCode !in 200..299) throw Exception(uploadRaw)
                val (code, raw) = request("/rest/v1/rpc/studio_replace_featured_backdrop", "POST", JSONObject()
                    .put("p_movie_id", movieId).put("p_backdrop_path", path))
                if (code !in 200..299) throw Exception(raw)
                runOnUiThread {
                    Toast.makeText(this, "Clean featured image saved. Poster and video are unchanged.", Toast.LENGTH_LONG).show()
                    if (currentTab == "Library") openTab("Library")
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not replace featured image."), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showEditPublishedMovie(movie: JSONObject) {
        val movieId = movie.optString("id")
        thread {
            try {
                val (parentCode, parentRaw) = request("/rest/v1/movies?select=id,title,content_type&is_published=eq.true&content_type=eq.series&archived_at=is.null&order=title.asc&limit=500")
                if (parentCode !in 200..299) throw Exception(parentRaw.take(180))
                val parents = JSONArray(parentRaw)
                runOnUiThread {
                    val wrap = column().apply { setPadding(dp(8), dp(6), dp(8), dp(6)) }
                    fun editField(value: String, hintText: String, numeric: Boolean = false, multiline: Boolean = false) =
                        EditText(this).apply {
                            setText(value); hint = hintText; setTextColor(white); setHintTextColor(muted)
                            setPadding(dp(12), dp(10), dp(12), dp(10)); setBackground(surface(panelRaised))
                            if (numeric) inputType = 2
                            if (multiline) { minLines = 3; gravity = Gravity.TOP } else setSingleLine(true)
                        }
                    val title = editField(movie.optString("title"), "Title")
                    val synopsis = editField(movie.optString("synopsis"), "Synopsis", multiline = true)
                    val producer = editField(movie.optString("producer"), "Producer / studio")
                    val director = editField(movie.optString("director"), "Director")
                    val rating = editField(movie.optString("content_rating"), "Content rating")
                    val runtime = editField(if (movie.isNull("runtime_minutes")) "" else movie.optInt("runtime_minutes").toString(), "Runtime in minutes", numeric = true)
                    val typeValues = listOf("movie", "series", "episode", "documentary", "short_film", "movie_part", "animation", "short_clip", "sermon", "course")
                    val typeLabels = listOf("Single movie", "Series", "Episode", "Documentary", "Short film", "Movie part", "Animation", "Short clip", "Sermon", "Course")
                    val typePicker = Spinner(this).apply {
                        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, typeLabels)
                        setSelection(typeValues.indexOf(movie.optString("content_type", "movie")).coerceAtLeast(0))
                    }
                    val parentPairs = mutableListOf<Pair<String, String>>()
                    for (i in 0 until parents.length()) {
                        val item = parents.getJSONObject(i)
                        if (item.optString("id") != movieId) parentPairs.add(item.optString("id") to item.optString("title"))
                    }
                    val parentPicker = Spinner(this).apply {
                        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                            listOf("Choose an existing series") + parentPairs.map { it.second })
                    }
                    val chooseSeriesArt = button("CHOOSE COVER ART FOR NEW SERIES", {
                        chooseSubmissionFile(posterPickerCode, "image/*")
                    })
                    val createSeries = button("＋  CREATE A NEW SERIES TITLE", {
                        createSeriesDraft { _, seriesName ->
                            Toast.makeText(this, "$seriesName submitted for review. Once approved, reopen this editor to attach the episode.", Toast.LENGTH_LONG).show()
                        }
                    }, true)
                    val currentParent = movie.optString("parent_content_id", "")
                    parentPicker.setSelection((parentPairs.indexOfFirst { it.first == currentParent } + 1).coerceAtLeast(0))
                    val season = editField(if (movie.isNull("season_number")) "" else movie.optInt("season_number").toString(), "Season number", numeric = true)
                    val episode = editField(if (movie.isNull("episode_number")) "" else movie.optInt("episode_number").toString(), "Episode number", numeric = true)
                    val part = editField(if (movie.isNull("part_number")) "" else movie.optInt("part_number").toString(), "Part number", numeric = true)
                    val episodeTitle = editField(movie.optString("episode_title"), "Episode title (optional)")
                    val parentLabel = text("PARENT SERIES / MOVIE", 9f, redSoft, true)
                    val seasonLabel = text("SEASON & EPISODE", 9f, redSoft, true)
                    val partLabel = text("MOVIE PART", 9f, redSoft, true)
                    fun syncEditorFields() {
                        val type = typeValues.getOrNull(typePicker.selectedItemPosition) ?: "movie"
                        val needsParent = type == "episode" || type == "movie_part"
                        parentLabel.visibility = if (needsParent) View.VISIBLE else View.GONE
                        parentPicker.visibility = if (needsParent) View.VISIBLE else View.GONE
                        chooseSeriesArt.visibility = if (type == "episode") View.VISIBLE else View.GONE
                        createSeries.visibility = if (type == "episode") View.VISIBLE else View.GONE
                        seasonLabel.visibility = if (type == "episode") View.VISIBLE else View.GONE
                        season.visibility = if (type == "episode") View.VISIBLE else View.GONE
                        episode.visibility = if (type == "episode") View.VISIBLE else View.GONE
                        episodeTitle.visibility = if (type == "episode" || type == "movie_part") View.VISIBLE else View.GONE
                        partLabel.visibility = if (type == "movie_part") View.VISIBLE else View.GONE
                        part.visibility = if (type == "movie_part") View.VISIBLE else View.GONE
                    }
                    typePicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = syncEditorFields()
                    }
                    wrap.addView(text("EDIT PUBLISHED CONTENT", 10f, redSoft, true))
                    wrap.addView(title); wrap.addView(synopsis); wrap.addView(producer); wrap.addView(director)
                    wrap.addView(runtime); wrap.addView(rating)
                    wrap.addView(text("CONTENT TYPE", 9f, redSoft, true)); wrap.addView(typePicker)
                    wrap.addView(parentLabel); wrap.addView(parentPicker)
                    wrap.addView(chooseSeriesArt); wrap.addView(createSeries)
                    wrap.addView(seasonLabel); wrap.addView(season); wrap.addView(episode)
                    wrap.addView(partLabel); wrap.addView(part); wrap.addView(episodeTitle)
                    syncEditorFields()
                    val scroll = ScrollView(this).apply { addView(wrap) }
                    android.app.AlertDialog.Builder(this).setTitle("Edit published title").setView(scroll)
                        .setNegativeButton("Cancel", null).setPositiveButton("Save changes") { _, _ ->
                            val newType = typeValues.getOrNull(typePicker.selectedItemPosition) ?: "movie"
                            val parentId = parentPairs.getOrNull(parentPicker.selectedItemPosition - 1)?.first
                            val seasonNo = season.text.toString().toIntOrNull()
                            val episodeNo = episode.text.toString().toIntOrNull()
                            val partNo = part.text.toString().toIntOrNull()
                            if (title.text.toString().isBlank()) {
                                Toast.makeText(this, "A title is required.", Toast.LENGTH_LONG).show(); return@setPositiveButton
                            }
                            if (newType == "episode" && (parentId == null || seasonNo == null || seasonNo < 1 || episodeNo == null || episodeNo < 1)) {
                                Toast.makeText(this, "Choose a parent series and valid season and episode numbers.", Toast.LENGTH_LONG).show(); return@setPositiveButton
                            }
                            if (newType == "movie_part" && (parentId == null || partNo == null || partNo < 1)) {
                                Toast.makeText(this, "Choose a parent movie and a valid part number.", Toast.LENGTH_LONG).show(); return@setPositiveButton
                            }
                            val parentType = parentPairs.getOrNull(parentPicker.selectedItemPosition - 1)?.let { pair ->
                                (0 until parents.length()).map { parents.getJSONObject(it) }.firstOrNull { it.optString("id") == pair.first }?.optString("content_type")
                            }
                            if (newType == "episode" && parentType != "series") {
                                Toast.makeText(this, "Episodes must belong to a published series.", Toast.LENGTH_LONG).show(); return@setPositiveButton
                            }
                            if (newType == "movie_part" && parentType != "movie") {
                                Toast.makeText(this, "Movie parts must belong to a published movie.", Toast.LENGTH_LONG).show(); return@setPositiveButton
                            }
                            val update = JSONObject()
                                .put("title", title.text.toString().trim())
                                .put("synopsis", synopsis.text.toString().trim())
                                .put("producer", producer.text.toString().trim())
                                .put("director", director.text.toString().trim().ifBlank { JSONObject.NULL })
                                .put("runtime_minutes", runtime.text.toString().toIntOrNull() ?: JSONObject.NULL)
                                .put("content_rating", rating.text.toString().trim().ifBlank { JSONObject.NULL })
                                .put("content_type", newType)
                                .put("parent_content_id", if (newType == "episode" || newType == "movie_part") parentId else JSONObject.NULL)
                                .put("season_number", if (newType == "episode") seasonNo else JSONObject.NULL)
                                .put("episode_number", if (newType == "episode") episodeNo else JSONObject.NULL)
                                .put("part_number", if (newType == "movie_part") partNo else JSONObject.NULL)
                                .put("episode_title", if (newType == "episode" || newType == "movie_part") episodeTitle.text.toString().trim().ifBlank { JSONObject.NULL } else JSONObject.NULL)
                                .put("updated_at", java.time.Instant.now().toString())
                            // Preserve the existing video, artwork, subtitles and alternate audio
                            // when a published movie is reclassified as a series episode.
                            thread {
                                val changed = request("/rest/v1/movies?id=eq.$movieId", "PATCH", update)
                                runOnUiThread {
                                    if (changed.first in 200..299) {
                                        Toast.makeText(this, "Published content updated. Existing media was preserved.", Toast.LENGTH_SHORT).show()
                                        openTab("Library")
                                    } else Toast.makeText(this, "Edit failed: " + changed.second.take(200), Toast.LENGTH_LONG).show()
                                }
                            }
                        }.show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Could not open editor: " + (friendlyErrorMessage(e, "")), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun loadCreatorSeries() {
        val loading = text("Loading your series…", 12f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/movie_submissions?select=id,title,status,movie_id,created_at,season_count&publisher_id=eq.$userId&content_type=eq.series&archived_at=is.null&order=created_at.desc&limit=100")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) {
                        content.addView(text("Could not load your series: " + friendlyBackendMessage(result.second, "Please try again."), 12f, red))
                        return@runOnUiThread
                    }
                    if (rows.length() == 0) content.addView(text("Your series will appear here. Create a series first, then use Add Episode on its card.", 12f, muted))
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val card = column().apply { setPadding(dp(14), dp(12), dp(14), dp(12)); background = surface(panel) }
                        card.addView(text(row.optString("title", "Untitled series"), 15f, white, true))
                        card.addView(text(row.optString("status", "draft").uppercase() + "  •  SERIES", 9f, redSoft, true))
                        val seasonCount = row.optInt("season_count", 1).coerceAtLeast(1)
                        card.addView(text("$seasonCount season" + if (seasonCount == 1) "" else "s", 11f, muted))
                        val seriesId = row.optString("movie_id").takeIf { it.isNotBlank() && it != "null" }
                        val submissionId = row.optString("id")
                        val parentKey = if (seriesId != null) "series:$seriesId" else "submission:$submissionId"
                        card.addView(button("＋  ADD EPISODE TO THIS SERIES", {
                            preferredEpisodeParentKey = parentKey
                            openTab("Add Episode")
                        }, true), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
                        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { content.removeView(loading); content.addView(text(friendlyErrorMessage(e, "Series list unavailable."), 12f, red)) }
            }
        }
    }

    private fun signedStudioObjectUrl(objectPath: String): String {
        if (objectPath.isBlank() || objectPath == "null") return ""
        val encodedPath = objectPath.split("/").joinToString("/") {
            java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val (code, raw) = request("/storage/v1/object/sign/oaflix-media/$encodedPath", "POST",
            JSONObject().put("expiresIn", 3600))
        if (code !in 200..299) throw Exception("Artwork preview is unavailable.")
        val signed = JSONObject(raw).optString("signedURL")
        if (signed.isBlank()) throw Exception("Artwork preview URL was not returned.")
        return if (signed.startsWith("http")) signed else base + "/storage/v1" + (if (signed.startsWith("/")) signed else "/$signed")
    }

    private fun loadCreatorSubmissions(adminAll: Boolean = false) {
        if (!adminAll && !isSuperAdmin) loadTrailerReviews(false)
        val loading = text(if (adminAll) "Loading unapproved submissions…" else "Loading your submissions…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val ownerFilter = if (adminAll && isSuperAdmin) "&movie_id=is.null" else "&publisher_id=eq.$userId"
                val (code, raw) = request("/rest/v1/movie_submissions?select=id,title,producer,synopsis,genres,content_warnings,status,content_type,created_at,requested_release_at,approved_release_at,poster_path,video_path,trailer_path,playback_sources,subtitle_tracks,audio_tracks,publisher_id,archived_at,archive_batch_id$ownerFilter&order=archived_at.desc.nullsfirst,created_at.desc&limit=100")
                if (code !in 200..299) throw Exception("Unable to load your submissions.")
                val rows = JSONArray(raw)
                val posterUrls = mutableMapOf<String, String>()
                for (i in 0 until rows.length()) {
                    val item = rows.optJSONObject(i) ?: continue
                    val path = item.optString("poster_path", "")
                    if (i < 12 && path.isNotBlank() && path != "null") {
                        posterUrls[item.optString("id")] = runCatching { signedStudioObjectUrl(path) }.getOrDefault("")
                    }
                }
                runOnUiThread {
                    content.removeView(loading)
                    if (code !in 200..299) { content.addView(text("Unable to load your submissions.", 13f, red)); return@runOnUiThread }
                    if(currentTab=="My Submissions") {
                        guideLoaded("creator.my-content","own-content-loaded")
                        guideRecord("creator.track-edit","status-loaded")
                    }
                    if (rows.length() == 0) content.addView(text("Your film submissions will appear here once you save a draft.", 13f, muted))
                    for (i in 0 until rows.length()) {
                        val item = rows.getJSONObject(i)
                        val tile = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.TOP
                            setPadding(dp(12), dp(12), dp(12), dp(12))
                            background = surface(panel, Color.rgb(53, 48, 53))
                        }
                        val posterUrl = posterUrls[item.optString("id")].orEmpty()
                        if (posterUrl.isNotBlank()) {
                            val poster = ImageView(this).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                background = surface(Color.rgb(35, 35, 40), Color.rgb(58, 58, 65))
                                clipToOutline = true
                                contentDescription = item.optString("title", "Content") + " poster"
                            }
                            loadReferencePoster(poster, posterUrl)
                            tile.addView(poster, LinearLayout.LayoutParams(dp(76), dp(108)).apply { rightMargin = dp(12) })
                        }
                        val details = column()
                        details.addView(text(item.optString("content_type", "movie").replace('_', ' ').uppercase(), 8f, redSoft, true))
                        details.addView(text(item.optString("title", "Untitled"), 14f, white, true).apply { setPadding(0, dp(4), 0, dp(3)) })
                        details.addView(text(item.optString("producer", ""), 10f, muted))
                        tile.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                        val archived = !item.isNull("archived_at") && item.optString("archived_at").isNotBlank()
                        val submissionStatus = if (archived) "IN TRASH" else item.optString("status", "draft").replace('_',' ').uppercase()
                        val statusTone = when (submissionStatus.lowercase()) {
                            "approved", "published" -> Color.rgb(111, 220, 166)
                            "rejected", "declined" -> Color.rgb(255, 125, 132)
                            "pending", "reviewing" -> Color.rgb(255, 190, 130)
                            else -> redSoft
                        }
                        details.addView(text(submissionStatus, 8f, statusTone, true).apply {
                            setPadding(dp(8), dp(5), dp(8), dp(5))
                            background = surface(Color.rgb(39, 29, 32), Color.rgb(75, 53, 58))
                        }.apply { setPadding(dp(7), dp(4), dp(7), dp(4)) })
                        val requestedDate = item.optString("requested_release_at", "")
                        val approvedDate = item.optString("approved_release_at", "").takeIf { it.isNotBlank() && it != "null" }
                        val shownDate = approvedDate ?: requestedDate.takeIf { it.isNotBlank() && it != "null" }
                        if (shownDate != null) details.addView(text((if (approvedDate != null) "APPROVED RELEASE: " else "PREFERRED RELEASE: ") + StudioReleaseDateEditPolicy.display(shownDate), 9f, muted))
                        if (!archived && (isSuperAdmin || item.optString("publisher_id") == userId)) {
                            val isDraft = item.optString("status") == "draft"
                            if (isDraft && item.optString("content_type") != "series" &&
                                (item.isNull("video_path") || item.optString("video_path").isBlank())) {
                                details.addView(text("Main video not uploaded. Finish this draft before it can appear in Reviews.", 11f, muted))
                            }
                            val editButton=button(if (isDraft) "FINISH DRAFT / SUBMIT FOR REVIEW" else "EDIT DETAILS / REPLACE MEDIA", { openExistingContentEditor(item.optString("id"), false, if (adminAll) "Library" else "My Submissions") }, true)
                            details.addView(editButton)
                            registerWalkthrough("creator.track-edit",editButton,"Track and edit","Open your own submission and deliberately save an edit.")
                            registerWalkthrough("admin.edit",editButton,"Edit content","Open the authorized editor and save an intentional change.")
                        }
                        val returnTab = if (adminAll) "Library" else "My Submissions"
                        details.addView(button(if (archived) "RESTORE FROM TRASH" else "MOVE TO TRASH", {
                            manageContentTrash(item.optString("id"), false, archived, returnTab, item.optString("title"))
                        }, true))
                        details.addView(button("DELETE PERMANENTLY", { permanentlyDeleteContent(item.optString("id"), false, returnTab, item.optString("title")) }))
                        content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
                    }
                }
            } catch (_: Exception) { runOnUiThread { content.removeView(loading); content.addView(text("Connection error loading your submissions.", 13f, red)) } }
        }
    }


    private fun openExistingContentEditor(id: String, isMovie: Boolean, returnTab: String) {
        if (id.isBlank()) return
        thread {
            try {
                fun readRow(table: String, rowId: String): JSONObject {
                    val result = request("/rest/v1/$table?id=eq.$rowId&select=*")
                    if (result.first !in 200..299) throw Exception(friendlyBackendMessage(result.second, "Could not load content."))
                    return JSONArray(result.second).optJSONObject(0) ?: throw Exception("Content is no longer available.")
                }
                val original = readRow(if (isMovie) "movies" else "movie_submissions", id)
                val linked = if (!isMovie) original.optString("movie_id").takeIf { it.isNotBlank() && it != "null" } else null
                val current = if (linked != null) readRow("movies", linked) else original
                val parentSubmissionId = if (isMovie) original.optString("submission_id").takeIf { it.isNotBlank() && it != "null" } else id
                runOnUiThread { showExistingContentEditor(current, id, isMovie, parentSubmissionId ?: id, returnTab, isMovie || linked != null) }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not open editor."), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showExistingContentEditor(item: JSONObject, id: String, isMovie: Boolean, folderId: String, returnTab: String, catalogueMode: Boolean) {
        val wrap = column().apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
        fun value(key: String) = if (item.isNull(key)) "" else item.optString(key)
        fun listValue(key: String) = item.optJSONArray(key)?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } } ?: ""
        fun field(label: String, initial: String, multi: Boolean = false, numeric: Boolean = false): EditText {
            wrap.addView(text(label, 10f, muted, true))
            return EditText(this).apply {
                setText(initial); setTextColor(white); setHintTextColor(muted); hint = label
                setPadding(dp(12), dp(9), dp(12), dp(9)); setBackground(surface(panelRaised))
                if (multi) { minLines = 3; gravity = Gravity.TOP } else setSingleLine(true)
                if (numeric) inputType = android.text.InputType.TYPE_CLASS_NUMBER
                wrap.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
        }
        val draftMode = !catalogueMode && value("status") == "draft" && item.isNull("archived_at")
        wrap.addView(text(if (draftMode) "Resume this draft. Keep any uploaded artwork, select missing files, then submit for review. No duplicate submission is created." else "Edit this title without creating a new submission or re-uploading existing media. Its review and publication permissions remain unchanged.", 12f, muted))
        val title = field("Title", value("title"))
        val producer = field("Producer / studio", value("producer"))
        val synopsis = field("Synopsis", value("synopsis"), true)
        val director = field("Director", value("director"))
        val cast = field("Cast (comma-separated)", listValue("cast_names"))
        val runtime = field("Runtime in minutes", value("runtime_minutes"), numeric = true)
        val rating = field("Content rating", value("content_rating"))
        val warnings = field("Content advisories / viewer guidance", listValue("content_warnings"), true)
        wrap.addView(text("Genres", 10f, muted, true))
        val genres = genreTextField(listValue("genres"))
        wrap.addView(genres, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        val episodeTitle = if (value("content_type") in listOf("episode", "movie_part")) field("Episode / part title", value("episode_title")) else null
        val canEditRelease = !catalogueMode || value("content_type") != "short_clip"
        val originalReleaseAt = value(if (catalogueMode) "release_date" else "requested_release_at")
        var editedReleaseAt = originalReleaseAt
        val minimumReleaseDays = StudioReleaseDateEditPolicy.minimumPickerDays(catalogueMode, isSuperAdmin)
        val chosen = linkedMapOf<String, Uri>()
        val labels = mutableMapOf<String, TextView>()
        val controls = mutableListOf<View>()
        if (canEditRelease) {
            wrap.addView(text(if (catalogueMode) "RELEASE DATE" else "PREFERRED RELEASE DATE", 10f, redSoft, true))
            val releaseLabel = text(StudioReleaseDateEditPolicy.display(editedReleaseAt), 13f, white, true)
            wrap.addView(releaseLabel)
            val guide = if (catalogueMode) {
                val lead = if (isSuperAdmin) "Choose tomorrow or later." else "Choose eight days or later (seven-day scheduling window)."
                lead + " Changing a released title to a future date makes playback unavailable until that date. Unpublished titles stay unpublished."
            } else "Choose eight days or later. This is a preferred date; an administrator still approves the release."
            wrap.addView(text(guide, 11f, muted))
            val releaseButton = button("CHOOSE RELEASE DATE", {
                val earliest = java.time.LocalDate.now().plusDays(minimumReleaseDays)
                val initial = StudioReleaseDateEditPolicy.localDate(editedReleaseAt)?.takeUnless { it.isBefore(earliest) } ?: earliest
                DatePickerDialog(this, { _, year, month, day ->
                    val selected = java.time.LocalDate.of(year, month + 1, day)
                    editedReleaseAt = StudioReleaseDateEditPolicy.atNoon(selected)
                    releaseLabel.text = StudioReleaseDateEditPolicy.display(editedReleaseAt)
                }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
                    datePicker.minDate = earliest.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.show()
            }, true)
            controls.add(releaseButton); wrap.addView(releaseButton)
            val resetRelease = button("KEEP CURRENT RELEASE DATE", {
                editedReleaseAt = originalReleaseAt
                releaseLabel.text = StudioReleaseDateEditPolicy.display(editedReleaseAt)
            })
            controls.add(resetRelease); wrap.addView(resetRelease)
        }
        fun picker(key: String, label: String, mime: String) {
            val pick = button(label, { chooseSubmissionFile(editMediaPickerCodes.getValue(key), mime) }, true)
            controls.add(pick); wrap.addView(pick)
            val current = text(if (value(key).isBlank()) "No uploaded file" else "Keep current file", 11f, muted)
            labels[key] = current; wrap.addView(current)
            val clear = button("KEEP CURRENT", { chosen.remove(key); current.tag = null; current.text = if (value(key).isBlank()) "No uploaded file" else "Keep current file" }, true)
            controls.add(clear); wrap.addView(clear)
        }
        picker("poster_path", if (value("poster_path").isBlank()) "CHOOSE TITLED POSTER" else "REPLACE TITLED POSTER", "image/*")
        picker("backdrop_path", if (value("backdrop_path").isBlank()) "CHOOSE FEATURED IMAGE (NO TITLE)" else "REPLACE FEATURED IMAGE (NO TITLE)", "image/*")
        if (value("content_type") != "series") picker("video_path", if (value("video_path").isBlank()) "CHOOSE MAIN VIDEO" else "REPLACE MAIN VIDEO", "video/*")
        picker("trailer_path", if (isSuperAdmin) "REPLACE TRAILER" else "UPLOAD TRAILER FOR APPROVAL", "video/*")
        if (!isSuperAdmin) wrap.addView(text("New trailers are reviewed by an administrator. Any existing approved trailer remains visible until a new one is approved.", 11f, muted))
        if (value("content_type") != "series") {
            wrap.addView(text("SUBTITLE TRACKS · SRT OR WEBVTT", 10f, redSoft, true))
            wrap.addView(text("Add or replace subtitles without uploading the video again. Other languages are kept.", 11f, muted))
            val existing = item.optJSONArray("subtitle_tracks") ?: JSONArray()
            StudioSubtitleText.languages.forEach { (language, label) ->
                val key = "subtitle_$language"
                val attached = (0 until existing.length()).any { index ->
                    existing.optJSONObject(index)?.let { StudioSubtitleText.languageCode(it.optString("language")) == language && it.optString("path").isNotBlank() } == true
                }
                val pick = button(if (attached) "REPLACE $label SUBTITLES" else "ADD $label SUBTITLES (.SRT / .VTT)", { chooseSubmissionFile(editMediaPickerCodes.getValue(key), "*/*") }, true)
                controls.add(pick); wrap.addView(pick)
                val labelView = text(if (attached) "$label subtitles: uploaded · keep current file" else "$label subtitles: not added", 11f, muted)
                labels[key] = labelView; wrap.addView(labelView)
                val keep = button("KEEP CURRENT", { chosen.remove(key); labelView.tag = null; labelView.text = if (attached) "$label subtitles: uploaded · keep current file" else "$label subtitles: not added" })
                controls.add(keep); wrap.addView(keep)
            }
        }
        wrap.addView(text("Replacing the main video also resets old quality versions and alternate audio so viewers cannot accidentally play the old cut. Existing subtitles are kept.", 11f, muted))
        val progress = text("", 12f, muted)
        wrap.addView(progress)
        val dialog = AlertDialog.Builder(this).setTitle(if (draftMode) "Finish draft" else "Edit content")
            .setView(ScrollView(this).apply { addView(wrap) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (draftMode) "Submit for review" else "Save changes", null)
            .apply { if (draftMode) setNeutralButton("Save draft", null) }.create()
        editMediaPickerResult = { key, uri ->
            chosen[key] = uri
            showPickedFile(uri, labels[key], video = key in listOf("video_path", "trailer_path"))
        }
        dialog.setOnDismissListener { editMediaPickerResult = null }
        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            val saveDraft = if (draftMode) dialog.getButton(AlertDialog.BUTTON_NEUTRAL) else null
            fun saveChanges(submitForReview: Boolean) {
                if (draftMode && submissionInProgress) {
                    progress.text = "An upload is already running. Please wait for it to finish."
                    return
                }
                if (title.text.isBlank() || producer.text.isBlank()) {
                    progress.text = "Title and producer are required."; return
                }
                val minutes = runtime.text.toString().trim()
                if (minutes.isNotEmpty() && (minutes.toIntOrNull() ?: 0) <= 0) {
                    progress.text = "Enter a positive runtime."; return
                }
                val typedGenres = StudioGenreText.parse(genres.text.toString())
                fun words(input: EditText) = JSONArray(input.text.toString().split(Regex("[\\n,]")).map { it.trim() }.filter { it.isNotBlank() })
                val patch = JSONObject().put("title", title.text.toString().trim()).put("producer", producer.text.toString().trim())
                    .put("synopsis", synopsis.text.toString().trim()).put("director", director.text.toString().trim().ifBlank { JSONObject.NULL })
                    .put("cast_names", words(cast)).put("runtime_minutes", minutes.toIntOrNull() ?: JSONObject.NULL)
                    .put("content_rating", rating.text.toString().trim().ifBlank { JSONObject.NULL })
                    .put("content_warnings", words(warnings)).put("genres", JSONArray(typedGenres))
                episodeTitle?.let { patch.put("episode_title", it.text.toString().trim().ifBlank { JSONObject.NULL }) }
                val replacements = chosen.toMap()
                val release = editedReleaseAt
                if (canEditRelease && StudioReleaseDateEditPolicy.changed(originalReleaseAt, release)) {
                    if (!StudioReleaseDateEditPolicy.allowed(release, java.time.Instant.now(), catalogueMode, isSuperAdmin)) {
                        progress.text = if (catalogueMode && isSuperAdmin) "Choose a future release date." else "Choose a release date at least seven days ahead."
                        return
                    }
                    patch.put(if (catalogueMode) "release_date" else "requested_release_at", release)
                }
                if (submitForReview) {
                    val missing = StudioDraftReviewPolicy.missingMedia(value("content_type")) { key ->
                        key in replacements || value(key).isNotBlank()
                    }
                    if (missing.isNotEmpty()) {
                        progress.text = "Add the missing " + missing.joinToString(", ") + " before submitting."
                        return
                    }
                    if (canEditRelease && !StudioDraftReviewPolicy.releaseAllowed(release, java.time.Instant.now())) {
                        progress.text = "Choose a preferred release date at least seven days ahead."
                        return
                    }
                }
                for ((key, uri) in replacements) {
                    if (key.startsWith("subtitle_")) {
                        if (fileSize(uri) > StudioSubtitleText.MAX_BYTES) { progress.text = "Subtitle files must be 2 MB or smaller."; return }
                        continue
                    }
                    val mime = fileMime(uri)
                    val image = key in listOf("poster_path", "backdrop_path")
                    if (image && (mime !in listOf("image/jpeg", "image/png", "image/webp") || fileSize(uri) > 10L * 1024 * 1024)) {
                        progress.text = "Artwork must be JPG, PNG or WebP up to 10 MB."; return
                    }
                    if (!image && (mime !in listOf("video/mp4", "video/webm", "video/quicktime") || fileSize(uri) > 2L * 1024 * 1024 * 1024)) {
                        progress.text = "Video must be MP4, WebM or MOV up to 2 GB."; return
                    }
                }
                if (draftMode) submissionInProgress = true
                save.isEnabled = false; saveDraft?.isEnabled = false; cancel.isEnabled = false; controls.forEach { it.isEnabled = false }; dialog.setCancelable(false)
                progress.text = if (submitForReview) "Preparing draft for review…" else "Saving changes…"
                thread {
                    var savedMedia: JSONObject? = null
                    val savedSubtitles = mutableSetOf<String>()
                    try {
                        val folder = "$userId/studio/$folderId"
                        // Confirm each text track before any unrelated media compression.
                        replacements.filterKeys { it.startsWith("subtitle_") }.forEach { (key, uri) ->
                            val language = key.removePrefix("subtitle_")
                            runOnUiThread { progress.text = "Uploading ${StudioSubtitleText.languages.getValue(language)} subtitles…" }
                            saveSubtitleToTitle(uri, language, folder, id, isMovie)
                            savedSubtitles.add(key)
                        }
                        for ((key, uri) in replacements.filterKeys { !it.startsWith("subtitle_") }) {
                            val image = key in listOf("poster_path", "backdrop_path")
                            runOnUiThread { progress.text = "Uploading " + key.replace("_path", "").replace('_', ' ') + "…" }
                            val prepared = if (image) uri else compressVideoForUpload(uri, progress, fitLandscape = key == "trailer_path" || value("content_type") != "short_clip")
                            val temporary = prepared != uri
                            try {
                                val mime = if (temporary) "video/mp4" else fileMime(prepared) ?: (if (image) "image/jpeg" else "video/mp4")
                                val extension = mime.substringAfter("/").replace("quicktime", "mov").replace("jpeg", "jpg")
                                val path = "$folder/${key.removeSuffix("_path")}-edit-${java.util.UUID.randomUUID()}.$extension"
                                val result = uploadStudioObject(prepared, path, mime)
                                if (result.first !in 200..299) throw Exception(friendlyBackendMessage(result.second, "Replacement upload failed."))
                                patch.put(key, path)
                            } finally { if (temporary) prepared.path?.let { File(it).delete() } }
                        }
                        runOnUiThread { progress.text = "Updating existing content…" }
                        val payload = JSONObject().put("p_submission_id", if (isMovie) JSONObject.NULL else id)
                            .put("p_movie_id", if (isMovie) id else JSONObject.NULL).put("p_changes", patch)
                        val saved = request("/rest/v1/rpc/studio_edit_existing_content", "POST", payload)
                        if (saved.first !in 200..299 || !runCatching { JSONObject(saved.second).optBoolean("saved") }.getOrDefault(false)) {
                            throw Exception(friendlyBackendMessage(saved.second, "Could not confirm saved changes."))
                        }
                        // A failed final confirmation must not force re-upload of media
                        // that was already saved successfully by the server.
                        savedMedia = patch
                        if (submitForReview) {
                            runOnUiThread { progress.text = "Checking saved media and confirming review submission…" }
                            val (readCode, raw) = request("/rest/v1/movie_submissions?id=eq.$id&select=id,status,content_type,poster_path,backdrop_path,video_path,archived_at")
                            if (readCode !in 200..299) throw Exception("Could not confirm the saved draft. Retry without replacing uploaded files.")
                            val confirmed = JSONArray(raw).optJSONObject(0) ?: throw Exception("The draft is no longer available.")
                            if (confirmed.optString("status") != "draft" || !confirmed.isNull("archived_at"))
                                throw Exception("This title's review status has changed. Refresh the list.")
                            val required = StudioDraftReviewPolicy.requiredPaths(confirmed.optString("content_type"))
                            for ((key, label) in required) {
                                val path = confirmed.optString(key).takeIf { !confirmed.isNull(key) && it.isNotBlank() }
                                    ?: throw Exception("$label is still missing. Select the file and try again.")
                                try { signedStudioObjectUrl(path) }
                                catch (_: Exception) { throw Exception("$label is not available in storage. Select it again.") }
                            }
                            finishSubmissionForReview(id, JSONObject().apply { if (canEditRelease) put("requested_release_at", release); put("status", "pending") }, draftOnly = true)
                        }
                        runOnUiThread {
                            if (draftMode) submissionInProgress = false
                            rememberGenres(typedGenres); dialog.dismiss()
                            guideRecord("creator.track-edit","edit-saved");guideRecord("admin.edit","edit-saved")
                            val queued = runCatching { !JSONObject(saved.second).isNull("trailer_review_id") }.getOrDefault(false)
                            if(submitForReview) {
                                guideRecord("creator.submit","submission-confirmed")
                                showSubmissionSuccess(title.text.toString())
                            } else {
                                Toast.makeText(this, if (queued) "Changes saved. Trailer submitted for approval." else "Changes saved.", Toast.LENGTH_LONG).show()
                                openTab(returnTab)
                            }
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            if (draftMode) submissionInProgress = false
                            savedSubtitles.forEach { key ->
                                chosen.remove(key); labels[key]?.tag = null; labels[key]?.text = "Subtitle uploaded · keep current file"
                            }
                            savedMedia?.let { savedPatch ->
                                for (key in replacements.keys) {
                                    if (savedPatch.has(key) && (key != "trailer_path" || isSuperAdmin)) {
                                        item.put(key, savedPatch.get(key))
                                        chosen.remove(key)
                                        labels[key]?.tag = null
                                        labels[key]?.text = "Uploaded · keep current file"
                                    }
                                }
                            }
                            progress.text = friendlyErrorMessage(e, "Update failed. Your existing content has not been removed.")
                            save.isEnabled = true; saveDraft?.isEnabled = true; cancel.isEnabled = true; controls.forEach { it.isEnabled = true }; dialog.setCancelable(true)
                        }
                    }
                }
            }
            save.setOnClickListener { saveChanges(draftMode) }
            saveDraft?.setOnClickListener { saveChanges(false) }
        }
        dialog.show()
    }

    private fun cleanupOrphanSubmissionMedia() {
        val listed = request("/rest/v1/rpc/studio_list_orphan_submission_media_paths", "POST", JSONObject())
        if (listed.first !in 200..299) return
        val paths = JSONArray(listed.second)
        val cleanedSubmissionIds = linkedSetOf<String>()
        for (index in 0 until paths.length()) {
            val storedPath = paths.optString(index)
            if (storedPath.isBlank()) continue
            val encoded = storedPath.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val connection = URL("$base/storage/v1/object/oaflix-media/$encoded").openConnection() as HttpURLConnection
            connection.requestMethod = "DELETE"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("apikey", key)
            connection.setRequestProperty("Authorization", "Bearer $token")
            val status = connection.responseCode
            (if (status in 200..299) connection.inputStream else connection.errorStream)?.close()
            connection.disconnect()
            if (status in 200..299 || status == 404) {
                val segments = storedPath.split("/")
                if (segments.size >= 4) cleanedSubmissionIds.add(segments[2])
            }
        }
        cleanedSubmissionIds.forEach { orphanId ->
            request("/rest/v1/studio_notifications?user_id=eq.$userId&entity_type=eq.movie_submission&entity_id=eq.$orphanId", "DELETE")
        }
    }

    private fun deleteSubmissionMediaFiles(submissionId: String) {
        val listed = request("/rest/v1/rpc/studio_submission_media_paths", "POST", JSONObject().put("p_submission_id", submissionId))
        if (listed.first !in 200..299) throw Exception("Could not list every media file for cleanup: " + listed.second.take(180))
        val paths = JSONArray(listed.second)
        val failures = mutableListOf<String>()
        for (index in 0 until paths.length()) {
            val storedPath = paths.optString(index)
            if (storedPath.isBlank()) continue
            val encoded = storedPath.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val connection = URL("$base/storage/v1/object/oaflix-media/$encoded").openConnection() as HttpURLConnection
            connection.requestMethod = "DELETE"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("apikey", key)
            connection.setRequestProperty("Authorization", "Bearer $token")
            val status = connection.responseCode
            if (status !in 200..299 && status != 404) failures.add("$storedPath (HTTP $status)")
            (if (status in 200..299) connection.inputStream else connection.errorStream)?.close()
            connection.disconnect()
        }
        if (failures.isNotEmpty()) throw Exception("Could not delete ${failures.size} media file(s): " + failures.take(2).joinToString("; "))
    }

    private fun manageContentTrash(id: String, movie: Boolean, restore: Boolean, returnTab: String, title: String) {
        if (id.isBlank()) return
        AlertDialog.Builder(this).setTitle(if (restore) "Restore from Trash?" else "Move to Trash?")
            .setMessage(if (restore) "Restore \"$title\" and the other content moved to Trash with it?" else "Temporarily delete \"$title\" and all linked episodes or parts. They will be hidden from viewers but can be restored later.")
            .setNegativeButton("Cancel", null).setPositiveButton(if (restore) "Restore" else "Move to Trash") { _, _ ->
                thread {
                    try {
                        val payload = JSONObject().put(if (movie) "p_movie_id" else "p_submission_id", id).put("p_archived", !restore)
                        val (code, raw) = request("/rest/v1/rpc/studio_set_content_archived", "POST", payload)
                        if (code !in 200..299) throw Exception(raw)
                        runOnUiThread {
                            Toast.makeText(this, if (restore) "Content restored." else "Content moved to Trash.", Toast.LENGTH_LONG).show()
                            openTab(returnTab)
                        }
                    } catch (e: Exception) { runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not update Trash."), Toast.LENGTH_LONG).show() } }
                }
            }.show()
    }

    private fun permanentlyDeleteContent(id: String, movie: Boolean, returnTab: String, title: String) {
        if (id.isBlank()) return
        AlertDialog.Builder(this).setTitle("Permanently delete this content?")
            .setMessage("Delete \"$title\" and ALL linked published and unpublished episodes or parts, including unshared media files? This cannot be undone.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete permanently") { _, _ ->
                thread {
                    try {
                        val rpc = if (movie) "studio_delete_movie_content_tree" else "studio_delete_submission_content"
                        val payload = JSONObject().put(if (movie) "p_movie_id" else "p_submission_id", id)
                        val (code, raw) = request("/rest/v1/rpc/$rpc", "POST", payload)
                        if (code !in 200..299) throw Exception(raw)
                        val paths = JSONArray(raw)
                        var failures = 0
                        for (index in 0 until paths.length()) {
                            val storedPath = paths.optString(index)
                            if (storedPath.isBlank()) continue
                            try {
                                val encoded = storedPath.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                                val connection = URL("$base/storage/v1/object/oaflix-media/$encoded").openConnection() as HttpURLConnection
                                try {
                                    connection.requestMethod = "DELETE"
                                    connection.connectTimeout = 15000; connection.readTimeout = 20000
                                    connection.setRequestProperty("apikey", key)
                                    connection.setRequestProperty("Authorization", "Bearer $token")
                                    val status = connection.responseCode
                                    if (status !in 200..299 && status != 404) failures++
                                    (if (status in 200..299) connection.inputStream else connection.errorStream)?.close()
                                } finally { connection.disconnect() }
                            } catch (_: Exception) { failures++ }
                        }
                        runOnUiThread {
                            val message = if (failures == 0) "Content permanently deleted." else "Content removed from MANIFEST. $failures media file(s) still need cleanup."
                            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                            openTab(returnTab)
                        }
                    } catch (e: Exception) { runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Delete failed."), Toast.LENGTH_LONG).show() } }
                }
            }.show()
    }

    private fun loadBrandIntroManager() {
        val panel=column().apply{setPadding(dp(16),dp(15),dp(16),dp(15));background=surface(panel,Color.rgb(75,38,44))}
        panel.addView(text("PLATFORM BRAND ASSET",9f,redSoft,true))
        panel.addView(text("The official MANIFEST opening is separate from optional publisher intros. Only Super Admins can replace it.",12f,muted))
        content.addView(panel,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
        val title=EditText(this).apply{hint="Official intro title";setText("MANIFEST Official Opening");setTextColor(white);setHintTextColor(muted);setPadding(dp(12),dp(12),dp(12),dp(12));setBackground(surface(panelRaised))}
        val selected=text("No official intro video selected.",11f,muted);brandIntroFileStatus=selected
        content.addView(title,LinearLayout.LayoutParams(-1,dp(52)).apply{bottomMargin=dp(8)})
        content.addView(button("CHOOSE OFFICIAL INTRO VIDEO",{chooseSubmissionFile(brandIntroPickerCode,"video/*")},true))
        content.addView(selected)
        content.addView(button("▶  PREVIEW SELECTED INTRO", {
            val chosen = selectedBrandIntroUri
            if (chosen == null) Toast.makeText(this, "Choose an intro video first.", Toast.LENGTH_SHORT).show()
            else try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(chosen, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Preview MANIFEST opening")) }
            catch (_: Exception) { Toast.makeText(this, "No compatible video player is installed.", Toast.LENGTH_LONG).show() }
        }))
        content.addView(text("MP4, WebM or MOV · maximum source size 2 GB · large videos are compressed for upload.",10f,muted))
        val progress=text("",11f,muted);content.addView(progress)
        content.addView(button("REPLACE OFFICIAL MANIFEST INTRO",{
            val uri=selectedBrandIntroUri;val label=title.text.toString().trim()
            if(uri==null||label.isBlank()){Toast.makeText(this,"Choose a video and enter its title.",Toast.LENGTH_LONG).show();return@button}
            val mime=fileMime(uri)?: ""
            if(mime !in listOf("video/mp4","video/webm","video/quicktime")||fileSize(uri)>2L*1024*1024*1024){Toast.makeText(this,"Choose MP4, WebM or MOV up to 2 GB.",Toast.LENGTH_LONG).show();return@button}
            selectedBrandIntroUri=null;progress.text="Uploading and setting the new official intro…"
            thread{
                try{
                    val existing=request("/rest/v1/video_intros?select=id&intro_kind=eq.brand&is_default=eq.true&is_active=eq.true")
                    if(existing.first !in 200..299)throw Exception("Could not check the current intro.")
                    val old=JSONArray(existing.second)
                    val prepared=compressVideoForUpload(uri,progress);val compressed=prepared!=uri
                    val uploadMime=if(compressed)"video/mp4" else mime
                    val path="$userId/studio/platform-intros/official-opening-${System.currentTimeMillis()}."+uploadMime.substringAfter("/").replace("quicktime","mov")
                    val up=uploadStudioObject(prepared,path,uploadMime);if(compressed)prepared.path?.let{File(it).delete()}
                    if(up.first !in 200..299)throw Exception("Intro upload failed: "+up.second.take(140))
                    val cleared=request("/rest/v1/video_intros?intro_kind=eq.brand&is_default=eq.true&is_active=eq.true","PATCH",JSONObject().put("is_default",false))
                    if(cleared.first !in 200..299)throw Exception("New file uploaded, but the current intro could not be switched.")
                    val body=JSONObject().put("title",label).put("intro_kind","brand").put("storage_path",path).put("is_active",true).put("is_default",true).put("created_by",userId)
                    val saved=request("/rest/v1/video_intros","POST",body)
                    if(saved.first !in 200..299){if(old.length()>0)request("/rest/v1/video_intros?id=eq."+old.getJSONObject(0).optString("id"),"PATCH",JSONObject().put("is_default",true));throw Exception("Could not save official intro: "+saved.second.take(140))}
                    runOnUiThread{Toast.makeText(this,"Official MANIFEST opening updated.",Toast.LENGTH_LONG).show();openTab("Brand Intro")}
                }catch(e:Exception){runOnUiThread{progress.text=friendlyErrorMessage(e, "Intro upload failed.")}}
            }
        },true))
        val history=text("Loading current official intro…",12f,muted);content.addView(history,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(18)})
        thread{
            try{
                val r=request("/rest/v1/video_intros?select=id,title,storage_path,is_active,is_default,created_at&intro_kind=eq.brand&order=created_at.desc&limit=20")
                val rows=JSONArray(r.second)
                runOnUiThread {
                    history.text = if (r.first in 200..299) "OFFICIAL INTRO LIBRARY · " + rows.length() + " video(s)" else "Could not load intro history."
                    if (r.first in 200..299) for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val entry = column().apply { setPadding(dp(13), dp(11), dp(13), dp(11)); background = surface(this@MainActivity.panel, Color.rgb(65,42,46)) }
                        val isCurrent = row.optBoolean("is_default") && row.optBoolean("is_active")
                        entry.addView(text((if (isCurrent) "● CURRENT OFFICIAL OPENING  " else "○ SAVED VERSION  ") + row.optString("title"), 12f, white, true))
                        entry.addView(text(if (isCurrent) "LIVE IN MANIFEST VIEWER" else if (row.optBoolean("is_active")) "AVAILABLE TO RESTORE" else "INACTIVE ARCHIVE", 9f, if (isCurrent) Color.rgb(111,220,166) else muted, true))
                        val path = row.optString("storage_path")
                        if (path.isNotBlank() && path != "null") {
                            entry.addView(button(if (isCurrent) "▶  PREVIEW CURRENT OPENING" else "▶  PREVIEW SAVED VERSION", { previewPrivateVideo(path, row.optString("title", "MANIFEST intro")) }))
                            if (!isCurrent) entry.addView(button("RESTORE THIS AS OFFICIAL OPENING", {
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("Restore this MANIFEST opening?")
                                    .setMessage("This saved version will become the official opening for viewers. The current version will remain in the library and can be restored later.")
                                    .setNegativeButton("Cancel", null)
                                    .setPositiveButton("RESTORE") { _, _ -> activateBrandIntroVersion(row.optString("id")) }
                                    .show()
                            }))
                        }
                        content.addView(entry, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                    }
                }
            }catch(_:Exception){runOnUiThread{history.text="Could not load intro history."}}
        }
    }

    private fun activateBrandIntroVersion(introId: String) {
        if (!isSuperAdmin || introId.isBlank()) return
        thread {
            try {
                val current = request("/rest/v1/video_intros?select=id&intro_kind=eq.brand&is_default=eq.true&is_active=eq.true")
                if (current.first !in 200..299) throw Exception("Could not verify the current official opening.")
                val previous = JSONArray(current.second)
                if ((0 until previous.length()).any { previous.getJSONObject(it).optString("id") == introId }) {
                    runOnUiThread { Toast.makeText(this, "That version is already the official opening.", Toast.LENGTH_SHORT).show() }
                    return@thread
                }
                val cleared = request(
                    "/rest/v1/video_intros?intro_kind=eq.brand&is_default=eq.true",
                    "PATCH",
                    JSONObject().put("is_default", false)
                )
                if (cleared.first !in 200..299) throw Exception("Could not safely switch away from the current opening.")
                val activated = request(
                    "/rest/v1/video_intros?id=eq.$introId&intro_kind=eq.brand",
                    "PATCH",
                    JSONObject().put("is_active", true).put("is_default", true)
                )
                if (activated.first !in 200..299) {
                    for (index in 0 until previous.length()) {
                        val oldId = previous.getJSONObject(index).optString("id")
                        if (oldId.isNotBlank()) request(
                            "/rest/v1/video_intros?id=eq.$oldId&intro_kind=eq.brand",
                            "PATCH",
                            JSONObject().put("is_active", true).put("is_default", true)
                        )
                    }
                    throw Exception("The saved version could not be activated. The previous official opening was restored.")
                }
                runOnUiThread {
                    Toast.makeText(this, "MANIFEST opening restored successfully.", Toast.LENGTH_LONG).show()
                    openTab("Brand Intro")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, friendlyErrorMessage(e, "Could not restore this MANIFEST opening."), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadGenres() {
        val nameInput = EditText(this).apply { hint = "New genre name"; setTextColor(white); setHintTextColor(muted); setSingleLine(); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        content.addView(nameInput, LinearLayout.LayoutParams(-1, dp(50)))
        content.addView(button("＋  ADD GENRE", {
            val name = nameInput.text.toString().trim()
            if (name.isBlank()) { nameInput.error = "Enter a genre name"; return@button }
            thread {
                val result = request("/rest/v1/content_genres", "POST", JSONObject().put("name", name))
                runOnUiThread { if (result.first in 200..299) openTab("Genres") else Toast.makeText(this, "Could not add genre: " + friendlyBackendMessage(result.second, "Please try again."), Toast.LENGTH_LONG).show() }
            }
        }, true))
        val loading = text("Loading genres…", 12f, muted); content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/content_genres?select=id,name,is_active,sort_order&order=sort_order.asc,name.asc")
                if (result.first !in 200..299) throw Exception(result.second)
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i); val id = row.optString("id"); val oldName = row.optString("name")
                        val tile = column().apply { setPadding(dp(13), dp(12), dp(13), dp(12)); background = surface(panel) }
                        tile.addView(text(oldName, 15f, white, true))
                        tile.addView(text(if (row.optBoolean("is_active", true)) "ACTIVE" else "INACTIVE", 10f, muted))
                        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                        actions.addView(button("RENAME", {
                            val edit = EditText(this).apply { setText(oldName); setTextColor(white) }
                            android.app.AlertDialog.Builder(this).setTitle("Rename genre").setView(edit).setNegativeButton("Cancel", null)
                                .setPositiveButton("Save") { _, _ ->
                                    val name = edit.text.toString().trim()
                                    if (name.isNotBlank()) thread {
                                        val changed = request("/rest/v1/content_genres?id=eq.$id", "PATCH", JSONObject().put("name", name).put("updated_at", java.time.Instant.now().toString()))
                                        runOnUiThread { if (changed.first in 200..299) openTab("Genres") else Toast.makeText(this, "Rename failed: " + changed.second.take(140), Toast.LENGTH_LONG).show() }
                                    }
                                }.show()
                        }), LinearLayout.LayoutParams(0, dp(44), 1f))
                        actions.addView(button("DELETE", {
                            android.app.AlertDialog.Builder(this).setTitle("Delete $oldName?").setMessage("This removes the genre from the reference list, not from existing titles.")
                                .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> thread {
                                    val deleted = request("/rest/v1/content_genres?id=eq.$id", "DELETE")
                                    runOnUiThread { if (deleted.first in 200..299) openTab("Genres") else Toast.makeText(this, "Delete failed: " + deleted.second.take(140), Toast.LENGTH_LONG).show() }
                                } }.show()
                        }), LinearLayout.LayoutParams(0, dp(44), 1f))
                        tile.addView(actions); content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    }
                }
            } catch (e: Exception) { runOnUiThread { content.removeView(loading); content.addView(text("Genre list unavailable: " + (friendlyErrorMessage(e, "")), 12f, red)) } }
        }
    }

    private fun refreshNotificationBell() {
        thread {
            try {
                val result = request("/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null&limit=100")
                if (result.first !in 200..299) return@thread
                val count = JSONArray(result.second).length()
                runOnUiThread {
                    unreadNotificationCount = count
                    notificationBellBadge?.apply {
                        text = if (count > 9) "9+" else count.toString()
                        visibility = if (count > 0) View.VISIBLE else View.GONE
                        contentDescription = "$count unread notifications"
                    }
                }
            } catch (_: Exception) { }
        }
    }

    private fun loadApprovedQueue() {
        val loading = text("Loading approved submissions…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/movie_submissions?select=id,title,producer,status,content_type,created_at,requested_release_at,approved_release_at&archived_at=is.null&status=in.(approved,published)&order=created_at.desc&limit=100")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) { content.addView(text("Unable to load approved titles. " + friendlyBackendMessage(result.second, "Please try again."), 13f, red)); return@runOnUiThread }
                    if (rows.length() == 0) {
                        val empty = column().apply { gravity = Gravity.CENTER; setPadding(dp(22), dp(30), dp(22), dp(30)); background = surface(panel, Color.rgb(61,43,47)) }
                        empty.addView(text("✓", 30f, redSoft, true))
                        empty.addView(text("NO APPROVED SUBMISSIONS YET", 11f, white, true))
                        empty.addView(text("Once a submission is approved, it will appear here.", 12f, muted))
                        content.addView(empty)
                    }
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val tile = column().apply { setPadding(dp(16), dp(15), dp(16), dp(15)); background = surface(panel, Color.rgb(65,42,46)) }
                        tile.addView(text(row.optString("title", "Untitled"), 16f, white, true))
                        tile.addView(text("BY  " + row.optString("producer", "Unknown creator"), 10f, muted))
                        tile.addView(text("✓  " + row.optString("status", "approved").uppercase(), 10f, Color.rgb(111,220,166), true).apply { setPadding(0, dp(8), 0, dp(4)) })
                        val approvedDate = row.optString("approved_release_at", "").takeIf { it.isNotBlank() && it != "null" }
                        val date = approvedDate ?: row.optString("requested_release_at", "")
                        if (date.isNotBlank() && date != "null") tile.addView(text((if (approvedDate != null) "Approved release: " else "Preferred release: ") + StudioReleaseDateEditPolicy.display(date), 10f, muted))
                        if (isSuperAdmin) tile.addView(button("EDIT DETAILS / RELEASE DATE", {
                            openExistingContentEditor(row.optString("id"), false, "Approved")
                        }, true))
                        content.addView(tile, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(9) })
                    }
                }
            } catch (e: Exception) { runOnUiThread { content.removeView(loading); content.addView(text(friendlyErrorMessage(e, "Approved titles unavailable."), 13f, red)) } }
        }
    }

    private fun loadTrailerReviews(admin: Boolean) {
        val section = column()
        content.addView(section, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        section.addView(text(if (admin) "TRAILERS AWAITING APPROVAL" else "MY TRAILER REVIEWS", 11f, redSoft, true))
        val loading = text("Checking trailer reviews…", 11f, muted)
        section.addView(loading)
        thread {
            try {
                val filter = if (admin) "&status=eq.pending" else "&creator_id=eq.$userId"
                val result = request("/rest/v1/studio_trailer_reviews?select=id,title,trailer_path,status,created_at&order=created_at.desc&limit=100$filter")
                if (result.first !in 200..299) throw Exception(friendlyBackendMessage(result.second, "Could not load trailer reviews."))
                val rows = JSONArray(result.second)
                runOnUiThread {
                    section.removeView(loading)
                    if (rows.length() == 0) {
                        section.addView(text(if (admin) "No trailers waiting for review." else "Upload a trailer from Edit details / Replace media to request approval.", 11f, muted))
                    }
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val reviewId = row.optString("id")
                        val title = row.optString("title", "Trailer")
                        val card = column().apply { setPadding(dp(12), dp(10), dp(12), dp(10)); background = surface(panelRaised) }
                        card.addView(text(title, 14f, white, true))
                        card.addView(text(row.optString("status").uppercase(Locale.US), 10f, muted, true))
                        if (admin) {
                            card.addView(button("▶  PREVIEW TRAILER", { previewPrivateVideo(row.optString("trailer_path"), "$title trailer") }, true))
                            card.addView(button("APPROVE TRAILER", { reviewTrailer(reviewId, "approved", title) }, true))
                            card.addView(button("REJECT TRAILER", { reviewTrailer(reviewId, "rejected", title) }))
                        }
                        section.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                    }
                }
            } catch (e: Exception) { runOnUiThread { loading.text = friendlyErrorMessage(e, "Trailer reviews unavailable.") } }
        }
    }

    private fun reviewTrailer(reviewId: String, decision: String, title: String) {
        AlertDialog.Builder(this).setTitle(if (decision == "approved") "Approve trailer?" else "Reject trailer?")
            .setMessage(if (decision == "approved") "Approve $title's trailer for its existing MANIFEST title. This does not release the main film or series early." else "Reject this trailer. The current approved trailer, if any, remains unchanged.")
            .setNegativeButton("Cancel", null).setPositiveButton("Confirm") { _, _ ->
                thread {
                    try {
                        val result = request("/rest/v1/rpc/studio_review_trailer", "POST", JSONObject().put("p_review_id", reviewId).put("p_decision", decision))
                        if (result.first !in 200..299) throw Exception(friendlyBackendMessage(result.second, "Could not save trailer decision."))
                        runOnUiThread { Toast.makeText(this, "Trailer " + decision + ".", Toast.LENGTH_LONG).show(); openTab("Reviews") }
                    } catch (e: Exception) { runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not review trailer."), Toast.LENGTH_LONG).show() } }
                }
            }.show()
    }

    private fun loadReviewQueue() {
        if (isSuperAdmin) loadTrailerReviews(true)
        val loading = text("Loading secure review queue…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                if (isSuperAdmin) cleanupOrphanSubmissionMedia()
                var filter = ""
                if (role == "moderator") {
                    val (assignmentCode, assignmentRaw) = request("/rest/v1/studio_submission_assignments?select=submission_id&moderator_id=eq.$userId")
                    if (assignmentCode !in 200..299) throw Exception("Could not load moderator assignments.")
                    val assigned = JSONArray(assignmentRaw)
                    val ids = (0 until assigned.length()).map { assigned.getJSONObject(it).optString("submission_id") }.filter { it.isNotBlank() }
                    if (ids.isEmpty()) {
                        runOnUiThread {
                            content.removeView(loading)
                            val emptyState = column().apply {
                                gravity = Gravity.CENTER; setPadding(dp(22), dp(30), dp(22), dp(30))
                                background = surface(panel, Color.rgb(61, 43, 47))
                            }
                            emptyState.addView(text("✓", 28f, redSoft, true))
                            emptyState.addView(text("YOU'RE ALL CAUGHT UP", 11f, white, true).apply { setPadding(0, dp(9), 0, dp(5)) })
                            emptyState.addView(text("No submissions are assigned to your review queue right now.", 12f, muted).apply { gravity = Gravity.CENTER })
                            content.addView(emptyState)
                        }
                        return@thread
                    }
                    filter = "&id=in.(" + ids.joinToString(",") + ")"
                }
                val (code, raw) = request("/rest/v1/movie_submissions?select=id,title,producer,synopsis,genres,content_warnings,publisher_id,status,content_type,created_at,poster_path,video_path,parent_content_id,parent_submission_id,requested_release_at,trailer_path&archived_at=is.null&status=in.(pending,rejected)&order=created_at.desc&limit=50$filter")
                if (code !in 200..299) throw Exception("Review queue request failed (HTTP $code): " + raw.take(220))
                val rows = JSONArray(raw)
                if (isSuperAdmin) {
                    for (index in rows.length() - 1 downTo 0) {
                        val rejected = rows.optJSONObject(index) ?: continue
                        if (rejected.optString("status") != "rejected") continue
                        val rejectedId = rejected.optString("id")
                        try {
                            deleteSubmissionMediaFiles(rejectedId)
                            val purged = request("/rest/v1/rpc/studio_purge_rejected_submission", "POST", JSONObject().put("p_submission_id", rejectedId))
                            if (purged.first in 200..299) rows.remove(index)
                        } catch (_: Exception) {
                            // Keep the rejected record visible if any file could not be removed.
                        }
                    }
                }
                runOnUiThread {
                    content.removeView(loading)
                    if (rows.length() == 0) {
                        val clear = column().apply {
                            gravity = Gravity.CENTER; setPadding(dp(22), dp(30), dp(22), dp(30))
                            background = surface(panel, Color.rgb(61, 43, 47))
                        }
                        clear.addView(text("✓", 28f, redSoft, true))
                        clear.addView(text("QUEUE CLEAR", 11f, white, true).apply { setPadding(0, dp(9), 0, dp(5)) })
                        clear.addView(text("There are no submissions waiting for review.", 12f, muted))
                        content.addView(clear)
                    }
                    for (i in 0 until rows.length()) {
                        val item = rows.getJSONObject(i)
                        val id = item.optString("id")
                        val contentType = item.optString("content_type", "movie")
                        val hasPoster = item.optString("poster_path").isNotBlank() && item.optString("poster_path") != "null"
                        val hasVideo = item.optString("video_path").isNotBlank() && item.optString("video_path") != "null"
                        val mediaReady = hasPoster && (hasVideo || contentType == "series")
                        val needsParent = contentType == "episode" || contentType == "movie_part"
                        val hasParentContent = item.optString("parent_content_id").isNotBlank() && item.optString("parent_content_id") != "null"
                        val hasParentSubmission = item.optString("parent_submission_id").isNotBlank() && item.optString("parent_submission_id") != "null"
                        // Episodes can resolve a linked parent submission inside the approval RPC once the series is approved.
                        val parentReady = !needsParent || hasParentContent || (contentType == "episode" && hasParentSubmission)
                        val canApprove = mediaReady && parentReady && item.optString("status") in listOf("pending", "rejected")
                        val tile = column().apply {
                            setPadding(dp(16), dp(16), dp(16), dp(16))
                            background = surface(panel, Color.rgb(65, 42, 46))
                        }
                        tile.addView(text(if (isModerator) "ASSIGNED SUBMISSION" else "SUBMISSION FOR REVIEW", 9f, redSoft, true).apply {
                            letterSpacing = .16f
                        })
                        tile.addView(text(item.optString("title", "Untitled"), 16f, white, true).apply {
                            setPadding(0, dp(6), 0, dp(3))
                        })
                        tile.addView(text("BY  " + item.optString("producer", "Unknown creator"), 10f, muted))
                        item.optJSONArray("genres")?.let { a ->
                            val labels = StudioGenreText.unique((0 until a.length()).map { a.optString(it) })
                            if (labels.isNotEmpty()) tile.addView(text("Genres: " + labels.joinToString(", "), 10f, muted))
                        }
                        val statusLabel = text(item.optString("status", "pending").uppercase(), 9f, redSoft, true).apply {
                            setPadding(dp(9), dp(6), dp(9), dp(6))
                            background = surface(Color.rgb(47, 25, 30), Color.rgb(101, 43, 51))
                        }
                        tile.addView(statusLabel, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10); bottomMargin = dp(5) })
                        if (isSuperAdmin) {
                            tile.addView(button("EDIT SUBMISSION / REPLACE MEDIA", { openExistingContentEditor(id, false, "Reviews") }, true))
                        }
                        if(guidedSession?.current=="admin.review") {
                            val reviewDetails=button("INSPECT SUBMISSION DETAILS",{
                                AlertDialog.Builder(this).setTitle(item.optString("title")).setMessage(item.optString("synopsis")+"\n\nStatus: "+item.optString("status")).setPositiveButton("Reviewed"){_,_->guideRecord("admin.review","submission-loaded")}.setNegativeButton("Close",null).show()
                            },true)
                            tile.addView(reviewDetails);registerWalkthrough("admin.review",reviewDetails,"Review submission","Inspect the existing submission details.")
                        }
                        if (hasVideo && (isSuperAdmin || isModerator)) {
                            val previewButton=button("▶  PREVIEW UPLOADED VIDEO", { previewPrivateVideo(item.optString("video_path"), item.optString("title", "submission")) }, true)
                            tile.addView(previewButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10); bottomMargin = dp(4) })
                            registerWalkthrough("admin.preview",previewButton,"Preview","Open the actual authorized video and wait for playback.")
                            if (isSuperAdmin) {
                                val downloadButton=button("↓  DOWNLOAD VIDEO FOR REVIEW", { downloadReviewVideo(item.optString("video_path"), item.optString("title", "submission")) })
                                tile.addView(downloadButton, LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(4) })
                                registerWalkthrough("admin.download",downloadButton,"Download","Confirm the private download and wait for Android to report success.")
                            }
                        } else if (!hasVideo && contentType != "series") {
                            tile.addView(text("VIDEO PREVIEW UNAVAILABLE — the publisher has not uploaded the main video yet.", 10f, muted))
                        }
                        val submittedTrailer = item.optString("trailer_path").takeIf { it.isNotBlank() && it != "null" }
                        if (submittedTrailer != null && (isSuperAdmin || isModerator)) tile.addView(button("▶  PREVIEW SUBMITTED TRAILER", {
                            previewPrivateVideo(submittedTrailer, item.optString("title") + " trailer")
                        }, true))
                        val requestedDate = item.optString("requested_release_at", "")
                        if (requestedDate.isNotBlank() && requestedDate != "null") {
                            tile.addView(text("PUBLISHER'S PREFERRED DATE: " + requestedDate.replace("T", " ").take(16), 11f, Color.rgb(255, 190, 130), true))
                        } else {
                            tile.addView(text("Publisher has not selected a preferred release date.", 10f, muted))
                        }
                        if (role == "super_admin" && canApprove) {
                            val decisions=column()
                            decisions.addView(button("APPROVE & PUBLISH NOW", { reviewNativeSubmission(id, "approved", "now") }, true))
                            if (requestedDate.isNotBlank() && requestedDate != "null") decisions.addView(button("APPROVE FOR PUBLISHER'S PREFERRED DATE", { reviewNativeSubmission(id, "approved", "requested", requestedDate) }))
                            decisions.addView(button("APPROVE & SCHEDULE — 1 WEEK", { reviewNativeSubmission(id, "approved", "week") }))
                            decisions.addView(button("REJECT", { reviewNativeSubmission(id, "rejected") }))
                            tile.addView(decisions);registerWalkthrough("admin.decision",decisions,"Review decision","Choose a real moderation decision only for content you intend to moderate. Skip if no action is appropriate.")
                        } else if (role == "super_admin" && !mediaReady) {
                            if (!hasPoster) tile.addView(text("BLOCKED: Add the cover artwork before approval.", 10f, Color.rgb(255, 190, 130)))
                            if (contentType != "series" && !hasVideo) tile.addView(text("BLOCKED: Upload the video file before approval.", 10f, Color.rgb(255, 190, 130)))
                        } else if (role == "super_admin" && needsParent && !parentReady) {
                            val parentMessage = if (contentType == "episode") {
                                "BLOCKED: Link this episode to its parent series. The series must be approved before this episode can go live."
                            } else {
                                "BLOCKED: Link this movie part to its published parent movie first."
                            }
                            tile.addView(text(parentMessage, 10f, Color.rgb(255, 190, 130)))
                        }
                        if (isSuperAdmin) {
                            tile.addView(button("MOVE TO TRASH", { manageContentTrash(id, false, false, "Reviews", item.optString("title")) }, true))
                            tile.addView(button("DELETE PERMANENTLY", { permanentlyDeleteContent(id, false, "Reviews", item.optString("title")) }))
                        }
                        content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
                    }
                }
            } catch (e: Exception) { runOnUiThread { content.removeView(loading); content.addView(text(friendlyErrorMessage(e, "Review queue unavailable."), 13f, red)) } }
        }
    }

    private fun reviewNativeSubmission(id: String, decision: String, releaseMode: String = "now", requestedReleaseAt: String? = null) {
        val notesInput = EditText(this).apply {
            hint = if (decision == "rejected") "Reason for rejection (required)" else "Admin notes (optional)"
            setTextColor(white); setHintTextColor(muted); setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(if (decision == "approved") {
                when (releaseMode) {
                    "week" -> "Approve and schedule for exactly 1 week?"
                    "requested" -> "Approve for the publisher's preferred release date?"
                    else -> "Publish immediately?"
                }
            } else "Reject this submission?")
            .setView(notesInput)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Confirm") { _, _ ->
                val notes = notesInput.text.toString().trim()
                if (decision == "rejected" && notes.isBlank()) {
                    Toast.makeText(this, "A rejection reason is required.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                thread {
                    try {
                        val payload = JSONObject().put("p_submission_id", id)
                            .put("p_decision", decision)
                            .put("p_release_at", if (decision == "approved") {
                                when (releaseMode) {
                                    "requested" -> requestedReleaseAt ?: throw Exception("The publisher did not provide a preferred release date.")
                                    "week" -> java.time.Instant.now().plusSeconds(7L * 24L * 60L * 60L).toString()
                                    else -> java.time.Instant.now().toString()
                                }
                            } else JSONObject.NULL)
                            .put("p_admin_notes", notes.ifBlank { JSONObject.NULL })
                        val (code, raw) = request("/rest/v1/rpc/admin_review_movie_submission", "POST", payload)
                        var rejectionCleanupNote = ""
                        if (code in 200..299 && decision == "rejected") {
                            try {
                                deleteSubmissionMediaFiles(id)
                                val purged = request(
                                    "/rest/v1/rpc/studio_purge_rejected_submission",
                                    "POST",
                                    JSONObject().put("p_submission_id", id)
                                )
                                if (purged.first !in 200..299) throw Exception(purged.second.take(220))
                            } catch (cleanupError: Exception) {
                                rejectionCleanupNote = " Rejection saved, but permanent media cleanup needs attention: " + (friendlyErrorMessage(cleanupError, "unknown error"))
                            }
                        }
                        runOnUiThread {
                            if (code in 200..299) {
                                Toast.makeText(this, if (decision == "approved") "Approved and published successfully." else "Submission rejected." + rejectionCleanupNote, Toast.LENGTH_LONG).show()
                                guideRecord("admin.decision","decision-confirmed")
                                openTab(if (decision == "approved") "Approved" else "Reviews")
                                if(guidedSession?.current=="admin.decision" && guidedSession?.complete==true) content.getChildAt(1)?.let{registerWalkthrough("admin.decision",it,"Review saved","The server confirmed the review decision.")}
                            } else {
                                val detail = friendlyBackendMessage(raw, "We couldn't complete this review. Please try again.")
                                android.app.AlertDialog.Builder(this)
                                    .setTitle("Could not complete review")
                                    .setMessage(detail)
                                    .setPositiveButton("OK", null)
                                    .show()
                            }
                        }
                    } catch (e: Exception) { runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Review failed."), Toast.LENGTH_LONG).show() } }
                }
            }.show()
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
        lateinit var saveCourseButton: TextView
        saveCourseButton = button("SAVE COURSE DRAFT", {
            val titleValue = titleInput.text.toString().trim()
            if (titleValue.isBlank()) { status.text = "A course title is required."; return@button }
            saveCourseButton.isEnabled = false
            saveCourseButton.text = "SAVING…"
            status.setTextColor(muted); status.text = "Saving your course draft…"
            val slug = titleValue.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') +
                "-" + System.currentTimeMillis().toString().takeLast(6)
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
                            saveCourseButton.text = "SAVED ✓"
                            status.setTextColor(Color.rgb(110, 220, 150))
                            status.text = "Success! Your course draft has been saved."
                            Toast.makeText(this, "Course draft saved.", Toast.LENGTH_SHORT).show()
                            renderTab("Learn")
                        } else {
                            saveCourseButton.text = "CHECK COURSES"
                            saveCourseButton.isEnabled = true
                            saveCourseButton.setOnClickListener { openTab("Learn") }
                            status.setTextColor(red)
                            status.text = friendlyBackendMessage(result.second, "We couldn't confirm that your course was saved. Check your courses before trying again.")
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        saveCourseButton.text = "CHECK COURSES"
                        saveCourseButton.isEnabled = true
                        saveCourseButton.setOnClickListener { openTab("Learn") }
                        status.setTextColor(red)
                        status.text = friendlyErrorMessage(e, "We couldn't confirm that your course was saved. Check your courses before trying again.")
                    }
                }
            }
        }, true)
        form.addView(saveCourseButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(14) })
        content.addView(form, 0)
    }


    private fun loadCourses() {
        val loading = text("Loading MANIFEST LEARN courses…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/studio_courses?select=id,title,description,level,status,created_by&order=created_at.desc&limit=50")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) {
                        content.addView(text("Unable to load courses: " + friendlyBackendMessage(result.second, "Please try again."), 12f, red))
                        return@runOnUiThread
                    }
                    if (rows.length() == 0) content.addView(text("No courses are available yet.", 13f, muted))
                    for (i in 0 until rows.length()) {
                        val course = rows.getJSONObject(i)
                        val id = course.optString("id")
                        val tile = column().apply {
                            setPadding(dp(15), dp(14), dp(15), dp(14))
                            background = surface(panel, Color.rgb(65, 36, 38))
                        }
                        tile.addView(text(course.optString("title", "Untitled course"), 16f, white, true))
                        tile.addView(text(course.optString("description", ""), 11f, muted))
                        tile.addView(text(course.optString("level", "beginner").uppercase() + "  •  " +
                            course.optString("status", "draft").uppercase(), 9f, redSoft, true))
                        tile.addView(button("MANAGE COURSE OUTLINE  →", { openCourseOutline(id, course.optString("title")) }, true),
                            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
                        content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    content.removeView(loading)
                    content.addView(text(friendlyErrorMessage(e, "Courses could not be loaded."), 12f, red))
                }
            }
        }
    }

    private fun openCourseOutline(courseId: String, courseTitle: String) {
        content.removeAllViews()
        heading(courseTitle, "Build the course structure with modules and lessons.")
        content.addView(button("＋  ADD MODULE", { showAddModule(courseId, courseTitle) }, true),
            LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        content.addView(button("＋  ADD ASSESSMENT OUTLINE", { showAddAssessment(courseId, courseTitle) }),
            LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(14) })
        val loading = text("Loading modules…", 12f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/studio_course_modules?select=id,title,summary,position&course_id=eq.$courseId&order=position.asc")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) {
                        content.addView(text("Could not load modules: " + friendlyBackendMessage(result.second, "Please try again."), 12f, red))
                        return@runOnUiThread
                    }
                    if (rows.length() == 0) content.addView(text("No modules yet. Add the first module to structure this course.", 12f, muted))
                    for (i in 0 until rows.length()) {
                        val module = rows.getJSONObject(i)
                        val moduleId = module.optString("id")
                        val card = column().apply {
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            background = surface(panel, Color.rgb(65, 36, 38))
                        }
                        card.addView(text("MODULE " + (i + 1), 9f, redSoft, true))
                        card.addView(text(module.optString("title", "Untitled module"), 15f, white, true))
                        card.addView(text(module.optString("summary", ""), 11f, muted))
                        card.addView(button("＋  ADD LESSON", { showAddLesson(moduleId, courseId, courseTitle) }),
                            LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
                        content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
                        loadModuleLessons(moduleId, card)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    content.removeView(loading)
                    content.addView(text(friendlyErrorMessage(e, "Module list unavailable."), 12f, red))
                }
            }
        }
    }

    private fun loadModuleLessons(moduleId: String, container: LinearLayout) {
        thread {
            try {
                val result = request("/rest/v1/studio_course_lessons?select=id,title,content_type,duration_minutes&module_id=eq.$moduleId&order=position.asc")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    if (result.first !in 200..299) return@runOnUiThread
                    if (rows.length() == 0) {
                        container.addView(text("No lessons in this module yet.", 10f, muted))
                    } else {
                        container.addView(text("LESSONS", 9f, redSoft, true).apply { setPadding(0, dp(8), 0, dp(4)) })
                        for (i in 0 until rows.length()) {
                            val lesson = rows.getJSONObject(i)
                            container.addView(text((i + 1).toString() + ". " + lesson.optString("title") +
                                "  •  " + lesson.optString("content_type").uppercase() +
                                (if (lesson.isNull("duration_minutes")) "" else "  •  " + lesson.optInt("duration_minutes") + " min"),
                                11f, white))
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun showAddModule(courseId: String, courseTitle: String) {
        val titleInput = EditText(this).apply { hint = "Module title"; setTextColor(white); setHintTextColor(muted) }
        val summaryInput = EditText(this).apply { hint = "Short summary"; setTextColor(white); setHintTextColor(muted) }
        val wrap = column().apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(titleInput)
            addView(summaryInput)
        }
        android.app.AlertDialog.Builder(this).setTitle("Add course module").setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save module") { _, _ ->
                val titleValue = titleInput.text.toString().trim()
                if (titleValue.isBlank()) { Toast.makeText(this, "Module title is required.", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val payload = JSONObject().put("course_id", courseId).put("title", titleValue)
                    .put("summary", summaryInput.text.toString().trim())
                thread {
                    val result = request("/rest/v1/studio_course_modules", "POST", payload)
                    runOnUiThread {
                        if (result.first in 200..299) openCourseOutline(courseId, courseTitle)
                        else Toast.makeText(this, "Module save failed: " + friendlyBackendMessage(result.second, "Please try again."), Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun showAddLesson(moduleId: String, courseId: String, courseTitle: String) {
        val titleInput = EditText(this).apply { hint = "Lesson title"; setTextColor(white); setHintTextColor(muted) }
        val bodyInput = EditText(this).apply {
            hint = "Lesson content or learning instructions"
            setTextColor(white); setHintTextColor(muted); minLines = 3; gravity = Gravity.TOP
        }
        val typePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("text", "video", "resource", "quiz"))
        }
        val durationInput = EditText(this).apply {
            hint = "Duration in minutes (optional)"
            setTextColor(white); setHintTextColor(muted); inputType = 2
        }
        val wrap = column().apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(titleInput); addView(bodyInput); addView(typePicker); addView(durationInput)
        }
        android.app.AlertDialog.Builder(this).setTitle("Add lesson").setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save lesson") { _, _ ->
                val titleValue = titleInput.text.toString().trim()
                if (titleValue.isBlank()) { Toast.makeText(this, "Lesson title is required.", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val payload = JSONObject().put("module_id", moduleId).put("title", titleValue)
                    .put("content_type", typePicker.selectedItem.toString())
                    .put("body", bodyInput.text.toString().trim())
                    .put("duration_minutes", durationInput.text.toString().toIntOrNull() ?: JSONObject.NULL)
                thread {
                    val result = request("/rest/v1/studio_course_lessons", "POST", payload)
                    runOnUiThread {
                        if (result.first in 200..299) openCourseOutline(courseId, courseTitle)
                        else Toast.makeText(this, "Lesson save failed: " + friendlyBackendMessage(result.second, "Please try again."), Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun showAddAssessment(courseId: String, courseTitle: String) {
        val titleInput = EditText(this).apply { hint = "Assessment title"; setTextColor(white); setHintTextColor(muted) }
        val instructionsInput = EditText(this).apply { hint = "Instructions / assessment brief"; setTextColor(white); setHintTextColor(muted); minLines = 3 }
        val scoreInput = EditText(this).apply { hint = "Passing score (1–100)"; setTextColor(white); setHintTextColor(muted); inputType = 2; setText("70") }
        val wrap = column().apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(titleInput); addView(instructionsInput); addView(scoreInput)
            addView(text("This saves the assessment outline. Question authoring and grading remain part of the learner-side course workflow.", 10f, muted))
        }
        android.app.AlertDialog.Builder(this).setTitle("Assessment outline").setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save outline") { _, _ ->
                val titleValue = titleInput.text.toString().trim()
                val score = scoreInput.text.toString().toIntOrNull() ?: 70
                if (titleValue.isBlank() || score !in 1..100) {
                    Toast.makeText(this, "Enter a title and a passing score from 1 to 100.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val payload = JSONObject().put("course_id", courseId).put("title", titleValue)
                    .put("instructions", instructionsInput.text.toString().trim())
                    .put("passing_score", score).put("questions", JSONArray())
                thread {
                    val result = request("/rest/v1/studio_course_assessments", "POST", payload)
                    runOnUiThread {
                        if (result.first in 200..299) {
                            Toast.makeText(this, "Assessment outline saved.", Toast.LENGTH_SHORT).show()
                            openCourseOutline(courseId, courseTitle)
                        } else Toast.makeText(this, "Assessment save failed: " + friendlyBackendMessage(result.second, "Please try again."), Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun loadCreators() {
        if (role != "super_admin") {
            content.addView(text("Creator membership management is reserved for Super Admins.", 13f, muted))
            return
        }
        content.addView(button("＋  ADD EXISTING MANIFEST ACCOUNT", { showAddCreator() }, true),
            LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(14) })
        val loading = text("Loading creator access…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/studio_memberships?select=user_id,role,status,created_at&order=created_at.desc&limit=100")
                val rows = JSONArray(result.second)
                val memberIds = (0 until rows.length()).mapNotNull { index ->
                    rows.optJSONObject(index)?.optString("user_id")?.takeIf { it.isNotBlank() && it != "null" }
                }.distinct()
                val namesById = mutableMapOf<String, String>()
                if (memberIds.isNotEmpty()) {
                    val profileResult = request("/rest/v1/profiles?select=user_id,display_name&user_id=in.(" + memberIds.joinToString(",") + ")")
                    if (profileResult.first in 200..299) {
                        val profiles = JSONArray(profileResult.second)
                        for (p in 0 until profiles.length()) {
                            val profile = profiles.optJSONObject(p) ?: continue
                            val profileId = profile.optString("user_id")
                            val displayName = profile.optString("display_name").trim()
                            if (profileId.isNotBlank() && displayName.isNotBlank()) namesById[profileId] = displayName
                        }
                    }
                }
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) {
                        content.addView(text("Unable to load memberships: " + friendlyBackendMessage(result.second, "Please try again."), 12f, red))
                        return@runOnUiThread
                    }
                    if(currentTab=="Creators") guideLoaded("admin.creators","creators-loaded")
                    if (rows.length() == 0) content.addView(text("No Studio memberships yet.", 13f, muted))
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val id = row.optString("user_id")
                        val currentRole = row.optString("role", "creator")
                        val currentStatus = row.optString("status", "active")
                        val tile = column().apply {
                            setPadding(dp(14), dp(13), dp(14), dp(13))
                            background = surface(panel, Color.rgb(65, 36, 38))
                        }
                        val memberName = namesById[id]?.takeIf { it.isNotBlank() } ?: if (id == userId) userEmail.ifBlank { "Administrator" } else "Name not set"
                        tile.addView(text(if (id == userId) "YOUR ADMIN ACCOUNT" else "STUDIO MEMBER", 9f, redSoft, true))
                        tile.addView(text(memberName, 16f, white, true).apply { setPadding(0, dp(5), 0, dp(3)) })
                        tile.addView(text("ACCOUNT ID", 9f, muted, true).apply { setPadding(0, dp(5), 0, dp(2)) })
                        tile.addView(text(id, 11f, white, true))
                        tile.addView(button("COPY ACCOUNT ID", {
                            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MANIFEST Creator Account ID", id))
                            Toast.makeText(this, "Creator account ID copied.", Toast.LENGTH_SHORT).show()
                        }, false), LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(7); bottomMargin = dp(7) })
                        val rolePicker = Spinner(this).apply {
                            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                                listOf("creator", "moderator", "super_admin"))
                            setSelection(listOf("creator", "moderator", "super_admin").indexOf(currentRole).coerceAtLeast(0))
                            isEnabled = id != userId
                        }
                        val statusPicker = Spinner(this).apply {
                            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                                listOf("active", "suspended"))
                            setSelection(if (currentStatus == "suspended") 1 else 0)
                            isEnabled = id != userId
                        }
                        tile.addView(text("ROLE", 9f, muted, true))
                        tile.addView(rolePicker)
                        tile.addView(text("ACCESS STATUS", 9f, muted, true).apply { setPadding(0, dp(7), 0, 0) })
                        tile.addView(statusPicker)
                        if (id != userId) {
                            tile.addView(button("SAVE ACCESS CHANGES", {
                                val update = JSONObject()
                                    .put("role", rolePicker.selectedItem.toString())
                                    .put("status", statusPicker.selectedItem.toString())
                                thread {
                                    val changed = request("/rest/v1/studio_memberships?user_id=eq.$id", "PATCH", update)
                                    runOnUiThread {
                                        if (changed.first in 200..299) {
                                            Toast.makeText(this, "Membership updated.", Toast.LENGTH_SHORT).show()
                                            openTab("Creators")
                                        } else Toast.makeText(this, "Update failed: " + changed.second.take(160), Toast.LENGTH_LONG).show()
                                    }
                                }
                            }, true), LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
                        } else {
                            tile.addView(text("Your own administrator access is protected in this screen.", 10f, muted))
                        }
                        content.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    content.removeView(loading)
                    content.addView(text(friendlyErrorMessage(e, "Creator access could not be loaded."), 12f, red))
                }
            }
        }
    }

    private fun showAddCreator() {
        if (role != "super_admin") return
        val field = EditText(this).apply {
            hint = "Existing MANIFEST user UUID"
            setTextColor(white); setHintTextColor(muted)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val rolePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("creator", "moderator"))
        }
        val wrap = column().apply {
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(field, LinearLayout.LayoutParams(-1, dp(54)))
            addView(text("Studio role", 10f, muted, true))
            addView(rolePicker)
            addView(text("This adds an existing authenticated MANIFEST account. It does not create an account or send an email invitation.", 11f, muted))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Add Studio member")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add member") { _, _ ->
                val id = field.text.toString().trim()
                if (!id.matches(Regex("^[0-9a-fA-F-]{36}$"))) {
                    Toast.makeText(this, "Enter a valid existing user UUID.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val payload = JSONObject()
                    .put("user_id", id)
                    .put("role", rolePicker.selectedItem.toString())
                    .put("status", "active")
                    .put("created_by", userId)
                thread {
                    val result = request("/rest/v1/studio_memberships", "POST", payload)
                    runOnUiThread {
                        if (result.first in 200..299) {
                            Toast.makeText(this, "Studio access added.", Toast.LENGTH_SHORT).show()
                            openTab("Creators")
                        } else Toast.makeText(this, "Could not add member: " + friendlyBackendMessage(result.second, "Please try again."), Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun analyticsMetric(title: String, value: String, note: String): LinearLayout {
        val box = column().apply {
            setPadding(dp(15), dp(15), dp(15), dp(15))
            background = surface(panel, Color.rgb(62, 48, 53))
        }
        box.addView(text(title.uppercase(), 8.5f, muted, true).apply { letterSpacing = .08f })
        box.addView(text(value, 25f, white, true).apply { setPadding(0, dp(8), 0, dp(2)) })
        box.addView(text(note, 10f, muted))
        return box
    }

    private fun loadAudienceAnalytics() {
        if (role != "super_admin") return
        val loading = text("Loading audience intelligence from Viewer activity…", 12f, muted)
        content.addView(loading)
        thread {
            try {
                val uniqueAudience = linkedSetOf<String>()
                val dailyViews = linkedMapOf<String, Int>()
                val movieViews = linkedMapOf<String, Int>()
                var totalViews = 0
                var observedViews = 0
                var hasExactTotal = false
                var start = 0
                val pageSize = 1000
                var pageCount: Int
                do {
                    val connection = (URL(base + "/rest/v1/movie_views?select=user_id,created_at,movie_id&order=created_at.desc").openConnection() as HttpURLConnection)
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 20000
                    connection.setRequestProperty("apikey", key)
                    connection.setRequestProperty("Authorization", "Bearer " + token)
                    connection.setRequestProperty("Accept", "application/json")
                    connection.setRequestProperty("Prefer", "count=exact")
                    connection.setRequestProperty("Range", start.toString() + "-" + (start + pageSize - 1))
                    val code = connection.responseCode
                    val raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                        ?.bufferedReader()?.use { it.readText() } ?: ""
                    if (code !in 200..299) throw Exception("Viewer analytics are not available to this account.")
                    val range = connection.getHeaderField("Content-Range") ?: ""
                    val totalFromHeader = range.substringAfter('/').toIntOrNull()
                    val page = JSONArray(raw)
                    if (start == 0 && totalFromHeader != null) {
                        totalViews = totalFromHeader
                        hasExactTotal = true
                    }
                    observedViews += page.length()
                    for (i in 0 until page.length()) {
                        val event = page.optJSONObject(i) ?: continue
                        val user = event.optString("user_id", "")
                        if (user.isNotBlank() && user != "null") uniqueAudience.add(user)
                        val day = event.optString("created_at", "").take(10)
                        if (day.length == 10) dailyViews[day] = (dailyViews[day] ?: 0) + 1
                        val movieId = event.optString("movie_id", "")
                        if (movieId.isNotBlank() && movieId != "null") movieViews[movieId] = (movieViews[movieId] ?: 0) + 1
                    }
                    connection.disconnect()
                    pageCount = page.length()
                    start += pageCount
                } while (pageCount == pageSize && (!hasExactTotal || start < totalViews))
                if (!hasExactTotal) totalViews = observedViews
                val audience = uniqueAudience.size
                val repeatViews = (totalViews - audience).coerceAtLeast(0)
                val movieTitles = linkedMapOf<String, String>()
                try {
                    val (movieCode, movieRaw) = request("/rest/v1/movies?select=id,title&limit=1000")
                    if (movieCode in 200..299) {
                        val movieRows = JSONArray(movieRaw)
                        for (i in 0 until movieRows.length()) {
                            val movie = movieRows.optJSONObject(i) ?: continue
                            movieTitles[movie.optString("id")] = movie.optString("title", "Untitled")
                        }
                    }
                } catch (_: Exception) { }
                val topMovies = movieViews.entries.sortedByDescending { it.value }.take(5)
                val viewsPerViewer = if (audience > 0) String.format(Locale.US, "%.1f", totalViews.toDouble() / audience) else "0.0"
                runOnUiThread {
                    if (currentTab != "Analytics") return@runOnUiThread
                    content.removeView(loading)
                    val intro = column().apply {
                        setPadding(dp(17), dp(17), dp(17), dp(17))
                        background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                            intArrayOf(Color.rgb(59, 16, 25), Color.rgb(28, 19, 25), Color.rgb(20, 22, 27))).apply {
                            cornerRadius = dp(18).toFloat()
                            setStroke(dp(1), Color.rgb(104, 45, 55))
                        }
                    }
                    intro.addView(text("MANIFEST VIEWER  /  REAL ACTIVITY", 9f, redSoft, true).apply { letterSpacing = .15f })
                    intro.addView(text("Audience, not just plays.", 23f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) })
                    intro.addView(text("Audience counts distinct signed-in Viewer accounts. Views counts recorded movie-view events, including additional plays by returning viewers.", 11f, Color.rgb(218, 202, 207)))
                    content.addView(intro, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
                    guideLoaded("admin.analytics","analytics-loaded",intro)

                    val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    top.addView(analyticsMetric("Unique audience", audience.toString(), "Distinct signed-in accounts"), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
                    top.addView(analyticsMetric("Total views", totalViews.toString(), "Recorded movie-view events"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
                    content.addView(top, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                    bottom.addView(analyticsMetric("Additional views", repeatViews.toString(), "Events beyond one per unique account"), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
                    bottom.addView(analyticsMetric("Views / viewer", viewsPerViewer, "Average recorded views per person"), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(5) })
                    content.addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

                    sectionLabel("How to read this")
                    val explainer = column().apply {
                        setPadding(dp(15), dp(14), dp(15), dp(14))
                        background = surface(panel, Color.rgb(57, 49, 53))
                    }
                    explainer.addView(text("AUDIENCE  ≠  VIEWS", 10f, redSoft, true))
                    explainer.addView(text("Audience measures distinct signed-in Viewer accounts. Views measures recorded movie-view events. The difference helps reveal repeat engagement without counting the same person as a new audience member each time.", 11f, muted).apply { setPadding(0, dp(7), 0, 0) })
                    content.addView(explainer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

                    sectionLabel("Views over the last 7 days")
                    val trend = column().apply {
                        setPadding(dp(15), dp(14), dp(15), dp(14))
                        background = surface(panel, Color.rgb(57, 49, 53))
                    }
                    val dayKeys = mutableListOf<String>()
                    val dayLabels = mutableListOf<String>()
                    val keyFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                    val labelFormat = SimpleDateFormat("EEE", Locale.US)
                    for (offset in 6 downTo 0) {
                        val day = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -offset) }
                        dayKeys.add(keyFormat.format(day.time))
                        dayLabels.add(labelFormat.format(day.time))
                    }
                    val maxDay = (dayKeys.maxOfOrNull { dailyViews[it] ?: 0 } ?: 0).coerceAtLeast(1)
                    dayKeys.forEachIndexed { index, key ->
                        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        row.addView(text(dayLabels[index], 10f, muted, true), LinearLayout.LayoutParams(dp(38), -2))
                        val track = FrameLayout(this).apply { background = surface(Color.rgb(38, 37, 42), Color.rgb(54, 49, 54)) }
                        val value = dailyViews[key] ?: 0
                        val bar = View(this).apply {
                            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(red, Color.rgb(255, 91, 101))).apply { cornerRadius = dp(6).toFloat() }
                        }
                        val availableWidth = (resources.displayMetrics.widthPixels - dp(190)).coerceAtLeast(dp(28))
                        val barWidth = (availableWidth * (value.toFloat() / maxDay)).toInt().coerceAtLeast(if (value > 0) dp(5) else 0)
                        track.addView(bar, FrameLayout.LayoutParams(barWidth, dp(9), Gravity.CENTER_VERTICAL or Gravity.START))
                        row.addView(track, LinearLayout.LayoutParams(0, dp(18), 1f).apply { rightMargin = dp(10) })
                        row.addView(text(value.toString(), 10f, white, true), LinearLayout.LayoutParams(dp(30), -2))
                        trend.addView(row, LinearLayout.LayoutParams(-1, dp(24)))
                    }
                    content.addView(trend, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

                    if (topMovies.isNotEmpty()) {
                        sectionLabel("Most viewed titles")
                        topMovies.forEachIndexed { index, entry ->
                            val title = movieTitles[entry.key] ?: "Content " + entry.key.take(8)
                            val row = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(dp(13), dp(12), dp(13), dp(12))
                                background = surface(panel, Color.rgb(55, 47, 51))
                            }
                            row.addView(text((index + 1).toString().padStart(2, '0'), 11f, redSoft, true), LinearLayout.LayoutParams(dp(30), -2))
                            row.addView(text(title, 12f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
                            row.addView(text(entry.value.toString() + " views", 10f, muted))
                            content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
                        }
                    }
                    content.addView(text("Data source: movie_views recorded by Manifest Cinema. This screen reports available event data; it does not estimate untracked or anonymous viewing.", 10f, muted))
                    content.addView(button("REFRESH ANALYTICS", { refreshCurrentTab() }, true), LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(14) })
                }
            } catch (e: Exception) {
                runOnUiThread {
                    content.removeView(loading)
                    content.addView(text(friendlyErrorMessage(e, "Audience analytics could not be loaded."), 12f, red))
                    content.addView(button("TRY AGAIN", { refreshCurrentTab() }, true))
                }
            }
        }
    }

    private fun heading(title: String, subtitle: String) {
        content.addView(text("MANIFEST  /  STUDIO", 9f, redSoft, true).apply {
            letterSpacing = .22f; setPadding(0, 0, 0, dp(3))
        })
        content.addView(text(title, if (isWideLayout) 34f else 29f, white, true).apply {
            setPadding(0, dp(5), 0, dp(6))
        })
        content.addView(text(subtitle, 12f, muted).apply {
            setLineSpacing(dp(2).toFloat(), 1f); setPadding(0, 0, 0, dp(17))
        })
        content.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(red, Color.rgb(105, 32, 42), Color.TRANSPARENT))
        }, LinearLayout.LayoutParams(dp(92), dp(3)).apply { bottomMargin = dp(18) })
    }
    private fun openTab(tab: String) {
        val allowed = when {
            isSuperAdmin -> setOf("Overview", "Library", "Reviews", "Approved", "Creators", "Analytics", "Database Management", "Applications", "Feedback", "Genres", "Audit Logs", "Brand Intro", "Submit", "Series", "Upload Content", "Add Episode", "Learn", "Notifications", "Profile", "Account Profile", "My Studio", "Settings", "Analyst", "Update", "Shorts Editor", "Trailer AI", "Help Centre")
            isModerator -> setOf("Overview", "Reviews", "Notifications", "Profile", "Account Profile", "My Studio", "Settings", "Analyst", "Update", "Shorts Editor", "Trailer AI", "Help Centre")
            else -> setOf("Overview", "Library", "Submit", "Series", "Upload Content", "Add Episode", "My Submissions", "Learn", "Notifications", "Profile", "Account Profile", "My Studio", "Settings", "Analyst", "Update", "Shorts Editor", "Trailer AI", "Help Centre")
        }
        if (tab !in allowed) {
            Toast.makeText(this, "This section is not available for your Studio role.", Toast.LENGTH_SHORT).show()
            return
        }
        if (currentTab != tab) tabHistory.add(currentTab)
        currentTab = tab
        renderTab(tab)
        buildNav()
        // On compact layouts, selecting a destination dismisses the drawer.
        // The hamburger button can reopen it whenever the user needs another section.
        if (useSidebar && !isWideLayout) toggleAdminDrawer(false)
        refreshTabCounters()
    }
    private fun openPreviousTab() {
        val previous = if (tabHistory.isNotEmpty()) tabHistory.removeAt(tabHistory.lastIndex) else "Overview"
        currentTab = previous
        renderTab(previous)
        buildNav()
        if (useSidebar) toggleAdminDrawer(false)
        refreshTabCounters()
    }
    private fun refreshCurrentTab() {
        val refreshButton = refreshActionButton
        if (refreshButton?.isEnabled == false) return
        refreshButton?.apply {
            isEnabled = false
            alpha = 0.65f
            text = "…"
        }
        renderTab(currentTab)
        refreshTabCounters()
        refreshNotificationBell()
        Toast.makeText(this, "Refreshing " + currentTab.lowercase(Locale.ROOT) + "…", Toast.LENGTH_SHORT).show()
        refreshButton?.postDelayed({
            if (!isFinishing && refreshActionButton === refreshButton) {
                refreshButton.text = "↻"
                refreshButton.alpha = 1f
                refreshButton.isEnabled = true
            }
        }, 1100L)
    }
    private fun addSubpageBackButton() {
        val back = TextView(this).apply {
            text = "←  Back"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(redSoft)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(0, dp(2), dp(12), dp(5))
            maxLines = 1
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            isClickable = true
            isFocusable = true
            contentDescription = "Go back"
            setOnClickListener { openPreviousTab() }
        }
        content.addView(back, LinearLayout.LayoutParams(-2, dp(30)).apply { bottomMargin = dp(8) })
    }
    private fun refreshTabCounters() {
        val specs = linkedMapOf<String, String>()
        if (isSuperAdmin) {
            specs["Reviews"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&target_tab=eq.Reviews&read_at=is.null"
            specs["Approved"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&target_tab=eq.Approved&read_at=is.null"
            specs["Library"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&target_tab=eq.Library&read_at=is.null"
            specs["Notifications"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null"
        } else if (isModerator) {
            specs["Reviews"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&target_tab=eq.Reviews&read_at=is.null"
            specs["Notifications"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null"
        } else {
            specs["Library"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&target_tab=eq.Library&read_at=is.null"
            specs["Notifications"] = "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null"
        }
        thread {
            val counts = specs.mapValues { (_, path) ->
                try {
                    val c = (URL(base + path).openConnection() as HttpURLConnection)
                    c.setRequestProperty("apikey", key)
                    c.setRequestProperty("Authorization", "Bearer $token")
                    c.setRequestProperty("Prefer", "count=exact")
                    c.setRequestProperty("Range", "0-0")
                    c.connect()
                    val range = c.getHeaderField("Content-Range") ?: ""
                    c.disconnect()
                    range.substringAfter('/').toIntOrNull()
                } catch (_: Exception) { null }
            }
            runOnUiThread {
                counts.forEach { (tab, count) ->
                    if (count != null) tabCountValues[tab] = count
                    tabCountBadges[tab]?.apply {
                        val value = tabCountValues[tab] ?: 0
                        text = if (value > 99) "99+" else value.toString()
                        visibility = if (value > 0) View.VISIBLE else View.GONE
                    }
                }
                unreadNotificationCount = tabCountValues["Notifications"] ?: unreadNotificationCount
                notificationBellBadge?.apply {
                    text = if (unreadNotificationCount > 9) "9+" else unreadNotificationCount.toString()
                    visibility = if (unreadNotificationCount > 0) View.VISIBLE else View.GONE
                }
            }
        }
    }

    private fun loadOverview() {
        val paths: List<String>
        val labels: List<String>
        if (isSuperAdmin) {
            paths = listOf(
                "/rest/v1/movies?select=id&is_published=eq.true",
                "/rest/v1/movie_submissions?select=id&status=eq.pending",
                "/rest/v1/studio_memberships?select=id&status=eq.active",
                "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null"
            )
            labels = listOf("Published titles", "Pending reviews", "Studio members", "Unread updates")
        } else if (isModerator) {
            paths = listOf(
                "/rest/v1/studio_submission_assignments?select=submission_id&moderator_id=eq.$userId",
                "/rest/v1/studio_notifications?select=id&user_id=eq.$userId&read_at=is.null"
            )
            labels = listOf("Assigned reviews", "Unread updates")
        } else {
            paths = listOf(
                "/rest/v1/movie_submissions?select=id&publisher_id=eq.$userId",
                "/rest/v1/studio_courses?select=id&status=eq.published"
            )
            labels = listOf("My submissions", "Learning")
        }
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
                if (currentTab == "Overview") {
                    labels.forEachIndexed { index, label -> metricValueViews[label]?.text = counts[index] }
                    if(guideDashboardRequested && counts.any { it!="—" }) {guideDashboardRequested=false;guideRecord(if(isSuperAdmin)"admin.dashboard" else "creator.dashboard","dashboard-opened")}
                }
            }
        }
    }
    private fun loadAdminAudienceSnapshot(parent: LinearLayout = content) {
        val card = column().apply {
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = surface(panel, Color.rgb(66, 58, 62))
        }
        card.addView(text("LIVE AUDIENCE", 9f, redSoft, true).apply { letterSpacing = .16f })
        card.addView(text("Loading Viewer activity…", 12f, muted))
        parent.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        thread {
            try {
                val today = java.time.LocalDate.now()
                val startDate = dashboardRangeStart ?: today.minusDays((dashboardRangeDays - 1).toLong())
                val endDate = dashboardRangeEnd ?: today
                val since = startDate.toString() + "T00:00:00"
                val until = endDate.toString() + "T23:59:59"
                val (code, raw) = request("/rest/v1/movie_views?select=user_id,created_at&created_at=gte.$since&created_at=lte.$until&order=created_at.asc&limit=10000")
                if (code !in 200..299) throw Exception(raw.take(120))
                val rows = JSONArray(raw)
                val audience = linkedSetOf<String>()
                val daily = linkedMapOf<String, Int>()
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val user = row.optString("user_id")
                    if (user.isNotBlank() && user != "null") audience.add(user)
                    val day = row.optString("created_at").take(10)
                    if (day.length == 10) daily[day] = (daily[day] ?: 0) + 1
                }
                runOnUiThread {
                    if (currentTab != "Overview") return@runOnUiThread
                    card.removeAllViews()
                    card.addView(text("Views over time  ·  ${dashboardRangeDays} days", 10f, muted))
                    val summary = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val left = column()
                    left.addView(text(audience.size.toString(), 30f, white, true))
                    left.addView(text("Distinct signed-in viewers", 10f, muted))
                    summary.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
                    val right = column()
                    right.addView(text(rows.length().toString(), 25f, white, true))
                    right.addView(text("Recorded plays", 10f, muted))
                    summary.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
                    card.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9); bottomMargin = dp(12) })
                    val totalDays = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate).toInt() + 1
                    val bucketCount = minOf(7, totalDays).coerceAtLeast(1)
                    val bucketValues = (0 until bucketCount).map { bucket ->
                        val bucketStart = startDate.plusDays((totalDays * bucket / bucketCount).toLong())
                        val bucketEnd = startDate.plusDays((totalDays * (bucket + 1) / bucketCount - 1).coerceAtLeast(0).toLong())
                        val count = daily.entries.filter { (date, _) ->
                            val parsed = runCatching { java.time.LocalDate.parse(date) }.getOrNull()
                            parsed != null && !parsed.isBefore(bucketStart) && !parsed.isAfter(bucketEnd)
                        }.sumOf { it.value }
                        Triple(bucketStart, bucketEnd, count)
                    }
                    val chartValues = bucketValues.map { it.third }
                    val chartLabels = bucketValues.map { it.first.toString().substring(5) }
                    card.addView(referenceLineChart(chartValues, chartLabels),
                        LinearLayout.LayoutParams(-1, dp(178)).apply { topMargin = dp(3) })
                    card.addView(text("Activity reflects recorded movie-view events. Audience counts distinct signed-in accounts.", 9f, muted).apply { setPadding(0, dp(8), 0, 0) })
                }
            } catch (e: Exception) {
                runOnUiThread { if (currentTab == "Overview") { card.removeAllViews(); card.addView(text("AUDIENCE DATA UNAVAILABLE", 9f, redSoft, true)); card.addView(text(friendlyErrorMessage(e, "Could not load recent Viewer activity."), 11f, muted)) } }
            }
        }
    }

    private fun loadReferencePoster(image: ImageView, source: String) {
        if (source.isBlank() || source == "null") return
        image.tag = source
        thread {
            val bitmap = try {
                val connection = (URL(source).openConnection() as HttpURLConnection)
                connection.connectTimeout = 7000
                connection.readTimeout = 9000
                connection.setRequestProperty("Accept", "image/*")
                connection.inputStream.use { BitmapFactory.decodeStream(it) }.also { connection.disconnect() }
            } catch (_: Exception) { null }
            if (bitmap != null) runOnUiThread {
                if (image.tag == source) image.setImageBitmap(bitmap)
            }
        }
    }

    private fun loadAdminContentPerformance(parent: LinearLayout = content) {
        val loading = text("Loading top-performing titles…", 12f, muted)
        parent.addView(loading)
        thread {
            try {
                val (code, raw) = request("/rest/v1/movies?select=id,title,content_type,views_count,poster_url&is_published=eq.true&order=views_count.desc&limit=5")
                if (code !in 200..299) throw Exception(raw.take(140))
                val rows = JSONArray(raw)
                runOnUiThread {
                    if (currentTab != "Overview") return@runOnUiThread
                    parent.removeView(loading)
                    if (rows.length() == 0) {
                        parent.addView(text("Published titles will appear here as soon as content goes live.", 11f, muted))
                        return@runOnUiThread
                    }
                    for (i in 0 until rows.length()) {
                        val item = rows.getJSONObject(i)
                        val line = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(13), dp(11), dp(13), dp(11))
                            background = surface(panel, Color.rgb(54, 49, 53))
                        }
                        val poster = ImageView(this).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = surface(Color.rgb(35, 35, 40), Color.rgb(58, 58, 65))
                            clipToOutline = true
                            contentDescription = item.optString("title", "Content") + " poster"
                        }
                        loadReferencePoster(poster, item.optString("poster_url", ""))
                        line.addView(poster, LinearLayout.LayoutParams(dp(56), dp(78)).apply { rightMargin = dp(10) })
                        line.addView(text("#" + (i + 1), 13f, redSoft, true), LinearLayout.LayoutParams(dp(26), -2).apply { rightMargin = dp(7) })
                        val details = column()
                        details.addView(text(item.optString("title", "Untitled"), 12f, white, true))
                        details.addView(text(item.optString("content_type", "movie").replace('_',' ').uppercase(), 9f, muted))
                        line.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
                        line.addView(text(item.optLong("views_count").toString() + " views", 10f, redSoft, true))
                        parent.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { if (currentTab == "Overview") { parent.removeView(loading); parent.addView(text("Content performance unavailable: " + (friendlyErrorMessage(e, "")), 11f, red)) } }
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
                    if (status !in 200..299) {
                        val error = column().apply {
                            setPadding(dp(16), dp(15), dp(16), dp(15))
                            background = surface(Color.rgb(43, 22, 27), Color.rgb(119, 43, 53))
                        }
                        error.addView(text("WE COULDN'T LOAD THIS", 9f, redSoft, true))
                        error.addView(text("Check your access or connection, then reopen this section.", 12f, white).apply { setPadding(0, dp(5), 0, 0) })
                        content.addView(error); return@runOnUiThread
                    }
                    if (arr.length() == 0) {
                        val blank = column().apply {
                            gravity = Gravity.CENTER; setPadding(dp(22), dp(28), dp(22), dp(28))
                            background = surface(panel, Color.rgb(54, 43, 46))
                        }
                        blank.addView(text("✦", 25f, redSoft, true))
                        blank.addView(text("ALL CAUGHT UP", 10f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) })
                        blank.addView(text(empty, 12f, muted).apply { gravity = Gravity.CENTER })
                        content.addView(blank)
                    }
                    for (i in 0 until arr.length()) {
                        val row = arr.getJSONObject(i)
                        val title = row.optString("title", row.optString("name", "Untitled item"))
                        val rawStatus = row.optString("status", row.optString("is_published", ""))
                        val statusText = if (rawStatus == "true") "PUBLISHED" else rawStatus.uppercase()
                        val c = column().apply {
                            setPadding(dp(16), dp(14), dp(16), dp(14))
                            background = surface(panel, Color.rgb(54, 43, 46))
                        }
                        c.addView(text(title, 14f, white, true))
                        if (statusText.isNotBlank()) c.addView(text(statusText, 9f, redSoft, true).apply {
                            letterSpacing = .12f; setPadding(0, dp(6), 0, 0)
                        })
                        content.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) })
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { content.removeView(loading); content.addView(text("Connection error. Pull down or revisit this section to retry.", 13f, red)) }
            }
        }
    }
    private fun loadCreatorStudioMetrics() {
        val loading = text("Loading your Studio performance…", 12f, muted)
        content.addView(loading)
        thread {
            try {
                val submissionsResult = request("/rest/v1/movie_submissions?select=id,status&publisher_id=eq.$userId&order=created_at.desc&limit=300")
                if (submissionsResult.first !in 200..299) throw Exception("Could not load your submission progress.")
                val submissions = JSONArray(submissionsResult.second)
                val statusCounts = (0 until submissions.length())
                    .map { submissions.getJSONObject(it).optString("status") }
                    .groupingBy { it }.eachCount()

                val analyticsResult = request("/rest/v1/rpc/studio_creator_analytics", "POST", JSONObject())
                if (analyticsResult.first !in 200..299) throw Exception("Could not load your audience analytics: " + analyticsResult.second.take(180))
                val analytics = JSONObject(analyticsResult.second)
                val totalViews = analytics.optLong("views", 0L)
                val totalPlays = analytics.optLong("plays", 0L)
                val totalDownloads = analytics.optLong("downloads", 0L)
                val totalLikes = analytics.optLong("likes", 0L)
                val activeWatchProgress = analytics.optInt("active_progress", 0)
                val averageCompletion = analytics.optInt("average_completion_percent", 0)
                val draftCount = statusCounts["draft"] ?: 0
                val pendingCount = statusCounts["pending"] ?: 0
                val approvedCount = statusCounts["approved"] ?: 0
                val submissionIds = (0 until submissions.length()).mapNotNull {
                    submissions.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() && id != "null" }
                }
                var publishedCount = 0
                if (submissionIds.isNotEmpty()) {
                    val ids = submissionIds.joinToString(",")
                    val publishedResult = request("/rest/v1/movies?select=id&is_published=eq.true&submission_id=in.($ids)&limit=1000")
                    if (publishedResult.first !in 200..299) throw Exception("Could not verify published title count.")
                    publishedCount = JSONArray(publishedResult.second).length()
                }

                runOnUiThread {
                    content.removeView(loading)
                    sectionLabel("AUDIENCE & ENGAGEMENT")
                    metricRow(Triple("Total views", totalViews.toString(), "Viewer reach across your titles"), Triple("Plays", totalPlays.toString(), "Recorded play events"))
                    metricRow(Triple("Downloads", totalDownloads.toString(), "Offline downloads"), Triple("Likes", totalLikes.toString(), "Audience appreciation"))
                    sectionLabel("CREATOR PROGRESS")
                    metricRow(Triple("Published", publishedCount.toString(), "Live in Manifest Cinema"), Triple("Approved", approvedCount.toString(), "Passed review, not necessarily live"))
                    metricRow(Triple("In review", pendingCount.toString(), "Awaiting moderation"), Triple("Drafts", draftCount.toString(), "Still in progress"))
                    metricRow(Triple("Submissions", submissions.length().toString(), "All your projects"), Triple("Watch progress", activeWatchProgress.toString(), "Viewer progress records"))
                    card("Average completion", "$averageCompletion%", "Average across saved viewing sessions")
                    content.addView(text("Performance and viewing progress are calculated securely from Manifest Cinema activity for your published titles.", 10f, muted).apply { setPadding(0, dp(10), 0, 0) })
                }
            } catch (e: Exception) {
                runOnUiThread { content.removeView(loading); content.addView(text(friendlyErrorMessage(e, "Your Studio performance could not be loaded."), 12f, red)) }
            }
        }
    }

    private fun loadNotifications() {
        val loading = text("Loading your private notifications…", 13f, muted)
        content.addView(loading)
        thread {
            try {
                val result = request("/rest/v1/studio_notifications?select=id,title,body,notification_type,entity_type,entity_id,target_tab,created_at,read_at&user_id=eq.$userId&order=created_at.desc&limit=50")
                if (result.first !in 200..299) throw Exception("Notifications request failed (HTTP ${result.first}): " + friendlyBackendMessage(result.second, "Please try again."))
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    val unread = (0 until rows.length()).count { rows.getJSONObject(it).isNull("read_at") }
                    content.addView(text(unread.toString() + " UNREAD  •  " + rows.length() + " TOTAL", 10f, red, true))
                    if (unread > 0) {
                        content.addView(button("MARK ALL AS READ", { markAllNotificationsRead() }, true),
                            LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8); bottomMargin = dp(12) })
                    }
                    if (rows.length() == 0) content.addView(text("You're all caught up.", 14f, muted))
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val id = row.optString("id")
                        val fresh = row.isNull("read_at")
                        val item = column().apply { setPadding(dp(15), dp(13), dp(15), dp(13)); setBackgroundColor(if (fresh) Color.rgb(38,24,29) else panel); setOnClickListener { markNotificationRead(id, this, row.optString("entity_type"), row.optString("entity_id"), row.optString("notification_type"), row.optString("target_tab")) } }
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
            } catch (e: Exception) { runOnUiThread { content.removeView(loading); content.addView(text(friendlyErrorMessage(e, "Connection error while loading notifications."), 13f, red)) } }
        }
    }
    private fun markAllNotificationsRead() {
        if (userId.isBlank()) return
        thread {
            try {
                val body = JSONObject().put("read_at", java.time.Instant.now().toString())
                val result = request("/rest/v1/studio_notifications?user_id=eq.$userId&read_at=is.null", "PATCH", body)
                runOnUiThread {
                    if (result.first in 200..299) {
                        unreadNotificationCount = 0
                        tabCountValues["Notifications"] = 0
                        notificationBellBadge?.visibility = View.GONE
                        refreshTabCounters()
                        Toast.makeText(this, "All notifications marked as read", Toast.LENGTH_SHORT).show()
                        renderTab("Notifications")
                    } else {
                        Toast.makeText(this, "Could not update notifications. Please try again.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not update notifications."), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun loadAdminQueue(table: String, searchTerm: String = "", accessWorkspace: Boolean = false) {
        val isApplications = table == "creator_applications"
        val loading = text(if (isApplications) if (accessWorkspace) "Loading Creator access requests…" else "Loading creator applications…" else "Loading viewer feedback…", 13f, muted)
        content.addView(loading)
        if (isApplications) {
            val searchPanel = column().apply {
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = surface(panel, Color.rgb(57, 42, 46))
            }
            searchPanel.addView(text("FIND A CREATOR", 10f, redSoft, true))
            val searchInput = EditText(this).apply {
                hint = "Enter creator name or exact account ID"
                setSingleLine(true)
                setTextColor(white)
                setHintTextColor(muted)
                textSize = 13f
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setText(searchTerm)
            }
            searchPanel.addView(searchInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
            val searchActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            searchActions.addView(button("SEARCH", {
                val term = searchInput.text.toString().trim()
                content.removeAllViews()
                loadAdminQueue(table, term)
            }, true), LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(6) })
            searchActions.addView(button("SHOW ALL", {
                content.removeAllViews()
                loadAdminQueue(table)
            }), LinearLayout.LayoutParams(0, dp(44), 1f))
            searchPanel.addView(searchActions)
            content.addView(searchPanel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        thread {
            try {
                val fields = if (isApplications) "id,user_id,applicant_name,whatsapp_number,phone_number,email,introduction,creator_type,portfolio_url,status,created_at" else "id,category,subject,message,status,created_at"
                val filter = if (isApplications && searchTerm.isNotBlank()) {
                    val uuid = searchTerm.matches(Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
                    if (uuid) "&user_id=eq.${Uri.encode(searchTerm)}"
                    else "&applicant_name=ilike.*${Uri.encode(searchTerm)}*"
                } else ""
                val result = request("/rest/v1/$table?select=$fields&order=created_at.desc&limit=100$filter")
                val rows = JSONArray(result.second)
                runOnUiThread {
                    content.removeView(loading)
                    if (result.first !in 200..299) {
                        content.addView(text("Could not load this queue. Check your connection and permissions.", 12f, red))
                        return@runOnUiThread
                    }
                    content.addView(text(rows.length().toString() + " TOTAL  •  " + (if (isApplications) "CREATOR REQUESTS" else "VIEWER MESSAGES"), 10f, redSoft, true))
                    if (rows.length() == 0) content.addView(text(if (searchTerm.isNotBlank()) "No matching creator found. Check the name or account ID." else if (isApplications) "No creator applications yet." else "No viewer feedback yet.", 13f, muted))
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        val id = row.optString("id")
                        val userAccountId = row.optString("user_id")
                        val status = row.optString("status", if (isApplications) "pending" else "new")
                        val item = column().apply { setPadding(dp(15), dp(14), dp(15), dp(14)); background = surface(panel, Color.rgb(57, 42, 46)) }
                        val title = if (isApplications) row.optString("applicant_name", "Creator applicant") else row.optString("subject", "Viewer feedback")
                        item.addView(text(title, 15f, white, true))
                        item.addView(text(status.replace('_',' ').uppercase() + "  •  " + row.optString("created_at").take(10), 9f, redSoft, true))
                        if (isApplications) {
                            item.addView(text("ACCOUNT USER ID", 9f, muted, true))
                            item.addView(text(if (userAccountId.isBlank()) "Not linked to an account" else userAccountId, 10f, white))
                            item.addView(text("APPLICATION ID", 9f, muted, true))
                            item.addView(text(id, 10f, white))
                            val whatsapp = row.optString("whatsapp_number")
                            val phone = row.optString("phone_number")
                            val email = row.optString("email")
                            val creatorType = row.optString("creator_type")
                            val portfolio = row.optString("portfolio_url")
                            if (creatorType.isNotBlank()) item.addView(text("CREATES  •  " + creatorType.replace('_',' ').uppercase(), 10f, redSoft, true))
                            if (whatsapp.isNotBlank()) item.addView(button("OPEN WHATSAPP CHAT  •  $whatsapp", {
                                openCreatorWhatsApp(whatsapp, "Hello $title, thank you for your interest in becoming a MANIFEST Creator.")
                            })) else item.addView(button("ADD WHATSAPP NUMBER", { editCreatorWhatsApp(id, phone) }))
                            if (phone.isNotBlank()) item.addView(button("CALL  •  $phone", {
                                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone))))
                            }))
                            if (email.isNotBlank()) item.addView(button("EMAIL  •  $email", {
                                startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(email))))
                            }))
                            if (portfolio.isNotBlank()) item.addView(button("VIEW PORTFOLIO / SAMPLE WORK", { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(portfolio))) }))
                            val intro = row.optString("introduction")
                            if (intro.isNotBlank()) item.addView(text(intro, 12f, white))
                            if (status == "verified") {
                                item.addView(button("SEND CREATOR REGISTRATION LINK", { sendCreatorInvitation(row) }, false))
                                item.addView(button("GRANT CREATOR ACCESS", { grantCreatorAccess(id) }, true))
                            } else if (accessWorkspace && status != "declined") {
                                item.addView(button("OPEN APPLICATION FOR REVIEW", { openTab("Applications") }, false))
                            }
                        } else {
                            item.addView(text("CATEGORY  •  " + row.optString("category").uppercase(), 9f, muted, true))
                            item.addView(text(row.optString("message"), 12f, white))
                        }
                        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                        val choices = if (isApplications) listOf("reviewing", "verified", "declined") else listOf("reviewed", "resolved", "closed")
                        choices.forEach { next ->
                            actions.addView(button(if (isApplications && next == "verified") "MARK VERIFIED" else next.replace('_',' ').uppercase(), { updateAdminQueueStatus(table, id, next) }, next == (if (isApplications) "verified" else "resolved")),
                                LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(5); topMargin = dp(10) })
                        }
                        item.addView(actions)
                        content.addView(item, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                    }
                }
            } catch (_: Exception) {
                runOnUiThread { content.removeView(loading); content.addView(text("Connection error while loading this queue.", 12f, red)) }
            }
        }
    }

    private fun grantCreatorAccess(applicationId: String) {
        if (!isSuperAdmin || applicationId.isBlank()) return
        AlertDialog.Builder(this)
            .setTitle("Grant Creator access?")
            .setMessage("This activates the applicant's existing account as a Creator. It does not grant admin or moderator privileges.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("GRANT ACCESS") { _, _ ->
                thread {
                    val result = runCatching {
                        val (code, body) = request("/rest/v1/rpc/studio_grant_creator_access", "POST", JSONObject().put("p_application_id", applicationId))
                        if (code !in 200..299) throw Exception(runCatching { JSONObject(body).optString("message", "Access could not be granted.") }.getOrDefault("Access could not be granted."))
                    }
                    runOnUiThread {
                        if (result.isSuccess) {
                            Toast.makeText(this, "Creator access granted. They can now sign in.", Toast.LENGTH_LONG).show()
                            renderTab("Applications")
                        } else Toast.makeText(this, friendlyErrorMessage(result.exceptionOrNull() ?: Exception("Creator access could not be granted."), "Could not grant Creator access."), Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun updateAdminQueueStatus(table: String, id: String, status: String) {
        if (!isSuperAdmin) return
        // Reviewing an application changes only its review status. It never creates or changes a Studio membership.
        thread {
            try {
                val body = JSONObject().put("status", status)
                    .put("reviewed_at", java.time.Instant.now().toString())
                    .put("reviewed_by", userId)
                val result = request("/rest/v1/$table?id=eq.$id", "PATCH", body)
                runOnUiThread {
                    if (result.first in 200..299) {
                        Toast.makeText(this, "Application status updated: " + status.replace('_',' '), Toast.LENGTH_LONG).show()
                        renderTab(currentTab)
                    } else Toast.makeText(this, "Could not update status. Check database permissions.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, friendlyErrorMessage(e, "Could not update this record."), Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun editCreatorWhatsApp(applicationId: String, currentPhone: String = "") {
        if (!isSuperAdmin || applicationId.isBlank()) return
        val field = EditText(this).apply {
            hint = "+234 801 234 5678"
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setSingleLine(true)
            setText(currentPhone)
            setTextColor(white)
            setHintTextColor(muted)
        }
        AlertDialog.Builder(this)
            .setTitle("Add applicant WhatsApp number")
            .setMessage("Enter the applicant's full international number, including country code. This updates only their contact details.")
            .setView(field)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("SAVE NUMBER") { _, _ ->
                val raw = field.text.toString().trim()
                val digits = normalizeCreatorWhatsAppNumber(raw)
                if (digits.length !in 8..15) {
                    Toast.makeText(this, "Enter a valid international number.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                thread {
                    val result = request("/rest/v1/creator_applications?id=eq.$applicationId", "PATCH",
                        JSONObject().put("whatsapp_number", raw).put("phone_number", raw))
                    runOnUiThread {
                        if (result.first in 200..299) {
                            Toast.makeText(this, "WhatsApp number saved.", Toast.LENGTH_SHORT).show()
                            renderTab(currentTab)
                        } else Toast.makeText(this, "Could not save the number. Check admin permissions.", Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun normalizeCreatorWhatsAppNumber(raw: String): String {
        var digits = raw.trim().filter { it.isDigit() }
        if (digits.startsWith("00")) digits = digits.drop(2)
        if (digits.startsWith("0")) digits = "234" + digits.drop(1)
        return digits
    }

    private fun openCreatorWhatsApp(rawNumber: String, message: String) {
        val digits = normalizeCreatorWhatsAppNumber(rawNumber)
        if (digits.length !in 8..15) {
            Toast.makeText(this, "This WhatsApp number is incomplete. Include its country code, then try again.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=" + Uri.encode(message))))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=" + Uri.encode(message))))
            } catch (_: Exception) {
                Toast.makeText(this, "WhatsApp could not be opened. Check that WhatsApp is installed and the number is valid.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun sendCreatorInvitation(application: JSONObject) {
        if (!isSuperAdmin || application.optString("status") != "verified") return
        val name = application.optString("applicant_name", "there").ifBlank { "there" }
        val link = "https://oaflixstudio.pages.dev/register.html"
        val message = "Hello $name! Your MANIFEST Creator application has been reviewed and verified. Please create your separate MANIFEST Studio Creator account using this official link: $link. Once registered, download MANIFEST Studio from https://oaflixstudio.pages.dev/download.html and sign in with the new account. Admin will then grant Creator access. Welcome to MANIFEST!"
        val whatsapp = application.optString("whatsapp_number")
        val phone = application.optString("phone_number")
        val email = application.optString("email")
        AlertDialog.Builder(this)
            .setTitle("Send Creator registration link")
            .setMessage("The official registration link is ready. Choose how to contact $name. The message opens prefilled; you must still press Send.")
            .setNegativeButton("CANCEL", null)
            .setPositiveButton(if (whatsapp.isNotBlank()) "OPEN WHATSAPP" else if (email.isNotBlank()) "OPEN EMAIL" else "OPEN SMS") { _, _ ->
                try {
                    when {
                        whatsapp.isNotBlank() -> openCreatorWhatsApp(whatsapp, message)
                        email.isNotBlank() -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(email) + "?subject=" + Uri.encode("Your MANIFEST Creator invitation") + "&body=" + Uri.encode(message))))
                        phone.isNotBlank() -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(phone))).putExtra("sms_body", message))
                        else -> Toast.makeText(this, "No contact details are saved for this applicant.", Toast.LENGTH_LONG).show()
                    }
                } catch (_: Exception) {
                    Toast.makeText(this, "No messaging app could open this invitation. Check the applicant's contact details.", Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun markNotificationRead(id: String, item: LinearLayout, entityType: String = "", entityId: String = "", notificationType: String = "", targetTab: String = "") {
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
                        unreadNotificationCount = (unreadNotificationCount - 1).coerceAtLeast(0)
                        notificationBellBadge?.apply {
                            text = if (unreadNotificationCount > 9) "9+" else unreadNotificationCount.toString()
                            visibility = if (unreadNotificationCount > 0) View.VISIBLE else View.GONE
                        }
                        tabCountValues["Notifications"] = unreadNotificationCount
                        Toast.makeText(this, "Marked as read", Toast.LENGTH_SHORT).show()
                        refreshTabCounters()
                        val kind = entityType.lowercase()
                        val destination = targetTab.takeIf { it in setOf("Reviews", "Approved", "Library", "Applications", "Feedback", "Learn", "Creators", "Profile") }
                            ?: when {
                                kind.contains("submission") -> if (isCreator) "Library" else if (notificationType.contains("approved") || notificationType.contains("published")) "Approved" else "Reviews"
                                kind == "movie" || kind == "film" || kind == "episode" -> "Library"
                                kind.contains("creator") || kind.contains("application") -> "Applications"
                                kind.contains("feedback") -> "Feedback"
                                kind.contains("course") -> "Learn"
                                else -> if (entityId.isNotBlank()) "Library" else "Overview"
                            }
                        openTab(destination)
                    } else Toast.makeText(this, "Could not mark as read. Check permissions.", Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) { runOnUiThread { Toast.makeText(this, "Could not update notification.", Toast.LENGTH_LONG).show() } }
        }
    }
    private fun checkForUpdate(silent: Boolean = false) {
        if (playStoreInstalled) {
            if (!silent) Toast.makeText(this, "Checking Google Play for Studio updates…", Toast.LENGTH_SHORT).show()
            playUpdateManager.appUpdateInfo
                .addOnSuccessListener { info ->
                    playUpdateInfo = info
                    if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                        info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)) {
                        latestStudioBuild = info.availableVersionCode()
                        latestStudioTag = "Google Play build " + info.availableVersionCode()
                        latestStudioApkUrl = ""
                        latestStudioMandatory = info.updatePriority() >= 4
                        mandatoryUpdatePending = latestStudioMandatory
                        updateStatusText?.text = "Update available on Google Play: " + info.availableVersionCode()
                        showStudioUpdateDialog(latestStudioBuild, latestStudioMandatory)
                    } else if (info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) {
                        playUpdateManager.startUpdateFlowForResult(info, AppUpdateType.IMMEDIATE, this, playUpdateRequestCode)
                    } else {
                        updateStatusText?.text = "You are using the latest published Studio version."
                    }
                }
                .addOnFailureListener { error ->
                    updateStatusText?.text = error.message ?: "Google Play update check failed. Try again."
                    if (!silent) Toast.makeText(this, updateStatusText?.text ?: "Update check failed.", Toast.LENGTH_LONG).show()
                }
            return
        }
        if (!silent) Toast.makeText(this, "Checking for Manifest Studio updates…", Toast.LENGTH_SHORT).show()
        thread {
            try {
                val connection = (URL(BuildConfig.UPDATE_MANIFEST_URL).openConnection() as HttpURLConnection)
                connection.connectTimeout = 15000; connection.readTimeout = 20000
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("User-Agent", "MANIFEST-Studio-Android")
                connection.setRequestProperty("Cache-Control", "no-cache")
                val status = connection.responseCode
                val raw = (if (status in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                connection.disconnect()
                if (status !in 200..299) throw Exception("Update service returned HTTP $status")
                val release = JSONObject(raw)
                val build = release.optInt("versionCode", -1)
                val tag = release.optString("version")
                val url = release.optString("apkUrl")
                val mandatory = release.optBoolean("mandatory", false)
                if (build <= 0 || tag.isBlank()) throw Exception("The Studio update manifest is invalid.")
                val parsed = Uri.parse(url)
                if (parsed.scheme != "https" || parsed.host != "github.com" ||
                    !parsed.path.orEmpty().contains("/releases/download/") ||
                    !parsed.path.orEmpty().endsWith("/MANIFEST-Studio-Android.apk")) {
                    throw Exception("The Studio APK link did not pass the security check.")
                }
                latestStudioApkUrl = url
                latestStudioTag = tag
                latestStudioBuild = build
                val updatePrefs = getSharedPreferences("oaflix_studio_update_alerts", MODE_PRIVATE)
                val deferCount = updatePrefs.getInt("defer_count", 0)
                val lastDeferredVersion = updatePrefs.getString("last_deferred_version", "").orEmpty()
                latestStudioForcedByDeferrals = build > BuildConfig.VERSION_CODE &&
                    StudioUpdateDeferralPolicy.requiresMandatoryUpdate(deferCount, lastDeferredVersion, tag)
                latestStudioMandatory = build > BuildConfig.VERSION_CODE && (mandatory || latestStudioForcedByDeferrals)
                mandatoryUpdatePending = latestStudioMandatory
                if (build <= BuildConfig.VERSION_CODE) {
                    updatePrefs.edit().putInt("defer_count", 0).putString("last_deferred_version", "").apply()
                }
                runOnUiThread {
                    updateStatusText?.text = if (build > BuildConfig.VERSION_CODE) {
                        if (latestStudioMandatory) "REQUIRED UPDATE: $tag" else "Update available: $tag"
                    } else "You are using the latest published Studio build."
                    if (build > BuildConfig.VERSION_CODE && (latestStudioMandatory || lastDeferredVersion != tag)) {
                        showStudioUpdateDialog(build, latestStudioMandatory)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!silent) AlertDialog.Builder(this).setTitle("Update check failed")
                        .setMessage(friendlyErrorMessage(e, "Could not check for Studio updates."))
                        .setPositiveButton("OK", null).show()
                    else updateStatusText?.text = "Could not check for updates. Open this screen to retry."
                }
            }
        }
    }

    private fun recordStudioUpdateDeferral() {
        if (latestStudioTag.isBlank()) return
        val prefs = getSharedPreferences("oaflix_studio_update_alerts", MODE_PRIVATE)
        prefs.edit()
            .putInt("defer_count", prefs.getInt("defer_count", 0) + 1)
            .putString("last_deferred_version", latestStudioTag)
            .apply()
    }

    private fun showStudioUpdateDialog(latestBuild: Int, mandatory: Boolean = false) {
        val installed = BuildConfig.VERSION_CODE
        val available = latestBuild > installed
        val builder = AlertDialog.Builder(this)
            .setTitle(if (mandatory) "Manifest Studio update required" else if (available) "Manifest Studio update available" else "Manifest Studio is up to date")
            .setMessage("Installed build: $installed\\nLatest build: $latestBuild\\n\\n" +
                if (mandatory) "This update is required after repeated postponements or because the release was marked mandatory. Studio remains locked until it is installed. Tap below to download it; Android will ask you to confirm installation." else if (available) "Download the latest Studio APK. Android will ask you to confirm installation." else "You already have the latest published Studio build.")
            .setPositiveButton(if (available) if (mandatory) "DOWNLOAD REQUIRED UPDATE" else "DOWNLOAD UPDATE" else "CHECK AGAIN") { _, _ ->
                if (available) downloadStudioUpdate() else checkForUpdate()
            }
        if (!mandatory) builder.setNegativeButton("NOT NOW") { _, _ -> recordStudioUpdateDeferral() }
        val dialog = builder.create()
        dialog.setCancelable(!mandatory)
        dialog.setCanceledOnTouchOutside(!mandatory)
        dialog.setOnCancelListener { if (!mandatory) recordStudioUpdateDeferral() }
        dialog.show()
    }

    private fun downloadStudioUpdate() {
        if (playStoreInstalled) {
            val info = playUpdateInfo
            if (info == null) { checkForUpdate(); return }
            if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)) {
                playUpdateManager.startUpdateFlowForResult(info, AppUpdateType.IMMEDIATE, this, playUpdateRequestCode)
            } else {
                Toast.makeText(this, "Google Play cannot start this update right now. Please try again shortly.", Toast.LENGTH_LONG).show()
            }
            return
        }
        try {
            if (latestStudioApkUrl.isBlank()) { checkForUpdate(); return }
            val request = DownloadManager.Request(Uri.parse(latestStudioApkUrl))
                .setTitle("Manifest Studio update")
                .setDescription("Downloading $latestStudioTag")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true).setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "MANIFEST-Studio-update.apk")
            studioDownloadId = studioDownloadManager?.enqueue(request) ?: -1L
            if (studioDownloadId < 0) throw Exception("Android could not start the APK download.")
            updateStatusText?.text = "Downloading $latestStudioTag… 0%"
            postStudioUpdateNotification("Downloading $latestStudioTag", 0, true)
            studioUpdateProgressHandler.removeCallbacks(studioUpdateProgressRunnable)
            studioUpdateProgressHandler.post(studioUpdateProgressRunnable)
            Toast.makeText(this, "Studio update download started.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, friendlyErrorMessage(e, "Could not download the update."), Toast.LENGTH_LONG).show()
        }
    }

    private fun downloadAnalystApk() {
        if (playStoreInstalled) {
            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.devlyon.oaflixanalyst"))
            runCatching { startActivity(market) }.onFailure {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.devlyon.oaflixanalyst")))
            }
            return
        }
        try {
            val manager = studioDownloadManager ?: (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).also { studioDownloadManager = it }
            if (analystDownloadId >= 0L) manager.remove(analystDownloadId)
            val request = DownloadManager.Request(Uri.parse("https://github.com/trademonarchcodes/oaflix-analyst/releases/latest/download/OAFLIX-Analyst-release.apk"))
                .setTitle("Manifest Ai APK")
                .setDescription("Downloading the latest signed Analyst app")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true).setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "MANIFEST-Analyst.apk")
            analystDownloadId = manager.enqueue(request)
            if (analystDownloadId < 0L) throw Exception("Android could not start the Analyst download.")
            postStudioUpdateNotification("Downloading Manifest Ai… 0%", 0, true, "Manifest Ai", 5211)
            analystDownloadProgressHandler.removeCallbacks(analystDownloadProgressRunnable)
            analystDownloadProgressHandler.post(analystDownloadProgressRunnable)
            Toast.makeText(this, "Manifest Ai download started.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, friendlyErrorMessage(e, "Could not download Manifest Ai."), Toast.LENGTH_LONG).show()
        }
    }

    private fun installAnalystApkIfAllowed() {
        val uri = pendingAnalystInstallUri ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow Manifest Studio to install apps, then return here.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val install = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(install)
        pendingAnalystInstallUri = null
    }

    private fun installStudioUpdateIfAllowed() {
        val uri = pendingStudioInstallUri ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow Manifest Studio to install updates, then return here.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        val install = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(install)
        pendingStudioInstallUri = null
    }

    override fun onResume() {
        super.onResume()
        val refreshedAccess = prefs.getString("access", "").orEmpty()
        if (token.isNotBlank() && refreshedAccess.isNotBlank() && refreshedAccess != token) {
            token = refreshedAccess
            verifySession()
        }
        if (pendingAnalystInstallUri != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls())) {
            installAnalystApkIfAllowed()
        } else if (pendingStudioInstallUri != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls())) {
            installStudioUpdateIfAllowed()
        } else if (mandatoryUpdatePending) {
            checkForUpdate(silent = true)
        }
    }

    override fun onDestroy() {
        firstRun?.dismiss()
        studioUpdateProgressHandler.removeCallbacks(studioUpdateProgressRunnable)
        analystDownloadProgressHandler.removeCallbacks(analystDownloadProgressRunnable)
        runCatching { unregisterReceiver(studioDownloadReceiver) }
        super.onDestroy()
    }
    override fun onBackPressed() {
        if(featureSpotlight!=null) { featureSpotlight?.remove();featureSpotlight=null;activeGuides.clear();return }
        if(guidedSession?.active==true && guidedLayer!=null) { guidedSession?.pause();return }
        if (::content.isInitialized && tabHistory.isNotEmpty()) openPreviousTab()
        else if (::content.isInitialized && currentTab != "Overview") openTab("Overview")
        else super.onBackPressed()
    }
}
