package io.github.ghazalyabiodun.ultimatefreeze.system

import kotlin.math.roundToLong

/** Memory information reported by Android's ActivityManager for this device. */
data class AndroidMemoryInfo(
    val totalKb: Long = 0L,
    val availableKb: Long = 0L,
    val lowMemoryThresholdKb: Long = 0L,
    val lowMemory: Boolean = false
)

data class RamStats(
    val totalKb: Long,
    val usedKb: Long,
    val availableKb: Long,
    val memFreeKb: Long,
    /** Free RAM as Android's meminfo reports it, used by the LMK/OOM thresholds. */
    val dumpsysFreeKb: Long,
    val swapTotalKb: Long,
    val swapFreeKb: Long,
    val swapUsedKb: Long,
    val zramPhysicalUsedKb: Long,
    val zramTotalKb: Long,
    val hasZram: Boolean
) {
    val usedFraction: Float
        get() = if (totalKb > 0L) (usedKb.toFloat() / totalKb.toFloat()).coerceIn(0f, 1f) else 0f

    val swapUsedFraction: Float
        get() = if (swapTotalKb > 0L) (swapUsedKb.toFloat() / swapTotalKb.toFloat()).coerceIn(0f, 1f) else 0f

    /** How many times the compressed swap contents are smaller than the swappable data. */
    val zramCompressionRatio: Float?
        get() = if (hasZram && swapUsedKb > 0L && zramPhysicalUsedKb > 0L) {
            swapUsedKb.toFloat() / zramPhysicalUsedKb.toFloat()
        } else {
            null
        }
}

data class OomLevel(
    val adj: Int,
    val name: String,
    val thresholdKb: Long
)

enum class ProcessImportance(val label: String, val sortOrder: Int) {
    SYSTEM("System", 0),
    FOREGROUND("Foreground", 1),
    VISIBLE("Visible", 2),
    PERCEPTIBLE("Perceptible", 3),
    SERVICE("Service", 4),
    PREVIOUS("Previous", 5),
    CACHED("Cached", 6)
}

enum class KillPressure { NORMAL, TIGHT, KILLING, UNKNOWN }

data class RunningProcess(
    val pid: Int,
    val name: String,
    val packageName: String,
    val pssKb: Long,
    val swapPssKb: Long,
    val oomAdj: Int?,
    val stateCode: String?,
    val category: String?,
    val cached: Boolean,
    val importance: ProcessImportance
)

data class RunningService(
    val packageName: String,
    val className: String,
    val simpleName: String,
    val processName: String?,
    val isForeground: Boolean
)

data class RunningApp(
    val packageName: String,
    val processes: List<RunningProcess>,
    val services: List<RunningService>,
    val totalPssKb: Long,
    val totalSwapPssKb: Long,
    val importance: ProcessImportance
) {
    val processCount: Int get() = processes.size
    val serviceCount: Int get() = services.size
    val foregroundServiceCount: Int get() = services.count { it.isForeground }
    val cachedOnly: Boolean get() = processes.isNotEmpty() && processes.all { it.importance == ProcessImportance.CACHED }
}

