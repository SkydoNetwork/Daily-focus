package com.personal.dailyfocus

import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DateFilterTest {
    private val today = LocalDate.of(2026, 12, 4)

    @Test
    fun todayAndYesterdayMatchOnlyTheirOwnDate() {
        assertTrue(DateFilter.TODAY.includes(today, today))
        assertFalse(DateFilter.TODAY.includes(today.minusDays(1), today))
        assertTrue(DateFilter.YESTERDAY.includes(today.minusDays(1), today))
        assertFalse(DateFilter.YESTERDAY.includes(today, today))
        assertFalse(DateFilter.YESTERDAY.includes(today.minusDays(2), today))
    }

    @Test
    fun weekMonthAndYearRangesIncludeTheirStartAndExcludeFutureDates() {
        assertTrue(DateFilter.THIS_WEEK.includes(LocalDate.of(2026, 11, 30), today))
        assertFalse(DateFilter.THIS_WEEK.includes(LocalDate.of(2026, 11, 29), today))
        assertTrue(DateFilter.THIS_MONTH.includes(LocalDate.of(2026, 12, 1), today))
        assertFalse(DateFilter.THIS_MONTH.includes(LocalDate.of(2026, 11, 30), today))
        assertTrue(DateFilter.THIS_YEAR.includes(LocalDate.of(2026, 1, 1), today))
        assertFalse(DateFilter.THIS_YEAR.includes(LocalDate.of(2027, 1, 1), today))
        assertFalse(DateFilter.THIS_WEEK.includes(today.plusDays(1), today))
    }
}
