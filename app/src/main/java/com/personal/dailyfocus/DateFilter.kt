package com.personal.dailyfocus

import android.content.Context
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import com.google.android.material.tabs.TabLayout
import java.time.LocalDate

internal enum class DateFilter(val labelResource: Int) {
    TODAY(R.string.date_filter_today),
    YESTERDAY(R.string.date_filter_yesterday),
    THIS_WEEK(R.string.date_filter_this_week),
    THIS_MONTH(R.string.date_filter_this_month),
    THIS_YEAR(R.string.date_filter_this_year);

    fun includes(date: LocalDate, today: LocalDate = LocalDate.now()): Boolean {
        val start = when (this) {
            TODAY -> today
            YESTERDAY -> today.minusDays(1)
            THIS_WEEK -> today.minusDays((today.dayOfWeek.value - 1).toLong())
            THIS_MONTH -> today.withDayOfMonth(1)
            THIS_YEAR -> today.withDayOfYear(1)
        }
        val end = if (this == YESTERDAY) today.minusDays(1) else today
        return date in start..end
    }

    companion object {
        val values = entries.toList()
    }
}

internal fun dateFilterSpinner(
    context: Context,
    selectedFilter: DateFilter,
    onSelected: (DateFilter) -> Unit,
): Spinner = Spinner(context).apply {
    adapter = ArrayAdapter(
        context,
        android.R.layout.simple_spinner_item,
        DateFilter.values.map { context.getString(it.labelResource) },
    ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    setSelection(DateFilter.values.indexOf(selectedFilter))
    minimumHeight = (48 * resources.displayMetrics.density).toInt()
    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            DateFilter.values.getOrNull(position)?.let(onSelected)
        }

        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
    }
}

internal fun tintNavigationTabIcons(
    context: Context,
    tabs: TabLayout,
    activeColors: List<Int>,
    selectedPosition: Int,
) {
    activeColors.forEachIndexed { index, activeColor ->
        val tab = tabs.getTabAt(index) ?: return@forEachIndexed
        val icon = tab.icon?.mutate() ?: return@forEachIndexed
        icon.setTint(
            context.getColor(
                if (index == selectedPosition) activeColor else R.color.nav_icon_inactive,
            ),
        )
        tab.icon = icon
    }
    activeColors.getOrNull(selectedPosition)?.let {
        tabs.setSelectedTabIndicatorColor(context.getColor(it))
    }
}
