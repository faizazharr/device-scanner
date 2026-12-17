import java.time.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FinancialLockTest {
    @BeforeTest fun useIndonesian() { I18n.current = Lang.ID }
    @AfterTest fun restoreEnglish() { I18n.current = Lang.EN }
    private val cleanSamsungProps = mapOf(
        "ro.product.manufacturer" to "samsung",
        "ro.product.model" to "SM-A528B",
        "ro.build.version.sdk" to "34",
        "ro.config.knox" to "v30",
        "ro.boot.warranty_bit" to "0",
        "ro.boot.verifiedbootstate" to "green",
        "ro.boot.flash.locked" to "1",
        "knox.kg.state" to "Completed",
        "ro.boot.kg" to "0x4",
        "ro.boot.kg.bit" to "00",
        "ro.csc.sales_code" to "XID",
        "gsm.sim.state" to "LOADED",
        "persist.sys.knox.device_owner" to "false",
        "persist.sys.knox.provisioning_in_progress" to "0",
    )

    private val cleanSamsungRaw = mapOf(
        "device_policy" to """
            Current Device Policy Manager state:
              Enabled Device Admins (User 0, provisioningState: 0):
                com.samsung.android.kgclient/.agent.KGDeviceAdminReceiver:
                  uid=10070
                mPasswordOwner=-1
              Device Owner Type: -1
        """.trimIndent(),
        "owners" to "no owners\n",
        "roles" to "FINANCED_DEVICE_KIOSK=,\nSYSTEM_SUPERVISION=,\nDEVICE_POLICY_MANAGEMENT_ROLE_HOLDER=,\n",
        "users" to """
            Users:
              UserInfo{0:USER:4c13} serialNo=0 isPrimary=true
                Has profile owner: false
                Restrictions:
                  none
                Device policy restrictions:
                  null
                Effective restrictions:
                  none
            Device properties:
              Device policy global restrictions:
                null
              Guest restrictions:
                no_sms
                no_config_wifi
              Device managed: false
            User types (8 types):
                mDefaultRestrictions:
                    no_factory_reset
        """.trimIndent(),
        "packages" to """
            package:com.samsung.android.kgclient
            package:com.sec.enterprise.knox.cloudmdm.smdms
            package:com.samsung.klmsagent
            package:com.samsung.android.knox.kpecore
            package:com.samsung.android.mdm
            package:com.wssyncmldm
            package:com.sec.android.soagent
            package:com.google.android.devicelockcontroller
        """.trimIndent(),
        "packages_all" to """
            package:com.samsung.android.kgclient
            package:com.sec.enterprise.knox.cloudmdm.smdms
            package:com.samsung.klmsagent
            package:com.samsung.android.knox.kpecore
            package:com.samsung.android.mdm
            package:com.wssyncmldm
            package:com.sec.android.soagent
            package:com.google.android.devicelockcontroller
            package:com.samsung.android.knox.zt.framework
        """.trimIndent(),
        "packages_disabled" to """
            package:com.google.android.devicelockcontroller
            package:com.samsung.android.knox.zt.framework
        """.trimIndent(),
        "knoxguard" to """
            KG.KnoxGuardSeService state:
            2026-12-16 17:34:32 : [android.intent.action.BOOT_COMPLETED] kgState : Completed | isNetworkConnected : true
        """.trimIndent(),
        "knox_restrict" to """
            [Admin Info : {10070=com.samsung.android.kgclient}]
               allowStopSystemApp: true
               usbDebuggingEnabled: true
               powerOffAllowed: true
               firmwarerecoveryallowed: true
               preventAdminInstallation: false
               preventAdminActivation: false
               factoryresetallowed: true
               allowDeveloperMode: true
               OTAUpgradeEnabled: true
        """.trimIndent(),
        "knox_custom" to "  ProKioskManager: false\n",
        "lock_settings" to """
            g:private_dns_mode=opportunistic
            g:private_dns_specifier=1dot1dot1dot1.cloudflare-dns.com
            g:airplane_mode_on=0
            g:device_provisioned=1
            g:device_demo_mode=null
            s:user_setup_complete=1
            s:always_on_vpn_app=null
            s:always_on_vpn_lockdown=null
        """.trimIndent(),
        "net_online" to "Active default network: 136\n  NetworkAgentInfo{network{136} nc{[INTERNET&TRUSTED&NOT_VPN&VALIDATED]}}",
        "accounts" to "  Accounts: 0\n",
    )

    private fun scan(props: Map<String, String> = cleanSamsungProps, raw: Map<String, String> = cleanSamsungRaw) =
        ScanResult(emptyMap(), props, emptyMap(), raw, null)

    @Test fun cleanSamsungIsOkAndNeverPasti() {
        val c = FinancialLock.component(scan())
        assertEquals(Severity.OK, c.severity)
        assertEquals(Confidence.KUAT, c.confidence)
        assertFalse(FinancialLock.hasFinancialRisk(c))
        assertTrue(c.checks.any { it.name.contains("KME") && it.severity == Severity.UNKNOWN })
    }

    @Test fun cleanNonSamsungIsOkWithWeakConfidenceAndIgnoresDisabledStub() {
        val props = mapOf(
            "ro.product.manufacturer" to "Google",
            "ro.product.model" to "Pixel 9",
            "ro.build.version.sdk" to "35",
        )
        val raw = mapOf(
            "device_policy" to "Current Device Policy Manager state:\n  Enabled Device Admins (User 0, provisioningState: 0):\n  Device Owner Type: -1",
            "owners" to "",
            "roles" to "FINANCED_DEVICE_KIOSK=,\nSYSTEM_SUPERVISION=,\nDEVICE_POLICY_MANAGEMENT_ROLE_HOLDER=,\n",
            "users" to cleanSamsungRaw.getValue("users"),
            "packages" to "package:com.android.devicelockcontroller\npackage:com.google.android.gms",
            "packages_all" to "package:com.android.devicelockcontroller\npackage:com.google.android.gms",
            "packages_disabled" to "package:com.android.devicelockcontroller",
            "lock_settings" to "g:private_dns_mode=null\ng:airplane_mode_on=0\ng:device_provisioned=1\ns:user_setup_complete=1",
            "net_online" to cleanSamsungRaw.getValue("net_online"),
            "accounts" to "  Accounts: 0",
        )
        val c = FinancialLock.component(scan(props, raw))
        assertEquals(Severity.OK, c.severity)
        assertEquals(Confidence.LEMAH, c.confidence)
    }

    @Test fun emptyOrUnreadableDevicePolicyIsUnknownNotOk() {
        val empty = FinancialLock.component(ScanResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), null))
        assertEquals(Severity.UNKNOWN, empty.severity)

        val missingDp = FinancialLock.component(scan(raw = cleanSamsungRaw + ("device_policy" to "")))
        assertEquals(Severity.UNKNOWN, missingDp.severity)
        assertEquals(Severity.UNKNOWN, missingDp.checks.first { it.name == "Pengelola perangkat" }.severity)
    }

    @Test fun prenormalCheckingCompletingWarnAndBlockGreenVerdict() {
        for (state in listOf("Prenormal", "Checking", "Completing", "Normal")) {
            val c = FinancialLock.component(scan(props = cleanSamsungProps + ("knox.kg.state" to state)))
            assertEquals(Severity.WARN, c.severity, "Expected WARN for KG state $state")
            assertTrue(FinancialLock.hasFinancialRisk(c), "Expected financial risk for KG state $state")
        }
    }

    @Test fun badKgStatesAreBad() {
        for (state in listOf("Active", "Locked", "Blink", "Blinking", "Pending", "Activating", "Broken", "Error")) {
            val c = FinancialLock.component(scan(props = cleanSamsungProps + ("knox.kg.state" to state)))
            assertEquals(Severity.BAD, c.severity, "Expected BAD for KG state $state")
        }
    }

    @Test fun knoxGuardLogMismatchAndHistoryDetected() {
        val mismatch = FinancialLock.component(scan(raw = cleanSamsungRaw + ("knoxguard" to "2026-12-16 17:34:32 : kgState : Active | isNetworkConnected : true")))
        assertEquals(Severity.BAD, mismatch.severity)

        val history = FinancialLock.component(scan(raw = cleanSamsungRaw + ("knoxguard" to """
            2026-01-10 10:00:00 : kgState : Locked | isNetworkConnected : true
            2026-12-16 17:34:32 : kgState : Completed | isNetworkConnected : true
        """.trimIndent())))
        assertEquals(Severity.WARN, history.severity)
        assertTrue(history.checks.any { it.name == "Riwayat Knox Guard" && it.text.contains("Locked") })
    }

    @Test fun disabledOrUninstalledKgClientIsBadBypass() {
        val disabled = FinancialLock.component(scan(raw = cleanSamsungRaw + ("packages_disabled" to "package:com.samsung.android.kgclient")))
        assertEquals(Severity.BAD, disabled.severity)

        val uninstalled = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "packages" to cleanSamsungRaw.getValue("packages").replace("package:com.samsung.android.kgclient\n", "")
        )))
        assertEquals(Severity.BAD, uninstalled.severity)

        val otaDisabled = FinancialLock.component(scan(raw = cleanSamsungRaw + ("packages_disabled" to "package:com.wssyncmldm")))
        assertEquals(Severity.WARN, otaDisabled.severity)
    }

    @Test fun kgBitNonZeroWarnsEvenWhenCompleted() {
        val c = FinancialLock.component(scan(props = cleanSamsungProps + ("ro.boot.kg.bit" to "01")))
        assertEquals(Severity.WARN, c.severity)
    }

    @Test fun financedDeviceOwnerAndKioskRoleAreBad() {
        val byType = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "device_policy" to "Current Device Policy Manager state:\n  Device Owner:\n    admin=ComponentInfo{com.payjoy.access/.Admin}\n  Device Owner Type: 1"
        )))
        assertEquals(Severity.BAD, byType.severity)
        assertTrue(byType.summary.contains("FINANCED"))

        val byRole = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "roles" to "FINANCED_DEVICE_KIOSK=com.trustonic.telecoms.standard.dpc,\nSYSTEM_SUPERVISION=,\nDEVICE_POLICY_MANAGEMENT_ROLE_HOLDER=,"
        )))
        assertEquals(Severity.BAD, byRole.severity)
        assertTrue(byRole.summary.contains("com.trustonic.telecoms.standard.dpc"))
    }

    @Test fun profileOwnerAndOrgOwnedAndMultiUserAdmins() {
        val orgOwned = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "device_policy" to "Current Device Policy Manager state:\n  Profile Owner (User 10):\n    admin=ComponentInfo{com.microsoft.windowsintune.companyportal/.Admin}\n    isOrganizationOwnedDevice=true\n  Device Owner Type: -1"
        )))
        assertEquals(Severity.BAD, orgOwned.severity)

        val secureFolder = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "device_policy" to "Current Device Policy Manager state:\n  Profile Owner (User 150):\n    admin=ComponentInfo{com.samsung.knox.securefolder/.Admin}\n    isOrganizationOwnedDevice=false\n  Device Owner Type: -1"
        )))
        assertEquals(Severity.OK, secureFolder.severity)

        val multiUserAdmin = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "device_policy" to """
                Current Device Policy Manager state:
                  Enabled Device Admins (User 0, provisioningState: 0):
                    com.samsung.android.kgclient/.Admin:
                      uid=10070
                  Enabled Device Admins (User 10, provisioningState: 0):
                    com.hidden.lender/.Admin:
                      uid=1010001
                  Device Owner Type: -1
            """.trimIndent()
        )))
        assertEquals(Severity.WARN, multiUserAdmin.severity)
        assertTrue(multiUserAdmin.checks.any { it.text.contains("com.hidden.lender") })
    }

    @Test fun userAndKnoxRestrictionsAndProKiosk() {
        val noReset = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "users" to "Users:\n  UserInfo{0:USER:4c13}\n    Effective restrictions:\n      no_factory_reset\n      no_config_date_time\nDevice properties:\n  Device managed: false"
        )))
        assertEquals(Severity.BAD, noReset.severity)

        val knoxNoReset = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "knox_restrict" to "[Admin Info : {10070=com.samsung.android.kgclient}]\n   factoryresetallowed: false\n"
        )))
        assertEquals(Severity.BAD, knoxNoReset.severity)

        val proKiosk = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "knox_custom" to "  ProKioskManager: true\n"
        )))
        assertEquals(Severity.BAD, proKiosk.severity)
    }

    @Test fun financeAppsAndBypassToolsDetected() {
        val trustonic = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "packages" to cleanSamsungRaw.getValue("packages") + "\npackage:com.trustonic.telecoms.standard.dlc"
        )))
        assertEquals(Severity.WARN, trustonic.severity)
        assertTrue(trustonic.checks.any { it.text.contains("Trustonic Telecoms") })

        val tee = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "packages" to cleanSamsungRaw.getValue("packages") + "\npackage:com.trustonic.tuiservice"
        )))
        assertEquals(Severity.OK, tee.severity)

        val shield = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "packages" to cleanSamsungRaw.getValue("packages") + "\npackage:com.rrivenllc.shieldx"
        )))
        assertEquals(Severity.WARN, shield.severity)
    }

    @Test fun networkBlockersAndOfflineWarn() {
        val customDns = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "lock_settings" to "g:private_dns_mode=hostname\ng:private_dns_specifier=dns.adguard.com\ng:airplane_mode_on=0\ng:device_provisioned=1\ns:user_setup_complete=1"
        )))
        assertEquals(Severity.WARN, customDns.severity)

        val offline = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "net_online" to "Active default network: null\n"
        )))
        assertEquals(Severity.WARN, offline.severity)

        val setupIncomplete = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "lock_settings" to "g:private_dns_mode=off\ng:airplane_mode_on=0\ng:device_provisioned=0\ns:user_setup_complete=0"
        )))
        assertEquals(Severity.WARN, setupIncomplete.severity)
    }

    @Test fun lduModelAndDemoModeFlagged() {
        val ldu = FinancialLock.component(scan(props = cleanSamsungProps + ("ro.product.model" to "SM-S928X")))
        assertEquals(Severity.WARN, ldu.severity)

        val demo = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "lock_settings" to cleanSamsungRaw.getValue("lock_settings").replace("g:device_demo_mode=null", "g:device_demo_mode=1")
        )))
        assertEquals(Severity.BAD, demo.severity)
    }

    @Test fun screeningReportReflectsFinancialWarningAndIncludesActionInHtml() {
        val r = ScanResult(
            emptyMap(),
            cleanSamsungProps + mapOf("ril.rfcal_date" to "2022.01.27", "ro.build.version.security_patch" to "2026-10-01", "knox.kg.state" to "Prenormal"),
            mapOf("health" to "2", "mSavedBatteryAsoc" to "90", "LLB CAL" to "20220127"),
            cleanSamsungRaw, null,
        )
        val s = ScreeningReport.build(r, LocalDateTime.of(2026, 12, 17, 10, 0))
        assertEquals(Severity.WARN, s.verdictSeverity)
        assertTrue(s.verdict.contains("finansial", ignoreCase = true))
        val html = ScreeningReport.html(s)
        assertTrue(html.contains("Tindakan:"))
        assertTrue(s.manualChecks.any { it.contains("Download Mode") })
    }

    @Test fun frpOnlyIsNotFlaggedAsFinancialRisk() {
        val c = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "accounts" to "  Accounts: 2\n    Account {name=REDACTED, type=com.google}\n    Account {name=REDACTED, type=com.osp.app.signin}"
        )))
        assertEquals(Severity.WARN, c.severity)
        assertFalse(FinancialLock.hasFinancialRisk(c))
        assertTrue(c.summary.contains("FRP"))
    }

    @Test fun listOwnersFallbackAndSupervisionDetected() {
        val fromCmd = FinancialLock.component(scan(raw = cleanSamsungRaw + mapOf(
            "device_policy" to "",
            "owners" to "Device Owner:\n  admin=ComponentInfo{com.payjoy.access/.Admin}\n",
        )))
        assertEquals(Severity.BAD, fromCmd.severity)
        assertTrue(fromCmd.summary.contains("com.payjoy.access"))

        val supervised = FinancialLock.component(scan(raw = cleanSamsungRaw + (
            "supervision" to "    supervisionEnabled: true\n    supervisionAppPackage: com.google.android.gms.supervision\n"
        )))
        assertEquals(Severity.WARN, supervised.severity)
        assertTrue(supervised.checks.any { it.name.contains("Supervision") })
    }
}
