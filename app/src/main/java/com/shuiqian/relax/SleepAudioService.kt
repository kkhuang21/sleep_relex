package com.shuiqian.relax

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class SleepAudioService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_PLAYER = "shuiqian_audio_player"
        const val NOTIF_ID = 3001

        const val ACTION_UPDATE_MIX = "com.shuiqian.relax.UPDATE_MIX"
        const val ACTION_START_PLAY = "com.shuiqian.relax.START_PLAY"
        const val ACTION_STOP_PLAY = "com.shuiqian.relax.STOP_PLAY"
        const val ACTION_SET_TIMER = "com.shuiqian.relax.SET_TIMER"
        const val ACTION_START_VOICE = "com.shuiqian.relax.START_VOICE"
        const val ACTION_STOP_VOICE = "com.shuiqian.relax.STOP_VOICE"
        const val ACTION_QUICK_RESUME = "com.shuiqian.relax.QUICK_RESUME"

        @Volatile var isNoisePlaying: Boolean = false
        @Volatile var isVoicePlaying: Boolean = false
        @Volatile var activeVoiceMode: String = ""
        @Volatile var remainingSeconds: Int = 0
        @Volatile var totalTimerSeconds: Int = 0

        @Volatile var volRain: Float = 0.55f
        @Volatile var volFire: Float = 0.30f
        @Volatile var volWind: Float = 0.0f
        @Volatile var volTrain: Float = 0.0f
        @Volatile var volDrone: Float = 0.15f
    }

    private var audioThread: Thread? = null
    @Volatile private var runningAudio = false
    @Volatile private var masterFadeGain = 1.0f

    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingVoiceMode: String? = null
    private var voiceStepIndex = 0
    private var voiceRunnable: Runnable? = null

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!isNoisePlaying && !isVoicePlaying) return
            if (remainingSeconds > 0) {
                remainingSeconds -= 1
                // Smooth exponential fade-out during the final fade window
                val fadeWindow = if (totalTimerSeconds <= 90) 18 else 180
                if (remainingSeconds <= fadeWindow && fadeWindow > 0) {
                    val ratio = remainingSeconds.toFloat() / fadeWindow.toFloat()
                    // Smooth ease-out curve
                    masterFadeGain = max(0f, (exp(2.2 * ratio) - 1.0).toFloat() / (exp(2.2) - 1.0).toFloat())
                } else {
                    masterFadeGain = 1.0f
                }

                if (remainingSeconds <= 0) {
                    stopAllAndSelf()
                    return
                }
                if (remainingSeconds % 15 == 0) {
                    updateForegroundNotification()
                }
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val shuffleWords = listOf(
        "木船", "雨伞", "温暖的羊毛毯", "石阶", "青苹果", "旧书签",
        "银杏叶", "慢速火车", "陶瓷茶杯", "松树林", "窗台的风铃", "柔软的云朵",
        "鹅卵石", "安静的图书馆", "稻田", "暖黄色路灯", "纸飞机", "山谷溪水",
        "毛绒拖鞋", "热牛奶", "海边木栈道", "旧怀表", "蒲公英", "微湿的泥土",
        "远处的灯塔", "竹篮", "夕阳下的屋檐", "风吹麦浪", "绒布窗帘", "安静的湖面"
    )

    private val boringStoryLines = listOf(
        "夜晚十一点的慢速列车，正沿着丘陵边缘平稳前行。",
        "车窗外下着很细的雨，雨滴斜斜地划过玻璃，留下一道道浅淡的水痕。",
        "车厢里灯光调得很暗，呈一种温和的暖黄色，几乎听不见人说话。",
        "远处偶尔闪过一两盏孤零零的村落路灯，很快又隐没在深色的树林后面。",
        "铁轨发出规律而低沉的轻响，像一个耐心的节拍器，不紧不慢。",
        "你靠在柔软的椅背上，不需要记挂下一站叫什么名字，也不需要核对时间。",
        "行李架上的帆布包安安静静地待着，窗边的暖气片散发着刚刚好的温度。",
        "站台一闪而过，雨棚下空无一人，只有积水映着微弱的琥珀色微光。",
        "列车再次提速一点点，又很快恢复成平稳的滑行，带着你穿过整片安静的夜色。",
        "一切都在有条不紊地向后退去，现在唯一需要做的，只是安心闭上眼睛。"
    )

    private val pmrLines = listOf(
        "请用最舒服的姿势躺好，双手自然垂在身体两侧，轻轻闭上眼睛。",
        "先将注意力放到你的双脚。用力向上勾起脚尖，保持三秒，感受小腿的紧绷。",
        "现在，彻底松开。感受暖意从脚底慢慢散开，双脚变得沉重而柔软。",
        "接下来，收紧你的双腿和大腿肌肉，稍微用力保持三秒。",
        "缓缓呼气，完全放松双腿，让床垫稳稳地托住你。",
        "轻轻握紧双拳，同时让双肩微微向耳朵方向耸起，把白天的紧绷都聚在这里。",
        "长长地呼出一口气，瞬间松开拳头，让肩膀彻底沉下去，远离耳朵。",
        "最后，轻轻放松你的眉心、眼皮和下巴，让上下牙齿之间留出一点点空隙。",
        "你已经完成了今天所有的任务。接下来的时间，完全属于平静与深睡。"
    )

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.CHINA)
            }
            tts?.setPitch(0.88f)
            tts?.setSpeechRate(0.72f)
            ttsReady = true
            pendingVoiceMode?.let { mode ->
                pendingVoiceMode = null
                startVoiceLoop(mode)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val safeIntent = intent ?: return START_STICKY
        when (safeIntent.action) {
            ACTION_UPDATE_MIX -> {
                volRain = safeIntent.getFloatExtra("rain", volRain).coerceIn(0f, 1f)
                volFire = safeIntent.getFloatExtra("fire", volFire).coerceIn(0f, 1f)
                volWind = safeIntent.getFloatExtra("wind", volWind).coerceIn(0f, 1f)
                volTrain = safeIntent.getFloatExtra("train", volTrain).coerceIn(0f, 1f)
                volDrone = safeIntent.getFloatExtra("drone", volDrone).coerceIn(0f, 1f)
            }
            ACTION_START_PLAY -> {
                volRain = safeIntent.getFloatExtra("rain", volRain).coerceIn(0f, 1f)
                volFire = safeIntent.getFloatExtra("fire", volFire).coerceIn(0f, 1f)
                volWind = safeIntent.getFloatExtra("wind", volWind).coerceIn(0f, 1f)
                volTrain = safeIntent.getFloatExtra("train", volTrain).coerceIn(0f, 1f)
                volDrone = safeIntent.getFloatExtra("drone", volDrone).coerceIn(0f, 1f)
                val minutes = safeIntent.getIntExtra("timer_minutes", 30)
                startNoiseEngine()
                if (remainingSeconds <= 0) {
                    setTimerSeconds(minutes * 60)
                }
                promoteToForeground()
            }
            ACTION_QUICK_RESUME -> {
                if (volRain + volFire + volWind + volTrain + volDrone < 0.05f) {
                    volRain = 0.45f
                    volFire = 0.25f
                }
                masterFadeGain = 1.0f
                startNoiseEngine()
                setTimerSeconds(15 * 60)
                promoteToForeground()
            }
            ACTION_SET_TIMER -> {
                val seconds = safeIntent.getIntExtra("seconds", 1800)
                setTimerSeconds(seconds)
                if (isNoisePlaying || isVoicePlaying) {
                    updateForegroundNotification()
                }
            }
            ACTION_START_VOICE -> {
                val mode = safeIntent.getStringExtra("mode") ?: "shuffle"
                promoteToForeground()
                if (remainingSeconds <= 0) {
                    setTimerSeconds(30 * 60)
                }
                startVoiceLoop(mode)
            }
            ACTION_STOP_VOICE -> {
                stopVoiceLoop()
                if (!isNoisePlaying) {
                    stopAllAndSelf()
                } else {
                    updateForegroundNotification()
                }
            }
            ACTION_STOP_PLAY -> {
                stopAllAndSelf()
            }
        }
        return START_STICKY
    }

    private fun setTimerSeconds(seconds: Int) {
        mainHandler.removeCallbacks(timerRunnable)
        totalTimerSeconds = seconds
        remainingSeconds = seconds
        masterFadeGain = 1.0f
        if (seconds > 0) {
            mainHandler.postDelayed(timerRunnable, 1000L)
        }
    }

    private fun promoteToForeground() {
        acquireWakeLock()
        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notification, fgsType)
    }

    private fun updateForegroundNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, SleepAudioService::class.java).apply {
            action = ACTION_STOP_PLAY
        }
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resume15Intent = Intent(this, SleepAudioService::class.java).apply {
            action = ACTION_QUICK_RESUME
        }
        val resume15Pi = PendingIntent.getService(
            this, 2, resume15Intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val minsLeft = max(1, (remainingSeconds + 59) / 60)
        val statusText = buildString {
            if (isNoisePlaying) append("白噪音陪伴中")
            if (isVoicePlaying) {
                if (isNotEmpty()) append(" · ")
                append(
                    when (activeVoiceMode) {
                        "shuffle" -> "认知洗牌"
                        "story" -> "无聊朗读"
                        "pmr" -> "肌肉放松"
                        else -> "语音引导"
                    }
                )
            }
            if (remainingSeconds > 0) {
                append(" · 约 $minsLeft 分钟后平滑淡出")
            }
        }.ifEmpty { "助眠音频已就绪" }

        return NotificationCompat.Builder(this, CHANNEL_PLAYER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("睡前轻松时刻 · 息屏助眠")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, "续播15分", resume15Pi)
            .addAction(0, "停止", stopPi)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_PLAYER,
                "息屏助眠音频陪伴",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "用于在锁屏和后台稳定播放白噪音与人声助眠"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun startNoiseEngine() {
        if (runningAudio) {
            isNoisePlaying = true
            return
        }
        runningAudio = true
        isNoisePlaying = true
        masterFadeGain = 1.0f

        audioThread = Thread {
            val sampleRate = 22050
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSamples = max(minBuf / 2, 2048)
            val pcm = ShortArray(bufferSamples)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSamples * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            val rng = Random()
            // Filter states for smooth organic synthesis
            var pinkB0 = 0.0; var pinkB1 = 0.0; var pinkB2 = 0.0
            var brownFire = 0.0
            var windLp = 0.0; var windLp2 = 0.0
            var trainBrown = 0.0
            var phase1 = 0.0; var phase2 = 0.0
            var windLfoPhase = 0.0
            var trainLfoPhase = 0.0
            var crackleEnv = 0.0
            var dropEnv = 0.0
            var smoothGain = 0.0

            try {
                track.play()
                while (runningAudio) {
                    val rVol = volRain.toDouble()
                    val fVol = volFire.toDouble()
                    val wVol = volWind.toDouble()
                    val tVol = volTrain.toDouble()
                    val dVol = volDrone.toDouble()
                    val targetMaster = masterFadeGain.toDouble()

                    for (i in 0 until bufferSamples) {
                        smoothGain += (targetMaster - smoothGain) * 0.0005
                        val white = rng.nextDouble() * 2.0 - 1.0

                        // 1. Rain: soft pink noise + occasional gentle raindrop pop
                        pinkB0 = 0.997 * pinkB0 + white * 0.029
                        pinkB1 = 0.985 * pinkB1 + white * 0.032
                        pinkB2 = 0.950 * pinkB2 + white * 0.048
                        if (rng.nextInt(1400) == 0) dropEnv = 0.16 * (0.5 + rng.nextDouble())
                        dropEnv *= 0.985
                        val rainSample = (pinkB0 + pinkB1 + pinkB2 + white * 0.015) * 1.45 + dropEnv * white

                        // 2. Fireplace: deep warm brownian rumble + subtle wood crackle
                        brownFire = (brownFire + 0.025 * white) / 1.025
                        if (rng.nextInt(2800) == 0) crackleEnv = 0.35 * rng.nextDouble()
                        crackleEnv *= 0.96
                        val fireSample = brownFire * 3.8 + crackleEnv * white

                        // 3. Night Wind: slow-swelling gentle breeze
                        windLfoPhase += 2.0 * PI * 0.08 / sampleRate
                        if (windLfoPhase > 2.0 * PI) windLfoPhase -= 2.0 * PI
                        val windMod = 0.45 + 0.55 * (0.5 + 0.5 * sin(windLfoPhase))
                        windLp += 0.045 * (white - windLp)
                        windLp2 += 0.025 * (windLp - windLp2)
                        val windSample = (windLp - windLp2) * 3.2 * windMod

                        // 4. Night Train: steady low cabin hum + gentle rhythmic cadence
                        trainLfoPhase += 2.0 * PI * 0.55 / sampleRate
                        if (trainLfoPhase > 2.0 * PI) trainLfoPhase -= 2.0 * PI
                        val pulse = 0.72 + 0.28 * sin(trainLfoPhase) * sin(trainLfoPhase)
                        trainBrown = (trainBrown + 0.018 * white) / 1.018
                        val trainSample = trainBrown * 4.2 * pulse

                        // 5. Warm Drone: 174Hz + 261.6Hz pure low-volume calming harmonic
                        phase1 += 2.0 * PI * 174.0 / sampleRate
                        phase2 += 2.0 * PI * 261.6 / sampleRate
                        if (phase1 > 2.0 * PI) phase1 -= 2.0 * PI
                        if (phase2 > 2.0 * PI) phase2 -= 2.0 * PI
                        val droneSample = (sin(phase1) * 0.65 + sin(phase2) * 0.25) * 0.32

                        val mixed = (rainSample * rVol +
                            fireSample * fVol +
                            windSample * wVol +
                            trainSample * tVol +
                            droneSample * dVol) * 0.42 * smoothGain

                        val clamped = min(0.95, max(-0.95, mixed))
                        pcm[i] = (clamped * Short.MAX_VALUE).toInt().toShort()
                    }
                    track.write(pcm, 0, bufferSamples)
                }
            } catch (e: Exception) {
            } finally {
                try {
                    track.pause()
                    track.flush()
                    track.release()
                } catch (e: Exception) {
                }
                isNoisePlaying = false
            }
        }.apply {
            name = "ShuiQianAudioThread"
            start()
        }
    }

    private fun startVoiceLoop(mode: String) {
        stopVoiceLoop()
        activeVoiceMode = mode
        isVoicePlaying = true
        voiceStepIndex = 0
        updateForegroundNotification()

        if (!ttsReady) {
            pendingVoiceMode = mode
            return
        }

        val lines = when (mode) {
            "shuffle" -> shuffleWords.shuffled()
            "story" -> boringStoryLines
            "pmr" -> pmrLines
            else -> shuffleWords.shuffled()
        }

        val intervalMs = when (mode) {
            "shuffle" -> 5800L
            "story" -> 9500L
            "pmr" -> 11000L
            else -> 6000L
        }

        voiceRunnable = object : Runnable {
            override fun run() {
                if (!isVoicePlaying) return
                if (voiceStepIndex >= lines.size) {
                    if (mode == "shuffle") {
                        voiceStepIndex = 0
                    } else {
                        stopVoiceLoop()
                        if (!isNoisePlaying) stopAllAndSelf()
                        return
                    }
                }
                // Gradually slow down speech rate as sleep deepens
                val rate = max(0.58f, 0.74f - voiceStepIndex * 0.01f)
                tts?.setSpeechRate(rate)
                tts?.speak(lines[voiceStepIndex], TextToSpeech.QUEUE_FLUSH, null, "sq_$voiceStepIndex")
                voiceStepIndex += 1
                mainHandler.postDelayed(this, intervalMs)
            }
        }
        mainHandler.post(voiceRunnable!!)
    }

    private fun stopVoiceLoop() {
        voiceRunnable?.let { mainHandler.removeCallbacks(it) }
        voiceRunnable = null
        tts?.stop()
        isVoicePlaying = false
        activeVoiceMode = ""
    }

    private fun stopAllAndSelf() {
        runningAudio = false
        isNoisePlaying = false
        stopVoiceLoop()
        mainHandler.removeCallbacks(timerRunnable)
        remainingSeconds = 0
        totalTimerSeconds = 0
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShuiQianRelax::AudioWakeLock")
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(90 * 60 * 1000L) // max 90 min safety cap
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Exception) {
        }
    }

    override fun onDestroy() {
        runningAudio = false
        stopVoiceLoop()
        mainHandler.removeCallbacks(timerRunnable)
        releaseWakeLock()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
