package net.eneiluj.nextcloud.phonetrack.service

import net.eneiluj.nextcloud.phonetrack.model.DBLogjobLocation
import net.eneiluj.nextcloud.phonetrack.persistence.WebTrackHelper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadWorkerTest {
    private val full = DBLogjobLocation(1, 2, 49.5, -123.25, 1700000000, 90.0, 100.0, 1.5, 5.0, 8, 77.0, "ua", false, true)
    private val sparse = DBLogjobLocation(2, 2, 1.0, 2.0, 1700000001, null, null, null, null, null, null, null, false, true)

    @Test
    fun batchKeepsFieldOrderAndMissingValuesAsNull() {
        val points = JSONObject(UploadWorker.toJson(listOf(full, sparse)).toString()).getJSONArray("points")
        assertEquals("[49.5,-123.25,1700000000,100,5,77,8,\"ua\",1.5,90]", points.getJSONArray(0).toString())
        val second = points.getJSONArray(1)
        assertEquals(10, second.length())
        for (i in 3 until 10) assertTrue("field $i", second.isNull(i))
    }

    @Test
    fun singlePositionUsesEmptyStringsForMissingValues() {
        val params = UploadWorker.toMap(sparse)
        assertEquals("1700000001", params[WebTrackHelper.PARAM_TIME])
        assertEquals("", params[WebTrackHelper.PARAM_ALT])
        assertEquals("", params[WebTrackHelper.PARAM_USERAGENT])
        assertEquals("null", params[WebTrackHelper.PARAM_BATTERY]) // as before: the old service sent "null" too
    }
}
