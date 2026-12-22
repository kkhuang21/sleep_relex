package com.shuiqian.relax

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.RecognizerIntent
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var webView: WebView
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var shakeResumeEnabled = false
    private var lastShakeTime = 0L
    private var pendingStageFromIntent: String? = null

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        notifyWebPermissionStatus()
    }

    private val speechLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                val safe = JSONObject.quote(spoken)
                runOnUiThread {
                    webView.evaluateJavascript("window.onNativeVoiceResult && window.onNativeVoiceResult($safe);", null)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Allow gently waking locked screen when triggered by bedtime alarm
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        webView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.mediaPlaybackRequiresUserGesture = false
            overScrollMode = WebView.OVER_SCROLL_NEVER
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    notifyWebPermissionStatus()
                    pendingStageFromIntent?.let { stage ->
                        pendingStageFromIntent = null
                        dispatchStageToWeb(stage)
                    }
                }
            }
            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
        }

        setContentView(webView)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        // Request Android 13+ notification permission politely on first launch
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // Ensure default schedule is armed
        AlarmScheduler.scheduleAllForNextNight(this)

        handleLaunchIntent(intent)
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val stage = intent?.getStringExtra(AlarmScheduler.EXTRA_STAGE)
        if (!stage.isNullOrBlank()) {
            pendingStageFromIntent = stage
            if (::webView.isInitialized) {
                dispatchStageToWeb(stage)
            }
        }
    }

    private fun dispatchStageToWeb(stage: String) {
        val safe = JSONObject.quote(stage)
        runOnUiThread {
            webView.evaluateJavascript("window.onNativeAlarmTrigger && window.onNativeAlarmTrigger($safe);", null)
        }
    }

    override fun onResume() {
        super.onResume()
        notifyWebPermissionStatus()
        if (shakeResumeEnabled) {
            accelerometer?.let {
                sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    private fun notifyWebPermissionStatus() {
        if (!::webView.isInitialized) return
        val status = JSONObject().apply {
            put("brand", PermissionHelper.getBrandKey())
            put("device", PermissionHelper.getDeviceLabel())
            put("notif", PermissionHelper.isNotificationEnabled(this@MainActivity))
            put("exactAlarm", PermissionHelper.isExactAlarmAllowed(this@MainActivity))
            put("battery", PermissionHelper.isBatteryOptimizationIgnored(this@MainActivity))
            put("noisePlaying", SleepAudioService.isNoisePlaying)
            put("voicePlaying", SleepAudioService.isVoicePlaying)
            put("voiceMode", SleepAudioService.activeVoiceMode)
            put("remainingSec", SleepAudioService.remainingSeconds)
        }.toString()
        runOnUiThread {
            webView.evaluateJavascript("window.onNativeStateSync && window.onNativeStateSync($status);", null)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!shakeResumeEnabled || event == null) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val gForce = sqrt((x * x + y * y + z * z).toDouble()) / SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()
        if (gForce > 1.85 && now - lastShakeTime > 3000L) {
            lastShakeTime = now
            vibrateGentle(90)
            val svc = Intent(this, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_QUICK_RESUME
            }
            ContextCompat.startForegroundService(this, svc)
            runOnUiThread {
                Toast.makeText(this, "已轻摇续播 15 分钟柔和白噪音", Toast.LENGTH_SHORT).show()
                notifyWebPermissionStatus()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun vibrateGentle(durationMs: Long) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            vibrator.vibrate(VibrationEffect.createOneShot(durationMs, 65))
        } catch (e: Exception) {
        }
    }

    inner class AndroidBridge {

        @JavascriptInterface
        fun saveSchedule(enabled: Boolean, weekdayTime: String, weekendTime: String) {
            AlarmScheduler.saveSchedule(this@MainActivity, enabled, weekdayTime, weekendTime)
            runOnUiThread {
                val msg = if (enabled) "已开启准点提醒（工作日 $weekdayTime · 周末 $weekendTime）" else "已暂停夜间提醒"
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun snooze(minutes: Int) {
            AlarmScheduler.snoozeRoutine(this@MainActivity, minutes)
            runOnUiThread {
                Toast.makeText(this@MainActivity, "已顺延 $minutes 分钟，不着急", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun setSkipTonight(skip: Boolean) {
            AlarmScheduler.setSkipTonight(this@MainActivity, skip)
            runOnUiThread {
                val msg = if (skip) "今晚放过自己，已取消今晚提醒" else "已恢复今晚睡前提醒"
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun setMorningReminder(enabled: Boolean) {
            AlarmScheduler.scheduleMorningReminder(this@MainActivity, enabled)
        }

        @JavascriptInterface
        fun testRealAlarm(seconds: Int, stage: String) {
            AlarmScheduler.scheduleTestAlarm(this@MainActivity, seconds, stage)
            runOnUiThread {
                Toast.makeText(
                    this@MainActivity,
                    "已设定 ${seconds} 秒后真机提醒，现在可以锁屏测试效果",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        @JavascriptInterface
        fun startNoise(rain: Float, fire: Float, wind: Float, train: Float, drone: Float, timerMinutes: Int) {
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_START_PLAY
                putExtra("rain", rain)
                putExtra("fire", fire)
                putExtra("wind", wind)
                putExtra("train", train)
                putExtra("drone", drone)
                putExtra("timer_minutes", timerMinutes)
            }
            ContextCompat.startForegroundService(this@MainActivity, svc)
        }

        @JavascriptInterface
        fun updateMix(rain: Float, fire: Float, wind: Float, train: Float, drone: Float) {
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_UPDATE_MIX
                putExtra("rain", rain)
                putExtra("fire", fire)
                putExtra("wind", wind)
                putExtra("train", train)
                putExtra("drone", drone)
            }
            startService(svc)
        }

        @JavascriptInterface
        fun setFadeTimerSeconds(seconds: Int) {
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_SET_TIMER
                putExtra("seconds", seconds)
            }
            startService(svc)
        }

        @JavascriptInterface
        fun startVoiceGuide(mode: String) {
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_START_VOICE
                putExtra("mode", mode)
            }
            ContextCompat.startForegroundService(this@MainActivity, svc)
        }

        @JavascriptInterface
        fun stopVoiceGuide() {
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_STOP_VOICE
            }
            startService(svc)
        }

        @JavascriptInterface
        fun stopAllAudio() {
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_STOP_PLAY
            }
            startService(svc)
        }

        @JavascriptInterface
        fun quickResume15Min() {
            vibrateGentle(80)
            val svc = Intent(this@MainActivity, SleepAudioService::class.java).apply {
                action = SleepAudioService.ACTION_QUICK_RESUME
            }
            ContextCompat.startForegroundService(this@MainActivity, svc)
        }

        @JavascriptInterface
        fun getAudioStateJson(): String {
            return JSONObject().apply {
                put("noisePlaying", SleepAudioService.isNoisePlaying)
                put("voicePlaying", SleepAudioService.isVoicePlaying)
                put("voiceMode", SleepAudioService.activeVoiceMode)
                put("remainingSec", SleepAudioService.remainingSeconds)
                put("brand", PermissionHelper.getBrandKey())
                put("device", PermissionHelper.getDeviceLabel())
                put("notif", PermissionHelper.isNotificationEnabled(this@MainActivity))
                put("exactAlarm", PermissionHelper.isExactAlarmAllowed(this@MainActivity))
                put("battery", PermissionHelper.isBatteryOptimizationIgnored(this@MainActivity))
            }.toString()
        }

        @JavascriptInterface
        fun setDimScreen(dim: Boolean) {
            runOnUiThread {
                val lp = window.attributes
                lp.screenBrightness = if (dim) 0.04f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = lp
                if (dim) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        @JavascriptInterface
        fun setShakeResume(enabled: Boolean) {
            shakeResumeEnabled = enabled
            runOnUiThread {
                if (enabled) {
                    accelerometer?.let {
                        sensorManager?.registerListener(this@MainActivity, it, SensorManager.SENSOR_DELAY_UI)
                    }
                } else {
                    sensorManager?.unregisterListener(this@MainActivity)
                }
            }
        }

        @JavascriptInterface
        fun haptic(durationMs: Int) {
            vibrateGentle(durationMs.toLong().coerceIn(20L, 400L))
        }

        @JavascriptInterface
        fun startVoiceInput() {
            runOnUiThread {
                try {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.CHINA.toString())
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "说出你脑子里的待办或烦心事…")
                    }
                    speechLauncher.launch(intent)
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "当前手机未安装系统语音输入服务，请直接打字寄存", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun openPermission(type: String) {
            runOnUiThread {
                when (type) {
                    "notif" -> PermissionHelper.openNotificationSettings(this@MainActivity)
                    "alarm" -> PermissionHelper.openExactAlarmSettings(this@MainActivity)
                    "battery" -> PermissionHelper.openBatteryOptimizationSettings(this@MainActivity)
                    "fullscreen" -> PermissionHelper.openFullScreenIntentSettings(this@MainActivity)
                    "autostart" -> PermissionHelper.openOemAutoStartSettings(this@MainActivity)
                    else -> PermissionHelper.openAppDetails(this@MainActivity)
                }
            }
        }
    }
}
