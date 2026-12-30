package io.github.sergmudrea.pkill.ui

/** Things that need an Activity (permission screens, other apps). Implemented by MainActivity. */
class UiActions(
    val requestShizuku: () -> Unit,
    val openUsageAccess: () -> Unit,
    val startDnsVpn: () -> Unit,
    val stopDnsVpn: () -> Unit,
    /** Full packet capture without root via PCAPdroid; null = all apps. */
    val pcapdroid: (String?) -> Unit,
    val openAppSettings: (String) -> Unit,
    /** Built-in adb: start pairing and open Developer options. */
    val startAdbPairing: () -> Unit,
)
