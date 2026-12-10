package net.eneiluj.nextcloud.phonetrack.util

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.appcompat.view.ContextThemeWrapper
import net.eneiluj.nextcloud.phonetrack.R
import org.osmdroid.tileprovider.util.StorageUtils
import java.io.File
import java.util.Locale

/** Offline map files (Mapsforge .map) for the map screen. */
object MapUtils {

    private const val TAG = "MapUtils"

    /** Asks which imported map file to delete, and deletes it. */
    fun showDeleteMapFileDialog(context: Context) {
        val files = importedMapFiles(context)
        if (files.isEmpty()) {
            toast(context, R.string.settings_no_osmdroid_files_found)
            return
        }
        AlertDialog.Builder(ContextThemeWrapper(context, R.style.AppThemeDialog))
            .setTitle(context.getString(R.string.settings_osmdroid_delete_label))
            .setSingleChoiceItems(files.map { it.name }.toTypedArray(), -1) { dialog, which ->
                Log.v(TAG, "about to delete ${files[which].name}")
                files[which].delete()
                toast(context, R.string.settings_osmdroid_delete_success)
                dialog.dismiss()
            }
            .setNegativeButton(context.getString(R.string.simple_cancel), null)
            .show()
    }

    /** The app's own storage, where map files are imported to (no permission needed). */
    private fun mapDir(context: Context): File? =
        context.getExternalFilesDirs(null).firstOrNull()?.takeIf { it.exists() }

    private fun importedMapFiles(context: Context): List<File> = mapDir(context)?.let(::scan).orEmpty()

    /**
     * Offline map files: those imported into the app's own storage, which needs no permission,
     * and any in an "osmdroid" folder at the top of a storage volume, where readable.
     */
    fun findMapFiles(context: Context): List<File> {
        val maps = importedMapFiles(context).toMutableSet()
        for (storage in StorageUtils.getStorageList()) {
            val dir = File(storage.path, "osmdroid")
            if (dir.exists()) maps += scan(dir)
        }
        return maps.toList()
    }

    private fun scan(dir: File): List<File> =
        dir.listFiles { file -> file.name.lowercase(Locale.ROOT).endsWith(".map") }?.toList().orEmpty()

    /** Copies a map file the user picked into the app's storage; says how it went in a toast. */
    fun importMapFile(context: Context, selectedFile: Uri): Boolean {
        val (rawName, size) = context.contentResolver.query(selectedFile, null, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            (if (nameIndex >= 0) cursor.getString(nameIndex) else null) to (if (sizeIndex >= 0) cursor.getLong(sizeIndex) else 0L)
        } ?: (null to 0L)

        // The display name comes from whichever app provides the file: keep only the
        // last path component so it can't point outside the map directory.
        val name = rawName?.let { File(it).name }.orEmpty()
        if (name.isEmpty() || name == "." || name == "..") {
            Log.e(TAG, "Refusing map file with invalid name")
            return failed(context, R.string.osmdroid_file_load_exception)
        }
        val dir = mapDir(context) ?: return failed(context, R.string.osmdroid_file_load_exception)
        return try {
            val dest = File(dir, name)
            if (dest.canonicalFile.parentFile != dir.canonicalFile) {
                Log.e(TAG, "Refusing map file outside the map directory")
                return failed(context, R.string.osmdroid_file_load_exception)
            }
            if (dest.exists()) dest.delete()
            if (size > dir.freeSpace) return failed(context, R.string.osmdroid_file_load_no_space)
            val input = context.contentResolver.openInputStream(selectedFile)
                ?: return failed(context, R.string.osmdroid_file_load_exception)
            input.use { from -> dest.outputStream().use { to -> from.copyTo(to) } }
            toast(context, R.string.osmdroid_file_load_success)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Map file import failed: $e")
            failed(context, R.string.osmdroid_file_load_exception)
        }
    }

    private fun failed(context: Context, message: Int): Boolean {
        toast(context, message)
        return false
    }

    private fun toast(context: Context, message: Int) =
        Toast.makeText(context, context.getString(message), Toast.LENGTH_LONG).show()
}