data class SystemSnapshot(
    val ram: RamStats,
    val oomLevels: List<OomLevel>,
    val apps: List<RunningApp>,
    val nativeProcessCount: Int = 0,
    val nativePssKb: Long = 0L,
    val totalServiceCount: Int = 0,
    val androidMemory: AndroidMemoryInfo = AndroidMemoryInfo(),
    val capturedAt: Long = 0L
) {
    /**
     * Android's low-memory killer starts with the least important cached tier, which carries the
     * highest threshold in the OOM levels table.
     */
    val killStartLevel: OomLevel?
        get() = oomLevels.filter { it.adj >= CACHED_APP_MIN_ADJ }.maxByOrNull { it.adj }
            ?: oomLevels.maxByOrNull { it.thresholdKb }

    val killStartThresholdKb: Long?
        get() = killStartLevel?.thresholdKb?.takeIf { it > 0L }

    /**
     * Free RAM the way ActivityManager measures it (`MemoryInfo.availMem`, MemFree + Cached),
     * falling back to the compact dumpsys free-RAM figure when ActivityManager is unavailable.
     */
    val freeMemoryKb: Long
        get() = androidMemory.availableKb.takeIf { it > 0L } ?: ram.dumpsysFreeKb

    val freeHeadroomKb: Long?
        get() = killStartThresholdKb?.let { freeMemoryKb - it }

    val foregroundThresholdKb: Long?
        get() = oomLevels.firstOrNull { it.adj == 0 }?.thresholdKb?.takeIf { it > 0L }

    val killPressure: KillPressure
        get() {
            val threshold = killStartThresholdKb?.takeIf { it > 0L } ?: return KillPressure.UNKNOWN
            val free = freeMemoryKb
            return when {
                free <= threshold -> KillPressure.KILLING
                free - threshold <= threshold / 8 -> KillPressure.TIGHT
                else -> KillPressure.NORMAL
            }
        }

    /** Five representative steps from first cached kill down to the foreground line. */
    val killLadder: List<OomLevel>
        get() {
            val preferred = KILL_LADDER_ADJS.mapNotNull { adj ->
                oomLevels.firstOrNull { it.adj == adj && it.thresholdKb > 0L }
            }
            if (preferred.isNotEmpty()) return preferred
            return oomLevels
                .filter { it.adj >= 0 && it.thresholdKb > 0L }
                .sortedWith(compareByDescending<OomLevel> { it.thresholdKb }.thenByDescending { it.adj })
                .distinctBy { it.thresholdKb }
                .take(KILL_LADDER_ADJS.size)
        }

    val nonNativeProcessCount: Int
        get() = apps.sumOf { it.processCount }

    private companion object {
        const val CACHED_APP_MIN_ADJ = 900
        val KILL_LADDER_ADJS = listOf(999, 900, 500, 100, 0)
    }
}

/**
 * Parses the compact text report captured by the privileged UserService from
 * `/proc/meminfo`, `dumpsys meminfo -c`, `dumpsys activity oom`, and
 * `dumpsys activity services`. Pure Kotlin so unit tests can cover it on the JVM.
 */
object SystemStatsParser {
    private val memInfoLine = Regex("""^(MemTotal|MemFree|MemAvailable|SwapTotal|SwapFree):\s+(\d+)\s+kB""")
    private val oomLevelLine = Regex("""^\s*(-?\d+):\s+(\S+)\s+\(\s*([\d,]+)K\)\s*$""")
    private val oomProcessHeader = Regex(
        """^\s*(?:PERS|Proc)\s+#\s*\d+:\s.*?\s(\d+):([^/\s]+)/([^\s]+)\s+\(([^)]*)\)"""
    )
    private val serviceHeader = Regex("""^\s*\*\s+(?:Restarting\s+)?ServiceRecord\{[^}]*\s+u\d+\s+([^/\s]+)/([^}\s]+)\}""")
    private val curOomAdj = Regex("""\bcur=(-?\d+)""")
    private val stateCur = Regex("""\bcur=(\S+)""")
    private val lastPssRegex = Regex("""\blastPss=([\d.]+)([KMG]?B)?""")
    private val lastSwapPssRegex = Regex("""\blastSwapPss=([\d.]+)([KMG]?B)?""")
    private val cachedRegex = Regex("""\bcached=(true|false)""")
    private val isForegroundRegex = Regex("""\bisForeground=(true|false)""")

    fun parse(raw: String?): SystemSnapshot? {
        if (raw.isNullOrBlank()) return null
        val sections = splitSections(raw)
        val memInfo = parseMemInfo(sections[SECTION_MEMINFO].orEmpty())
        val services = parseServices(sections[SECTION_SERVICES].orEmpty())
        val compact = parseCompactMem(sections[SECTION_MEM].orEmpty())
        val oom = parseOom(sections[SECTION_OOM].orEmpty())

        if (memInfo.totalKb <= 0L && compact.ramTotalKb <= 0L && compact.processes.isEmpty()) return null

        val totalKb = memInfo.totalKb.takeIf { it > 0L } ?: compact.ramTotalKb
        val availableKb = memInfo.availableKb.takeIf { it > 0L } ?: compact.ramFreeKb
        val usedKb = if (availableKb > 0L) (totalKb - availableKb).coerceAtLeast(0L) else compact.ramUsedKb
        val dumpsysFreeKb = compact.ramFreeKb.takeIf { it > 0L } ?: availableKb
        val swapTotalKb = memInfo.swapTotalKb.takeIf { it > 0L } ?: compact.zramTotalKb
        val swapFreeKb = when {
            memInfo.swapTotalKb > 0L -> memInfo.swapFreeKb.coerceIn(0L, swapTotalKb)
            compact.zramTotalKb > 0L -> compact.zramFreeKb.coerceIn(0L, swapTotalKb)
            else -> 0L
        }
        val ram = RamStats(
            totalKb = totalKb,
            usedKb = usedKb,
            availableKb = availableKb,
            memFreeKb = memInfo.memFreeKb,
            dumpsysFreeKb = dumpsysFreeKb,
            swapTotalKb = swapTotalKb,
            swapFreeKb = swapFreeKb,
            swapUsedKb = (swapTotalKb - swapFreeKb).coerceAtLeast(0L),
            zramPhysicalUsedKb = compact.zramPhysicalKb,
            zramTotalKb = compact.zramTotalKb,
            hasZram = compact.zramSeen && compact.zramTotalKb > 0L
        )

        val processes = buildProcesses(compact.processes, oom.processes)
        val apps = buildApps(processes, services)
        return SystemSnapshot(
            ram = ram,
            oomLevels = oom.levels,
            apps = apps,
            nativeProcessCount = compact.nativeProcessIds.size,
            nativePssKb = compact.nativeAggregatePssKb,
            totalServiceCount = services.size
        )
    }

