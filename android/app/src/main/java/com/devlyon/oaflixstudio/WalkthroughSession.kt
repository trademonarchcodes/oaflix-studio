package com.devlyon.oaflixstudio

import android.content.Context

/** Stable per-account and per-role guide. Pausing never skips or resets a step.
 * Evidence represents genuinely completed tutorial actions, not permission to publish. */
internal class WalkthroughSession(context: Context, account: String, role: String, private val steps: List<WalkthroughProgress.Step>, skippable: Boolean, private val changed: () -> Unit) {
    private val preferences = context.getSharedPreferences("oaflix_walkthrough_v2", Context.MODE_PRIVATE)
    private val key = "$role:$account"
    val total = steps.size
    private val ids = steps.map { it.id }
    private val progress = WalkthroughProgress(steps, skippable,
        preferences.getStringSet("$key:completed", emptySet())?.toSet() ?: emptySet(),
        preferences.getStringSet("$key:skipped", emptySet())?.toSet() ?: emptySet()
    ) { _ -> }
    var paused = preferences.getBoolean("$key:paused", false)
        private set
    init {
        val savedStep = preferences.getString("$key:evidence_step", null)
        if (savedStep != null) progress.restoreEvidence(savedStep,
            preferences.getStringSet("$key:evidence", emptySet())?.toSet() ?: emptySet())
    }
    val current: String? get() = progress.current()?.id
    val number: Int get() = current?.let { ids.indexOf(it) + 1 } ?: total
    val complete: Boolean get() = progress.canContinue()
    val active: Boolean get() = current != null && !paused
    val completedCount: Int get() = ids.count { it in progress.completedIds() }
    val skippedCount: Int get() = ids.count { it in progress.skippedIds() }
    fun has(action: String): Boolean = progress.hasEvidence(action)
    fun status(id: String): String = when {
        id in progress.completedIds() -> "Done"
        id in progress.skippedIds() -> "Skipped"
        id == current && complete -> "Ready to continue"
        id == current -> if (paused) "Paused" else "Current"
        else -> "Upcoming"
    }
    fun stepIds(): List<String> = ids
    private fun save() {
        preferences.edit().putStringSet("$key:completed", progress.completedIds())
            .putStringSet("$key:skipped", progress.skippedIds())
            .putBoolean("$key:paused", paused)
            .putString("$key:evidence_step", current)
            .putStringSet("$key:evidence", progress.currentEvidence()).apply()
    }
    private fun notifyChanged() { save(); changed() }
    fun record(step: String, action: String) {
        if (!progress.hasEvidence(action) && progress.record(step, action)) notifyChanged()
    }
    fun advance() { if (active && progress.advance()) notifyChanged() }
    fun pause() { if (active) { paused = true; notifyChanged() } }
    fun resume() { if (current != null && paused) { paused = false; notifyChanged() } }
    fun skipStep() { if (progress.skipCurrent()) { paused = false; notifyChanged() } }
    fun skip() { if (progress.skipRemaining()) { paused = false; notifyChanged() } }
    fun retrySkipped() { if (progress.retrySkipped()) { paused = false; notifyChanged() } }
    fun replay() { progress.replay(); paused = false; notifyChanged() }
}
