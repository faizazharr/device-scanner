import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Android 14+ official battery health (BatteryManager properties), read over ADB without an app:
 * `service call batteryproperties 1 i32 <id>` returns [exception][status][present][long lo][long hi].
 * status 0 = supported; anything else means the phone's battery HAL does not provide it.
 */
data class BatteryOfficial(
    val manufactured: LocalDate?,
    val firstUsed: LocalDate?,
    val stateOfHealth: Int?,
    /** 1 = original, 2 = replaced, per BatteryManager.BATTERY_PART_STATUS_*; null when unsupported. */
    val partStatus: Int?,
    val cycleCount: Int?,
) {
    val anyAvailable get() = listOf(manufactured, firstUsed, stateOfHealth, partStatus, cycleCount).any { it != null }
}

object BatteryProps {
    const val MANUFACTURING_DATE = 7
    const val FIRST_USAGE_DATE = 8
    const val STATE_OF_HEALTH = 10
    const val PART_STATUS = 12

    /** One shell command that queries every id we use, separated by "id=N" markers. */
    val probe = "for i in $MANUFACTURING_DATE $FIRST_USAGE_DATE $STATE_OF_HEALTH $PART_STATUS; do echo id=\$i; service call batteryproperties 1 i32 \$i; done"

    /** "id=N" blocks -> supported values. */
    fun parse(out: String): Map<Int, Long> = out.split("id=").drop(1).mapNotNull { block ->
        val id = block.substringBefore('\n').trim().toIntOrNull() ?: return@mapNotNull null
        val words = Regex("(?<![x0-9a-f])[0-9a-f]{8}(?![0-9a-f:])").findAll(block.substringAfter('\n')).map { it.value.toLong(16) }.toList()
        if (words.size < 5 || words[0] != 0L || words[1] != 0L) return@mapNotNull null
        id to (words[3] or (words[4] shl 32))
    }.toMap()

    private fun epochDate(seconds: Long?) = seconds?.takeIf { it > 946_684_800 } // after 2000-01-01, else not a real date
        ?.let { Instant.ofEpochSecond(it).atOffset(ZoneOffset.UTC).toLocalDate() }

    fun from(r: ScanResult): BatteryOfficial {
        val v = parse(r.raw["battprops"].orEmpty())
        val cycles = (r.battery["cycle count"] ?: r.battery["Cycle count"] ?: r.battery["battery cycle"])?.toIntOrNull()
            ?: TradeIn.parse(r.raw["tradein"].orEmpty())?.cycleCount
        return BatteryOfficial(
            manufactured = epochDate(v[MANUFACTURING_DATE]),
            firstUsed = epochDate(v[FIRST_USAGE_DATE]),
            stateOfHealth = v[STATE_OF_HEALTH]?.toInt()?.takeIf { it in 1..100 },
            partStatus = v[PART_STATUS]?.toInt()?.takeIf { it == 1 || it == 2 },
            cycleCount = cycles,
        )
    }
}

/** Android 16 Trade-in Mode (`tradeinmode getstatus`): JSON with battery, storage and lock data. */
data class TradeInStatus(val cycleCount: Int?, val storageLifeRemaining: Int?, val frpLocked: Boolean?, val raw: String)

object TradeIn {
    const val NOT_AVAILABLE = "NOT_AVAILABLE"
    val probe = "command -v tradeinmode >/dev/null 2>&1 && tradeinmode getstatus || echo $NOT_AVAILABLE"

    private fun int(json: String, key: String) = Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()

    /** Field names follow the AOSP docs; untested on Samsung, so every field is optional. */
    fun parse(out: String): TradeInStatus? {
        val json = out.trim()
        if (json.isEmpty() || json == NOT_AVAILABLE || !json.startsWith("{")) return null
        return TradeInStatus(
            cycleCount = int(json, "cycle_count"),
            storageLifeRemaining = int(json, "useful_lifetime_remaining"),
            frpLocked = Regex("\"factory_reset_protection\"\\s*:\\s*(true|false)").find(json)?.groupValues?.get(1)?.toBooleanStrictOrNull(),
            raw = json,
        )
    }
}
