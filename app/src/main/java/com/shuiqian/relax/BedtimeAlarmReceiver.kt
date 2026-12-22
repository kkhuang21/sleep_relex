package com.shuiqian.relax

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat

class BedtimeAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ALARM = "shuiqian_bedtime_alarm"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val stage = intent.getStringExtra(AlarmScheduler.EXTRA_STAGE) ?: AlarmScheduler.STAGE_PREP

        // Briefly wake device so notification & full-screen intent display reliably
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ShuiQianRelax::BedtimeWakeLock"
        )
        wakeLock.acquire(8000L)

        try {
            showStageNotification(context, stage)
            if (stage == AlarmScheduler.STAGE_SLEEP) {
                // Schedule next night's routine automatically
                AlarmScheduler.scheduleAllForNextNight(context)
            }
        } finally {
            if (wakeLock.isHeld) {
                wakeLock.release()
            }
        }
    }

    private fun showStageNotification(context: Context, stage: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ALARM,
                "睡前仪式准点提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "用于在每晚设定的时间触发洗漱准备、上床过渡与助眠提醒"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 260, 220, 260)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    audioAttributes
                )
            }
            nm.createNotificationChannel(channel)
        }

        val (title, body, notifId) = when (stage) {
            AlarmScheduler.STAGE_PREP -> Triple(
                "今天辛苦了 · 睡前准备时刻",
                "离正式入睡还有 30 分钟，调暗灯光、去洗漱，把脑子里的事寄存到明天吧。",
                2001
            )
            AlarmScheduler.STAGE_BED -> Triple(
                "准备上床 · 进入屏幕隔离",
                "放下手机与白天的节奏，躺下做 2 分钟 4-7-8 呼吸放松吧。",
                2002
            )
            AlarmScheduler.STAGE_SLEEP -> Triple(
                "开启深度助眠 · 晚安",
                "点击打开白噪音混音与认知洗牌引导，息屏后也会安静陪伴。",
                2003
            )
            AlarmScheduler.STAGE_MORNING -> Triple(
                "早安 · 昨晚寄存的大脑便签",
                "昨晚放下的待办与想法都安全存着，精神饱满时再查看。",
                2004
            )
            else -> Triple(
                "睡前轻松时刻",
                "是时候慢慢放空，准备休息了。",
                2005
            )
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AlarmScheduler.EXTRA_STAGE, stage)
            putExtra("from_alarm", true)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        // Use Full-Screen Intent for bedtime stages so locked screen gently wakes up
        if (stage != AlarmScheduler.STAGE_MORNING) {
            builder.setFullScreenIntent(pendingIntent, true)
        }

        nm.notify(notifId, builder.build())
    }
}
