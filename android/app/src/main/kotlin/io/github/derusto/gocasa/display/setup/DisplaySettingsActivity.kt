package io.github.derusto.gocasa.display.setup

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.github.derusto.gocasa.display.DisplayMode
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.ServerPickerActivity
import io.github.derusto.gocasa.display.WallSettings
import io.github.derusto.gocasa.display.camerawake.CameraWakeService
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatus
import io.github.derusto.gocasa.display.camerawake.CameraWakeStatusBoard
import io.github.derusto.gocasa.display.server.GoCasaApi
import io.github.derusto.gocasa.display.update.UpdateSection
import java.util.concurrent.Executors

/** Display settings: the mode, the version and update, each setup step's status with a Fix, and the mode's own controls. */
class DisplaySettingsActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var steps: ServerPermissionsSection
    private var wallControls: WallControlsSection? = null
    private val onCameraStatus: (CameraWakeStatus) -> Unit = { status -> wallControls?.showCameraStatus(status) }
    private val updates = UpdateSection(this)
    private var gate: AdminPinGate? = null
    private var unlocked = false
    private var serverUrl: String? = null
    private val memberLoader = Executors.newSingleThreadExecutor()
    private var memberDialog: AlertDialog? = null
    private var memberSection: MemberSettingsSection? = null
    private var homeLauncherSwitch: Switch? = null
    private var homeLauncherWarning: TextView? = null
    private var changingHomeLauncher = false
    private var homeRoleRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = WallSettings(this)
        updates.restore(savedInstanceState)
    }

    private fun showPinGate() {
        serverUrl = settings.savedServer?.url
        // Only the corner hold gates Change server when no PIN can be checked; the update badge doesn't.
        val changeServer = if (intent.getBooleanExtra(EXTRA_CORNER_HOLD, false)) ::changeServer else null
        val pinGate = AdminPinGate(this, serverUrl?.let(::GoCasaApi), ::unlock, ::finish, onChangeServer = changeServer)
        gate = pinGate
        setContentView(pinGate.view)
    }

    /** The picker opens the display on the new server, which then needs its own PIN here. */
    private fun changeServer() {
        startActivity(Intent(this, ServerPickerActivity::class.java))
        finish()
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
        val pad = dp(24)
        setPadding(pad, dp(16), pad, pad)
        titleBar()
        homeLauncherControl()
        modeSwitch()
        updates.addTo(this)
        if (settings.displayMode == DisplayMode.MEMBER) {
            memberSection = MemberSettingsSection(this@DisplaySettingsActivity, settings).also { it.addTo(this) }
        }
        steps = ServerPermissionsSection(
            this@DisplaySettingsActivity,
            settings,
            { homeRoleRequested },
            {
                homeRoleRequested = true
                DeviceSetup.fix(this@DisplaySettingsActivity, SetupStep.HOME_APP)
            },
        ).also { it.addTo(this) }
        if (settings.displayMode == DisplayMode.WALL) {
            wallControls = WallControlsSection(this@DisplaySettingsActivity, settings, ::showSteps).also { it.addTo(this) }
        }
    }

    private fun LinearLayout.homeLauncherControl() {
        sectionTitle(R.string.settings_home_launcher, top = 8)
        homeLauncherSwitch = Switch(context).apply {
            text = getString(R.string.settings_home_launcher)
            isChecked = DeviceSetup.homeLauncherEnabled(this@DisplaySettingsActivity)
            setOnCheckedChangeListener { _, enabled ->
                if (changingHomeLauncher) return@setOnCheckedChangeListener
                DeviceSetup.setHomeLauncherEnabled(this@DisplaySettingsActivity, enabled)
                if (enabled) {
                    homeRoleRequested = true
                    DeviceSetup.requestHomeRole(this@DisplaySettingsActivity)
                } else homeRoleRequested = false
                showSteps()
            }
        }.also(::addView)
        homeLauncherWarning = text(size = 16f, top = 0, value = getString(R.string.settings_home_launcher_off_warning)).apply {
            shown(!DeviceSetup.homeLauncherEnabled(this@DisplaySettingsActivity))
        }
    }

    /** The title with Back to display beside it, so leaving never needs a scroll to the end. */
    private fun LinearLayout.titleBar() {
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.text(size = 26f, top = 0, value = getString(R.string.settings_title), params = fillWidth())
        bar.button(R.string.settings_back_to_display, roomy = true) { finish() }
        addView(bar)
    }

    private fun LinearLayout.modeSwitch() {
        sectionTitle(R.string.display_mode_title, top = 8)
        val current = settings.displayMode
        val group = RadioGroup(context)
        val wall = radio(R.string.display_mode_wall).also(group::addView)
        val member = radio(R.string.display_mode_member).also(group::addView)
        val selectedId = if (current == DisplayMode.WALL) wall.id else member.id
        group.check(selectedId)
        lateinit var holdHint: TextView
        lateinit var apply: Button
        columns(
            left = { addView(group) },
            right = {
                holdHint = text(size = 16f, top = 4, value = getString(current.settingsHoldHint)).apply {
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                }
                val buttons = LinearLayout(context)
                apply = buttons.button(R.string.display_mode_apply, roomy = true) {
                    if (settings.savedServer?.url != serverUrl) {
                        recreate()
                    } else if (member.isChecked) {
                        chooseMember()
                    } else {
                        settings.displayMode = DisplayMode.WALL
                        finish()
                    }
                }
                if (current == DisplayMode.MEMBER) {
                    buttons.button(R.string.member_choose, roomy = true, onClick = ::chooseMember)
                }
                addView(buttons)
            },
        )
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
                    else -> choices.setSingleChoiceItems(
                        members.map { it.name }.toTypedArray(),
                        members.indexOfFirst { it.id == settings.memberId },
                    ) { picker, index ->
                        picker.dismiss()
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

    override fun onStart() {
        super.onStart()
        if (!unlocked) showPinGate()
        if (wallControls != null) CameraWakeStatusBoard.addListener(onCameraStatus)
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
            steps.forget()
            wallControls = null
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
        if (requestCode == DeviceSetup.REQUEST_STEP && homeRoleRequested && DeviceSetup.homeOwner(this) != HomeOwner.GO_CASA) {
            homeRoleRequested = true
        }
        showSteps()
        updates.onActivityResult(requestCode)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        showSteps()

    private fun showSteps() {
        if (!unlocked) return
        val status = DeviceSetup.status(this)
        homeLauncherSwitch?.let {
            changingHomeLauncher = true
            val enabled = DeviceSetup.homeLauncherEnabled(this)
            it.isChecked = enabled
            homeLauncherWarning?.shown(!enabled)
            changingHomeLauncher = false
        }
        steps.refresh(status)
        wallControls?.refresh(status)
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

        /** Set when the corner hold opened Display settings. */
        const val EXTRA_CORNER_HOLD = "cornerHold"
        const val SECTION_UPDATES = "updates"
    }
}
