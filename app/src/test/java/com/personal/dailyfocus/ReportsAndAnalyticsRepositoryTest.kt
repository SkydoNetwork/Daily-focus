package com.personal.dailyfocus

import android.content.Context
import androidx.room.Room
import com.personal.dailyfocus.data.ActivityTaskEntity
import com.personal.dailyfocus.data.DailyFocusDatabase
import com.personal.dailyfocus.data.ReportRecordEntity
import com.personal.dailyfocus.repository.AnalyticsRepository
import com.personal.dailyfocus.repository.ReportsRepository
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ReportsAndAnalyticsRepositoryTest {
    private lateinit var database: DailyFocusDatabase

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(
            context,
            DailyFocusDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun clearHistoryPreservesTodayReportAndActivityRecords() = runBlocking {
        val today = LocalDate.now()
        val todayReportId = database.reportRecordDao().insert(
            ReportRecordEntity(
                title = "Today's report",
                reportType = "daily_tasks",
                rangeStart = today.toString(),
                rangeEnd = today.toString(),
            ),
        )
        database.reportRecordDao().insert(
            ReportRecordEntity(
                title = "Previous report",
                reportType = "daily_tasks",
                rangeStart = today.minusDays(1).toString(),
                rangeEnd = today.minusDays(1).toString(),
            ),
        )
        database.reportRecordDao().insert(
            ReportRecordEntity(title = "Other report", reportType = "weekly"),
        )
        database.activityTaskDao().insert(
            ActivityTaskEntity(id = "task", title = "Keep this task", category = "reading"),
        )

        ReportsRepository(database).clearHistory(today)

        assertEquals(listOf(todayReportId), database.reportRecordDao().getAll().map { it.id })
        assertNotNull(database.activityTaskDao().getTaskById("task"))
    }

    @Test
    fun activityPerformanceUsesCompletionTimeAndExcludesFutureAndDeletedTasks() = runBlocking {
        val today = LocalDate.now()
        val laterToday = today.atStartOfDay(ZoneId.systemDefault()).plusHours(1).toInstant().toEpochMilli()
        database.activityTaskDao().insertAll(
            listOf(
                ActivityTaskEntity(
                    id = "completed-yesterday",
                    title = "Completed late",
                    category = "reading",
                    dueDate = today.minusDays(1),
                    completed = true,
                    completedAtEpoch = laterToday,
                ),
                ActivityTaskEntity(
                    id = "completed-today",
                    title = "Completed today",
                    category = "reading",
                    dueDate = today,
                    completed = true,
                    completedAtEpoch = System.currentTimeMillis(),
                ),
                ActivityTaskEntity(
                    id = "pending-today",
                    title = "Still pending",
                    category = "reading",
                    dueDate = today,
                ),
                ActivityTaskEntity(
                    id = "future",
                    title = "Due later",
                    category = "reading",
                    dueDate = today.plusDays(1),
                ),
                ActivityTaskEntity(
                    id = "deleted",
                    title = "Deleted",
                    category = "reading",
                    dueDate = today,
                    deleted = true,
                ),
            ),
        )
        val repository = AnalyticsRepository(database)

        val previousDay = repository.getActivityPerformance(today.minusDays(1), today.minusDays(1))
        val throughToday = repository.getActivityPerformance(today.minusDays(1), today)

        assertEquals(1, previousDay.eligibleTasks)
        assertEquals(0, previousDay.completedTasks)
        assertEquals(0, previousDay.percentage)
        assertEquals(3, throughToday.eligibleTasks)
        assertEquals(2, throughToday.completedTasks)
        assertEquals(66, throughToday.percentage)
    }

    @Test
    fun vocabularyVisitIsUniquePerLocalCalendarDay() = runBlocking {
        val repository = AnalyticsRepository(database)
        val today = LocalDate.now()

        repository.recordVocabularyVisit(today)
        repository.recordVocabularyVisit(today)

        val consistency = repository.getVocabularyConsistency(today.minusDays(6), today)
        assertEquals(1, consistency.visitedDays)
        assertEquals(7, consistency.totalDays)
        assertEquals(14, consistency.percentage)
    }
}
