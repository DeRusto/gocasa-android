package io.github.derusto.gocasa.display

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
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
    private var wakeVisible = false
    private var nightLight = true
    private var brightUntil = 0L
    private var offline = false
    private var pinDialog: Dialog? = null

    private val clock = label(44f).apply { id = R.id.member_night_clock }
    private val nextWake = label(16f)
    private val nightHint = label(14f).apply {
        setText(R.string.member_night_brighten)
        setTextColor(NIGHT_CLOCK)
    }
    private val sunrise = SunriseView(activity)
    private val endNight = action(R.string.member_end_night, ::askToEndNight)
    private val pickAgain = action(R.string.unreachable_pick_again, pickServer)
    private val night = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(clock)
        addView(nextWake)
        addView(nightHint)
    }
    private val wakeHint = label(18f)
    private val morningMessage = label(56f).apply { setText(R.string.member_good_morning) }
    private val morning = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        addView(sunrise, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(morningMessage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(wakeHint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = activity.dp(24)
        })
    }
    private val actions = LinearLayout(activity).apply {
        gravity = Gravity.CENTER
        addView(endNight)
        addView(pickAgain)
    }
    private val cover = object : FrameLayout(activity) {
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            post {
                if (w != width || h != height) return@post
                nextWake.setTextSize(TypedValue.COMPLEX_UNIT_PX, (h * 0.075f).coerceIn(18f, 34f))
                morningMessage.setTextSize(TypedValue.COMPLEX_UNIT_PX, (h * 0.17f).coerceAtMost(w * 0.105f))
                wakeHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, (h * 0.06f).coerceIn(20f, 32f))
                nightHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, (h * 0.04f).coerceIn(14f, 20f))
                resizeNightContainer()
            }
        }
    }.apply {
        visibility = View.GONE
        isFocusable = true
        setOnClickListener { tap() }
        addView(morning, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        addView(night, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        addView(actions, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            bottomMargin = activity.dp(28)
        })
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
        sunrise.stopAndReset()
        wakeVisible = false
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
                if (changed || !wakeVisible) sunrise.startRise()
                wakeVisible = true
            }
        }
        if (current.screen != MemberScreen.WAKE) {
            sunrise.stopAndReset()
            wakeVisible = false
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
        resizeNightContainer()
        nextWake.setTextColor(NIGHT_CLOCK)
        nightHint.shown(nightLight)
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

    private fun resizeClock(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val size = MemberNightSizing.clockTextSize(width.toFloat(), height.toFloat(), 0f) {
            clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, it)
            clock.paint.measureText(clock.text.toString())
        }
        clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        clock.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (size * 1.18f).toInt(),
        )
    }

    private fun resizeNightContainer() {
        val width = cover.width
        val height = cover.height
        if (width <= 0 || height <= 0) return
        val topMargin = activity.dp(16)
        val actionHeight = actions.height.takeIf { it > 0 } ?: activity.dp(48)
        val bottomReserve = actionHeight + activity.dp(28) + activity.dp(16)
        val availableHeight = MemberNightSizing.availableNightHeight(height, topMargin, bottomReserve)
        val wakeHeight = (nextWake.textSize * 1.45f).toInt()
        val hintHeight = if (nightLight) (nightHint.textSize * 1.45f).toInt() else 0
        val clockSpace = MemberNightSizing.availableClockHeight(availableHeight, wakeHeight, hintHeight, activity.dp(12))
        resizeClock(width, clockSpace)
        night.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            availableHeight,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL,
        ).apply { this.topMargin = topMargin }
    }

    /** Small native sunrise; no bitmap or video; after the rise one animator redraws the shimmering rays. */
    internal class SunriseView(context: Activity) : View(context) {
        private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SUN_COLOR }
        private val sunOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = OUTLINE_COLOR
            style = Paint.Style.STROKE
            strokeWidth = context.dp(2).toFloat()
        }
        private val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = RAY_COLOR
            style = Paint.Style.FILL
        }
        private val rayOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = OUTLINE_COLOR
            style = Paint.Style.STROKE
            strokeWidth = context.dp(2).toFloat()
        }
        private val horizonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x6653A87B
            strokeWidth = context.dp(2).toFloat()
        }
        private val rayPath = Path()
        private var rise = 1f
        private var animator: ValueAnimator? = null
        private var shimmerAnimator: ValueAnimator? = null
        private var shimmerStartMs = 0L
        private val scratch = FloatArray(2)
        internal val isShimmering get() = shimmerAnimator?.isRunning == true
        private val shimmering get() = shimmerAnimator != null
        internal val isRising get() = animator?.isRunning == true
        internal val riseProgress get() = rise

        /** Writes the point at [angle] degrees and [distance] sun radii into [scratch]; no allocation. */
        private fun point(angle: Float, distance: Float, centerX: Float, centerY: Float, radius: Float) {
            val radians = Math.toRadians((angle - 90f).toDouble())
            scratch[0] = centerX + kotlin.math.cos(radians).toFloat() * radius * distance
            scratch[1] = centerY + kotlin.math.sin(radians).toFloat() * radius * distance
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val diameter = minOf(width * 0.23f, height * 0.47f)
            if (diameter <= 0f) return
            val centerX = width / 2f
            val horizonY = height * 0.84f
            val radius = diameter / 2f
            val centerY = horizonY + radius * (1.62f - 3.32f * rise)
            val elapsed = SystemClock.uptimeMillis() - shimmerStartMs
            rayPath.rewind()
            val step = 360f / RAY_COUNT
            for (ray in 0 until RAY_COUNT) {
                val angle = ray * step
                val reach = if (shimmering) SunRayShimmer.tipOffset(ray, elapsed) else 0f
                if (ray == 0) {
                    point(angle - step * 0.5f, 1.20f, centerX, centerY, radius)
                    rayPath.moveTo(scratch[0], scratch[1])
                }
                point(angle - step * 0.28f, 1.47f + reach, centerX, centerY, radius)
                val leftX = scratch[0]
                val leftY = scratch[1]
                point(angle, 1.55f + reach, centerX, centerY, radius)
                rayPath.quadTo(leftX, leftY, scratch[0], scratch[1])
                point(angle + step * 0.28f, 1.47f + reach, centerX, centerY, radius)
                val rightX = scratch[0]
                val rightY = scratch[1]
                point(angle + step * 0.5f, 1.20f, centerX, centerY, radius)
                rayPath.quadTo(rightX, rightY, scratch[0], scratch[1])
            }
            rayPath.close()
            canvas.save()
            canvas.clipRect(0f, 0f, width.toFloat(), horizonY)
            canvas.drawPath(rayPath, rayPaint)
            canvas.drawPath(rayPath, rayOutlinePaint)
            canvas.drawCircle(centerX, centerY, radius * 1.08f, sunPaint)
            canvas.drawCircle(centerX, centerY, radius * 1.08f, sunOutlinePaint)
            canvas.restore()
            canvas.drawLine(width * 0.18f, horizonY, width * 0.82f, horizonY, horizonPaint)
        }

        fun startRise() {
            animator?.cancel()
            stopShimmer()
            if (!ValueAnimator.areAnimatorsEnabled()) {
                rise = 1f
                invalidate()
                return
            }
            rise = 0f
            invalidate()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SUNRISE_DURATION_MS
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener {
                    rise = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) startShimmer()
                    }
                })
                start()
            }
        }

        /** One frame-driven animator that only invalidates; the wobble itself is computed in onDraw. */
        private fun startShimmer() {
            if (!ValueAnimator.areAnimatorsEnabled() || shimmerAnimator != null) return
            shimmerStartMs = SystemClock.uptimeMillis()
            shimmerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SHIMMER_FRAME_LOOP_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { invalidate() }
                addListener(object : AnimatorListenerAdapter() {
                    // Android ends repeating animators when the duration scale drops to 0 mid-run.
                    override fun onAnimationEnd(animation: Animator) {
                        if (shimmerAnimator === animation) {
                            shimmerAnimator = null
                            invalidate()
                        }
                    }
                })
                start()
            }
        }

        private fun stopShimmer() {
            shimmerAnimator?.cancel()
            shimmerAnimator = null
        }

        fun stopAndReset() {
            animator?.cancel()
            animator = null
            stopShimmer()
            rise = 1f
            invalidate()
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            animator = null
            stopShimmer()
            super.onDetachedFromWindow()
        }

        private companion object {
            const val SUNRISE_DURATION_MS = 2_800L
            const val SHIMMER_FRAME_LOOP_MS = 1_000L
            const val RAY_COUNT = 12
            const val RAY_COLOR = 0xFFDDB200.toInt()
            const val SUN_COLOR = 0xFFFFDA44.toInt()
            const val OUTLINE_COLOR = 0xFF663A00.toInt()
        }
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

/** Fits the clock and labels within the Night panel left above the End Night action. */
internal object MemberNightSizing {
    fun clockTextSize(width: Float, height: Float, reservedBottom: Float, measureAt: (Float) -> Float): Float {
        val availableHeight = (height - reservedBottom).coerceAtLeast(0f)
        val size = minOf(availableHeight * 0.82f, width * 0.32f)
        val measured = measureAt(size)
        return if (measured > width * 0.86f) size * (width * 0.86f / measured) else size
    }

    fun availableNightHeight(screenHeight: Int, topMargin: Int, bottomReserve: Int) =
        (screenHeight - topMargin - bottomReserve).coerceAtLeast(0)

    fun availableClockHeight(panelHeight: Int, wakeHeight: Int, hintHeight: Int, spacing: Int) =
        (panelHeight - wakeHeight - hintHeight - spacing).coerceAtLeast(0)
}
