package io.github.derusto.gocasa.display.setup

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.ToggleButton
import io.github.derusto.gocasa.display.R
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields

/**
 * The days of each schedule group, as a row of day toggles under Weekdays and under Weekends.
 * Every day belongs to exactly one group, so a tap in either row moves that day to the other group.
 */
internal class ScheduleDays(
    private val context: Context,
    private val weekendDays: () -> Set<DayOfWeek>,
    private val save: (Set<DayOfWeek>) -> Unit,
) {
    private val rows = mutableMapOf<Boolean, Map<DayOfWeek, ToggleButton>>()

    /** Adds the row for one group: [weekendGroup] is the Weekends group, [group] its name. */
    fun addTo(parent: LinearLayout, group: Int, weekendGroup: Boolean) {
        val locale = context.resources.configuration.locales[0]
        val first = WeekFields.of(locale).firstDayOfWeek
        val row = LinearLayout(context)
        rows[weekendGroup] = (0L until 7L).map { first.plus(it) }.associateWith { day ->
            val name = day.getDisplayName(TextStyle.SHORT, locale)
            ToggleButton(context).apply {
                text = name
                textOn = name
                textOff = name
                isAllCaps = false
                textSize = 14f
                minWidth = 0
                minimumWidth = 0
                minHeight = context.dp(TOUCH_TARGET_DP)
                // A filled day is in this group: the default toggle's thin underline is too faint to read.
                backgroundTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(DAY_ON_COLOR, DAY_OFF_COLOR),
                )
                setTextColor(Color.WHITE)
                contentDescription = context.getString(
                    R.string.member_schedule_control, context.getString(group), day.getDisplayName(TextStyle.FULL, locale),
                )
                setOnClickListener { move(day) }
            }.also { row.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        parent.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        show()
    }

    private fun move(day: DayOfWeek) {
        val days = weekendDays()
        save(if (day in days) days - day else days + day)
        show()
    }

    /** Each row shows its own group's days as on, read back from what was saved. */
    private fun show() {
        val days = weekendDays()
        rows.forEach { (weekendGroup, toggles) ->
            toggles.forEach { (day, toggle) -> toggle.isChecked = (day in days) == weekendGroup }
        }
    }

    private companion object {
        const val DAY_ON_COLOR = 0xFF2E7D5B.toInt()
        const val DAY_OFF_COLOR = 0xFF4A4A4A.toInt()
    }
}
