# Submitting to F-Droid (official repo)

1. Sign in at https://gitlab.com, fork https://gitlab.com/fdroid/fdroiddata
2. In the fork, add `metadata/io.github.sergmudrea.pkill.yml` (copy of the file next to this README).
3. Open a merge request to `fdroid/fdroiddata`, title: `New app: android-pkill`. Fill in the template checklist.
4. The F-Droid CI builds it. Answer the reviewers' questions in the merge request.

Things reviewers will likely ask about, and the answers:

- **libadb-android comes from JitPack.** F-Droid prefers Maven Central. If they object: it is GPL/Apache source from https://github.com/MuntashirAkon/libadb-android; they can build it as a `srclib`, or we vendor the source into the repo.
- **Conscrypt has native code.** Prebuilt from Maven Central (Apache 2.0), same as other F-Droid apps that pair over Wireless debugging.
- **Signing.** F-Droid signs its build with its own key, so the F-Droid version cannot be installed over the GitHub version (uninstall once, or stay on one source). Reproducible builds would let F-Droid ship our signature; possible later.
- **Edition.** The metadata builds the `std` flavor (no accessibility service).
- **Anti-features.** None expected: no trackers, no ads, no non-free network services.

Store texts, icon and changelogs are read from `fastlane/metadata/android/` in this repo. Add screenshots to `fastlane/metadata/android/en-US/images/phoneScreenshots/1.png …`.
