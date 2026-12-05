package io.github.derusto.gocasa.display

/** A small insertion-ordered history so clock corrections cannot evict the Wake being claimed. */
internal object MemberSunriseHistory {
    private const val MAX_ENTRIES = 8

    fun decode(value: String?): List<Long> = value.orEmpty().split(',').mapNotNull(String::toLongOrNull)

    fun append(history: List<Long>, wake: Long): List<Long> =
        (history.distinct().filterNot { it == wake }.takeLast(MAX_ENTRIES - 1) + wake)

    fun encode(history: List<Long>): String = history.joinToString(",")
}
