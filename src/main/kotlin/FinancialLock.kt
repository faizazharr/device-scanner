/**
 * "Kunci & finansial": checks for device-financing locks (Samsung Knox Guard, Samsung Finance+,
 * Android Financed Device Lock, PayJoy, Trustonic Telecoms, NuovoPay), enterprise MDM/DPC,
 * system restrictions, common bypass signs (disabled/uninstalled KG/KME agents, custom Private DNS,
 * VPN/proxy, offline scan, tripped integrity), FRP accounts, retail demo units, and SIM lock.
 *
 * Every check is read-only over plain ADB without root. Server-side enrollment databases
 * (Samsung KME, Google Zero-Touch, leasing backends) cannot be queried without a factory reset
 * and live internet connection, so an OK result is intentionally capped below PASTI.
 */
object FinancialLock {
    private data class LockItem(val check: Check, val core: Boolean = true, val financial: Boolean = true)

    private val pkgRegex = Regex("""^[a-zA-Z]\w*(\.[a-zA-Z0-9_]+)+$""")

    /** Core Samsung Knox Guard / KME packages. Disabling or uninstalling these is a classic KG bypass sign. */
    private val criticalSamsungGuardPkgs = linkedMapOf(
        "com.samsung.android.kgclient" to "Knox Guard Client",
        "com.sec.enterprise.knox.cloudmdm.smdms" to "Knox Mobile Enrollment (KME)",
    )

    /** Secondary Samsung Knox/OTA packages often frozen during KG bypasses. */
    private val secondarySamsungGuardPkgs = linkedMapOf(
        "com.samsung.klmsagent" to "Knox License Agent",
        "com.samsung.android.knox.kpecore" to "Knox Policy Engine",
        "com.samsung.android.mdm" to "Samsung MDM",
        "com.wssyncmldm" to "Samsung Software Update",
        "com.sec.android.soagent" to "Samsung OTA Agent",
    )

    /**
     * System-stub device lock apps that AOSP/GMS commonly preinstalls in a DISABLED state on clean devices.
     * Only flagged when enabled so clean Android 14+ phones do not false-positive.
     */
    private val enabledOnlyLockApps: Map<String, String> get() = linkedMapOf(
        "com.google.android.devicelockcontroller" to t("Google Device Lock Controller (Android finance lock)", "Google Device Lock Controller (kunci kredit Android)"),
        "com.android.devicelockcontroller" to t("Android Device Lock Controller (Android finance lock)", "Android Device Lock Controller (kunci kredit Android)"),
        "com.google.android.apps.work.clouddpc" to "Android Device Policy (MDM / Zero-Touch)",
    )

    /** Dedicated financing / EMI / PAYG lock apps (exact package names). */
    private val financeLockApps: Map<String, String> get() = linkedMapOf(
        "com.samsung.android.samsungsure" to "Samsung Finance+",
        "com.samsung.android.sure.merchant" to "Samsung Finance+ Merchant",
        "com.promobitech.nuovo" to t("NuovoPay (finance lock / DFRM)", "NuovoPay (kunci kredit / DFRM)"),
    )

    /** Dedicated financing lock package prefixes (excludes TEE modules like com.trustonic.tuiservice). */
    private val financeLockPrefixes: List<Pair<String, String>> get() = listOf(
        "com.payjoy." to t("PayJoy (finance lock)", "PayJoy (kunci kredit)"),
        "com.trustonic.telecoms." to t("Trustonic Telecoms (finance lock)", "Trustonic Telecoms (kunci kredit)"),
    )

    /** Enterprise MDM agents (flagged when enabled; verify whether the phone is still company-owned). */
    private val mdmApps = linkedMapOf(
        "com.airwatch.androidagent" to "Workspace ONE / AirWatch (MDM)",
        "com.microsoft.windowsintune.companyportal" to "Microsoft Intune Company Portal (MDM)",
        "net.soti.mobicontrol" to "SOTI MobiControl (MDM)",
        "com.hexnode.mdm" to "Hexnode MDM",
        "com.gears42.suremdm" to "42Gears SureMDM",
        "com.promobitech.mobilock" to "Scalefusion / MobiLock (MDM)",
        "com.manageengine.mdm.android" to "ManageEngine MDM",
    )

    private val mdmPrefixes = listOf(
        "net.soti.mobicontrol." to "SOTI MobiControl (MDM)",
        "com.hexnode." to "Hexnode MDM",
    )

    /** Tools commonly used to freeze/disable Knox Guard or MDM packages. */
    private val bypassTools: Map<String, String> get() = linkedMapOf(
        "com.rrivenllc.shieldx" to t("Alliance Shield X (often used to disable Knox/MDM)", "Alliance Shield X (sering dipakai untuk disable Knox/MDM)"),
        "com.ospolice.packagedisablerpro" to "Package Disabler Pro",
        "com.kunkunsoft.rootpkgdisabler" to "Package Disabler",
    )

    /** Normal system device admins on clean Android/Samsung devices; kgclient is verified separately. */
    private val benignAdmins = setOf(
        "com.google.android.gms",
        "com.samsung.android.fmm",
        "com.samsung.android.kgclient",
        "com.samsung.android.knox.containercore",
        "com.samsung.knox.securefolder",
    )

    private val benignProfileOwners = setOf(
        "com.samsung.knox.securefolder",
        "com.samsung.android.knox.containercore",
    )

    /** User restrictions that strongly indicate an active financing lock or strict MDM control. */
    private val severeUserRestrictions: Map<String, String> get() = linkedMapOf(
        "no_factory_reset" to t("factory reset blocked", "reset pabrik diblokir"),
        "no_safe_boot" to t("safe mode blocked", "safe mode diblokir"),
        "no_config_date_time" to t("date/time change locked", "ubah tanggal/waktu dikunci"),
    )

    private val warnUserRestrictions: Map<String, String> get() = linkedMapOf(
        "no_uninstall_apps" to t("uninstalling apps blocked", "hapus aplikasi diblokir"),
        "no_install_apps" to t("installing apps blocked", "pasang aplikasi diblokir"),
        "no_modify_accounts" to t("modifying accounts blocked", "ubah akun diblokir"),
        "no_add_user" to t("adding users blocked", "tambah pengguna diblokir"),
        "no_remove_user" to t("removing users blocked", "hapus pengguna diblokir"),
        "no_network_reset" to t("network reset blocked", "reset jaringan diblokir"),
        "no_debugging_features" to t("debugging blocked", "debugging diblokir"),
        "no_usb_file_transfer" to t("USB file transfer blocked", "transfer file USB diblokir"),
        "no_mount_physical_media" to t("external media blocked", "media eksternal diblokir"),
        "no_config_tethering" to t("tethering/hotspot blocked", "tethering/hotspot diblokir"),
    )

    /** True when the lock component contains a warning or problem beyond routine FRP account logout. */
    fun hasFinancialRisk(lock: Component): Boolean = lock.checks.any { c ->
        (c.severity == Severity.BAD || c.severity == Severity.WARN) &&
            c.id != "frp" && c.id != "frp_tradein" &&
            !c.name.startsWith("Akun pemilik") &&
            !c.name.startsWith("Owner accounts") &&
            !c.name.contains("FRP")
    }

    fun isSamsung(r: ScanResult): Boolean {
        val mfr = r.props["ro.product.manufacturer"].orEmpty().lowercase()
        val brand = r.props["ro.product.brand"].orEmpty().lowercase()
        return "samsung" in mfr || "samsung" in brand ||
            r.props.containsKey("knox.kg.state") ||
            r.props.containsKey("ro.config.knox") ||
            r.raw["knoxguard"].orEmpty().isNotBlank() ||
            r.raw["knox_restrict"].orEmpty().isNotBlank()
    }