    /** Friendly display name for an OOM adjustment name from dumpsys. */
    fun oomLevelLabel(oomLevel: OomLevel): String {
        val raw = oomLevel.name.removeSuffix("_ADJ")
        return when (raw) {
            "SYSTEM" -> "System"
            "PERSISTENT_PROC" -> "Persistent process"
            "PERSISTENT_SERVICE" -> "Persistent service"
            "FOREGROUND_APP" -> "Foreground app"
            "VISIBLE_APP" -> "Visible app"
            "PERCEPTIBLE_APP" -> "Perceptible app"
            "PERCEPTIBLE_MEDIUM_APP" -> "Perceptible medium app"
            "PERCEPTIBLE_LOW_APP" -> "Perceptible low app"
            "BACKUP_APP" -> "Backup app"
            "HEAVY_WEIGHT_APP" -> "Heavy weight app"
            "SERVICE" -> "Service"
            "HOME_APP" -> "Home app"
            "PREVIOUS_APP" -> "Previous app"
            "SERVICE_B" -> "Service B"
            "CACHED_APP_MIN" -> "Cached app min"
            "CACHED_APP_MAX" -> "Cached app max"
            else -> raw.lowercase()
                .split('_')
                .filter { it.isNotEmpty() }
                .mapIndexed { index, word ->
                    if (index == 0) word.replaceFirstChar { it.uppercase() } else word
                }
                .joinToString(" ")
        }
    }

    private fun splitSections(raw: String): Map<String, String> {
        val result = LinkedHashMap<String, StringBuilder>()
        var current: StringBuilder? = null
        for (line in raw.lineSequence()) {
            val marker = sectionMarker(line)
            if (marker != null) {
                current = result.getOrPut(marker) { StringBuilder() }
                current.append('\n')
                continue
            }
            current?.append(line)?.append('\n')
        }
        return result.mapValues { it.value.toString() }
    }

