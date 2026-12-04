package com.personal.dailyfocus

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.File
import android.animation.ValueAnimator
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.AdapterView
import com.personal.dailyfocus.repository.AnalyticsRepository
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.launch

class AnalyticsNavigationFragment : Fragment(R.layout.fragment_analytics) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val activitySpinner = view.findViewById<Spinner>(R.id.activityPeriodSpinner)
        val vocabularySpinner = view.findViewById<Spinner>(R.id.vocabularyPeriodSpinner)
        activitySpinner.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Today", "This Week", "This Month", "This Year"),
        )
        vocabularySpinner.adapter = ArrayAdapter(
            requireContext(),
            android.R.layout.simple_spinner_dropdown_item,
            listOf("This Week", "This Month"),
        )
        activitySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, item: View?, position: Int, id: Long) =
                loadActivity(view, position)
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        vocabularySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, item: View?, position: Int, id: Long) =
                loadVocabulary(view, position)
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun loadActivity(root: View, position: Int) {
        val today = LocalDate.now()
        val (start, end) = when (position) {
            0 -> today to today
            1 -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) to
                today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            2 -> today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
            else -> today.withDayOfYear(1) to today.withDayOfYear(today.lengthOfYear())
        }
        lifecycleScope.launch {
            val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
            val model = AnalyticsRepository(database).getActivityPerformance(start, end)
            val text = root.findViewById<TextView>(R.id.activityPerformanceText)
            val completedSegment = root.findViewById<View>(R.id.activityCompletedSegment)
            val incompleteSegment = root.findViewById<View>(R.id.activityIncompleteSegment)
            if (model.percentage == null) {
                text.setText(R.string.analytics_no_activity_data)
                animateSegments(completedSegment, incompleteSegment, 0, 0)
            } else {
                val incomplete = 100 - model.percentage
                text.text = getString(
                    R.string.analytics_activity_values,
                    model.percentage,
                    incomplete,
                )
                animateSegments(completedSegment, incompleteSegment, model.percentage, incomplete)
            }
        }
    }

    private fun loadVocabulary(root: View, position: Int) {
        val today = LocalDate.now()
        val (start, end) = if (position == 0) {
            today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) to
                today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        } else {
            today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
        }
        lifecycleScope.launch {
            val database = (requireContext().applicationContext as DailyFocusApplication).awaitRoomDatabase()
            val model = AnalyticsRepository(database).getVocabularyConsistency(start, end)
            val text = root.findViewById<TextView>(R.id.vocabularyConsistencyText)
            text.text = getString(
                R.string.analytics_vocabulary_values,
                model.visitedDays,
                model.totalDays,
                model.percentage,
            )
            animateSegments(
                root.findViewById(R.id.vocabularyVisitedSegment),
                root.findViewById(R.id.vocabularyMissedSegment),
                model.percentage,
                100 - model.percentage,
            )
        }
    }

    private fun animateSegments(green: View, red: View, greenPercent: Int, redPercent: Int) {
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 350
            addUpdateListener { animation ->
                val fraction = animation.animatedFraction
                setSegmentWeight(green, greenPercent * fraction)
                setSegmentWeight(red, redPercent * fraction)
            }
        }
        animator.start()
    }

    private fun setSegmentWeight(view: View, weight: Float) {
        val params = view.layoutParams as android.widget.LinearLayout.LayoutParams
        params.width = 0
        params.weight = weight
        view.layoutParams = params
    }
}

class ProfileNavigationFragment : Fragment(R.layout.fragment_profile) {
    private lateinit var preferencesRepository: FocusRepository
    private lateinit var lockSwitch: SwitchMaterial
    private var updatingLockSwitch = false

