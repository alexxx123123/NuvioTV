# Personal fork release process

The upstream-facing feature branch is unchanged. Only `release/fork` publishes user-installable fork APKs.

Run **PR Full Debug Build** manually from branch `release/fork`. The branch-specific workflow builds a Full release, runs the full unit tests, and signs and publishes the verified APK. The fork version is `1.0.<workflow run number>`, and the Android versionCode is 200000 plus that number. The Android package remains `com.nuviodebug.com`. The existing updater uses the fork's release list, not upstream's. Check for updates in Settings or use the launch banner.

The `fork-signing` GitHub Actions environment is restricted to `release/fork`. Its `FORK_SIGNING_BUNDLE` secret contains the permanent signing material. Keep it safe; do not remove or rotate it without an Android signing migration. It must never be committed or included in artifacts. The signing job is isolated from the build job and verifies the expected certificate before publication.

An old temporary debug APK cannot be updated in place by the first permanently signed build. Uninstall only that custom APK if Android rejects the installation; keep the official app. Local data in the old custom APK may be lost. Subsequent releases use the same package and certificate; the updater rejects a different signer, package, or non-increasing Android versionCode.
