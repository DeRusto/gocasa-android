package io.github.derusto.gocasa.display.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.derusto.gocasa.display.BuildConfig
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.setup.button
import io.github.derusto.gocasa.display.setup.dp
import io.github.derusto.gocasa.display.setup.sectionTitle
import io.github.derusto.gocasa.display.setup.shown
import io.github.derusto.gocasa.display.setup.text

/**
 * Display settings' version and update: "Check now", and Update, which asks for "Install unknown
 * apps" the first time, downloads the APK and opens the system installer for the user to confirm.
 */
internal class UpdateSection(private val activity: Activity) {
    private val download = ApkDownload(activity)
    private lateinit var status: TextView
    private lateinit var checkNow: Button
    private lateinit var update: Button
    private var busy = false

    // Update was tapped and sent the user to allow "Install unknown apps". Android kills the app
    // when that grant changes, so it is kept in the saved state for the recreated activity.
    private var waitingForInstallGrant = false
    private var installGrantReturned = false
    private val onCheck = { if (!busy) refresh() }

    /** The section's view, to scroll to. */
    lateinit var heading: View
        private set

    fun addTo(parent: LinearLayout) = with(parent) {
        val section = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        heading = section
        val info = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        info.sectionTitle(R.string.settings_updates_title, top = 0)
        info.text(size = 15f, top = 2, value = activity.getString(R.string.settings_version, BuildConfig.VERSION_NAME))
        status = info.text(size = 15f, top = 2)
        section.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        checkNow = section.button(R.string.update_check_now, roomy = true, onClick = ::check)
        update = section.button(R.string.update_install, roomy = true, onClick = ::update)
        addView(section, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.dp(20) })
        UpdateChecks.addListener(onCheck)
        refresh()
        finishInstallGrant()
    }

    private fun refresh(message: Int? = null) {
        val offered = UpdateChecks.offered(activity)
        status.text = when {
            message != null -> activity.getString(message, offered?.version)
            offered != null -> activity.getString(R.string.update_available, offered.version)
            else -> ""
        }
        status.shown(status.text.isNotEmpty())
        checkNow.isEnabled = !busy
        update.isEnabled = !busy
        update.shown(offered != null)
    }

    private fun check() {
        busy = true
        refresh(R.string.update_checking)
        UpdateChecks.checkNow(activity) { result ->
            busy = false
            when {
                result == ReleaseCheck.Result.Failed -> refresh(R.string.update_check_failed)
                UpdateChecks.offered(activity) == null -> refresh(R.string.update_up_to_date)
                else -> refresh()
            }
        }
    }

    private fun update() {
        val release = UpdateChecks.offered(activity) ?: return refresh()
        if (!activity.packageManager.canRequestPackageInstalls()) return askToInstallApps()
        busy = true
        refresh(R.string.update_downloading)
        download.start(release) { apk ->
            busy = false
            if (apk == null) return@start refresh(R.string.update_download_failed)
            try {
                activity.startActivity(ApkDownload.installIntent(apk))
                refresh(R.string.update_confirm)
            } catch (_: ActivityNotFoundException) {
                refresh(R.string.update_no_installer)
            }
        }
    }

    @Suppress("DEPRECATION") // Only needs to know when the system screen closes.
    private fun askToInstallApps() {
        waitingForInstallGrant = true
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
        try {
            activity.startActivityForResult(intent, REQUEST_INSTALL_APPS)
        } catch (_: ActivityNotFoundException) {
            waitingForInstallGrant = false
            refresh(R.string.update_install_apps_needed)
        }
    }

    /** Forwarded from the activity: carries on with Update once "Install unknown apps" is allowed. */
    fun onActivityResult(requestCode: Int) {
        if (requestCode != REQUEST_INSTALL_APPS || !waitingForInstallGrant) return
        installGrantReturned = true
        // The result can arrive before the Admin unlocks a recreated Display settings screen.
        if (::status.isInitialized) finishInstallGrant()
    }

    private fun finishInstallGrant() {
        if (!installGrantReturned) return
        installGrantReturned = false
        waitingForInstallGrant = false
        if (activity.packageManager.canRequestPackageInstalls()) update() else refresh(R.string.update_install_apps_needed)
    }

    fun restore(state: Bundle?) {
        waitingForInstallGrant = state?.getBoolean(STATE_WAITING_FOR_GRANT) == true
        installGrantReturned = state?.getBoolean(STATE_INSTALL_GRANT_RETURNED) == true
    }

    fun save(state: Bundle) {
        state.putBoolean(STATE_WAITING_FOR_GRANT, waitingForInstallGrant)
        state.putBoolean(STATE_INSTALL_GRANT_RETURNED, installGrantReturned)
    }

    fun stop() {
        UpdateChecks.removeListener(onCheck)
        download.cancel()
    }

    private companion object {
        const val REQUEST_INSTALL_APPS = 31
        const val STATE_WAITING_FOR_GRANT = "updateWaitingForInstallGrant"
        const val STATE_INSTALL_GRANT_RETURNED = "updateInstallGrantReturned"
    }
}
