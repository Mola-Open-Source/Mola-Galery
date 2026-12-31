package id.mola.galery.data

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import id.mola.galery.MainActivity
import id.mola.galery.MediaViewerActivity
import id.mola.galery.R
import id.mola.galery.model.MediaItem
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread

enum class ScheduledReminderAction {
    NOTIFICATION,
    RING
}

data class ScheduledReminderDefaults(
    val standardOffsetsMinutes: Set<Long>,
    val customEnabled: Boolean,
    val customAmount: Int,
    val customUnit: Int,
    val action: ScheduledReminderAction
) {
    fun offsetsMinutes(): List<Long> {
        val customOffset = if (customEnabled) {
            customAmount.toLong() * when (customUnit) {
                0 -> 1L
                1 -> 60L
                else -> 24L * 60L
            }
        } else {
            null
        }
        return (standardOffsetsMinutes + listOfNotNull(customOffset))
            .distinct()
            .sortedDescending()
    }
}

data class ScheduledReminderDraft(
    val message: String,
    val eventMillis: Long,
    val offsetsMinutes: List<Long>,
    val repeatYearly: Boolean,
    val action: ScheduledReminderAction
)

data class ScheduledReminder(
    val id: String,
    val uriString: String,
    val message: String,
    val eventMillis: Long,
    val offsetsMinutes: List<Long>,
    val repeatYearly: Boolean,
    val action: ScheduledReminderAction,
    val name: String,
    val video: Boolean,
    val timestampSeconds: Long,
    val album: String,
    val durationMs: Long,
    val widthPx: Int,
    val heightPx: Int,
    val modifiedSeconds: Long,
    val sizeBytes: Long,
    val snoozeUntilMillis: Long = 0L,
    val firedKeys: Set<String> = emptySet()
) {
    fun mediaItem(): MediaItem = MediaItem(
        uri = Uri.parse(uriString),
        name = name,
        timestampSeconds = timestampSeconds,
        video = video,
        durationMs = durationMs,
        album = album,
        widthPx = widthPx,
        heightPx = heightPx,
        modifiedSeconds = modifiedSeconds,
        sizeBytes = sizeBytes
    )

    fun triggerMillis(offsetMinutes: Long): Long {
        if (offsetMinutes % (24L * 60L) != 0L) {
            return eventMillis - offsetMinutes * 60_000L
        }
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = eventMillis
        calendar.add(Calendar.DAY_OF_YEAR, -(offsetMinutes / (24L * 60L)).toInt())
        return calendar.timeInMillis
    }

    fun nextTriggerMillis(nowMillis: Long = System.currentTimeMillis()): Long? {
        val triggers = offsetsMinutes.map { triggerMillis(it) } +
            listOfNotNull(snoozeUntilMillis.takeIf { it > 0L })
        return triggers.filter { it > nowMillis }.minOrNull()
            ?: triggers.maxOrNull()
    }

    fun firedKey(offsetMinutes: Long): String = "$eventMillis:$offsetMinutes"
}

object ScheduledReminders {
    const val ACTION_FIRE = "id.mola.galery.scheduled.FIRE"
    const val ACTION_OPEN = "id.mola.galery.scheduled.OPEN"
    const val ACTION_SNOOZE = "id.mola.galery.scheduled.SNOOZE"
    const val ACTION_DONE = "id.mola.galery.scheduled.DONE"
    const val ACTION_DISMISS = "id.mola.galery.scheduled.DISMISS"
    const val ACTION_STOP = "id.mola.galery.scheduled.STOP"
    const val EXTRA_ID = "scheduled_id"
    const val EXTRA_OFFSET = "scheduled_offset"
    const val EXTRA_KIND = "scheduled_kind"

    private const val PREFS_NAME = "mola_scheduled"
    private const val KEY_SCHEDULES = "schedules"
    private const val KEY_DEFAULT_OFFSETS = "default_offsets"
    private const val KEY_DEFAULT_CUSTOM_ENABLED = "default_custom_enabled"
    private const val KEY_DEFAULT_CUSTOM_AMOUNT = "default_custom_amount"
    private const val KEY_DEFAULT_CUSTOM_UNIT = "default_custom_unit"
    private const val KEY_DEFAULT_ACTION = "default_action"
    private const val CHANNEL_ID = "mola_scheduled_reminders"
    private const val RING_CHANNEL_ID = "mola_scheduled_ringing_reminders"
    private const val RING_TIMEOUT_MS = 120_000L
    private const val SNOOZE_MS = 60L * 60L * 1000L

