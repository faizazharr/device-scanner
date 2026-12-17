import java.io.File
import java.time.LocalDateTime

/** One past scan of a phone, kept on this Mac to spot changes (e.g. a battery that is suddenly "new"). */
data class PastScan(val at: LocalDateTime, val batteryDate: String, val batteryHealth: String, val verdict: String)

object ScanHistory {
    var dir = File(System.getProperty("user.home"), "Library/Application Support/Device Scanner/history")

    private fun file(serial: String) = File(dir, serial.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".tsv")

    fun load(serial: String): List<PastScan> = file(serial).takeIf { it.exists() }?.readLines()?.mapNotNull { l ->
        l.split('\t').takeIf { it.size == 4 }?.let { runCatching { PastScan(LocalDateTime.parse(it[0]), it[1], it[2], it[3]) }.getOrNull() }
    } ?: emptyList()

    /** Returns earlier scans (oldest first), then records this one. Failures to write never break the report. */
    fun previousThenRecord(serial: String, now: PastScan): List<PastScan> {
        if (serial.isBlank() || serial == "-") return emptyList()
        val before = load(serial)
        runCatching {
            dir.mkdirs()
            file(serial).appendText(listOf(now.at, now.batteryDate, now.batteryHealth, now.verdict).joinToString("\t") { it.toString().replace('\t', ' ') } + "\n")
        }
        return before
    }

    /** Records a finished scan and returns earlier scans plus what changed. */
    fun recordScan(r: ScanResult): Pair<List<PastScan>, List<String>> {
        val s = ScreeningReport.build(r)
        val now = PastScan(s.scannedAt.withNano(0), Components.batteryDate(r)?.toString() ?: "-",
            (r.battery["mSavedBatteryAsoc"] ?: BatteryProps.from(r).stateOfHealth?.toString()) ?: "-", s.verdict)
        val before = previousThenRecord(s.serial, now)
        return before to changes(before, now)
    }

    /** Plain-language changes since the most recent earlier scan. */
    fun changes(before: List<PastScan>, now: PastScan): List<String> {
        val last = before.lastOrNull() ?: return emptyList()
        return buildList {
            if (last.batteryDate != "-" && now.batteryDate != "-" && last.batteryDate != now.batteryDate)
                add(t("Battery date changed from ${last.batteryDate} to ${now.batteryDate}: the battery was replaced since the last scan.", "Tanggal baterai berubah dari ${last.batteryDate} menjadi ${now.batteryDate}: baterai sudah diganti sejak scan terakhir."))
            val h0 = last.batteryHealth.toIntOrNull(); val h1 = now.batteryHealth.toIntOrNull()
            if (h0 != null && h1 != null && h1 > h0 + 5)
                add(t("Battery health rose from $h0% to $h1%. Usually means the battery was replaced.", "Kesehatan baterai naik dari $h0% ke $h1%. Biasanya berarti baterai diganti."))
            if (last.verdict != now.verdict)
                add(t("Verdict changed from \"${last.verdict}\" to \"${now.verdict}\".", "Hasil berubah dari \"${last.verdict}\" menjadi \"${now.verdict}\"."))
        }
    }
}
