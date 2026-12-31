package io.github.sergmudrea.pkill.ui

/** Things that need an Activity (permission screens, other apps). Implemented by MainActivity. */
class UiActions(
    val requestShizuku: () -> Unit,
    val openUsageAccess: () -> Unit,
    val startDnsVpn: () -> Unit,
    val stopDnsVpn: () -> Unit,
    /** Start the built-in packet capture (own sniffer); null = all apps. */
    val pcapdroid: (String?) -> Unit,
    val stopCapture: () -> Unit,
    /** Save the capture as .pcap (opens in Wireshark). */
    val saveCapture: () -> Unit,
    val openAppSettings: (String) -> Unit,
    /** Built-in adb: start pairing and open Developer options. */
    val startAdbPairing: () -> Unit,
    val requestNotifications: () -> Unit,
    val openBatterySettings: () -> Unit,
    /** Save settings + rules to a file the user picks. */
    val exportBackup: () -> Unit,
    val importBackup: () -> Unit,
    val exportJournal: () -> Unit,
    val copyText: (String) -> Unit,
    val openUrl: (String) -> Unit,
    /** Android share sheet (Telegram, mail, …) with plain text. */
    val shareText: (String, String) -> Unit,
    val requestBluetooth: () -> Unit,
    /** Save all texts of a language as JSON (a template for translators). */
    val exportTranslation: (String) -> Unit,
    /** Pick a translation JSON file and add it as a language. */
    val importTranslation: () -> Unit,
    /** Restart the app so a new language applies everywhere. */
    val restartApp: () -> Unit,
    /** Re-applies the "no internet" list (asks for the VPN consent the first time). */
    val applyFirewall: () -> Unit,
    /** Opens a system settings screen by its intent action (falls back to the main settings). */
    val openSettings: (String) -> Unit,
    /** Asks Android to uninstall the app (the system shows its own confirmation). */
    val uninstall: (String) -> Unit,
    /** Picks an APK of this app and installs it over adb/root (gets past Play Protect's sideload block). */
    val pickApkToInstall: () -> Unit,
    /** Starts any system screen (all-files access, accessibility settings). */
    val openIntent: (android.content.Intent) -> Unit,
)