    fun loadDefaults(context: Context): ScheduledReminderDefaults {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val standardOffsets = setOf(7L * 24L * 60L, 3L * 24L * 60L, 24L * 60L, 0L)
        val savedOffsets = prefs.getString(KEY_DEFAULT_OFFSETS, null)
            ?.split(',')
            ?.mapNotNull { it.toLongOrNull() }
            ?.filter { it in standardOffsets }
            ?.toSet()
        val customEnabled = prefs.getBoolean(KEY_DEFAULT_CUSTOM_ENABLED, false)
        val offsets = savedOffsets ?: setOf(24L * 60L, 0L)
        val customUnit = prefs.getInt(KEY_DEFAULT_CUSTOM_UNIT, 2).coerceIn(0, 2)
        val maxAmount = if (customUnit == 2) 365 else 999
        return ScheduledReminderDefaults(
            standardOffsetsMinutes = if (offsets.isEmpty() && !customEnabled) {
                setOf(24L * 60L, 0L)
            } else {
                offsets
            },
            customEnabled = customEnabled,
            customAmount = prefs.getInt(KEY_DEFAULT_CUSTOM_AMOUNT, 2)
                .coerceIn(1, maxAmount),
            customUnit = customUnit,
            action = runCatching {
                ScheduledReminderAction.valueOf(
                    prefs.getString(KEY_DEFAULT_ACTION, null).orEmpty()
                )
            }.getOrDefault(ScheduledReminderAction.NOTIFICATION)
        )
    }

    fun saveDefaults(context: Context, defaults: ScheduledReminderDefaults) {
        val standardOffsets = setOf(7L * 24L * 60L, 3L * 24L * 60L, 24L * 60L, 0L)
        val offsets = defaults.standardOffsetsMinutes.filter { it in standardOffsets }.toSet()
        val customUnit = defaults.customUnit.coerceIn(0, 2)
        val maxAmount = if (customUnit == 2) 365 else 999
        val safeDefaults = defaults.copy(
            standardOffsetsMinutes = if (offsets.isEmpty() && !defaults.customEnabled) {
                setOf(24L * 60L, 0L)
            } else {
                offsets
            },
            customAmount = defaults.customAmount.coerceIn(1, maxAmount),
            customUnit = customUnit
        )
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(
                KEY_DEFAULT_OFFSETS,
                safeDefaults.standardOffsetsMinutes.sortedDescending().joinToString(",")
            )
            .putBoolean(KEY_DEFAULT_CUSTOM_ENABLED, safeDefaults.customEnabled)
            .putInt(KEY_DEFAULT_CUSTOM_AMOUNT, safeDefaults.customAmount)
            .putInt(KEY_DEFAULT_CUSTOM_UNIT, safeDefaults.customUnit)
            .putString(KEY_DEFAULT_ACTION, safeDefaults.action.name)
            .apply()
    }

    @Synchronized
    fun load(context: Context): List<ScheduledReminder> {
        val now = System.currentTimeMillis()
        val raw = loadRaw(context)
        val normalized = raw.mapNotNull { schedule ->
            when {
                schedule.repeatYearly && schedule.eventMillis < now - 36L * 60L * 60L * 1000L -> {
                    var event = schedule.eventMillis
                    while (event < now - 36L * 60L * 60L * 1000L) {
                        event = addOneYear(event)
                    }
                    schedule.copy(
                        eventMillis = event,
                        snoozeUntilMillis = 0L,
                        firedKeys = emptySet()
                    )
                }
                !schedule.repeatYearly &&
                    schedule.eventMillis < now - 7L * 24L * 60L * 60L * 1000L &&
                    schedule.snoozeUntilMillis <= now -> null
                else -> schedule
            }
        }
        if (normalized != raw) {
            raw.filter { old -> normalized.none { it.id == old.id } }
                .forEach { cancel(context, it) }
            saveAll(context, normalized)
            normalized.forEach { schedule(context, it) }
        }
        return normalized.sortedBy { it.nextTriggerMillis(now) ?: it.eventMillis }
    }

