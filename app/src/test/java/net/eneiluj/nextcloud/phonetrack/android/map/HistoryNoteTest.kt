package net.eneiluj.nextcloud.phonetrack.android.map

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.model.BasicLocation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryNoteTest {

    @get:Rule
    val compose = createComposeRule()

    private fun time(text: String) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).parse(text)!!.time / 1000

    private fun device(name: String, count: Int, vararg times: String): DeviceView {
        val line = times.map { BasicLocation(45.0, -75.0, time(it), null, null, null, null, null, null, null) }
        val last = BasicLocation(45.0, -75.0, time("2020-01-01 00:00"), null, null, null, null, null, null, null)
        return DeviceView(name, "#E53935", false, line.lastOrNull() ?: last, line, count, shown = true, onMap = true)
    }

    @Test
    fun saysHowManyPointsAndFromWhenToWhen() {
        val state = MapState(
            incomplete = true,
            devices = listOf(
                device("A", 10_000, "2026-12-07 14:30", "2026-12-10 08:00"),
                device("B", 381, "2026-12-08 10:00", "2026-12-11 00:59"),
                device("nothing inside the filter", 0),
            ),
        )
        compose.setContent { PhoneTrackTheme { HistoryNote(state, Modifier) } }
        val text = "Only the newest 10,381 points are loaded\n2026-12-07 14:30 to 2026-12-11 00:59"
        compose.onNodeWithText(text).assertIsDisplayed()
        compose.onNodeWithContentDescription("Dismiss").performClick()
        compose.onNodeWithText(text).assertDoesNotExist()
    }
}
