package io.github.sergmudrea.pkill.proc

/**
 * What the phone needs to work as a phone: calls, SMS, mobile network, Wi-Fi, Bluetooth, the system UI,
 * the home screen, the keyboard, storage and the core Google/Samsung services. These are grouped as
 * "Основные" and never touched by "Очистить память".
 */
object Essentials {
    private val EXACT = setOf(
        "android", "system", "system_server", "com.android.systemui", "com.android.phone",
        "com.android.server.telecom", "com.android.providers.telephony", "com.android.providers.settings",
        "com.android.providers.media", "com.android.providers.media.module", "com.google.android.providers.media.module",
        "com.android.providers.contacts", "com.android.providers.calendar", "com.android.providers.downloads",
        "com.android.bluetooth", "com.android.nfc", "com.android.se", "com.android.shell",
        "com.android.keychain", "com.android.externalstorage", "com.android.location.fused",
        "com.android.inputdevices", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.settings", "com.android.incallui", "com.samsung.android.incallui",
        "com.google.android.gms", "com.google.android.gms.persistent", "com.google.android.gsf",
        "com.google.android.ext.services", "com.android.ext.services",
        "com.sec.imsservice", "com.sec.android.app.launcher", "com.samsung.android.honeyboard",
        "com.google.android.inputmethod.latin", "com.samsung.android.biometrics.app.setting",
        "com.samsung.android.dialer", "com.google.android.dialer", "com.samsung.android.messaging",
        "com.google.android.apps.messaging", "com.android.mms.service", "com.samsung.android.lool",
        "com.samsung.android.server.wifi.mobilewips", "com.samsung.klmsagent", "com.osp.app.signin",
        "com.samsung.android.mcfds", "com.android.vpndialogs", "com.android.proxyhandler",
        "app.revanced.android.gms", "com.mgoogle.android.gms", "org.microg.gms.droidguard",
        "com.google.android.tts", "com.samsung.SMT", "com.svox.pico",
        // our own helpers
        "moe.shizuku.privileged.api", "com.topjohnwu.magisk", "me.weishu.kernelsu", "me.bmax.apatch",
    )

    private val PREFIXES = listOf(
        "com.android.networkstack", "com.google.android.networkstack", "com.android.ims",
        "com.android.wifi", "com.google.android.wifi", "com.samsung.android.wifi",
        "com.android.cellbroadcast", "com.google.android.cellbroadcast", "com.android.carrier",
        "com.samsung.android.network", "com.sec.android.app.telephony", "com.samsung.ims",
        "com.android.telephony", "com.samsung.android.providers", "com.android.providers.",
        "com.android.bluetooth", "com.samsung.android.bluetooth", "com.android.media",
        "com.google.android.media", "com.android.nfc", "com.samsung.android.nfc",
        "com.samsung.android.svcagent", "com.samsung.android.sm", "com.samsung.android.knox",
    )

    /** Extra packages of this phone: home screen, keyboard, dialer, SMS app — set at startup. */
    @Volatile var deviceExtras: Set<String> = emptySet()

    fun isEssential(pkgOrName: String): Boolean {
        val p = pkgOrName.substringBefore(':')
        return p in EXACT || p in deviceExtras || PREFIXES.any { p.startsWith(it) }
    }
}

/** Process groups shown on the Processes tab, in display order. */
enum class ProcGroup(val ru: String, val hint: String) {
    ESSENTIAL("Основные для телефона", "связь, экран, клавиатура, сервисы — их не трогаем"),
    OPEN("Открыты сейчас", "то, что на экране"),
    SERVICE("Фоновые службы", "запустились, чтобы работать в фоне: синхронизация, музыка, слежение"),
    EVENT("Проснулись по событию", "их разбудил сигнал системы или другой программы (включение, сеть, время…)"),
    PROVIDER("Запущены другими программами", "у них попросили данные"),
    OPENED_BEFORE("Открывал раньше", "ты их запускал, теперь висят в памяти"),
    OTHER("Прочие в фоне", "причина запуска неизвестна"),
    SYSTEM("Системные службы", "служебные программы Android и производителя"),
    NATIVE("Системные демоны", "программы без значка: работают на уровне системы"),
    KERNEL("Ядро", "потоки ядра Linux"),
}

object Grouping {
    fun group(p: ProcInfo, start: StartEvent?): ProcGroup = when {
        p.kind == ProcKind.KERNEL -> ProcGroup.KERNEL
        Essentials.isEssential(p.name) || (p.kind == ProcKind.NATIVE && p.uid in 0..2999 && Essentials.isEssential(p.comm)) -> ProcGroup.ESSENTIAL
        p.kind == ProcKind.NATIVE -> ProcGroup.NATIVE
        p.kind == ProcKind.SYSTEM_APP -> ProcGroup.SYSTEM
        p.foreground -> ProcGroup.OPEN
        else -> byStart(start?.type, p.amState)
    }

    /** Uses ActivityManager's start reason; falls back to keywords in its current state line. */
    fun byStart(type: String?, am: String?): ProcGroup {
        val t = type?.lowercase().orEmpty()
        val s = am?.lowercase().orEmpty()
        return when {
            "service" in t -> ProcGroup.SERVICE
            "broadcast" in t -> ProcGroup.EVENT
            "provider" in t -> ProcGroup.PROVIDER
            "activity" in t -> ProcGroup.OPENED_BEFORE
            "fgs" in s || "svc" in s || "service" in s -> ProcGroup.SERVICE
            "prov" in s || "prcp" in s -> ProcGroup.PROVIDER
            "act" in s || "recent" in s -> ProcGroup.OPENED_BEFORE
            else -> ProcGroup.OTHER
        }
    }
}