    @Synchronized
    fun upsert(
        context: Context,
        item: MediaItem,
        draft: ScheduledReminderDraft
    ): ScheduledReminder {
        val schedules = loadRaw(context).toMutableList()
        val existing = schedules.firstOrNull { it.uriString == item.uriString }
        if (existing != null) cancel(context, existing)
        val offsets = draft.offsetsMinutes
            .map { it.coerceIn(0L, 365L * 24L * 60L) }
            .distinct()
            .sortedDescending()
        val keepFired = existing != null &&
            existing.eventMillis == draft.eventMillis &&
            existing.offsetsMinutes == offsets
        val saved = ScheduledReminder(
            id = existing?.id ?: UUID.randomUUID().toString(),
            uriString = item.uriString,
            message = draft.message.trim().ifBlank { displayMolaName(item.name) },
            eventMillis = draft.eventMillis,
            offsetsMinutes = offsets,
            repeatYearly = draft.repeatYearly,
            action = draft.action,
            name = item.name,
            video = item.video,
            timestampSeconds = item.timestampSeconds,
            album = item.album,
            durationMs = item.durationMs,
            widthPx = item.widthPx,
            heightPx = item.heightPx,
            modifiedSeconds = item.modifiedSeconds,
            sizeBytes = item.sizeBytes,
            snoozeUntilMillis = if (keepFired) existing?.snoozeUntilMillis ?: 0L else 0L,
            firedKeys = if (keepFired) existing?.firedKeys ?: emptySet() else emptySet()
        )
        schedules.removeAll { it.id == saved.id || it.uriString == saved.uriString }
        schedules += saved
        saveAll(context, schedules)
        schedule(context, saved)
        return saved
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        val schedules = loadRaw(context)
        schedules.firstOrNull { it.id == id }?.let { cancel(context, it) }
        cancelNotification(context, id)
        saveAll(context, schedules.filterNot { it.id == id })
    }

    @Synchronized
    fun complete(context: Context, id: String) {
        val schedules = loadRaw(context).toMutableList()
        val current = schedules.firstOrNull { it.id == id } ?: return
        cancel(context, current)
        cancelNotification(context, id)
        schedules.removeAll { it.id == id }
        if (current.repeatYearly) {
            var event = addOneYear(current.eventMillis)
            val now = System.currentTimeMillis()
            while (event <= now) event = addOneYear(event)
            val next = current.copy(
                eventMillis = event,
                snoozeUntilMillis = 0L,
                firedKeys = emptySet()
            )
            schedules += next
            saveAll(context, schedules)
            schedule(context, next)
        } else {
            saveAll(context, schedules)
        }
    }

    @Synchronized
    fun snooze(context: Context, id: String) {
        val schedules = loadRaw(context).toMutableList()
        val current = schedules.firstOrNull { it.id == id } ?: return
        cancelNotification(context, id)
        cancelStop(context, current)
        val updated = current.copy(
            snoozeUntilMillis = System.currentTimeMillis() + SNOOZE_MS
        )
        schedules.removeAll { it.id == id }
        schedules += updated
        saveAll(context, schedules)
        schedule(context, updated)
    }

    @Synchronized
    fun rescheduleAll(context: Context) {
        load(context).forEach { schedule(context, it, catchUp = true) }
    }

    fun schedule(
        context: Context,
        reminder: ScheduledReminder,
        catchUp: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        reminder.offsetsMinutes.forEach { offset ->
            if (reminder.firedKey(offset) in reminder.firedKeys) return@forEach
            val trigger = reminder.triggerMillis(offset)
            when {
                trigger > now -> scheduleOne(context, reminder, trigger, offset, "reminder")
                catchUp &&
                    trigger >= now - 24L * 60L * 60L * 1000L &&
                    reminder.eventMillis >= now - 24L * 60L * 60L * 1000L ->
                    scheduleOne(context, reminder, now + 5_000L, offset, "reminder")
            }
        }
        if (reminder.snoozeUntilMillis > now) {
            scheduleOne(context, reminder, reminder.snoozeUntilMillis, -1L, "snooze")
        }
    }

    fun cancel(context: Context, reminder: ScheduledReminder) {
        reminder.offsetsMinutes.forEach { offset ->
            cancelOne(context, reminder, offset, "reminder")
            cancelOne(context, reminder, offset, "stop")
        }
        cancelOne(context, reminder, -1L, "snooze")
        cancelOne(context, reminder, -1L, "stop")
    }

    fun cancelStop(context: Context, reminder: ScheduledReminder) {
        reminder.offsetsMinutes.forEach { offset ->
            cancelOne(context, reminder, offset, "stop")
        }
        cancelOne(context, reminder, -1L, "stop")
    }

