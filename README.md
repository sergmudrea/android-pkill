# android-pkill

**A process firewall and watchdog for Android.** It shows every running process, including hidden ones, how much memory each one uses, where it connects on the internet and **who started it**. You can close any of them and set a rule for the future: **start automatically / ask / deny**. A passive watcher records everything that happens on the phone and starts at boot. With the optional root module it starts **before Android itself**.

It works **without root**: a built-in adb client pairs with the phone over Wireless debugging (no PC, no Shizuku). With root it does everything.

🇷🇺 Русская версия: [README.ru.md](README.ru.md)

- Android 6.0 and newer (minSdk 23, targetSdk 35), old and new phones, arm64 and armv7
- English by default; Russian built in; any other language from a plain JSON file ([Translations](#translations))
- About 6 MB, no ads, no trackers, no internet access except a site-name lookup you tap yourself

---

## Contents

1. [Install](#install)
2. [First start: the setup wizard](#first-start-the-setup-wizard)
3. [Access levels: root, built-in adb, Shizuku, none](#access-levels)
4. [The screen, tab by tab](#the-screen-tab-by-tab)
5. [Monitor: passive and active mode](#monitor-passive-and-active-mode)
6. [Rules](#rules)
7. [Free memory (🧹)](#free-memory)
8. [Network: connections, packets, traffic, DNS](#network)
9. [Journal and the Bluetooth/audio log](#journal)
10. [Settings, section by section](#settings-section-by-section)
11. [Maintenance and troubleshooting](#maintenance-and-troubleshooting)
12. [Device owner mode (optional)](#device-owner-mode)
13. [Early-start root module](#early-start-root-module)
14. [Translations](#translations)
15. [What it can do at each access level](#what-it-can-do-at-each-access-level)
16. [Honest limitations](#honest-limitations)
17. [Safety of the tool itself](#safety-of-the-tool-itself)
18. [Building from source](#building-from-source)

---

## Install

1. Open [Releases](../../releases) and download **`android-pkill.apk`**. The optional **`android-pkill-magisk.zip`** is the root module.
2. Open the APK on the phone and allow installing from this source.
3. Updates: download the new APK and install it **over** the old one. Settings, rules and pairing stay.

> Every release since 1.0.0 is signed with the same key, so updates install over each other. If an older build (0.9.3 or earlier) is installed, Android says *"conflicts with another package"*. Save a backup (Settings → 8. Maintenance → Save backup), uninstall the old app once, install the new one and restore the backup.

## First start: the setup wizard

The wizard has 5 steps. You can skip it and run it again later: Settings → **8. Maintenance → Setup wizard**.

1. **Welcome and language.** Pick English, Русский or a language you imported. The app restarts in that language.
2. **System access.**
   - Have root (Magisk / KernelSU / APatch)? Tap **Check** and allow the request.
   - No root? Tap **Pair**. Developer options open. If they are missing: Settings → About phone → Software information → tap **Build number** 7 times. Then turn on **Wireless debugging** → **Pair device with pairing code**, pull down the notification shade and type the 6 digits into the android-pkill notification. This is done once; after that the app reconnects by itself, also after a reboot (Wi-Fi must be on).
   - You can skip this step: the no-root mode still works with fewer features.
3. **Permissions.**
   - **Usage access** lets the app see programs without root. With the built-in adb it is granted automatically.
   - **Notifications** carry the "Allow / Deny" buttons and the monitor status.
   - **Unrestricted battery** keeps Android/Samsung from putting the monitor to sleep.
   - If the Usage access switch is grey with *"Controlled by restricted setting"*: Settings → Apps → android-pkill → ⋮ (top right) → **Allow restricted settings** → confirm. If that item is missing, turn off Samsung **Auto Blocker** (Security and privacy).
4. **How it works.** Choose passive (recommended to start) or active mode and turn the monitor on.
5. **Done.** A short map of where things are.

## Access levels

Since Android 7 a normal app can see only its own processes. To see the rest, android-pkill needs system access. It picks the best one automatically (Settings → 1. System access → **Auto**: root → Shizuku → built-in adb).

| Level | How to get it | What you get |
|---|---|---|
| **Root** | Magisk / KernelSU / APatch | Everything: kill any PID, freeze/unfreeze, exact connections per PID, tcpdump, boot-time module |
| **Built-in adb** | Pair once over Wireless debugging (Android 11+) | Almost everything: full process list, who started it, memory, connections per app, close apps, rules, strict mode. Not possible: signals to other apps' PIDs (closing uses force-stop instead), freezing |
| **Shizuku** | If you already use Shizuku | Same level as the built-in adb |
| **None** | Nothing to set up | No-root mode: which apps ran and for how long, traffic per app, DNS log, packet sniffer |

**Why no root button?** An app cannot give itself root. Root needs an unlocked bootloader (this wipes the phone; on Samsung it permanently trips Knox). The built-in adb gives most of the power without that.

**Android 10 and older:** pairing with a code needs Android 11+. On older phones run `adb tcpip 5555` once from a PC, then tap **Connect**.

## The screen, tab by tab

At the top: the app name, the current access, the **Monitor** switch, the **✓** icon (what works, with "Fix" buttons; it turns ⚠ when something needs attention) and the **?** icon (plain-language help). Each tab has a short hint at the top; hide it with **Got it** or turn all hints off in Settings → 7. Appearance.

### Processes

Every running program.

- **Filters:** Hidden / background · Suspicious (red, ⚠) · Apps · Native · Kernel · All.
- **Sorting:** risk · memory · network · name.
- **Search:** name, package, command line or PID.
- **Reveal (deep)** compares three views of the system (`ps`, reading `/proc`, probing every PID) to find processes hidden by rootkits, and checks for fileless starts (`memfd`), deleted executables, binaries started from writable folders, disguised names, daemonized app processes and root processes spawned by apps.
- **Groups** (tap a header to collapse it):
  - *Essential for the phone*: calls, screen, keyboard, services; left alone.
  - *Open now*: what is on the screen.
  - *Background services*: sync, music, tracking.
  - *Woken by an event*: boot, network, time and other broadcasts.
  - *Started by other apps*: another app asked them for data.
  - *Opened earlier*: you opened them; now they sit in memory.
  - *Other background*, *System services*, *System daemons*, *Kernel*.
- Each row shows the app name, package, memory and **why it started** ("start: service …", "event …", "data request …").

**Tap a row** to open its card:

- Command, executable, ActivityManager state, memory (RSS).
- **Who started it and who keeps it:** parent chain, start reason with the component, apps bound to its services, broadcasts that woke it (event ← sender).
- **Memory in detail:** Pss (its real share), Swap, Java and native heaps.
- **Network:** traffic of its uid, open sockets with local → remote address and state. Tap an address to look up the host name.
- **Packets:** capture this app with the built-in sniffer (no root); with root, a 15-second tcpdump view or a 60-second pcap.
- **Actions:**
  - with root: *Ask to close* (SIGTERM), *Kill now* (SIGKILL), *Freeze* (SIGSTOP), *Unfreeze* (SIGCONT);
  - without root: *Unload from background* (`am kill`) and *Close app* (`am force-stop`, the same as "Force stop" in system settings);
  - *Disable app* (`pm disable-user`: gone from the launcher until enabled again), *Suspend completely* (device owner mode).
- **Start rule** for this app and the **Strict** switch.

### Task manager (first tab)

The first bottom tab has the same tabs as Windows Task Manager, in a scrollable row at the top:

| Tab | What it shows |
|---|---|
| **Processes** | The grouped process list described above |
| **Performance** | Live graphs for the last 3 minutes, updated every 2 s, only while the tab is open: CPU load and per-core frequency (load needs adb/root), memory and zRAM swap, network speed down/up, storage, battery (level, temperature, current), device and uptime |
| **App history** | Screen time, traffic and last use per app for 1, 7 or 30 days (usage access) |
| **Startup** | Apps that start by themselves, with the "Block autostart" switch (same as Apps → Autostart) |
| **Users** | Android users and profiles (owner, work profile, Secure Folder, guest) with their processes and memory |
| **Details** | Every process in one flat table: PID, name, user (u0_a123, system, root…), state, memory. Tap a column header to sort |
| **Services** | Running app services (with PID, foreground/started/bound, a Stop button) and Android's own init services (running/stopped) |

### Apps

- **Installed:** every app, filters *Yours / System / Disabled / All*, search, sort by name, recent update or running first. ● marks running apps. Tap an app: version, where it came from (Google Play, preinstalled, APK file), install and update dates, state and memory, autostart triggers, *Block autostart*, *Why does it come back?*, start rule, and the buttons *Close app*, *App info*, *Disable/Enable*, *Uninstall* (Android asks for confirmation).
- **Autostart:** apps that can start without you, with what wakes them (phone boot, unlock, charger, push messages, network, Bluetooth, SMS, time change, other apps installed…) and a switch to block it. Blocking stops background work and waking by events (appops RUN_ANY_IN_BACKGROUND + the *restricted* standby bucket; with root also the boot receivers). Messengers and email then arrive late: block only what you do not need in the background.
- **Rules:** the rules list (it used to be its own bottom tab).

### Apps that come back after closing

Some apps come back seconds after you close them. That is not the app failing to close: Android starts a new process (with a new PID) because something in the system needs it. android-pkill now checks this after every *Free memory* and *Close app*: it waits 3 seconds, refreshes, and lists the apps that came back with the reason:

- default contactless payment app (NFC), accessibility service, notification access, current keyboard, always-on VPN, voice assistant, autofill, device administrator, live wallpaper, persistent system app;
- other processes holding its services (for example `com.android.nfc` or `system_server`);
- a foreground service, push messages from Google services.

Each reason has a **Change** button that opens the right system settings screen. Such apps get the mark **↻ comes back by itself** and are unticked in the next cleaning list, so you do not waste battery closing them again and again.

**Phantom rows.** A row is a snapshot from the last refresh. If a process exits in between, its card says so and the list refreshes. With root, a signal is never sent to a PID before checking that it still belongs to the same program.

### Network, Journal, Rules, Settings

Described in their own sections below.

## Monitor: passive and active mode

Turn it on with the switch at the top. It runs as a small foreground service, starts by itself at boot (even before the first unlock) and uses almost no battery: one long-running `logcat` reader on the events buffer, no polling.

- **Passive** (default): only watches and records. The journal notes what active mode *would* have done, so you can look first.
- **Active:** carries out your rules on every process start.

Tip: live in passive mode for a week, look at the journal, hand out rules from it with one tap, then switch to active.

Without system access the monitor falls back to Android's usage events (which apps came to the foreground) and switches to the full mode by itself once access appears.

## Rules

Rules tab, or the **Rule** button in a process card or a journal entry.

| Rule | What happens on start |
|---|---|
| **Start automatically** | Allowed and recorded |
| **Ask** | With root the process is frozen at once (SIGSTOP); without root the app is stopped. A notification asks: *Allow once* / *Always* / *Deny forever*. Swiping it away denies now. No answer in N seconds → the timeout policy (default: deny) |
| **Deny** | Closed at once (`kill -9` with root, `am force-stop` otherwise) |

**Strict** (for "deny"): also blocks background work and autostart: `appops RUN_ANY_IN_BACKGROUND ignore`, `RUN_IN_BACKGROUND ignore` and the *restricted* standby bucket (like Samsung's "deep sleep"). With root it also disables the app's boot receivers. Everything strict does is undone when you change the rule.

**Rule keys:** `com.foo` = all processes of the package · `com.foo:push` = one process · `xmrig` (no dots) = a native binary (root only).

**Defaults** (Settings → 3): the policy for apps without a rule, "leave system services alone" (uid < 10000 only by an explicit rule), how long to wait for an answer to "Ask" and what to do without one.

## Free memory

The **🧹 Free memory** button on the Processes tab closes every app except:

- what the phone needs: launcher, keyboard, dialer, SMS, calls, system UI, Google/Samsung services, text-to-speech engines;
- apps on your **never touch** list (📌 in the cleaning window, or Settings → Free memory);
- optionally: apps that are playing, navigating or calling (active foreground service), and apps with the "start automatically" rule.

Before closing it shows the list with the memory each app uses; untick what to keep. Optional extras: also close system helper programs, and afterwards drop the background process cache (`am kill-all`).

Without access, Android 14+ does not allow closing other apps at all; the button then explains how to connect the built-in adb.

## Network

Four modes on the Network tab.

- **connections:** who is connected to whom right now (TCP/UDP, IPv4/IPv6). With root: exact per PID; with adb: per app (uid). Filters: external / listening / all. Tap an address to look up the host name.
- **packets:** the **built-in sniffer**, no root needed. It runs through a local VPN (key icon in the status bar).
  - Pick one app or all apps and tap **Start capture**.
  - You see flows: app, site name (from DNS answers, TLS SNI or the HTTP Host header), bytes up and down, packets.
  - Tap a flow to see every packet with a hex dump.
  - **Save .pcap** makes a file for Wireshark on a computer.
  - HTTPS is encrypted: you see *where* and *how much*, not *what*. IPv6 and ping are not captured. Only one VPN can run at a time.
- **traffic:** how much each app downloaded and uploaded in 24 hours (Wi-Fi + mobile).
- **DNS:** which domains each app looks up and which IPs it gets. Turn it on with the button; it raises a local VPN that carries only DNS queries. If "Private DNS" is set to a specific server, queries bypass it: set Private DNS to "Automatic".

## Journal

Everything that happened, newest first. Filters: all · starts · deaths/crashes · screens/notifications · network/DNS · **Bluetooth/audio** · decisions. Tap an entry with an app to give it a rule. **Boot** shows what the root module saw during startup.

What can be recorded (choose in Settings → 5. Journal): process and service starts; exits, kills by the system, crashes, ANRs; opened screens, screen on/off, lock/unlock, notifications; new network connections; DNS queries; the system security log (device owner); Bluetooth and audio events. Rule decisions are always recorded. Up to 50–2000 entries are kept.

### Bluetooth/audio log

Grant the Bluetooth permission (✓ → **Bluetooth permission** → Allow) and keep the monitor on. The journal then records, with exact times:

- headphones connected / disconnected, link up / **LINK LOST**;
- Bluetooth audio started / **INTERRUPTED**, codec changes;
- audio moved from headphones to the speaker, audio outputs added or gone;
- how many players are active;
- for link events: which Wi-Fi band was in use (2.4 GHz with its channel, 5 GHz, off).

How to read it after a dropout:

- *"Bluetooth audio INTERRUPTED"* or *"LINK LOST"* next to *"Wi-Fi 2.4 GHz"*: the cause is radio sharing. Bluetooth and 2.4 GHz Wi-Fi use one antenna. Connect to a 5 GHz network.
- Sound vanished but nothing was recorded: short radio losses that Android does not report. Also radio: in Developer options set **Bluetooth audio codec** to AAC or SBC (for LDAC: *Optimized for connection*), keep the phone closer, try **Disable Bluetooth A2DP hardware offload** and reboot, turn off **Bluetooth LE Audio** if an update turned it on.
- Sound stopped and a text-to-speech engine or a reader app *exited / was killed* at that time: the app was closed. Put it on the never-touch list and set its battery to unrestricted. TTS engines are already treated as essential.

## Settings, section by section

| Section | What is inside |
|---|---|
| **Language · Язык** | App language (English, Русский, phone language, imported languages); restart button; export English texts, export the current language, load a translation, remove an imported one |
| **1. System access** | Auto / root only / Shizuku only / built-in adb only; check access; Pair, Connect, Forget pairing; Allow Shizuku |
| **2. Monitor** | On/off; passive or active; native program sweep interval (root) |
| **3. Default rules** | Policy for apps without a rule; leave system services alone; how long to wait for "Ask"; what to do without an answer |
| **4. Network** | DNS log; record new connections in the journal; how often to check them; Network tab refresh interval |
| **5. Journal** | What to record (categories); entries to keep; save to file; clear; boot log (root module) |
| **6. Process list** | Filter and sort on open; show kernel threads; group; expand all groups |
| **Free memory** | Leave playing/navigating/calling apps alone; leave "start automatically" apps alone; also close system helpers; drop the background cache afterwards; the never-touch list |
| **7. Appearance** | Theme (system / light / dark); colors from wallpaper (Android 12+); text size; which tab opens first; tab hints |
| **8. Maintenance** | Check that everything works; battery settings; save backup / restore; action log (send, show, clear); diagnostics; updates; setup wizard; reset settings |
| **9. Extra** | Device owner mode; early-start root module status |

## Maintenance and troubleshooting

- **First step for any problem:** tap **✓** at the top. Each ⚠ line has a **Fix** button (usage access, notifications, battery, monitor, Bluetooth permission, DNS log).
- **Samsung puts background apps to sleep.** ✓ → *Unrestricted battery* → Remove restriction. Also: Device care → Battery → Background usage limits → **Never sleeping apps** → add android-pkill.
- **Action log.** Settings → 8. Maintenance → Action log → **Send**. It records every button you pressed, every command with its result and timing, every error and crash. Send it to the developer when something does not work.
- **Backup.** *Save backup* writes all settings and rules into one JSON file; *Restore* reads it back, also on another phone.
- **Diagnostics.** Device, firmware, access, rules count, journal state, intervals; with a Copy button.
- **"Conflicts with another package" when installing.** See [Install](#install).
- **Built-in adb does not reconnect after a reboot.** Wi-Fi must be on. The app turns Wireless debugging back on by itself when it has the permission; if not, open Wireless debugging once and tap Connect.

## Device owner mode

Optional, in Settings → 9. Extra. The corporate app mode (MDM). Without root it gives Android's own system logs: every process start (with the APK hash), every adb command, every DNS query and connection of every app, and full suspension of an app so it cannot start at all.

How to turn it on:

1. Have adb access (built-in adb, Shizuku or root).
2. Android allows setting an owner only when the phone has **no accounts**. In Settings → Accounts temporarily remove Google, Samsung and the others.
3. Tap **Set as device owner**, then add the accounts back.

Good to know: Knox is not tripped; warranty and Samsung Pay are not affected. While the mode is on, android-pkill cannot be uninstalled the usual way: tap **Remove** first (or factory reset). Android delivers the logs in batches: network logs as they build up, process logs about every couple of hours.

## Early-start root module

`android-pkill-magisk.zip`, installed from Magisk / KernelSU / APatch → Modules, then reboot.

- Starts at the `post-fs-data` stage, before zygote, while Android is not up yet.
- Until boot completes it records every new process into `/data/adb/pkill/boot.log` every second.
- Kills processes from the deny list at once (the app syncs its "deny" rules to `/data/adb/pkill/deny.list`).
- After boot it writes system events into `events.log`, rotated at 2 × 256 KB.
- Uses only shell built-ins in its loop, about 1 MB of memory.
- View it in the app: Journal → **Boot**.

**Bootloop protection:** init, zygote, system_server, surfaceflinger, vold and other critical processes are never killed. If a deny rule still breaks boot, boot into Magisk safe mode (hold Volume Down) or create `/data/adb/pkill/disable`.

## Translations

Every text of the app (about 690 strings) lives in plain JSON files:

- built in: [`app/src/main/assets/i18n/en.json`](app/src/main/assets/i18n/en.json) (English, the main language and the fallback) and [`ru.json`](app/src/main/assets/i18n/ru.json) (Russian);
- added by you: imported in the app, stored privately on the phone.

The format:

```json
{
 "_language": "Deutsch",
 "_code": "de",
 "app.001": "Prozesse",
 "vm.016": "Geschlossene Apps: {0}. Frei ≈ {1}",
 "model.012": "%.1f GB"
}
```

Rules for translators:

- Translate only the **values**. Keep every **key** unchanged.
- Keep placeholders exactly: `{0}`, `{1}`, … are replaced with numbers, names or sizes. You may move them inside the sentence. `%.1f` is a number format; keep it too.
- `\n` is a line break.
- `_language` is the name shown in the language list. `_code` is a language code like `de`, `es`, `pt-br`.
- Any key you leave out is shown in English, so a partial translation works.

Add a language **in the app** (no rebuild):

1. Settings → **Language · Язык** → **Export English texts**. Save the file.
2. Translate the values in any text editor.
3. Settings → Language → **Load translation** → pick the file.
4. Pick the new language and tap **Restart now**.

The screen shows how many texts are still untranslated. To improve the built-in Russian, export the current language, edit it and load it back with a new `_code`, or open a pull request.

Add a language **to the app for everyone:** put `xx.json` into `app/src/main/assets/i18n/` and open a pull request. A unit test checks that every built-in file has the same keys and placeholders as `en.json`.

For developers: in Kotlin a text is `tr("key", arg0, arg1)`; `I18n` loads the files at startup, before anything else runs. Changing the language restarts the app so every text, including notifications and enums, switches at once.

## What it can do at each access level

| | root | built-in adb / Shizuku | no access |
|---|:-:|:-:|:-:|
| Full process list (`ps` / `/proc`, `dumpsys activity lru`) | ✅ | ✅ | apps that ran (usage) |
| **Memory** per process: RSS in the list; Pss / Swap / heaps in the card | ✅ | ✅ (others' Pss: root only) | — |
| **Who started it**: parent chain, start reason, bound clients, waking broadcasts | ✅ | ✅ | — |
| **Connections**: TCP/UDP, IPv4/IPv6 | ✅ exact per PID | ✅ per app (uid) | — |
| **Traffic** per app | ✅ | ✅ | ✅ |
| **Packets without root**: built-in sniffer, flows with host names, hex, .pcap | ✅ | ✅ | ✅ |
| Packet capture by process (tcpdump) | ✅ (tcpdump needed) | — | — |
| **DNS log** | ✅ | ✅ | ✅ |
| **Deep reveal**: hidden processes, memfd, deleted binaries, disguises | ✅ | partly | — |
| Kill / SIGTERM / freeze / unfreeze any PID | ✅ | own uid only | — |
| Close app (force-stop), unload from background, disable app, strict mode | ✅ | ✅ | system app page only |
| **Free memory** | ✅ | ✅ | not on Android 14+ |
| Passive journal: starts, deaths, crashes, ANRs, screens, notifications, connections | ✅ | ✅ | foreground apps only |
| Bluetooth/audio journal | ✅ | ✅ | ✅ |
| Start at boot before unlock (Direct Boot) | ✅ | ✅ (adb reconnects over Wi-Fi) | ✅ |
| Early-start module before zygote | ✅ | — | — |
| "Ask": the process waits for your decision | frozen (SIGSTOP) | app stopped; "allow" lets the next start through | — |

## Honest limitations

- A start is caught **as it happens**, not before. With root the process is frozen within milliseconds, but it is born. Blocking *before* the start needs a hook in `system_server` (a planned LSPosed module).
- Without root, signals to other apps' processes are not allowed; the app closes them the system way (force-stop) instead.
- HTTPS content is encrypted: the sniffer shows where and how much, not what.
- On Android 10+ per-uid traffic comes from `dumpsys netstats` (a summary per period), not from live kernel counters.
- "Who started it" from broadcasts is best effort: the `dumpsys` format changes between Android versions.
- Short Bluetooth radio losses are not reported by Android, so the audio journal cannot show them.

## Safety of the tool itself

- Package and process names come from the system and can be forged by malware (for example a process named `x;reboot`). Before any name goes into a shell command it is checked against `[A-Za-z0-9._:@-]`, IP addresses against `[0-9a-f:.]`. If the check fails, the action is refused.
- The app uses the network only for a reverse-DNS lookup of an address you tapped. The sniffer and DNS log run entirely on the phone.
- The adb key is stored in the app's private device-protected storage. **Forget pairing** removes it; you can also revoke it in Wireless debugging → Paired devices.
- Releases are signed with one fixed key kept in GitHub Actions secrets, never in the repository.

## Building from source

```bash
gradle assembleRelease      # Gradle 8.10+, JDK 17, Android SDK 35; R8 shrinking on
gradle testDebugUnitTest    # parsers (ps, /proc, /proc/net, netstats, logcat), rules, packets, translations
```

Kotlin, Jetpack Compose (Material 3), minSdk 23, targetSdk 35. Libraries: libadb-android (built-in adb), Conscrypt (TLS for pairing), Shizuku API.

CI (GitHub Actions) runs the tests, builds the APKs and the Magisk module, and publishes a release for every version. To sign with your own fixed key, add two repository secrets: `PKILL_KEYSTORE_B64` (the keystore in base64) and `PKILL_KEYSTORE_PASSWORD`. Without them the build uses a throwaway debug key.

## Roadmap

- [ ] LSPosed module: block before start (hook `ProcessList.startProcessLocked`)
- [ ] Rule profiles (home / work / night)
- [ ] Import the root module's boot log into the main journal
- [ ] More built-in languages: send a JSON file

## License

MIT
