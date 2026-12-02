package dev.local.screenrec

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecorderService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var output: Output? = null
    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            main.post { stopRecording() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_STOP -> stopRecording()
            else -> if (!running) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        if (running) return
        val code = intent.getIntExtra(EXTRA_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null) {
            stopSelf()
            return
        }
        val mic = intent.getBooleanExtra(EXTRA_MIC, false) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        createChannels()
        val wallStart = System.currentTimeMillis()
        val notification = recordingNotification(wallStart)
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (mic) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(ID_REC, notification, type)
        } else {
            startForeground(ID_REC, notification)
        }

        try {
            val proj = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
                ?: error("no projection")
            projection = proj
            proj.registerCallback(projectionCallback, main)

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
            val (w, h) = VideoSize.pick(metrics.widthPixels, metrics.heightPixels)
            val dpi = (metrics.densityDpi.toLong() * minOf(w, h) / minOf(metrics.widthPixels, metrics.heightPixels)).toInt()

            val name = "ScreenRec_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(wallStart)) + ".mp4"
            val out = Output.create(this, name)
            output = out

            @Suppress("DEPRECATION")
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            recorder = rec
            rec.apply {
                if (mic) setAudioSource(MediaRecorder.AudioSource.MIC)
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(w, h)
                setVideoFrameRate(30)
                setVideoEncodingBitRate(VideoSize.bitrate(w, h))
                if (mic) {
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioEncodingBitRate(128_000)
                    setAudioSamplingRate(44_100)
                    setAudioChannels(1)
                }
                setOutputFile(out.pfd.fileDescriptor)
                prepare()
            }
            display = proj.createVirtualDisplay(
                "screenrec", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.surface, null, null,
            )
            rec.start()
            running = true
            startedAt = SystemClock.elapsedRealtime()
            Log.i(TAG, "recording ${w}x$h dpi=$dpi mic=$mic -> ${out.where}")
            RecordTile.refresh(this)
        } catch (e: Exception) {
            Log.e(TAG, "start failed", e)
            release()
            output?.discard(this)
            output = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            notifyResult("녹화를 시작하지 못했어요", e.message ?: e.javaClass.simpleName, null)
            stopSelf()
        }
    }

    private fun stopRecording() {
        if (!running) {
            stopSelf()
            return
        }
        running = false
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000
        val ok = try {
            recorder?.stop()
            true
        } catch (e: RuntimeException) {
            Log.e(TAG, "stop failed", e)
            false
        }
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        RecordTile.refresh(this)
        val out = output
        output = null
        if (out == null) {
            stopSelf()
            return
        }
        if (!ok) {
            out.discard(this)
            notifyResult("녹화를 저장하지 못했어요", "찍힌 화면이 없었어요", null)
            stopSelf()
            return
        }
        val text = "${clock(seconds)} · ${out.where}"
        Prefs.setLast(this, text)
        out.finish(this) { uri ->
            main.post {
                notifyResult("녹화를 저장했어요", text, uri)
                stopSelf()
            }
        }
    }

    private fun release() {
        runCatching { recorder?.reset() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { display?.release() }
        display = null
        projection?.let {
            runCatching { it.unregisterCallback(projectionCallback) }
            runCatching { it.stop() }
        }
        projection = null
    }

    override fun onDestroy() {
        if (running) stopRecording()
        super.onDestroy()
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        // Kept off the lock screen, so a demo video shows only the app's own alert there.
        nm.deleteNotificationChannel("rec")
        nm.createNotificationChannel(
            NotificationChannel(CH_REC, "녹화 중", NotificationManager.IMPORTANCE_LOW).apply {
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
        )
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "녹화 완료", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun recordingNotification(wallStart: Long): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CH_REC)
            .setSmallIcon(R.drawable.ic_rec)
            .setContentTitle("화면을 녹화하고 있어요")
            .setContentText("멈추려면 눌러 주세요")
            .setWhen(wallStart)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentIntent(stop)
            .addAction(Notification.Action.Builder(null, "멈추기", stop).build())
            .addAction(Notification.Action.Builder(null, "앱 열기", open).build())
            .build()
    }

    private fun notifyResult(title: String, text: String, uri: Uri?) {
        val builder = Notification.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_saved)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
        if (uri != null) {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            builder.setContentIntent(PendingIntent.getActivity(this, 3, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        getSystemService(NotificationManager::class.java).notify(ID_DONE, builder.build())
    }

    companion object {
        private const val TAG = "ScreenRec"
        const val ACTION_START = "dev.local.screenrec.START"
        const val ACTION_STOP = "dev.local.screenrec.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_MIC = "mic"
        private const val CH_REC = "recording"
        private const val CH_DONE = "done"
        private const val ID_REC = 1
        private const val ID_DONE = 2

        @Volatile
        var running = false
            private set

        /** elapsedRealtime when the current recording started. */
        @Volatile
        var startedAt = 0L
            private set

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, RecorderService::class.java).setAction(ACTION_STOP))
        }

        fun clock(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)
    }
}
