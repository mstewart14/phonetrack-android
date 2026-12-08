package net.eneiluj.nextcloud.phonetrack.android.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.TypedArray
import android.util.AttributeSet
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import net.eneiluj.nextcloud.phonetrack.R

/** A setting holding a colour (an int), shown as a round swatch at the end of the row. */
class ColorPreference @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    Preference(context, attrs) {

    private var color = 0

    init {
        widgetLayoutResource = R.layout.preference_color_swatch
    }

    var value: Int
        get() = color
        set(value) {
            color = value
            persistInt(value)
            notifyChanged()
        }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any = a.getColor(index, 0)

    override fun onSetInitialValue(defaultValue: Any?) {
        color = getPersistedInt(defaultValue as? Int ?: 0)
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        holder.findViewById(R.id.color_swatch)?.backgroundTintList = ColorStateList.valueOf(color)
    }
}
