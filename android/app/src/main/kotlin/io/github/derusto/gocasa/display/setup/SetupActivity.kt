package io.github.derusto.gocasa.display.setup

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.view.Gravity
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.derusto.gocasa.display.DisplayMode
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.WallDisplayActivity
import io.github.derusto.gocasa.display.WallSettings

/**
 * First-run setup: Welcome → Server → Home app → Device admin → Camera → Lock screen → Done.
 * Opened at one step only, it reopens a required step lost since setup finished.
 */
class SetupActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var screen: SetupScreen
    private var singleStep = false
    private var waitingForKiosk = false
    private var homeRoleRequested = false

    private lateinit var main: LinearLayout
    private lateinit var nav: LinearLayout
    private lateinit var progress: TextView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var loss: TextView
    private lateinit var status: TextView
    private lateinit var action: Button
    private lateinit var back: Button
    private lateinit var next: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = WallSettings(this)
        readIntent(intent)
        savedInstanceState?.getString(EXTRA_SCREEN)?.let { screen = SetupScreen.valueOf(it) }
        waitingForKiosk = savedInstanceState?.getBoolean(EXTRA_WAITING_FOR_KIOSK, false) ?: false
        homeRoleRequested = savedInstanceState?.getBoolean(EXTRA_HOME_ROLE_REQUESTED, false) ?: false
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(content())
        })
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback(::goBack),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent) {
        screen = intent.getStringExtra(EXTRA_SCREEN)?.let(SetupScreen::valueOf) ?: SetupScreen.WELCOME
        singleStep = intent.getBooleanExtra(EXTRA_SINGLE_STEP, false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_SCREEN, screen.name)
        outState.putBoolean(EXTRA_WAITING_FOR_KIOSK, waitingForKiosk)
        outState.putBoolean(EXTRA_HOME_ROLE_REQUESTED, homeRoleRequested)
    }

    /** The step's words on top, the navigation along the bottom edge, so landscape width is used. */
    private fun content() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(32), dp(24), dp(32), dp(16))
        main = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        title = main.text(size = 28f, top = 0)
        body = main.text(top = 12).readable()
        loss = main.text(color = WARNING_COLOR, top = 12).readable()
        status = main.text(color = OK_COLOR, top = 12).readable()
        action = main.button(R.string.setup_start, roomy = true, minWidth = ACTION_MIN_WIDTH_DP) { act() }
        (action.layoutParams as LinearLayout.LayoutParams).topMargin = dp(20)
        addView(main, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        nav = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            back = button(R.string.setup_back, roomy = true, minWidth = NAV_MIN_WIDTH_DP) { goBack() }
            // Between Back and Next, where it costs the short landscape screen no height.
            progress = text(size = 16f, top = 0, params = fillWidth()).apply { gravity = Gravity.CENTER }
            next = button(R.string.setup_next, roomy = true, minWidth = NAV_MIN_WIDTH_DP) { goNext() }
        }
        addView(
            nav,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) },
        )
    }

    /** A text view's maximum width only applies when it wraps its content, not when it fills the width. */
    private fun TextView.readable() = apply {
        maxWidth = dp(READING_WIDTH_DP)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    override fun onResume() {
        super.onResume()
        if (waitingForKiosk) {
            waitingForKiosk = false
            advanceIfDone()
            return
        }
        render() // A system screen may have granted or taken something meanwhile.
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DeviceSetup.REQUEST_STEP) {
            if (homeRoleRequested && !DeviceSetup.status(this).isDone(SetupStep.HOME_APP)) homeRoleRequested = true
            advanceIfDone()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == DeviceSetup.REQUEST_STEP) advanceIfDone()
    }

    private fun advanceIfDone() {
        val step = screen.step ?: return
        if (DeviceSetup.status(this).isDone(step)) goNext() else render()
    }

    private fun render() {
        val setupStatus = DeviceSetup.status(this)
        val step = screen.step
        val done = step != null && setupStatus.isDone(step)
        val display = getString(settings.displayMode.displayName)
        // Only the steps of the whole flow count; Welcome, Done and a single reopened step don't.
        progress.shown(step != null && !singleStep)
        step?.let { progress.text = getString(R.string.setup_progress, it.ordinal + 1, SetupStep.entries.size) }
        // Welcome and Done have little to say: centre them rather than leave the screen's lower half empty.
        main.gravity = if (step == null) Gravity.CENTER_VERTICAL else Gravity.TOP
        when (screen) {
            SetupScreen.WELCOME -> show(R.string.setup_welcome_title, R.string.setup_welcome_body, display)
            SetupScreen.DONE -> {
                title.setText(R.string.setup_done_title)
                body.text = getString(R.string.setup_done_body, getString(settings.displayMode.settingsHoldHint))
            }
            else -> if (step == SetupStep.HOME_APP && DeviceSetup.homeOwner(this) == HomeOwner.KIOSK_SATELLITE) {
                title.setText(step.copy.title)
                body.setText(R.string.setup_home_kiosk_body)
            } else show(step!!.copy.title, step.copy.body, display)
        }
        // A screen lock that is already None needs no warning or settings button.
        val nothingToAsk = done && step == SetupStep.LOCK_SCREEN
        body.shown(!nothingToAsk)
        loss.shown(step != null && !done && !(step == SetupStep.HOME_APP && DeviceSetup.homeOwner(this) == HomeOwner.KIOSK_SATELLITE))
        step?.let { loss.text = getString(it.copy.loss, display) }
        status.shown(done)
        if (done) status.text = doneText(step!!, display)

        action.shown(step == null || !nothingToAsk && (!done || step == SetupStep.SERVER))
        action.setText(
            when (screen) {
                SetupScreen.WELCOME -> R.string.setup_start
                SetupScreen.DONE -> when (settings.displayMode) {
                    DisplayMode.WALL -> R.string.setup_open_wall
                    DisplayMode.MEMBER -> R.string.setup_open_member
                }
                SetupScreen.SERVER -> if (done) R.string.settings_change_server else R.string.setup_server_action
                SetupScreen.HOME_APP -> if (DeviceSetup.homeOwner(this) == HomeOwner.KIOSK_SATELLITE) {
                    R.string.setup_home_kiosk_action
                } else step!!.copy.action
                else -> step!!.copy.action
            },
        )
        back.shown(!singleStep && screen != SetupScreen.WELCOME && screen != SetupScreen.DONE)
        next.shown(step != null)
        nav.shown(step != null)
        next.isEnabled = setupStatus.canLeave(screen)
        next.text = when {
            singleStep -> getString(R.string.settings_close, display)
            done || step?.required == true -> getString(R.string.setup_next)
            else -> getString(R.string.setup_skip)
        }
    }

    private fun show(titleText: Int, bodyText: Int, display: String) {
        title.setText(titleText)
        body.text = getString(bodyText, display)
    }

    private fun doneText(step: SetupStep, display: String): String {
        if (step != SetupStep.SERVER) return getString(step.copy.done, display)
        val server = settings.savedServer!!
        return getString(R.string.setup_server_done, server.name ?: server.url)
    }

    private fun act() {
        when (screen) {
            SetupScreen.WELCOME -> goNext()
            SetupScreen.DONE -> openWall()
            else -> {
                if (screen == SetupScreen.HOME_APP && DeviceSetup.homeOwner(this) == HomeOwner.KIOSK_SATELLITE) {
                    waitingForKiosk = true
                    DeviceSetup.openKioskSatellite(this)
                } else if (screen == SetupScreen.HOME_APP && homeRoleRequested) DeviceSetup.openHomeSettings(this)
                else {
                    homeRoleRequested = screen == SetupScreen.HOME_APP && DeviceSetup.homeOwner(this) != HomeOwner.KIOSK_SATELLITE
                    DeviceSetup.fix(this, screen.step!!)
                }
            }
        }
    }

    private fun goNext() {
        if (!DeviceSetup.status(this).canLeave(screen)) return render()
        if (singleStep) return openWall()
        screen = screen.next() ?: return openWall()
        render()
    }

    private fun goBack() {
        if (singleStep || screen == SetupScreen.DONE) return
        val previous = SetupScreen.entries.getOrNull(screen.ordinal - 1) ?: return
        screen = previous
        render()
    }

    // Back where predictive back is off (API 33 and older): the same as the callback.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = goBack()

    private fun openWall() {
        if (!singleStep) settings.setupFinished = true
        startActivity(Intent(this, WallDisplayActivity::class.java))
        finish()
    }

    companion object {
        private const val EXTRA_SCREEN = "screen"
        private const val EXTRA_SINGLE_STEP = "singleStep"
        private const val EXTRA_WAITING_FOR_KIOSK = "waitingForKiosk"
        private const val EXTRA_HOME_ROLE_REQUESTED = "homeRoleRequested"

        /** A line of words stays readable at about 55 characters, however wide the screen. */
        private const val READING_WIDTH_DP = 440
        private const val ACTION_MIN_WIDTH_DP = 200
        private const val NAV_MIN_WIDTH_DP = 120

        /** Opens setup at [screen]: the whole flow from Welcome, or only that one step. */
        fun open(context: Context, screen: SetupScreen) {
            context.startActivity(
                Intent(context, SetupActivity::class.java)
                    .putExtra(EXTRA_SCREEN, screen.name)
                    .putExtra(EXTRA_SINGLE_STEP, screen != SetupScreen.WELCOME),
            )
        }
    }
}
