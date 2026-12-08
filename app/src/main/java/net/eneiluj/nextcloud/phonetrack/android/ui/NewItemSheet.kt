package net.eneiluj.nextcloud.phonetrack.android.ui

import android.app.Activity
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.google.android.material.bottomsheet.BottomSheetDialog
import net.eneiluj.nextcloud.phonetrack.R

/**
 * The job list's "New" sheet: a new PhoneTrack job, session, Nextcloud Maps job or custom job.
 * Sessions and Maps jobs need a Nextcloud account, so they're only offered with one.
 */
object NewItemSheet {

    interface Actions {
        fun newPhoneTrackJob()
        fun newSession()
        fun newMapsJob()
        fun newCustomJob()
    }

    @JvmStatic
    fun show(activity: Activity, hasAccount: Boolean, actions: Actions) {
        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(R.layout.sheet_new_item)

        fun row(id: Int, @DrawableRes icon: Int, @StringRes title: Int, @StringRes summary: Int, visible: Boolean, action: () -> Unit) {
            val row = dialog.findViewById<View>(id)!!
            row.visibility = if (visible) View.VISIBLE else View.GONE
            row.findViewById<ImageView>(R.id.new_item_icon).setImageResource(icon)
            row.findViewById<TextView>(R.id.new_item_title).setText(title)
            row.findViewById<TextView>(R.id.new_item_summary).setText(summary)
            row.setOnClickListener {
                dialog.dismiss()
                action()
            }
        }

        row(R.id.new_phonetrack, R.drawable.ic_notify_24dp, R.string.fab_create_phonetrack, R.string.new_phonetrack_summary, true) { actions.newPhoneTrackJob() }
        row(R.id.new_session, R.drawable.ic_add_white_24dp, R.string.fab_create_session, R.string.new_session_summary, hasAccount) { actions.newSession() }
        row(R.id.new_maps, R.drawable.ic_location_on_white_24dp, R.string.fab_create_maps, R.string.new_maps_summary, hasAccount) { actions.newMapsJob() }
        row(R.id.new_custom, R.drawable.ic_link_white_24dp, R.string.fab_create_custom, R.string.new_custom_summary, true) { actions.newCustomJob() }

        dialog.show()
    }
}
