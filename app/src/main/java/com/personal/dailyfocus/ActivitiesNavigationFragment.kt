package com.personal.dailyfocus

import android.Manifest
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.appcompat.widget.PopupMenu
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.tabs.TabLayout
import com.personal.dailyfocus.repository.ActivitiesRepository
import com.personal.dailyfocus.repository.ActivityCategory
import com.personal.dailyfocus.repository.ActivityTaskModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TAG_ACTIVITIES_NOTIFICATIONS = "ActivitiesNotifications"

class ActivitiesNavigationFragment : Fragment(R.layout.fragment_activities) {
    private var displayedTab = -1
    private var tabs: TabLayout? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val tabLayout = view.findViewById<TabLayout>(R.id.activitiesTabLayout)
        tabs = tabLayout
        val tabItems = listOf(
            Pair(R.drawable.ic_calendar, R.string.activities_tab_today),
            Pair(R.drawable.ic_book_open, R.string.activity_category_reading),
            Pair(R.drawable.ic_trading_chart, R.string.activity_category_trading),
            Pair(R.drawable.ic_code, R.string.activity_category_coding),
            Pair(R.drawable.ic_palette, R.string.activity_category_designing),
        )
        val tabColors = listOf(
            R.color.nav_activities,
            R.color.nav_reading,
            R.color.nav_trading,
            R.color.nav_coding,
            R.color.nav_designing,
        )
        tabItems.forEach { (icon, label) ->
            tabLayout.addTab(
                tabLayout.newTab()
                    .setIcon(icon)
                    .setContentDescription(getString(label)),
                false,
            )
        }
        tintNavigationTabIcons(requireContext(), tabLayout, tabColors, 0)
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                tintNavigationTabIcons(requireContext(), tabLayout, tabColors, tab.position)
                showTab(tab.position)
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        val initialCategory = arguments?.getString(ARG_INITIAL_CATEGORY)
            ?.let { name -> ActivityCategory.entries.firstOrNull { it.name == name } }
        if (initialCategory == null) {
            tabLayout.getTabAt(0)?.select()
            showTab(0)
        } else {
            tabLayout.getTabAt(initialCategory.ordinal + 1)?.select()
        }
    }

    override fun onDestroyView() {
        tabs = null
        super.onDestroyView()
    }

    fun openCategory(category: ActivityCategory) {
        val position = category.ordinal + 1
        tabs?.getTabAt(position)?.select()
    }

    companion object {
        private const val ARG_INITIAL_CATEGORY = "initial_activity_category"

        fun newInstance(category: ActivityCategory?) = ActivitiesNavigationFragment().apply {
            if (category != null) {
                arguments = Bundle().apply {
                    putString(ARG_INITIAL_CATEGORY, category.name)
                }
            }
        }
    }

    private fun showTab(position: Int) {
        if (displayedTab == position) return
        val tag = "activities-section-$position"
        val manager = childFragmentManager
        val fragment = manager.findFragmentByTag(tag) ?: if (position == 0) {
            ActivitiesTodayFragment()
        } else {
            ActivitiesCategoryFragment.newInstance(ActivityCategory.entries[position - 1])
        }
        manager.beginTransaction().apply {
            manager.fragments.forEach { hide(it) }
            if (fragment.isAdded) show(fragment) else add(R.id.activitiesTabContent, fragment, tag)
        }.commitNow()
        displayedTab = position
        (fragment as? ActivitiesContentFragment)?.onActivitiesTabSelected()
    }
}

class ActivitiesTodayFragment : ActivitiesContentFragment(R.layout.fragment_activities_today) {
    private lateinit var todayDate: TextView
    private lateinit var tasksContainer: LinearLayout
    private var activitiesRepository: ActivitiesRepository? = null

    override fun contentContainer(view: View): LinearLayout {
        todayDate = view.findViewById(R.id.todayActivitiesDate)
        tasksContainer = view.findViewById(R.id.todayTasksContainer)
        return tasksContainer
    }

    override fun refreshActivitiesContent() {
        loadToday()
    }

