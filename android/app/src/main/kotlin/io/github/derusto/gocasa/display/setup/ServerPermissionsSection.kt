package io.github.derusto.gocasa.display.setup

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.WallSettings

/**
 * Display settings' server and permission steps, two to a row, each with its status and a Fix.
 * The Home app step holds the Act as the home screen switch, its one control.
 */
internal class ServerPermissionsSection(
    private val activity: Activity,
    private val settings: WallSettings,
    private val homeRoleFallback: () -> Boolean,
    private val requestHomeRole: () -> Unit,
    private val onHomeLauncherChanged: (Boolean) -> Unit,
) {
    private val rows = mutableMapOf<SetupStep, Pair<TextView, Button>>()
    private var homeSwitch: Switch? = null
    private var refreshing = false

    fun addTo(parent: LinearLayout) = with(parent) {
        sectionTitle(R.string.settings_setup_title)
        SetupStep.entries.chunked(COLUMNS).forEach { steps ->
            val row = LinearLayout(context).apply { isBaselineAligned = false }
            steps.forEachIndexed { index, step ->
                val last = index == COLUMNS - 1
                val cell = stepCell(step)
                row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (last) 0 else context.dp(24)
                })
            }
            // An odd last step keeps the width of a column instead of stretching across the row.
            repeat(COLUMNS - steps.size) {
                row.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            }
            addView(row)
        }
    }

    fun forget() = rows.clear()

    fun refresh(status: SetupStatus) {
        val launcherOn = DeviceSetup.homeLauncherEnabled(activity)
        homeSwitch?.let {
            refreshing = true
            it.isChecked = launcherOn
            refreshing = false
        }
        rows.forEach { (step, row) ->
            val (state, fix) = row
            val done = status.isDone(step)
            val server = settings.savedServer
            val homeOff = step == SetupStep.HOME_APP && !launcherOn
            state.text = if (homeOff) {
                activity.getString(R.string.settings_home_launcher_off_warning)
            } else if (step == SetupStep.HOME_APP && DeviceSetup.homeOwner(activity) == HomeOwner.KIOSK_SATELLITE) {
                activity.getString(R.string.settings_home_kiosk)
            } else if (step == SetupStep.SERVER && server != null) server.name ?: server.url else activity.getString(
                when {
                    done -> R.string.settings_ok
                    step == SetupStep.LOCK_SCREEN -> R.string.settings_lock_set
                    step.required -> R.string.settings_missing
                    else -> R.string.settings_skipped
                },
            )
            state.setTextColor(if (done) OK_COLOR else WARNING_COLOR)
            fix.shown(!homeOff && (!done || step == SetupStep.SERVER))
            if (step == SetupStep.HOME_APP && !done && DeviceSetup.homeOwner(activity) == HomeOwner.KIOSK_SATELLITE) {
                fix.text = activity.getString(R.string.setup_home_kiosk_action)
            } else if (step == SetupStep.HOME_APP && homeRoleFallback()) {
                fix.text = activity.getString(R.string.setup_home_settings_action)
            } else if (step != SetupStep.SERVER) fix.text = activity.getString(R.string.settings_fix)
        }
    }

    private fun stepCell(step: SetupStep) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(TOUCH_TARGET_DP)
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            text(size = 17f, top = 0, value = context.getString(step.copy.label))
        }
        val state = labels.text(size = 15f, top = 0)
        if (step == SetupStep.HOME_APP) homeSwitch = labels.homeSwitch()
        addView(labels, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val label = if (step == SetupStep.SERVER) R.string.settings_change_server else R.string.settings_fix
        val fix = button(label, roomy = true) {
            if (step == SetupStep.HOME_APP && DeviceSetup.homeOwner(activity) == HomeOwner.KIOSK_SATELLITE) {
                DeviceSetup.openKioskSatellite(activity)
            } else if (step == SetupStep.HOME_APP && homeRoleFallback()) {
                DeviceSetup.openHomeSettings(activity)
            } else if (step == SetupStep.HOME_APP) requestHomeRole() else DeviceSetup.fix(activity, step)
        }
        fix.contentDescription = "${context.getString(label)} ${context.getString(step.copy.label)}"
        rows[step] = state to fix
    }

    private fun LinearLayout.homeSwitch() = Switch(context).apply {
        setText(R.string.settings_home_launcher)
        textSize = 16f
        minHeight = context.dp(TOUCH_TARGET_DP)
        setOnCheckedChangeListener { _, enabled -> if (!refreshing) onHomeLauncherChanged(enabled) }
    }.also { addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }

    private companion object {
        const val COLUMNS = 2
    }
}
