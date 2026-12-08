package net.eneiluj.nextcloud.phonetrack.android.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.GridLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import net.eneiluj.nextcloud.phonetrack.R

/**
 * Picks a colour: a tap on one of the swatches, or any colour typed as #RRGGBB. The chosen
 * colour has a ring and is shown beside the code; the current one is added as a swatch if it
 * isn't one of them.
 */
object ColorPickerDialog {

    fun interface Picked {
        fun onPicked(color: Int)
    }

    /** Material colours (500), plus the app's own blue, black and grey. */
    @JvmField
    val SWATCHES = intArrayOf(
        0xFF0082C9.toInt(), 0xFF2196F3.toInt(), 0xFF00BCD4.toInt(), 0xFF009688.toInt(),
        0xFF4CAF50.toInt(), 0xFF8BC34A.toInt(), 0xFFCDDC39.toInt(), 0xFFFFC107.toInt(),
        0xFFFF9800.toInt(), 0xFFFF5722.toInt(), 0xFFF44336.toInt(), 0xFFE91E63.toInt(),
        0xFF9C27B0.toInt(), 0xFF673AB7.toInt(), 0xFF3F51B5.toInt(), 0xFF795548.toInt(),
        0xFF607D8B.toInt(), 0xFF000000.toInt(),
    )

    /** "#RRGGBB" for [color] (alpha dropped). */
    @JvmStatic
    fun toHex(color: Int): String = String.format("#%06X", color and 0xFFFFFF)

    /** The colour for "#RRGGBB", "RRGGBB" or "#RGB", or null. */
    @JvmStatic
    fun parseHex(text: String): Int? {
        var hex = text.trim().removePrefix("#")
        if (hex.length == 3) hex = hex.map { "$it$it" }.joinToString("")
        if (hex.length != 6 || !hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return (0xFF000000 or hex.toLong(16)).toInt()
    }

    @JvmStatic
    fun show(activity: Activity, current: Int, picked: Picked) {
        val view = activity.layoutInflater.inflate(R.layout.dialog_color, null)
        val grid = view.findViewById<GridLayout>(R.id.color_grid)
        val hexLayout = view.findViewById<TextInputLayout>(R.id.color_hex_layout)
        val hex = view.findViewById<TextInputEditText>(R.id.color_hex)
        val size = (52 * activity.resources.displayMetrics.density).toInt() // a 38dp colour and room for the ring
        val margin = (2 * activity.resources.displayMetrics.density).toInt()
        val opaqueCurrent = current or 0xFF000000.toInt()
        val colors = if (opaqueCurrent in SWATCHES) SWATCHES else SWATCHES + opaqueCurrent
        val swatches = ArrayList<View>()

        var chosen = opaqueCurrent
        fun select(color: Int, fromHex: Boolean) {
            chosen = color
            for (swatch in swatches) {
                val isIt = swatch.tag == color
                swatch.isSelected = isIt
                swatch.foreground = if (isIt) ContextCompat.getDrawable(activity, R.drawable.color_swatch_selected) else null
            }
            if (!fromHex) hex.setText(toHex(color))
            hexLayout.error = null
            hexLayout.setStartIconTintList(ColorStateList.valueOf(color))
        }

        for (color in colors) {
            val swatch = View(activity).apply {
                tag = color
                setBackgroundResource(R.drawable.color_swatch_inset)
                backgroundTintList = ColorStateList.valueOf(color)
                contentDescription = toHex(color)
                setOnClickListener { select(color, false) }
            }
            grid.addView(swatch, GridLayout.LayoutParams().apply {
                width = size; height = size
                setMargins(margin, margin, margin, margin)
            })
            swatches += swatch
        }
        hexLayout.setStartIconDrawable(R.drawable.color_swatch)

        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.settings_colorpicker_title)
            .setView(view)
            .setPositiveButton(R.string.simple_ok) { _, _ -> picked.onPicked(chosen) }
            .setNegativeButton(R.string.simple_cancel, null)
            .create()

        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val color = parseHex(s.toString())
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                    isEnabled = color != null
                    alpha = if (isEnabled) 1f else 0.38f // the dialog's button colour has no disabled shade
                }
                if (color == null) {
                    hexLayout.error = activity.getString(R.string.color_hex_invalid)
                } else if (color != chosen) {
                    select(color, true)
                }
            }
        })
        select(opaqueCurrent, false)
        dialog.show()
    }
}