    private fun loadToday() {
        if (!::todayDate.isInitialized || !::tasksContainer.isInitialized) return
        tasksContainer.removeAllViews()
        tasksContainer.addView(message(R.string.activities_loading))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                val repository = ActivitiesRepository(database)
                activitiesRepository = repository
                val today = LocalDate.now()
                todayDate.text = today.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.getDefault()))
                tasksContainer.removeAllViews()
                ActivityCategory.entries.forEach { category ->
                    tasksContainer.addView(sectionTitle(getString(category.titleResource())).apply {
                        isClickable = true
                        setOnClickListener { openCategory(category) }
                    })
                    val task = repository.getNextPendingTask(category)
                    if (task == null) {
                        tasksContainer.addView(subtleMessage(R.string.activities_no_pending_task))
                    } else {
                        val card = ActivityTaskCard(
                            context = requireContext(),
                            task = task,
                            showComplete = true,
                            showEdit = false,
                            showDelete = false,
                            showManage = true,
                            onComplete = { completeTask(task.id) },
                            onEdit = {},
                            onDelete = {},
                            onManage = { openCategory(category) },
                        )
                        tasksContainer.addView(card.view, cardParams())
                    }
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showLoadError(R.string.activities_load_failed) { loadToday() }
            }
        }
    }

    private fun openCategory(category: ActivityCategory) {
        (parentFragment as? ActivitiesNavigationFragment)?.openCategory(category)
    }

    private fun completeTask(taskId: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                (activitiesRepository ?: error("Activity tasks are not loaded.")).completeTask(taskId)
                try {
                    NotificationCoordinator.deliverTaskCompletion(requireContext(), database, taskId)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    android.util.Log.e(
                        TAG_ACTIVITIES_NOTIFICATIONS,
                        "Task $taskId was completed, but its notification could not be recorded.",
                        exception,
                    )
                }
                loadToday()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.activity_task_save_error, Toast.LENGTH_LONG).show()
            }
        }
    }

}