    private fun sectionMarker(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("__") || !trimmed.endsWith("__")) return null
        val name = trimmed.removeSurrounding("__").removePrefix("UF_")
        return name.takeIf { it in KNOWN_SECTIONS }
    }

    private fun parseMemInfo(text: String): MemInfoRaw {
        var total = 0L
        var free = 0L
        var available = 0L
        var swapTotal = 0L
        var swapFree = 0L
        for (line in text.lineSequence()) {
            val match = memInfoLine.matchEntire(line.trim()) ?: continue
            val value = match.groupValues[2].toLongOrNull() ?: continue
            when (match.groupValues[1]) {
                "MemTotal" -> total = value
                "MemFree" -> free = value
                "MemAvailable" -> available = value
                "SwapTotal" -> swapTotal = value
                "SwapFree" -> swapFree = value
            }
        }
        return MemInfoRaw(total, free, available, swapTotal, swapFree)
    }

    private fun parseCompactMem(text: String): CompactMem {
        // dumpsys meminfo -c prints two passes: RSS first, PSS second. Overwriting per pid keeps
        // the PSS pass, which is the standard per-app memory figure Android reports.
        val processes = LinkedHashMap<Int, ProcRaw>()
        val nativePids = HashSet<Int>()
        var nativeAggregatePss = 0L
        var ramTotal = 0L
        var ramFree = 0L
        var ramUsed = 0L
        var zramSeen = false
        var zramPhysical = 0L
        var zramTotal = 0L
        var zramFree = 0L

        for (line in text.lineSequence()) {
            val parts = line.trim().split(',')
            when (parts.firstOrNull()) {
                "oom" -> {
                    if (parts.size >= 3 && parts[1] == "native") {
                        parts[2].toLongOrNull()?.let { nativeAggregatePss = it }
                    }
                }
                "proc" -> {
                    if (parts.size < 5) continue
                    val category = parts[1]
                    val name = parts[2]
                    val pid = parts[3].toIntOrNull() ?: continue
                    val pssKb = parts[4].toLongOrNull() ?: continue
                    if (category == "native") {
                        nativePids += pid
                    } else {
                        processes[pid] = ProcRaw(pid = pid, name = name, category = category, pssKb = pssKb)
                    }
                }
                "ram" -> {
                    if (parts.size >= 4) {
                        ramTotal = parts[1].toLongOrNull() ?: ramTotal
                        ramFree = parts[2].toLongOrNull() ?: ramFree
                        ramUsed = parts[3].toLongOrNull() ?: ramUsed
                    }
                }
                "zram" -> {
                    if (parts.size >= 4) {
                        zramSeen = true
                        zramPhysical = parts[1].toLongOrNull() ?: 0L
                        zramTotal = parts[2].toLongOrNull() ?: 0L
                        zramFree = parts[3].toLongOrNull() ?: 0L
                    }
                }
            }
        }
        return CompactMem(
            ramTotalKb = ramTotal,
            ramFreeKb = ramFree,
            ramUsedKb = ramUsed,
            zramSeen = zramSeen,
            zramPhysicalKb = zramPhysical,
            zramTotalKb = zramTotal,
            zramFreeKb = zramFree,
            processes = processes,
            nativeProcessIds = nativePids,
            nativeAggregatePssKb = nativeAggregatePss
        )
    }

    private fun parseOom(text: String): OomRaw {
        val levels = ArrayList<OomLevel>()
        val processes = LinkedHashMap<Int, OomProcRaw>()
        var current: OomProcBuilder? = null

        fun flush() {
            val builder = current ?: return
            current = null
            val pid = builder.pid
            if (pid == null || builder.name.isNullOrBlank()) return
            processes[pid] = OomProcRaw(
                pid = pid,
                name = builder.name,
                oomAdj = builder.oomAdj,
                stateCode = builder.stateCode,
                swapPssKb = builder.swapPssKb,
                lastPssKb = builder.lastPssKb,
                cached = builder.cached
            )
        }

        for (line in text.lineSequence()) {
            val levelMatch = oomLevelLine.matchEntire(line)
            if (levelMatch != null) {
                val adj = levelMatch.groupValues[1].toIntOrNull() ?: continue
                val name = levelMatch.groupValues[2]
                val threshold = levelMatch.groupValues[3].replace(",", "").toLongOrNull() ?: continue
                levels += OomLevel(adj = adj, name = name, thresholdKb = threshold)
                continue
            }
            val header = oomProcessHeader.find(line)
            if (header != null) {
                flush()
                current = OomProcBuilder(
                    pid = header.groupValues[1].toIntOrNull(),
                    name = header.groupValues[2]
                )
                continue
            }
            val builder = current ?: continue
            val trimmed = line.trim()
            when {
                trimmed.startsWith("oom:") -> {
                    builder.oomAdj = curOomAdj.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
                }
                trimmed.startsWith("state:") -> {
                    builder.stateCode = stateCur.find(trimmed)?.groupValues?.get(1)
                    builder.lastPssKb = parseMemoryValue(lastPssRegex.find(trimmed))
                    builder.swapPssKb = parseMemoryValue(lastSwapPssRegex.find(trimmed))
                }
                trimmed.startsWith("cached=") -> {
                    builder.cached = cachedRegex.find(trimmed)?.groupValues?.get(1) == "true"
                }
            }
        }
        flush()
        return OomRaw(levels = levels, processes = processes)
    }

    private fun parseServices(text: String): List<RunningService> {
        // Keyed by package/class: dumpsys lists a restarting service again under
        // "Restarting ServiceRecord", and the same component must not be counted twice.
        val services = LinkedHashMap<String, RunningService>()
        var packageName: String? = null
        var rawClassName: String? = null
        var processName: String? = null
        var isForeground = false

        fun flush() {
            val pkg = packageName
            val rawClass = rawClassName
            if (!pkg.isNullOrBlank() && !rawClass.isNullOrBlank()) {
                val fullClass = if (rawClass.startsWith(".")) pkg + rawClass else rawClass
                val simple = fullClass.substringAfterLast('.').ifBlank { fullClass }
                val key = "$pkg/$fullClass"
                val service = RunningService(
                    packageName = pkg,
                    className = fullClass,
                    simpleName = simple,
                    processName = processName,
                    isForeground = isForeground
                )
                val existing = services[key]
                when {
                    existing == null -> services[key] = service
                    service.isForeground && !existing.isForeground ->
                        services[key] = existing.copy(isForeground = true)
                }
            }
            packageName = null
            rawClassName = null
            processName = null
            isForeground = false
        }

        for (line in text.lineSequence()) {
            val header = serviceHeader.find(line)
            if (header != null) {
                flush()
                packageName = header.groupValues[1]
                rawClassName = header.groupValues[2]
                continue
            }
            if (packageName == null) continue
            val trimmed = line.trim()
            when {
                trimmed.startsWith("packageName=") -> {
                    trimmed.substringAfter('=').trim().takeIf { it.isNotEmpty() }?.let { packageName = it }
                }
                trimmed.startsWith("processName=") -> {
                    processName = trimmed.substringAfter('=').trim().takeIf { it.isNotEmpty() }
                }
                "isForeground=" in trimmed -> {
                    isForegroundRegex.find(trimmed)?.groupValues?.get(1)?.let { isForeground = it == "true" }
                }
            }
        }
        flush()
        return services.values.toList()
    }

    private fun buildProcesses(
        memInfoProcesses: Map<Int, ProcRaw>,
        oomProcesses: Map<Int, OomProcRaw>
    ): List<RunningProcess> {
        val result = ArrayList<RunningProcess>(memInfoProcesses.size + oomProcesses.size)
        val seen = HashSet<Int>()
        for (raw in memInfoProcesses.values) {
            val oom = oomProcesses[raw.pid]
            result += toRunningProcess(
                pid = raw.pid,
                name = oom?.name ?: raw.name,
                category = raw.category,
                pssKb = raw.pssKb,
                oom = oom
            )
            seen += raw.pid
        }
        for (oom in oomProcesses.values) {
            if (oom.pid in seen) continue
            result += toRunningProcess(
                pid = oom.pid,
                name = oom.name,
                category = null,
                pssKb = oom.lastPssKb,
                oom = oom
            )
        }
        return result
    }

    private fun toRunningProcess(
        pid: Int,
        name: String,
        category: String?,
        pssKb: Long,
        oom: OomProcRaw?
    ): RunningProcess {
        val oomAdj = oom?.oomAdj
        val stateCode = oom?.stateCode
        val cached = oom?.cached == true ||
            stateCode == "CEM" ||
            category == "cached" ||
            (oomAdj != null && oomAdj >= CACHED_APP_MIN_ADJ)
        return RunningProcess(
            pid = pid,
            name = name,
            packageName = name.substringBefore(':').ifBlank { name },
            pssKb = pssKb,
            swapPssKb = oom?.swapPssKb ?: 0L,
            oomAdj = oomAdj,
            stateCode = stateCode,
            category = category,
            cached = cached,
            importance = importanceFor(oomAdj, cached, stateCode, category)
        )
    }

    private fun importanceFor(
        oomAdj: Int?,
        cached: Boolean,
        stateCode: String?,
        category: String?
    ): ProcessImportance {
        if (cached) return ProcessImportance.CACHED
        if (oomAdj != null) {
            return when {
                oomAdj < 0 -> ProcessImportance.SYSTEM
                oomAdj <= 0 -> ProcessImportance.FOREGROUND
                oomAdj <= 100 -> ProcessImportance.VISIBLE
                oomAdj <= 250 -> ProcessImportance.PERCEPTIBLE
                oomAdj <= 800 -> if (oomAdj == 700) ProcessImportance.PREVIOUS else ProcessImportance.SERVICE
                else -> ProcessImportance.CACHED
            }
        }
        return when {
            stateCode == "PER" || category == "pers" || category == "sys" -> ProcessImportance.SYSTEM
            stateCode == "TOP" || stateCode == "FGS" || stateCode == "BTOP" || category == "fore" ->
                ProcessImportance.FOREGROUND
            stateCode == "VIS" || category == "vis" -> ProcessImportance.VISIBLE
            stateCode == "IMPF" || stateCode == "IMPB" || category == "percept" -> ProcessImportance.PERCEPTIBLE
            category == "prev" -> ProcessImportance.PREVIOUS
            category == "cached" -> ProcessImportance.CACHED
            else -> ProcessImportance.SERVICE
        }
    }

    private fun buildApps(
        processes: List<RunningProcess>,
        services: List<RunningService>
    ): List<RunningApp> {
        val processesByPackage = LinkedHashMap<String, MutableList<RunningProcess>>()
        for (process in processes) {
            processesByPackage.getOrPut(process.packageName) { ArrayList() } += process
        }
        val servicesByPackage = LinkedHashMap<String, MutableList<RunningService>>()
        for (service in services) {
            val processPackage = service.processName?.substringBefore(':')?.takeIf { it.isNotBlank() }
            val key = when {
                processPackage != null && processPackage in processesByPackage -> processPackage
                service.packageName in processesByPackage -> service.packageName
                else -> processPackage ?: service.packageName
            }
            servicesByPackage.getOrPut(key) { ArrayList() } += service
        }
        val packages = LinkedHashSet<String>()
        packages += processesByPackage.keys
        packages += servicesByPackage.keys
        return packages.map { pkg ->
            val appProcesses = processesByPackage[pkg].orEmpty().sortedByDescending { it.pssKb }
            val appServices = servicesByPackage[pkg].orEmpty().sortedWith(
                compareByDescending<RunningService> { it.isForeground }.thenBy { it.simpleName }
            )
            RunningApp(
                packageName = pkg,
                processes = appProcesses,
                services = appServices,
                totalPssKb = appProcesses.sumOf { it.pssKb },
                totalSwapPssKb = appProcesses.sumOf { it.swapPssKb },
                importance = appProcesses.minByOrNull { it.importance.sortOrder }?.importance
                    ?: if (appServices.isNotEmpty()) ProcessImportance.SERVICE else ProcessImportance.CACHED
            )
        }.sortedWith(compareByDescending<RunningApp> { it.totalPssKb }.thenBy { it.packageName })
    }

    private fun parseMemoryValue(match: MatchResult?): Long {
        if (match == null) return 0L
        val number = match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: return 0L
        val unit = match.groupValues.getOrNull(2).orEmpty().uppercase()
        val multiplier = when (unit) {
            "GB" -> 1024.0 * 1024.0
            "MB" -> 1024.0
            "KB" -> 1.0
            "B" -> 1.0 / 1024.0
            else -> if (number == 0.0) 0.0 else 1024.0
        }
        return (number * multiplier).roundToLong()
    }

    private data class MemInfoRaw(
        val totalKb: Long,
        val memFreeKb: Long,
        val availableKb: Long,
        val swapTotalKb: Long,
        val swapFreeKb: Long
    )

    private data class ProcRaw(
        val pid: Int,
        val name: String,
        val category: String,
        val pssKb: Long
    )

    private data class CompactMem(
        val ramTotalKb: Long,
        val ramFreeKb: Long,
        val ramUsedKb: Long,
        val zramSeen: Boolean,
        val zramPhysicalKb: Long,
        val zramTotalKb: Long,
        val zramFreeKb: Long,
        val processes: Map<Int, ProcRaw>,
        val nativeProcessIds: Set<Int>,
        val nativeAggregatePssKb: Long
    )

    private data class OomRaw(
        val levels: List<OomLevel>,
        val processes: Map<Int, OomProcRaw>
    )

    private data class OomProcRaw(
        val pid: Int,
        val name: String,
        val oomAdj: Int?,
        val stateCode: String?,
        val swapPssKb: Long,
        val lastPssKb: Long,
        val cached: Boolean
    )

    private class OomProcBuilder(val pid: Int?, val name: String?) {
        var oomAdj: Int? = null
        var stateCode: String? = null
        var swapPssKb: Long = 0L
        var lastPssKb: Long = 0L
        var cached: Boolean = false
    }

    private const val CACHED_APP_MIN_ADJ = 900
    private const val SECTION_MEMINFO = "MEMINFO"
    private const val SECTION_SERVICES = "SERVICES"
    private const val SECTION_MEM = "MEM"
    private const val SECTION_OOM = "OOM"
    private val KNOWN_SECTIONS = setOf(SECTION_MEMINFO, SECTION_SERVICES, SECTION_MEM, SECTION_OOM)
}
