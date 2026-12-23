package net.eneiluj.nextcloud.phonetrack.service

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import net.eneiluj.nextcloud.phonetrack.service.BatterySaver.Effect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatterySaverTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val power = shadowOf(app.getSystemService(Context.POWER_SERVICE) as PowerManager)
    private val prefs = PreferenceManager.getDefaultSharedPreferences(app)

    // Robolectric's phone limits location unless told otherwise
    @Before
    fun noLimits() = power.setLocationPowerSaveMode(PowerManager.LOCATION_MODE_NO_CHANGE)

    @After
    fun cleanUp() {
        prefs.edit { remove("powerSavingAware") }
        SmsStartedJobs.remove(app, 2)
        power.setIsPowerSaveMode(false)
    }

    @Test
    fun nothingToSayWhenItsOffOrNoJobIsOn() {
        prefs.edit { putBoolean("powerSavingAware", true) }
        assertNull(BatterySaver.effect(app, listOf(1)))
        power.setIsPowerSaveMode(true)
        assertNull(BatterySaver.effect(app, emptyList()))
    }

    @Test
    fun theSettingHoldsBackAllButJobsStartedBySms() {
        prefs.edit { putBoolean("powerSavingAware", true) }
        SmsStartedJobs.add(app, 2)
        power.setIsPowerSaveMode(true)
        assertTrue(BatterySaver.holdsBack(app, 1))
        assertFalse(BatterySaver.holdsBack(app, 2))
        assertEquals(Effect.STOPPED, BatterySaver.effect(app, listOf(1, 2)))
        assertNull(BatterySaver.effect(app, listOf(2)))
    }

    @Test
    fun saysHowThePhoneLimitsLocation() {
        power.setIsPowerSaveMode(true)
        val expected = mapOf(
            PowerManager.LOCATION_MODE_NO_CHANGE to null,
            PowerManager.LOCATION_MODE_GPS_DISABLED_WHEN_SCREEN_OFF to Effect.NO_GPS_SCREEN_OFF,
            PowerManager.LOCATION_MODE_ALL_DISABLED_WHEN_SCREEN_OFF to Effect.NO_LOCATION_SCREEN_OFF,
            PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF to Effect.FEWER_SCREEN_OFF,
            PowerManager.LOCATION_MODE_FOREGROUND_ONLY to Effect.FOREGROUND_ONLY,
        )
        for ((mode, effect) in expected) {
            power.setLocationPowerSaveMode(mode)
            assertEquals(effect, BatterySaver.effect(app, listOf(1)))
        }
    }
}
