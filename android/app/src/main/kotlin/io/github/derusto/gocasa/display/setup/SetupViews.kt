package io.github.derusto.gocasa.display.setup

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import io.github.derusto.gocasa.display.DisplayMode
import io.github.derusto.gocasa.display.R

/**
 * The words of one setup step, shared by First-run setup and Display settings.
 * [status] is the step's state in Display settings once it is done.
 */
internal class StepCopy(
    val title: Int, val body: Int, val loss: Int, val action: Int, val done: Int, val label: Int, val status: Int,
)

internal val SetupStep.copy: StepCopy
    get() = when (this) {
        SetupStep.SERVER -> StepCopy(
            R.string.setup_server_title, R.string.setup_server_body, R.string.setup_server_loss,
            R.string.setup_server_action, R.string.setup_server_done, R.string.settings_step_server,
            R.string.settings_status_connected,
        )
        SetupStep.HOME_APP -> StepCopy(
            R.string.setup_home_title, R.string.setup_home_body, R.string.setup_home_loss,
            R.string.setup_home_action, R.string.setup_home_done, R.string.settings_step_home,
            R.string.settings_status_set,
        )
        SetupStep.DEVICE_ADMIN -> StepCopy(
            R.string.setup_admin_title, R.string.setup_admin_body, R.string.setup_admin_loss,
            R.string.setup_admin_action, R.string.setup_admin_done, R.string.settings_step_admin,
            R.string.settings_status_allowed,
        )
        SetupStep.CAMERA -> StepCopy(
            R.string.setup_camera_title, R.string.setup_camera_body, R.string.setup_camera_loss,
            R.string.setup_camera_action, R.string.setup_camera_done, R.string.settings_step_camera,
            R.string.settings_status_allowed,
        )
        SetupStep.LOCK_SCREEN -> StepCopy(
            R.string.setup_lock_title, R.string.setup_lock_body, R.string.setup_lock_loss,
            R.string.setup_lock_action, R.string.setup_lock_done, R.string.settings_step_lock,
            R.string.settings_status_lock_none,
        )
    }

internal const val WARNING_COLOR = 0xFFFFB74D.toInt()
internal const val OK_COLOR = 0xFF81C784.toInt()

internal val DisplayMode.settingsHoldHint: Int
    get() = when (this) {
        DisplayMode.WALL -> R.string.settings_hold_wall
        DisplayMode.MEMBER -> R.string.settings_hold_member
    }

/** How to reach Display settings once this mode is on, said before switching to it. */
internal val DisplayMode.afterSwitchHint: Int
    get() = when (this) {
        DisplayMode.WALL -> R.string.settings_after_switch_wall
        DisplayMode.MEMBER -> R.string.settings_after_switch_member
    }

/** What the person calls this device's display, for words shared by both modes. */
internal val DisplayMode.displayName: Int
    get() = when (this) {
        DisplayMode.WALL -> R.string.display_mode_wall
        DisplayMode.MEMBER -> R.string.display_mode_member
    }

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun LinearLayout.text(
    size: Float = 18f,
    color: Int? = null,
    top: Int = 8,
    value: CharSequence = "",
    params: LinearLayout.LayoutParams? = null,
) = TextView(context).apply {
    textSize = size
    text = value
    color?.let(::setTextColor)
    setPadding(0, context.dp(top), 0, 0)
}.also { if (params == null) addView(it) else addView(it, params) }

/** Layout params that share the row's spare width equally with other weight-1 views. */
internal fun fillWidth() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

/** The smallest comfortable touch target. */
internal const val TOUCH_TARGET_DP = 48

/** A [Button] in the layout; [roomy] makes it a full 48 dp touch target, at least [minWidth] dp wide. */
internal fun LinearLayout.button(label: Int, roomy: Boolean = false, minWidth: Int = 0, onClick: () -> Unit) = Button(context).apply {
    text = context.getString(label)
    if (roomy) minHeight = context.dp(TOUCH_TARGET_DP)
    if (minWidth > 0) setMinWidth(context.dp(minWidth))
    setOnClickListener { onClick() }
}.also {
    addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
}

internal fun LinearLayout.radio(label: Int) = RadioButton(context).apply {
    setText(label)
    textSize = 17f
    minHeight = context.dp(TOUCH_TARGET_DP)
}

/** A section title; Display settings' screens are short, so titles stay compact. */
internal fun LinearLayout.sectionTitle(label: Int, top: Int = 20) =
    text(size = 20f, top = top, value = context.getString(label))

/** A [row] of two equal columns, to use the width of a landscape screen. */
internal fun LinearLayout.columns(gap: Int = 24, left: LinearLayout.() -> Unit, right: LinearLayout.() -> Unit) {
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
    }
    fun column(endMargin: Int, build: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        build()
    }.also { row.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = endMargin } ) }
    column(context.dp(gap), left)
    column(0, right)
    addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
}

/** A thicker track, so a slider is easy to see. Add it with [sliderParams] for a 48 dp touch height. */
internal fun SeekBar.roomy() {
    progressDrawable = context.getDrawable(R.drawable.settings_slider_track)
    splitTrack = false
}

internal fun Context.sliderParams() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(TOUCH_TARGET_DP))

internal fun View.shown(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}
