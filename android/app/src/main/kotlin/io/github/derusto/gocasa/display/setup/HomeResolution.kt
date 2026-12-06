package io.github.derusto.gocasa.display.setup

internal const val KIOSK_SATELLITE_PACKAGE = "me.jxl.kiosk_satellite"

internal enum class HomeOwner(val isGoCasa: Boolean) {
    GO_CASA(true),
    KIOSK_SATELLITE(false),
    OTHER(false),
    NONE(false),
}

internal fun resolveHomeOwner(packageName: String?, goCasaPackage: String = "io.github.derusto.gocasa.display"): HomeOwner = when (packageName) {
    goCasaPackage -> HomeOwner.GO_CASA
    KIOSK_SATELLITE_PACKAGE -> HomeOwner.KIOSK_SATELLITE
    null -> HomeOwner.NONE
    else -> HomeOwner.OTHER
}

internal fun homeLauncherEnabled(defaultEnabled: Boolean, componentState: Boolean?): Boolean =
    componentState ?: defaultEnabled
