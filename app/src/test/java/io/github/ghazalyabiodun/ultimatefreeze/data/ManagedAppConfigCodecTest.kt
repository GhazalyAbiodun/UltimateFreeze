package io.github.ghazalyabiodun.ultimatefreeze.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedAppConfigCodecTest {

    @Test
    fun defaultsMatchTheDataContract() {
        val config = ManagedAppConfig(packageName = "com.example.app")
        assertFalse(config.enabled)
        assertEquals(0, config.gracePeriodSeconds)
        assertTrue(config.hardLockBackground)
        assertTrue(config.disableWakeComponents)
        assertFalse(config.keepComponentsDisabledWhileClosedOnly)
        assertEquals(emptySet<String>(), config.disabledComponents)
        assertEquals(emptySet<String>(), config.wakeComponents)
    }

    @Test
    fun roundTripsEveryFieldAndTheExactDisabledComponentSet() {
        val original = mapOf(
            "com.example.chat" to ManagedAppConfig(
                packageName = "com.example.chat",
                enabled = true,
                gracePeriodSeconds = 30,
                hardLockBackground = true,
                disableWakeComponents = true,
                keepComponentsDisabledWhileClosedOnly = true,
                disabledComponents = setOf(
                    "com.example.chat/com.example.chat.BootReceiver",
                    "com.example.chat/com.example.chat.PushService"
                ),
                wakeComponents = setOf(
                    "com.example.chat/com.example.chat.BootReceiver",
                    "com.example.chat/com.example.chat.PushService",
                    "com.example.chat/com.example.chat.SyncReceiver"
                )
            ),
            "com.example.mail" to ManagedAppConfig(
                packageName = "com.example.mail",
                enabled = false,
                gracePeriodSeconds = 0,
                hardLockBackground = false,
                disableWakeComponents = false,
                keepComponentsDisabledWhileClosedOnly = false,
                disabledComponents = emptySet()
            )
        )

        val encoded = ManagedAppConfigCodec.encodeConfigs(original)
        val decoded = ManagedAppConfigCodec.decodeConfigs(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun encodeSortsConfigsAndComponentsForStableOutput() {
        val encoded = ManagedAppConfigCodec.encodeConfigs(
            mapOf(
                "com.z.app" to ManagedAppConfig(
                    packageName = "com.z.app",
                    enabled = true,
                    disabledComponents = setOf("com.z.app/com.z.app.Z", "com.z.app/com.z.app.A")
                ),
                "com.a.app" to ManagedAppConfig(packageName = "com.a.app")
            )
        )
        val array = JSONArray(encoded)
        assertEquals(2, array.length())
        assertEquals("com.a.app", array.getJSONObject(0).getString("packageName"))
        val zComponents = array.getJSONObject(1).getJSONArray("disabledComponents")
        assertEquals("com.z.app/com.z.app.A", zComponents.getString(0))
        assertEquals("com.z.app/com.z.app.Z", zComponents.getString(1))
    }

    @Test
    fun decodeRejectsInvalidOrBlankInput() {
        assertEquals(emptyMap<String, ManagedAppConfig>(), ManagedAppConfigCodec.decodeConfigs(null))
        assertEquals(emptyMap<String, ManagedAppConfig>(), ManagedAppConfigCodec.decodeConfigs(""))
        assertEquals(emptyMap<String, ManagedAppConfig>(), ManagedAppConfigCodec.decodeConfigs("{not json"))
        assertEquals(emptyMap<String, ManagedAppConfig>(), ManagedAppConfigCodec.decodeConfigs("\"text\""))
    }

    @Test
    fun decodeSkipsEntriesWithoutAPackageNameAndMissingFieldsFallBackSafely() {
        val raw = JSONArray()
            .put(JSONObject().put("enabled", true))
            .put(JSONObject().put("packageName", "   "))
            .put(JSONObject().put("packageName", "com.example.app"))
            .toString()

        val decoded = ManagedAppConfigCodec.decodeConfigs(raw)
        assertEquals(setOf("com.example.app"), decoded.keys)
        val config = decoded.getValue("com.example.app")
        assertFalse(config.enabled)
        assertEquals(0, config.gracePeriodSeconds)
        assertTrue(config.hardLockBackground)
        assertTrue(config.disableWakeComponents)
        assertFalse(config.keepComponentsDisabledWhileClosedOnly)
        assertEquals(emptySet<String>(), config.disabledComponents)
    }

    @Test
    fun decodeClampsGracePeriodAndDropsBlankComponents() {
        val raw = JSONArray()
            .put(
                JSONObject()
                    .put("packageName", "com.example.negative")
                    .put("gracePeriodSeconds", -25)
                    .put("disabledComponents", JSONArray().put("").put("  ").put("com.example.negative/com.example.negative.R"))
            )
            .put(
                JSONObject()
                    .put("packageName", "com.example.huge")
                    .put("gracePeriodSeconds", 999_999)
            )
            .toString()

        val decoded = ManagedAppConfigCodec.decodeConfigs(raw)
        assertEquals(0, decoded.getValue("com.example.negative").gracePeriodSeconds)
        assertEquals(
            setOf("com.example.negative/com.example.negative.R"),
            decoded.getValue("com.example.negative").disabledComponents
        )
        assertEquals(
            ManagedAppConfigCodec.MAX_GRACE_SECONDS,
            decoded.getValue("com.example.huge").gracePeriodSeconds
        )
    }

    @Test
    fun stringSetRoundTripsAndHandlesBrokenInput() {
        val values = setOf("com.example.a", "com.example.b")
        val encoded = ManagedAppConfigCodec.encodeStringSet(values)
        assertEquals(values, ManagedAppConfigCodec.decodeStringSet(encoded))
        assertEquals(emptySet<String>(), ManagedAppConfigCodec.decodeStringSet(null))
        assertEquals(emptySet<String>(), ManagedAppConfigCodec.decodeStringSet("not-json"))
        assertEquals(
            setOf("com.example.a"),
            ManagedAppConfigCodec.decodeStringSet(JSONArray().put("com.example.a").put(" ").toString())
        )
    }
}
