package com.personal.dailyfocus

import android.Manifest
import android.app.DatePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.tabs.TabLayout
import com.personal.dailyfocus.repository.ActivitiesRepository
import com.personal.dailyfocus.repository.ActivityCategory
import com.personal.dailyfocus.repository.ActivityTaskModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
        val tabTitles = listOf(
            R.string.activities_tab_today,
            R.string.activity_category_reading,
            R.string.activity_category_trading,
            R.string.activity_category_coding,
            R.string.activity_category_designing,
        )
        tabTitles.forEach { tabLayout.addTab(tabLayout.newTab().setText(it), false) }
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = showTab(tab.position)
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
    private lateinit var preferencesRepository: FocusRepository
    private lateinit var todayDate: TextView
    private lateinit var tasksContainer: LinearLayout
    private lateinit var focusSwitch: SwitchMaterial
    private var activitiesRepository: ActivitiesRepository? = null
    private var updatingFocusSwitch = false

    private val overlaySettingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (Settings.canDrawOverlays(requireContext())) {
                continueScreenOnSetup()
            } else {
                Toast.makeText(requireContext(), R.string.screen_on_overlay_permission, Toast.LENGTH_LONG).show()
                refreshScreenOnDisplay()
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                enableScreenOnDisplay()
            } else {
                Toast.makeText(requireContext(), R.string.screen_on_notification_permission, Toast.LENGTH_LONG).show()
                refreshScreenOnDisplay()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferencesRepository = FocusRepository(requireContext().applicationContext)
    }

    override fun contentContainer(view: View): LinearLayout {
        todayDate = view.findViewById(R.id.todayActivitiesDate)
        tasksContainer = view.findViewById(R.id.todayTasksContainer)
        focusSwitch = view.findViewById(R.id.lockScreenFocusSwitch)
        return tasksContainer
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<Button>(R.id.editActivitiesButton).setOnClickListener {
            startActivity(Intent(requireContext(), EditPrioritiesActivity::class.java))
        }
        view.findViewById<Button>(R.id.openDailyDisplayButton).setOnClickListener {
            startActivity(Intent(requireContext(), MainActivity::class.java))
        }
        focusSwitch.setOnCheckedChangeListener { _, enabled ->
            if (!updatingFocusSwitch) toggleScreenOnDisplay(enabled)
        }
        refreshScreenOnDisplay()
    }

    override fun onResume() {
        super.onResume()
        if (::focusSwitch.isInitialized) refreshScreenOnDisplay()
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
                todayDate.text = today.format(
                    DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.getDefault()),
                )
                tasksContainer.removeAllViews()
                ActivityCategory.entries.forEach { category ->
                    tasksContainer.addView(sectionTitle(getString(category.titleResource())))
                    val task = repository.getNextPendingTask(category)
                    if (task == null) {
                        tasksContainer.addView(message(R.string.activities_no_pending_task))
                        tasksContainer.addView(Button(requireContext()).apply {
                            setText(R.string.activities_manage_category)
                            setOnClickListener { openCategory(category) }
                        }, cardParams())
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

    private fun refreshScreenOnDisplay() {
        val root = view ?: return
        val status = root.findViewById<TextView>(R.id.screenOnStatus)
        val supported = Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
        if (
            preferencesRepository.isScreenOnDisplayEnabled() &&
            (!supported || !hasScreenOnPermissions())
        ) {
            requireContext().stopService(Intent(requireContext(), ScreenOnDisplayService::class.java))
            preferencesRepository.setScreenOnDisplayEnabled(false)
        }
        if (!supported) {
            root.findViewById<View>(R.id.screenOnSetupCard).visibility = View.GONE
        } else {
            root.findViewById<View>(R.id.screenOnSetupCard).visibility = View.VISIBLE
            updatingFocusSwitch = true
            focusSwitch.isChecked = preferencesRepository.isScreenOnDisplayEnabled()
            updatingFocusSwitch = false
            status.setText(
                if (focusSwitch.isChecked) R.string.screen_on_enabled else R.string.screen_on_disabled,
            )
        }
    }

    private fun toggleScreenOnDisplay(enabled: Boolean) {
        if (!enabled) {
            if (!preferencesRepository.isScreenOnDisplayEnabled()) return
            if (preferencesRepository.setScreenOnDisplayEnabled(false)) {
                requireContext().stopService(Intent(requireContext(), ScreenOnDisplayService::class.java))
                refreshScreenOnDisplay()
            } else {
                showSetupError()
            }
            return
        }
        if (!preferencesRepository.isScreenOnDisplayEnabled()) continueScreenOnSetup()
    }

    private fun continueScreenOnSetup() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        if (!Settings.canDrawOverlays(requireContext())) {
            overlaySettingsLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${requireContext().packageName}"),
                ),
            )
            return
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        enableScreenOnDisplay()
    }

    private fun enableScreenOnDisplay() {
        if (!Settings.canDrawOverlays(requireContext())) {
            Toast.makeText(requireContext(), R.string.screen_on_overlay_permission, Toast.LENGTH_LONG).show()
            return
        }
        if (!preferencesRepository.setScreenOnDisplayEnabled(true)) {
            showSetupError()
            return
        }
        try {
            ContextCompat.startForegroundService(
                requireContext(),
                Intent(requireContext(), ScreenOnDisplayService::class.java),
            )
            refreshScreenOnDisplay()
        } catch (exception: SecurityException) {
            preferencesRepository.setScreenOnDisplayEnabled(false)
            showSetupError()
        } catch (exception: IllegalStateException) {
            preferencesRepository.setScreenOnDisplayEnabled(false)
            showSetupError()
        }
    }

    private fun showSetupError() {
        Toast.makeText(requireContext(), R.string.screen_on_setup_failed, Toast.LENGTH_LONG).show()
        refreshScreenOnDisplay()
    }

    private fun hasScreenOnPermissions(): Boolean =
        Settings.canDrawOverlays(requireContext()) &&
            (
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        requireContext(),
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED
                )

}

