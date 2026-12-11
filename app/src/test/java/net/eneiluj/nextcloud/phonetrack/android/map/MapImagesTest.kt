package net.eneiluj.nextcloud.phonetrack.android.map

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MapImagesTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private val file: File
        get() {
            MapImages.configure(app)
            return File(Configuration.getInstance().getOsmdroidTileCache(app), SqlTileWriter.DATABASE_FILENAME)
        }

    /** Writes images of 1000 bytes the way osmdroid stores them; [expires] in fetching order. */
    private fun store(source: String, expires: IntRange) {
        file.parentFile!!.mkdirs()
        SqlTileWriter() // makes the table
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            for (i in expires) {
                db.insertOrThrow("tiles", null, ContentValues().apply {
                    put("key", i)
                    put("provider", source)
                    put("tile", ByteArray(1000))
                    put("expires", i)
                })
            }
        }
    }

    private fun sizes() = MapImages.stored(app).associate { it.layer to it.bytes }

    @After
    fun clear() = MapImages.stored(app).forEach { MapImages.clear(app, it.source) }

    @Test
    fun eachLayerHasItsSizeAndCanBeCleared() {
        store("Mapnik", 1..5)
        store("ThunderforestCycle", 6..7)
        assertEquals(mapOf("OpenStreetMap Mapnik" to 5000L, "OpenCycleMap" to 2000L), sizes())
        MapImages.clear(app, "Mapnik")
        assertEquals(mapOf("OpenCycleMap" to 2000L), sizes())
    }

    @Test
    fun theOldestGoWhenOverTheLimit() {
        store("OpenTopoMap", 1..10)
        store("Mapnik", 11..20)
        MapImages.trim(app, 20_000)
        assertEquals("at the limit", 20_000L, sizes().values.sum())
        MapImages.trim(app, 0)
        assertEquals("no limit", 20_000L, sizes().values.sum())
        MapImages.trim(app, 10_000)
        assertEquals(mapOf("OpenStreetMap Mapnik" to 9000L), sizes())
    }

    @Test
    fun mapServersGetTheAppsNameNotItsId() {
        MapImages.configure(app)
        assertTrue(Configuration.getInstance().userAgentValue.startsWith("phonetrack-android/"))
    }

    @Test
    fun nothingStoredYet() {
        assertEquals(emptyMap<String, Long>(), sizes())
        assertEquals(100, MapImages.limitMb(app))
    }
}
