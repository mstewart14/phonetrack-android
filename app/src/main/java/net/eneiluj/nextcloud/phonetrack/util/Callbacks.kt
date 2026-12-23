package net.eneiluj.nextcloud.phonetrack.util

import net.eneiluj.nextcloud.phonetrack.model.BasicLocation

/** Told when a sync with the server is done. */
interface ICallback {
    fun onFinish()
}

/** Gets a session's positions per device and each device's colour; [message] is the error, if any. */
fun interface IGetLastPosCallback {
    fun onFinish(locations: Map<String, List<BasicLocation>>?, colors: Map<String, String?>?, message: String)
}