class ActivitiesCategoryFragment : ActivitiesContentFragment(R.layout.fragment_activities_content) {
    private lateinit var category: ActivityCategory
    private var repository: ActivitiesRepository? = null
    private var currentTasks: List<ActivityTaskModel> = emptyList()
    private var completedExpanded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val categoryName = requireArguments().getString(ARG_CATEGORY)
            ?: error("The activity category was not supplied.")
        category = ActivityCategory.valueOf(categoryName)
    }

    override fun contentContainer(view: View): LinearLayout =
        view.findViewById(R.id.activitiesContent)

    override fun refreshActivitiesContent() = loadCategoryTasks()

    private fun loadCategoryTasks() {
        content.removeAllViews()
        content.addView(message(R.string.activities_loading))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                val activitiesRepository = ActivitiesRepository(database)
                repository = activitiesRepository
                currentTasks = activitiesRepository.getAllTasks()
                    .filter { it.category == category.databaseValue && !it.deleted }
                    .sortedWith(compareBy<ActivityTaskModel> { it.createdAtEpoch }.thenBy { it.displayOrder })
                renderCategoryTasks()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                showLoadError(R.string.activities_load_failed) { loadCategoryTasks() }
            }
        }
    }

    private fun renderCategoryTasks() {
        content.removeAllViews()
        val categoryHeader = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            orientation = LinearLayout.HORIZONTAL
        }
        categoryHeader.addView(
            iconButton(requireContext(), R.drawable.ic_add, R.string.activity_task_add) {
                showTaskEditor(null)
            },
        )
        content.addView(categoryHeader, cardParams())

        val pending = currentTasks.filterNot { it.completed }
        val completed = currentTasks.filter { it.completed }
        content.addView(sectionTitle(getString(R.string.activity_tasks_pending)))
        if (pending.isEmpty()) {
            content.addView(subtleMessage(R.string.activity_tasks_empty))
        } else {
            pending.forEach { task ->
                content.addView(createTaskCard(task).view, cardParams())
            }
        }
        val completedHeader = LinearLayout(requireContext()).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            isClickable = true
            isFocusable = true
        }
        completedHeader.addView(
            sectionTitle(getString(R.string.activity_tasks_completed_count, completed.size)),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        completedHeader.addView(
            iconButton(
                requireContext(),
                if (completedExpanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                if (completedExpanded) R.string.activity_tasks_collapse else R.string.activity_tasks_expand,
            ) {
                completedExpanded = !completedExpanded
                renderCategoryTasks()
            },
        )
        completedHeader.setOnClickListener {
            completedExpanded = !completedExpanded
            renderCategoryTasks()
        }
        content.addView(completedHeader, cardParams())
        if (completedExpanded && completed.isNotEmpty()) {
            completed.forEach { task ->
                content.addView(createTaskCard(task).view, cardParams())
            }
        } else if (completedExpanded) {
            content.addView(subtleMessage(R.string.activity_tasks_no_completed))
        }
    }

    private fun showTaskEditor(task: ActivityTaskModel?) {
        val context = requireContext()
        val dialog = BottomSheetDialog(context)
        val editor = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(18), context.dp(20), context.dp(24))
        }
        editor.addView(sectionTitle(getString(if (task == null) R.string.activity_task_add else R.string.activity_task_edit)))
        val titleLayout = TextInputLayout(context).apply {
            hint = getString(R.string.activity_task_title_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val titleInput = TextInputEditText(context).apply {
            setText(task?.title.orEmpty())
            isSingleLine = true
        }
        titleLayout.addView(titleInput)
        val descriptionLayout = TextInputLayout(context).apply {
            hint = getString(R.string.activity_task_description_hint)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val descriptionInput = TextInputEditText(context).apply {
            setText(task?.description.orEmpty())
            minLines = 2
            maxLines = 4
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        descriptionLayout.addView(descriptionInput)
        var dueDate = task?.dueDate
        var updateDueDateLabel: () -> Unit = {}
        val dueDateText = TextView(context).apply {
            setTextColor(context.getColor(R.color.text_secondary))
            textSize = 14f
            text = dueDate?.let { getString(R.string.activity_task_due_date, formatDate(it)) }
                ?: getString(R.string.activity_task_no_due_date)
        }
        val clearDateButton = iconButton(context, R.drawable.ic_clear, R.string.activity_task_clear_due_date) {
            dueDate = null
            updateDueDateLabel()
        }.apply {
            visibility = if (dueDate == null) View.GONE else View.VISIBLE
        }
        updateDueDateLabel = {
            dueDateText.text = dueDate?.let {
                getString(R.string.activity_task_due_date, formatDate(it))
            } ?: getString(R.string.activity_task_no_due_date)
            clearDateButton.visibility = if (dueDate == null) View.GONE else View.VISIBLE
        }
        updateDueDateLabel()
        val dateRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        dateRow.addView(dueDateText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dateRow.addView(iconButton(context, R.drawable.ic_calendar, R.string.activity_task_choose_due_date) {
            val initialSelection = dueDate?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
                ?: MaterialDatePicker.todayInUtcMilliseconds()
            val datePicker = MaterialDatePicker.Builder.datePicker()
                .setTitleText(getString(R.string.activity_task_choose_due_date))
                .setSelection(initialSelection)
                .build()
            datePicker.addOnPositiveButtonClickListener { selection ->
                dueDate = Instant.ofEpochMilli(selection).atZone(ZoneOffset.UTC).toLocalDate()
                updateDueDateLabel()
            }
            datePicker.show(parentFragmentManager, "activity-task-date-picker")
        })
        dateRow.addView(clearDateButton)
        val actions = LinearLayout(context).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        actions.addView(taskActionButton(
            context = context,
            icon = R.drawable.ic_clear,
            description = R.string.activity_task_cancel,
            backgroundColor = context.getColor(R.color.action_neutral),
            iconColor = context.getColor(R.color.text_secondary),
        ) {
            dialog.dismiss()
        })
        actions.addView(taskActionButton(
            context = context,
            icon = R.drawable.ic_check_circle,
            description = R.string.activity_task_save,
            backgroundColor = context.getColor(R.color.action_positive_background),
            iconColor = context.getColor(R.color.action_on_accent),
        ) {
            val title = titleInput.text?.toString().orEmpty()
            if (title.isBlank()) {
                titleLayout.error = getString(R.string.activity_task_title_required)
                return@taskActionButton
            }
            saveTask(task, title, descriptionInput.text?.toString().orEmpty(), dueDate, dialog)
        }.apply {
            val params = layoutParams as LinearLayout.LayoutParams
            params.marginStart = context.dp(12)
            layoutParams = params
        })
        editor.addView(titleLayout)
        editor.addView(descriptionLayout, editorChildParams(context, top = 10))
        editor.addView(dateRow, editorChildParams(context, top = 8))
        editor.addView(actions, editorChildParams(context, top = 8))
        dialog.setContentView(editor)
        dialog.show()
    }

    private fun saveTask(
        task: ActivityTaskModel?,
        title: String,
        description: String,
        dueDate: LocalDate?,
        dialog: BottomSheetDialog,
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val activitiesRepository = repository ?: error("Activity tasks are not loaded.")
                if (task == null) {
                    activitiesRepository.createTask(title, description, category, dueDate)
                } else {
                    activitiesRepository.updateTask(task.id, title, description, dueDate)
                }
                dialog.dismiss()
                loadCategoryTasks()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.activity_task_save_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun createTaskCard(task: ActivityTaskModel): ActivityTaskCard =
        ActivityTaskCard(
            context = requireContext(),
            task = task,
            showComplete = true,
            showEdit = true,
            showDelete = true,
            showManage = false,
            onComplete = { completeTask(task.id) },
            onEdit = { showTaskEditor(task) },
            onDelete = { confirmDeleteTask(task) },
            onManage = {},
        )

    private fun completeTask(taskId: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
                (repository ?: error("Activity tasks are not loaded.")).completeTask(taskId)
                try {
                    NotificationCoordinator.deliverTaskCompletion(requireContext(), database, taskId)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    android.util.Log.e(
                        TAG_ACTIVITIES_NOTIFICATIONS,
                        "Task $taskId was completed, but its notification could not be recorded.",
                        exception,
                    )
                }
                loadCategoryTasks()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.activity_task_save_error, Toast.LENGTH_LONG).show()
            }

        }
    }

    private fun confirmDeleteTask(task: ActivityTaskModel) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.activity_task_delete_title)
            .setMessage(getString(R.string.activity_task_delete_message, task.title))
            .setNegativeButton(R.string.activity_task_cancel, null)
            .setPositiveButton(R.string.activity_task_delete) { _, _ -> deleteTask(task.id) }
            .show()
    }

    private fun deleteTask(taskId: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                (repository ?: error("Activity tasks are not loaded.")).deleteTask(taskId)
                loadCategoryTasks()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Toast.makeText(requireContext(), R.string.activity_task_save_error, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val ARG_CATEGORY = "activity_category"

        fun newInstance(category: ActivityCategory) = ActivitiesCategoryFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_CATEGORY, category.name)
            }
        }
    }
}

