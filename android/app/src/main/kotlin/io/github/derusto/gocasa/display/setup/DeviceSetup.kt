package io.github.derusto.gocasa.display.setup

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.ServerPickerActivity
import io.github.derusto.gocasa.display.WallDeviceAdminReceiver
import io.github.derusto.gocasa.display.WallSettings

/** Reads what each setup step needs from the device, and opens the system screen that grants it. */
internal object DeviceSetup {
    const val REQUEST_STEP = 7
    // Keep the old activity component name so Android 9's saved Home preference survives upgrades.
    private const val HOME_ALIAS = "io.github.derusto.gocasa.display.WallActivity"

    fun status(context: Context) = SetupStatus(
        serverSaved = WallSettings(context).savedServer != null,
        homeApp = isHomeApp(context),
        deviceAdmin = isDeviceAdmin(context),
        camera = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        screenLockOff = !context.getSystemService(KeyguardManager::class.java).isDeviceSecure,
    )

    fun isDeviceAdmin(context: Context) =
        context.getSystemService(DevicePolicyManager::class.java).isAdminActive(adminComponent(context))

    fun lockScreen(context: Context): Boolean {
        val policy = context.getSystemService(DevicePolicyManager::class.java)
        if (!isDeviceAdmin(context)) return false
        return try {
            policy.lockNow()
            true
        } catch (_: SecurityException) {
            // The grant can be revoked between the check and lockNow().
            false
        }
    }

    private fun adminComponent(context: Context) = ComponentName(context, WallDeviceAdminReceiver::class.java)

    private fun isHomeApp(context: Context): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return resolveHomeOwner(resolved?.activityInfo?.packageName, context.packageName).isGoCasa
    }

    fun homeOwner(context: Context): HomeOwner {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return resolveHomeOwner(resolved?.activityInfo?.packageName, context.packageName)
    }

    fun homeLauncherEnabled(context: Context): Boolean {
        val state = context.packageManager.getComponentEnabledSetting(ComponentName(context.packageName, HOME_ALIAS))
        return homeLauncherEnabled(true, when (state) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED -> false
            else -> null
        })
    }

    fun setHomeLauncherEnabled(context: Context, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context.packageName, HOME_ALIAS),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }

    /** Opens what grants [step]; the result comes back to [activity] with [REQUEST_STEP]. */
    fun fix(activity: Activity, step: SetupStep) {
        when (step) {
            SetupStep.SERVER -> start(activity, Intent(activity, ServerPickerActivity::class.java))
            SetupStep.HOME_APP -> {
                setHomeLauncherEnabled(activity, true)
                if (homeOwner(activity) == HomeOwner.KIOSK_SATELLITE) openKioskSatellite(activity)
                else {
                    start(activity, homeAppIntent(activity))
                }
            }
            SetupStep.DEVICE_ADMIN -> start(
                activity,
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(activity))
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, activity.getString(R.string.admin_explanation)),
            )
            SetupStep.CAMERA -> fixCamera(activity)
            SetupStep.LOCK_SCREEN -> start(activity, Intent(Settings.ACTION_SECURITY_SETTINGS))
        }
    }

    private fun homeAppIntent(activity: Activity): Intent {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = activity.getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) return roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
        }
        return Intent(Settings.ACTION_HOME_SETTINGS)
    }

    fun requestHomeRole(activity: Activity) = start(activity, homeAppIntent(activity))

    fun openHomeSettings(activity: Activity) = start(activity, Intent(Settings.ACTION_HOME_SETTINGS))

    fun openKioskSatellite(activity: Activity) {
        val intent = activity.packageManager.getLaunchIntentForPackage(KIOSK_SATELLITE_PACKAGE)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(KIOSK_SATELLITE_PACKAGE)
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun fixCamera(activity: Activity) {
        val permission = Manifest.permission.CAMERA
        val settings = WallSettings(activity)
        // Once denied for good, Android answers the prompt itself; the app's settings page still works.
        if (settings.cameraAsked && !activity.shouldShowRequestPermissionRationale(permission)) {
            start(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
        } else {
            askForCamera(activity, REQUEST_STEP)
        }
    }

    /** The system camera prompt, from setup, Display settings or the Wall. */
    fun askForCamera(activity: Activity, requestCode: Int) {
        WallSettings(activity).cameraAsked = true
        activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), requestCode)
    }

    @Suppress("DEPRECATION") // The setup screens only need to know when the system screen closes.
    private fun start(activity: Activity, intent: Intent) {
        try {
            activity.startActivityForResult(intent, REQUEST_STEP)
        } catch (_: ActivityNotFoundException) {
            activity.startActivityForResult(Intent(Settings.ACTION_SETTINGS), REQUEST_STEP)
        }
    }
}