    fun cancelNotification(context: Context, id: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(notificationId(id))
        }
    }

    fun isProtected(context: Context, uriString: String): Boolean {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "mola-vault") return true
        val hidden = context.getSharedPreferences("mola", Context.MODE_PRIVATE)
            .getStringSet("hidden", emptySet()).orEmpty()
        if (uriString in hidden) return true
        if (uri.scheme != "content") return false
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.IS_TRASHED),
                null,
                null,
                null
            )?.use { cursor ->
                cursor.moveToFirst() && !cursor.isNull(0) && cursor.getInt(0) != 0
            } ?: false
        }.getOrDefault(false)
    }

    fun mediaExists(context: Context, uriString: String): Boolean {
        val uri = Uri.parse(uriString)
        if (uri.scheme != "content") return true
        val hasFullAccess = listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        ).any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (!hasFullAccess) return true
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null
            )?.use { it.moveToFirst() } ?: false
        }.getOrDefault(true)
    }

    fun markFired(context: Context, id: String, offsetMinutes: Long): ScheduledReminder? {
        synchronized(this) {
            val schedules = loadRaw(context).toMutableList()
            val current = schedules.firstOrNull { it.id == id } ?: return null
            val updated = if (offsetMinutes >= 0L) {
                current.copy(
                    firedKeys = current.firedKeys + current.firedKey(offsetMinutes)
                )
            } else {
                current.copy(snoozeUntilMillis = 0L)
            }
            schedules.removeAll { it.id == id }
            schedules += updated
            saveAll(context, schedules)
            return updated
        }
    }

    fun showNotification(
        context: Context,
        reminder: ScheduledReminder,
        offsetMinutes: Long
    ) {
        ensureChannels(context)
        val protected = isProtected(context, reminder.uriString)
        val title = if (protected) "Scheduled reminder" else reminder.message
        val eventText = SimpleDateFormat("EEE, d MMM yyyy · HH.mm", Locale.US)
            .format(Date(reminder.eventMillis))
        val text = if (protected) {
            "Open Mola Galery to view it."
        } else {
            when {
                offsetMinutes < 0L -> "Snoozed reminder · $eventText"
                offsetMinutes == 0L -> "Today · $eventText"
                offsetMinutes % (24L * 60L) == 0L -> {
                    val days = offsetMinutes / (24L * 60L)
                    "$days day${if (days == 1L) "" else "s"} to go · $eventText"
                }
                offsetMinutes % 60L == 0L -> {
                    val hours = offsetMinutes / 60L
                    "$hours hour${if (hours == 1L) "" else "s"} to go · $eventText"
                }
                else -> "$offsetMinutes minutes to go · $eventText"
            }
        }
        val ring = reminder.action == ScheduledReminderAction.RING
        val builder = NotificationCompat.Builder(
            context,
            if (ring) RING_CHANNEL_ID else CHANNEL_ID
        )
            .setSmallIcon(R.drawable.ic_stat_mola)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setCategory(
                if (ring) NotificationCompat.CATEGORY_ALARM
                else NotificationCompat.CATEGORY_REMINDER
            )
            .setPriority(
                if (ring) NotificationCompat.PRIORITY_MAX
                else NotificationCompat.PRIORITY_HIGH
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(actionPendingIntent(context, reminder, offsetMinutes, ACTION_OPEN))
            .setDeleteIntent(actionPendingIntent(context, reminder, offsetMinutes, ACTION_DISMISS))
            .addAction(
                android.R.drawable.ic_lock_idle_alarm,
                "Snooze 1 hour",
                actionPendingIntent(context, reminder, offsetMinutes, ACTION_SNOOZE)
            )
            .addAction(
                android.R.drawable.checkbox_on_background,
                "Done",
                actionPendingIntent(context, reminder, offsetMinutes, ACTION_DONE)
            )
        if (!protected) {
            loadThumbnail(context, Uri.parse(reminder.uriString))?.let { bitmap ->
                builder.setLargeIcon(bitmap)
                builder.setStyle(
                    NotificationCompat.BigPictureStyle()
                        .bigPicture(bitmap)
                        .bigLargeIcon(null as Bitmap?)
                        .setSummaryText(text)
                )
            }
        }
        val notification = builder.build()
        if (ring) {
            notification.flags = notification.flags or
                android.app.Notification.FLAG_INSISTENT or
                android.app.Notification.FLAG_ONGOING_EVENT
        }
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(notificationId(reminder.id), notification)
        }
        if (ring) {
            scheduleOne(
                context,
                reminder,
                System.currentTimeMillis() + RING_TIMEOUT_MS,
                offsetMinutes,
                "stop"
            )
        }
    }

    fun addOneYear(millis: Long): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = millis
        val month = calendar.get(Calendar.MONTH)
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        calendar.add(Calendar.YEAR, 1)
        if (calendar.get(Calendar.MONTH) != month) {
            calendar.set(Calendar.DAY_OF_MONTH, 1)
            calendar.add(Calendar.DAY_OF_MONTH, -1)
        } else {
            val maxDay = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            calendar.set(Calendar.DAY_OF_MONTH, minOf(day, maxDay))
        }
        return calendar.timeInMillis
    }

    private fun scheduleOne(
        context: Context,
        reminder: ScheduledReminder,
        triggerMillis: Long,
        offsetMinutes: Long,
        kind: String
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = alarmPendingIntent(context, reminder, offsetMinutes, kind)
        runCatching {
            if (reminder.action == ScheduledReminderAction.RING && kind != "stop") {
                val showIntent = PendingIntent.getActivity(
                    context,
                    requestCode(reminder.id, "show", offsetMinutes),
                    Intent(context, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.setAlarmClock(
                    AlarmManager.AlarmClockInfo(triggerMillis, showIntent),
                    pendingIntent
                )
            } else if (Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerMillis,
                    pendingIntent
                )
            }
        }.recoverCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerMillis,
                pendingIntent
            )
        }
    }

    private fun cancelOne(
        context: Context,
        reminder: ScheduledReminder,
        offsetMinutes: Long,
        kind: String
    ) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            alarmManager.cancel(alarmPendingIntent(context, reminder, offsetMinutes, kind))
        }
    }

    private fun alarmPendingIntent(
        context: Context,
        reminder: ScheduledReminder,
        offsetMinutes: Long,
        kind: String
    ): PendingIntent {
        val intent = Intent(context, ScheduledReminderReceiver::class.java).apply {
            action = if (kind == "stop") ACTION_STOP else ACTION_FIRE
            data = Uri.parse("mola-scheduled://${reminder.id}/$kind/$offsetMinutes")
            putExtra(EXTRA_ID, reminder.id)
            putExtra(EXTRA_OFFSET, offsetMinutes)
            putExtra(EXTRA_KIND, kind)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(reminder.id, kind, offsetMinutes),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionPendingIntent(
        context: Context,
        reminder: ScheduledReminder,
        offsetMinutes: Long,
        action: String
    ): PendingIntent {
        val intent = Intent(context, ScheduledReminderReceiver::class.java).apply {
            this.action = action
            data = Uri.parse("mola-scheduled://${reminder.id}/action/$action/$offsetMinutes")
            putExtra(EXTRA_ID, reminder.id)
            putExtra(EXTRA_OFFSET, offsetMinutes)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(reminder.id, action, offsetMinutes),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun requestCode(id: String, kind: String, offsetMinutes: Long): Int {
        var result = id.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + offsetMinutes.hashCode()
        return result and Int.MAX_VALUE
    }

    private fun notificationId(id: String): Int =
        620_000 + (id.hashCode() and 0x3FFFF)

    private fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val normal = NotificationChannel(
            CHANNEL_ID,
            "Scheduled reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Reminders for scheduled photos and videos"
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
        }
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val ring = NotificationChannel(
            RING_CHANNEL_ID,
            "Ringing scheduled reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Scheduled reminders that ring until opened, snoozed, or done"
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 700L, 350L, 700L, 350L, 700L)
            setBypassDnd(false)
            if (alarmSound != null) {
                setSound(
                    alarmSound,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
        }
        manager.createNotificationChannels(listOf(normal, ring))
    }

    private fun loadThumbnail(context: Context, uri: Uri): Bitmap? {
        if (uri.scheme != "content") return null
        return runCatching {
            context.contentResolver.loadThumbnail(uri, Size(512, 512), null)
        }.getOrNull()
    }

    private fun loadRaw(context: Context): List<ScheduledReminder> {
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SCHEDULES, null)
            ?: return emptyList()
        return runCatching {
            val array = JSONArray(stored)
            List(array.length()) { index ->
                val item = array.getJSONObject(index)
                val offsetsArray = item.optJSONArray("offsets") ?: JSONArray()
                val firedArray = item.optJSONArray("fired") ?: JSONArray()
                ScheduledReminder(
                    id = item.getString("id"),
                    uriString = item.getString("uri"),
                    message = item.optString("message"),
                    eventMillis = item.getLong("event"),
                    offsetsMinutes = List(offsetsArray.length()) {
                        offsetsArray.getLong(it)
                    },
                    repeatYearly = item.optBoolean("repeatYearly"),
                    action = runCatching {
                        ScheduledReminderAction.valueOf(item.optString("action"))
                    }.getOrDefault(ScheduledReminderAction.NOTIFICATION),
                    name = item.optString("name"),
                    video = item.optBoolean("video"),
                    timestampSeconds = item.optLong("timestamp"),
                    album = item.optString("album"),
                    durationMs = item.optLong("duration"),
                    widthPx = item.optInt("width"),
                    heightPx = item.optInt("height"),
                    modifiedSeconds = item.optLong("modified"),
                    sizeBytes = item.optLong("size"),
                    snoozeUntilMillis = item.optLong("snooze"),
                    firedKeys = List(firedArray.length()) {
                        firedArray.getString(it)
                    }.toSet()
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun saveAll(context: Context, schedules: List<ScheduledReminder>) {
        val array = JSONArray()
        schedules.forEach { schedule ->
            array.put(
                JSONObject()
                    .put("id", schedule.id)
                    .put("uri", schedule.uriString)
                    .put("message", schedule.message)
                    .put("event", schedule.eventMillis)
                    .put("offsets", JSONArray(schedule.offsetsMinutes))
                    .put("repeatYearly", schedule.repeatYearly)
                    .put("action", schedule.action.name)
                    .put("name", schedule.name)
                    .put("video", schedule.video)
                    .put("timestamp", schedule.timestampSeconds)
                    .put("album", schedule.album)
                    .put("duration", schedule.durationMs)
                    .put("width", schedule.widthPx)
                    .put("height", schedule.heightPx)
                    .put("modified", schedule.modifiedSeconds)
                    .put("size", schedule.sizeBytes)
                    .put("snooze", schedule.snoozeUntilMillis)
                    .put("fired", JSONArray(schedule.firedKeys.toList()))
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SCHEDULES, array.toString())
            .apply()
    }
}

class ScheduledReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(ScheduledReminders.EXTRA_ID) ?: return
        val offset = intent.getLongExtra(ScheduledReminders.EXTRA_OFFSET, 0L)
        when (intent.action) {
            ScheduledReminders.ACTION_STOP,
            ScheduledReminders.ACTION_DISMISS -> {
                ScheduledReminders.cancelNotification(context, id)
            }
            ScheduledReminders.ACTION_SNOOZE -> {
                ScheduledReminders.snooze(context, id)
            }
            ScheduledReminders.ACTION_DONE -> {
                ScheduledReminders.complete(context, id)
            }
            ScheduledReminders.ACTION_OPEN -> {
                val reminder = ScheduledReminders.load(context)
                    .firstOrNull { it.id == id }
                ScheduledReminders.cancelNotification(context, id)
                if (reminder != null) ScheduledReminders.cancelStop(context, reminder)
                val protected = reminder == null ||
                    ScheduledReminders.isProtected(context, reminder.uriString)
                val openIntent = if (protected) {
                    Intent(context, MainActivity::class.java)
                } else {
                    Intent(context, MediaViewerActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        setDataAndType(
                            Uri.parse(reminder.uriString),
                            if (reminder.video) "video/*" else "image/*"
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }.apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
                runCatching { context.startActivity(openIntent) }
            }
            ScheduledReminders.ACTION_FIRE -> {
                val pendingResult = goAsync()
                thread(name = "mola-scheduled-reminder") {
                    try {
                        val current = ScheduledReminders.load(context)
                            .firstOrNull { it.id == id }
                        if (current == null) return@thread
                        if (!ScheduledReminders.mediaExists(context, current.uriString)) {
                            ScheduledReminders.delete(context, id)
                            return@thread
                        }
                        val fired = ScheduledReminders.markFired(context, id, offset)
                            ?: return@thread
                        ScheduledReminders.showNotification(context, fired, offset)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}

class ScheduledReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val pendingResult = goAsync()
                thread(name = "mola-scheduled-reschedule") {
                    try {
                        ScheduledReminders.rescheduleAll(context)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }
}
