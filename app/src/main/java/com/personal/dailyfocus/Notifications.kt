package com.personal.dailyfocus

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.data.NotificationRecordEntity
import com.personal.dailyfocus.repository.NotificationsRepository
import com.personal.dailyfocus.repository.ReportsRepository
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object NotificationScheduler {
    private const val REQUEST_CODE = 5105

    fun scheduleDailyReminder(context: Context, nowEpoch: Long = System.currentTimeMillis()) {
        val zone = ZoneId.systemDefault()
        val now = java.time.Instant.ofEpochMilli(nowEpoch).atZone(zone)
        var next = now.toLocalDate().atTime(LocalTime.of(5, 0)).atZone(zone)
        if (!next.isAfter(now)) next = next.plusDays(1)

        val intent = Intent(context, DailyReminderReceiver::class.java)
            .setAction(ACTION_DAILY_REMINDER)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), pendingIntent)
    }

    internal fun reminderTimeMillis(date: LocalDate): Long =
        date.atTime(LocalTime.of(5, 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    internal const val ACTION_DAILY_REMINDER = "com.personal.dailyfocus.action.DAILY_REMINDER"
}

object NotificationDelivery {
    fun deliver(context: Context, record: NotificationRecordEntity): Boolean {
        if (!areNotificationsEnabled(context)) return false
        ensureChannel(context)
        val openIntent = Intent(context, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_NOTIFICATION_ID, record.id)
            record.category?.let { putExtra(EXTRA_ACTIVITY_CATEGORY, it) }
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            record.id.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_reports)
            .setContentTitle(record.title)
            .setContentText(record.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(record.message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(record.id.toInt(), notification)
            true
        } catch (exception: SecurityException) {
            Log.w(TAG, "Android denied notification delivery.", exception)
            false
        }
    }

    fun areNotificationsEnabled(context: Context): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        ensureChannel(context)
        return context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL_ID)
            ?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.reports_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.reports_notification_channel_description)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private const val CHANNEL_ID = "daily_activity_updates"
    private const val TAG = "NotificationDelivery"
    const val EXTRA_NOTIFICATION_ID = "notification_record_id"
    const val EXTRA_ACTIVITY_CATEGORY = "notification_activity_category"
}

object NotificationCoordinator {
    suspend fun deliverTaskCompletion(
        context: Context,
        database: DailyFocusDatabase,
        taskId: String,
    ) {
        val repository = NotificationsRepository(database)
        val record = repository.recordTaskCompletion(taskId) ?: return
        deliverAndPersist(context, repository, record)
    }

    internal suspend fun deliverAndPersist(
        context: Context,
        repository: NotificationsRepository,
        record: NotificationRecordEntity,
    ) {
        if (record.status != "created") return
        try {
            val sent = NotificationDelivery.deliver(context, record)
            repository.updateDeliveryStatus(
                record.id,
                if (sent) "sent" else "in_app_only",
                if (sent) System.currentTimeMillis() else null,
            )
        } catch (exception: SecurityException) {
            Log.w(TAG, "Android denied notification delivery; keeping it in the in-app history.", exception)
            repository.updateDeliveryStatus(record.id, "in_app_only")
        }
    }

    private const val TAG = "NotificationCoordinator"
}

class DailyReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NotificationScheduler.ACTION_DAILY_REMINDER) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val application = appContext as DailyFocusApplication
                val database = application.awaitRoomDatabase()
                val date = LocalDate.now()
                ReportsRepository(database).generateDailyTaskReport(date)
                val notifications = NotificationsRepository(database)
                notifications.createDailyNotifications(date, System.currentTimeMillis())
                    .forEach { record ->
                        NotificationCoordinator.deliverAndPersist(appContext, notifications, record)
                    }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.e(TAG, "Could not create the daily activity reminder.", exception)
            } finally {
                try {
                    NotificationScheduler.scheduleDailyReminder(appContext)
                } catch (exception: SecurityException) {
                    Log.e(TAG, "Could not schedule the next daily activity reminder.", exception)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private companion object {
        const val TAG = "DailyReminderReceiver"
    }
}

class NotificationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> try {
                NotificationScheduler.scheduleDailyReminder(context)
            } catch (exception: SecurityException) {
                Log.e(TAG, "Could not restore the daily reminder schedule.", exception)
            }
        }
    }

    private companion object {
        const val TAG = "NotificationBootReceiver"
    }
}
