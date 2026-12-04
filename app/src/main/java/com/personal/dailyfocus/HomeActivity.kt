package com.personal.dailyfocus

import android.os.Bundle
import android.content.Intent
import android.content.res.ColorStateList
import android.widget.ImageButton
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.MenuItemCompat
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.personal.dailyfocus.repository.ActivityCategory
import com.personal.dailyfocus.repository.NotificationsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class HomeActivity : AppCompatActivity() {
    private var selectedTabId: Int = R.id.nav_vocabulary
    private lateinit var bottomNavigationView: BottomNavigationView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = FocusRepository(applicationContext)
        if (!preferences.hasProfile()) {
            startActivity(Intent(this, ProfileSetupActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_home)

        val toolbar = findViewById<MaterialToolbar>(R.id.topAppBar)
        setSupportActionBar(toolbar)
        findViewById<ImageButton>(R.id.profileButton).setOnClickListener {
            openProfileScreen()
        }

        bottomNavigationView = findViewById(R.id.bottomNavigationView)
        applyNavigationIconColors()
        bottomNavigationView.setOnItemSelectedListener { item ->
            selectTab(item.itemId)
            true
        }

        supportFragmentManager.addOnBackStackChangedListener {
            val topEntry = supportFragmentManager.getBackStackEntryCount()
            if (topEntry == 0) {
                toolbar.title = getTitleForTab(selectedTabId)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (supportFragmentManager.backStackEntryCount > 0) {
                    supportFragmentManager.popBackStack()
                    return
                }
                finish()
            }
        })

        val notificationCategory = intent.getStringExtra(NotificationDelivery.EXTRA_ACTIVITY_CATEGORY)
            ?.let { value -> ActivityCategory.entries.firstOrNull { it.databaseValue == value } }
        val notificationId = intent.takeIf { it.hasExtra(NotificationDelivery.EXTRA_NOTIFICATION_ID) }
            ?.getLongExtra(NotificationDelivery.EXTRA_NOTIFICATION_ID, -1L)
            ?.takeIf { it > 0L }
        if (savedInstanceState != null && notificationId == null) {
            selectedTabId = savedInstanceState.getInt(KEY_SELECTED_TAB, R.id.nav_vocabulary)
        } else if (intent.getBooleanExtra(EXTRA_OPEN_VOCABULARY, false)) {
            selectedTabId = R.id.nav_vocabulary
        } else if (notificationId != null) {
            selectedTabId = if (notificationCategory == null) R.id.nav_reports else R.id.nav_activities
        }
        selectTab(selectedTabId, notificationCategory)
        notificationId?.let(::markNotificationRead)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val category = intent.getStringExtra(NotificationDelivery.EXTRA_ACTIVITY_CATEGORY)
            ?.let { value -> ActivityCategory.entries.firstOrNull { it.databaseValue == value } }
        val notificationId = intent.takeIf { it.hasExtra(NotificationDelivery.EXTRA_NOTIFICATION_ID) }
            ?.getLongExtra(NotificationDelivery.EXTRA_NOTIFICATION_ID, -1L)
            ?.takeIf { it > 0L }
        val tab = if (category == null) R.id.nav_reports else R.id.nav_activities
        selectTab(tab, category)
        notificationId?.let(::markNotificationRead)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_SELECTED_TAB, selectedTabId)
        super.onSaveInstanceState(outState)
    }

    fun openActivities(category: ActivityCategory? = null) {
        selectTab(R.id.nav_activities, category)
    }

    private fun selectTab(tabId: Int, initialCategory: ActivityCategory? = null) {
        selectedTabId = tabId
        val toolbar = findViewById<MaterialToolbar>(R.id.topAppBar)
        toolbar.title = getTitleForTab(tabId)

        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        bottomNavigationView.menu.findItem(tabId).isChecked = true
        val fragment = when (tabId) {
            R.id.nav_vocabulary -> VocabularyNavigationFragment()
            R.id.nav_activities -> ActivitiesNavigationFragment.newInstance(initialCategory)
            R.id.nav_analytics -> AnalyticsNavigationFragment()
            R.id.nav_reports -> ReportsNavigationFragment()
            else -> ProfileNavigationFragment()
        }

        supportFragmentManager.beginTransaction()
            .replace(R.id.contentContainer, fragment, getTabTag(tabId))
            .commit()
    }

    private fun markNotificationRead(notificationId: Long) {
        lifecycleScope.launch {
            try {
                val database = (application as DailyFocusApplication).awaitRoomDatabase()
                NotificationsRepository(database).markRead(notificationId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                android.util.Log.e(TAG, "Could not mark notification $notificationId as read.", exception)
            }
        }
    }

    private fun openProfileScreen() {
        val toolbar = findViewById<MaterialToolbar>(R.id.topAppBar)
        toolbar.title = getString(R.string.profile_label)
        supportFragmentManager.beginTransaction()
            .replace(R.id.contentContainer, ProfileNavigationFragment(), TAG_PROFILE)
            .addToBackStack(TAG_PROFILE)
            .commit()
    }

    private fun getTitleForTab(tabId: Int): String {
        return when (tabId) {
            R.id.nav_vocabulary -> getString(R.string.vocabulary_label)
            R.id.nav_activities -> getString(R.string.activities_label)
            R.id.nav_analytics -> getString(R.string.analytics_label)
            R.id.nav_reports -> getString(R.string.reports_label)
            else -> getString(R.string.profile_label)
        }
    }

    private fun getTabTag(tabId: Int): String {
        return when (tabId) {
            R.id.nav_vocabulary -> "tab_vocabulary"
            R.id.nav_activities -> "tab_activities"
            R.id.nav_analytics -> "tab_analytics"
            R.id.nav_reports -> "tab_reports"
            else -> TAG_PROFILE
        }
    }

    private fun applyNavigationIconColors() {
        val colorsByItem = mapOf(
            R.id.nav_vocabulary to R.color.nav_vocabulary,
            R.id.nav_activities to R.color.nav_activities,
            R.id.nav_analytics to R.color.nav_analytics,
            R.id.nav_reports to R.color.nav_reports,
        )
        colorsByItem.forEach { (itemId, activeColor) ->
            val tint = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(getColor(activeColor), getColor(R.color.nav_icon_inactive)),
            )
            MenuItemCompat.setIconTintList(bottomNavigationView.menu.findItem(itemId), tint)
        }
    }

    companion object {
        const val TAG = "HomeActivity"
        const val TAG_PROFILE = "profile"
        const val KEY_SELECTED_TAB = "selected_tab"
        const val EXTRA_OPEN_VOCABULARY = "open_vocabulary"
    }
}
