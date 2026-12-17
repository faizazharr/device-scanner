/** Whether an official model has a feature. MARKET = depends on the country version (e.g. NFC on some Galaxy A). */
enum class Has { YES, NO, MARKET }

/** Official spec sheet of one model, keyed by model code prefix (SM-S928 matches SM-S928B, SM-S928U, ...). */
data class ModelSpec(
    val name: String,
    val features: Map<String, Has>,
    val batteryMah: Int,
    val mainCameraMp: Int,
    val rearCameras: Int,
    val refreshHz: Int,
)

/** How a feature compares with the official spec. */
enum class FeatureState {
    ADA,
    TIDAK_DISEDIAKAN,
    HILANG,
    TIDAK_TERDETEKSI;

    val label: String get() = when (this) {
        ADA -> t("Present", "Ada")
        TIDAK_DISEDIAKAN -> t("Not available on this model", "Tidak tersedia di model ini")
        HILANG -> t("Expected, not detected", "Seharusnya ada, tidak terdeteksi")
        TIDAK_TERDETEKSI -> t("Not detected", "Tidak terdeteksi")
    }
}

data class FeatureCheck(val label: String, val state: FeatureState, val note: String = "")

object ModelSpecs {
    // Feature keys: pm feature names, plus "ois" (optical stabilizer on the main camera, from the camera dump).
    const val SPEN = "com.sec.feature.spen_usp"
    const val NFC = "android.hardware.nfc"
    const val UWB = "android.hardware.uwb"
    const val BAROMETER = "android.hardware.sensor.barometer"
    const val FINGERPRINT = "android.hardware.fingerprint"
    const val OIS = "ois"

    val labels: Map<String, String> get() = linkedMapOf(
        SPEN to "S Pen",
        NFC to "NFC",
        UWB to "UWB (Ultra Wideband)",
        BAROMETER to t("Barometer", "Barometer"),
        FINGERPRINT to t("Fingerprint", "Sidik jari"),
        OIS to t("Camera stabilization (OIS)", "Stabilizer kamera (OIS)"),
    )

    private fun f(spen: Has, nfc: Has, uwb: Has, baro: Has) = mapOf(SPEN to spen, NFC to nfc, UWB to uwb, BAROMETER to baro, FINGERPRINT to Has.YES, OIS to Has.YES)

    /** Official Samsung spec sheets. Add a model by adding one line. */
    val db = linkedMapOf(
        "SM-A528" to ModelSpec("Galaxy A52s 5G", f(Has.NO, Has.MARKET, Has.NO, Has.NO), 4500, 64, 4, 120),
        "SM-S908" to ModelSpec("Galaxy S22 Ultra", f(Has.YES, Has.YES, Has.YES, Has.YES), 5000, 108, 4, 120),
        "SM-S918" to ModelSpec("Galaxy S23 Ultra", f(Has.YES, Has.YES, Has.YES, Has.YES), 5000, 200, 4, 120),
        "SM-S921" to ModelSpec("Galaxy S24", f(Has.NO, Has.YES, Has.NO, Has.YES), 4000, 50, 3, 120),
        "SM-S926" to ModelSpec("Galaxy S24+", f(Has.NO, Has.YES, Has.YES, Has.YES), 4900, 50, 3, 120),
        "SM-S928" to ModelSpec("Galaxy S24 Ultra", f(Has.YES, Has.YES, Has.YES, Has.YES), 5000, 200, 4, 120),
        "SM-S938" to ModelSpec("Galaxy S25 Ultra", f(Has.YES, Has.YES, Has.YES, Has.YES), 5000, 200, 4, 120),
    )

    /** Keys whose detection is not yet confirmed on real hardware. */
    private val unverified = setOf(SPEN)

    fun find(model: String?): ModelSpec? = model?.let { m -> db.entries.firstOrNull { m.startsWith(it.key) }?.value }

    /**
     * Compares detected features with the official spec. Without a spec we never guess:
     * absent features are "not detected", not "missing".
     */
    fun compare(spec: ModelSpec?, present: Set<String>, checkable: Set<String> = labels.keys): List<FeatureCheck> = labels.map { (key, label) ->
        val has = key in present
        if (key !in checkable) return@map FeatureCheck(label, FeatureState.TIDAK_TERDETEKSI, t("Data could not be read during scan. Scan again.", "Data tidak terbaca saat scan. Scan ulang."))
        when (spec?.features?.get(key)) {
            null -> FeatureCheck(label, if (has) FeatureState.ADA else FeatureState.TIDAK_TERDETEKSI, if (has) "" else t("Official specs for this model are not in the database yet.", "Spesifikasi resmi model ini belum ada di basis data."))
            Has.YES -> when {
                has -> FeatureCheck(label, FeatureState.ADA)
                // Samsung's S Pen flag name is not verified on a real Ultra yet: never call it missing from its absence.
                key in unverified -> FeatureCheck(label, FeatureState.TIDAK_TERDETEKSI, t("This model has $label, but it cannot be checked automatically yet. Check manually: pull the pen out and try writing.", "Model ini punya $label, tapi belum bisa dicek otomatis. Cek manual: cabut pen dari bodi dan coba menulis."))
                else -> FeatureCheck(label, FeatureState.HILANG, t("This model should have $label. It may be damaged, disabled, or replaced.", "Model ini seharusnya punya $label. Bisa rusak, dimatikan, atau komponennya diganti."))
            }
            Has.NO -> if (has) FeatureCheck(label, FeatureState.ADA) else FeatureCheck(label, FeatureState.TIDAK_DISEDIAKAN, t("Not included by Samsung on this model. Normal.", "Memang tidak disediakan Samsung di model ini. Normal."))
            Has.MARKET -> if (has) FeatureCheck(label, FeatureState.ADA) else FeatureCheck(label, FeatureState.TIDAK_DISEDIAKAN, t("Not included in this region's variant. Normal.", "Tidak disediakan di versi negara ini. Normal."))
        }
    }

    /** Detected feature keys for [compare]: pm features plus OIS on the first back camera. */
    fun present(r: ScanResult): Set<String> {
        val pm = r.raw["features"].orEmpty().lines().map { it.removePrefix("feature:").substringBefore("=").trim() }.toSet()
        val ois = DeviceInfo.cameras(r.raw["camera"].orEmpty()).firstOrNull { !it.isFront }?.ois == true
        // Air Command ships only on S Pen phones; a second signal next to the feature flag.
        val spen = "package:com.samsung.android.service.aircommand" in r.raw["packages"].orEmpty()
        return pm + listOfNotNull(OIS.takeIf { ois }, SPEN.takeIf { spen })
    }

    /** Keys whose data was actually read; anything else must not be judged as missing. */
    fun checkable(r: ScanResult): Set<String> {
        val pmRead = r.raw["features"].orEmpty().isNotBlank()
        val camRead = DeviceInfo.cameras(r.raw["camera"].orEmpty()).isNotEmpty()
        return labels.keys.filter { if (it == OIS) camRead else pmRead }.toSet()
    }

    fun checks(r: ScanResult) = compare(find(r.props["ro.product.model"]), present(r), checkable(r))
}
