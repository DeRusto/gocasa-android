package io.github.derusto.gocasa.display.setup

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.server.DisplayMember
import io.github.derusto.gocasa.display.server.GoCasaApi
import io.github.derusto.gocasa.display.server.PinResult
import java.util.concurrent.Executors

/**
 * Holds the PIN only while entering it and while its one server request is in flight.
 * With [onChangeServer], a GoCasa that can't be reached offers Change server, since no PIN can be checked.
 */
internal class AdminPinGate(
    private val context: Context,
    private val api: GoCasaApi?,
    private val onVerified: () -> Unit,
    onClose: () -> Unit,
    title: Int = R.string.settings_title,
    prompt: Int = R.string.admin_pin_prompt,
    submitLabel: Int = R.string.admin_pin_submit,
    private val onChangeServer: (() -> Unit)? = null,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val pin = StringBuilder()
    private var admins = emptyList<DisplayMember>()
    private var busy = false
    private val sideBySide = context.resources.configuration.screenWidthDp >= TWO_COLUMN_MIN_WIDTH
    private val content = LinearLayout(context).apply {
        orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        val horizontalPadding = context.dp(20)
        val verticalPadding = context.dp(if (sideBySide) 8 else 20)
        setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
    }
    val view = ScrollView(context).apply {
        isFillViewport = sideBySide
        addView(content)
    }
    private val details = column(width = 304)
    init {
        details.text(size = 28f, top = 0, value = context.getString(title))
        details.text(top = 4, value = context.getString(prompt))
    }

    private val entry = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        details.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    private val adminLabel = entry.text(size = 16f, value = context.getString(R.string.admin_pin_admin))
    private val people = Spinner(context).apply {
        id = View.generateViewId()
        adminLabel.labelFor = id
        minimumHeight = context.dp(48)
        entry.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    private val mask = entry.text(size = 24f, top = 0).apply {
        gravity = Gravity.CENTER
        minHeight = context.dp(32)
    }
    private val status = details.text(size = 16f, top = 4).apply {
        if (sideBySide) minHeight = context.dp(60)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val retry = details.button(R.string.admin_pin_retry) { loadAdmins() }
    private val changeServer = onChangeServer?.let { details.button(R.string.settings_change_server, roomy = true) { it() } }
    private val controls = column(width = 320, startMargin = 24)
    private val keypad = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }.also(controls::addView)
    private val keys = mutableListOf<Button>()
    private val submit: Button

    init {
        for (row in listOf("123", "456", "789", " 0⌫")) {
            val line = LinearLayout(context).also(keypad::addView)
            for (key in row) {
                val button = Button(context).apply {
                    text = key.toString()
                    textSize = 22f
                    when (key) {
                        ' ' -> visibility = View.INVISIBLE
                        '⌫' -> contentDescription = context.getString(R.string.admin_pin_delete)
                    }
                    setOnClickListener {
                        if (key == '⌫') {
                            if (pin.isNotEmpty()) pin.deleteCharAt(pin.lastIndex)
                        } else if (key in '0'..'9' && pin.length < MAX_PIN_LENGTH) {
                            pin.append(key)
                        }
                        renderInput()
                    }
                }
                line.addView(button, LinearLayout.LayoutParams(0, context.dp(54), 1f))
                keys += button
            }
        }
        val actions = LinearLayout(context).apply {
            orientation = if (sideBySide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }.also(controls::addView)
        val cancel = actions.button(R.string.settings_back_to_display, onClick = onClose)
        submit = actions.button(submitLabel) { verify() }
        for (action in listOf(cancel, submit)) {
            action.minHeight = context.dp(52)
            action.layoutParams = if (sideBySide) {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }
        loadAdmins()
        renderInput()
    }

    private fun column(width: Int, startMargin: Int = 0) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        content.addView(this, LinearLayout.LayoutParams(
            if (sideBySide) context.dp(width) else LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            if (sideBySide) marginStart = context.dp(startMargin)
        })
    }

    private fun showEntry(show: Boolean) {
        entry.shown(show)
        people.shown(show && admins.size > 1)
        keypad.shown(show)
        submit.shown(show)
    }

    private fun loadAdmins() {
        showEntry(false)
        retry.shown(false)
        changeServer?.shown(false)
        val client = api ?: return showUnavailable()
        status.setText(R.string.admin_pin_loading)
        worker.execute {
            val loaded = client.admins()
            view.post {
                if (worker.isShutdown) return@post
                if (loaded == null) return@post showUnavailable()
                if (loaded.isEmpty()) {
                    status.setText(R.string.admin_pin_no_admins)
                    retry.shown(true)
                    return@post
                }
                admins = loaded
                people.adapter = ArrayAdapter(
                    context, android.R.layout.simple_spinner_item, admins.map { it.name },
                ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                // One Admin leaves nothing to choose: name whose PIN it is instead.
                val single = admins.singleOrNull()
                adminLabel.text = single?.let { context.getString(R.string.admin_pin_for, it.name) }
                    ?: context.getString(R.string.admin_pin_admin)
                status.text = ""
                showEntry(true)
            }
        }
    }

    private fun verify() {
        val client = api ?: return
        val admin = admins.getOrNull(people.selectedItemPosition) ?: return
        if (busy || pin.length < MIN_PIN_LENGTH) return
        val attempt = pin.toString()
        busy = true
        clearPin()
        changeServer?.shown(false)
        status.setText(R.string.admin_pin_checking)
        worker.execute {
            val result = client.verify(admin.id, attempt)
            view.post {
                if (worker.isShutdown) return@post
                busy = false
                renderInput()
                when (result) {
                    PinResult.YES -> onVerified()
                    PinResult.NO -> status.setText(R.string.admin_pin_wrong)
                    PinResult.BLOCKED -> status.setText(R.string.admin_pin_blocked)
                    PinResult.UNAVAILABLE -> {
                        status.setText(R.string.admin_pin_unavailable)
                        changeServer?.shown(true)
                    }
                }
            }
        }
    }

    fun clearPin() {
        // Erase the contents as well as resetting the length of the input buffer.
        for (index in pin.indices) pin.setCharAt(index, ' ')
        pin.clear()
        renderInput()
    }

    private fun renderInput() {
        mask.text = "●".repeat(pin.length)
        mask.contentDescription = context.resources.getQuantityString(R.plurals.admin_pin_digits, pin.length, pin.length)
        people.isEnabled = !busy
        keys.forEach { it.isEnabled = !busy }
        submit.isEnabled = !busy && pin.length >= MIN_PIN_LENGTH
    }

    private fun showUnavailable() {
        status.setText(R.string.admin_pin_unavailable)
        retry.shown(true)
        changeServer?.shown(true)
    }

    fun close() {
        clearPin()
        worker.shutdownNow()
    }

    private companion object {
        // Allow room for the columns, their padding, and the Night dialog's window insets.
        const val TWO_COLUMN_MIN_WIDTH = 720
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
    }
}