    fun parsePackages(out: String): Set<String> = out.lineSequence()
        .map { it.trim().removePrefix("package:").substringBefore('=').trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    fun parseKeyValues(out: String): Map<String, String> = buildMap {
        out.lineSequence().forEach { line ->
            val t = line.trim()
            val eq = t.indexOf('=')
            if (eq > 0) put(t.substring(0, eq).trim(), t.substring(eq + 1).trim())
        }
    }

    fun parseRoleHolders(out: String): Map<String, List<String>> = buildMap {
        out.lineSequence().forEach { line ->
            val t = line.trim()
            val eq = t.indexOf('=')
            if (eq > 0) {
                val role = t.substring(0, eq).trim()
                val pkgs = t.substring(eq + 1).split(',', ' ', '\t')
                    .map { it.trim() }
                    .filter { pkgRegex.matches(it) }
                    .distinct()
                put(role, pkgs)
            }
        }
    }

    data class KgEvent(val timestamp: String, val state: String, val online: Boolean?)

    fun parseKnoxGuardLog(out: String): List<KgEvent> {
        val re = Regex("""^(?:(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})\s*:\s*)?.*?\bkgState\s*:\s*([A-Za-z0-9_]+)(?:.*?\bisNetworkConnected\s*:\s*(true|false))?""", RegexOption.IGNORE_CASE)
        return out.lineSequence().mapNotNull { line ->
            re.find(line.trim())?.let { m ->
                KgEvent(
                    timestamp = m.groupValues[1],
                    state = m.groupValues[2],
                    online = m.groupValues[3].lowercase().toBooleanStrictOrNull(),
                )
            }
        }.toList()
    }

    data class PolicyInfo(
        val readable: Boolean,
        val deviceOwner: String?,
        val deviceOwnerType: Int?,
        val profileOwners: List<Pair<Int, String>>,
        val orgOwnedManagedProfile: Boolean,
        val admins: List<Pair<Int, String>>,
        val deviceManaged: Boolean,
        val hasAnyProfileOwnerFlag: Boolean,
        val userRestrictions: Set<String>,
        val userReadable: Boolean,
    )

    fun parseUserRestrictions(usersOut: String): Set<String> {
        val out = linkedSetOf<String>()
        var inUser0 = false
        var inDeviceProps = false
        var captureIndent: Int? = null
        val tokenRe = Regex("""^[a-z0-9_]+$""")
        for (rawLine in usersOut.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            val indent = line.indexOfFirst { it != ' ' }
            if (indent < 0) continue
            val trimmed = line.substring(indent).trim()
            val ci = captureIndent
            if (ci != null) {
                if (indent > ci) {
                    if (trimmed != "none" && trimmed != "null" && tokenRe.matches(trimmed)) out += trimmed
                    continue
                }
                captureIndent = null
            }
            when {
                trimmed.startsWith("User types") -> break
                trimmed.startsWith("UserInfo{") -> {
                    inUser0 = trimmed.startsWith("UserInfo{0:")
                    inDeviceProps = false
                }
                trimmed == "Device properties:" -> {
                    inUser0 = false
                    inDeviceProps = true
                }
                trimmed == "Guest restrictions:" -> captureIndent = null
                inUser0 && (trimmed == "Restrictions:" || trimmed == "Device policy restrictions:" || trimmed == "Effective restrictions:") ->
                    captureIndent = indent
                inDeviceProps && trimmed == "Device policy global restrictions:" ->
                    captureIndent = indent
            }
        }
        return out
    }

    fun parseAdmins(dp: String): List<Pair<Int, String>> {
        val header = Regex("""Enabled Device Admins \(User (\d+)[^)]*\):""")
        val matches = header.findAll(dp).toList()
        val out = mutableListOf<Pair<Int, String>>()
        for (i in matches.indices) {
            val m = matches[i]
            val userId = m.groupValues[1].toIntOrNull() ?: continue
            val start = m.range.last + 1
            val nextHeader = matches.getOrNull(i + 1)?.range?.first ?: dp.length
            val chunk = dp.substring(start, nextHeader)
            val end = Regex("""\n {0,2}\S|\n    mPasswordOwner=""").find(chunk)?.range?.first ?: chunk.length
            val section = chunk.substring(0, end)
            Regex("""^\s+([\w.]+)/[\w.$]+:\s*$""", RegexOption.MULTILINE).findAll(section).forEach { am ->
                out += userId to am.groupValues[1]
            }
        }
        return out.distinct()
    }

    fun parsePolicy(dp: String, ownersOut: String, usersOut: String): PolicyInfo {
        val dpReadable = dp.contains("Device Policy Manager") ||
            dp.contains("Enabled Device Admins") ||
            dp.contains("Device Owner:") ||
            dp.contains("Device Owner Type:") ||
            dp.contains("Device provisioned:")
        val ownerFromDp = Regex("""Device Owner:\s*\n(?:\s*[^\n]*\n){0,2}?\s*admin=ComponentInfo\{([^/}]+)""").find(dp)?.groupValues?.get(1)
            ?: Regex("""Device Owner:\s*\n\s*package=([\w.]+)""").find(dp)?.groupValues?.get(1)
        val ownerFromCmd = Regex("""Device Owner:\s*\n(?:\s*[^\n]*\n){0,2}?\s*admin=ComponentInfo\{([^/}]+)""").find(ownersOut)?.groupValues?.get(1)
            ?: ownersOut.lineSequence().map { it.trim() }
                .firstOrNull { line ->
                    line.isNotEmpty() && !line.equals("no owners", ignoreCase = true) &&
                        !line.startsWith("Error", ignoreCase = true) && !line.startsWith("Exception", ignoreCase = true) &&
                        ("Device Owner" in line && "ComponentInfo{" in line || Regex("""^0\s+[\w.]+/""").containsMatchIn(line))
                }?.let { line ->
                    Regex("""ComponentInfo\{([^/}]+)|^0\s+([\w.]+)/""").find(line)
                        ?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }
                }
        val ownerType = Regex("""Device Owner Type:\s*(-?\d+)""").find(dp)?.groupValues?.get(1)?.toIntOrNull()
        val profileOwners = Regex("""Profile Owner \(User (\d+)\):\s*\n(?:\s*[^\n]*\n){0,2}?\s*admin=ComponentInfo\{([^/}]+)""")
            .findAll(dp).mapNotNull { m -> m.groupValues[1].toIntOrNull()?.to(m.groupValues[2]) }.distinct().toList()
        val orgOwned = Regex("""isOrganizationOwnedDevice(?:WithManagedProfile)?\s*[:=]\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(dp)
        val userReadable = usersOut.contains("UserInfo{") || usersOut.contains("Device managed:")
        val deviceManaged = Regex("""Device managed:\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(usersOut)
        val hasProfileOwnerFlag = Regex("""Has profile owner:\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(usersOut)
        return PolicyInfo(
            readable = dpReadable,
            deviceOwner = ownerFromDp ?: ownerFromCmd,
            deviceOwnerType = ownerType,
            profileOwners = profileOwners,
            orgOwnedManagedProfile = orgOwned,
            admins = if (dpReadable) parseAdmins(dp) else emptyList(),
            deviceManaged = deviceManaged,
            hasAnyProfileOwnerFlag = hasProfileOwnerFlag,
            userRestrictions = if (userReadable) parseUserRestrictions(usersOut) else emptySet(),
            userReadable = userReadable,
        )
    }

    private fun parseKnoxAdmins(knoxRestrict: String): Set<String> {
        val m = Regex("""\[Admin Info\s*:\s*\{([^}]*)}]""").find(knoxRestrict) ?: return emptySet()
        return m.groupValues[1].split(',').mapNotNull { it.substringAfter('=', "").trim().takeIf { p -> pkgRegex.matches(p) } }.toSet()
    }

    private fun parseKnoxBool(knoxRestrict: String, key: String): Boolean? =
        Regex("""^\s*$key\s*:\s*(true|false)\s*$""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
            .find(knoxRestrict)?.groupValues?.get(1)?.lowercase()?.toBooleanStrictOrNull()

    fun component(r: ScanResult): Component {
        val p = r.props
        val raw = r.raw
        val samsung = isSamsung(r)
        val sdk = p["ro.build.version.sdk"]?.toIntOrNull()
        val items = mutableListOf<LockItem>()

        val installed = parsePackages(raw["packages"].orEmpty())
        val rawAll = parsePackages(raw["packages_all"].orEmpty())
        val allWithUninstalled = rawAll + installed
        val disabled = parsePackages(raw["packages_disabled"].orEmpty())
        val enabled = installed - disabled
        val uninstalledSystem = if (installed.isNotEmpty() && rawAll.isNotEmpty()) rawAll - installed else emptySet()
        val packagesReadable = installed.isNotEmpty()

        // 1. Samsung Knox Guard state + history cross-check + bootloader bit.
        val kg = p["knox.kg.state"]?.trim()?.takeIf { it.isNotEmpty() }
        val kgBit = p["ro.boot.kg.bit"]?.trim()?.takeIf { it.isNotEmpty() }
        val kgEvents = parseKnoxGuardLog(raw["knoxguard"].orEmpty())
        val latestKg = kgEvents.lastOrNull()
        val badKgStates = setOf("locked", "active", "blink", "blinking", "reminder", "pending", "activating", "broken", "error")
        val historicBad = kgEvents.filter { it.state.lowercase() in badKgStates }
        val historicCompleting = kgEvents.filter { it.state.lowercase() == "completing" }

        val kgTitle = t("Knox Guard (Samsung finance)", "Knox Guard (kredit Samsung)")
        val kgCheck = when (kg?.lowercase()) {
            "completed", "complete" -> when {
                latestKg != null && latestKg.state.lowercase() in badKgStates ->
                    Check(
                        kgTitle, Severity.BAD,
                        t("Inconsistent state: knox.kg.state reads '$kg', but Knox Guard service last recorded '${latestKg.state}'. Possible spoofed/stale property or bypass attempt.", "Data tidak konsisten: knox.kg.state terbaca '$kg', tetapi layanan Knox Guard terakhir mencatat '${latestKg.state}'. Kemungkinan status palsu/usang atau ada upaya bypass."),
                        Confidence.KUAT,
                        t("Verify KG STATUS directly in Download Mode before completing the transaction.", "Wajib cek KG STATUS langsung di Download Mode sebelum transaksi."),
                        id = "knox_guard",
                    )
                kgBit != null && kgBit != "0" && kgBit != "00" ->
                    Check(
                        kgTitle, Severity.WARN,
                        t("knox.kg.state reads '$kg', but ro.boot.kg.bit is '$kgBit' (not 00). Confirm KG STATUS in Download Mode is truly COMPLETED.", "knox.kg.state terbaca '$kg', tetapi ro.boot.kg.bit bernilai '$kgBit' (bukan 00). Pastikan KG STATUS di Download Mode benar-benar COMPLETED."),
                        Confidence.LEMAH,
                        t("Boot into Download Mode and verify KG STATUS: COMPLETED.", "Masuk ke Download Mode dan pastikan KG STATUS: COMPLETED."),
                        id = "knox_guard",
                    )
                else -> {
                    val onlineNote = if (kgEvents.any { it.state.equals("completed", true) && it.online == true })
                        t(" Verified online by the Knox Guard service.", " Terverifikasi online oleh layanan Knox Guard.") else ""
                    Check(
                        kgTitle, Severity.OK,
                        t("Status Completed: not enrolled in Samsung Knox Guard financing, or the contract has been officially released.", "Status Completed: tidak terikat cicilan Samsung Knox Guard, atau cicilan sudah resmi dilepas.") + onlineNote,
                        Confidence.KUAT,
                        id = "knox_guard",
                    )
                }
            }
            "locked" -> Check(kgTitle, Severity.BAD, t("Phone is currently locked by the lender/leasing provider (Knox Guard Locked).", "HP sedang dikunci oleh leasing/pemberi kredit (Knox Guard Locked)."), Confidence.PASTI, t("Do not buy until the lender officially releases the lock to Completed.", "Jangan dibeli sebelum leasing melepas kunci secara resmi hingga status Completed."), id = "knox_guard")
            "active" -> Check(kgTitle, Severity.BAD, t("Phone is still enrolled in active financing (Knox Guard Active). Can be remotely locked if payments lapse or offline > 3 days.", "HP masih terdaftar cicilan aktif (Knox Guard Active). Bisa dikunci jarak jauh oleh leasing jika cicilan macet atau offline > 3 hari."), Confidence.KUAT, t("Request official payoff proof and wait until status changes to Completed (not Active).", "Minta bukti pelunasan resmi & tunggu status berubah menjadi Completed (bukan Active)."), id = "knox_guard")
            "blink", "blinking", "reminder" -> Check(kgTitle, Severity.BAD, t("Phone is showing an overdue payment reminder (Knox Guard $kg).", "HP dalam status peringatan tunggakan cicilan (Knox Guard $kg)."), Confidence.KUAT, t("Do not buy; this phone has an overdue installment balance.", "Jangan dibeli; HP masih memiliki tagihan cicilan yang tertunggak."), id = "knox_guard")
            "pending", "activating" -> Check(kgTitle, Severity.BAD, t("Phone is being enrolled/activated into Knox Guard ($kg).", "HP sedang dalam proses pendaftaran/aktivasi Knox Guard ($kg)."), Confidence.KUAT, t("Hold off on purchasing; the device may be tied to a financing/enterprise enrollment.", "Tunda transaksi; HP kemungkinan terikat pendaftaran cicilan/perusahaan."), id = "knox_guard")
            "broken", "error" -> Check(kgTitle, Severity.BAD, t("Knox Guard status is broken/error ($kg). Often caused by modification or bypass attempts; may relock after reset/flash.", "Status Knox Guard rusak/error ($kg). Sering muncul akibat modifikasi atau upaya bypass; berisiko terkunci ulang setelah reset/flash."), Confidence.KUAT, t("Do not buy without official verification at a Samsung Service Center.", "Jangan dibeli tanpa verifikasi resmi di Samsung Service Center."), id = "knox_guard")
            "completing" -> Check(kgTitle, Severity.WARN, t("Phone is in the release grace period (Completing, ~2 days). The lender can still cancel the release.", "HP sedang dalam masa tenggang pelepasan cicilan (Completing, ±2 hari). Pihak leasing masih bisa membatalkannya."), Confidence.KUAT, t("Wait until status fully transitions to Completed before paying.", "Tunggu hingga status benar-benar berubah menjadi Completed sebelum melunasi transaksi."), id = "knox_guard")
            "prenormal" -> Check(kgTitle, Severity.WARN, t("Status Prenormal (new or recently reset, not yet verified with Samsung servers). Cannot confirm free of financing yet.", "Status Prenormal (baru/habis reset, belum selesai verifikasi server Samsung). Belum bisa dipastikan bebas cicilan."), Confidence.LEMAH, t("Connect to the internet without VPN/Private DNS, wait until it reaches Completed, then scan again.", "Sambungkan ke internet tanpa VPN/Private DNS, tunggu hingga berubah ke Completed, lalu scan ulang."), id = "knox_guard")
            "checking" -> Check(kgTitle, Severity.WARN, t("Financing status is still unverified (Checking). Cannot confirm free of financing yet.", "Status kredit sedang/belum terverifikasi (Checking). Belum bisa dipastikan bebas cicilan."), Confidence.LEMAH, t("Connect to the internet without VPN/Private DNS, restart if needed, then scan again.", "Sambungkan ke internet tanpa VPN/Private DNS, restart bila perlu, lalu scan ulang."), id = "knox_guard")
            "normal" -> Check(kgTitle, Severity.WARN, t("Status is 'Normal' (not 'Completed'). Verify directly in Download Mode whether it is free of Knox Guard.", "Status 'Normal' (bukan 'Completed'). Perlu dipastikan langsung di Download Mode apakah benar-benar bebas Knox Guard."), Confidence.LEMAH, t("Check KG STATUS in Download Mode and test a factory reset with Wi-Fi enabled.", "Cek KG STATUS di Download Mode dan lakukan tes factory reset dengan Wi-Fi aktif."), id = "knox_guard")
            null -> when {
                samsung && (sdk == null || sdk >= 28) -> Check(
                    kgTitle, Severity.WARN,
                    t("Property knox.kg.state is missing on this Samsung device. This can happen on modified firmware, custom ROMs, or certain models.", "Properti knox.kg.state tidak terbaca di HP Samsung ini. Bisa terjadi pada firmware yang dimodifikasi, ROM kustom, atau model tertentu."),
                    Confidence.LEMAH,
                    t("Check KG STATUS directly in Download Mode.", "Cek KG STATUS langsung di Download Mode."),
                    id = "knox_guard",
                )
                samsung -> Check(kgTitle, Severity.UNKNOWN, t("Knox Guard property is not available on this Android version.", "Properti Knox Guard tidak tersedia di versi Android Samsung ini."), Confidence.LEMAH, id = "knox_guard")
                else -> Check(kgTitle, Severity.UNKNOWN, t("Samsung-only; not applicable to this brand.", "Khusus HP Samsung; tidak berlaku di merek ini."), Confidence.LEMAH, id = "knox_guard")
            }
            else -> Check(kgTitle, Severity.WARN, t("Unusual Knox Guard status ($kg). Ask the seller about its financing history.", "Status Knox Guard tidak biasa ($kg). Tanyakan riwayat kredit ke penjual."), Confidence.LEMAH, t("Check KG STATUS directly in Download Mode.", "Cek KG STATUS langsung di Download Mode."), id = "knox_guard")
        }
        items += LockItem(kgCheck, core = samsung && (sdk == null || sdk >= 28))

        // Historical Knox Guard transitions (catches previously Locked/Active phones even if currently Completed).
        if (samsung && (historicBad.isNotEmpty() || historicCompleting.isNotEmpty()) && kgCheck.severity != Severity.BAD) {
            val states = (historicBad + historicCompleting).map { it.state }.distinct().joinToString()
            val lastTs = (historicBad + historicCompleting).last().timestamp.ifBlank { t("not recorded", "tidak tercatat") }
            items += LockItem(
                Check(
                    t("Knox Guard history", "Riwayat Knox Guard"), Severity.WARN,
                    t("Knox Guard service logs previously recorded: $states (last $lastTs). If the loan was paid off, ask for official payoff proof.", "Log layanan Knox Guard pernah mencatat status: $states (terakhir $lastTs). Jika HP memang bekas cicilan yang sudah lunas, minta bukti pelunasan resmi."),
                    Confidence.KUAT,
                    t("Request an official payoff letter from the lender and test a factory reset with Wi-Fi enabled.", "Minta surat/bukti lunas dari leasing dan lakukan tes factory reset dengan Wi-Fi aktif."),
                    id = "kg_history",
                ),
            )
        } else if (samsung && kgEvents.isNotEmpty() && kgEvents.none { it.online == true }) {
            items += LockItem(
                Check(
                    t("Knox Guard history", "Riwayat Knox Guard"), Severity.WARN,
                    t("All Knox Guard log entries (${kgEvents.size} records) occurred while offline. Never seen verified while connected to the internet.", "Semua log Knox Guard (${kgEvents.size} catatan) terjadi saat HP offline. Belum pernah terlihat terverifikasi saat terhubung internet."),
                    Confidence.LEMAH,
                    t("Connect to the internet, restart the phone, then scan again.", "Sambungkan ke internet, restart HP, lalu scan ulang."),
                    id = "kg_history",
                ),
            )
        }

        // 2. Samsung Knox Guard / KME bypass integrity (disabled or uninstalled-for-user-0 guard agents).
        if (samsung && packagesReadable) {
            val criticalDisabled = criticalSamsungGuardPkgs.filterKeys { it in disabled }.map { "${it.value} (${it.key})" }
            val criticalUninstalled = criticalSamsungGuardPkgs.filterKeys { it in uninstalledSystem }.map { "${it.value} (${it.key})" }
            val criticalMissing = if (sdk == null || sdk >= 28) {
                criticalSamsungGuardPkgs.filterKeys { it !in allWithUninstalled }.map { "${it.value} (${it.key})" }
            } else emptyList()
            val secondaryTampered = secondarySamsungGuardPkgs.filterKeys { it in disabled || it in uninstalledSystem }.map { "${it.value} (${it.key})" }

            val guardTitle = t("Knox Guard integrity (anti-bypass)", "Integritas Knox Guard (anti-bypass)")
            val guardCheck = when {
                criticalDisabled.isNotEmpty() || criticalUninstalled.isNotEmpty() -> {
                    val parts = buildList {
                        if (criticalDisabled.isNotEmpty()) add("${t("disabled", "dinonaktifkan")}: ${criticalDisabled.joinToString()}")
                        if (criticalUninstalled.isNotEmpty()) add("${t("uninstalled for user", "dihapus dari user")}: ${criticalUninstalled.joinToString()}")
                    }
                    Check(
                        guardTitle, Severity.BAD,
                        t("Core Knox Guard/KME components are ${parts.joinToString("; ")}. This is the most common sign of a temporarily bypassed financed phone; it may relock after a reset or update!", "Komponen inti Knox Guard/KME ${parts.joinToString("; ")}. Ini adalah ciri paling umum dari HP cicilan yang di-bypass sementara; HP bisa terkunci ulang setelah reset atau update!"),
                        Confidence.KUAT,
                        t("Do not buy without testing a factory reset with Wi-Fi enabled and checking KG STATUS in Download Mode.", "Jangan dibeli tanpa tes factory reset dengan Wi-Fi aktif dan cek KG STATUS di Download Mode."),
                        id = "kg_integrity",
                    )
                }
                criticalMissing.isNotEmpty() -> Check(
                    guardTitle, Severity.WARN,
                    t("Core Knox Guard/KME components are missing from the system: ${criticalMissing.joinToString()}. Could be a custom/modified ROM or an older model.", "Komponen inti Knox Guard/KME tidak ditemukan di sistem: ${criticalMissing.joinToString()}. Bisa karena ROM kustom/modifikasi atau tipe HP lama."),
                    Confidence.LEMAH,
                    t("Verify official Samsung firmware and check Download Mode.", "Pastikan firmware resmi Samsung dan cek Download Mode."),
                    id = "kg_integrity",
                )
                secondaryTampered.isNotEmpty() -> Check(
                    guardTitle, Severity.WARN,
                    t("Knox/OTA services are disabled or hidden: ${secondaryTampered.joinToString()}. Sometimes done to block updates or bypass a finance lock.", "Layanan Knox/OTA dinonaktifkan atau disembunyikan: ${secondaryTampered.joinToString()}. Kadang dilakukan untuk menahan update atau mem-bypass kunci cicilan."),
                    Confidence.LEMAH,
                    t("Check whether Software Update works and test a factory reset while online.", "Cek apakah Software Update bisa dijalankan dan lakukan tes factory reset online."),
                    id = "kg_integrity",
                )
                else -> Check(
                    guardTitle, Severity.OK,
                    t("Core Samsung Knox Guard, KME, and OTA components are active and intact (not disabled or hidden).", "Komponen inti Knox Guard, KME, dan OTA Samsung aktif normal (tidak dinonaktifkan atau disembunyikan)."),
                    Confidence.KUAT,
                    id = "kg_integrity",
                )
            }
            items += LockItem(guardCheck)
        }

        val settings = parseKeyValues(raw["lock_settings"].orEmpty())

        // 3. System integrity affecting trustworthiness of userspace financial-lock flags.
        val integrityIssues = buildList {
            if (p["ro.boot.warranty_bit"] == "1") add("Knox void (1)")
            if (p["ro.boot.verifiedbootstate"]?.lowercase() in setOf("orange", "yellow", "red")) add("verified boot ${p["ro.boot.verifiedbootstate"]}")
            if (p["ro.boot.flash.locked"] == "0" || p["ro.boot.vbmeta.device_state"]?.lowercase() == "unlocked") add(t("unlocked bootloader", "bootloader terbuka"))
            if (settings["g:device_provisioned"] == "0" || settings["s:user_setup_complete"] == "0") add(t("initial setup incomplete (setup-wizard bypass indicator)", "setup awal belum selesai (indikasi bypass setup wizard)"))
        }
        if (integrityIssues.isNotEmpty()) {
            items += LockItem(
                Check(
                    t("System status integrity", "Integritas status sistem"), Severity.WARN,
                    t("System integrity is compromised (${integrityIssues.joinToString()}). Userspace knox.kg.state cannot be fully trusted because it may have been altered.", "Sistem pernah dimodifikasi (${integrityIssues.joinToString()}). Status knox.kg.state dari dalam Android tidak sepenuhnya bisa dipercaya karena bisa dimanipulasi."),
                    Confidence.KUAT,
                    t("Check KG STATUS directly in Download Mode and ensure the phone accepts official reset/flashing.", "Cek KG STATUS langsung di Download Mode dan pastikan HP bisa di-flash/reset resmi."),
                    id = "sys_integrity",
                ),
            )
        }

        // 4. Device Owner, Financed Device Owner Type, Profile Owner, MDM admins, and Android 14+ roles.
        val dp = raw["device_policy"].orEmpty()
        val policy = parsePolicy(dp, raw["owners"].orEmpty(), raw["users"].orEmpty())
        val roles = parseRoleHolders(raw["roles"].orEmpty())
        val financedKiosk = roles["FINANCED_DEVICE_KIOSK"].orEmpty()
        val dpmRole = roles["DEVICE_POLICY_MANAGEMENT_ROLE_HOLDER"].orEmpty()
        val supervisionRole = roles["SYSTEM_SUPERVISION"].orEmpty()
        val supervisionOut = raw["supervision"].orEmpty()
        val supervisionEnabled = Regex("""supervisionEnabled:\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(supervisionOut)
        val supervisionPkg = Regex("""supervisionAppPackage:\s*(\S+)""", RegexOption.IGNORE_CASE).find(supervisionOut)
            ?.groupValues?.get(1)?.takeIf { it != "null" }

        val knoxDoProp = p["persist.sys.knox.device_owner"]?.lowercase() == "true"
        val knoxProvisioning = p["persist.sys.knox.provisioning_in_progress"] == "1"
        val knoxRestrict = raw["knox_restrict"].orEmpty()
        val knoxExtraAdmins = parseKnoxAdmins(knoxRestrict).filterNot { it in benignAdmins }
        val nonBenignAdmins = (policy.admins.map { it.second } + knoxExtraAdmins).filterNot { it in benignAdmins }.distinct()
        val nonBenignProfileOwners = policy.profileOwners.filterNot { it.second in benignProfileOwners }

        val ownerTitle = t("Device management", "Pengelola perangkat")
        val ownerCheck = when {
            !policy.readable && policy.deviceOwner == null && !knoxDoProp && !policy.deviceManaged && financedKiosk.isEmpty() -> Check(
                ownerTitle, Severity.UNKNOWN,
                t("Device Policy Manager data could not be read. Cannot confirm whether an MDM or Device Owner is present.", "Data Device Policy Manager tidak terbaca. Tidak bisa memastikan apakah ada MDM atau Device Owner."),
                Confidence.LEMAH,
                t("Scan again and check manually in Settings > Security > Device admin apps.", "Scan ulang HP dan cek manual di Settings > Security > Device admin apps."),
                id = "owner",
            )
            policy.deviceOwnerType == 1 || financedKiosk.isNotEmpty() -> {
                val who = listOfNotNull(policy.deviceOwner).plus(financedKiosk).distinct().joinToString().ifBlank { t("detected", "terdeteksi") }
                Check(
                    ownerTitle, Severity.BAD,
                    t("Android flags this phone as a FINANCED DEVICE ($who). The lender can lock it remotely.", "HP ditandai Android sebagai PERANGKAT CICILAN / FINANCED ($who). Pemberi kredit bisa mengunci HP dari jarak jauh."),
                    Confidence.PASTI,
                    t("Do not buy until the financed device status is officially released by the lender.", "Jangan dibeli sebelum status financed device dilepas resmi oleh leasing."),
                    id = "owner",
                )
            }
            policy.deviceOwner != null || knoxDoProp || policy.deviceManaged -> {
                val who = policy.deviceOwner ?: if (knoxDoProp) "Knox Device Owner" else "Device managed"
                Check(
                    ownerTitle, Severity.BAD,
                    t("Phone is controlled by $who (Device Owner). It can be remotely locked or wiped by an organization or lender.", "HP dikendalikan aplikasi $who (Device Owner). Bisa dikunci atau dihapus jarak jauh oleh perusahaan/leasing."),
                    Confidence.PASTI,
                    t("Ask the owner/organization to release the Device Owner and remove the device from their MDM console first.", "Minta pemilik/perusahaan melepas Device Owner dan hapus dari konsol MDM sebelum transaksi."),
                    id = "owner",
                )
            }
            policy.orgOwnedManagedProfile -> {
                val who = nonBenignProfileOwners.joinToString { it.second }.ifBlank { t("organization profile", "profil organisasi") }
                Check(
                    ownerTitle, Severity.BAD,
                    t("Phone is registered as organization-owned (COPE): $who. It can be remotely locked or wiped.", "HP terdaftar sebagai milik organisasi/perusahaan (COPE): $who. Bisa dikunci atau dihapus jarak jauh."),
                    Confidence.PASTI,
                    t("Do not buy without official release from the company's IT team.", "Jangan dibeli tanpa pelepasan resmi dari IT perusahaan."),
                    id = "owner",
                )
            }
            knoxProvisioning -> Check(
                ownerTitle, Severity.WARN,
                t("Knox provisioning is in progress (persist.sys.knox.provisioning_in_progress=1). Ensure it is not enrolling into MDM/KME.", "Proses provisioning Knox sedang berjalan (persist.sys.knox.provisioning_in_progress=1). Pastikan HP tidak sedang mendaftar ke MDM/KME."),
                Confidence.KUAT,
                t("Finish or cancel setup with Wi-Fi enabled, then scan again.", "Selesaikan atau batalkan proses setup dengan Wi-Fi aktif lalu scan ulang."),
                id = "owner",
            )
            nonBenignProfileOwners.isNotEmpty() || (policy.hasAnyProfileOwnerFlag && policy.profileOwners.isEmpty()) -> Check(
                ownerTitle, Severity.WARN,
                if (nonBenignProfileOwners.isNotEmpty())
                    t("An active managed Work Profile is present: ${nonBenignProfileOwners.joinToString { it.second }}.", "Ada profil kerja (Work Profile) aktif yang dikelola: ${nonBenignProfileOwners.joinToString { it.second }}.")
                else
                    t("System reports an active Profile Owner (Work Profile / managed profile).", "Sistem melaporkan adanya Profile Owner (Work Profile / profil terkelola) aktif."),
                Confidence.PASTI,
                t("Remove the Work Profile in Settings before buying/selling, then re-check after a factory reset.", "Hapus Work Profile di Settings sebelum jual-beli, lalu cek ulang setelah reset pabrik."),
                id = "owner",
            )
            nonBenignAdmins.isNotEmpty() || dpmRole.isNotEmpty() -> {
                val who = (nonBenignAdmins + dpmRole).distinct().joinToString()
                Check(
                    ownerTitle, Severity.WARN,
                    t("Third-party device admin apps found: $who. Make sure none are financing or MDM apps.", "Ada aplikasi dengan izin admin perangkat: $who. Pastikan bukan aplikasi kredit atau MDM."),
                    Confidence.KUAT,
                    t("Open Settings > Security > Device admin apps and revoke any unfamiliar admin.", "Buka Settings > Security > Device admin apps dan cabut izin admin yang tidak dikenal."),
                    id = "owner",
                )
            }
            else -> Check(
                ownerTitle, Severity.OK,
                t("No Device Owner, financed device role, MDM work profile, or third-party device admins found.", "Tidak ada Device Owner, peran perangkat cicilan, profil kerja MDM, atau aplikasi admin pihak ketiga."),
                Confidence.KUAT,
                id = "owner",
            )
        }
        items += LockItem(ownerCheck)

        if (supervisionEnabled || supervisionRole.isNotEmpty() || supervisionPkg != null) {
            val who = (supervisionRole + listOfNotNull(supervisionPkg)).distinct().joinToString().ifBlank { t("active", "aktif") }
            items += LockItem(
                Check(
                    t("System supervision", "Pengawasan sistem (Supervision)"), Severity.WARN,
                    t("System supervision is active ($who, e.g. Family Link / parental control / supervision). The phone cannot be used freely until removed.", "Mode pengawasan sistem aktif ($who, misalnya Family Link / kontrol orang tua / pengawasan). HP tidak bisa digunakan bebas sebelum dilepas."),
                    Confidence.KUAT,
                    t("Ask the owner/guardian to remove supervision (Family Link) before completing the transaction.", "Minta pemilik/pengelola melepas pengawasan (Supervision / Family Link) sebelum transaksi."),
                    id = "supervision",
                ),
            )
        }

        // 5. System restrictions (Android UserManager + Samsung Knox RestrictionPolicy + ProKiosk).
        val severeRestr = severeUserRestrictions.filterKeys { it in policy.userRestrictions }.values.toMutableList()
        val warnRestr = warnUserRestrictions.filterKeys { it in policy.userRestrictions }.values.toMutableList()

        val knoxRestrictReadable = knoxRestrict.isNotBlank()
        if (knoxRestrictReadable) {
            if (parseKnoxBool(knoxRestrict, "factoryresetallowed") == false) severeRestr += t("factory reset blocked (Knox)", "reset pabrik diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "firmwarerecoveryallowed") == false) severeRestr += t("firmware recovery blocked (Knox)", "recovery firmware diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "powerOffAllowed") == false) severeRestr += t("power off blocked (Knox)", "matikan daya diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "safeModeAllowed") == false) severeRestr += t("safe mode blocked (Knox)", "safe mode diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "OTAUpgradeEnabled") == false) warnRestr += t("OTA updates blocked (Knox)", "update OTA diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "preventAdminActivation") == true) warnRestr += t("admin activation blocked (Knox)", "aktivasi admin diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "preventAdminInstallation") == true) warnRestr += t("admin installation blocked (Knox)", "instalasi admin diblokir (Knox)")
            if (parseKnoxBool(knoxRestrict, "allowStopSystemApp") == false) warnRestr += t("stopping system apps blocked (Knox)", "hentikan app sistem diblokir (Knox)")
        }
        val proKiosk = Regex("""ProKioskManager:\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(raw["knox_custom"].orEmpty())
        if (proKiosk) severeRestr += t("Knox ProKiosk mode active", "mode Knox ProKiosk aktif")

        val restrTitle = t("System restrictions (lock policies)", "Pembatasan sistem (kebijakan kunci)")
        val restrCheck = when {
            severeRestr.isNotEmpty() -> Check(
                restrTitle, Severity.BAD,
                t("Strict restriction policies are active: ${severeRestr.distinct().joinToString()}. Typical of a financed or MDM-locked phone.", "Kebijakan pembatasan berat aktif: ${severeRestr.distinct().joinToString()}. Ciri khas HP terkunci cicilan atau MDM."),
                Confidence.PASTI,
                t("Do not buy; these policies prevent reset/normal use and can only be lifted by the administrator.", "Jangan dibeli; kebijakan ini mencegah reset/pemakaian normal dan hanya bisa dilepas pengelolanya."),
                id = "restrictions",
            )
            warnRestr.isNotEmpty() -> Check(
                restrTitle, Severity.WARN,
                t("System restrictions are active: ${warnRestr.distinct().joinToString()}. Confirm they are not leftover lender/MDM policies.", "Ada pembatasan sistem aktif: ${warnRestr.distinct().joinToString()}. Pastikan bukan sisa kebijakan leasing/MDM."),
                Confidence.KUAT,
                t("Check security settings and confirm factory reset & software update remain accessible.", "Cek pengaturan keamanan dan pastikan HP bisa di-reset pabrik & update software."),
                id = "restrictions",
            )
            policy.userReadable || knoxRestrictReadable -> Check(
                restrTitle, Severity.OK,
                t("No factory-reset, safe-mode, date/time, or kiosk restrictions found.", "Tidak ada pemblokiran reset pabrik, safe mode, tanggal/waktu, atau mode kiosk."),
                Confidence.KUAT,
                id = "restrictions",
            )
            else -> Check(
                restrTitle, Severity.UNKNOWN,
                t("System restriction data could not be read.", "Data pembatasan sistem tidak terbaca."),
                Confidence.LEMAH,
                t("Manually check whether Factory reset and Software update menus can be opened.", "Cek manual apakah menu Reset pabrik & Software update bisa dibuka."),
                id = "restrictions",
            )
        }
        items += LockItem(restrCheck)

        // 6. Financing lock apps, MDM agents, and bypass tools.
        val appsTitle = t("Lock & MDM apps", "Aplikasi pengunci & MDM")
        if (!packagesReadable) {
            items += LockItem(
                Check(
                    appsTitle, Severity.UNKNOWN,
                    t("Package list could not be read. Cannot check for financing or MDM apps.", "Daftar aplikasi tidak terbaca. Tidak bisa memeriksa keberadaan aplikasi kredit/MDM."),
                    Confidence.LEMAH, t("Scan again.", "Scan ulang HP."),
                    id = "lock_apps",
                ),
            )
        } else {
            val foundFinance = mutableListOf<String>()
            val foundMdm = mutableListOf<String>()
            val foundBypass = mutableListOf<String>()

            // System-stub lock controllers are only suspicious when enabled.
            enabledOnlyLockApps.forEach { (pkg, label) ->
                if (pkg in enabled) foundFinance += "$label ($pkg)"
            }
            // Dedicated financing apps: flag even if disabled/uninstalled-for-user-0.
            allWithUninstalled.forEach { pkg ->
                val exact = financeLockApps[pkg]
                val pref = financeLockPrefixes.firstOrNull { (pre, _) -> pkg.startsWith(pre) }?.second
                val label = exact ?: pref
                if (label != null) {
                    val tag = when {
                        pkg in uninstalledSystem -> t(" [uninstalled for user]", " [dihapus dari user]")
                        pkg in disabled -> t(" [disabled]", " [dinonaktifkan]")
                        else -> ""
                    }
                    foundFinance += "$label ($pkg)$tag"
                }
            }
            // MDM agents: flag when enabled.
            enabled.forEach { pkg ->
                val label = mdmApps[pkg] ?: mdmPrefixes.firstOrNull { (pre, _) -> pkg.startsWith(pre) }?.second
                if (label != null) foundMdm += "$label ($pkg)"
            }
            // Bypass/disabler tools: flag whenever installed.
            installed.forEach { pkg ->
                bypassTools[pkg]?.let { foundBypass += "$it ($pkg)" }
            }

            val appsCheck = when {
                foundFinance.isNotEmpty() -> Check(
                    appsTitle, Severity.WARN,
                    t("Financing lock app(s) detected: ${foundFinance.distinct().joinToString()}. Commonly used on financed/leased phones.", "Terpasang aplikasi pengunci kredit: ${foundFinance.distinct().joinToString()}. Biasa dipakai pada HP cicilan/leasing."),
                    Confidence.KUAT,
                    t("Confirm the loan is officially paid off and the app does not reappear after a factory reset.", "Pastikan cicilan sudah lunas resmi dan aplikasi hilang setelah factory reset."),
                    id = "lock_apps",
                )
                foundBypass.isNotEmpty() -> Check(
                    appsTitle, Severity.WARN,
                    t("Package/Knox disabler tool(s) detected: ${foundBypass.distinct().joinToString()}. Often used to hide or bypass finance locks.", "Terpasang alat penonaktif paket/Knox: ${foundBypass.distinct().joinToString()}. Sering dipakai untuk menyembunyikan atau mem-bypass kunci cicilan."),
                    Confidence.KUAT,
                    t("Verify why it is installed and test a factory reset with Wi-Fi enabled.", "Periksa alasan pemasangan dan lakukan tes factory reset dengan Wi-Fi aktif."),
                    id = "lock_apps",
                )
                foundMdm.isNotEmpty() -> Check(
                    appsTitle, Severity.WARN,
                    t("Enterprise MDM app(s) installed: ${foundMdm.distinct().joinToString()}. May be for a corporate phone or personal BYOD.", "Terpasang aplikasi MDM perusahaan: ${foundMdm.distinct().joinToString()}. Bisa untuk HP kantor atau BYOD pribadi."),
                    Confidence.LEMAH,
                    t("Confirm the phone is not a company asset and uninstall the app before buying/selling.", "Pastikan HP bukan aset perusahaan dan hapus aplikasi sebelum jual-beli."),
                    id = "lock_apps",
                )
                else -> Check(
                    appsTitle, Severity.OK,
                    t("No known financing lock apps (PayJoy, Trustonic, NuovoPay, Samsung Finance+, Device Lock) or MDM agents found.", "Tidak ditemukan aplikasi pengunci kredit (PayJoy, Trustonic, NuovoPay, Samsung Finance+, Device Lock) atau agen MDM yang dikenal."),
                    Confidence.KUAT,
                    id = "lock_apps",
                )
            }
            items += LockItem(appsCheck)
        }

        // 7. Retail Demo / Live Demo Unit (LDU).
        val demoActive = settings["g:device_demo_mode"] == "1" || p["sys.retaildemo.enabled"] == "1"
        val model = p["ro.product.model"].orEmpty().trim()
        val samsungLduModel = samsung && Regex("""^SM-[A-Z]\d{3,4}X$""").matches(model)
        if (demoActive || samsungLduModel) {
            items += LockItem(
                Check(
                    t("Demo unit (LDU / Retail)", "Unit demo (LDU / Retail)"), if (demoActive) Severity.BAD else Severity.WARN,
                    if (demoActive) t("Phone is currently in Retail Demo mode.", "HP sedang berada dalam mode Retail Demo.")
                    else t("Model code '$model' ends with 'X', typical of a Samsung Live Demo Unit (not a retail unit).", "Kode model '$model' berakhiran 'X', ciri khas Samsung Live Demo Unit (bukan unit jual normal)."),
                    Confidence.KUAT,
                    t("Avoid buying demo units (LDU) as they typically lack valid IMEI/cellular functionality and are restricted.", "Hindari membeli unit demo (LDU) karena biasanya tanpa IMEI resmi dan dibatasi."),
                    id = "demo",
                ),
            )
        }

        // 8. Network / DNS / VPN / Proxy readiness (financial locks require unobstructed internet to sync).
        val netOut = raw["net_online"].orEmpty()
        val airplane = settings["g:airplane_mode_on"] == "1"
        val privDnsMode = settings["g:private_dns_mode"]?.lowercase()
        val privDnsHost = settings["g:private_dns_specifier"]?.takeIf { it.isNotEmpty() && it != "null" }
        val customDns = privDnsMode == "hostname" && privDnsHost != null
        val proxy = raw["proxy"]?.trim()?.takeIf { it.isNotEmpty() && it != "null" && it != ":0" }
        val vpnActive = raw["vpn"].orEmpty().isNotBlank()
        val alwaysOnVpn = settings["s:always_on_vpn_app"]?.takeIf { it.isNotEmpty() && it != "null" }
        val vpnLockdown = settings["s:always_on_vpn_lockdown"] == "1"
        val hasValidatedNet = netOut.lineSequence().any { "NetworkAgentInfo" in it && "INTERNET" in it && "VALIDATED" in it }
        val netReported = netOut.contains("Active default network") || hasValidatedNet

        val blockers = buildList {
            if (customDns) add(t("custom Private DNS ($privDnsHost)", "Private DNS kustom ($privDnsHost)"))
            if (proxy != null) add(t("HTTP proxy ($proxy)", "proxy HTTP ($proxy)"))
            if (vpnLockdown) add(t("VPN lockdown (block connections without VPN)", "VPN lockdown (blokir koneksi tanpa VPN)"))
            else if (vpnActive) add(t("active VPN", "VPN aktif"))
            else if (alwaysOnVpn != null) add("Always-on VPN ($alwaysOnVpn)")
        }
        val netTitle = t("Connectivity & DNS verification", "Verifikasi koneksi & DNS")
        val netCheck = when {
            airplane -> Check(
                netTitle, Severity.WARN,
                t("Airplane mode is on. Financial locks (Knox Guard/KME/MDM) need internet to sync their latest state.", "Mode pesawat aktif. Kunci finansial (Knox Guard/KME/MDM) butuh internet agar status terbarunya tersinkron."),
                Confidence.KUAT,
                t("Turn off airplane mode, connect to Wi-Fi/cellular without VPN, wait 1–2 minutes, then scan again.", "Matikan mode pesawat, sambungkan ke Wi-Fi/seluler tanpa VPN, tunggu 1–2 menit, lalu scan ulang."),
                id = "net_ready",
            )
            netReported && !hasValidatedNet -> Check(
                netTitle, Severity.WARN,
                t("Phone has no validated internet connection during scan. Financed phones can appear normal offline and lock once online.", "HP tidak terhubung ke internet yang tervalidasi saat scan. HP cicilan bisa terlihat normal saat offline dan baru terkunci ketika online."),
                Confidence.KUAT,
                t("Connect to Wi-Fi/cellular without VPN/Private DNS, wait 1–2 minutes, then scan again.", "Sambungkan ke Wi-Fi/seluler tanpa VPN/Private DNS, tunggu 1–2 menit, lalu scan ulang."),
                id = "net_ready",
            )
            blockers.isNotEmpty() -> Check(
                netTitle, Severity.WARN,
                t("Traffic is redirected/filtered: ${blockers.joinToString()}. This is often used to block Knox Guard/KME servers so a financed phone won't lock.", "Koneksi dialihkan/difilter: ${blockers.joinToString()}. Cara ini sering dipakai untuk memblokir server Knox Guard/KME agar HP cicilan tidak terkunci."),
                Confidence.KUAT,
                t("Temporarily disable VPN, Private DNS (set to Off/Automatic), and proxy, wait 1–2 minutes, then scan again.", "Matikan sementara VPN, Private DNS (atur ke Off/Automatic), dan proxy, tunggu 1–2 menit, lalu scan ulang."),
                id = "net_ready",
            )
            hasValidatedNet -> Check(
                netTitle, Severity.OK,
                t("Phone is directly connected to the internet (no VPN, proxy, or custom Private DNS).", "HP terhubung ke internet secara langsung (tanpa VPN, proxy, atau Private DNS kustom)."),
                Confidence.KUAT,
                id = "net_ready",
            )
            else -> Check(
                netTitle, Severity.UNKNOWN,
                t("Internet connectivity status could not be read during scan.", "Status koneksi internet tidak terbaca saat scan."),
                Confidence.LEMAH,
                t("Ensure the phone is connected to the internet without VPN/Private DNS, then scan again.", "Pastikan HP terhubung ke internet tanpa VPN/Private DNS lalu scan ulang."),
                id = "net_ready",
            )
        }
        items += LockItem(netCheck)

        // 9. FRP / reactivation lock (Google & Samsung accounts).
        val accountsOut = raw["accounts"].orEmpty()
        val accountsReadable = accountsOut.contains("Accounts:") || accountsOut.contains("Account {")
        val types = Regex("""type=([\w.]+)""").findAll(accountsOut).map { it.groupValues[1] }.toList()
        val google = types.count { it == "com.google" }
        val samsungAcc = types.count { it == "com.osp.app.signin" }
        val frpTitle = t("Owner accounts (FRP)", "Akun pemilik (FRP)")
        val frpCheck = when {
            !accountsReadable -> Check(
                frpTitle, Severity.UNKNOWN,
                t("Account list could not be read. Cannot confirm whether Google/Samsung accounts are signed out.", "Daftar akun tidak terbaca. Tidak bisa memastikan apakah akun Google/Samsung sudah logout."),
                Confidence.LEMAH,
                t("Manually check Settings > Accounts / Manage accounts before buying/selling.", "Cek manual di Settings > Accounts / Manage accounts sebelum jual-beli."),
                id = "frp",
            )
            google + samsungAcc > 0 -> Check(
                frpTitle, Severity.WARN,
                t(
                    listOfNotNull("$google Google account${if (google == 1) "" else "s"}".takeIf { google > 0 }, "Samsung account".takeIf { samsungAcc > 0 }).joinToString(" and ") +
                        " still signed in. The owner must sign out before a reset, otherwise the phone will FRP-lock.",
                    listOfNotNull("$google akun Google".takeIf { google > 0 }, "akun Samsung".takeIf { samsungAcc > 0 }).joinToString(" dan ") +
                        " masih login. Saat jual-beli, pemilik harus logout dulu, kalau tidak HP terkunci setelah direset.",
                ),
                Confidence.PASTI,
                t("Ask the previous owner to sign out of all Google and Samsung accounts before factory resetting.", "Minta pemilik lama logout dari semua akun Google dan Samsung sebelum reset pabrik."),
                id = "frp",
            )
            else -> Check(frpTitle, Severity.OK, t("No Google or Samsung accounts signed in. Safe to reset.", "Tidak ada akun Google atau Samsung yang login. Aman untuk direset."), Confidence.PASTI, id = "frp")
        }
        items += LockItem(frpCheck, financial = false)

        // 10. SIM / carrier lock.
        val sim = p["gsm.sim.state"].orEmpty()
        val simTitle = t("Carrier lock", "Kunci operator")
        val simCheck = when {
            sim.contains("NETWORK_LOCKED") || sim.contains("PERSO_LOCKED") || sim.contains("SUBSET") -> Check(
                simTitle, Severity.BAD,
                t("Phone is locked to one carrier ($sim). SIM cards from other carriers cannot be used.", "HP terkunci ke satu operator ($sim). SIM dari operator lain tidak bisa dipakai."),
                Confidence.PASTI,
                t("Request an official carrier unlock or cancel the purchase.", "Minta unlock operator resmi atau batalkan transaksi."),
                id = "sim_lock",
            )
            sim.contains("LOADED") || sim.contains("READY") -> Check(
                simTitle, Severity.OK,
                t("Inserted SIM is read normally (not rejected). To confirm it is carrier-unlocked, also test with a SIM from a different carrier.", "SIM yang terpasang terbaca normal (tidak ditolak operator). Untuk memastikan bebas kunci operator, uji juga dengan SIM dari operator berbeda."),
                Confidence.LEMAH,
                id = "sim_lock",
            )
            else -> Check(simTitle, Severity.UNKNOWN, t("Insert a SIM card to check for a carrier lock.", "Pasang SIM untuk mengecek apakah HP terkunci operator."), Confidence.LEMAH, id = "sim_lock")
        }
        items += LockItem(simCheck, core = false)

        // 11. Android 16+ Trade-in Mode FRP (optional).
        TradeIn.parse(raw["tradein"].orEmpty())?.frpLocked?.let { frp ->
            items += LockItem(
                if (frp) Check("FRP (Trade-in Mode)", Severity.WARN, t("Android reports Factory Reset Protection (FRP) is still active. The phone will ask for the previous owner's account after reset.", "Android melaporkan kunci akun (FRP) masih aktif. HP akan minta akun pemilik lama setelah reset."), Confidence.PASTI, t("Ask the previous owner to sign out of Google and Samsung accounts.", "Minta pemilik lama logout dari akun Google dan Samsung."), id = "frp_tradein")
                else Check("FRP (Trade-in Mode)", Severity.OK, t("Android reports Factory Reset Protection (FRP) is inactive.", "Android melaporkan kunci akun (FRP) tidak aktif."), Confidence.PASTI, id = "frp_tradein"),
                financial = false,
            )
        }

        // 12. Honest disclosures for checks that cannot be proven over ADB alone.
        items += LockItem(
            Check(
                t("Server KME / Zero-Touch / leasing", "Server KME / Zero-Touch / leasing"), Severity.UNKNOWN,
                t("Remote server enrollment (Samsung KME, Google Zero-Touch, lender databases) cannot be read over USB without a factory reset.", "Pendaftaran di server jarak jauh (Samsung KME, Google Zero-Touch, database leasing) tidak bisa dibaca lewat kabel USB tanpa reset pabrik."),
                Confidence.LEMAH,
                t("Check KG STATUS in Download Mode (Samsung), leave the phone online without VPN/Private DNS, then perform a factory reset with Wi-Fi enabled before paying.", "Cek KG STATUS di Download Mode (Samsung), biarkan HP online tanpa VPN/Private DNS, lalu lakukan factory reset dengan Wi-Fi aktif sebelum menyelesaikan pembayaran."),
                id = "cloud_enrollment",
            ),
            core = false,
        )
        items += LockItem(
            Check(
                t("IMEI blocklist (Kemenperin)", "Blokir IMEI (Kemenperin)"), Severity.UNKNOWN,
                t("Cannot be checked over USB. Dial *#06# on the phone and verify the IMEI (in Indonesia: imei.kemenperin.go.id).", "Tidak bisa dicek lewat kabel. Tekan *#06# di HP, lalu cek IMEI di imei.kemenperin.go.id."),
                Confidence.LEMAH,
                id = "imei",
            ),
            core = false,
        )

        val checks = items.map { it.check }
        val coreChecks = items.filter { it.core }.map { it.check }
        val worst = when {
            checks.any { it.severity == Severity.BAD } -> Severity.BAD
            checks.any { it.severity == Severity.WARN } -> Severity.WARN
            coreChecks.isEmpty() || coreChecks.any { it.severity == Severity.UNKNOWN } -> Severity.UNKNOWN
            else -> Severity.OK
        }
        val anyFinancialWarn = items.any { it.financial && it.check.severity == Severity.WARN }
        val summary = when (worst) {
            Severity.BAD -> checks.first { it.severity == Severity.BAD }.text
            Severity.WARN -> if (anyFinancialWarn)
                t("No active hard lock found, but there is a financial or bypass warning that must be checked before buying.", "Belum ada blokir keras aktif, tetapi ada risiko/peringatan finansial atau bypass yang wajib diperiksa sebelum membeli.")
            else
                t("No local financial block found, but owner accounts (FRP) must be signed out before buying/selling.", "Tidak ditemukan blokir finansial lokal, tetapi ada akun pemilik (FRP) yang harus dilepas sebelum jual-beli.")
            Severity.UNKNOWN -> t("Some lock/policy data could not be read, so freedom from financial block cannot be confirmed. Scan again.", "Sebagian data kunci/kebijakan tidak terbaca sehingga status bebas blokir finansial belum bisa dipastikan. Scan ulang.")
            Severity.OK -> if (samsung)
                t("No signs of local financial lock, MDM, or bypass found. Still verify Download Mode and an online factory reset for full certainty.", "Tidak ditemukan tanda kunci finansial, MDM, atau bypass lokal. Tetap lakukan cek Download Mode & reset pabrik online untuk kepastian penuh.")
            else
                t("No signs of local financial lock or MDM found. Non-Samsung devices lack Knox Guard; manual checks & online factory reset are still recommended.", "Tidak ditemukan tanda kunci finansial atau MDM lokal. Merek non-Samsung tidak punya Knox Guard; cek manual & reset pabrik online tetap disarankan.")
        }
        val conf = when (worst) {
            // For BAD/WARN, the strongest single confirmed finding drives confidence.
            Severity.BAD, Severity.WARN -> checks.filter { it.severity == worst }.minOfOrNull { it.confidence.ordinal }?.let { Confidence.entries[it] } ?: Confidence.LEMAH
            // For OK, a clean bill is only as strong as its weakest core check and never PASTI (server-side checks are impossible over ADB).
            Severity.OK -> {
                val weakestCore = coreChecks.maxOfOrNull { it.confidence.ordinal } ?: Confidence.LEMAH.ordinal
                val floor = if (samsung) Confidence.KUAT.ordinal else Confidence.LEMAH.ordinal
                Confidence.entries[maxOf(weakestCore, floor)]
            }
            Severity.UNKNOWN -> Confidence.LEMAH
        }

        val kgHistorySummary = when {
            kgEvents.isEmpty() -> "-"
            else -> t(
                "${kgEvents.size} entries; last ${latestKg?.state} (${latestKg?.timestamp.orEmpty().ifBlank { "no timestamp" }})" +
                    if (historicBad.isNotEmpty()) "; previously: ${historicBad.map { it.state }.distinct().joinToString()}" else "",
                "${kgEvents.size} catatan; terakhir ${latestKg?.state} (${latestKg?.timestamp.orEmpty().ifBlank { "tanpa waktu" }})" +
                    if (historicBad.isNotEmpty()) "; pernah: ${historicBad.map { it.state }.distinct().joinToString()}" else "",
            )
        }
        val noneLabel = t("none", "tidak ada")

        return Component(
            t("Locks & finance", "Kunci & finansial"), "🔒", worst, summary, conf,
            linkedMapOf(
                "knox.kg.state" to (kg ?: "-"),
                "ro.boot.kg" to (p["ro.boot.kg"]?.ifBlank { null } ?: "-"),
                "ro.boot.kg.bit" to (kgBit ?: "-"),
                t("knoxguard_service history", "Riwayat knoxguard_service") to kgHistorySummary,
                "Device owner" to (policy.deviceOwner ?: noneLabel),
                "Device owner type" to when (policy.deviceOwnerType) {
                    1 -> t("1 (FINANCED)", "1 (FINANCED / cicilan)")
                    0 -> "0 (DEFAULT / enterprise)"
                    -1 -> "-1 ($noneLabel)"
                    null -> "-"
                    else -> policy.deviceOwnerType.toString()
                },
                "Profile owner" to (nonBenignProfileOwners.joinToString { "User ${it.first}: ${it.second}" }.ifBlank { noneLabel }),
                "Device admin" to (nonBenignAdmins.joinToString().ifBlank { noneLabel }),
                "FINANCED_DEVICE_KIOSK" to (financedKiosk.joinToString().ifBlank { noneLabel }),
                t("Active restrictions", "Pembatasan aktif") to ((severeRestr + warnRestr).distinct().joinToString().ifBlank { if (policy.userReadable || knoxRestrictReadable) noneLabel else t("unreadable", "tidak terbaca") }),
                "Private DNS" to when {
                    customDns -> "hostname ($privDnsHost)"
                    privDnsMode != null && privDnsMode != "null" -> privDnsMode
                    else -> "-"
                },
                "VPN / Lockdown" to when {
                    vpnLockdown -> "${t("Lockdown active", "Lockdown aktif")} (${alwaysOnVpn ?: t("yes", "ya")})"
                    vpnActive -> t("VPN active", "VPN aktif")
                    alwaysOnVpn != null -> "Always-on ($alwaysOnVpn)"
                    else -> t("inactive", "tidak aktif")
                },
                "CSC / Region" to (p["ro.csc.sales_code"]?.ifBlank { null } ?: "-"),
                t("Screen lock", "Kunci layar") to if (p["sys.locksecured"] == "true") t("Enabled", "Aktif") else t("No", "Tidak"),
            ),
            checks,
            id = "locks",
        )
    }
}
