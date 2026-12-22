package com.shuiqian.relax

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object AlarmScheduler {

    private const val PREF_NAME = "shuiqian_prefs"
    const val KEY_ENABLED = "alarm_enabled"
    const val KEY_WEEKDAY_TIME = "weekday_time"
    const val KEY_WEEKEND_TIME = "weekend_time"
    const val KEY_SKIP_DATE = "skip_date"

    const val STAGE_PREP = "prep"
    const val STAGE_BED = "bed"
    const val STAGE_SLEEP = "sleep"
    const val STAGE_MORNING = "morning"

    const val EXTRA_STAGE = "extra_stage"

    private const val REQ_PREP = 1001
    private const val REQ_BED = 1002
    private const val REQ_SLEEP = 1003
    private const val REQ_MORNING = 1004
    private const val REQ_TEST = 1099

    fun saveSchedule(context: Context, enabled: Boolean, weekdayTime: String, weekendTime: String) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putString(KEY_WEEKDAY_TIME, weekdayTime)
            .putString(KEY_WEEKEND_TIME, weekendTime)
            .apply()
        if (enabled) {
            scheduleAllForNextNight(context)
        } else {
            cancelAll(context)
        }
    }

    fun getScheduleConfig(context: Context): Triple<Boolean, String, String> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, true)
        val weekday = prefs.getString(KEY_WEEKDAY_TIME, "22:30") ?: "22:30"
        val weekend = prefs.getString(KEY_WEEKEND_TIME, "23:30") ?: "23:30"
        return Triple(enabled, weekday, weekend)
    }

    fun setSkipTonight(context: Context, skip: Boolean) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val todayKey = getTodayDateKey()
        prefs.edit().putString(KEY_SKIP_DATE, if (skip) todayKey else "").apply()
        if (skip) {
            cancelNightAlarms(context)
        } else {
            scheduleAllForNextNight(context)
        }
    }

    fun isSkippingTonight(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SKIP_DATE, "") == getTodayDateKey()
    }

    private fun getTodayDateKey(): String {
        val cal = Calendar.getInstance()
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.MONTH) + 1}-${cal.get(Calendar.DAY_OF_MONTH)}"
    }

    fun scheduleAllForNextNight(context: Context) {
        val (enabled, weekdayTime, weekendTime) = getScheduleConfig(context)
        if (!enabled) return

        val now = Calendar.getInstance()
        val target = Calendar.getInstance()
        val isWeekend = isWeekendDay(target)
        val timeStr = if (isWeekend) weekendTime else weekdayTime
        val parts = timeStr.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull() ?: 22
        val minute = parts.getOrNull(1)?.toIntOrNull() ?: 30

        target.set(Calendar.HOUR_OF_DAY, hour)
        target.set(Calendar.MINUTE, minute)
        target.set(Calendar.SECOND, 0)
        target.set(Calendar.MILLISECOND, 0)

        // If today's prep time already passed by more than 35 minutes, or skipping tonight, move to tomorrow
        val passedThreshold = Calendar.getInstance().apply { add(Calendar.MINUTE, -35) }
        if (target.before(passedThreshold) || isSkippingTonight(context)) {
            target.add(Calendar.DAY_OF_YEAR, 1)
            val nextTimeStr = if (isWeekendDay(target)) weekendTime else weekdayTime
            val nextParts = nextTimeStr.split(":")
            target.set(Calendar.HOUR_OF_DAY, nextParts.getOrNull(0)?.toIntOrNull() ?: 22)
            target.set(Calendar.MINUTE, nextParts.getOrNull(1)?.toIntOrNull() ?: 30)
        }

        val prepTimeMs = target.timeInMillis
        val bedTimeMs = prepTimeMs + 20 * 60 * 1000L
        val sleepTimeMs = prepTimeMs + 30 * 60 * 1000L
        val nowMs = now.timeInMillis

        if (prepTimeMs > nowMs) {
            scheduleExact(context, REQ_PREP, STAGE_PREP, prepTimeMs)
        }
        if (bedTimeMs > nowMs) {
            scheduleExact(context, REQ_BED, STAGE_BED, bedTimeMs)
        }
        if (sleepTimeMs > nowMs) {
            scheduleExact(context, REQ_SLEEP, STAGE_SLEEP, sleepTimeMs)
        }
    }

    fun snoozeRoutine(context: Context, delayMinutes: Int) {
        val nowMs = System.currentTimeMillis()
        val prepMs = nowMs + delayMinutes * 60 * 1000L
        scheduleExact(context, REQ_PREP, STAGE_PREP, prepMs)
        scheduleExact(context, REQ_BED, STAGE_BED, prepMs + 20 * 60 * 1000L)
        scheduleExact(context, REQ_SLEEP, STAGE_SLEEP, prepMs + 30 * 60 * 1000L)
    }

    fun scheduleMorningReminder(context: Context, enabled: Boolean) {
        if (!enabled) {
            cancelByCode(context, REQ_MORNING, STAGE_MORNING)
            return
        }
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 8)
            set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        scheduleExact(context, REQ_MORNING, STAGE_MORNING, cal.timeInMillis)
    }

    fun scheduleTestAlarm(context: Context, delaySeconds: Int, stage: String = STAGE_PREP) {
        val triggerMs = System.currentTimeMillis() + delaySeconds * 1000L
        scheduleExact(context, REQ_TEST, stage, triggerMs)
    }

    private fun isWeekendDay(cal: Calendar): Boolean {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        return dow == Calendar.FRIDAY || dow == Calendar.SATURDAY
    }

    private fun scheduleExact(context: Context, reqCode: Int, stage: String, triggerAtMillis: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BedtimeAlarmReceiver::class.java).apply {
            putExtra(EXTRA_STAGE, stage)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                }
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    private fun cancelNightAlarms(context: Context) {
        cancelByCode(context, REQ_PREP, STAGE_PREP)
        cancelByCode(context, REQ_BED, STAGE_BED)
        cancelByCode(context, REQ_SLEEP, STAGE_SLEEP)
    }

    fun cancelAll(context: Context) {
        cancelNightAlarms(context)
        cancelByCode(context, REQ_MORNING, STAGE_MORNING)
        cancelByCode(context, REQ_TEST, STAGE_PREP)
    }

    private fun cancelByCode(context: Context, reqCode: Int, stage: String) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, BedtimeAlarmReceiver::class.java).apply {
            putExtra(EXTRA_STAGE, stage)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }
}