class ActivitiesCategoryFragment : ActivitiesContentFragment(R.layout.fragment_activities_content) {
    private lateinit var category: ActivityCategory
    private var repository: ActivitiesRepository? = null
    private var currentTasks: List<ActivityTaskModel> = emptyList()
    private var editorOpen = false
    private var editingTaskId: String? = null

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
        content.addView(sectionTitle(getString(category.titleResource())))
        content.addView(Button(requireContext()).apply {
            setText(R.string.activity_task_add)
            setOnClickListener {
                editorOpen = true
                editingTaskId = null
                renderCategoryTasks()
            }
        }, cardParams())

        if (editorOpen) {
            val task = editingTaskId?.let { id -> currentTasks.firstOrNull { it.id == id } }
            if (editingTaskId != null && task == null) {
                editorOpen = false
                editingTaskId = null
                content.addView(message(R.string.activity_task_missing))
            } else {
                content.addView(createTaskEditor(task), cardParams())
            }
        }

        val pending = currentTasks.filterNot { it.completed }
        val completed = currentTasks.filter { it.completed }
        content.addView(sectionTitle(getString(R.string.activity_tasks_pending)))
        if (pending.isEmpty()) {
            content.addView(message(R.string.activity_tasks_empty))
        } else {
            pending.forEach { task ->
                content.addView(createTaskCard(task).view, cardParams())
            }
        }
        content.addView(sectionTitle(getString(R.string.activity_tasks_completed)))
        if (completed.isEmpty()) {
            content.addView(message(R.string.activity_tasks_no_completed))
        } else {
            completed.forEach { task ->
                content.addView(createTaskCard(task).view, cardParams())
            }
        }
    }

    private fun createTaskEditor(task: ActivityTaskModel?): View {
        val context = requireContext()
        val editor = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.rounded_card)
            setPadding(context.dp(14), context.dp(14), context.dp(14), context.dp(14))
        }
        val titleInput = EditText(context).apply {
            hint = getString(R.string.activity_task_title_hint)
            setText(task?.title.orEmpty())
            isSingleLine = true
        }
        val descriptionInput = EditText(context).apply {
            hint = getString(R.string.activity_task_description_hint)
            setText(task?.description.orEmpty())
            minLines = 2
            maxLines = 4
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        var dueDate = task?.dueDate
        val dueDateText = TextView(context).apply {
            setTextColor(context.getColor(R.color.text_secondary))
            textSize = 14f
        }
        fun updateDueDateLabel() {
            dueDateText.text = dueDate?.let {
                getString(R.string.activity_task_due_date, formatDate(it))
            } ?: getString(R.string.activity_task_no_due_date)
        }
        updateDueDateLabel()
        val dueDateButtons = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        dueDateButtons.addView(Button(context).apply {
            setText(R.string.activity_task_choose_due_date)
            setOnClickListener {
                val initial = dueDate ?: LocalDate.now()
                DatePickerDialog(
                    context,
                    { _, year, month, day ->
                        dueDate = LocalDate.of(year, month + 1, day)
                        updateDueDateLabel()
                    },
                    initial.year,
                    initial.monthValue - 1,
                    initial.dayOfMonth,
                ).show()
            }
        })
        dueDateButtons.addView(Button(context).apply {
            setText(R.string.activity_task_clear_due_date)
            setOnClickListener {
                dueDate = null
                updateDueDateLabel()
            }
        })
        val actions = LinearLayout(context).apply {
            gravity = Gravity.END
        }
        actions.addView(Button(context).apply {
            setText(R.string.activity_task_cancel)
            setOnClickListener {
                editorOpen = false
                editingTaskId = null
                renderCategoryTasks()
            }
        })
        actions.addView(Button(context).apply {
            setText(R.string.activity_task_save)
            setOnClickListener {
                val title = titleInput.text.toString()
                if (title.isBlank()) {
                    titleInput.error = getString(R.string.activity_task_title_required)
                    return@setOnClickListener
                }
                saveTask(task, title, descriptionInput.text.toString(), dueDate)
            }
        })
        editor.addView(titleInput)
        editor.addView(descriptionInput, editorChildParams(context, top = 6))
        editor.addView(dueDateText, editorChildParams(context, top = 8))
        editor.addView(dueDateButtons)
        editor.addView(actions)
        return editor
    }

    private fun saveTask(
        task: ActivityTaskModel?,
        title: String,
        description: String,
        dueDate: LocalDate?,
    ) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val activitiesRepository = repository ?: error("Activity tasks are not loaded.")
                if (task == null) {
                    activitiesRepository.createTask(title, description, category, dueDate)
                } else {
                    activitiesRepository.updateTask(task.id, title, description, dueDate)
                }
                editorOpen = false
                editingTaskId = null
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
            showComplete = !task.completed,
            showEdit = true,
            showDelete = true,
            showManage = false,
            onComplete = { completeTask(task.id) },
            onEdit = {
                editorOpen = true
                editingTaskId = task.id
                renderCategoryTasks()
            },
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
                editorOpen = false
                editingTaskId = null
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
        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        addView(TextView(context).apply {
            text = task.title
            setTextColor(context.getColor(R.color.text_primary))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        if (task.description.isNotBlank()) {
            addView(TextView(context).apply {
                text = task.description
                setTextColor(context.getColor(R.color.text_secondary))
                textSize = 14f
                setPadding(0, context.dp(4), 0, 0)
            })
        }
        val metadata = mutableListOf(
            context.getString(R.string.activity_task_created_date, formatTimestamp(task.createdAtEpoch)),
        )
        task.dueDate?.let { metadata += context.getString(R.string.activity_task_due_date, formatDate(it)) }
        task.completedAtEpoch?.let {
            metadata += context.getString(R.string.activity_task_completed_date, formatTimestamp(it))
        }
        addView(TextView(context).apply {
            text = metadata.joinToString("\n")
            setTextColor(context.getColor(R.color.text_secondary))
            textSize = 12f
            setPadding(0, context.dp(6), 0, 0)
        })
        val actions = LinearLayout(context).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
        }
        if (showComplete) {
            actions.addView(Button(context).apply {
                setText(R.string.activity_task_complete)
                setOnClickListener { onComplete() }
            })
        }
        if (showManage) {
            actions.addView(Button(context).apply {
                setText(R.string.activities_manage_category)
                setOnClickListener { onManage() }
            })
        }
        if (showEdit) {
            actions.addView(Button(context).apply {
                setText(R.string.activity_task_edit)
                setOnClickListener { onEdit() }
            })
        }
        if (showDelete) {
            actions.addView(Button(context).apply {
                setText(R.string.activity_task_delete)
                setOnClickListener { onDelete() }
            })
        }
        addView(actions)
    }
}

private fun ActivityCategory.titleResource(): Int = when (this) {
    ActivityCategory.READING -> R.string.activity_category_reading
    ActivityCategory.TRADING -> R.string.activity_category_trading
    ActivityCategory.CODING -> R.string.activity_category_coding
    ActivityCategory.DESIGNING -> R.string.activity_category_designing
}

private fun formatDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault()))

private fun formatTimestamp(epoch: Long): String =
    Instant.ofEpochMilli(epoch)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("MMM d, yyyy h:mm a", Locale.getDefault()))

private fun android.content.Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density).toInt()

private fun editorChildParams(context: android.content.Context, top: Int) =
    LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply {
        topMargin = context.dp(top)
    }
