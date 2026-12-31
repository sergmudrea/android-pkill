# android-pkill

**[English](#english)** · **[Русский](#русский)**

---

## Where to get it

- **GitHub releases** — `android-pkill.apk` (standard) and `android-pkill-full.apk` (with auto-tap).
- **IzzyOnDroid / F-Droid / Google Play** — being submitted. Store texts and images: `fastlane/metadata/android/`; submission notes: `docs/store/`; privacy policy: `PRIVACY.md`.

## English

**A process firewall and watchdog for Android.** It shows every running process, including hidden ones, how much memory each one uses, where it connects on the internet and **who started it**. You can close any of them and set a rule for the future: **start automatically / ask / deny**. A passive watcher records everything that happens on the phone and starts at boot. With the optional root module it starts **before Android itself**.

It works **without root**: a built-in adb client pairs with the phone over Wireless debugging (no PC, no Shizuku). With root it does everything.


- Android 6.0 and newer (minSdk 23, targetSdk 35), old and new phones, arm64 and armv7
- English by default; Russian built in; any other language from a plain JSON file ([Translations](#translations))
- About 6 MB, no ads, no trackers, no internet access except a site-name lookup you tap yourself

---

### Contents

1. [Install](#install)
2. [First start: the setup wizard](#first-start-the-setup-wizard)
3. [Access levels: root, built-in adb, Shizuku, none](#access-levels)
4. [The screen, tab by tab](#the-screen-tab-by-tab): [Home](#home), [Freeze](#freeze-like-hail), [No internet](#no-internet-for-an-app-like-netguard--pcapdroids-firewall), [LSPosed](#lsposed-module-block-before-start-like-thanox), [Task manager](#task-manager-tasks-tab), [Apps](#apps), [Apps that come back after closing](#apps-that-come-back-after-closing)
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

### Install

1. Open [Releases](../../releases) and download **`android-pkill.apk`**. The optional **`android-pkill-magisk.zip`** is the root module.
2. Open the APK on the phone and allow installing from this source.
3. Updates: download the new APK and install it **over** the old one. Settings, rules and pairing stay.

> Every release since 1.0.0 is signed with the same key, so updates install over each other. If an older build (0.9.3 or earlier) is installed, Android says *"conflicts with another package"*. Save a backup (Settings → 8. Maintenance → Save backup), uninstall the old app once, install the new one and restore the backup.

### First start: the setup wizard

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

### Access levels

Since Android 7 a normal app can see only its own processes. To see the rest, android-pkill needs system access. It picks the best one automatically (Settings → 1. System access → **Auto**: root → Shizuku → built-in adb).

| Level | How to get it | What you get |
|---|---|---|
| **Root** | Magisk / KernelSU / APatch | Everything: kill any PID, freeze/unfreeze, exact connections per PID, tcpdump, boot-time module |
| **Built-in adb** | Pair once over Wireless debugging (Android 11+) | Almost everything: full process list, who started it, memory, connections per app, close apps, rules, strict mode. Not possible: signals to other apps' PIDs (closing uses force-stop instead), freezing |
| **Shizuku** | If you already use Shizuku | Same level as the built-in adb |
| **None** | Nothing to set up | No-root mode: which apps ran and for how long, traffic per app, DNS log, packet sniffer |

**Why no root button?** An app cannot give itself root. Root needs an unlocked bootloader (this wipes the phone; on Samsung it permanently trips Knox). The built-in adb gives most of the power without that.

**Android 10 and older:** pairing with a code needs Android 11+. On older phones run `adb tcpip 5555` once from a PC, then tap **Connect**.

### The screen, tab by tab

Five tabs at the bottom: **Home** · **Apps** (Installed, Autostart, Frozen, Rules) · **Tasks** (the task manager with Windows-style tabs) · **Network** · **Settings**. The bell icon at the top opens the **Journal** from any tab; Back returns to Home.

At the top: the app name, the current access, the **Monitor** switch, the **✓** icon (what works, with "Fix" buttons; it turns ⚠ when something needs attention) and the **?** icon (plain-language help). Each tab has a short hint at the top; hide it with **Got it** or turn all hints off in Settings → 7. Appearance.

#### Processes (Task manager → Processes)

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

#### Home

The first screen, in plain words:

- **Protection status:** *Full control* (root), *Extended mode* (built-in adb) or *Basic mode* (tap to connect adb). The **Guard** switch turns the monitor on and off.
- **Phone health:** four round gauges for memory, CPU, battery (with temperature) and storage. Green is fine, orange is busy, red needs attention. A warning appears when the battery is hot.
- **Speed up:** the big button. It closes the apps you are not using (the same as *Free memory*).
- **Using the most now:** the top 5 apps by memory and CPU, with their icons and a **Close** button.
- **Needs attention:** suspicious processes, apps that come back after closing, something to fix, apps without internet, frozen apps. Each line opens the right place.
- **Quick actions:** *What starts by itself*, *Freeze / unfreeze*, *Block internet*, *What happened*.
- **Latest events:** the last five journal entries.

#### Simple view and expert mode

By default the app shows only what a normal person needs: app names and icons, memory, CPU, why an app started. **Settings → Expert mode** adds the technical parts: process numbers (PID/UID), system and kernel processes, the *Users*, *Details* and *Services* tabs and the deep scan.

#### Freeze (like Hail)

**Freeze** puts an app to sleep completely: it cannot start by itself or be opened, its notifications are hidden and its icon turns grey. Nothing is deleted; **Unfreeze** brings it back at once. It uses Android's own *suspend* (`pm suspend`), with adb, root or device owner.

- In an app's card: the **Freeze** switch.
- **Apps → Frozen:** what is frozen now, and the **freeze list**.
- The freeze list is frozen or unfrozen in one go: from **Home → Freeze / unfreeze** or from the **Quick Settings tile** (pull the shade down twice → edit → add *Freeze apps*).

#### No internet for an app (like NetGuard / PCAPdroid's firewall)

The **No internet** switch in an app's card cuts that app off the network, without root. android-pkill starts a local VPN that only the blocked apps go through and drops their packets, so other apps are not slowed down at all. The list is at the top of the **Network** tab with an *Allow internet* button for each app, and it stays after a reboot. Android allows one VPN at a time, so blocking stops the DNS log and the packet capture while it runs.

#### Batch actions (like App Manager)

In **Apps → Installed**, press and hold an app to start picking. Tap more apps, then use the bar at the top: *Close app*, *Freeze*, *Unfreeze*, *Block autostart*, *No internet*, *Allow internet*, *Add to the freeze list*.

#### CPU per process (like TaskManager / Pensum)

Every refresh compares how much CPU time each process used since the previous one (from `/proc/<pid>/stat`). The share of the whole CPU is shown in the process list, on Home and in *Details*; sort by **CPU** to find what heats the phone.

#### LSPosed module: block before start (like Thanox)

android-pkill is also an LSPosed (Xposed) module. Inside the system it hooks the method that creates every app process (`ProcessList.startProcessLocked` on Android 10+, `ActivityManagerService.startProcessLocked` before). An app with the rule **deny** is then not started at all in the background: no process is born, nothing has to be killed afterwards, and the start is written to the journal as *blocked (LSPosed)*.

- **Needs root:** Magisk or KernelSU with Zygisk and LSPosed. In LSPosed enable the android-pkill module, tick **System Framework** and **android-pkill**, reboot. Without root this is impossible: LSPatch can patch single apps but not the system.
- **Settings → 9. Extra → LSPosed module** shows whether it is active and has two switches: *Block background starts* and *Also when I open them*. If the second one is off, you can still open a denied app yourself.
- System uids and key apps (system UI, phone, settings, Google Play services, keyboards, the launcher) are never blocked.

#### Task manager (Tasks tab)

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

#### Apps

- **Installed:** every app, filters *Yours / System / Disabled / All*, search, sort by name, recent update or running first. ● marks running apps. Tap an app: version, where it came from (Google Play, preinstalled, APK file), install and update dates, state and memory, autostart triggers, *Block autostart*, *Why does it come back?*, start rule, and the buttons *Close app*, *App info*, *Disable/Enable*, *Uninstall* (Android asks for confirmation).
- **Autostart:** apps that can start without you, with what wakes them (phone boot, unlock, charger, push messages, network, Bluetooth, SMS, time change, other apps installed…) and a switch to block it. Blocking stops background work and waking by events (appops RUN_ANY_IN_BACKGROUND + the *restricted* standby bucket; with root also the boot receivers). Messengers and email then arrive late: block only what you do not need in the background.
- **Rules:** the rules list (it used to be its own bottom tab).

#### Apps that come back after closing

Some apps come back seconds after you close them. That is not the app failing to close: Android starts a new process (with a new PID) because something in the system needs it. android-pkill now checks this after every *Free memory* and *Close app*: it waits 3 seconds, refreshes, and lists the apps that came back with the reason:

- default contactless payment app (NFC), accessibility service, notification access, current keyboard, always-on VPN, voice assistant, autofill, device administrator, live wallpaper, persistent system app;
- other processes holding its services (for example `com.android.nfc` or `system_server`);
- a foreground service, push messages from Google services.

Each reason has a **Change** button that opens the right system settings screen. Such apps get the mark **↻ comes back by itself** and are unticked in the next cleaning list, so you do not waste battery closing them again and again.

**Phantom rows.** A row is a snapshot from the last refresh. If a process exits in between, its card says so and the list refreshes. With root, a signal is never sent to a PID before checking that it still belongs to the same program.

#### Network, Journal, Rules, Settings

Described in their own sections below.

### Phone memory: RAM and storage (like SD Maid / WinDirStat)

Home → **RAM: who uses it** or **Storage: folders and files**.

- **RAM** — how much is used of the total, and every app with a bar: the biggest one fills the whole bar, the others in proportion (256 MB = full bar, 130 MB ≈ half). Tiles above show the same at a glance. Tap an app to close it.
- **Folders** — the whole shared storage weighed, WinDirStat style: tiles whose area is the folder's or file's size, and a list with size bars and percentages. Tap a folder to open it, Back to go up, hold to delete. Colours show the type: photos, video, audio, documents, archives, APK.
- **Big** — files over 50 MB, biggest first, tick and delete.
- **Copies** — files with exactly the same content (same size → same start and end → same SHA-256). One copy of each group always stays (DCIM/Camera first, else the oldest).
- **Clean** — app caches (with adb: Android clears all at once; without: auto-tap presses "Clear cache"), leftovers of removed apps in Android/data, media, obb (data/obb need adb), and apps by size (app / data / cache).

Needs "All files access" (granted by itself when adb is connected). Nothing leaves the phone. Deleting asks first; files do not go to a recycle bin. Moving apps to an SD card is not offered: Android no longer supports it on most phones.

### Without adb and without Wi-Fi

- **Auto-tap** (Settings → Access): an accessibility service that opens App info and presses "Force stop" → "OK" (or "Storage" → "Clear cache") for the apps you picked — the trick SD Maid and Greenify use. It only presses buttons whose text exactly matches the system's own labels, only on the screen that shows that app's name, only during a job you started, with a "Stop" button on top. "Close", "Speed up" and batch "Close" use it when there is no adb. If adb was paired once, the app turns the service on by itself; otherwise enable it in Accessibility (Samsung: App info → ⋮ → Allow restricted settings first).
- **Two APKs.** `android-pkill.apk` has no auto-tap and installs like any APK. `android-pkill-full.apk` adds auto-tap; Google Play Protect blocks installing apps with an accessibility service from a browser or file manager ("App blocked to protect your device"), but not installs over adb. So install the full one from inside the app: Settings → Access → **Install APK over adb**, pick the downloaded file. Or pause Play Protect for that install. Both have the same key and install over each other.
- **Keep adb working without Wi-Fi** (Settings → Access, under Wireless debugging): while on Wi-Fi, one switch does what `adb tcpip 5555` does from a PC; the app then connects to itself on 127.0.0.1:5555 and adb keeps working with Wi-Fi off until the phone restarts. After a restart connect to Wi-Fi once and it is switched back on. While it is on, other devices in the network could ask to connect — Android asks you every time.

Why ordinary "boosters" do nothing on Android 14+: the system call they use can only close the caller's own processes now.

### Monitor: passive and active mode

Turn it on with the switch at the top. It runs as a small foreground service, starts by itself at boot (even before the first unlock) and uses almost no battery: one long-running `logcat` reader on the events buffer, no polling.

- **Passive** (default): only watches and records. The journal notes what active mode *would* have done, so you can look first.
- **Active:** carries out your rules on every process start.

Tip: live in passive mode for a week, look at the journal, hand out rules from it with one tap, then switch to active.

Without system access the monitor falls back to Android's usage events (which apps came to the foreground) and switches to the full mode by itself once access appears.

### Rules

Apps → **Rules**, the rule chips in an app card, or the **Rule** button in a process card or a journal entry.

| Rule | What happens on start |
|---|---|
| **Start automatically** | Allowed and recorded |
| **Ask** | With root the process is frozen at once (SIGSTOP); without root the app is stopped. A notification asks: *Allow once* / *Always* / *Deny forever*. Swiping it away denies now. No answer in N seconds → the timeout policy (default: deny) |
| **Deny** | Closed at once (`kill -9` with root, `am force-stop` otherwise) |

**Strict** (for "deny"): also blocks background work and autostart: `appops RUN_ANY_IN_BACKGROUND ignore`, `RUN_IN_BACKGROUND ignore` and the *restricted* standby bucket (like Samsung's "deep sleep"). With root it also disables the app's boot receivers. Everything strict does is undone when you change the rule.

**Rule keys:** `com.foo` = all processes of the package · `com.foo:push` = one process · `xmrig` (no dots) = a native binary (root only).

**Defaults** (Settings → 3): the policy for apps without a rule, "leave system services alone" (uid < 10000 only by an explicit rule), how long to wait for an answer to "Ask" and what to do without one.

### Free memory

The **🧹 Free memory** button on the Processes tab closes every app except:

- what the phone needs: launcher, keyboard, dialer, SMS, calls, system UI, Google/Samsung services, text-to-speech engines;
- apps on your **never touch** list (📌 in the cleaning window, or Settings → Free memory);
- optionally: apps that are playing, navigating or calling (active foreground service), and apps with the "start automatically" rule.

Before closing it shows the list with the memory each app uses; untick what to keep. Optional extras: also close system helper programs, and afterwards drop the background process cache (`am kill-all`).

Without access, Android 14+ does not allow closing other apps at all; the button then explains how to connect the built-in adb.

### Network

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

### Journal

Everything that happened, newest first. Filters: all · starts · deaths/crashes · screens/notifications · network/DNS · **Bluetooth/audio** · decisions. Tap an entry with an app to give it a rule. **Boot** shows what the root module saw during startup.

What can be recorded (choose in Settings → 5. Journal): process and service starts; exits, kills by the system, crashes, ANRs; opened screens, screen on/off, lock/unlock, notifications; new network connections; DNS queries; the system security log (device owner); Bluetooth and audio events. Rule decisions are always recorded. Up to 50–2000 entries are kept.

#### Bluetooth/audio log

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

### Settings, section by section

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

### Maintenance and troubleshooting

- **First step for any problem:** tap **✓** at the top. Each ⚠ line has a **Fix** button (usage access, notifications, battery, monitor, Bluetooth permission, DNS log).
- **Samsung puts background apps to sleep.** ✓ → *Unrestricted battery* → Remove restriction. Also: Device care → Battery → Background usage limits → **Never sleeping apps** → add android-pkill.
- **Action log.** Settings → 8. Maintenance → Action log → **Send**. It records every button you pressed, every command with its result and timing, every error and crash. Send it to the developer when something does not work.
- **Backup.** *Save backup* writes all settings and rules into one JSON file; *Restore* reads it back, also on another phone.
- **Diagnostics.** Device, firmware, access, rules count, journal state, intervals; with a Copy button.
- **"Conflicts with another package" when installing.** See [Install](#install).
- **Built-in adb does not reconnect after a reboot.** Wi-Fi must be on. The app turns Wireless debugging back on by itself when it has the permission; if not, open Wireless debugging once and tap Connect.
- **How reconnecting works.** The app first tries the last known adb port (fast, no network search), then searches over mDNS. After a failure it waits longer each time (5 s, 15 s, 30 s, 1 min, 2 min, then every 5 min) and tries again at once when Wi-Fi comes back or the screen turns on. The action log gets only the first error and a short note every 10 attempts, not a line every few seconds.

### Device owner mode

Optional, in Settings → 9. Extra. The corporate app mode (MDM). Without root it gives Android's own system logs: every process start (with the APK hash), every adb command, every DNS query and connection of every app, and full suspension of an app so it cannot start at all.

How to turn it on:

1. Have adb access (built-in adb, Shizuku or root).
2. Android allows setting an owner only when the phone has **no accounts**. In Settings → Accounts temporarily remove Google, Samsung and the others.
3. Tap **Set as device owner**, then add the accounts back.

Good to know: Knox is not tripped; warranty and Samsung Pay are not affected. While the mode is on, android-pkill cannot be uninstalled the usual way: tap **Remove** first (or factory reset). Android delivers the logs in batches: network logs as they build up, process logs about every couple of hours.

### Early-start root module

`android-pkill-magisk.zip`, installed from Magisk / KernelSU / APatch → Modules, then reboot.

- Starts at the `post-fs-data` stage, before zygote, while Android is not up yet.
- Until boot completes it records every new process into `/data/adb/pkill/boot.log` every second.
- Kills processes from the deny list at once (the app syncs its "deny" rules to `/data/adb/pkill/deny.list`).
- After boot it writes system events into `events.log`, rotated at 2 × 256 KB.
- Uses only shell built-ins in its loop, about 1 MB of memory.
- View it in the app: Journal → **Boot**.

**Bootloop protection:** init, zygote, system_server, surfaceflinger, vold and other critical processes are never killed. If a deny rule still breaks boot, boot into Magisk safe mode (hold Volume Down) or create `/data/adb/pkill/disable`.

### Translations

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

### What it can do at each access level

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

### Honest limitations

- A start is caught **as it happens**, not before, unless the LSPosed module is active (root). With root the process is frozen within milliseconds, but it is born; with the module it is not born at all.
- Without root, signals to other apps' processes are not allowed; the app closes them the system way (force-stop) instead.
- HTTPS content is encrypted: the sniffer shows where and how much, not what.
- On Android 10+ per-uid traffic comes from `dumpsys netstats` (a summary per period), not from live kernel counters.
- "Who started it" from broadcasts is best effort: the `dumpsys` format changes between Android versions.
- Short Bluetooth radio losses are not reported by Android, so the audio journal cannot show them.

### Safety of the tool itself

- Package and process names come from the system and can be forged by malware (for example a process named `x;reboot`). Before any name goes into a shell command it is checked against `[A-Za-z0-9._:@-]`, IP addresses against `[0-9a-f:.]`. If the check fails, the action is refused.
- The app uses the network only for a reverse-DNS lookup of an address you tapped. The sniffer and DNS log run entirely on the phone.
- The adb key is stored in the app's private device-protected storage. **Forget pairing** removes it; you can also revoke it in Wireless debugging → Paired devices.
- Releases are signed with one fixed key kept in GitHub Actions secrets, never in the repository.

### Building from source

```bash
gradle assembleRelease      # Gradle 8.10+, JDK 17, Android SDK 35; R8 shrinking on
gradle testDebugUnitTest    # parsers (ps, /proc, /proc/net, netstats, logcat), rules, packets, translations
```

Kotlin, Jetpack Compose (Material 3), minSdk 23, targetSdk 35. Libraries: libadb-android (built-in adb), Conscrypt (TLS for pairing), Shizuku API.

CI (GitHub Actions) runs the tests, builds the APKs and the Magisk module, and publishes a release for every version. To sign with your own fixed key, add two repository secrets: `PKILL_KEYSTORE_B64` (the keystore in base64) and `PKILL_KEYSTORE_PASSWORD`. Without them the build uses a throwaway debug key.

### Roadmap

- [x] LSPosed module: block before start (hook `ProcessList.startProcessLocked`)
- [ ] Rule profiles (home / work / night)
- [ ] Import the root module's boot log into the main journal
- [ ] More built-in languages: send a JSON file

### License

MIT


---

## Русский

**Файрвол процессов и сторож для Android.** Показывает все работающие процессы, в том числе спрятанные: сколько памяти ест каждый, куда он ходит в интернет и **кто его запустил**. Любой можно закрыть и задать правило на будущее: **запускать автоматом / спрашивать / запрещать**. Пассивный монитор записывает всё, что происходит на телефоне, и стартует при включении. С дополнительным root-модулем — **ещё до запуска самого Android**.

Работает **без root**: встроенный adb-клиент сопрягается с телефоном через «Отладку по Wi-Fi» (без компьютера и без Shizuku). С root умеет всё.


- Android 6.0 и новее (minSdk 23, targetSdk 35), старые и новые телефоны, arm64 и armv7
- По умолчанию английский; русский встроен; любой другой язык — из обычного JSON-файла ([Переводы](#переводы))
- Около 6 МБ, без рекламы и трекеров, в интернет ходит только чтобы узнать имя сайта, на который ты сам нажал

---

### Содержание

1. [Установка](#установка)
2. [Первый запуск: мастер настройки](#первый-запуск-мастер-настройки)
3. [Уровни доступа: root, встроенный adb, Shizuku, без доступа](#уровни-доступа)
4. [Экран по вкладкам](#экран-по-вкладкам): [Главная](#главная), [Заморозка](#заморозка-как-в-hail), [Без интернета](#без-интернета-для-приложения-как-фаервол-netguard--pcapdroid), [LSPosed](#модуль-lsposed-запрет-до-старта-как-thanox), [Диспетчер задач](#диспетчер-задач-вкладка-диспетчер), [Приложения](#приложения), [Приложения, которые возвращаются после закрытия](#приложения-которые-возвращаются-после-закрытия)
5. [Монитор: пассивный и активный режим](#монитор-пассивный-и-активный-режим)
6. [Правила](#правила)
7. [Очистка памяти (🧹)](#очистка-памяти)
8. [Сеть: соединения, пакеты, трафик, DNS](#сеть)
9. [Журнал и запись Bluetooth/звука](#журнал)
10. [Настройки по разделам](#настройки-по-разделам)
11. [Обслуживание и решение проблем](#обслуживание-и-решение-проблем)
12. [Режим владельца устройства (по желанию)](#режим-владельца-устройства)
13. [Root-модуль раннего старта](#root-модуль-раннего-старта)
14. [Переводы](#переводы)
15. [Что доступно на каждом уровне доступа](#что-доступно-на-каждом-уровне-доступа)
16. [Честные ограничения](#честные-ограничения)
17. [Безопасность самого инструмента](#безопасность-самого-инструмента)
18. [Сборка из исходников](#сборка-из-исходников)

---

### Установка

1. Открой [Releases](../../releases) и скачай **`android-pkill.apk`**. Файл **`android-pkill-magisk.zip`** — root-модуль, он по желанию.
2. Открой APK на телефоне и разреши установку из этого источника.
3. Обновление: скачай новый APK и поставь **поверх** старого. Настройки, правила и сопряжение сохранятся.

> Начиная с версии 1.0.0 все сборки подписаны одним ключом и ставятся друг на друга. Если на телефоне стоит старая сборка (0.9.3 или раньше), Android напишет *«конфликтует с другим пакетом»*. Сохрани копию (Настройки → 8. Обслуживание → Сохранить копию), один раз удали старую программу, поставь новую и восстанови копию.

### Первый запуск: мастер настройки

В мастере 5 шагов. Его можно пропустить и пройти позже: Настройки → **8. Обслуживание → Мастер настройки**.

1. **Приветствие и язык.** Выбери English, Русский или загруженный тобой язык. Программа перезапустится на этом языке.
2. **Доступ к системе.**
   - Есть root (Magisk / KernelSU / APatch)? Нажми **«Проверить»** и разреши запрос.
   - Нет root? Нажми **«Сопряжение»**, откроются Параметры разработчика. Если их нет: Настройки → Сведения о телефоне → Сведения о ПО → 7 раз нажми **«Номер сборки»**. Дальше включи **«Отладка по Wi-Fi»** → **«Сопряжение по коду»**, опусти шторку и введи 6 цифр в уведомление android-pkill. Это делается один раз, дальше программа подключается сама, в том числе после перезагрузки (Wi-Fi должен быть включён).
   - Шаг можно пропустить: заработает режим без root, но возможностей будет меньше.
3. **Разрешения.**
   - **История использования** — видеть программы без root. Со встроенным adb выдаётся сама.
   - **Уведомления** — кнопки «Разрешить / Запретить» и статус монитора.
   - **Батарея без ограничений** — чтобы Android/Samsung не усыплял монитор.
   - Если переключатель «История использования» серый и пишет *«Контролируется настройками с ограниченным доступом»*: Настройки → Приложения → android-pkill → ⋮ (справа вверху) → **«Разрешить ограниченные настройки»** → подтверди. Пункта нет — выключи Samsung **«Автоблокировщик»** (Безопасность и конфиденциальность).
4. **Как работать.** Выбери пассивный режим (для начала советую его) или активный и включи монитор.
5. **Готово.** Короткая карта, где что находится.

### Уровни доступа

Начиная с Android 7 обычная программа видит только свои процессы. Чтобы видеть остальные, android-pkill нужен доступ к системе. Лучший доступный он выбирает сам (Настройки → 1. Доступ к системе → **Авто**: root → Shizuku → встроенный adb).

| Уровень | Как получить | Что даёт |
|---|---|---|
| **Root** | Magisk / KernelSU / APatch | Всё: убить любой PID, заморозить и разморозить, точные соединения по PID, tcpdump, модуль раннего старта |
| **Встроенный adb** | Один раз сопрячь через «Отладку по Wi-Fi» (Android 11+) | Почти всё: полный список процессов, кто запустил, память, соединения по приложениям, закрытие приложений, правила, «жёсткий» режим. Нельзя: слать сигналы процессам чужих приложений (вместо этого закрывает через force-stop) и замораживать |
| **Shizuku** | Если уже пользуешься Shizuku | То же, что встроенный adb |
| **Без доступа** | Ничего настраивать не надо | Режим без root: какие приложения работали и сколько, трафик по приложениям, DNS-журнал, сниффер пакетов |

**Почему нет кнопки «дать root»?** Программа не может выдать себе root. Для root нужен разблокированный загрузчик: это стирает телефон, а на Samsung навсегда срабатывает Knox. Встроенный adb даёт бо́льшую часть возможностей без этого.

**Android 10 и старше:** сопряжение по коду есть только на Android 11+. На старых телефонах один раз выполни с компьютера `adb tcpip 5555`, потом нажми **«Подключиться»**.

### Экран по вкладкам

Внизу пять вкладок: **Главная** · **Приложения** (Установленные, Автозапуск, Замороженные, Правила) · **Диспетчер** (диспетчер задач со вкладками как в Windows) · **Сеть** · **Настройки**. Колокольчик сверху открывает **Журнал** с любой вкладки; «Назад» возвращает на Главную.

Сверху: название, текущий доступ, переключатель **«Монитор»**, значок **✓** (что работает, с кнопками «Исправить»; становится ⚠, если что-то требует внимания) и значок **?** (справка простыми словами). На каждой вкладке сверху короткая подсказка; скрыть её можно кнопкой **«Понятно»**, а все подсказки разом — в Настройки → 7. Внешний вид.

#### Процессы (Диспетчер задач → Процессы)

Все работающие программы.

- **Фильтры:** Скрытые / фон · Подозрительные (красные, ⚠) · Приложения · Нативные · Ядро · Все.
- **Сортировка:** риск · память · сеть · имя.
- **Поиск:** имя, пакет, командная строка или PID.
- **«Вскрыть» (глубоко)** сравнивает три взгляда на систему (`ps`, чтение `/proc`, перебор всех PID) и находит процессы, спрятанные руткитами. Заодно проверяет бесфайловый запуск (`memfd`), удалённые исполняемые файлы, запуск из записываемых папок, маскировку имени, демонизацию процессов приложений и root-процессы, порождённые приложениями.
- **Группы** (нажми на заголовок, чтобы свернуть):
  - *Основные для телефона*: связь, экран, клавиатура, сервисы — их не трогаем.
  - *Открыты сейчас*: то, что на экране.
  - *Фоновые службы*: синхронизация, музыка, слежение.
  - *Проснулись по событию*: включение, сеть, время и другие сигналы системы.
  - *Запущены другими программами*: у них попросили данные.
  - *Открывал раньше*: ты их запускал, теперь висят в памяти.
  - *Прочие в фоне*, *Системные службы*, *Системные демоны*, *Ядро*.
- В каждой строке — название приложения, пакет, память и **причина запуска** («запуск: служба …», «событие …», «запрос данных …»).

**Нажми на строку** — откроется карточка:

- Команда, исполняемый файл, состояние в ActivityManager, память (RSS).
- **Кто запустил и кто держит:** цепочка родителей, причина старта с компонентом, приложения, привязавшиеся к его службам, сигналы, которые его будили (событие ← кто отправил).
- **Память подробно:** Pss (его реальная доля), Swap, кучи Java и Native.
- **Сеть:** трафик его uid, открытые сокеты (локальный → удалённый адрес, состояние). Нажми на адрес — узнаешь имя сайта.
- **Пакеты:** захват этого приложения встроенным сниффером (без root); с root — просмотр tcpdump за 15 секунд или pcap за 60 секунд.
- **Действия:**
  - с root: *Попросить закрыться* (SIGTERM), *Убить сразу* (SIGKILL), *Заморозить* (SIGSTOP), *Разморозить* (SIGCONT);
  - без root: *Выгрузить из фона* (`am kill`) и *Закрыть приложение* (`am force-stop` — то же, что «Остановить» в системных настройках);
  - *Отключить приложение* (`pm disable-user`: пропадёт из лаунчера, пока не включишь обратно), *Приостановить совсем* (режим владельца устройства).
- **Правило запуска** для этого приложения и переключатель **«Жёстко»**.

#### Главная

Первый экран, простыми словами:

- **Защита:** *Полный контроль* (root), *Расширенный режим* (встроенный adb) или *Базовый режим* (нажми, чтобы подключить adb). Переключатель **«Охрана»** включает и выключает монитор.
- **Состояние телефона:** четыре круглых индикатора — память, процессор, батарея (с температурой) и место. Зелёный — нормально, оранжевый — нагружено, красный — нужно внимание. Если батарея горячая, появится предупреждение.
- **Ускорить:** большая кнопка. Закрывает приложения, которыми не пользуешься (то же, что «Очистка памяти»).
- **Больше всего тратят сейчас:** 5 приложений, которые больше всех едят память и процессор, с иконками и кнопкой **«Закрыть»**.
- **Требует внимания:** подозрительные процессы, приложения, которые возвращаются после закрытия, что-то, что нужно исправить, приложения без интернета, замороженные. Каждая строка открывает нужное место.
- **Быстрые действия:** *Что запускается само*, *Заморозить / разморозить*, *Запретить интернет*, *Что происходило*.
- **Последние события:** пять последних записей журнала.

#### Простой вид и режим эксперта

По умолчанию программа показывает только то, что нужно обычному человеку: названия и иконки приложений, память, процессор, почему приложение запустилось. **Настройки → Режим эксперта** добавляет технические подробности: номера процессов (PID/UID), системные процессы и ядро, вкладки *Пользователи*, *Подробности* и *Службы* и глубокую проверку.

#### Заморозка (как в Hail)

**Заморозка** полностью усыпляет приложение: оно не запустится само и не откроется, уведомления скрыты, иконка становится серой. Ничего не удаляется; **«Разморозить»** сразу возвращает всё как было. Используется собственная функция Android *suspend* (`pm suspend`) через adb, root или режим владельца устройства.

- В карточке приложения: переключатель **«Заморозить»**.
- **Приложения → Замороженные:** что заморожено сейчас и **список заморозки**.
- Список заморозки замораживается и размораживается разом: **Главная → Заморозить / разморозить** или **плитка в шторке** (опусти шторку дважды → изменить → добавь «Заморозить»).

#### Без интернета для приложения (как фаервол NetGuard / PCAPdroid)

Переключатель **«Без интернета»** в карточке приложения отрезает его от сети, без root. android-pkill запускает локальный VPN, через который идут только запрещённые приложения, и отбрасывает их пакеты, поэтому остальные приложения не замедляются совсем. Список — вверху вкладки **«Сеть»**, у каждого приложения кнопка «Разрешить интернет»; после перезагрузки запрет сохраняется. Android разрешает только один VPN одновременно, поэтому пока работает запрет, DNS-журнал и захват пакетов выключены.

#### Пакетные действия (как в App Manager)

В **Приложения → Установленные** зажми приложение — начнётся выбор. Отметь ещё приложения и выбери действие на панели сверху: *Закрыть*, *Заморозить*, *Разморозить*, *Запретить автозапуск*, *Без интернета*, *Разрешить интернет*, *В список заморозки*.

#### Процессор по каждому процессу (как TaskManager / Pensum)

При каждом обновлении программа сравнивает, сколько процессорного времени каждый процесс потратил с прошлого раза (из `/proc/<pid>/stat`). Доля от всего процессора видна в списке процессов, на Главной и в «Подробностях»; сортировка **по процессору** покажет, что греет телефон.

#### Модуль LSPosed: запрет до старта (как Thanox)

android-pkill — ещё и модуль LSPosed (Xposed). Внутри системы он перехватывает метод, который создаёт каждый процесс приложения (`ProcessList.startProcessLocked` на Android 10+, `ActivityManagerService.startProcessLocked` раньше). Приложение с правилом **«запрещать»** тогда вообще не запускается в фоне: процесс не рождается, убивать потом нечего, а в журнал пишется *запрещён (LSPosed)*.

- **Нужен root:** Magisk или KernelSU с Zygisk и LSPosed. В LSPosed включи модуль android-pkill, отметь **«Системный фреймворк»** и **android-pkill**, перезагрузись. Без root это невозможно: LSPatch умеет патчить отдельные приложения, но не систему.
- **Настройки → 9. Дополнительно → Модуль LSPosed** показывает, работает ли он, и даёт два переключателя: *Запрещать фоновый запуск* и *И когда я их открываю*. Если второй выключен, запрещённое приложение можно открыть самому.
- Системные uid и ключевые приложения (системный интерфейс, телефон, настройки, сервисы Google Play, клавиатуры, лаунчер) не блокируются никогда.

#### Диспетчер задач (вкладка «Диспетчер»)

На первой нижней вкладке — те же вкладки, что в диспетчере задач Windows, строкой сверху (листается вбок):

| Вкладка | Что показывает |
|---|---|
| **Процессы** | Список процессов по группам, как описано выше |
| **Производительность** | Живые графики за 3 минуты, обновление раз в 2 с, только пока вкладка открыта: загрузка процессора и частота каждого ядра (загрузка — с adb/root), память и подкачка zRAM, скорость сети туда и обратно, память устройства, батарея (заряд, температура, ток), устройство и время работы |
| **Журнал приложений** | Время на экране, трафик и последний запуск каждого приложения за 1, 7 или 30 дней (история использования) |
| **Автозагрузка** | Приложения, которые запускаются сами, с переключателем «Запретить автозапуск» (то же, что Приложения → Автозапуск) |
| **Пользователи** | Пользователи и профили Android (владелец, рабочий профиль, Защищённая папка, гость) с их процессами и памятью |
| **Подробности** | Все процессы одной таблицей: PID, имя, пользователь (u0_a123, system, root…), состояние, память. Нажми на заголовок столбца — сортировка |
| **Службы** | Работающие службы приложений (PID, передний план / запущена / привязана, кнопка «Остановить») и собственные службы Android от init (работает / остановлена) |

#### Приложения

- **Установленные:** все приложения, фильтры *Твои / Системные / Отключённые / Все*, поиск, сортировка по имени, по дате обновления или сначала работающие. ● — работает сейчас. Нажми на приложение: версия, откуда установлено (Google Play, предустановлено, APK-файл), даты установки и обновления, состояние и память, поводы для автозапуска, «Запретить автозапуск», «Почему возвращается после закрытия?», правило запуска и кнопки «Закрыть приложение», «О приложении», «Отключить / Включить», «Удалить» (Android спросит подтверждение).
- **Автозапуск:** приложения, которые могут запуститься без тебя, и что их будит (включение телефона, разблокировка, зарядка, push-сообщения, сеть, Bluetooth, SMS, смена времени, установка других приложений…), с переключателем запрета. Запрет останавливает работу в фоне и пробуждение по событиям (appops RUN_ANY_IN_BACKGROUND + корзина сна *restricted*; с root ещё приёмники загрузки). Мессенджеры и почта тогда приходят с опозданием — запрещай только то, что в фоне не нужно.
- **Правила:** список правил (раньше был отдельной нижней вкладкой).

#### Приложения, которые возвращаются после закрытия

Некоторые приложения появляются снова через секунды после закрытия. Это не значит, что закрыть не получилось: Android запускает новый процесс (с новым PID), потому что он нужен чему-то в системе. Теперь android-pkill проверяет это после каждой «Очистки памяти» и «Закрыть приложение»: ждёт 3 секунды, обновляет список и показывает, кто вернулся и почему:

- оплата по умолчанию (NFC), служба специальных возможностей, доступ к уведомлениям, текущая клавиатура, постоянный VPN, голосовой помощник, автозаполнение, администратор устройства, живые обои, постоянное системное приложение;
- другие процессы, которые держат его службы (например `com.android.nfc` или `system_server`);
- фоновая служба на переднем плане, push-сообщения от сервисов Google.

У каждой причины есть кнопка **«Изменить»** — она открывает нужный экран системных настроек. Такие приложения получают отметку **«↻ возвращается само»** и в следующем списке очистки стоят без галочки, чтобы не тратить батарею на бесконечное закрытие.

**Фантомные строки.** Строка — снимок с последнего обновления. Если процесс за это время завершился, карточка скажет об этом, и список обновится. С root сигнал никогда не отправляется по PID, пока не проверено, что этот PID всё ещё принадлежит той же программе.

#### Сеть, Журнал, Правила, Настройки

Описаны в отдельных разделах ниже.

### Память телефона: ОЗУ и хранилище (как SD Maid / WinDirStat)

Главная → **ОЗУ: кто ест** или **Память: папки и файлы**.

- **ОЗУ** — сколько занято из всего, и каждое приложение с полосой: самое тяжёлое заполняет полосу целиком, остальные пропорционально (256 МБ — вся полоса, 130 МБ — примерно половина). Сверху то же плитками. Нажмите на приложение, чтобы закрыть.
- **Папки** — всё общее хранилище взвешено, как в WinDirStat: плитки, площадь которых — размер папки или файла, и список с полосками и процентами. Нажмите на папку — откроется, «Назад» — вверх, удерживайте — удалить. Цвет — тип: фото, видео, аудио, документы, архивы, APK.
- **Большие** — файлы больше 50 МБ, от самых больших, отметить и удалить.
- **Копии** — файлы с полностью одинаковым содержимым (размер → начало и конец → SHA-256). В каждой группе одна копия всегда остаётся (сначала из DCIM/Camera, иначе самая старая).
- **Очистка** — кэш приложений (с adb Android чистит всё сразу; без — автонажатие жмёт «Очистить кэш»), остатки удалённых приложений в Android/data, media, obb (data/obb — с adb) и приложения по размеру (программа / данные / кэш).

Нужен «Доступ ко всем файлам» (с adb выдаётся сам). Ничего не уходит с телефона. Перед удалением спрашивает; в корзину файлы не попадают. Переноса приложений на карту нет: на большинстве телефонов Android его больше не поддерживает.

### Без adb и без Wi-Fi

- **Автонажатие** (Настройки → Доступ): служба специальных возможностей открывает «Сведения о приложении» и нажимает «Остановить» → «ОК» (или «Хранилище» → «Очистить кэш») для выбранных приложений — тот же приём, что в SD Maid и Greenify. Нажимает только кнопки с точно такими же надписями, как у самой системы, только на экране с названием этого приложения, только во время задачи, которую вы запустили, и сверху есть кнопка «Стоп». «Закрыть», «Ускорить» и групповое «Закрыть» используют его, когда adb нет. Если adb хоть раз был подключён, приложение включает службу само; иначе включите её в «Спецвозможностях» (Samsung: сначала «Сведения о приложении» → ⋮ → «Разрешить ограниченные настройки»).
- **Два APK.** `android-pkill.apk` без автонажатия, ставится как любой APK. `android-pkill-full.apk` с автонажатием; Google Play Защита не даёт ставить приложения со службой специальных возможностей из браузера или файлового менеджера («Приложение заблокировано для защиты устройства»), но установку через adb не трогает. Поэтому полную версию ставь из самой программы: Настройки → Доступ → **Установить APK через adb**, выбери скачанный файл. Или выключи Play Защиту на время установки. Ключ у обеих один, они ставятся друг поверх друга.
- **Работать без Wi-Fi до перезагрузки** (Настройки → Доступ, под отладкой по Wi-Fi): пока есть Wi-Fi, один переключатель делает то же, что `adb tcpip 5555` с компьютера; дальше приложение подключается само к себе на 127.0.0.1:5555, и adb работает без Wi-Fi до перезагрузки. После перезагрузки один раз подключитесь к Wi-Fi — режим включится снова. Пока он включён, другие устройства в сети могут попросить подключиться — Android каждый раз спрашивает вас.

Почему обычные «ускорители» на Android 14+ ничего не делают: системный вызов, которым они пользуются, теперь закрывает только процессы самого вызвавшего приложения.

### Монитор: пассивный и активный режим

Включается переключателем сверху. Работает как небольшая фоновая служба, стартует сама при включении телефона (даже до первой разблокировки) и почти не тратит батарею: одна долгоживущая программа `logcat` читает буфер событий, без постоянных опросов.

- **Пассивный** (по умолчанию): только смотрит и записывает. В журнале видно, что *сделал бы* активный режим, — удобно сначала посмотреть.
- **Активный:** выполняет твои правила при каждом запуске процесса.

Совет: неделю поживи в пассивном режиме, посмотри журнал, раздай правила одним нажатием прямо из журнала, потом включи активный.

Без доступа к системе монитор берёт события использования Android (какие приложения выходили на экран) и сам переходит на полный режим, когда доступ появится.

### Правила

Приложения → **Правила**, кнопки правила в карточке приложения или кнопка **«Правило»** в карточке процесса и в записи журнала.

| Правило | Что происходит при запуске |
|---|---|
| **Запускать автоматом** | Пропускает и пишет в журнал |
| **Спрашивать** | С root процесс сразу замораживается (SIGSTOP), без root приложение останавливается. Приходит уведомление: *Разрешить раз* / *Всегда* / *Запретить навсегда*. Смахнуть уведомление = запретить сейчас. Нет ответа N секунд → политика по таймауту (по умолчанию «запретить») |
| **Запрещать** | Сразу закрывает (`kill -9` с root, иначе `am force-stop`) |

**«Жёстко»** (для «запрещать»): дополнительно запрещает работу в фоне и автозапуск: `appops RUN_ANY_IN_BACKGROUND ignore`, `RUN_IN_BACKGROUND ignore` и корзина ожидания *restricted* (как «глубокий сон» у Samsung). С root ещё отключает приёмники загрузки приложения. Всё, что сделал «жёсткий» режим, отменяется при смене правила.

**Ключ правила:** `com.foo` — все процессы пакета · `com.foo:push` — один процесс · `xmrig` (без точки) — нативный бинарь (только root).

**По умолчанию** (Настройки → 3): что делать с приложениями без правила, «не трогать системные службы» (uid < 10000 — только по явному правилу), сколько ждать ответа на «Спрашивать» и что делать, если ответа нет.

### Очистка памяти

Кнопка **«🧹 Очистить память»** на вкладке «Процессы» закрывает все приложения, кроме:

- нужного телефону: лаунчер, клавиатура, звонилка, SMS, связь, системный интерфейс, сервисы Google/Samsung, синтезаторы речи;
- приложений из списка **«не трогать»** (📌 в окне очистки или Настройки → Очистка памяти);
- по желанию: тех, что играют, ведут навигацию или звонят (активная фоновая служба), и приложений с правилом «запускать автоматом».

Перед закрытием показывает список с памятью каждого приложения — сними галочку с того, что оставить. Дополнительно можно закрывать и служебные системные программы, а после очистки сбросить кэш фоновых процессов (`am kill-all`).

Без доступа Android 14+ вообще не даёт закрывать чужие приложения — тогда кнопка объясняет, как подключить встроенный adb.

### Сеть

Четыре режима на вкладке «Сеть».

- **соединения:** кто прямо сейчас с кем соединён (TCP/UDP, IPv4/IPv6). С root — точно по PID, с adb — по приложению (uid). Фильтры: внешние / слушают порт / все. Нажми на адрес — узнаешь имя сайта.
- **пакеты:** **встроенный сниффер**, root не нужен. Работает через локальный VPN (значок ключа в строке состояния).
  - Выбери одно приложение или все и нажми **«Начать захват»**.
  - Видны потоки: приложение, имя сайта (из ответов DNS, TLS SNI или заголовка HTTP Host), байты туда и обратно, пакеты.
  - Нажми на поток — увидишь каждый пакет в hex.
  - **«Сохранить .pcap»** — файл для Wireshark на компьютере.
  - HTTPS зашифрован: видно *куда* и *сколько*, но не *что*. IPv6 и ping не перехватываются. Одновременно работает только один VPN.
- **трафик:** сколько каждое приложение скачало и отправило за сутки (Wi-Fi + мобильный).
- **DNS:** к каким доменам обращается каждое приложение и какие IP получает. Включается кнопкой; поднимает локальный VPN только для DNS-запросов. Если в «Частном DNS» указан конкретный сервер, запросы идут в обход — поставь «Автоматически».

### Журнал

Всё, что происходило, новое сверху. Фильтры: всё · запуски · смерти/краши · экраны/уведомления · сеть/DNS · **Bluetooth/звук** · решения. Нажми на запись с приложением — сразу поставишь ему правило. **«Загрузка»** — что видел root-модуль при включении телефона.

Что можно записывать (выбирается в Настройки → 5. Журнал): запуски процессов и служб; завершения, убийства системой, краши, зависания; открытые экраны, экран вкл/выкл, блокировка, уведомления; новые сетевые соединения; DNS-запросы; системный журнал безопасности (владелец устройства); события Bluetooth и звука. Решения правил записываются всегда. Хранится от 50 до 2000 записей.

#### Журнал Bluetooth и звука

Выдай разрешение Bluetooth (✓ → **«Разрешение Bluetooth»** → «Разрешить») и держи монитор включённым. Тогда в журнал с точным временем пишутся:

- наушники подключены / отключены, связь установлена / **СВЯЗЬ ПОТЕРЯНА**;
- Bluetooth-звук пошёл / **ПРЕРВАН**, смена кодека;
- звук ушёл с наушников на динамик, вывод звука добавлен или пропал;
- сколько плееров играет;
- для событий связи — на какой частоте был Wi-Fi (2,4 ГГц с номером канала, 5 ГГц, выключен).

Как читать после обрыва звука:

- *«Bluetooth-звук ПРЕРВАН»* или *«СВЯЗЬ ПОТЕРЯНА»* рядом с *«Wi-Fi 2,4 ГГц»*: причина в общем радио. Bluetooth и Wi-Fi 2,4 ГГц работают через одну антенну. Подключись к сети 5 ГГц.
- Звук пропал, а в журнале ничего нет: короткие потери в радиоканале, о которых Android не сообщает. Тоже радио: в Параметрах разработчика поставь **«Аудиокодек Bluetooth»** → AAC или SBC (для LDAC — *«Оптимально для подключения»*), держи телефон ближе, попробуй **«Отключить аппаратную разгрузку Bluetooth A2DP»** с перезагрузкой, выключи **«Bluetooth LE Audio»**, если его включило обновление.
- Звук остановился, а синтезатор речи или читалка в это время *завершились / убиты*: программу закрыли. Добавь её в «не трогать» и сними ограничение батареи. Синтезаторы речи и так считаются основными.

### Настройки по разделам

| Раздел | Что внутри |
|---|---|
| **Language · Язык** | Язык программы (English, Русский, язык телефона, загруженные языки); кнопка перезапуска; выгрузить английские тексты, выгрузить текущий язык, загрузить перевод, удалить загруженный |
| **1. Доступ к системе** | Авто / только root / только Shizuku / только встроенный adb; проверить доступ; сопряжение, подключиться, забыть сопряжение; разрешить Shizuku |
| **2. Монитор** | Вкл/выкл; пассивный или активный; интервал обхода нативных программ (root) |
| **3. Правила по умолчанию** | Что делать с приложениями без правила; не трогать системные службы; сколько ждать ответа на «Спрашивать»; что делать без ответа |
| **4. Сеть** | DNS-журнал; писать новые соединения в журнал; как часто их проверять; частота обновления вкладки «Сеть» |
| **5. Журнал** | Что записывать (категории); сколько хранить; сохранить в файл; очистить; журнал загрузки (root-модуль) |
| **6. Список процессов** | Фильтр и сортировка при открытии; показывать потоки ядра; группировать; развернуть все группы |
| **Очистка памяти** | Не трогать то, что играет/ведёт/звонит; не трогать приложения с «запускать автоматом»; закрывать и служебные системные программы; потом сбросить кэш фона; список «не трогать» |
| **7. Внешний вид** | Тема (как в системе / светлая / тёмная); цвета от обоев (Android 12+); размер текста; какую вкладку открывать; подсказки на вкладках |
| **8. Обслуживание** | Проверить, что всё работает; батарея; сохранить копию / восстановить; журнал действий (отправить, показать, очистить); диагностика; обновления; мастер настройки; сброс настроек |
| **9. Дополнительно** | Режим владельца устройства; состояние root-модуля раннего старта |

### Обслуживание и решение проблем

- **Первый шаг при любой проблеме:** нажми **✓** сверху. Напротив каждой строки с ⚠ есть кнопка **«Исправить»** (история использования, уведомления, батарея, монитор, разрешение Bluetooth, DNS-журнал).
- **Samsung усыпляет фоновые программы.** ✓ → *«Батарея без ограничений»* → «Снять ограничение». Ещё: Обслуживание устройства → Батарея → Ограничения в фоне → **«Никогда не спящие»** → добавь android-pkill.
- **Журнал действий.** Настройки → 8. Обслуживание → Журнал действий → **«Отправить»**. Там записана каждая нажатая кнопка, каждая команда с результатом и временем, каждая ошибка и сбой. Пришли его разработчику, если что-то не работает.
- **Резервная копия.** «Сохранить копию» записывает все настройки и правила в один JSON-файл; «Восстановить» читает его обратно, в том числе на другом телефоне.
- **Диагностика.** Устройство, прошивка, доступ, число правил, состояние журнала, интервалы; есть кнопка «Копировать».
- **«Конфликтует с другим пакетом» при установке.** Смотри [Установка](#установка).
- **Встроенный adb не подключается после перезагрузки.** Должен быть включён Wi-Fi. Программа сама включает «Отладку по Wi-Fi», если у неё есть разрешение; если нет — один раз открой «Отладку по Wi-Fi» и нажми «Подключиться».
- **Как работает переподключение.** Сначала программа пробует последний известный порт adb (быстро, без поиска по сети), потом ищет через mDNS. После неудачи ждёт всё дольше (5 с, 15 с, 30 с, 1 мин, 2 мин, дальше раз в 5 мин) и сразу пробует снова, когда появляется Wi-Fi или включается экран. В журнал действий пишется только первая ошибка и короткая отметка раз в 10 попыток, а не строка каждые несколько секунд.

### Режим владельца устройства

По желанию, в Настройки → 9. Дополнительно. Это режим корпоративных приложений (MDM). Без root даёт собственные системные журналы Android: каждый запуск процесса (с хешем APK), каждую команду adb, каждый DNS-запрос и соединение всех приложений, а также полную приостановку приложения — его нельзя будет запустить вообще.

Как включить:

1. Нужен доступ adb (встроенный adb, Shizuku или root).
2. Android разрешает назначить владельца, только когда на телефоне **нет ни одного аккаунта**. В Настройки → Учётные записи временно удали Google, Samsung и остальные.
3. Нажми **«Назначить владельцем устройства»**, потом добавь аккаунты обратно.

Полезно знать: Knox не срабатывает, гарантия и Samsung Pay не затрагиваются. Пока режим включён, android-pkill нельзя удалить обычным способом — сначала нажми **«Снять»** (или сделай сброс к заводским настройкам). Журналы Android отдаёт пачками: сетевые — по мере накопления, журнал процессов — примерно раз в пару часов.

### Root-модуль раннего старта

`android-pkill-magisk.zip` ставится через Magisk / KernelSU / APatch → Модули, затем перезагрузка.

- Стартует на стадии `post-fs-data`, до zygote, когда Android ещё не поднялся.
- До конца загрузки каждую секунду пишет каждый новый процесс в `/data/adb/pkill/boot.log`.
- Сразу убивает процессы из списка запретов (программа сама синхронизирует правила «запрещать» в `/data/adb/pkill/deny.list`).
- После загрузки пишет системные события в `events.log` с ротацией 2 × 256 КБ.
- В рабочем цикле только встроенные команды shell, около 1 МБ памяти.
- Посмотреть в программе: Журнал → **«Загрузка»**.

**Защита от bootloop:** init, zygote, system_server, surfaceflinger, vold и другие критичные процессы модуль не убивает никогда. Если запрет всё равно сломал загрузку — загрузись в безопасном режиме Magisk (зажать Volume Down) или создай файл `/data/adb/pkill/disable`.

### Переводы

Все тексты программы (около 690 строк) лежат в обычных JSON-файлах:

- встроенные: [`app/src/main/assets/i18n/en.json`](app/src/main/assets/i18n/en.json) (английский — основной язык и запасной) и [`ru.json`](app/src/main/assets/i18n/ru.json) (русский);
- твои: загружаются в программе и хранятся в её закрытой папке на телефоне.

Формат:

```json
{
 "_language": "Deutsch",
 "_code": "de",
 "app.001": "Prozesse",
 "vm.016": "Geschlossene Apps: {0}. Frei ≈ {1}",
 "model.012": "%.1f GB"
}
```

Правила для переводчика:

- Переводи только **значения**. **Ключи** не меняй.
- Метки сохраняй как есть: `{0}`, `{1}`, … заменяются числами, именами или размерами. Их можно переставлять внутри фразы. `%.1f` — формат числа, его тоже оставь.
- `\n` — перенос строки.
- `_language` — название в списке языков. `_code` — код языка, например `de`, `es`, `pt-br`.
- Если ключ пропущен, этот текст показывается по-английски, так что неполный перевод тоже работает.

Добавить язык **в программе** (без пересборки):

1. Настройки → **Language · Язык** → **«Выгрузить английские тексты»**. Сохрани файл.
2. Переведи значения в любом текстовом редакторе.
3. Настройки → Язык → **«Загрузить перевод»** → выбери файл.
4. Выбери новый язык и нажми **«Перезапустить»**.

На экране видно, сколько текстов ещё не переведено. Чтобы поправить встроенный русский: выгрузи текущий язык, исправь и загрузи обратно с другим `_code` или пришли pull request.

Добавить язык **в программу для всех:** положи `xx.json` в `app/src/main/assets/i18n/` и открой pull request. Юнит-тест проверяет, что у каждого встроенного файла те же ключи и метки, что в `en.json`.

Для разработчиков: в Kotlin текст пишется как `tr("ключ", арг0, арг1)`; `I18n` загружает файлы при запуске раньше всего остального. Смена языка перезапускает программу, чтобы все тексты, включая уведомления и перечисления, переключились сразу.

### Что доступно на каждом уровне доступа

| | root | встроенный adb / Shizuku | без доступа |
|---|:-:|:-:|:-:|
| Полный список процессов (`ps` / `/proc`, `dumpsys activity lru`) | ✅ | ✅ | приложения, которые работали |
| **Память** процесса: RSS в списке; Pss / Swap / кучи в карточке | ✅ | ✅ (Pss чужих — только root) | — |
| **Кто запустил**: цепочка родителей, причина старта, кто держит, какие сигналы будили | ✅ | ✅ | — |
| **Соединения**: TCP/UDP, IPv4/IPv6 | ✅ точно по PID | ✅ по приложению (uid) | — |
| **Трафик** по приложениям | ✅ | ✅ | ✅ |
| **Пакеты без root**: встроенный сниффер, потоки с именами сайтов, hex, .pcap | ✅ | ✅ | ✅ |
| Захват пакетов процесса (tcpdump) | ✅ (нужен tcpdump) | — | — |
| **DNS-журнал** | ✅ | ✅ | ✅ |
| **Глубокое вскрытие**: скрытые процессы, memfd, удалённые бинари, маскировка | ✅ | частично | — |
| Убить / SIGTERM / заморозить / разморозить любой PID | ✅ | только свой uid | — |
| Закрыть приложение (force-stop), выгрузить из фона, отключить, «жёстко» | ✅ | ✅ | только системная карточка |
| **Очистка памяти** | ✅ | ✅ | не на Android 14+ |
| Пассивный журнал: запуски, смерти, краши, ANR, экраны, уведомления, соединения | ✅ | ✅ | только выход на экран |
| Журнал Bluetooth и звука | ✅ | ✅ | ✅ |
| Старт при включении до разблокировки (Direct Boot) | ✅ | ✅ (adb переподключается по Wi-Fi) | ✅ |
| Модуль раннего старта до zygote | ✅ | — | — |
| «Спрашивать»: процесс ждёт твоего решения | замораживается (SIGSTOP) | приложение останавливается; «разрешить» пропускает следующий запуск | — |

### Честные ограничения

- Без модуля LSPosed запуск ловится **в момент** старта, а не до него. С root процесс замораживается за миллисекунды, но успевает родиться; с модулем LSPosed (нужен root) он не рождается вовсе.
- Без root сигналы процессам чужих приложений запрещены; вместо этого программа закрывает их системным способом (force-stop).
- HTTPS зашифрован: сниффер показывает, куда и сколько, но не что именно.
- На Android 10+ трафик по uid берётся из `dumpsys netstats` (сводка за период), а не из живых счётчиков ядра.
- «Кто запустил» по сигналам (broadcast) работает по принципу best effort: формат `dumpsys` меняется между версиями Android.
- Короткие потери в радиоканале Bluetooth Android не сообщает, поэтому журнал звука их не покажет.

### Безопасность самого инструмента

- Имена пакетов и процессов приходят из системы, и вредонос может их подделать (например, процесс с именем `x;reboot`). Перед подстановкой в любую shell-команду имя проверяется по белому списку `[A-Za-z0-9._:@-]`, IP-адрес — по `[0-9a-f:.]`. Если проверка не прошла, действие отклоняется.
- Сеть программа использует только для обратного DNS по адресу, на который ты сам нажал. Сниффер и DNS-журнал работают целиком на телефоне.
- Ключ adb хранится в закрытой папке программы (device-protected storage). **«Забыть сопряжение»** удаляет его; отозвать доступ можно и в «Отладка по Wi-Fi» → «Сопряжённые устройства».
- Релизы подписаны одним постоянным ключом, который хранится в секретах GitHub Actions и никогда не попадает в репозиторий.

### Сборка из исходников

```bash
gradle assembleRelease      # Gradle 8.10+, JDK 17, Android SDK 35; сжатие R8 включено
gradle testDebugUnitTest    # парсеры (ps, /proc, /proc/net, netstats, logcat), правила, пакеты, переводы
```

Kotlin, Jetpack Compose (Material 3), minSdk 23, targetSdk 35. Библиотеки: libadb-android (встроенный adb), Conscrypt (TLS для сопряжения), Shizuku API.

CI (GitHub Actions) прогоняет тесты, собирает APK и модуль Magisk и публикует релиз для каждой версии. Чтобы подписывать своим постоянным ключом, добавь два секрета репозитория: `PKILL_KEYSTORE_B64` (хранилище ключей в base64) и `PKILL_KEYSTORE_PASSWORD`. Без них сборка подписывается одноразовым отладочным ключом.

### Планы

- [x] Модуль LSPosed: запрет до старта (хук `ProcessList.startProcessLocked`)
- [ ] Профили правил (дом / работа / ночь)
- [ ] Журнал загрузки root-модуля — в общий журнал программы
- [ ] Больше встроенных языков: присылай JSON-файл

### Лицензия

MIT
