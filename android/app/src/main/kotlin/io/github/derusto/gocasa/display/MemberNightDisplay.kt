package io.github.derusto.gocasa.display

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.server.GoCasaApi
import io.github.derusto.gocasa.display.setup.AdminPinGate
import io.github.derusto.gocasa.display.setup.DeviceSetup
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.setup.shown
import java.time.Instant
import java.util.Date

/** Native Member screens over the same WebView. The page and its recovery keep running underneath. */
internal class MemberNightDisplay(
    private val activity: Activity,
    private val settings: WallSettings,
    pickServer: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val refresh = Runnable(::showCurrent)
    private val idleDim = MemberIdleDim(activity.window)
    private var active = false
    private var state: MemberNightState? = null
    private var nightLight = true
    private var brightUntil = 0L
    private var offline = false
    private var pinDialog: Dialog? = null

    private val clock = label(44f)
    private val nextWake = label(16f)
    private val endNight = action(R.string.member_end_night, ::askToEndNight)
    private val pickAgain = action(R.string.unreachable_pick_again, pickServer)
    private val night = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(clock)
        addView(nextWake)
    }
    private val wakeHint = label(18f)
    private val morning = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(label(56f).apply { setText(R.string.member_good_morning) })
        addView(wakeHint)
    }
    private val actions = LinearLayout(activity).apply {
        gravity = Gravity.CENTER
        addView(endNight)
        addView(pickAgain)
    }
    private val cover = FrameLayout(activity).apply {
        visibility = View.GONE
        isFocusable = true
        setOnClickListener { tap() }
        addView(night, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        addView(morning, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        addView(actions, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }
    private lateinit var page: View
    val showingNight get() = state?.screen == MemberScreen.NIGHT

    fun wrap(page: View) = FrameLayout(activity).apply {
        this@MemberNightDisplay.page = page
        addView(page, FrameLayout.LayoutParams(-1, -1))
        addView(cover, FrameLayout.LayoutParams(-1, -1))
    }

    fun resume() {
        active = true
        MemberAlarms.refreshVisible = ::showCurrent
        MemberAlarms.schedule(activity, settings)
        showCurrent()
        touchPage()
    }

    fun pause() {
        active = false
        MemberAlarms.refreshVisible = null
        main.removeCallbacks(refresh)
        idleDim.pause()
        activity.volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE
        pinDialog?.dismiss()
    }

    fun touchPage() {
        if (state?.screen == MemberScreen.DAY) idleDim.touch()
    }

    fun outageChanged(value: Boolean) {
        offline = value
        pickAgain.shown(offline && showingNight)
    }

    fun startBedtime() {
        if (!active || settings.displayMode != DisplayMode.MEMBER) return
        val now = Instant.ofEpochMilli(System.currentTimeMillis())
        if (settings.resolveMemberNight(now).screen != MemberScreen.DAY) return
        settings.startMemberBedtime(now)
        showCurrent()
    }

    private fun tap() {
        when (state?.screen) {
            MemberScreen.NIGHT -> {
                brightUntil = SystemClock.uptimeMillis() + CLOCK_BRIGHT_MS
                showCurrent()
            }
            MemberScreen.WAKE -> {
                settings.dismissMemberWake(checkNotNull(state).startedAt)
                MemberAlarmService.stop(activity)
                showCurrent()
            }
            else -> Unit
        }
    }

    private fun showCurrent() {
        if (!active || settings.displayMode != DisplayMode.MEMBER) return
        main.removeCallbacks(refresh)
        val now = Instant.ofEpochMilli(System.currentTimeMillis())
        val current = settings.resolveMemberNight(now)
        val ringing = current.screen == MemberScreen.WAKE && MemberAlarmService.ringingAt == current.startedAt
        if (!ringing) MemberAlarmService.stopIfDisabled(activity, settings)
        val changed = current.screen != state?.screen || current.startedAt != state?.startedAt
        val lightEnabled = settings.memberSettings.nightLight
        if (changed || lightEnabled != nightLight) {
            brightUntil = 0L
            pinDialog?.dismiss()
        }
        state = current
        nightLight = lightEnabled
        // Covers the page's Bedtime button, ending the night early and transitions seen here first.
        MemberSleepSoundService.sync(activity)
        activity.volumeControlStream = if (ringing) AudioManager.STREAM_ALARM
            else AudioManager.USE_DEFAULT_STREAM_TYPE

        val isNight = current.screen == MemberScreen.NIGHT
        val isDay = current.screen == MemberScreen.DAY
        val realOff = isNight && !nightLight
        activity.setTurnScreenOn(!realOff)
        if (!realOff && settings.lockedNightAt != null) settings.lockedNightAt = null
        cover.shown(!isDay)
        if (!isDay && changed) cover.requestFocus()
        page.importantForAccessibility = if (isDay) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

        val brightFor = brightUntil - SystemClock.uptimeMillis()
        when (current.screen) {
            MemberScreen.DAY -> if (changed) idleDim.touch()
            MemberScreen.NIGHT -> {
                idleDim.pause()
                idleDim.setBrightness(0f)
                showNight(now, current.nextWake, brightFor > 0)
            }
            MemberScreen.WAKE -> {
                idleDim.pause()
                idleDim.setBrightness(1f)
                night.shown(false)
                actions.shown(false)
                wakeHint.setText(if (ringing) R.string.member_alarm_stop else R.string.member_wake_continue)
                morning.shown(true)
                cover.setBackgroundColor(WAKE_BACKGROUND)
            }
        }
        if (realOff && settings.lockedNightAt != current.startedAt &&
            activity.getSystemService(PowerManager::class.java).isInteractive && DeviceSetup.lockScreen(activity)
        ) {
            settings.lockedNightAt = current.startedAt
        }

        // Redraw the clock on the minute, end the tap highlight at ten seconds, and
        // expire the wake screen using its scheduled start even after recreation.
        val untilMinute = MINUTE_MS - Math.floorMod(now.toEpochMilli(), MINUTE_MS)
        val untilTransition = current.refreshAt.toEpochMilli() - now.toEpochMilli()
        val delay = minOf(untilMinute, untilTransition, if (brightFor > 0) brightFor else MINUTE_MS)
        main.postDelayed(refresh, delay.coerceAtLeast(1))
    }

    private fun showNight(now: Instant, wake: Instant, bright: Boolean) {
        val format = DateFormat.getTimeFormat(activity)
        cover.setBackgroundColor(if (nightLight) NIGHT_BACKGROUND else Color.BLACK)
        morning.shown(false)
        night.shown(nightLight)
        actions.shown(nightLight || bright || offline)
        endNight.shown(nightLight || bright)
        pickAgain.shown(offline)
        clock.text = format.format(Date.from(now))
        clock.setTextColor(if (bright) NIGHT_CLOCK_BRIGHT else NIGHT_CLOCK)
        nextWake.text = activity.getString(R.string.member_next_wake, format.format(Date.from(wake)))
        nextWake.setTextColor(NIGHT_CLOCK)
    }

    private fun askToEndNight() {
        if (!showingNight || pinDialog != null) return
        val nightAt = state?.startedAt
        val server = settings.savedServer
        val dialog = Dialog(activity)
        val gate = AdminPinGate(
            activity, server?.url?.let(::GoCasaApi),
            onVerified = {
                val now = Instant.ofEpochMilli(System.currentTimeMillis())
                val current = settings.resolveMemberNight(now)
                if (active && settings.displayMode == DisplayMode.MEMBER && server == settings.savedServer &&
                    current.screen == MemberScreen.NIGHT && current.startedAt == nightAt
                ) {
                    settings.endMemberNight(now)
                    dialog.dismiss()
                    showCurrent()
                } else {
                    dialog.dismiss()
                }
            },
            onClose = dialog::dismiss,
            title = R.string.member_end_night,
            prompt = R.string.member_end_night_pin,
            submitLabel = R.string.member_end_night,
        )
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(gate.view)
        dialog.setOnDismissListener {
            gate.close()
            pinDialog = null
        }
        pinDialog = dialog
        dialog.show()
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            attributes = attributes.apply { screenBrightness = 0.2f }
        }
    }

    private fun label(size: Float) = TextView(activity).apply {
        gravity = Gravity.CENTER
        textSize = size
        setTextColor(Color.WHITE)
    }

    private fun action(title: Int, run: () -> Unit) = Button(activity).apply {
        setText(title)
        textSize = 14f
        isAllCaps = false
        setTextColor(NIGHT_CLOCK)
        setBackgroundColor(Color.TRANSPARENT)
        minHeight = activity.dp(48)
        setPadding(activity.dp(16), 0, activity.dp(16), 0)
        setOnClickListener { run() }
    }

    private companion object {
        const val CLOCK_BRIGHT_MS = 10_000L
        const val MINUTE_MS = 60_000L
        const val NIGHT_BACKGROUND = 0xFF402000.toInt()
        const val NIGHT_CLOCK = 0xFFBD824A.toInt()
        const val NIGHT_CLOCK_BRIGHT = 0xFFFFCF89.toInt()
        const val WAKE_BACKGROUND = 0xFF226345.toInt()
    }
}
