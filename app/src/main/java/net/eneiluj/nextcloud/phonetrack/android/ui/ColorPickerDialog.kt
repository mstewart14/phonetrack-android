package net.eneiluj.nextcloud.phonetrack.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.eneiluj.nextcloud.phonetrack.R

/** The colour picker's swatches and colour codes. */
object ColorPickerDialog {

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
}

/**
 * Picks a colour: a tap on one of the swatches, or any colour typed as #RRGGBB. The chosen
 * colour has a ring and is shown beside the code; the current one is added as a swatch if it
 * isn't one of them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(current: Int, onDismiss: () -> Unit, onPicked: (Int) -> Unit) {
    val opaqueCurrent = current or 0xFF000000.toInt()
    val swatches = ColorPickerDialog.SWATCHES.let { if (opaqueCurrent in it) it else it + opaqueCurrent }
    var chosen by rememberSaveable { mutableIntStateOf(opaqueCurrent) }
    var hex by rememberSaveable { mutableStateOf(ColorPickerDialog.toHex(opaqueCurrent)) }
    val typed = ColorPickerDialog.parseHex(hex)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_colorpicker_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    for (color in swatches) {
                        val selected = color == chosen
                        Box(
                            Modifier
                                .padding(2.dp)
                                .size(48.dp)
                                .clip(CircleShape)
                                .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    chosen = color
                                    hex = ColorPickerDialog.toHex(color)
                                }
                                .semantics { contentDescription = ColorPickerDialog.toHex(color) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(color)))
                        }
                    }
                }
                OutlinedTextField(
                    value = hex,
                    onValueChange = {
                        hex = it
                        ColorPickerDialog.parseHex(it)?.let { color -> chosen = color }
                    },
                    singleLine = true,
                    label = { Text(stringResource(R.string.color_hex_hint)) },
                    leadingIcon = { Box(Modifier.size(24.dp).clip(CircleShape).background(Color(chosen))) },
                    isError = typed == null,
                    supportingText = if (typed == null) { { Text(stringResource(R.string.color_hex_invalid)) } } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onPicked(chosen) }, enabled = typed != null) { Text(stringResource(R.string.simple_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.simple_cancel)) } },
    )
}
