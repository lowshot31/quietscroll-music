package com.music.laya.download

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.music.laya.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

class VideoExportService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("video-exports", "Video downloads", NotificationManager.IMPORTANCE_LOW))
        val first = notification(VideoExportSnapshot("resolving"))
        if (Build.VERSION.SDK_INT >= 29) startForeground(417, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(417, first)
        if (intent?.action == "cancel") VideoExports.cancel()
        else if (!VideoExports.state.value.active) {
            if (!VideoExports.start(intent?.getStringExtra("videoId").orEmpty(), intent?.getStringExtra("title").orEmpty())) {
                stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
            }
        }
        if (observer == null) observer = scope.launch {
            VideoExports.state.collect {
                manager.notify(417, notification(it))
                if (!it.active) {
                    stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }
    private fun notification(value: VideoExportSnapshot): Notification {
        val cancel = PendingIntent.getService(this, 0, Intent(this, VideoExportService::class.java).setAction("cancel"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "video-exports").setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(value.title.ifBlank { "Voryve" })
            .setContentText(when (value.phase) { "muxing" -> "MP4 마무리 중"; "resolving" -> "영상 준비 중"; else -> "동영상 다운로드 중" })
            .setProgress(100, (value.progress * 100).toInt(), value.phase == "resolving")
            .setOngoing(value.active).setSilent(true).addAction(0, "취소", cancel).build()
    }
    override fun onDestroy() { observer?.cancel(); scope.cancel(); super.onDestroy() }
}
