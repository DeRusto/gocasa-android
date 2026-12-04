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

/** Holds the PIN only while entering it and while its one server request is in flight. */
internal class AdminPinGate(
    private val context: Context,
    private val api: GoCasaApi?,
    private val onVerified: () -> Unit,
    onClose: () -> Unit,
    title: Int = R.string.settings_title,
    prompt: Int = R.string.admin_pin_prompt,
    submitLabel: Int = R.string.admin_pin_submit,
) {
    private val worker = Executors.newSingleThreadExecutor()
    private val pin = StringBuilder()
    private var admins = emptyList<DisplayMember>()
    private var busy = false
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = context.dp(24)
        setPadding(pad, pad, pad, pad)
    }
    val view = ScrollView(context).apply { addView(content) }
    private val status = content.run {
        text(size = 28f, top = 0, value = context.getString(title))
        text(value = context.getString(prompt))
        text(size = 16f).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    }
    private val retry = content.button(R.string.admin_pin_retry) { loadAdmins() }
    private val form = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        content.addView(this, LinearLayout.LayoutParams(context.dp(300), -2))
    }
    private val adminLabel = form.text(size = 16f, value = context.getString(R.string.admin_pin_admin))
    private val people = Spinner(context).apply {
        id = View.generateViewId()
        adminLabel.labelFor = id
        minimumHeight = context.dp(48)
        form.addView(this, LinearLayout.LayoutParams(-1, -2))
    }
    private val mask = form.text(size = 24f).apply { gravity = Gravity.CENTER }
    private val keypad = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also(form::addView)
    private val keys = mutableListOf<Button>()
    private val submit: Button

    init {
        for (row in listOf("123", "456", "789", " 0⌫")) {
            val line = LinearLayout(context).also(keypad::addView)
            for (key in row) {
                val button = Button(context).apply {
                    text = key.toString()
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
                line.addView(button, LinearLayout.LayoutParams(0, context.dp(48), 1f))
                keys += button
            }
        }
        submit = form.button(submitLabel) { verify() }
        content.button(R.string.settings_back_to_display, onClose)
        loadAdmins()
        renderInput()
    }

    private fun loadAdmins() {
        form.shown(false)
        retry.shown(false)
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
                status.text = ""
                form.shown(true)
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
                    PinResult.UNAVAILABLE -> status.setText(R.string.admin_pin_unavailable)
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
    }

    fun close() {
        clearPin()
        worker.shutdownNow()
    }

    private companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
    }
}
