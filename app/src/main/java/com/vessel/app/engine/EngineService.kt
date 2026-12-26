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
    private var currentStartTimeMillis: Long = 0L

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    override fun onCreate() {
        super.onCreate()
        engineProcess = (application as VesselApplication).engineProcess
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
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
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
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
            val exitCode = try {
                val process = engineProcess.start(args)

                val stderrThread = Thread {
                    try {
                        BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                            while (reader.readLine() != null) {
                                // Drop human stderr text
                            }
                        }
                    } catch (_: Exception) {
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
            } catch (_: Exception) {
                -1
            }

            metricPollerJob?.cancel()
            controller.onProcessExited(exitCode, profile, isWatch)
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

    private fun stopCurrentWork() {
        metricPollerJob?.cancel()
        metricPollerJob = null
        val job = runnerJob
        runnerJob = null
        engineProcess.stopActiveProcess()
        job?.cancel()
    }

    private fun startForegroundCompat(contentText: String) {
        val notification = buildNotification(contentText)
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

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun buildNotification(contentText: String): Notification {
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Vessel")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .build()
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
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "vessel_engine_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_RUN = "com.vessel.app.ACTION_RUN"
        const val ACTION_AUTO = "com.vessel.app.ACTION_AUTO"
        const val ACTION_WATCH = "com.vessel.app.ACTION_WATCH"
        const val ACTION_STOP = "com.vessel.app.ACTION_STOP"

        const val EXTRA_TARGET = "extra_target"
        const val EXTRA_INSTANCES = "extra_instances"
        const val EXTRA_PROFILE = "extra_profile"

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
