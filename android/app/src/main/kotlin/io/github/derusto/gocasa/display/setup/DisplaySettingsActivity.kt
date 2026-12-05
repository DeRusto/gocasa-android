package io.github.derusto.gocasa.display.setup

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import io.github.derusto.gocasa.display.DisplayMode
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.WallSettings
import io.github.derusto.gocasa.display.camerawake.CameraWakeService
import io.github.derusto.gocasa.display.camerawake.CameraWakeState
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatus
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatusBoard
import io.github.derusto.gocasa.display.server.GoCasaApi
import io.github.derusto.gocasa.display.update.UpdateSection
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Display settings: each setup step's status with a Fix, Wake sensitivity, the black screen, the version and update. */
class DisplaySettingsActivity : Activity() {
    private lateinit var settings: WallSettings
    private val stepRows = mutableMapOf<SetupStep, Pair<TextView, Button>>()
    private lateinit var sensitivityValue: TextView
    private lateinit var scoreMeter: ProgressBar
    private lateinit var scoreText: TextView
    private lateinit var realOff: RadioButton
    private lateinit var overlayNote: TextView
    private val onCameraStatus: (CameraWakeStatus) -> Unit = ::showCameraStatus
    private val updates = UpdateSection(this)
    private var gate: AdminPinGate? = null
    private var unlocked = false
    private var serverUrl: String? = null
    private val memberLoader = Executors.newSingleThreadExecutor()
    private var memberDialog: AlertDialog? = null
    private var memberSection: MemberSettingsSection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = WallSettings(this)
        updates.restore(savedInstanceState)
    }

    private fun showPinGate() {
        serverUrl = settings.savedServer?.url
        val pinGate = AdminPinGate(this, serverUrl?.let(::GoCasaApi), ::unlock, ::finish)
        gate = pinGate
        setContentView(pinGate.view)
    }

    private fun unlock() {
        if (isFinishing || gate == null) return
        if (settings.savedServer?.url != serverUrl) {
            recreate()
            return
        }
        gate?.close()
        gate = null
        unlocked = true
        val scroll = ScrollView(this).apply { addView(content()) }
        setContentView(scroll)
        // The Wall's update badge opens the update section.
        if (intent.getStringExtra(EXTRA_SECTION) == SECTION_UPDATES) {
            scroll.post { scroll.scrollTo(0, updates.heading.top) }
        }
        if (settings.displayMode == DisplayMode.WALL) CameraWakeStatusBoard.addListener(onCameraStatus)
        showSteps()
    }

    private fun content() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(32)
        setPadding(pad, pad, pad, pad)
        text(size = 28f, top = 0, value = getString(R.string.settings_title))
        modeSwitch()
        if (settings.displayMode == DisplayMode.MEMBER) {
            button(R.string.member_choose, ::chooseMember)
            memberSection = MemberSettingsSection(this@DisplaySettingsActivity, settings).also { it.addTo(this) }
        }
        SetupStep.entries.forEach { step -> addView(stepRow(step)) }
        if (settings.displayMode == DisplayMode.WALL) {
            sensitivity()
            screenOff()
        }
        updates.addTo(this)
        button(R.string.settings_back_to_display) { finish() }.also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16) }
    }

    private fun LinearLayout.modeSwitch() {
        text(size = 22f, top = 16, value = getString(R.string.display_mode_title))
        val current = settings.displayMode
        val group = RadioGroup(context)
        val wall = RadioButton(context).apply { setText(R.string.display_mode_wall) }.also(group::addView)
        val member = RadioButton(context).apply { setText(R.string.display_mode_member) }.also(group::addView)
        val selectedId = if (current == DisplayMode.WALL) wall.id else member.id
        group.check(selectedId)
        addView(group)
        val holdHint = text(size = 16f, value = getString(current.settingsHoldHint)).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val apply = button(R.string.display_mode_apply) {
            if (settings.savedServer?.url != serverUrl) {
                recreate()
            } else if (member.isChecked) {
                chooseMember()
            } else {
                settings.displayMode = DisplayMode.WALL
                finish()
            }
        }
        apply.isEnabled = false
        group.setOnCheckedChangeListener { _, checked ->
            val selected = if (checked == member.id) DisplayMode.MEMBER else DisplayMode.WALL
            holdHint.setText(selected.settingsHoldHint)
            apply.isEnabled = checked != selectedId
        }
    }

    private fun chooseMember() {
        val url = serverUrl ?: return
        val dialog = memberDialogBuilder().setMessage(R.string.member_loading_list).show()
        memberDialog = dialog
        memberLoader.execute {
            val members = GoCasaApi(url).members()
            runOnUiThread {
                if (!dialog.isShowing || isFinishing || isDestroyed) return@runOnUiThread
                dialog.dismiss()
                if (settings.savedServer?.url != url) {
                    recreate()
                    return@runOnUiThread
                }
                val choices = memberDialogBuilder()
                when {
                    members == null -> choices.setMessage(R.string.member_list_unavailable)
                        .setPositiveButton(R.string.admin_pin_retry) { _, _ -> chooseMember() }
                    members.isEmpty() -> choices.setMessage(R.string.member_list_empty)
                    else -> choices.setItems(members.map { it.name }.toTypedArray()) { _, index ->
                        if (settings.savedServer?.url != url) {
                            recreate()
                        } else {
                            settings.showMember(members[index].id)
                            CameraWakeService.stop(this)
                            finish()
                        }
                    }
                }
                memberDialog = choices.show()
            }
        }
    }

    private fun memberDialogBuilder() = AlertDialog.Builder(this)
        .setTitle(R.string.member_choose)
        .setNegativeButton(android.R.string.cancel, null)

    private fun stepRow(step: SetupStep) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, 0)
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            text(size = 20f, top = 0, value = getString(step.copy.label))
        }
        val state = labels.text(size = 15f, top = 2)
        addView(labels, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val label = if (step == SetupStep.SERVER) R.string.settings_change_server else R.string.settings_fix
        val fix = button(label) { DeviceSetup.fix(this@DisplaySettingsActivity, step) }
        fix.contentDescription = "${getString(label)} ${getString(step.copy.label)}"
        stepRows[step] = state to fix
    }

    private fun LinearLayout.sensitivity() {
        text(size = 22f, top = 32, value = getString(R.string.settings_sensitivity_title))
        sensitivityValue = text(size = 15f)
        addView(SeekBar(context).apply {
            max = MAX_SCORE
            progress = settings.wakeSensitivity.roundToInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    // The Camera wake service reads it on each frame, so the change is live.
                    if (fromUser) settings.wakeSensitivity = value.toDouble()
                    showSensitivity()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
            contentDescription = getString(R.string.settings_sensitivity_title)
        })
        scoreMeter = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply { max = MAX_SCORE }
        addView(scoreMeter)
        scoreText = text(size = 15f)
        showSensitivity()
    }

    private fun showSensitivity() {
        val value = settings.wakeSensitivity.roundToInt()
        sensitivityValue.text = getString(R.string.settings_sensitivity_value, value)
        scoreMeter.secondaryProgress = value // The mark the score must reach.
    }

    private fun showCameraStatus(status: CameraWakeStatus) {
        val score = status.score?.roundToInt()
        scoreMeter.progress = if (status.state == CameraWakeState.RUNNING) score ?: 0 else 0
        scoreText.text = when (status.state) {
            CameraWakeState.OFF -> getString(R.string.settings_camera_off)
            CameraWakeState.STARTING -> getString(R.string.settings_camera_starting)
            CameraWakeState.RUNNING -> score?.let { getString(R.string.settings_score, it) }
                ?: getString(R.string.settings_camera_starting)
            CameraWakeState.NOT_SENDING_FRAMES -> getString(R.string.settings_camera_no_frames)
            CameraWakeState.NO_CAMERA -> getString(R.string.settings_camera_none)
        }
    }

    private fun LinearLayout.screenOff() {
        text(size = 22f, top = 32, value = getString(R.string.settings_screen_off_title))
        val group = RadioGroup(context)
        realOff = RadioButton(context).apply { setText(R.string.settings_real_off) }.also(group::addView)
        val overlay = RadioButton(context).apply { setText(R.string.settings_black_overlay) }.also(group::addView)
        (if (settings.realOff) realOff else overlay).isChecked = true
        group.setOnCheckedChangeListener { _, _ ->
            settings.realOff = realOff.isChecked
            showSteps()
        }
        addView(group)
        overlayNote = text(size = 15f, color = WARNING_COLOR, value = getString(R.string.settings_overlay_without_admin))
    }

    override fun onStart() {
        super.onStart()
        if (!unlocked) showPinGate()
        if (::scoreMeter.isInitialized) CameraWakeStatusBoard.addListener(onCameraStatus)
    }

    override fun onPause() {
        gate?.clearPin()
        super.onPause()
    }

    override fun onStop() {
        memberDialog?.dismiss()
        memberDialog = null
        memberSection?.let {
            // Rebuild the Member settings after a fresh PIN check on return.
            it.close()
            memberSection = null
            stepRows.clear()
            unlocked = false
        }
        gate?.close()
        gate = null
        CameraWakeStatusBoard.removeListener(onCameraStatus)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (unlocked && settings.savedServer?.url != serverUrl) {
            recreate() // A different GoCasa must authorize its own settings.
            return
        }
        showSteps() // A Fix may have changed something.
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        showSteps()
        updates.onActivityResult(requestCode)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        showSteps()

    private fun showSteps() {
        if (!unlocked) return
        val status = DeviceSetup.status(this)
        stepRows.forEach { (step, row) ->
            val (state, fix) = row
            val done = status.isDone(step)
            val server = settings.savedServer
            state.text = if (step == SetupStep.SERVER && server != null) server.name ?: server.url else getString(
                when {
                    done -> R.string.settings_ok
                    step == SetupStep.LOCK_SCREEN -> R.string.settings_lock_set
                    step.required -> R.string.settings_missing
                    else -> R.string.settings_skipped
                },
            )
            state.setTextColor(if (done) OK_COLOR else WARNING_COLOR)
            fix.shown(!done || step == SetupStep.SERVER)
        }
        if (::overlayNote.isInitialized) overlayNote.shown(settings.realOff && !status.deviceAdmin)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        updates.save(outState)
    }

    override fun onDestroy() {
        memberLoader.shutdownNow()
        updates.stop()
        super.onDestroy()
    }

    companion object {
        /** Which section to open at: [SECTION_UPDATES]. */
        const val EXTRA_SECTION = "section"
        const val SECTION_UPDATES = "updates"
        private const val MAX_SCORE = 255
    }
}
