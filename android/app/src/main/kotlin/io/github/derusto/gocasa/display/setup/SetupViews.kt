package io.github.derusto.gocasa.display.setup

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.DisplayMode
import io.github.derusto.gocasa.display.R

/** The words of one setup step, shared by First-run setup and Display settings. */
internal class StepCopy(val title: Int, val body: Int, val loss: Int, val action: Int, val done: Int, val label: Int)

internal val SetupStep.copy: StepCopy
    get() = when (this) {
        SetupStep.SERVER -> StepCopy(
            R.string.setup_server_title, R.string.setup_server_body, R.string.setup_server_loss,
            R.string.setup_server_action, R.string.setup_server_done, R.string.settings_step_server,
        )
        SetupStep.HOME_APP -> StepCopy(
            R.string.setup_home_title, R.string.setup_home_body, R.string.setup_home_loss,
            R.string.setup_home_action, R.string.setup_home_done, R.string.settings_step_home,
        )
        SetupStep.DEVICE_ADMIN -> StepCopy(
            R.string.setup_admin_title, R.string.setup_admin_body, R.string.setup_admin_loss,
            R.string.setup_admin_action, R.string.setup_admin_done, R.string.settings_step_admin,
        )
        SetupStep.CAMERA -> StepCopy(
            R.string.setup_camera_title, R.string.setup_camera_body, R.string.setup_camera_loss,
            R.string.setup_camera_action, R.string.setup_camera_done, R.string.settings_step_camera,
        )
        SetupStep.LOCK_SCREEN -> StepCopy(
            R.string.setup_lock_title, R.string.setup_lock_body, R.string.setup_lock_loss,
            R.string.setup_lock_action, R.string.setup_lock_done, R.string.settings_step_lock,
        )
    }

internal const val WARNING_COLOR = 0xFFFFB74D.toInt()
internal const val OK_COLOR = 0xFF81C784.toInt()

internal val DisplayMode.settingsHoldHint: Int
    get() = when (this) {
        DisplayMode.WALL -> R.string.settings_hold_wall
        DisplayMode.MEMBER -> R.string.settings_hold_member
    }

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun LinearLayout.text(size: Float = 18f, color: Int? = null, top: Int = 8, value: CharSequence = "") =
    TextView(context).apply {
        textSize = size
        text = value
        color?.let(::setTextColor)
        setPadding(0, context.dp(top), 0, 0)
    }.also(::addView)

internal fun LinearLayout.button(label: Int, onClick: () -> Unit) = Button(context).apply {
    text = context.getString(label)
    setOnClickListener { onClick() }
}.also {
    addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
}

internal fun View.shown(show: Boolean) {
    visibility = if (show) View.VISIBLE else View.GONE
}
