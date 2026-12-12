package com.vscodroid.chroot

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.vscodroid.MainActivity
import com.vscodroid.R
import com.vscodroid.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What the editor server is doing, as far as this app can tell. */
sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data object Running : ServerState
    data class Failed(val reason: String) : ServerState
}

/**
 * Starts the editor server inside the chroot, as root, and keeps it supervised.
 *
 * The app itself runs nothing: it asks `su` to run the configured launch command
 * (see [LaunchCommand]) and waits for 127.0.0.1:port to accept connections. The server
 * is a normal Linux process inside the chroot, so the editor and its terminal see the
 * Debian filesystem directly.
 *
 * This is a foreground service so Android keeps the app, and with it the `su` child,
 * alive while the screen is off. If the app process dies anyway, the server usually
 * survives as an orphan; the next start finds the port open and adopts it.
 */
@SuppressLint("InlinedApi")
class ChrootServerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runJob: Job? = null

    @Volatile private var process: Process? = null
    @Volatile private var stopRequested = false
    private lateinit var settings: ChrootSettings

    override fun onCreate() {
        super.onCreate()
        settings = ChrootSettings(this)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // A stop can reach a service Android only just created. Satisfy the
            // foreground contract first, then do the work.
            promoteToForeground(getString(R.string.notification_stopping))
            stopServer()
        } else {
            promoteToForeground(getString(R.string.notification_starting))
            startServer()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startServer() {
        if (runJob?.isActive == true) return
        stopRequested = false
        runJob = scope.launch { runServer() }
    }

    private suspend fun runServer() {
        val token = settings.token
        val port = settings.port
        setState(ServerState.Starting)
        ServerLog.append("--- starting ---")

        if (PortProbe.isOpen(port)) {
            ServerLog.append("Port $port already answers; using the server that is running there.")
            setState(ServerState.Running)
            updateNotification(getString(R.string.notification_running, port))
            watchPortOnly(port)
            return
        }

        val script = LaunchCommand.startScript(settings.toLaunchConfig())
        ServerLog.append("$ su -c " + LaunchCommand.redact(script, token))

        val launched = try {
            ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        } catch (e: IOException) {
            fail(getString(R.string.error_su_missing, e.message ?: e.javaClass.simpleName))
            return
        }
        process = launched
        thread(name = "chroot-server-output", isDaemon = true) {
            try {
                launched.inputStream.bufferedReader().forEachLine {
                    ServerLog.append(LaunchCommand.redact(it, token))
                }
            } catch (_: IOException) {
                // The stream closes when the process ends; nothing more to read.
            }
        }

        val deadline = SystemClock.elapsedRealtime() + READY_TIMEOUT_MS
        while (scope.isActive && !stopRequested) {
            if (PortProbe.isOpen(port)) break
            if (!launched.isAlive) {
                fail(getString(R.string.error_exited_early, launched.exitValue()))
                return
            }
            if (SystemClock.elapsedRealtime() > deadline) {
                launched.destroy()
                fail(getString(R.string.error_timeout, READY_TIMEOUT_MS / 1000))
                return
            }
            delay(POLL_MS)
            if (stopRequested) return
        }
        if (stopRequested || !scope.isActive) return

        ServerLog.append("--- editor server is listening on 127.0.0.1:$port ---")
        setState(ServerState.Running)
        updateNotification(getString(R.string.notification_running, port))

        while (scope.isActive && !stopRequested) {
            delay(WATCH_MS)
            if (stopRequested) return
            if (!launched.isAlive && !PortProbe.isOpen(port)) {
                fail(getString(R.string.error_stopped_unexpectedly))
                return
            }
        }
    }

    /** Supervises a server this app did not start itself: there is no process to watch, only the port. */
    private suspend fun watchPortOnly(port: Int) {
        var misses = 0
        while (scope.isActive && !stopRequested) {
            delay(WATCH_MS)
            if (stopRequested) return
            misses = if (PortProbe.isOpen(port)) 0 else misses + 1
            if (misses >= 2) {
                fail(getString(R.string.error_stopped_unexpectedly))
                return
            }
        }
    }

    private fun stopServer() {
        stopRequested = true
        scope.launch {
            ServerLog.append("--- stopping ---")
            runStopScript()
            process?.destroy()
            process = null
            runJob?.cancel()
            setState(ServerState.Stopped)
            withContext(Dispatchers.Main) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun runStopScript() {
        val token = settings.token
        try {
            val stopper = ProcessBuilder("su", "-c", LaunchCommand.stopScript(settings.toLaunchConfig()))
                .redirectErrorStream(true)
                .start()
            stopper.inputStream.bufferedReader().forEachLine {
                ServerLog.append(LaunchCommand.redact(it, token))
            }
            if (!stopper.waitFor(STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)) stopper.destroyForcibly()
        } catch (e: IOException) {
            ServerLog.append("Could not run the stop script: ${e.message}")
            Logger.w(TAG, "stop script failed", e)
        }
    }

    private fun fail(reason: String) {
        ServerLog.append("--- failed: $reason ---")
        Logger.w(TAG, reason)
        setState(ServerState.Failed(reason))
        updateNotification(reason)
    }

    private fun setState(next: ServerState) {
        _state.value = next
    }

    // ---- notification -------------------------------------------------------------------

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, ChrootServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.notification_action_stop), stop)
            .build()
    }

    private fun promoteToForeground(text: String) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(text),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_START = "com.vscodroid.chroot.action.START"
        const val ACTION_STOP = "com.vscodroid.chroot.action.STOP"

        private const val TAG = "ChrootServerService"
        private const val CHANNEL_ID = "chroot_server"
        private const val NOTIFICATION_ID = 1
        private const val POLL_MS = 500L
        private const val WATCH_MS = 3000L

        /** Entering a chroot and starting Node can take a while on a cold device. */
        private const val READY_TIMEOUT_MS = 180_000L
        private const val STOP_TIMEOUT_SECONDS = 20L

        private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)

        /** The current state, shared by every screen in this process. */
        val state: StateFlow<ServerState> = _state.asStateFlow()
    }
}
