package io.github.derusto.gocasa.display.setup

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** First-run setup serves Wall and Member displays, so its words name the display with a placeholder. */
class SetupCopyTest {
    private val strings: Map<String, String> = File("src/main/res/values/strings.xml").readText()
        .let { Regex("""<string name="(\w+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(it) }
        .associate { it.groupValues[1] to it.groupValues[2] }

    private val sharedByBothModes = strings.filterKeys {
        (it.startsWith("setup_") && it != "setup_open_wall") || it == "picker_too_old" || it == "settings_close"
    }

    @Test
    fun setupAndPickerWordsNeverNameTheWallDisplayDirectly() {
        val offenders = sharedByBothModes.filterValues { it.contains("Wall") }.keys
        assertTrue("Say %1\$s instead of Wall in: $offenders", offenders.isEmpty())
    }

    @Test
    fun theWordsThatNameTheDisplayTakeItAsAPlaceholder() {
        listOf(
            "setup_welcome_body", "setup_home_body", "setup_home_loss", "setup_admin_loss", "setup_camera_body",
            "setup_lock_body", "setup_lock_loss", "setup_lock_done", "picker_too_old", "settings_close",
        )
            .forEach { assertTrue("$it needs %1\$s", strings.getValue(it).contains("%1\$s")) }
    }
}
