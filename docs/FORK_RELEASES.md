# Personal fork release process

The upstream-facing feature branch is unchanged. Only `release/fork` publishes user-installable fork APKs.

Run **PR Full Debug Build** manually from branch `release/fork`. The branch-specific workflow builds a Full release, runs the full unit tests, and signs and publishes the verified APK. The fork version is `1.0.<workflow run number>`, and the Android versionCode is 200000 plus that number. The Android package remains `com.nuviodebug.com`. The existing updater uses the fork's release list, not upstream's. Check for updates in Settings or use the launch banner.

The `fork-signing` GitHub Actions environment is restricted to `release/fork`. Its `FORK_SIGNING_BUNDLE` secret contains the permanent signing material. Keep it safe; do not remove or rotate it without an Android signing migration. It must never be committed or included in artifacts. The signing job is isolated from the build job and verifies the expected certificate before publication.

An old temporary debug APK cannot be updated in place by the first permanently signed build. Uninstall only that custom APK if Android rejects the installation; keep the official app. Local data in the old custom APK may be lost. Subsequent releases use the same package and certificate; the updater rejects a different signer, package, or non-increasing Android versionCode.


## Metadata and credential differences from official NuvioTV

The public Nuvio Cloud configuration is included. The official release workflow uses a private
local.properties secret that is unavailable to this fork; do not copy credentials from an APK or
publish a personal API key in a build. TMDB metadata (including actor photos and recommendations)
requires an authorized TMDB v3 API key. In this fork, open **Settings > TMDB > TMDB API key**,
enter your own key from https://www.themoviedb.org/settings/api, save and restart the app.
The key is encrypted with Android Keystore in device-local no-backup storage, is not synced, and
is not exposed to plugins. The official addon metadata still works without a TMDB key.
Other upstream integrations requiring private application credentials (including Trakt, Simkl,
MDBList and some optional service URLs) may not be available in fork builds. Test each integration
separately before claiming parity with the official app.

The release selector ignores trial APKs and accepts only the expected stable fork release asset.
The installer independently checks the package, versionCode and signing certificate.
