package io.github.ghazalyabiodun.ultimatefreeze.daemon

import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files

class PrivilegedDaemonTest {

    @Test
    fun loopbackIpcSyncsConfigAndPersistsJsonToDisk() {
        val directory = Files.createTempDirectory("uf-daemon-test").toFile()
        val configFile = File(directory, "daemon.json")
        val daemon = PrivilegedDaemon(
            configFile = configFile,
            pid = 4321,
            exec = { DaemonCommandResult(0, "") },
            activitiesOf = { pkg -> setOf("$pkg.MainActivity") },
            canChangeComponents = { true }
        )
        daemon.start()
        try {
            val info = JSONObject(daemon.infoJson())
            val port = info.getInt("port")
            val token = info.getString("token")
            assertTrue(info.getBoolean("ok"))
            assertEquals(4321, info.getInt("pid"))
            assertTrue(port > 0)
            assertTrue(token.isNotBlank())

            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 2_000)
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

                fun send(line: String): JSONObject {
                    writer.write(line)
                    writer.newLine()
                    writer.flush()
                    return JSONObject(reader.readLine())
                }

                assertTrue(send(DaemonProtocol.authMessage(token)).getBoolean("ok"))

                val configs = mapOf(
                    "com.example.chat" to ManagedAppConfig(
                        packageName = "com.example.chat",
                        enabled = true,
                        gracePeriodSeconds = 30,
                        disabledComponents = setOf("com.example.chat/com.example.chat.PushService"),
                        wakeComponents = setOf("com.example.chat/com.example.chat.PushService")
                    )
                )
                val syncReply = send(DaemonProtocol.syncMessage(configs, setOf("com.example.off")))
                assertTrue(syncReply.getBoolean("ok"))
                assertEquals(1, syncReply.getInt("clients"))

                assertTrue(configFile.isFile)
                val persisted = DaemonProtocol.parseSnapshot(JSONObject(configFile.readText()))
                assertEquals(configs, persisted.configs)
                assertEquals(setOf("com.example.off"), persisted.pendingRestores)

                val ping = send(DaemonProtocol.pingMessage())
                assertTrue(ping.getBoolean("ok"))
                assertEquals(1, ping.getInt("enabledApps"))
                assertEquals(
                    setOf("com.example.chat/com.example.chat.PushService"),
                    persisted.configs.getValue("com.example.chat").disabledComponents
                )
            }
        } finally {
            daemon.stop()
            directory.deleteRecursively()
        }
    }
}
