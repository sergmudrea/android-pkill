# IzzyOnDroid inclusion request

Open https://codeberg.org/IzzyOnDroid/repodata/issues → New issue → **App request** template, and paste:

---

**Repo:** https://github.com/sergmudrea/android-pkill

**License:** MIT

**Categories:** System, Security

**APK:** `android-pkill.apk` attached to every tagged GitHub release (https://github.com/sergmudrea/android-pkill/releases), signed with the developer's release key, built by GitHub Actions from the tagged commit. Please use the file named exactly `android-pkill.apk` (the `-full` and `-magisk` files are other editions).

**Fastlane:** `fastlane/metadata/android/` (en-US, ru-RU).

**Summary:** A task manager that shows every process, which app started it, and lets the user stop it or set rules (allow / ask / deny). Access through built-in adb over Wireless debugging (no root, no extra app), or Shizuku / root. Also storage analysis (folder tiles, big files, duplicates), per-app firewall (local VPN), packet viewer. No trackers, no ads, no network use except an on-demand reverse-DNS lookup.

**Permissions, explained:**
- `QUERY_ALL_PACKAGES` — names/icons of apps behind processes, rules and autostart.
- `PACKAGE_USAGE_STATS` — app history and app sizes.
- `WRITE_SECURE_SETTINGS` — granted by the user over adb; used to keep Wireless debugging on and to grant the app's own permissions.
- `MANAGE_EXTERNAL_STORAGE` — storage analysis; files are deleted only after confirmation.
- `REQUEST_DELETE_PACKAGES` — "Uninstall" button opens the system uninstall dialog.
- `KILL_BACKGROUND_PROCESSES`, `FOREGROUND_SERVICE(_SPECIAL_USE)`, `RECEIVE_BOOT_COMPLETED` — monitoring service and journal from boot.
- `BLUETOOTH_CONNECT`, `ACCESS_WIFI_STATE` — audio drop-out journal, Wi-Fi band.
- `INTERNET` — the local adb connection to 127.0.0.1 and on-demand reverse DNS.

**About "Install APK over adb":** there is no `REQUEST_INSTALL_PACKAGES` and no self-updater. In Settings the user can pick an APK file **they downloaded themselves**; the app accepts only APKs with its own package name and installs it through the adb shell the user connected (`pm install`). It exists because Play Protect blocks sideloading the optional full edition (accessibility service). Nothing is downloaded by the app.

- [x] I am the developer of the app.
- [x] The app complies with the inclusion policy.
- [x] Fastlane folder is in the repo.
