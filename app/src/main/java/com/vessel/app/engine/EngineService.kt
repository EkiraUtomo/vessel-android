package com.vessel.app.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.vessel.app.MainActivity
import com.vessel.app.VesselApplication
import com.vessel.app.model.CliEvent
import com.vessel.app.model.SessionMode
import com.vessel.app.model.SessionProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EngineService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var engineProcess: EngineProcess
    private var runnerJob: Job? = null
    private var metricPollerJob: Job? = null
    private var bootstrapJob: Job? = null
    private var bootstrapProgressJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentStartTimeMillis: Long = 0L

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    override fun onCreate() {
        super.onCreate()
        engineProcess = (application as VesselApplication).engineProcess
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_BOOTSTRAP -> {
                startBootstrapSetup()
            }
            ACTION_RUN -> {
                val target = intent.getStringExtra(EXTRA_TARGET).orEmpty()
                val instances = intent.getIntExtra(EXTRA_INSTANCES, 1)
                val profile = SessionProfile.fromId(intent.getIntExtra(EXTRA_PROFILE, 2))
                startSession(target, instances, profile)
            }
            ACTION_AUTO -> {
                val instances = intent.getIntExtra(EXTRA_INSTANCES, 1)
                val profile = SessionProfile.fromId(intent.getIntExtra(EXTRA_PROFILE, 2))
                startAutoSession(instances, profile)
            }
            ACTION_WATCH -> {
                startWatcher()
            }
            ACTION_STOP -> {
                stopCurrentWork()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startBootstrapSetup() {
        if (bootstrapJob?.isActive == true) return
        stopCurrentWork()

        val bootstrapManager = (application as VesselApplication).bootstrapManager
        acquireWakeLock()
        startForegroundCompat(
            contentText = "Starting setup…",
            progress = 0,
            maxProgress = 100
        )

        bootstrapProgressJob = scope.launch {
            bootstrapManager.state.collectLatest { state ->
                val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                updateNotification(
                    contentText = state.currentMessage,
                    progress = if (state.running) pct else null,
                    maxProgress = 100
                )
            }
        }

        bootstrapJob = scope.launch {
            try {
                bootstrapManager.runSetup()
            } finally {
                bootstrapProgressJob?.cancel()
                bootstrapProgressJob = null
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun startSession(target: String, instances: Int, profile: SessionProfile) {
        stopCurrentWork()
        engineProcess.clearMetricDir()
        currentStartTimeMillis = System.currentTimeMillis()

        val controller = (application as VesselApplication).engineController
        controller.onSessionLaunched(
            mode = SessionMode.MANUAL,
            target = target,
            instances = instances,
            profile = profile
        )

        startForegroundCompat("Running on $target — 0.0/s")

        val args = listOf(
            "run",
            "--target", target,
            "--instances", instances.toString(),
            "--profile", profile.id.toString(),
            "--metric-dir", engineProcess.metricDir.absolutePath
        )

        launchLongRunning(args, profile = profile, isAuto = false, isWatch = false)
        startMetricPoller(instances, 1)
    }

    private fun startAutoSession(instances: Int, profile: SessionProfile) {
        stopCurrentWork()
        engineProcess.clearMetricDir()
        currentStartTimeMillis = System.currentTimeMillis()

        val controller = (application as VesselApplication).engineController
        controller.onSessionLaunched(
            mode = SessionMode.AUTO,
            target = "",
            instances = instances,
            profile = profile
        )

        startForegroundCompat("Waiting for change…")

        val args = listOf(
            "auto",
            "--instances", instances.toString(),
            "--profile", profile.id.toString(),
            "--metric-dir", engineProcess.metricDir.absolutePath
        )

        launchLongRunning(args, profile = profile, isAuto = true, isWatch = false)
        startMetricPoller(instances, 1)
    }

    private fun startWatcher() {
        stopCurrentWork()
        engineProcess.clearMetricDir()

        val controller = (application as VesselApplication).engineController
        controller.onWatcherLaunched()

        startForegroundCompat("Watching")

        val args = listOf(
            "watch",
            "--metric-dir", engineProcess.metricDir.absolutePath
        )

        launchLongRunning(args, profile = null, isAuto = false, isWatch = true)
    }

    private fun launchLongRunning(
        args: List<String>,
        profile: SessionProfile?,
        isAuto: Boolean,
        isWatch: Boolean
    ) {
        val controller = (application as VesselApplication).engineController
        runnerJob = scope.launch {
            var lastStderrLine: String? = null
            var launchError: String? = null
            val exitCode = try {
                val process = engineProcess.start(args)

                val stderrThread = Thread {
                    try {
                        BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                            var errLine = reader.readLine()
                            while (errLine != null) {
                                Log.w(TAG, "stderr: $errLine")
                                if (errLine.isNotBlank()) {
                                    lastStderrLine = errLine.trim()
                                }
                                errLine = reader.readLine()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "stderr drain error: ${e.message}")
                    }
                }.apply {
                    isDaemon = true
                    start()
                }

                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line = reader.readLine()
                    while (line != null && isActive) {
                        val event = CliEventParser.parse(line.trim())
                        if (event != null) {
                            handleEvent(event, isAuto)
                        }
                        line = reader.readLine()
                    }
                }

                stderrThread.join(500)
                process.waitFor()
            } catch (e: Exception) {
                launchError = e.message ?: e.javaClass.simpleName
                Log.e(TAG, "Long-running engine failed: $launchError", e)
                -1
            }

            Log.i(TAG, "Long-running engine exited with code=$exitCode")
            val errorText = when {
                launchError != null -> launchError
                exitCode != 0 && !lastStderrLine.isNullOrBlank() -> "exit $exitCode: $lastStderrLine"
                else -> null
            }

            metricPollerJob?.cancel()
            controller.onProcessExited(exitCode, profile, isWatch, errorText)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun handleEvent(event: CliEvent, isAuto: Boolean) {
        val controller = (application as VesselApplication).engineController
        val now = timeFormat.format(Date())
        controller.dispatchEvent(event, now)

        when (event) {
            is CliEvent.WatchTick -> {
                val statusText = if (event.value.isNotBlank()) "Watching ${event.value}" else "Watching"
                updateNotification(statusText)
            }
            is CliEvent.SessionStart -> {
                if (isAuto) {
                    currentStartTimeMillis = System.currentTimeMillis()
                }
                updateNotification("Running on ${event.target} — 0.0/s")
            }
            is CliEvent.Metric -> {
                val target = controller.state.value.session.target
                val formattedRate = String.format(Locale.US, "%.1f", event.rate)
                updateNotification("Running on $target — $formattedRate/s")
            }
            is CliEvent.ItemLost -> {
                if (isAuto) {
                    updateNotification("Waiting for change…")
                }
            }
            else -> Unit
        }
    }

    private fun startMetricPoller(instances: Int, streams: Int) {
        val controller = (application as VesselApplication).engineController
        metricPollerJob = scope.launch {
            while (isActive) {
                delay(2000L)
                val session = controller.state.value.session
                if (!session.running || session.waitingForChange) continue
                val polled = engineProcess.pollMetricDir(
                    startTimeMillis = currentStartTimeMillis,
                    expectedInstances = session.instances.coerceAtLeast(instances),
                    expectedStreams = session.streams.coerceAtLeast(streams)
                )
                if (polled.total > 0L || session.instanceMetrics.isEmpty()) {
                    controller.updatePolledMetrics(polled)
                }
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vessel:bootstrap").apply {
            setReferenceCounted(false)
            acquire(30 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private fun stopCurrentWork() {
        bootstrapProgressJob?.cancel()
        bootstrapProgressJob = null
        bootstrapJob?.cancel()
        bootstrapJob = null
        metricPollerJob?.cancel()
        metricPollerJob = null
        val job = runnerJob
        runnerJob = null
        engineProcess.stopActiveProcess()
        job?.cancel()
    }

    private fun startForegroundCompat(
        contentText: String,
        progress: Int? = null,
        maxProgress: Int = 100
    ) {
        val notification = buildNotification(contentText, progress, maxProgress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(
        contentText: String,
        progress: Int? = null,
        maxProgress: Int = 100
    ) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText, progress, maxProgress))
    }

    private fun buildNotification(
        contentText: String,
        progress: Int? = null,
        maxProgress: Int = 100
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, EngineService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Vessel")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)

        if (progress != null) {
            builder.setProgress(maxProgress, progress, false)
        }

        return builder.build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Vessel Session",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        stopCurrentWork()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val TAG = "Vessel"
        const val CHANNEL_ID = "vessel_engine_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_BOOTSTRAP = "com.vessel.app.ACTION_BOOTSTRAP"
        const val ACTION_RUN = "com.vessel.app.ACTION_RUN"
        const val ACTION_AUTO = "com.vessel.app.ACTION_AUTO"
        const val ACTION_WATCH = "com.vessel.app.ACTION_WATCH"
        const val ACTION_STOP = "com.vessel.app.ACTION_STOP"

        const val EXTRA_TARGET = "extra_target"
        const val EXTRA_INSTANCES = "extra_instances"
        const val EXTRA_PROFILE = "extra_profile"

        fun startBootstrap(context: Context) {
            val intent = Intent(context, EngineService::class.java).apply {
                action = ACTION_BOOTSTRAP
            }
            context.startForegroundService(intent)
        }

        fun startRun(context: Context, target: String, instances: Int, profile: SessionProfile) {
            val intent = Intent(context, EngineService::class.java).apply {
                action = ACTION_RUN
                putExtra(EXTRA_TARGET, target)
                putExtra(EXTRA_INSTANCES, instances)
                putExtra(EXTRA_PROFILE, profile.id)
            }
            context.startForegroundService(intent)
        }

        fun startAuto(context: Context, instances: Int, profile: SessionProfile) {
            val intent = Intent(context, EngineService::class.java).apply {
                action = ACTION_AUTO
                putExtra(EXTRA_INSTANCES, instances)
                putExtra(EXTRA_PROFILE, profile.id)
            }
            context.startForegroundService(intent)
        }

        fun startWatch(context: Context) {
            val intent = Intent(context, EngineService::class.java).apply {
                action = ACTION_WATCH
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, EngineService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
