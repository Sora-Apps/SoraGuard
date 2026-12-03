package com.soraguard.app.util

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

enum class DeviceOem {
    SAMSUNG,
    XIAOMI,
    OPPO_ONEPLUS_REALME,
    HUAWEI_HONOR,
    VIVO,
    GOOGLE_PIXEL,
    MOTOROLA,
    TCL,
    AMAZON_FIRE_TV,
    OTHER
}

data class PrivateDnsStatus(
    val isStrictHostnameConflict: Boolean,
    val hostname: String?
)

/**
 * Cross-OEM & multi-form-factor compatibility layer ensuring SoraGuard works reliably across
 * Smartphones, Tablets, Amazon Fire TV Sticks (Fire OS 7/8), and Google TV / Android TV (e.g. TCL 55C7L)
 * from Android 8 (API 26) through Android 15+ (API 35+).
 */
object OemCompatibilityHelper {

    fun isTelevision(context: Context): Boolean {
        val uiMode = runCatching {
            context.getSystemService(UiModeManager::class.java)?.currentModeType
        }.getOrNull()
        if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) return true
        val pm = context.packageManager
        if (runCatching { pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }.getOrDefault(false)) return true
        @Suppress("DEPRECATION")
        if (runCatching { pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION) }.getOrDefault(false)) return true
        if (runCatching { pm.hasSystemFeature("amazon.hardware.fire_tv") }.getOrDefault(false)) return true
        return isAmazonFireTv()
    }

    fun isAmazonFireTv(): Boolean {
        val m = Build.MANUFACTURER.lowercase()
        val model = Build.MODEL.uppercase()
        return m.contains("amazon") && (model.startsWith("AFT") || model.contains("FIRE TV"))
    }

    fun hasBatteryOptimizationSettings(context: Context): Boolean {
        val pm = context.packageManager
        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
        if (runCatching { pm.resolveActivity(direct, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull() != null) {
            return true
        }
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        return runCatching { pm.resolveActivity(list, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull() != null
    }

    fun detectOem(): DeviceOem {
        val m = Build.MANUFACTURER.lowercase()
        val b = Build.BRAND.lowercase()
        if (isAmazonFireTv()) return DeviceOem.AMAZON_FIRE_TV
        return when {
            m.contains("samsung") || b.contains("samsung") -> DeviceOem.SAMSUNG
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") || b.contains("poco") -> DeviceOem.XIAOMI
            m.contains("oneplus") || m.contains("oppo") || m.contains("realme") || m.contains("oplus") -> DeviceOem.OPPO_ONEPLUS_REALME
            m.contains("huawei") || m.contains("honor") -> DeviceOem.HUAWEI_HONOR
            m.contains("vivo") || m.contains("iqoo") -> DeviceOem.VIVO
            m.contains("google") -> DeviceOem.GOOGLE_PIXEL
            m.contains("motorola") -> DeviceOem.MOTOROLA
            m.contains("tcl") || b.contains("tcl") || m.contains("alcatel") -> DeviceOem.TCL
            else -> DeviceOem.OTHER
        }
    }

    fun friendlyOemName(): String = when (detectOem()) {
        DeviceOem.SAMSUNG -> "Samsung (One UI)"
        DeviceOem.XIAOMI -> "Xiaomi / Redmi / POCO"
        DeviceOem.OPPO_ONEPLUS_REALME -> "OnePlus / OPPO / Realme"
        DeviceOem.HUAWEI_HONOR -> "Huawei / Honor"
        DeviceOem.VIVO -> "Vivo / iQOO"
        DeviceOem.GOOGLE_PIXEL -> "Google Pixel"
        DeviceOem.MOTOROLA -> "Motorola"
        DeviceOem.TCL -> "TCL (Google TV)"
        DeviceOem.AMAZON_FIRE_TV -> "Amazon Fire TV"
        DeviceOem.OTHER -> Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
    }

    fun caInstallInstructionsForDevice(): String = when (detectOem()) {
        DeviceOem.SAMSUNG -> tr(
            "1. Tippe unten auf „Sicherheitseinstellungen öffnen“\n" +
                "2. Wähle „Andere Sicherheitseinstellungen“ → „Vom Gerätespeicher installieren“\n" +
                "3. Tippe auf „CA-Zertifikat“ → „Trotzdem installieren“\n" +
                "4. Wähle im Ordner „Downloads“ die Datei SoraGuard_Root_CA.crt",
            "1. Tap \"Open security settings\" below\n" +
                "2. Select \"Other security settings\" → \"Install from device storage\"\n" +
                "3. Tap \"CA certificate\" → \"Install anyway\"\n" +
                "4. Choose SoraGuard_Root_CA.crt from your \"Downloads\" folder"
        )
        DeviceOem.XIAOMI -> tr(
            "1. Öffne Sicherheitseinstellungen (Passwörter & Sicherheit → Datenschutz)\n" +
                "2. Tippe auf „Verschlüsselung & Anmeldedaten“ → „Zertifikat installieren“\n" +
                "3. Wähle „CA-Zertifikat“ → „Trotzdem installieren“\n" +
                "4. Wähle im Ordner „Downloads“ die Datei SoraGuard_Root_CA.crt",
            "1. Open Security settings (Passwords & security → Privacy)\n" +
                "2. Tap \"Encryption & credentials\" → \"Install a certificate\"\n" +
                "3. Choose \"CA certificate\" → \"Install anyway\"\n" +
                "4. Select SoraGuard_Root_CA.crt from your \"Downloads\" folder"
        )
        DeviceOem.OPPO_ONEPLUS_REALME -> tr(
            "1. Öffne Sicherheitseinstellungen (Passwort & Sicherheit → Systemsicherheit)\n" +
                "2. Wähle „Anmeldedaten-Speicher“ → „Vom Gerätespeicher installieren“\n" +
                "3. Wähle „CA-Zertifikat“ → „Trotzdem installieren“\n" +
                "4. Wähle im Ordner „Downloads“ die Datei SoraGuard_Root_CA.crt",
            "1. Open Security settings (Password & security → System security)\n" +
                "2. Select \"Credential storage\" → \"Install from device storage\"\n" +
                "3. Choose \"CA certificate\" → \"Install anyway\"\n" +
                "4. Select SoraGuard_Root_CA.crt from your \"Downloads\" folder"
        )
        DeviceOem.HUAWEI_HONOR -> tr(
            "1. Öffne Sicherheitseinstellungen → „Weitere Einstellungen“\n" +
                "2. Tippe auf „Verschlüsselung und Anmeldedaten“ → „Vom Speicher installieren“\n" +
                "3. Wähle „CA-Zertifikat“ und bestätige\n" +
                "4. Wähle im Ordner „Downloads“ die Datei SoraGuard_Root_CA.crt",
            "1. Open Security settings → \"More settings\"\n" +
                "2. Tap \"Encryption and credentials\" → \"Install from storage\"\n" +
                "3. Select \"CA certificate\" and confirm\n" +
                "4. Choose SoraGuard_Root_CA.crt from your \"Downloads\" folder"
        )
        else -> tr(
            "1. Tippe unten auf „Sicherheitseinstellungen öffnen“\n" +
                "2. Wähle „Weitere Sicherheitseinstellungen“ → „Verschlüsselung & Anmeldedaten“ → „Zertifikat installieren“\n" +
                "3. Tippe auf „CA-Zertifikat“ → „Trotzdem installieren“\n" +
                "4. Wähle im Ordner „Downloads“ die Datei SoraGuard_Root_CA.crt",
            "1. Tap \"Open security settings\" below\n" +
                "2. Go to \"More security settings\" → \"Encryption & credentials\" → \"Install a certificate\"\n" +
                "3. Tap \"CA certificate\" → \"Install anyway\"\n" +
                "4. Select SoraGuard_Root_CA.crt from your \"Downloads\" folder"
        )
    }

    /**
     * Resolves an OEM-specific Autostart / Background Launch settings screen if present on this device.
     */
    fun resolveOemAutoStartIntent(context: Context): Intent? {
        val candidates = listOf(
            // Xiaomi / Redmi / POCO (MIUI / HyperOS)
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            // Huawei / Honor (EMUI / MagicOS)
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")),
            Intent().setComponent(ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            // Oppo / OnePlus / Realme (ColorOS / OxygenOS)
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")),
            // Vivo / iQOO
            Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
            // TCL Google TV Safety Guard / TV Guard (e.g. TCL 55C7L)
            Intent().setComponent(ComponentName("com.tcl.guard", "com.tcl.guard.MainActivity")),
            Intent().setComponent(ComponentName("com.tcl.tvweishi", "com.tcl.tvweishi.MainActivity"))
        )
        val pm = context.packageManager
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull()
            val actInfo = resolved?.activityInfo
            if (actInfo != null && actInfo.exported && actInfo.permission == null) return intent
        }
        // Fallback: TCL Safety Guard launcher intent if installed
        for (pkg in listOf("com.tcl.guard", "com.tcl.tvweishi")) {
            val launch = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                return launch
            }
        }
        return null
    }

    fun safeOpenAppNotificationSettings(context: Context) {
        val primary = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra("app_package", context.packageName)
            putExtra("app_uid", context.applicationInfo.uid)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, primary)) return
        safeOpenAppDetailsSettings(context)
    }

    fun safeOpenAppDetailsSettings(context: Context) {
        val details = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        tryStartActivity(context, details)
    }

    fun safeOpenSecuritySettings(context: Context) {
        val sec = Intent(Settings.ACTION_SECURITY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (tryStartActivity(context, sec)) return
        val fallback = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        tryStartActivity(context, fallback)
    }

    fun safeOpenVpnSettings(context: Context) {
        val vpn = Intent(Settings.ACTION_VPN_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (tryStartActivity(context, vpn)) return
        val wireless = Intent(Settings.ACTION_WIRELESS_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        if (tryStartActivity(context, wireless)) return
        tryStartActivity(context, Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    /**
     * Detects whether Android's system-wide "Private DNS" is set to a strict custom hostname
     * (e.g. dns.google / one.one.one.one), which causes Android 9+ to bypass local VPN DNS filtering.
     */
    fun detectPrivateDnsStatus(context: Context): PrivateDnsStatus {
        return runCatching {
            val cr = context.contentResolver
            val mode = Settings.Global.getString(cr, "private_dns_mode")?.trim()?.lowercase().orEmpty()
            val specifier = Settings.Global.getString(cr, "private_dns_specifier")?.trim()?.takeIf { it.isNotEmpty() }
            val conflict = mode == "hostname" && !specifier.isNullOrBlank()
            PrivateDnsStatus(
                isStrictHostnameConflict = conflict,
                hostname = if (conflict) specifier else null
            )
        }.getOrDefault(PrivateDnsStatus(false, null))
    }

    fun safeOpenPrivateDnsSettings(context: Context) {
        val candidates = listOf(
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent("android.settings.NETWORK_OPERATOR_SETTINGS"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStartActivity(context, intent)) return
        }
    }

    /**
     * Reads the SHA-256 fingerprint of the APK's signing certificate for transparent display in About SoraGuard.
     */
    @Suppress("DEPRECATION")
    fun getAppSigningFingerprintShort(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val sigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (sigBytes == null) return@runCatching "—"
            formatSha256Short(sigBytes)
        }.getOrDefault("—")
    }

    fun formatSha256Short(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.take(8).joinToString(":") { "%02X".format(it) }
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Dynamically discovers ALL Telephony, SMS, MMS, RCS, IMS, VoWiFi (EPDG), Carrier & eSIM
     * packages installed on ANY Android smartphone (Samsung, Pixel, Xiaomi, OnePlus, Oppo,
     * Huawei, Honor, Motorola, Sony, Vivo, MediaTek, Qualcomm) so messaging & calling NEVER break.
     */
    fun discoverSystemBypassPackages(context: Context): Set<String> {
        val result = LinkedHashSet<String>(STATIC_SYSTEM_BYPASS_PACKAGES)
        result.add(context.packageName)

        // 1. Always exclude whichever default SMS / Messages app the user chose on ANY OEM
        runCatching {
            Telephony.Sms.getDefaultSmsPackage(context)?.takeIf { it.isNotBlank() }?.let { result.add(it) }
        }

        // 2. Always exclude the default Phone / Dialer app
        runCatching {
            val tm = context.getSystemService(TelecomManager::class.java)
            tm?.defaultDialerPackage?.takeIf { it.isNotBlank() }?.let { result.add(it) }
        }

        // 3. Dynamically scan system-installed packages for IMS, RCS, EPDG, VoWiFi, MMS, Carrier & eSIM
        runCatching {
            val pm = context.packageManager
            val installed = pm.getInstalledApplications(0)
            for (info in installed) {
                val isSystem = (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                if (!isSystem) continue
                val pkg = info.packageName.lowercase()
                if (isEssentialCarrierOrMessagingPackage(pkg)) {
                    result.add(info.packageName)
                }
            }
        }
        return result
    }

    fun isEssentialCarrierOrMessagingPackage(packageNameLower: String): Boolean {
        return packageNameLower.contains(".ims") ||
            packageNameLower.endsWith("ims") ||
            packageNameLower.contains(".epdg") ||
            packageNameLower.contains(".iwlan") ||
            packageNameLower.contains(".vowifi") ||
            packageNameLower.contains(".wfc") ||
            packageNameLower.contains(".wfo") ||
            packageNameLower.contains(".rcs") ||
            packageNameLower.contains(".mms") ||
            packageNameLower.contains(".messaging") ||
            packageNameLower.contains(".telephony") ||
            packageNameLower.contains(".telecom") ||
            packageNameLower.contains(".carrier") ||
            packageNameLower.contains(".euicc") ||
            packageNameLower.contains(".lpa") ||
            packageNameLower.contains(".esim") ||
            packageNameLower.contains(".mdx") ||
            packageNameLower.contains(".smartmirroring") ||
            packageNameLower.contains(".synergy") ||
            packageNameLower == "com.microsoft.appmanager"
    }

    private val STATIC_SYSTEM_BYPASS_PACKAGES = listOf(
        // AOSP / Google / Pixel
        "com.google.android.apps.messaging",
        "com.google.android.ims",
        "com.google.android.dialer",
        "com.google.android.euicc",
        "com.google.android.apps.carrier.carrierwifi",
        "com.google.android.projection.gearhead",
        "com.google.android.wearable.app",
        "com.android.messaging",
        "com.android.mms",
        "com.android.mms.service",
        "com.android.phone",
        "com.android.providers.telephony",
        "com.android.carrierconfig",
        "com.android.carrierdefaultapp",
        "com.android.server.telecom",
        // Samsung
        "com.samsung.android.messaging",
        "com.samsung.rcs",
        "com.sec.imsservice",
        "com.sec.epdg",
        "com.samsung.ims.smk",
        "com.samsung.advp.imssettings",
        "com.samsung.android.app.telephonyui",
        "com.samsung.android.lpa",
        // Xiaomi / Redmi / POCO (MIUI / HyperOS)
        "com.miui.mms",
        "com.xiaomi.xmsf",
        "com.xiaomi.ims",
        // OnePlus / OPPO / Realme (ColorOS / OxygenOS)
        "com.oplus.mms",
        "com.coloros.mms",
        "com.oplus.ims",
        // Huawei / Honor (EMUI / MagicOS)
        "com.huawei.ims",
        "com.hihonor.mms",
        "com.huawei.mms",
        // PC Link / Link to Windows / Screen Mirroring / Companion across OEMs
        "com.microsoft.appmanager",
        "com.samsung.android.mdx",
        "com.samsung.android.mdx.kit",
        "com.samsung.android.mdx.quickboard",
        "com.samsung.android.smartmirroring",
        "com.motorola.mobiledesktop",
        "com.miui.mishare.connectivity",
        "com.heytap.synergy",
        "com.oplus.synergy",
        // Android System Package Installer & Play Protect / OEM Security Verifiers
        // (never route system APK installation or verification traffic through local proxy)
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.google.android.verifier",
        "com.samsung.android.sm.devicesecurity",
        // Google TV / Android TV Cast & Fire OS OTA/System Shell (never disrupt Chromecast or TV system updates)
        "com.google.android.apps.mediashell",
        "com.amazon.device.software.ota",
        "com.amazon.device.software.ota.override",
        // Qualcomm & MediaTek Radio / IMS stacks
        "com.qualcomm.qti.ims",
        "org.codeaurora.ims",
        "com.mediatek.ims",
        "com.mediatek.wfo.impl",
        "com.shannon.imsservice"
    )
}
