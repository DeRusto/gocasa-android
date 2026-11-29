package io.github.derusto.gocasa.display.server

/** Reads the `ver` GoCasa advertises over DNS-SD, used only to say "GoCasa too old". */
internal object GoCasaVersion {
    /** The first GoCasa release with mDNS advertising and the Bridge script. */
    private val MINIMUM = listOf(1, 2, 0)
    private val RELEASE = Regex("""v?(\d+)\.(\d+)\.(\d+)""")

    /** Only a plain release number counts; "dev" or a pseudo-version from a main build never does. */
    fun isTooOld(ver: String?): Boolean {
        val parts = RELEASE.matchEntire(ver ?: return false)?.groupValues?.drop(1)
            ?.map { it.toIntOrNull() ?: return false } ?: return false
        for ((have, need) in parts.zip(MINIMUM)) {
            if (have != need) return have < need
        }
        return false
    }
}
