package io.github.derusto.gocasa.display.setup

import android.app.Activity
import android.app.TimePickerDialog
import android.media.AudioManager
import android.text.format.DateFormat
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
) {
    private var timePicker: TimePickerDialog? = null

    fun addTo(parent: LinearLayout) = with(parent) {
        val saved = settings.memberSettings
        text(size = 22f, top = 24, value = context.getString(R.string.member_settings_title))
        schedule(R.string.member_weekdays, saved.weekday) { weekday ->
            settings.memberSettings = settings.memberSettings.copy(weekday = weekday)
        }
        schedule(R.string.member_weekends, saved.weekend) { weekend ->
            settings.memberSettings = settings.memberSettings.copy(weekend = weekend)
        }
        alarmVolume()
        toggle(R.string.member_night_light, saved.nightLight) { nightLight ->
            settings.memberSettings = settings.memberSettings.copy(nightLight = nightLight)
        }.also { (it.layoutParams as LinearLayout.LayoutParams).topMargin = activity.dp(16) }
        text(size = 15f, top = 16, value = context.getString(R.string.member_sleep_sound_deferred))
        sleepSound(saved.sleepSound)
        sleepVolume(saved.sleepVolume)
    }

    fun close() {
        timePicker?.dismiss()
        timePicker = null
    }

    private fun LinearLayout.schedule(title: Int, initial: MemberSchedule, save: (MemberSchedule) -> Unit) {
        text(size = 18f, top = 16, value = context.getString(title))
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
        val button = button(label) { }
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
            isChecked = checked
            minHeight = context.dp(48)
            setOnCheckedChangeListener { _, value -> save(value) }
        }.also { addView(it, LinearLayout.LayoutParams(-2, -2)) }

    private fun LinearLayout.sleepSound(current: SleepSound) {
        val label = text(size = 18f, top = 16, value = context.getString(R.string.member_sleep_sound))
        val sounds = SleepSound.entries
        val names = sounds.map { sound ->
            context.getString(when (sound) {
                SleepSound.OFF -> R.string.member_sleep_off
                SleepSound.WHITE_NOISE -> R.string.member_sleep_white_noise
                SleepSound.RAIN -> R.string.member_sleep_rain
                SleepSound.WAVES -> R.string.member_sleep_waves
            })
        }
        addView(Spinner(context).apply {
            id = View.generateViewId()
            label.labelFor = id
            minimumHeight = context.dp(48)
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, names).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(current.ordinal)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                    val saved = settings.memberSettings
                    val sound = sounds[position]
                    if (sound != saved.sleepSound) settings.memberSettings = saved.copy(sleepSound = sound)
                }

                override fun onNothingSelected(parent: AdapterView<*>) = Unit
            }
        }, LinearLayout.LayoutParams(-2, -2))
    }

    private fun LinearLayout.sleepVolume(current: Int) {
        val valueLabel = text(size = 16f)
        showVolume(valueLabel, current)
        addView(SeekBar(context).apply {
            id = View.generateViewId()
            valueLabel.labelFor = id
            min = MemberSettings.VOLUME_RANGE.first
            max = MemberSettings.VOLUME_RANGE.last
            progress = current
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    settings.memberSettings = settings.memberSettings.copy(sleepVolume = value)
                    showVolume(valueLabel, value)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun LinearLayout.alarmVolume() {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_ALARM
        val label = text(size = 16f, top = 16, value = context.getString(R.string.member_alarm_volume))
        addView(SeekBar(context).apply {
            id = View.generateViewId()
            label.labelFor = id
            min = audio.getStreamMinVolume(stream)
            max = audio.getStreamMaxVolume(stream)
            progress = audio.getStreamVolume(stream)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) audio.setStreamVolume(stream, value, 0)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) {
                    bar.progress = audio.getStreamVolume(stream)
                }
            })
        }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun showVolume(label: TextView, value: Int) {
        label.text = activity.getString(R.string.member_sleep_volume, value)
    }
}