abstract class ActivitiesContentFragment(layoutResource: Int) : Fragment(layoutResource) {
    protected lateinit var content: LinearLayout
    private var refreshPending = false

    abstract fun contentContainer(view: View): LinearLayout

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        content = contentContainer(view)
        if (refreshPending) {
            refreshPending = false
            refreshActivitiesContent()
        }
    }

    fun onActivitiesTabSelected() {
        if (!::content.isInitialized) {
            refreshPending = true
            return
        }
        refreshActivitiesContent()
    }

    protected open fun refreshActivitiesContent() = Unit

    protected fun sectionTitle(text: String) = TextView(requireContext()).apply {
        this.text = text
        setTextColor(requireContext().getColor(R.color.text_primary))
        textSize = 18f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, requireContext().dp(12), 0, requireContext().dp(8))
    }

    protected fun message(textResource: Int) = TextView(requireContext()).apply {
        setText(textResource)
        setTextColor(requireContext().getColor(R.color.text_secondary))
        textSize = 14f
        setPadding(requireContext().dp(4), requireContext().dp(7), requireContext().dp(4), requireContext().dp(7))
    }

    protected fun subtleMessage(textResource: Int) = TextView(requireContext()).apply {
        setText(textResource)
        setTextColor(requireContext().getColor(R.color.text_secondary))
        textSize = 13f
        setPadding(requireContext().dp(4), requireContext().dp(2), requireContext().dp(4), requireContext().dp(6))
    }

    protected fun showLoadError(textResource: Int, retry: () -> Unit) {
        content.removeAllViews()
        content.addView(message(textResource))
        content.addView(Button(requireContext()).apply {
            setText(R.string.activities_retry)
            setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        (requireContext().applicationContext as DailyFocusApplication).retryInitialMigration()
                        retry()
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        showLoadError(textResource, retry)
                    }
                }
            }
        }, cardParams())
    }

    protected fun cardParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply {
        bottomMargin = requireContext().dp(10)
    }
}

