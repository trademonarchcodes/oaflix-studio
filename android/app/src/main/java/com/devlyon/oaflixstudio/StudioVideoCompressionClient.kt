package com.devlyon.oaflixstudio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** A synchronous bridge for Studio's existing BACKGROUND upload thread. */
internal class StudioVideoCompressionClient(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private class WorkerFailure(message: String, val retryable: Boolean) : Exception(message)
    private data class WorkerReply(val data: Bundle?, val failure: WorkerFailure?)

    fun inspect(uri: Uri): StudioVideoInfo {
        val reply = request(uri, inspect = true, fitLandscape = false, compatibility = false) {}
        return StudioCompressionProtocol.readMetadata(reply.second)
    }

    fun prepare(uri: Uri, fitLandscape: Boolean, progress: (String) -> Unit): Uri {
        val preferences = app.getSharedPreferences("studio_video_worker", Context.MODE_PRIVATE)
        if (preferences.getBoolean("prefer_compatibility", false)) {
            try {
                return request(uri, inspect = false, fitLandscape = fitLandscape, compatibility = true, progress = progress).first
            } catch (failure: WorkerFailure) {
                throw Exception("Compatibility compression could not finish on this phone. Your draft is saved. Select a compatible MP4 under 45 MB and retry. " + failure.message, failure)
            }
        }
        try {
            return request(uri, inspect = false, fitLandscape = fitLandscape, compatibility = false, progress = progress).first
        } catch (failure: WorkerFailure) {
            if (!failure.retryable) throw failure
            // Avoid repeating a codec failure on this device for future uploads.
            preferences.edit().putBoolean("prefer_compatibility", true).apply()
            main.post { progress("Video codec stopped. Retrying in compatibility mode (lower resolution)…") }
            try {
                return request(uri, inspect = false, fitLandscape = fitLandscape, compatibility = true, progress = progress).first
            } catch (retry: WorkerFailure) {
                throw Exception("Video compression could not finish on this phone. Your draft is saved. Select a compatible MP4 under 45 MB and retry. " + retry.message, retry)
            }
        }
    }

    private fun request(
        uri: Uri,
        inspect: Boolean,
        fitLandscape: Boolean,
        compatibility: Boolean,
        progress: (String) -> Unit
    ): Pair<Uri, Bundle> {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Video work must run off the Studio UI thread." }
        val p = StudioCompressionProtocol
        val id = UUID.randomUUID().toString()
        val output = p.output(app.cacheDir, id)
        val completed = CountDownLatch(1)
        val connected = CountDownLatch(1)
        val lastResponseAt = AtomicLong(SystemClock.elapsedRealtime())
        val result = AtomicReference<WorkerReply?>()
        val done = AtomicBoolean(false)
        val remote = AtomicReference<Messenger?>()

        fun finish(data: Bundle? = null, failure: WorkerFailure? = null) {
            if (done.compareAndSet(false, true)) {
                result.set(WorkerReply(data, failure))
                connected.countDown()
                completed.countDown()
            }
        }

        fun disconnected() {
            finish(failure = WorkerFailure("Android stopped the video worker.", !inspect))
        }

        val reply = Messenger(Handler(Looper.getMainLooper()) { msg ->
            if (msg.data.getString(p.ID) == id && !done.get()) {
                lastResponseAt.set(SystemClock.elapsedRealtime())
                when (msg.what) {
                    p.PROGRESS -> progress(msg.data.getString(p.STATUS).orEmpty())
                    p.SUCCESS -> finish(data = Bundle(msg.data))
                    p.FAILURE -> finish(failure = WorkerFailure(
                        msg.data.getString(p.STATUS) ?: "Video preparation failed.",
                        msg.data.getBoolean(p.RETRYABLE, false) && !inspect))
                }
            }
            true
        })

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (done.get()) return
                connected.countDown()
                lastResponseAt.set(SystemClock.elapsedRealtime())
                val messenger = Messenger(binder)
                remote.set(messenger)
                try {
                    messenger.send(Message.obtain(null, if (inspect) p.INSPECT else p.PREPARE).apply {
                        replyTo = reply
                        data = Bundle().apply {
                            putString(p.ID, id); putString(p.URI, uri.toString())
                            putBoolean(p.LANDSCAPE, fitLandscape); putBoolean(p.COMPATIBILITY, compatibility)
                        }
                    })
                } catch (_: Exception) { disconnected() }
            }
            override fun onServiceDisconnected(name: ComponentName) = disconnected()
            override fun onBindingDied(name: ComponentName) = disconnected()
            override fun onNullBinding(name: ComponentName) = disconnected()
        }

        var bound = false
        var keepOutput = false
        try {
            bound = try {
                app.bindService(Intent(app, StudioVideoCompressionService::class.java), connection, Context.BIND_AUTO_CREATE)
            } catch (failure: Exception) {
                throw WorkerFailure("Could not start the video worker: " + failure.message.orEmpty(), !inspect)
            }
            if (!bound) throw WorkerFailure("Android could not start the video worker.", !inspect)
            if (!connected.await(25, TimeUnit.SECONDS))
                throw WorkerFailure("Android did not connect the video worker.", !inspect)
            val startedAt = SystemClock.elapsedRealtime()
            val timeoutMs = TimeUnit.MINUTES.toMillis(if (inspect) 1L else 45L)
            while (!completed.await(5, TimeUnit.SECONDS)) {
                val now = SystemClock.elapsedRealtime()
                if (now - startedAt >= timeoutMs)
                    throw WorkerFailure("Video worker timed out. Open your existing draft and retry.", false)
                if (now - lastResponseAt.get() >= TimeUnit.MINUTES.toMillis(2))
                    throw WorkerFailure("The video worker stopped responding.", !inspect)
            }
            val terminal = result.get() ?: throw WorkerFailure("No response from video worker.", !inspect)
            terminal.failure?.let { throw it }
            val data = terminal.data ?: throw WorkerFailure("Empty video worker response.", !inspect)
            if (inspect || data.getBoolean(p.PASSTHROUGH)) return uri to data
            if (!output.isFile || output.length() !in 1..StudioCompressionPolicy.MAX_BYTES) {
                throw WorkerFailure("Compressed video was missing or over the upload limit.", true)
            }
            keepOutput = true
            return Uri.fromFile(output) to data
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw WorkerFailure("Video preparation was interrupted. Your draft is saved.", false)
        } finally {
            done.set(true)
            if (bound) {
                // Cancellation and unbind are safe even after normal completion or worker death.
                runCatching { remote.get()?.send(Message.obtain(null, p.CANCEL).apply { data = Bundle().apply { putString(p.ID, id) } }) }
                runCatching { app.unbindService(connection) }
            }
            if (!keepOutput) output.delete()
        }
    }
}
