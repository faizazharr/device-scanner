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
    private val enabledOnlyLockApps = linkedMapOf(
        "com.google.android.devicelockcontroller" to "Google Device Lock Controller (kunci kredit Android)",
        "com.android.devicelockcontroller" to "Android Device Lock Controller (kunci kredit Android)",
        "com.google.android.apps.work.clouddpc" to "Android Device Policy (MDM / Zero-Touch)",
    )

    /** Dedicated financing / EMI / PAYG lock apps (exact package names). */
    private val financeLockApps = linkedMapOf(
        "com.samsung.android.samsungsure" to "Samsung Finance+",
        "com.samsung.android.sure.merchant" to "Samsung Finance+ Merchant",
        "com.promobitech.nuovo" to "NuovoPay (kunci kredit / DFRM)",
    )

    /** Dedicated financing lock package prefixes (excludes TEE modules like com.trustonic.tuiservice). */
    private val financeLockPrefixes = listOf(
        "com.payjoy." to "PayJoy (kunci kredit)",
        "com.trustonic.telecoms." to "Trustonic Telecoms (kunci kredit)",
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
    private val bypassTools = linkedMapOf(
        "com.rrivenllc.shieldx" to "Alliance Shield X (sering dipakai untuk disable Knox/MDM)",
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
    private val severeUserRestrictions = linkedMapOf(
        "no_factory_reset" to "reset pabrik diblokir",
        "no_safe_boot" to "safe mode diblokir",
        "no_config_date_time" to "ubah tanggal/waktu dikunci",
    )

    private val warnUserRestrictions = linkedMapOf(
        "no_uninstall_apps" to "hapus aplikasi diblokir",
        "no_install_apps" to "pasang aplikasi diblokir",
        "no_modify_accounts" to "ubah akun diblokir",
        "no_add_user" to "tambah pengguna diblokir",
        "no_remove_user" to "hapus pengguna diblokir",
        "no_network_reset" to "reset jaringan diblokir",
        "no_debugging_features" to "debugging diblokir",
        "no_usb_file_transfer" to "transfer file USB diblokir",
        "no_mount_physical_media" to "media eksternal diblokir",
        "no_config_tethering" to "tethering/hotspot diblokir",
    )

    /** True when the lock component contains a warning or problem beyond routine FRP account logout. */
    fun hasFinancialRisk(lock: Component): Boolean = lock.checks.any { c ->
        (c.severity == Severity.BAD || c.severity == Severity.WARN) &&
            !c.name.startsWith("Akun pemilik") &&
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

        val kgCheck = when (kg?.lowercase()) {
            "completed", "complete" -> when {
                latestKg != null && latestKg.state.lowercase() in badKgStates ->
                    Check(
                        "Knox Guard (kredit Samsung)", Severity.BAD,
                        "Data tidak konsisten: knox.kg.state terbaca '$kg', tetapi layanan Knox Guard terakhir mencatat '${latestKg.state}'. Kemungkinan status palsu/usang atau ada upaya bypass.",
                        Confidence.KUAT, "Wajib cek KG STATUS langsung di Download Mode sebelum transaksi.",
                    )
                kgBit != null && kgBit != "0" && kgBit != "00" ->
                    Check(
                        "Knox Guard (kredit Samsung)", Severity.WARN,
                        "knox.kg.state terbaca '$kg', tetapi ro.boot.kg.bit bernilai '$kgBit' (bukan 00). Pastikan KG STATUS di Download Mode benar-benar COMPLETED.",
                        Confidence.LEMAH, "Masuk ke Download Mode dan pastikan KG STATUS: COMPLETED.",
                    )
                else -> {
                    val onlineNote = if (kgEvents.any { it.state.equals("completed", true) && it.online == true })
                        " Terverifikasi online oleh layanan Knox Guard." else ""
                    Check(
                        "Knox Guard (kredit Samsung)", Severity.OK,
                        "Status Completed: tidak terikat cicilan Samsung Knox Guard, atau cicilan sudah resmi dilepas.$onlineNote",
                        Confidence.KUAT,
                    )
                }
            }
            "locked" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "HP sedang dikunci oleh leasing/pemberi kredit (Knox Guard Locked).", Confidence.PASTI, "Jangan dibeli sebelum leasing melepas kunci secara resmi hingga status Completed.")
            "active" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "HP masih terdaftar cicilan aktif (Knox Guard Active). Bisa dikunci jarak jauh oleh leasing jika cicilan macet atau offline > 3 hari.", Confidence.KUAT, "Minta bukti pelunasan resmi & tunggu status berubah menjadi Completed (bukan Active).")
            "blink", "blinking", "reminder" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "HP dalam status peringatan tunggakan cicilan (Knox Guard $kg).", Confidence.KUAT, "Jangan dibeli; HP masih memiliki tagihan cicilan yang tertunggak.")
            "pending", "activating" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "HP sedang dalam proses pendaftaran/aktivasi Knox Guard ($kg).", Confidence.KUAT, "Tunda transaksi; HP kemungkinan terikat pendaftaran cicilan/perusahaan.")
            "broken", "error" -> Check("Knox Guard (kredit Samsung)", Severity.BAD, "Status Knox Guard rusak/error ($kg). Sering muncul akibat modifikasi atau upaya bypass; berisiko terkunci ulang setelah reset/flash.", Confidence.KUAT, "Jangan dibeli tanpa verifikasi resmi di Samsung Service Center.")
            "completing" -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "HP sedang dalam masa tenggang pelepasan cicilan (Completing, ±2 hari). Pihak leasing masih bisa membatalkannya.", Confidence.KUAT, "Tunggu hingga status benar-benar berubah menjadi Completed sebelum melunasi transaksi.")
            "prenormal" -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "Status Prenormal (baru/habis reset, belum selesai verifikasi server Samsung). Belum bisa dipastikan bebas cicilan.", Confidence.LEMAH, "Sambungkan ke internet tanpa VPN/Private DNS, tunggu hingga berubah ke Completed, lalu scan ulang.")
            "checking" -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "Status kredit sedang/belum terverifikasi (Checking). Belum bisa dipastikan bebas cicilan.", Confidence.LEMAH, "Sambungkan ke internet tanpa VPN/Private DNS, restart bila perlu, lalu scan ulang.")
            "normal" -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "Status 'Normal' (bukan 'Completed'). Perlu dipastikan langsung di Download Mode apakah benar-benar bebas Knox Guard.", Confidence.LEMAH, "Cek KG STATUS di Download Mode dan lakukan tes factory reset dengan Wi-Fi aktif.")
            null -> when {
                samsung && (sdk == null || sdk >= 28) -> Check(
                    "Knox Guard (kredit Samsung)", Severity.WARN,
                    "Properti knox.kg.state tidak terbaca di HP Samsung ini. Bisa terjadi pada firmware yang dimodifikasi, ROM kustom, atau model tertentu.",
                    Confidence.LEMAH, "Cek KG STATUS langsung di Download Mode.",
                )
                samsung -> Check("Knox Guard (kredit Samsung)", Severity.UNKNOWN, "Properti Knox Guard tidak tersedia di versi Android Samsung ini.", Confidence.LEMAH)
                else -> Check("Knox Guard (kredit Samsung)", Severity.UNKNOWN, "Khusus HP Samsung; tidak berlaku di merek ini.", Confidence.LEMAH)
            }
            else -> Check("Knox Guard (kredit Samsung)", Severity.WARN, "Status Knox Guard tidak biasa ($kg). Tanyakan riwayat kredit ke penjual.", Confidence.LEMAH, "Cek KG STATUS langsung di Download Mode.")
        }
        items += LockItem(kgCheck, core = samsung && (sdk == null || sdk >= 28))

        // Historical Knox Guard transitions (catches previously Locked/Active phones even if currently Completed).
        if (samsung && (historicBad.isNotEmpty() || historicCompleting.isNotEmpty()) && kgCheck.severity != Severity.BAD) {
            val states = (historicBad + historicCompleting).map { it.state }.distinct().joinToString()
            val lastTs = (historicBad + historicCompleting).last().timestamp.ifBlank { "tidak tercatat" }
            items += LockItem(
                Check(
                    "Riwayat Knox Guard", Severity.WARN,
                    "Log layanan Knox Guard pernah mencatat status: $states (terakhir $lastTs). Jika HP memang bekas cicilan yang sudah lunas, minta bukti pelunasan resmi.",
                    Confidence.KUAT, "Minta surat/bukti lunas dari leasing dan lakukan tes factory reset dengan Wi-Fi aktif.",
                ),
            )
        } else if (samsung && kgEvents.isNotEmpty() && kgEvents.none { it.online == true }) {
            items += LockItem(
                Check(
                    "Riwayat Knox Guard", Severity.WARN,
                    "Semua log Knox Guard (${kgEvents.size} catatan) terjadi saat HP offline. Belum pernah terlihat terverifikasi saat terhubung internet.",
                    Confidence.LEMAH, "Sambungkan ke internet, restart HP, lalu scan ulang.",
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

            val guardCheck = when {
                criticalDisabled.isNotEmpty() || criticalUninstalled.isNotEmpty() -> {
                    val parts = buildList {
                        if (criticalDisabled.isNotEmpty()) add("dinonaktifkan: ${criticalDisabled.joinToString()}")
                        if (criticalUninstalled.isNotEmpty()) add("dihapus dari user: ${criticalUninstalled.joinToString()}")
                    }
                    Check(
                        "Integritas Knox Guard (anti-bypass)", Severity.BAD,
                        "Komponen inti Knox Guard/KME ${parts.joinToString("; ")}. Ini adalah ciri paling umum dari HP cicilan yang di-bypass sementara; HP bisa terkunci ulang setelah reset atau update!",
                        Confidence.KUAT, "Jangan dibeli tanpa tes factory reset dengan Wi-Fi aktif dan cek KG STATUS di Download Mode.",
                    )
                }
                criticalMissing.isNotEmpty() -> Check(
                    "Integritas Knox Guard (anti-bypass)", Severity.WARN,
                    "Komponen inti Knox Guard/KME tidak ditemukan di sistem: ${criticalMissing.joinToString()}. Bisa karena ROM kustom/modifikasi atau tipe HP lama.",
                    Confidence.LEMAH, "Pastikan firmware resmi Samsung dan cek Download Mode.",
                )
                secondaryTampered.isNotEmpty() -> Check(
                    "Integritas Knox Guard (anti-bypass)", Severity.WARN,
                    "Layanan Knox/OTA dinonaktifkan atau disembunyikan: ${secondaryTampered.joinToString()}. Kadang dilakukan untuk menahan update atau mem-bypass kunci cicilan.",
                    Confidence.LEMAH, "Cek apakah Software Update bisa dijalankan dan lakukan tes factory reset online.",
                )
                else -> Check(
                    "Integritas Knox Guard (anti-bypass)", Severity.OK,
                    "Komponen inti Knox Guard, KME, dan OTA Samsung aktif normal (tidak dinonaktifkan atau disembunyikan).",
                    Confidence.KUAT,
                )
            }
            items += LockItem(guardCheck)
        }

        val settings = parseKeyValues(raw["lock_settings"].orEmpty())

        // 3. System integrity affecting trustworthiness of userspace financial-lock flags.
        val integrityIssues = buildList {
            if (p["ro.boot.warranty_bit"] == "1") add("Knox void (1)")
            if (p["ro.boot.verifiedbootstate"]?.lowercase() in setOf("orange", "yellow", "red")) add("verified boot ${p["ro.boot.verifiedbootstate"]}")
            if (p["ro.boot.flash.locked"] == "0" || p["ro.boot.vbmeta.device_state"]?.lowercase() == "unlocked") add("bootloader terbuka")
            if (settings["g:device_provisioned"] == "0" || settings["s:user_setup_complete"] == "0") add("setup awal belum selesai (indikasi bypass setup wizard)")
        }
        if (integrityIssues.isNotEmpty()) {
            items += LockItem(
                Check(
                    "Integritas status sistem", Severity.WARN,
                    "Sistem pernah dimodifikasi (${integrityIssues.joinToString()}). Status knox.kg.state dari dalam Android tidak sepenuhnya bisa dipercaya karena bisa dimanipulasi.",
                    Confidence.KUAT, "Cek KG STATUS langsung di Download Mode dan pastikan HP bisa di-flash/reset resmi.",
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

        val ownerCheck = when {
            !policy.readable && policy.deviceOwner == null && !knoxDoProp && !policy.deviceManaged && financedKiosk.isEmpty() -> Check(
                "Pengelola perangkat", Severity.UNKNOWN,
                "Data Device Policy Manager tidak terbaca. Tidak bisa memastikan apakah ada MDM atau Device Owner.",
                Confidence.LEMAH, "Scan ulang HP dan cek manual di Settings > Security > Device admin apps.",
            )
            policy.deviceOwnerType == 1 || financedKiosk.isNotEmpty() -> {
                val who = listOfNotNull(policy.deviceOwner).plus(financedKiosk).distinct().joinToString().ifBlank { "terdeteksi" }
                Check(
                    "Pengelola perangkat", Severity.BAD,
                    "HP ditandai Android sebagai PERANGKAT CICILAN / FINANCED ($who). Pemberi kredit bisa mengunci HP dari jarak jauh.",
                    Confidence.PASTI, "Jangan dibeli sebelum status financed device dilepas resmi oleh leasing.",
                )
            }
            policy.deviceOwner != null || knoxDoProp || policy.deviceManaged -> {
                val who = policy.deviceOwner ?: if (knoxDoProp) "Knox Device Owner" else "Device managed"
                Check(
                    "Pengelola perangkat", Severity.BAD,
                    "HP dikendalikan aplikasi $who (Device Owner). Bisa dikunci atau dihapus jarak jauh oleh perusahaan/leasing.",
                    Confidence.PASTI, "Minta pemilik/perusahaan melepas Device Owner dan hapus dari konsol MDM sebelum transaksi.",
                )
            }
            policy.orgOwnedManagedProfile -> {
                val who = nonBenignProfileOwners.joinToString { it.second }.ifBlank { "profil organisasi" }
                Check(
                    "Pengelola perangkat", Severity.BAD,
                    "HP terdaftar sebagai milik organisasi/perusahaan (COPE): $who. Bisa dikunci atau dihapus jarak jauh.",
                    Confidence.PASTI, "Jangan dibeli tanpa pelepasan resmi dari IT perusahaan.",
                )
            }
            knoxProvisioning -> Check(
                "Pengelola perangkat", Severity.WARN,
                "Proses provisioning Knox sedang berjalan (persist.sys.knox.provisioning_in_progress=1). Pastikan HP tidak sedang mendaftar ke MDM/KME.",
                Confidence.KUAT, "Selesaikan atau batalkan proses setup dengan Wi-Fi aktif lalu scan ulang.",
            )
            nonBenignProfileOwners.isNotEmpty() || (policy.hasAnyProfileOwnerFlag && policy.profileOwners.isEmpty()) -> Check(
                "Pengelola perangkat", Severity.WARN,
                if (nonBenignProfileOwners.isNotEmpty())
                    "Ada profil kerja (Work Profile) aktif yang dikelola: ${nonBenignProfileOwners.joinToString { it.second }}."
                else
                    "Sistem melaporkan adanya Profile Owner (Work Profile / profil terkelola) aktif.",
                Confidence.PASTI, "Hapus Work Profile di Settings sebelum jual-beli, lalu cek ulang setelah reset pabrik.",
            )
            nonBenignAdmins.isNotEmpty() || dpmRole.isNotEmpty() -> {
                val who = (nonBenignAdmins + dpmRole).distinct().joinToString()
                Check(
                    "Pengelola perangkat", Severity.WARN,
                    "Ada aplikasi dengan izin admin perangkat: $who. Pastikan bukan aplikasi kredit atau MDM.",
                    Confidence.KUAT, "Buka Settings > Security > Device admin apps dan cabut izin admin yang tidak dikenal.",
                )
            }
            else -> Check(
                "Pengelola perangkat", Severity.OK,
                "Tidak ada Device Owner, peran perangkat cicilan, profil kerja MDM, atau aplikasi admin pihak ketiga.",
                Confidence.KUAT,
            )
        }
        items += LockItem(ownerCheck)

        if (supervisionEnabled || supervisionRole.isNotEmpty() || supervisionPkg != null) {
            val who = (supervisionRole + listOfNotNull(supervisionPkg)).distinct().joinToString().ifBlank { "aktif" }
            items += LockItem(
                Check(
                    "Pengawasan sistem (Supervision)", Severity.WARN,
                    "Mode pengawasan sistem aktif ($who, misalnya Family Link / kontrol orang tua / pengawasan). HP tidak bisa digunakan bebas sebelum dilepas.",
                    Confidence.KUAT, "Minta pemilik/pengelola melepas pengawasan (Supervision / Family Link) sebelum transaksi.",
                ),
            )
        }

        // 5. System restrictions (Android UserManager + Samsung Knox RestrictionPolicy + ProKiosk).
        val severeRestr = severeUserRestrictions.filterKeys { it in policy.userRestrictions }.values.toMutableList()
        val warnRestr = warnUserRestrictions.filterKeys { it in policy.userRestrictions }.values.toMutableList()

        val knoxRestrictReadable = knoxRestrict.isNotBlank()
        if (knoxRestrictReadable) {
            if (parseKnoxBool(knoxRestrict, "factoryresetallowed") == false) severeRestr += "reset pabrik diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "firmwarerecoveryallowed") == false) severeRestr += "recovery firmware diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "powerOffAllowed") == false) severeRestr += "matikan daya diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "safeModeAllowed") == false) severeRestr += "safe mode diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "OTAUpgradeEnabled") == false) warnRestr += "update OTA diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "preventAdminActivation") == true) warnRestr += "aktivasi admin diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "preventAdminInstallation") == true) warnRestr += "instalasi admin diblokir (Knox)"
            if (parseKnoxBool(knoxRestrict, "allowStopSystemApp") == false) warnRestr += "hentikan app sistem diblokir (Knox)"
        }
        val proKiosk = Regex("""ProKioskManager:\s*true""", RegexOption.IGNORE_CASE).containsMatchIn(raw["knox_custom"].orEmpty())
        if (proKiosk) severeRestr += "mode Knox ProKiosk aktif"

        val restrCheck = when {
            severeRestr.isNotEmpty() -> Check(
                "Pembatasan sistem (kebijakan kunci)", Severity.BAD,
                "Kebijakan pembatasan berat aktif: ${severeRestr.distinct().joinToString()}. Ciri khas HP terkunci cicilan atau MDM.",
                Confidence.PASTI, "Jangan dibeli; kebijakan ini mencegah reset/pemakaian normal dan hanya bisa dilepas pengelolanya.",
            )
            warnRestr.isNotEmpty() -> Check(
                "Pembatasan sistem (kebijakan kunci)", Severity.WARN,
                "Ada pembatasan sistem aktif: ${warnRestr.distinct().joinToString()}. Pastikan bukan sisa kebijakan leasing/MDM.",
                Confidence.KUAT, "Cek pengaturan keamanan dan pastikan HP bisa di-reset pabrik & update software.",
            )
            policy.userReadable || knoxRestrictReadable -> Check(
                "Pembatasan sistem (kebijakan kunci)", Severity.OK,
                "Tidak ada pemblokiran reset pabrik, safe mode, tanggal/waktu, atau mode kiosk.",
                Confidence.KUAT,
            )
            else -> Check(
                "Pembatasan sistem (kebijakan kunci)", Severity.UNKNOWN,
                "Data pembatasan sistem tidak terbaca.",
                Confidence.LEMAH, "Cek manual apakah menu Reset pabrik & Software update bisa dibuka.",
            )
        }
        items += LockItem(restrCheck)

        // 6. Financing lock apps, MDM agents, and bypass tools.
        if (!packagesReadable) {
            items += LockItem(
                Check(
                    "Aplikasi pengunci & MDM", Severity.UNKNOWN,
                    "Daftar aplikasi tidak terbaca. Tidak bisa memeriksa keberadaan aplikasi kredit/MDM.",
                    Confidence.LEMAH, "Scan ulang HP.",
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
                        pkg in uninstalledSystem -> " [dihapus dari user]"
                        pkg in disabled -> " [dinonaktifkan]"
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
                    "Aplikasi pengunci & MDM", Severity.WARN,
                    "Terpasang aplikasi pengunci kredit: ${foundFinance.distinct().joinToString()}. Biasa dipakai pada HP cicilan/leasing.",
                    Confidence.KUAT, "Pastikan cicilan sudah lunas resmi dan aplikasi hilang setelah factory reset.",
                )
                foundBypass.isNotEmpty() -> Check(
                    "Aplikasi pengunci & MDM", Severity.WARN,
                    "Terpasang alat penonaktif paket/Knox: ${foundBypass.distinct().joinToString()}. Sering dipakai untuk menyembunyikan atau mem-bypass kunci cicilan.",
                    Confidence.KUAT, "Periksa alasan pemasangan dan lakukan tes factory reset dengan Wi-Fi aktif.",
                )
                foundMdm.isNotEmpty() -> Check(
                    "Aplikasi pengunci & MDM", Severity.WARN,
                    "Terpasang aplikasi MDM perusahaan: ${foundMdm.distinct().joinToString()}. Bisa untuk HP kantor atau BYOD pribadi.",
                    Confidence.LEMAH, "Pastikan HP bukan aset perusahaan dan hapus aplikasi sebelum jual-beli.",
                )
                else -> Check(
                    "Aplikasi pengunci & MDM", Severity.OK,
                    "Tidak ditemukan aplikasi pengunci kredit (PayJoy, Trustonic, NuovoPay, Samsung Finance+, Device Lock) atau agen MDM yang dikenal.",
                    Confidence.KUAT,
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
                    "Unit demo (LDU / Retail)", if (demoActive) Severity.BAD else Severity.WARN,
                    if (demoActive) "HP sedang berada dalam mode Retail Demo." else "Kode model '$model' berakhiran 'X', ciri khas Samsung Live Demo Unit (bukan unit jual normal).",
                    Confidence.KUAT, "Hindari membeli unit demo (LDU) karena biasanya tanpa IMEI resmi dan dibatasi.",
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
            if (customDns) add("Private DNS kustom ($privDnsHost)")
            if (proxy != null) add("proxy HTTP ($proxy)")
            if (vpnLockdown) add("VPN lockdown (blokir koneksi tanpa VPN)")
            else if (vpnActive) add("VPN aktif")
            else if (alwaysOnVpn != null) add("Always-on VPN ($alwaysOnVpn)")
        }
        val netCheck = when {
            airplane -> Check(
                "Verifikasi koneksi & DNS", Severity.WARN,
                "Mode pesawat aktif. Kunci finansial (Knox Guard/KME/MDM) butuh internet agar status terbarunya tersinkron.",
                Confidence.KUAT, "Matikan mode pesawat, sambungkan ke Wi-Fi/seluler tanpa VPN, tunggu 1–2 menit, lalu scan ulang.",
            )
            netReported && !hasValidatedNet -> Check(
                "Verifikasi koneksi & DNS", Severity.WARN,
                "HP tidak terhubung ke internet yang tervalidasi saat scan. HP cicilan bisa terlihat normal saat offline dan baru terkunci ketika online.",
                Confidence.KUAT, "Sambungkan ke Wi-Fi/seluler tanpa VPN/Private DNS, tunggu 1–2 menit, lalu scan ulang.",
            )
            blockers.isNotEmpty() -> Check(
                "Verifikasi koneksi & DNS", Severity.WARN,
                "Koneksi dialihkan/difilter: ${blockers.joinToString()}. Cara ini sering dipakai untuk memblokir server Knox Guard/KME agar HP cicilan tidak terkunci.",
                Confidence.KUAT, "Matikan sementara VPN, Private DNS (atur ke Off/Automatic), dan proxy, tunggu 1–2 menit, lalu scan ulang.",
            )
            hasValidatedNet -> Check(
                "Verifikasi koneksi & DNS", Severity.OK,
                "HP terhubung ke internet secara langsung (tanpa VPN, proxy, atau Private DNS kustom).",
                Confidence.KUAT,
            )
            else -> Check(
                "Verifikasi koneksi & DNS", Severity.UNKNOWN,
                "Status koneksi internet tidak terbaca saat scan.",
                Confidence.LEMAH, "Pastikan HP terhubung ke internet tanpa VPN/Private DNS lalu scan ulang.",
            )
        }
        items += LockItem(netCheck)

        // 9. FRP / reactivation lock (Google & Samsung accounts).
        val accountsOut = raw["accounts"].orEmpty()
        val accountsReadable = accountsOut.contains("Accounts:") || accountsOut.contains("Account {")
        val types = Regex("""type=([\w.]+)""").findAll(accountsOut).map { it.groupValues[1] }.toList()
        val google = types.count { it == "com.google" }
        val samsungAcc = types.count { it == "com.osp.app.signin" }
        val frpCheck = when {
            !accountsReadable -> Check(
                "Akun pemilik (FRP)", Severity.UNKNOWN,
                "Daftar akun tidak terbaca. Tidak bisa memastikan apakah akun Google/Samsung sudah logout.",
                Confidence.LEMAH, "Cek manual di Settings > Accounts / Manage accounts sebelum jual-beli.",
            )
            google + samsungAcc > 0 -> Check(
                "Akun pemilik (FRP)", Severity.WARN,
                listOfNotNull("$google akun Google".takeIf { google > 0 }, "akun Samsung".takeIf { samsungAcc > 0 }).joinToString(" dan ") +
                    " masih login. Saat jual-beli, pemilik harus logout dulu, kalau tidak HP terkunci setelah direset.",
                Confidence.PASTI, "Minta pemilik lama logout dari semua akun Google dan Samsung sebelum reset pabrik.",
            )
            else -> Check("Akun pemilik (FRP)", Severity.OK, "Tidak ada akun Google atau Samsung yang login. Aman untuk direset.", Confidence.PASTI)
        }
        items += LockItem(frpCheck, financial = false)

        // 10. SIM / carrier lock.
        val sim = p["gsm.sim.state"].orEmpty()
        val simCheck = when {
            sim.contains("NETWORK_LOCKED") || sim.contains("PERSO_LOCKED") || sim.contains("SUBSET") -> Check(
                "Kunci operator", Severity.BAD,
                "HP terkunci ke satu operator ($sim). SIM dari operator lain tidak bisa dipakai.",
                Confidence.PASTI, "Minta unlock operator resmi atau batalkan transaksi.",
            )
            sim.contains("LOADED") || sim.contains("READY") -> Check(
                "Kunci operator", Severity.OK,
                "SIM yang terpasang terbaca normal (tidak ditolak operator). Untuk memastikan bebas kunci operator, uji juga dengan SIM dari operator berbeda.",
                Confidence.LEMAH,
            )
            else -> Check("Kunci operator", Severity.UNKNOWN, "Pasang SIM untuk mengecek apakah HP terkunci operator.", Confidence.LEMAH)
        }
        items += LockItem(simCheck, core = false)

        // 11. Android 16+ Trade-in Mode FRP (optional).
        TradeIn.parse(raw["tradein"].orEmpty())?.frpLocked?.let { frp ->
            items += LockItem(
                if (frp) Check("FRP (Trade-in Mode)", Severity.WARN, "Android melaporkan kunci akun (FRP) masih aktif. HP akan minta akun pemilik lama setelah reset.", Confidence.PASTI, "Minta pemilik lama logout dari akun Google dan Samsung.")
                else Check("FRP (Trade-in Mode)", Severity.OK, "Android melaporkan kunci akun (FRP) tidak aktif.", Confidence.PASTI),
                financial = false,
            )
        }

        // 12. Honest disclosures for checks that cannot be proven over ADB alone.
        items += LockItem(
            Check(
                "Server KME / Zero-Touch / leasing", Severity.UNKNOWN,
                "Pendaftaran di server jarak jauh (Samsung KME, Google Zero-Touch, database leasing) tidak bisa dibaca lewat kabel USB tanpa reset pabrik.",
                Confidence.LEMAH, "Cek KG STATUS di Download Mode (Samsung), biarkan HP online tanpa VPN/Private DNS, lalu lakukan factory reset dengan Wi-Fi aktif sebelum menyelesaikan pembayaran.",
            ),
            core = false,
        )
        items += LockItem(
            Check(
                "Blokir IMEI (Kemenperin)", Severity.UNKNOWN,
                "Tidak bisa dicek lewat kabel. Tekan *#06# di HP, lalu cek IMEI di imei.kemenperin.go.id.",
                Confidence.LEMAH,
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
                "Belum ada blokir keras aktif, tetapi ada risiko/peringatan finansial atau bypass yang wajib diperiksa sebelum membeli."
            else
                "Tidak ditemukan blokir finansial lokal, tetapi ada akun pemilik (FRP) yang harus dilepas sebelum jual-beli."
            Severity.UNKNOWN -> "Sebagian data kunci/kebijakan tidak terbaca sehingga status bebas blokir finansial belum bisa dipastikan. Scan ulang."
            Severity.OK -> if (samsung)
                "Tidak ditemukan tanda kunci finansial, MDM, atau bypass lokal. Tetap lakukan cek Download Mode & reset pabrik online untuk kepastian penuh."
            else
                "Tidak ditemukan tanda kunci finansial atau MDM lokal. Merek non-Samsung tidak punya Knox Guard; cek manual & reset pabrik online tetap disarankan."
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
            else -> "${kgEvents.size} catatan; terakhir ${latestKg?.state} (${latestKg?.timestamp.orEmpty().ifBlank { "tanpa waktu" }})" +
                if (historicBad.isNotEmpty()) "; pernah: ${historicBad.map { it.state }.distinct().joinToString()}" else ""
        }

        return Component(
            "Kunci & finansial", "🔒", worst, summary, conf,
            linkedMapOf(
                "knox.kg.state" to (kg ?: "-"),
                "ro.boot.kg" to (p["ro.boot.kg"]?.ifBlank { null } ?: "-"),
                "ro.boot.kg.bit" to (kgBit ?: "-"),
                "Riwayat knoxguard_service" to kgHistorySummary,
                "Device owner" to (policy.deviceOwner ?: "tidak ada"),
                "Device owner type" to when (policy.deviceOwnerType) {
                    1 -> "1 (FINANCED / cicilan)"
                    0 -> "0 (DEFAULT / enterprise)"
                    -1 -> "-1 (tidak ada)"
                    null -> "-"
                    else -> policy.deviceOwnerType.toString()
                },
                "Profile owner" to (nonBenignProfileOwners.joinToString { "User ${it.first}: ${it.second}" }.ifBlank { "tidak ada" }),
                "Device admin" to (nonBenignAdmins.joinToString().ifBlank { "tidak ada" }),
                "FINANCED_DEVICE_KIOSK" to (financedKiosk.joinToString().ifBlank { "tidak ada" }),
                "Pembatasan aktif" to ((severeRestr + warnRestr).distinct().joinToString().ifBlank { if (policy.userReadable || knoxRestrictReadable) "tidak ada" else "tidak terbaca" }),
                "Private DNS" to when {
                    customDns -> "hostname ($privDnsHost)"
                    privDnsMode != null && privDnsMode != "null" -> privDnsMode
                    else -> "-"
                },
                "VPN / Lockdown" to when {
                    vpnLockdown -> "Lockdown aktif (${alwaysOnVpn ?: "ya"})"
                    vpnActive -> "VPN aktif"
                    alwaysOnVpn != null -> "Always-on ($alwaysOnVpn)"
                    else -> "tidak aktif"
                },
                "CSC / Region" to (p["ro.csc.sales_code"]?.ifBlank { null } ?: "-"),
                "Kunci layar" to if (p["sys.locksecured"] == "true") "Aktif" else "Tidak",
            ),
            checks,
        )
    }
}