    private val profilePhotoPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                try {
                    val path = ProfileImageStorage.save(requireContext(), uri)
                    if (preferencesRepository.setProfileImagePath(path)) {
                        bindProfile()
                    } else {
                        Toast.makeText(requireContext(), R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                    }
                } catch (exception: java.io.IOException) {
                    android.util.Log.e(TAG_PROFILE, "Could not process the selected profile image.", exception)
                    Toast.makeText(requireContext(), R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                } catch (exception: SecurityException) {
                    android.util.Log.e(TAG_PROFILE, "Could not access the selected profile image.", exception)
                    Toast.makeText(requireContext(), R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                } catch (exception: IllegalArgumentException) {
                    android.util.Log.e(TAG_PROFILE, "The selected profile image is invalid.", exception)
                    Toast.makeText(requireContext(), R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                }
            }
        }

    private val overlaySettingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (Settings.canDrawOverlays(requireContext())) continueScreenOnSetup()
            refreshLockStatus()
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) enableScreenOnDisplay()
            refreshLockStatus()
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        preferencesRepository = FocusRepository(requireContext().applicationContext)
        lockSwitch = view.findViewById(R.id.profileLockSwitch)
        lockSwitch.setOnCheckedChangeListener { _, enabled ->
            if (!updatingLockSwitch) toggleScreenOnDisplay(enabled)
        }
        view.findViewById<ImageButton>(R.id.profileEditButton).setOnClickListener { showEditProfile() }
        bindProfile()
        refreshLockStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::preferencesRepository.isInitialized) refreshLockStatus()
        bindProfile()
    }

    private fun bindProfile() {
        val root = view ?: return
        val name = preferencesRepository.getProfileName()
        root.findViewById<TextView>(R.id.profileName).text =
            name.ifBlank { getString(R.string.profile_name_fallback) }
        val image = root.findViewById<ImageView>(R.id.profileImage)
        val bitmap = preferencesRepository.getProfileImagePath()
            ?.let(::File)
            ?.takeIf(File::exists)
            ?.let(ProfileImageStorage::loadForDisplay)
        if (bitmap == null) {
            image.setImageResource(R.drawable.ic_profile)
        } else {
            image.setImageBitmap(bitmap)
        }
    }

    private fun showEditProfile() {
        val dialog = BottomSheetDialog(requireContext())
        val input = EditText(requireContext()).apply {
            setText(preferencesRepository.getProfileName())
            hint = getString(R.string.profile_name_hint)
        }
        val photoButton = android.widget.Button(requireContext()).apply {
            setText(R.string.profile_choose_picture)
            setOnClickListener {
                profilePhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
        val saveButton = android.widget.Button(requireContext()).apply {
            setText(R.string.save)
        }
        val layout = android.widget.LinearLayout(requireContext()).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 36, 48, 48)
            addView(input)
            addView(photoButton)
            addView(saveButton)
        }
        dialog.setContentView(layout)
        saveButton.setOnClickListener {
            val name = input.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                input.error = getString(R.string.profile_name_required)
                return@setOnClickListener
            }
            if (!preferencesRepository.setProfileName(name)) {
                Toast.makeText(requireContext(), R.string.profile_save_failed, Toast.LENGTH_LONG).show()
            } else {
                bindProfile()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun refreshLockStatus() {
        val root = view ?: return
        val status = root.findViewById<TextView>(R.id.profileLockStatus)
        val supported = Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM
        if (!supported) {
            root.findViewById<View>(R.id.profileLockCard).visibility = View.GONE
            return
        }
        root.findViewById<View>(R.id.profileLockCard).visibility = View.VISIBLE
        if (preferencesRepository.isScreenOnDisplayEnabled() && !hasScreenOnPermissions()) {
            requireContext().stopService(Intent(requireContext(), ScreenOnDisplayService::class.java))
            preferencesRepository.setScreenOnDisplayEnabled(false)
        }
        updatingLockSwitch = true
        lockSwitch.isChecked = preferencesRepository.isScreenOnDisplayEnabled()
        updatingLockSwitch = false
        status.setText(if (lockSwitch.isChecked) R.string.screen_on_enabled else R.string.screen_on_disabled)
    }

    private fun toggleScreenOnDisplay(enabled: Boolean) {
        if (!enabled) {
            if (preferencesRepository.setScreenOnDisplayEnabled(false)) {
                requireContext().stopService(Intent(requireContext(), ScreenOnDisplayService::class.java))
            }
        } else {
            continueScreenOnSetup()
        }
        refreshLockStatus()
    }

    private fun continueScreenOnSetup() {
        if (!Settings.canDrawOverlays(requireContext())) {
            overlaySettingsLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${requireContext().packageName}"),
                ),
            )
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        enableScreenOnDisplay()
    }

    private fun enableScreenOnDisplay() {
        if (!preferencesRepository.setScreenOnDisplayEnabled(true)) {
            Toast.makeText(requireContext(), R.string.screen_on_setup_failed, Toast.LENGTH_LONG).show()
            refreshLockStatus()
            return
        }
        try {
            ContextCompat.startForegroundService(
                requireContext(),
                Intent(requireContext(), ScreenOnDisplayService::class.java),
            )
        } catch (_: Exception) {
            preferencesRepository.setScreenOnDisplayEnabled(false)
        }
        refreshLockStatus()
    }

    private fun hasScreenOnPermissions(): Boolean =
        Settings.canDrawOverlays(requireContext()) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    requireContext(),
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED)

    private companion object {
        const val TAG_PROFILE = "ProfileNavigationFragment"
    }
}