internal class ActivityTaskCard(
    context: android.content.Context,
    task: ActivityTaskModel,
    showComplete: Boolean,
    showEdit: Boolean,
    showDelete: Boolean,
    showManage: Boolean,
    onComplete: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onManage: () -> Unit,
) {
    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.rounded_card)
        setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        header.addView(
            TextView(context).apply {
                text = task.title
                setTextColor(context.getColor(R.color.text_primary))
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (showComplete) {
            val completed = task.completed
            header.addView(iconButton(
                context = context,
                icon = if (completed) R.drawable.ic_check_circle else R.drawable.ic_check_circle_outline,
                description = if (completed) R.string.activity_task_completed else R.string.activity_task_complete,
                onClick = onComplete,
            ).apply {
                isEnabled = !completed
            })
        }
        if (showManage || showEdit || showDelete) {
            val menuButton = iconButton(
                context = context,
                icon = R.drawable.ic_more_vertical,
                description = R.string.activity_task_manage,
                onClick = {},
            )
            header.addView(menuButton)
            menuButton.setOnClickListener {
                PopupMenu(context, menuButton).apply {
                    if (showManage) {
                        menu.add(0, MENU_MANAGE, 0, R.string.activities_manage_category)
                    } else {
                        if (showEdit) menu.add(0, MENU_EDIT, 0, R.string.activity_task_edit)
                        if (showDelete) menu.add(0, MENU_DELETE, 1, R.string.activity_task_delete)
                    }
                    setOnMenuItemClickListener { item ->
                        when (item.itemId) {
                            MENU_MANAGE -> onManage()
                            MENU_EDIT -> onEdit()
                            MENU_DELETE -> onDelete()
                        }
                        true
                    }
                }.show()
            }
        }
        addView(header)
        if (task.description.isNotBlank()) {
            addView(TextView(context).apply {
                text = task.description
                setTextColor(context.getColor(R.color.text_secondary))
                textSize = 14f
                setPadding(0, context.dp(2), 0, 0)
            })
        }
        task.dueDate?.let { dueDate ->
            val dueDateRow = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, context.dp(5), 0, 0)
            }
            dueDateRow.addView(android.widget.ImageView(context).apply {
                setImageResource(R.drawable.ic_event)
                contentDescription = null
            }, LinearLayout.LayoutParams(context.dp(16), context.dp(16)))
            dueDateRow.addView(TextView(context).apply {
                text = context.getString(R.string.activity_task_due_date, formatDate(dueDate))
                setTextColor(context.getColor(R.color.text_secondary))
                textSize = 12f
                setPadding(context.dp(5), 0, 0, 0)
            })
            addView(dueDateRow)
        }
    }

    private companion object {
        const val MENU_MANAGE = 1
        const val MENU_EDIT = 2
        const val MENU_DELETE = 3
    }
}

private fun iconButton(
    context: android.content.Context,
    icon: Int,
    description: Int,
    onClick: () -> Unit,
) = ImageButton(context).apply {
    layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
    val background = TypedValue()
    context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, background, true)
    setBackgroundResource(background.resourceId)
    setImageResource(icon)
    contentDescription = context.getString(description)
    setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
    setOnClickListener { onClick() }
}

private fun taskActionButton(
    context: android.content.Context,
    icon: Int,
    description: Int,
    backgroundColor: Int,
    iconColor: Int,
    onClick: () -> Unit,
) = ImageButton(context).apply {
    layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
    val fill = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(backgroundColor)
    }
    background = android.graphics.drawable.RippleDrawable(
        ColorStateList.valueOf(context.getColor(R.color.action_ripple)),
        fill,
        null,
    )
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(iconColor)
    contentDescription = context.getString(description)
    TooltipCompat.setTooltipText(this, context.getString(description))
    setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
    setOnClickListener { onClick() }
}

private fun ActivityCategory.titleResource(): Int = when (this) {
    ActivityCategory.READING -> R.string.activity_category_reading
    ActivityCategory.TRADING -> R.string.activity_category_trading
    ActivityCategory.CODING -> R.string.activity_category_coding
    ActivityCategory.DESIGNING -> R.string.activity_category_designing
}

private fun formatDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.getDefault()))

private fun android.content.Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

private fun editorChildParams(context: android.content.Context, top: Int) =
    LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply {
        topMargin = context.dp(top)
    }
