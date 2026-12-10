package io.github.derusto.gocasa.display.setup

import android.app.Activity
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.WallSettings
import io.github.derusto.gocasa.display.camerawake.CameraWakeState
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatus
import kotlin.math.roundToInt

/** The Wall's Wake sensitivity with a live motion meter, beside the Night mode black screen choice. */
internal class WallControlsSection(
    private val activity: Activity,
    private val settings: WallSettings,
    private val onScreenOffChanged: () -> Unit,
    private val onSaved: () -> Unit,
) {
    private lateinit var levelText: TextView
    private lateinit var meter: ProgressBar
    private lateinit var motion: TextView
    private lateinit var overlayNote: TextView
    private var lastScore: Double? = null
    private var cameraRunning = false

    fun addTo(parent: LinearLayout) = parent.columns(left = { sensitivity() }, right = { screenOff() })

    fun showCameraStatus(status: CameraWakeStatus) {
        cameraRunning = status.state == CameraWakeState.RUNNING
        lastScore = status.score
        meter.progress = if (cameraRunning) lastScore?.roundToInt() ?: 0 else 0
        motion.text = if (cameraRunning) {
            motionNow(lastScore, settings.wakeSensitivity)?.let(activity::getString)
                ?: activity.getString(R.string.settings_camera_starting)
        } else {
            activity.getString(
                when (status.state) {
                    CameraWakeState.OFF -> R.string.settings_camera_off
                    CameraWakeState.STARTING -> R.string.settings_camera_starting
                    CameraWakeState.NOT_SENDING_FRAMES -> R.string.settings_camera_no_frames
                    else -> R.string.settings_camera_none
                },
            )
        }
    }

    /** The black overlay is used, and the note says why, when Real off is chosen without device admin. */
    fun refresh(status: SetupStatus) = overlayNote.shown(settings.realOff && !status.deviceAdmin)

    private fun LinearLayout.sensitivity() {
        sectionTitle(R.string.settings_sensitivity_title)
        levelText = text(size = 16f, top = 4)
        addView(SeekBar(context).apply {
            roomy()
            max = MAX_SCORE
            progress = settings.wakeSensitivity.roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    // The Camera wake service reads it on each frame, so the change is live.
                    if (fromUser) {
                        settings.wakeSensitivity = value.toDouble()
                        onSaved()
                    }
                    showSensitivity()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
            contentDescription = context.getString(R.string.settings_sensitivity_title)
        }, context.sliderParams())
        val ends = LinearLayout(context)
        fun end(label: Int, gravity: Int) = TextView(context).apply {
            textSize = 14f
            setText(label)
            this.gravity = gravity
        }.also { ends.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        end(R.string.settings_sensitivity_easy, Gravity.START)
        end(R.string.settings_sensitivity_hard, Gravity.END)
        addView(ends)
        meter = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = MAX_SCORE }
        addView(meter, LinearLayout.LayoutParams(-1, context.dp(12)).apply { topMargin = context.dp(12) })
        motion = text(size = 15f, top = 4)
        showSensitivity()
    }

    private fun showSensitivity() {
        val value = settings.wakeSensitivity.roundToInt()
        levelText.setText(sensitivityWords(value))
        meter.secondaryProgress = value // The mark the score must reach.
        if (cameraRunning) motionNow(lastScore, settings.wakeSensitivity)?.let(motion::setText)
    }

    private fun LinearLayout.screenOff() {
        sectionTitle(R.string.settings_screen_off_title)
        text(size = 15f, top = 2, value = context.getString(R.string.settings_screen_off_help))
        val group = RadioGroup(context)
        val realOff = radio(R.string.settings_real_off).also(group::addView)
        val overlay = radio(R.string.settings_black_overlay).also(group::addView)
        (if (settings.realOff) realOff else overlay).isChecked = true
        group.setOnCheckedChangeListener { _, _ ->
            settings.realOff = realOff.isChecked
            onSaved()
            onScreenOffChanged()
        }
        addView(group)
        overlayNote = text(size = 15f, color = WARNING_COLOR, top = 4, value = context.getString(R.string.settings_overlay_without_admin))
    }

    private companion object {
        const val MAX_SCORE = 255
    }
}
