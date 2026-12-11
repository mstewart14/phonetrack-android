package net.eneiluj.nextcloud.phonetrack.android.map

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.annotation.WorkerThread
import androidx.core.database.sqlite.transaction
import androidx.preference.PreferenceManager
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.modules.SqlTileWriter
import java.io.File

/**
 * The map images osmdroid keeps on the phone as they're viewed. osmdroid's own limit goes by the
 * size of its database file, which doesn't shrink when images are removed, so it would go on
 * removing them; that's turned off, and [trim] does it here.
 */
object MapImages {
    private const val TAG = "MapImages"
    private const val MEGABYTE = 1_000_000L

    const val DEFAULT_LIMIT_MB = 100

    /** The limits to choose from, in MB; 0 is no limit. */
    val LIMITS_MB = listOf(50, 100, 250, 500, 1000, 0)

    /** The images of one map layer. */
    data class Stored(val source: String, val layer: String, val bytes: Long)

    /** Sets osmdroid up; must come before any use of it. */
    fun configure(context: Context) {
        Configuration.getInstance().apply {
            load(context, PreferenceManager.getDefaultSharedPreferences(context))
            // what map servers are told; by default the app's ID
            userAgentValue = "phonetrack-android/" + SupportUtil.getAppVersionName(context)
            tileFileSystemCacheMaxBytes = Long.MAX_VALUE
        }
        SqlTileWriter.setCleanupOnStart(false)
    }

    fun bytes(limitMb: Int): Long = limitMb * MEGABYTE

    fun limitMb(context: Context): Int =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(context.getString(R.string.pref_key_map_images), null)?.toIntOrNull()
            ?.takeIf { it in LIMITS_MB } ?: DEFAULT_LIMIT_MB

    /** What's stored of each layer, the most first. */
    @WorkerThread
    fun stored(context: Context): List<Stored> = use(context, emptyList()) { db ->
        db.rawQuery("SELECT provider, SUM(LENGTH(tile)) FROM tiles GROUP BY provider ORDER BY 2 DESC", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val source = rows.getString(0).orEmpty()
                    add(Stored(source, MapLayers.ofSource(context, source), rows.getLong(1)))
                }
            }
        }
    }

    /** Removes all images of one layer. */
    @WorkerThread
    fun clear(context: Context, source: String) = use(context, Unit) { db ->
        db.delete("tiles", "provider = ?", arrayOf(source))
        db.execSQL("VACUUM")
    }

    /** Over the limit, removes the images fetched longest ago, to somewhat under it. */
    @WorkerThread
    fun trim(context: Context, limit: Long = bytes(limitMb(context))) {
        if (limit > 0) use(context, Unit) { db -> trim(db, limit) }
    }

    private fun trim(db: SQLiteDatabase, limit: Long) {
        val total = db.rawQuery("SELECT SUM(LENGTH(tile)) FROM tiles", null).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        if (total <= limit) return
        var toRemove = total - limit / 10 * 9
        // an image's expiry date moves with when it was fetched
        val rows = ArrayList<Long>()
        db.rawQuery("SELECT rowid, LENGTH(tile) FROM tiles ORDER BY expires", null).use {
            while (toRemove > 0 && it.moveToNext()) {
                rows += it.getLong(0)
                toRemove -= it.getLong(1)
            }
        }
        db.transaction {
            for (row in rows) delete("tiles", "rowid = ?", arrayOf(row.toString()))
        }
        db.execSQL("VACUUM")
        Log.d(TAG, "removed ${rows.size} map images over the limit")
    }

    /** Runs [action] on osmdroid's database, if there is one; [otherwise] if not, or if it fails. */
    private fun <T> use(context: Context, otherwise: T, action: (SQLiteDatabase) -> T): T {
        configure(context)
        val file = File(Configuration.getInstance().getOsmdroidTileCache(context), SqlTileWriter.DATABASE_FILENAME)
        if (!file.exists()) return otherwise
        return try {
            Store().database()?.let(action) ?: otherwise
        } catch (e: SQLException) {
            Log.w(TAG, "map images: $e")
            otherwise
        }
    }

    /** osmdroid's own store, for its database connection. */
    private class Store : SqlTileWriter() {
        fun database(): SQLiteDatabase? = getDb()
    }
}
