package io.github.derusto.gocasa.display.setup

import android.app.Activity
import android.app.TimePickerDialog
import android.media.AudioManager
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import io.github.derusto.gocasa.display.MemberSchedule
import io.github.derusto.gocasa.display.MemberSettings
import io.github.derusto.gocasa.display.R
import io.github.derusto.gocasa.display.SleepSound
import io.github.derusto.gocasa.display.WallSettings
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal class MemberSettingsSection(
    private val activity: Activity,
    private val settings: WallSettings,
    private val onSaved: () -> Unit,
) {
    private var timePicker: TimePickerDialog? = null
    private val preview = VolumePreview(activity, settings)
    private val days = ScheduleDays(activity, { settings.memberSettings.weekendDays }) { weekendDays ->
        saveSettings(settings.memberSettings.copy(weekendDays = weekendDays))
    }

    fun addTo(parent: LinearLayout) = with(parent) {
        val saved = settings.memberSettings
        sectionTitle(R.string.member_settings_title)
        columns(
            left = {
                schedule(R.string.member_weekdays, weekendGroup = false, saved.weekday) { weekday ->
                    saveSettings(settings.memberSettings.copy(weekday = weekday))
                }
            },
            right = {
                schedule(R.string.member_weekends, weekendGroup = true, saved.weekend) { weekend ->
                    saveSettings(settings.memberSettings.copy(weekend = weekend))
                }
            },
        )
        columns(
            left = {
                alarmVolume()
                toggle(R.string.member_night_light, saved.nightLight) { nightLight ->
                    saveSettings(settings.memberSettings.copy(nightLight = nightLight))
                }
            },
            right = {
                val volume = sleepVolume(saved.sleepVolume)
                sleepSound(saved.sleepSound, volume)
                // The volume sits under the sound choice, and only matters while a sound is chosen.
                addView(volume, LinearLayout.LayoutParams(-1, -2))
            },
        )
    }

    private fun saveSettings(changed: MemberSettings) {
        settings.memberSettings = changed
        onSaved()
    }

    fun close() {
        preview.stop()
        timePicker?.dismiss()
        timePicker = null
    }

    /** One schedule group: its heading, its days, then its times and alarm. */
    private fun LinearLayout.schedule(title: Int, weekendGroup: Boolean, initial: MemberSchedule, save: (MemberSchedule) -> Unit) {
        text(size = 18f, top = 12, value = context.getString(title))
        days.addTo(this, title, weekendGroup)
        var schedule = initial
        timeButton(title, R.string.member_bedtime, initial.bedtime) { time ->
            schedule = schedule.copy(bedtime = time)
            save(schedule)
        }
        timeButton(title, R.string.member_wake_time, initial.wakeTime) { time ->
            schedule = schedule.copy(wakeTime = time)
            save(schedule)
        }
        toggle(R.string.member_alarm, initial.alarm) { alarm ->
            schedule = schedule.copy(alarm = alarm)
            save(schedule)
        }.contentDescription = context.getString(
            R.string.member_schedule_control, context.getString(title), context.getString(R.string.member_alarm),
        )
    }

    private fun LinearLayout.timeButton(dayGroup: Int, label: Int, initial: LocalTime, save: (LocalTime) -> Unit) {
        var time = initial
        val button = button(label, roomy = true) { }
        button.layoutParams = LinearLayout.LayoutParams(-1, -2)
        val is24Hour = DateFormat.is24HourFormat(context)
        val locale = resources.configuration.locales[0]
        val pattern = DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm")
        val formatter = DateTimeFormatter.ofPattern(pattern, locale)
        val labelText = context.getString(label)
        val groupText = context.getString(dayGroup)
        fun showTime() {
            button.text = context.getString(R.string.member_time_value, labelText, formatter.format(time))
            button.contentDescription = context.getString(R.string.member_schedule_control, groupText, button.text)
        }

        showTime()
        button.isAllCaps = false
        button.setOnClickListener {
            timePicker = TimePickerDialog(activity, { _, hour, minute ->
                time = LocalTime.of(hour, minute)
                save(time)
                showTime()
            }, time.hour, time.minute, is24Hour).apply {
                setTitle(context.getString(R.string.member_schedule_control, groupText, labelText))
                show()
            }
        }
    }

    private fun LinearLayout.toggle(label: Int, checked: Boolean, save: (Boolean) -> Unit) =
        Switch(context).apply {
            setText(label)
            textSize = 17f
            isChecked = checked
            minHeight = context.dp(TOUCH_TARGET_DP)
            setOnCheckedChangeListener { _, value -> save(value) }
        }.also { addView(it, LinearLayout.LayoutParams(-1, -2)) }

    private fun LinearLayout.sleepSound(current: SleepSound, volume: View) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val label = row.text(size = 18f, top = 0, value = context.getString(R.string.member_sleep_sound), params = fillWidth())
        val sounds = SleepSound.entries
        val names = sounds.map { sound ->
            context.getString(when (sound) {
                SleepSound.OFF -> R.string.member_sleep_off
                SleepSound.WHITE_NOISE -> R.string.member_sleep_white_noise
                SleepSound.RAIN -> R.string.member_sleep_rain
                SleepSound.WAVES -> R.string.member_sleep_waves
            })
        }
        volume.shown(current != SleepSound.OFF)
        row.addView(Spinner(context).apply {
            id = View.generateViewId()
            label.labelFor = id
            minimumHeight = context.dp(TOUCH_TARGET_DP)
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, names).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(current.ordinal)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                    val saved = settings.memberSettings
                    val sound = sounds[position]
                    if (sound != saved.sleepSound) {
                        saveSettings(saved.copy(sleepSound = sound))
                        preview.sleepSoon(sound, saved.sleepVolume)
                    }
                    volume.shown(sound != SleepSound.OFF)
                }

                override fun onNothingSelected(parent: AdapterView<*>) = Unit
            }
        }, LinearLayout.LayoutParams(context.dp(180), context.dp(TOUCH_TARGET_DP)))
        addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    /** The sleep volume label and slider, one view so they can be hidden together. */
    private fun LinearLayout.sleepVolume(current: Int): LinearLayout {
        val group = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val valueLabel = group.text(size = 16f, top = 4)
        showVolume(valueLabel, current)
        group.addView(SeekBar(context).apply {
            id = View.generateViewId()
            valueLabel.labelFor = id
            roomy()
            min = MemberSettings.VOLUME_RANGE.first
            max = MemberSettings.VOLUME_RANGE.last
            progress = current
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    saveSettings(settings.memberSettings.copy(sleepVolume = value))
                    preview.sleepSoon(settings.memberSettings.sleepSound, value)
                    showVolume(valueLabel, value)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }, context.sliderParams())
        return group
    }

    private fun LinearLayout.alarmVolume() {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_ALARM
        val label = text(size = 16f, top = 12)
        addView(SeekBar(context).apply {
            id = View.generateViewId()
            label.labelFor = id
            roomy()
            min = audio.getStreamMinVolume(stream)
            max = audio.getStreamMaxVolume(stream)
            progress = audio.getStreamVolume(stream)
            showAlarmVolume(label, progress, min, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) {
                        audio.setStreamVolume(stream, value, 0)
                        onSaved()
                        preview.alarmSoon()
                    }
                    showAlarmVolume(label, value, bar.min, bar.max)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) {
                    bar.progress = audio.getStreamVolume(stream)
                }
            })
        }, context.sliderParams())
    }

    /** In percent, like the sleep volume, whatever steps the device's alarm stream has. */
    private fun showAlarmVolume(label: TextView, value: Int, min: Int, max: Int) {
        val percent = if (max > min) (value - min) * 100 / (max - min) else 0
        label.text = activity.getString(R.string.member_alarm_volume_value, percent)
    }

    private fun showVolume(label: TextView, value: Int) {
        label.text = activity.getString(R.string.member_sleep_volume, value)
    }
}
