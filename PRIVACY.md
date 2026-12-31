# Privacy policy — android-pkill

_Last updated: 31 December 2026_

android-pkill is an open-source task manager for Android. Developer: github.com/sergmudrea. Contact: https://github.com/sergmudrea/android-pkill/issues

## Short version

The app collects nothing, sends nothing and has no account, ads, analytics or trackers. Everything it reads stays on your phone.

## What the app reads on the phone, and why

| Data | Why | Leaves the phone? |
|---|---|---|
| List of installed apps (QUERY_ALL_PACKAGES) | Show names and icons of the apps behind processes, rules, autostart | No |
| Running processes, memory, CPU (over adb, Shizuku or root that **you** set up) | The core of a task manager: show and stop processes | No |
| App usage history (Usage access) | "App history", who was in the foreground, app sizes | No |
| Files in shared storage (All files access) | Weigh folders, find big files, identical copies and leftovers; delete only what you confirm | No |
| Network connections and packets of the apps **you** choose (local VPN) | Show where an app connects; "No internet" firewall. Packets are read and dropped or passed on the phone, never sent to any server | No |
| Bluetooth audio state | Journal of audio drop-outs | No |
| Screen content of "App info" in Settings — **full edition only, accessibility service** | Press "Force stop" / "Clear cache" for the apps you chose, only while such a job you started runs | No |

The action journal, rules and settings are stored in the app's private storage. You can export them yourself; uninstalling the app deletes them.

## Network

The only network request the app makes is a reverse-DNS lookup when you tap an IP address to see its host name. It goes to your phone's normal DNS resolver.

## Children

The app is not directed at children.

## Changes

Changes to this policy are published in this file in the public repository, with the date above.
