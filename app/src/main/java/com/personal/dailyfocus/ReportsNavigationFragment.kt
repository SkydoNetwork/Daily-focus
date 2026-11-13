package com.personal.dailyfocus

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.personal.dailyfocus.data.NotificationRecordEntity
import com.personal.dailyfocus.data.ReportRecordEntity
import com.personal.dailyfocus.repository.ActivityCategory
import com.personal.dailyfocus.repository.NotificationsRepository
import com.personal.dailyfocus.repository.ReportsRepository
import java.time.LocalDate
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

class ReportsNavigationFragment : Fragment(R.layout.fragment_reports) {
    private lateinit var permissionButton: Button
    private lateinit var status: TextView
    private lateinit var dailyContainer: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private lateinit var notificationsContainer: LinearLayout
    private lateinit var emptyNotifications: TextView
    private lateinit var retryButton: Button

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { updatePermissionButton() }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        permissionButton = view.findViewById(R.id.reportsPermissionButton)
        status = view.findViewById(R.id.reportsStatus)
        dailyContainer = view.findViewById(R.id.reportsDailyContainer)
        historyContainer = view.findViewById(R.id.reportsHistoryContainer)
        notificationsContainer = view.findViewById(R.id.reportsNotificationsContainer)
        emptyNotifications = view.findViewById(R.id.reportsNotificationsEmpty)
        retryButton = view.findViewById(R.id.reportsRetryButton)
        permissionButton.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val permissionMissing = ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
                if (permissionMissing) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
            } else {
                openNotificationSettings()
            }
        }
        retryButton.setOnClickListener { loadReports() }
        updatePermissionButton()
    }

    override fun onResume() {
        super.onResume()
        loadReports()
    }

    private fun updatePermissionButton() {
        if (!::permissionButton.isInitialized) return
        permissionButton.visibility = if (NotificationDelivery.areNotificationsEnabled(requireContext())) {
            View.GONE
        } else {
            View.VISIBLE
        }
    }

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName),
            )
        } catch (exception: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.reports_settings_unavailable, Toast.LENGTH_LONG).show()
            android.util.Log.e(TAG, "Android notification settings are not available.", exception)
        }
    }

    private fun loadReports() {
        if (!::status.isInitialized) return
        status.setText(R.string.reports_loading)
        retryButton.visibility = View.GONE
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                val reportRepository = ReportsRepository(database)
                val today = reportRepository.generateDailyTaskReport(LocalDate.now())
                val reports = reportRepository.getAll()
                val notifications = NotificationsRepository(database).getAll()
                renderReports(today, reports, notifications)
                status.text = ""
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                status.setText(R.string.reports_load_failed)
                retryButton.visibility = View.VISIBLE
                android.util.Log.e(TAG, "Could not load reports and notification history.", exception)
            }
        }
    }

    private fun renderReports(
        dailyReport: ReportRecordEntity,
        reports: List<ReportRecordEntity>,
        notifications: List<NotificationRecordEntity>,
    ) {
        dailyContainer.removeAllViews()
        dailyContainer.addView(textView(getString(R.string.reports_generated_at, formatEpoch(dailyReport.generatedAtEpoch))))
        addReportContent(dailyContainer, dailyReport)

        historyContainer.removeAllViews()
        val history = reports.filter { it.id != dailyReport.id && it.reportType == DAILY_TASK_REPORT_TYPE }
        if (history.isEmpty()) {
            historyContainer.addView(textView(getString(R.string.reports_history_empty)))
        } else {
            history.forEach { report ->
                val card = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.rounded_card)
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                }
                card.addView(textView(getString(R.string.reports_history_item, report.rangeStart.orEmpty())))
                addReportContent(card, report)
                historyContainer.addView(card, verticalParams(top = 8))
            }
        }

        notificationsContainer.removeAllViews()
        emptyNotifications.visibility = if (notifications.isEmpty()) View.VISIBLE else View.GONE
        notifications.forEach { notification ->
            notificationsContainer.addView(createNotificationCard(notification), verticalParams(top = 8))
        }
    }

    private fun addReportContent(container: LinearLayout, report: ReportRecordEntity) {
        val categories = JSONObject(report.payloadJson).optJSONArray("categories")
        if (categories == null) {
            container.addView(textView(getString(R.string.reports_invalid_report)))
            return
        }
        for (index in 0 until categories.length()) {
            val categoryObject = categories.optJSONObject(index) ?: continue
            val category = ActivityCategory.entries.firstOrNull {
                it.databaseValue == categoryObject.optString("category")
            }
            val title = category?.let { getString(it.titleResource()) }
                ?: categoryObject.optString("category")
            container.addView(textView(title, bold = true, top = 10))
            val tasks = categoryObject.optJSONArray("tasks")
            if (tasks == null || tasks.length() == 0) {
                container.addView(textView(getString(R.string.reports_no_category_tasks)))
                continue
            }
            for (taskIndex in 0 until tasks.length()) {
                val task = tasks.optJSONObject(taskIndex) ?: continue
                val dueDate = task.optString("dueDate").takeUnless { it.isBlank() || it == "null" }
                container.addView(
                    textView(
                        getString(
                            R.string.reports_task_line,
                            task.optString("title"),
                            task.optString("status"),
                            dueDate ?: getString(R.string.activity_task_no_due_date),
                        ),
                        top = 4,
                    ),
                )
            }
        }
    }

    private fun createNotificationCard(notification: NotificationRecordEntity): View =
        LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.rounded_card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            addView(
                textView(
                    getString(
                        R.string.reports_notification_heading,
                        getString(notificationTypeLabel(notification.type)),
                        if (notification.isRead) "" else getString(R.string.reports_unread),
                    ),
                    bold = !notification.isRead,
                ),
            )
            addView(textView(notification.message, top = 4))
            addView(textView(formatEpoch(notification.createdAtEpoch), top = 4))
            notification.category?.let { categoryValue ->
                val category = ActivityCategory.entries.firstOrNull { it.databaseValue == categoryValue }
                if (category != null) {
                    addView(textView(getString(category.titleResource()), top = 4))
                }
            }
            setOnClickListener { openNotification(notification) }
        }

    private fun openNotification(notification: NotificationRecordEntity) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                NotificationsRepository(database).markRead(notification.id)
                val category = notification.category?.let { value ->
                    ActivityCategory.entries.firstOrNull { it.databaseValue == value }
                }
                (activity as? HomeActivity)?.openActivities(category)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.reports_open_failed, Toast.LENGTH_LONG).show()
                android.util.Log.e(TAG, "Could not open notification ${notification.id}.", exception)
            }
        }
    }

    private fun notificationTypeLabel(type: String): Int = when (type) {
        "daily_task_reminder" -> R.string.reports_type_daily_reminder
        "upcoming_task" -> R.string.reports_type_upcoming
        "unfinished_task" -> R.string.reports_type_unfinished
        "missed_task" -> R.string.reports_type_missed
        "productivity_update" -> R.string.reports_type_progress
        else -> R.string.reports_type_general
    }

    private fun formatEpoch(epoch: Long): String {
        val date = Date(epoch)
        return "${DateFormat.getMediumDateFormat(requireContext()).format(date)} " +
            DateFormat.getTimeFormat(requireContext()).format(date)
    }

    private fun textView(value: String, bold: Boolean = false, top: Int = 0) =
        TextView(requireContext()).apply {
            text = value
            textSize = 14f
            setTextColor(requireContext().getColor(R.color.text_primary))
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            if (top > 0) {
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                params.topMargin = dp(top)
                layoutParams = params
            }
        }

    private fun verticalParams(top: Int) =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(top)
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun ActivityCategory.titleResource(): Int = when (this) {
        ActivityCategory.READING -> R.string.activity_category_reading
        ActivityCategory.TRADING -> R.string.activity_category_trading
        ActivityCategory.CODING -> R.string.activity_category_coding
        ActivityCategory.DESIGNING -> R.string.activity_category_designing
    }

    private companion object {
        const val TAG = "ReportsNavigationFragment"
        const val DAILY_TASK_REPORT_TYPE = "daily_tasks"
    }
}
