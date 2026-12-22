package io.github.ghazalyabiodun.ultimatefreeze.daemon

import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DaemonProtocolTest {

    private val configs = mapOf(
        "com.example.chat" to ManagedAppConfig(
            packageName = "com.example.chat",
            enabled = true,
            gracePeriodSeconds = 30,
            hardLockBackground = true,
            disableWakeComponents = true,
            keepComponentsDisabledWhileClosedOnly = true,
            disabledComponents = setOf("com.example.chat/com.example.chat.PushService"),
            wakeComponents = setOf(
                "com.example.chat/com.example.chat.PushService",
                "com.example.chat/com.example.chat.BootReceiver"
            )
        ),
        "com.example.off" to ManagedAppConfig(
            packageName = "com.example.off",
            enabled = false
        )
    )

    @Test
    fun snapshotJsonRoundTripsConfigsPendingRestoresAndWakeSet() {
        val snapshot = DaemonSnapshot(
            configs = configs,
            pendingRestores = setOf("com.example.off")
        )
        val json = JSONObject(DaemonProtocol.encodeSnapshotJson(snapshot, updatedAt = 1234L))
        assertEquals(1, json.getInt("version"))
        assertEquals(1234L, json.getLong("updatedAt"))

        val parsed = DaemonProtocol.parseSnapshot(json)
        assertEquals(snapshot, parsed)
        assertEquals(
            setOf(
                "com.example.chat/com.example.chat.PushService",
                "com.example.chat/com.example.chat.BootReceiver"
            ),
            parsed.configs.getValue("com.example.chat").wakeComponents
        )
    }

    @Test
    fun syncMessageCarriesSnapshotPayload() {
        val message = JSONObject(DaemonProtocol.syncMessage(configs, setOf("com.example.off")))
        assertEquals(DaemonProtocol.TYPE_SYNC, message.getString("type"))
        val snapshot = DaemonProtocol.parseSnapshot(message)
        assertEquals(configs, snapshot.configs)
        assertEquals(setOf("com.example.off"), snapshot.pendingRestores)
    }

    @Test
    fun controlMessagesUseTheExpectedTypes() {
        val auth = JSONObject(DaemonProtocol.authMessage("token-123"))
        assertEquals(DaemonProtocol.TYPE_AUTH, auth.getString("type"))
        assertEquals("token-123", auth.getString("token"))

        val foreground = JSONObject(DaemonProtocol.foregroundMessage("com.example.chat"))
        assertEquals(DaemonProtocol.TYPE_FOREGROUND, foreground.getString("type"))
        assertEquals("com.example.chat", foreground.getString("package"))

        val ping = JSONObject(DaemonProtocol.pingMessage())
        assertEquals(DaemonProtocol.TYPE_PING, ping.getString("type"))
    }

    @Test
    fun invalidOrMissingSnapshotFieldsFailSafe() {
        val empty = DaemonProtocol.parseSnapshot(JSONObject())
        assertTrue(empty.configs.isEmpty())
        assertTrue(empty.pendingRestores.isEmpty())

        val broken = DaemonProtocol.parseSnapshot(
            JSONObject().put("configs", "{not-json").put("pendingRestores", 42)
        )
        assertTrue(broken.configs.isEmpty())
        assertTrue(broken.pendingRestores.isEmpty())
        assertFalse(broken.configs.containsKey("com.example.chat"))
    }
}
