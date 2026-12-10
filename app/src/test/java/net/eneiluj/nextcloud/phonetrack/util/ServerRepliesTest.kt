package net.eneiluj.nextcloud.phonetrack.util

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Reading the server's replies, with samples shaped like PhoneTrack's and Nextcloud's. */
class ServerRepliesTest {

    @Test
    fun sessionsOwnAndShared() {
        val sessions = ServerReplies.sessions(
            """[["Family","tok1","pub1",null,1,"x","y"],["From Ann","tok2","pub2",null,0,"x"]]"""
        )
        assertEquals(RemoteSession("Family", "tok1", "pub1", isPublic = true, isFromShare = false), sessions[0])
        assertEquals(RemoteSession("From Ann", "tok2", "pub2", isPublic = false, isFromShare = true), sessions[1])
        val stored = sessions[0].toDBSession("https://cloud.example/")
        assertEquals("tok1", stored.token)
        assertEquals("https://cloud.example/", stored.nextURL)
    }

    @Test
    fun deviceIdByName() {
        // devices are [id, name, alias, color, nametoken, geofences, proximity, shape]
        val text = """[["Family","tok1","pub1",[["12","Pixel",null,"#ff0000","nt",[],[],"round"],[13,"Tablet",null,null,"nt2",[],[],null]],1,"x","y"],
            ["Other","tok2","pub2",[["40","Pixel",null,null,"n",[],[],null]],0,"x","y"]]"""
        assertEquals(12L, ServerReplies.deviceId(text, "tok1", "Pixel"))
        assertEquals(13L, ServerReplies.deviceId(text, "tok1", "Tablet"))
        assertEquals("by session", 40L, ServerReplies.deviceId(text, "tok2", "Pixel"))
        assertNull(ServerReplies.deviceId(text, "tok1", "Watch"))
        assertNull(ServerReplies.deviceId(text, "nope", "Pixel"))
    }

    @Test
    fun colorReply() {
        assertEquals(1, ServerReplies.colorDone("""{"done":1}"""))
        assertEquals(2, ServerReplies.colorDone("""{"done":2}"""))
    }

    @Test
    fun sessionsWithQuotedNumbers() {
        assertFalse(ServerReplies.sessions("""[["S","t","p",null,"0","x","y"]]""")[0].isPublic)
    }

    @Test
    fun unreadableRepliesAreJsonErrors() {
        for (bad in listOf("", "<html>login</html>", """{"not":"a list"}""")) {
            try {
                ServerReplies.sessions(bad)
                fail("should not read: $bad")
            } catch (e: JSONException) {
            }
        }
    }

    @Test
    fun positionsPerDevice() {
        val reply = """{"tok":{
            "phone":{"color":"#ff0000","points":[
                {"lat":49.25,"lon":-123.1,"timestamp":1765000000,"bearing":null,"altitude":70,"speed":null,
                 "accuracy":"5","satellites":9,"batterylevel":88,"useragent":"PhoneTrack"},
                {"lat":49.26,"lon":-123.2,"timestamp":1765000060}]},
            "tablet":{"color":null,"points":[]}}}"""
        val positions = ServerReplies.sessionPositions(reply, "tok")
        assertEquals(setOf("phone"), positions.locations.keys) // devices without points aren't listed
        assertEquals(mapOf("phone" to "#ff0000", "tablet" to null), positions.colors)
        val first = positions.locations.getValue("phone")[0]
        assertEquals(49.25, first.lat, 0.0)
        assertEquals(1765000000L, first.timestamp)
        assertNull(first.bearing)
        assertEquals(5.0, first.accuracy!!, 0.0) // quoted number
        assertEquals(9L, first.satellites)
        assertEquals("PhoneTrack", first.userAgent)
        assertEquals(2, positions.locations.getValue("phone").size)
    }

    @Test
    fun positionsForAnEmptySession() {
        // PHP sends an empty array, not an object, when there's nothing
        assertTrue(ServerReplies.sessionPositions("""{"tok":[]}""", "tok").locations.isEmpty())
        assertTrue(ServerReplies.sessionPositions("""{"other":{}}""", "tok").colors.isEmpty())
    }

    @Test
    fun shareToken() {
        assertEquals("abc", ServerReplies.shareToken("""{"done":1,"code":0,"sharetoken":"abc"}"""))
        assertNull(ServerReplies.shareToken("""{"done":0,"code":1,"sharetoken":""}"""))
    }

    @Test
    fun createdSession() {
        assertEquals("newtok", ServerReplies.createdSession("""{"done":1,"token":"newtok"}"""))
        assertNull(ServerReplies.createdSession("""{"done":0}"""))
        try {
            ServerReplies.createdSession("""{"done":2,"token":""}""")
            fail("an existing name should be refused")
        } catch (e: Exception) {
            assertEquals("Session already exists", e.message)
        }
    }

    @Test
    fun mapsDeviceId() {
        assertEquals(26, ServerReplies.mapsDeviceId("""{"id":5,"deviceId":26}"""))
        assertEquals(0, ServerReplies.mapsDeviceId("{}"))
    }

    @Test
    fun themeColorFromJsonAndXml() {
        assertEquals("#0082c9", ServerReplies.themeColor(
            """{"ocs":{"meta":{"status":"ok"},"data":{"capabilities":{"theming":{"name":"Nextcloud","color":"#0082c9"}}}}}"""))
        assertNull(ServerReplies.themeColor("""{"ocs":{"data":{"capabilities":{}}}}"""))
        assertEquals("#00f", ServerReplies.themeColor("<?xml version=\"1.0\"?><ocs><data><capabilities><theming><color>#00f</color></theming></capabilities></data></ocs>"))
    }

    @Test
    fun done() {
        assertTrue(ServerReplies.isDone("""{"done":1,"friends":[]}"""))
        assertFalse(ServerReplies.isDone("""{"done":0}"""))
        assertFalse(ServerReplies.isDone("not json"))
    }
}
