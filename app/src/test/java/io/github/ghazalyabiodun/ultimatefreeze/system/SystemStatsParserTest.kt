package io.github.ghazalyabiodun.ultimatefreeze.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemStatsParserTest {

    @Test
    fun parsesFullSnapshotFromCompactSections() {
        val parsed = SystemStatsParser.parse(FULL_RAW)
        assertNotNull(parsed)
        val snapshot = parsed!!

        // /proc/meminfo wins for RAM and swap totals.
        val ram = snapshot.ram
        assertEquals(4_096_000L, ram.totalKb)
        assertEquals(1_536_000L, ram.availableKb)
        assertEquals(2_560_000L, ram.usedKb)
        assertEquals(102_400L, ram.memFreeKb)
        assertEquals(1_000_000L, ram.dumpsysFreeKb)
        assertEquals(2_048_000L, ram.swapTotalKb)
        assertEquals(512_000L, ram.swapFreeKb)
        assertEquals(1_536_000L, ram.swapUsedKb)
        assertEquals(512_000L, ram.zramPhysicalUsedKb)
        assertEquals(2_048_000L, ram.zramTotalKb)
        assertTrue(ram.hasZram)
        assertEquals(3.0f, ram.zramCompressionRatio!!, 0.001f)
        assertEquals(0.625f, ram.usedFraction, 0.001f)
        assertEquals(0.75f, ram.swapUsedFraction, 0.001f)

        // OOM levels and the first cached-app kill line.
        assertEquals(6, snapshot.oomLevels.size)
        assertEquals(999, snapshot.killStartLevel?.adj)
        assertEquals("CACHED_APP_MAX_ADJ", snapshot.killStartLevel?.name)
        assertEquals(322_560L, snapshot.killStartThresholdKb)
        assertEquals(73_728L, snapshot.foregroundThresholdKb)
        assertEquals(1_000_000L, snapshot.freeMemoryKb)
        assertEquals(677_440L, snapshot.freeHeadroomKb)
        assertEquals(KillPressure.NORMAL, snapshot.killPressure)
        assertEquals(
            listOf(999, 900, 500, 100, 0),
            snapshot.killLadder.map { it.adj }
        )
        assertEquals(
            listOf(322_560L, 221_184L, 221_184L, 92_160L, 73_728L),
            snapshot.killLadder.map { it.thresholdKb }
        )

        // Native aggregate takes the second (PSS) pass and dedupes the pid.
        assertEquals(1, snapshot.nativeProcessCount)
        assertEquals(200_000L, snapshot.nativePssKb)

        // Services: restarting records parse separately and duplicate components collapse.
        assertEquals(2, snapshot.totalServiceCount)
        assertEquals(3, snapshot.apps.size)

        val chat = snapshot.apps[0]
        assertEquals("com.example.chat", chat.packageName)
        assertEquals(50_000L, chat.totalPssKb)
        assertEquals(20_480L, chat.totalSwapPssKb)
        assertEquals(2, chat.processCount)
        assertEquals(1, chat.serviceCount)
        assertEquals(1, chat.foregroundServiceCount)
        assertEquals(ProcessImportance.FOREGROUND, chat.importance)
        assertFalse(chat.cachedOnly)

        val chatMain = chat.processes.first { it.pid == 101 }
        assertEquals("com.example.chat", chatMain.name)
        assertEquals(20_000L, chatMain.pssKb)
        assertEquals(20_480L, chatMain.swapPssKb)
        assertEquals(0, chatMain.oomAdj)
        assertEquals("TOP", chatMain.stateCode)
        assertEquals(ProcessImportance.FOREGROUND, chatMain.importance)
        assertFalse(chatMain.cached)

        val chatSync = chat.processes.first { it.pid == 102 }
        assertEquals("com.example.chat:sync", chatSync.name)
        assertEquals("com.example.chat", chatSync.packageName)
        assertEquals(30_000L, chatSync.pssKb)
        assertEquals(0L, chatSync.swapPssKb)
        assertNull(chatSync.oomAdj)
        assertEquals(ProcessImportance.FOREGROUND, chatSync.importance)

        val chatService = chat.services.single()
        assertEquals("com.example.chat.sync.SyncService", chatService.className)
        assertEquals("SyncService", chatService.simpleName)
        assertEquals("com.example.chat", chatService.processName)
        assertTrue(chatService.isForeground)

        val notes = snapshot.apps[1]
        assertEquals("com.example.notes", notes.packageName)
        assertEquals(15_000L, notes.totalPssKb)
        assertEquals(3_277L, notes.totalSwapPssKb)
        assertEquals(1, notes.processCount)
        assertEquals(1, notes.serviceCount)
        assertEquals(0, notes.foregroundServiceCount)
        assertEquals(ProcessImportance.CACHED, notes.importance)
        assertTrue(notes.cachedOnly)
        val notesProc = notes.processes.single()
        assertEquals(201, notesProc.pid)
        assertEquals(905, notesProc.oomAdj)
        assertEquals("CEM", notesProc.stateCode)
        assertTrue(notesProc.cached)
        val notesService = notes.services.single()
        assertEquals("com.example.notes.RestartService", notesService.className)
        assertEquals("RestartService", notesService.simpleName)
        assertEquals("com.example.notes:bg", notesService.processName)
        assertFalse(notesService.isForeground)

        // An OOM-only process (absent from meminfo) still becomes an app with lastPss/swap.
        val keep = snapshot.apps[2]
        assertEquals("com.example.keep", keep.packageName)
        assertEquals(12_800L, keep.totalPssKb)
        assertEquals(512L, keep.totalSwapPssKb)
        assertEquals(ProcessImportance.SYSTEM, keep.importance)
        assertEquals(-800, keep.processes.single().oomAdj)
        assertEquals("PER", keep.processes.single().stateCode)
    }

    @Test
    fun activityManagerAvailableMemoryDrivesHeadroomAndPressure() {
        val base = SystemStatsParser.parse(FULL_RAW)!!

        val normal = base.copy(
            androidMemory = AndroidMemoryInfo(
                totalKb = 4_096_000L,
                availableKb = 400_000L,
                lowMemoryThresholdKb = 221_184L,
                lowMemory = false
            )
        )
        assertEquals(400_000L, normal.freeMemoryKb)
        assertEquals(77_440L, normal.freeHeadroomKb)
        assertEquals(KillPressure.NORMAL, normal.killPressure)

        val tight = normal.copy(androidMemory = normal.androidMemory.copy(availableKb = 360_000L))
        assertEquals(37_440L, tight.freeHeadroomKb)
        assertEquals(KillPressure.TIGHT, tight.killPressure)

        val killing = normal.copy(androidMemory = normal.androidMemory.copy(availableKb = 322_560L))
        assertEquals(0L, killing.freeHeadroomKb)
        assertEquals(KillPressure.KILLING, killing.killPressure)

        val belowLine = normal.copy(
            androidMemory = AndroidMemoryInfo(availableKb = 200_000L, lowMemory = true, lowMemoryThresholdKb = 221_184L)
        )
        assertEquals(-122_560L, belowLine.freeHeadroomKb)
        assertEquals(KillPressure.KILLING, belowLine.killPressure)

        // Zero ActivityManager data falls back to the compact dumpsys free-RAM figure.
        val fallback = base.copy(androidMemory = AndroidMemoryInfo())
        assertEquals(1_000_000L, fallback.freeMemoryKb)
        assertEquals(KillPressure.NORMAL, fallback.killPressure)
    }

    @Test
    fun restartingServiceRecordsDoNotLeakFieldsIntoThePreviousRecord() {
        val snapshot = SystemStatsParser.parse(RESTARTING_RAW)!!
        val alpha = snapshot.apps.single { it.packageName == "com.alpha" }
        val beta = snapshot.apps.single { it.packageName == "com.beta" }

        val alphaService = alpha.services.single()
        assertEquals("com.alpha.OneService", alphaService.className)
        assertEquals("OneService", alphaService.simpleName)
        assertEquals("com.alpha", alphaService.processName)
        assertFalse(alphaService.isForeground)

        val betaService = beta.services.single()
        assertEquals("com.beta.TwoService", betaService.className)
        assertEquals("TwoService", betaService.simpleName)
        assertEquals("com.beta:bg", betaService.processName)
        assertFalse(betaService.isForeground)
        assertEquals(2, snapshot.totalServiceCount)
    }

    @Test
    fun handlesDevicesWithoutZramOrOomLevels() {
        val snapshot = SystemStatsParser.parse(MINIMAL_RAW)!!
        val ram = snapshot.ram
        assertEquals(1_000_000L, ram.totalKb)
        assertEquals(400_000L, ram.availableKb)
        assertEquals(600_000L, ram.usedKb)
        assertEquals(0L, ram.swapTotalKb)
        assertEquals(0L, ram.swapUsedKb)
        assertFalse(ram.hasZram)
        assertEquals(0L, ram.zramPhysicalUsedKb)
        assertNull(ram.zramCompressionRatio)

        assertTrue(snapshot.oomLevels.isEmpty())
        assertNull(snapshot.killStartLevel)
        assertNull(snapshot.killStartThresholdKb)
        assertNull(snapshot.freeHeadroomKb)
        assertNull(snapshot.foregroundThresholdKb)
        assertEquals(KillPressure.UNKNOWN, snapshot.killPressure)
        assertTrue(snapshot.killLadder.isEmpty())
        assertTrue(snapshot.apps.isEmpty())
        assertEquals(0, snapshot.totalServiceCount)
    }

    @Test
    fun killLadderFallsBackWhenTheCuratedAdjsAreMissing() {
        val snapshot = SystemStatsParser.parse(FALLBACK_LADDER_RAW)!!
        assertEquals(450, snapshot.killStartLevel?.adj)
        assertEquals(
            listOf(450, 150, 50),
            snapshot.killLadder.map { it.adj }
        )
        assertEquals(
            listOf(322_560L, 110_000L, 100_000L),
            snapshot.killLadder.map { it.thresholdKb }
        )
    }

    @Test
    fun rejectsBlankOrUnusableReports() {
        assertNull(SystemStatsParser.parse(null))
        assertNull(SystemStatsParser.parse(""))
        assertNull(SystemStatsParser.parse("   \n\t"))
        assertNull(SystemStatsParser.parse("not a system report"))
        assertNull(
            SystemStatsParser.parse(
                """
                __UF_OOM__
                  OOM levels:
                    999: CACHED_APP_MAX_ADJ ( 322,560K)
                """.trimIndent()
            )
        )
    }

    @Test
    fun oomLevelLabelsAreHumanReadable() {
        assertEquals(
            "Cached app max",
            SystemStatsParser.oomLevelLabel(OomLevel(999, "CACHED_APP_MAX_ADJ", 322_560L))
        )
        assertEquals(
            "Foreground app",
            SystemStatsParser.oomLevelLabel(OomLevel(0, "FOREGROUND_APP_ADJ", 73_728L))
        )
        assertEquals(
            "Persistent process",
            SystemStatsParser.oomLevelLabel(OomLevel(-800, "PERSISTENT_PROC_ADJ", 73_728L))
        )
        assertEquals(
            "Service B",
            SystemStatsParser.oomLevelLabel(OomLevel(800, "SERVICE_B_ADJ", 221_184L))
        )
        assertEquals(
            "Custom tier",
            SystemStatsParser.oomLevelLabel(OomLevel(42, "CUSTOM_TIER_ADJ", 1_000L))
        )
    }

    private companion object {
        val FULL_RAW = """
            __UF_MEMINFO__
            MemTotal:        4096000 kB
            MemFree:          102400 kB
            MemAvailable:    1536000 kB
            SwapTotal:       2048000 kB
            SwapFree:         512000 kB
            __UF_SERVICES__
              * ServiceRecord{aaaa u0 com.example.chat/.sync.SyncService}
                packageName=com.example.chat
                processName=com.example.chat
                isForeground=true
              * ServiceRecord{bbbb u0 com.example.chat/com.example.chat.sync.SyncService}
                packageName=com.example.chat
                processName=com.example.chat
              * Restarting ServiceRecord{cccc u0 com.example.chat/com.example.chat.sync.SyncService}
                packageName=com.example.chat
                processName=com.example.chat
                restartCount=2
              * Restarting ServiceRecord{dddd u0 com.example.notes/.RestartService}
                packageName=com.example.notes
                processName=com.example.notes:bg
            __UF_MEM__
            oom,native,100000,N/A
            oom,native,200000,N/A
            proc,native,init,1,3000,N/A,e
            proc,native,init,1,5000,N/A,e
            proc,fore,com.example.chat,101,10000,N/A,a
            proc,fore,com.example.chat:sync,102,30000,N/A,a
            proc,fore,com.example.chat,101,20000,N/A,a
            proc,cached,com.example.notes,201,15000,N/A,e
            proc,fore,4442,N/A,e
            proc,fore,com.example.bad,notapid,1234,N/A,e
            ram,4096000,1000000,3000000
            zram,512000,2048000,512000
            tuning,192,512,322560,high-end-gfx
            __UF_OOM__
              OOM levels:
                -900: SYSTEM_ADJ (   73,728K)
                  0: FOREGROUND_APP_ADJ (   73,728K)
                100: VISIBLE_APP_ADJ (   92,160K)
                500: SERVICE_ADJ (  221,184K)
                900: CACHED_APP_MIN_ADJ (  221,184K)
                999: CACHED_APP_MAX_ADJ (  322,560K)
                Proc # 1: fg     T/A/TOP  LCMNFU  t: 0 101:com.example.chat/u0a100 (top-activity)
                    oom: max=1001 curRaw=0 setRaw=0 cur=0 set=0
                    state: cur=TOP  set=TOP  lastPss=500MB lastSwapPss=20MB lastCachedPss=0.00
                    cached=false empty=false hasAboveClient=false
                Proc # 2: cch+ 5 b/ /CEM  ------  t: 0 201:com.example.notes/u0a101 (cch-empty)
                    oom: max=1001 curRaw=905 setRaw=905 cur=905 set=905
                    state: cur=CEM  set=CEM  lastPss=15MB lastSwapPss=3.2MB lastCachedPss=15MB
                    cached=true empty=true hasAboveClient=false
                PERS # 3: pers   F/ /PER  LCMNFU  t: 0 301:com.example.keep/1000 (fixed)
                    oom: max=-800 curRaw=-800 setRaw=-800 cur=-800 set=-800
                    state: cur=PER  set=PER  lastPss=12.5MB lastSwapPss=512KB lastCachedPss=0.00
                    cached=false empty=false hasAboveClient=false
        """.trimIndent()

        val RESTARTING_RAW = """
            __UF_MEMINFO__
            MemTotal:        1000000 kB
            MemFree:          100000 kB
            MemAvailable:     500000 kB
            SwapTotal:             0 kB
            SwapFree:              0 kB
            __UF_SERVICES__
              * ServiceRecord{1 u0 com.alpha/.OneService}
                packageName=com.alpha
                processName=com.alpha
              * Restarting ServiceRecord{2 u0 com.beta/.TwoService}
                packageName=com.beta
                processName=com.beta:bg
        """.trimIndent()

        val MINIMAL_RAW = """
            __UF_MEMINFO__
            MemTotal:        1000000 kB
            MemFree:           50000 kB
            MemAvailable:     400000 kB
            SwapTotal:             0 kB
            SwapFree:              0 kB
            __UF_MEM__
            ram,1000000,350000,600000
        """.trimIndent()

        val FALLBACK_LADDER_RAW = """
            __UF_MEMINFO__
            MemTotal:        1000000 kB
            MemFree:          100000 kB
            MemAvailable:     500000 kB
            __UF_OOM__
              OOM levels:
                 50: CUSTOM_LOW_ADJ ( 100,000K)
                150: CUSTOM_HIGH_ADJ ( 110,000K)
                450: CUSTOM_MAX_ADJ ( 322,560K)
        """.trimIndent()
    }
}
