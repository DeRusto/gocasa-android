package io.github.derusto.gocasa.display

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.derusto.gocasa.display.server.FoundServer
import io.github.derusto.gocasa.display.server.HealthCheck
import io.github.derusto.gocasa.display.server.SavedServer
import io.github.derusto.gocasa.display.server.ServerAddress
import io.github.derusto.gocasa.display.server.ServerDiscovery
import io.github.derusto.gocasa.display.setup.TOUCH_TARGET_DP
import io.github.derusto.gocasa.display.setup.displayName
import java.util.concurrent.Executors

/** Picks the GoCasa server: the ones Server discovery finds, or an address typed in. */
class ServerPickerActivity : Activity() {
    private lateinit var settings: WallSettings
    private lateinit var discovery: ServerDiscovery
    private lateinit var status: TextView
    private lateinit var searching: ProgressBar
    private lateinit var serverList: LinearLayout
    private lateinit var addressField: EditText
    private lateinit var checkButton: Button
    private lateinit var addressMessage: TextView
    private val checker = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = WallSettings(this)
        discovery = ServerDiscovery(this, ::showServers)
        setContentView(ScrollView(this).apply { addView(content()) })
        showServers(emptyList())
        if (settings.savedServer == null && Build.VERSION.SDK_INT >= 33) {
            // The Wall has nothing to show until a server is picked.
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback {},
            )
        }
    }

    private fun content() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(PAGE_PADDING_DP)
        setPadding(pad, pad, pad, pad)
        addView(TextView(context).apply {
            text = getString(R.string.picker_title)
            textSize = 28f
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(8))
            searching = ProgressBar(context).also { addView(it, dp(24), dp(24)) }
            status = TextView(context).apply {
                textSize = 18f
            }.also(::addView)
        })
        serverList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also(::addView)
        addView(Button(context).apply {
            text = getString(R.string.picker_enter_address)
            minHeight = dp(TOUCH_TARGET_DP)
            setOnClickListener { showAddressEntry() }
        }, wrap().apply { topMargin = dp(24) })
        addressField = EditText(context).apply {
            hint = getString(R.string.picker_address_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSingleLine()
            visibility = View.GONE
            setOnEditorActionListener { _, _, _ -> checkAddress(); true }
        }.also(::addView)
        checkButton = Button(context).apply {
            text = getString(R.string.picker_check_address)
            minHeight = dp(TOUCH_TARGET_DP)
            visibility = View.GONE
            setOnClickListener { checkAddress() }
        }.also { addView(it, wrap()) }
        addressMessage = TextView(context).apply { visibility = View.GONE }.also(::addView)
    }

    override fun onStart() {
        super.onStart()
        discovery.start()
    }

    override fun onStop() {
        discovery.stop()
        showServers(emptyList())
        super.onStop()
    }

    override fun onDestroy() {
        checker.shutdownNow()
        super.onDestroy()
    }

    private fun showServers(servers: List<FoundServer>) {
        searching.visibility = if (servers.isEmpty()) View.VISIBLE else View.GONE
        // The status text lines up with the title when the spinner is gone.
        status.setPadding(if (servers.isEmpty()) dp(12) else 0, 0, 0, 0)
        status.text = getString(
            when (servers.size) {
                0 -> R.string.picker_looking
                1 -> R.string.picker_found_one
                else -> R.string.picker_found_several
            },
        )
        serverList.removeAllViews()
        servers.forEach { serverList.addView(serverRow(it)) }
    }

    /** One card per server: its name, its address and Connect side by side, so they read as one row. */
    private fun serverRow(server: FoundServer) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(8), dp(12), dp(8))
        background = GradientDrawable().apply {
            setColor(CARD_COLOR)
            cornerRadius = dp(8).toFloat()
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = server.name
                textSize = 20f
            })
            addView(TextView(context).apply {
                text = server.url
                textSize = 16f
                setTextColor(SECONDARY_TEXT_COLOR)
            })
            if (server.tooOld) {
                addView(TextView(context).apply {
                    text = getString(R.string.picker_too_old, getString(settings.displayMode.displayName))
                    setTextColor(0xFFFFB74D.toInt())
                })
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(Button(context).apply {
            text = getString(R.string.picker_connect)
            minHeight = dp(TOUCH_TARGET_DP)
            minWidth = dp(120)
            contentDescription = "${getString(R.string.picker_connect)} ${server.name}"
            setOnClickListener { connect(SavedServer(server.name, server.url)) }
        })
        layoutParams = LinearLayout.LayoutParams(cardWidth(), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        }
    }

    /** As wide as the screen allows up to [CARD_MAX_WIDTH_DP], so Connect stays near the name on wide screens. */
    private fun cardWidth() = minOf(resources.displayMetrics.widthPixels - 2 * dp(PAGE_PADDING_DP), dp(CARD_MAX_WIDTH_DP))

    private fun showAddressEntry() {
        addressField.visibility = View.VISIBLE
        checkButton.visibility = View.VISIBLE
        addressField.requestFocus()
    }

    private fun checkAddress() {
        if (!checkButton.isEnabled) return // A check is already running.
        val url = ServerAddress.fromUserInput(addressField.text.toString())
            ?: return showAddressMessage(getString(R.string.picker_not_an_address))
        checkButton.isEnabled = false
        showAddressMessage(getString(R.string.picker_checking, url))
        checker.execute {
            val result = HealthCheck.check(url)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                checkButton.isEnabled = true
                when (result) {
                    HealthCheck.Result.OK -> connect(SavedServer(null, url))
                    HealthCheck.Result.NOT_GOCASA -> showAddressMessage(getString(R.string.picker_not_gocasa, url))
                    HealthCheck.Result.REDIRECTED -> showAddressMessage(getString(R.string.picker_redirected, url))
                    HealthCheck.Result.UNREACHABLE -> showAddressMessage(getString(R.string.picker_unreachable, url))
                }
            }
        }
    }

    private fun showAddressMessage(message: String) {
        addressMessage.text = message
        addressMessage.visibility = View.VISIBLE
    }

    private fun connect(server: SavedServer) {
        settings.savedServer = server
        // Setup and Display settings open the picker for a result and carry on from there.
        if (callingActivity != null) setResult(RESULT_OK) else startActivity(Intent(this, WallDisplayActivity::class.java))
        finish()
    }

    private fun wrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    )

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val PAGE_PADDING_DP = 32
        const val CARD_MAX_WIDTH_DP = 640
        const val CARD_COLOR = 0x26FFFFFF
        const val SECONDARY_TEXT_COLOR = 0xFFBDBDBD.toInt()
    }
}
