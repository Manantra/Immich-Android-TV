# Mimmich — Amazon Fire OS 8.0.2 (157)

Independent GPLv3 client derived from giejay/Immich-Android-TV, maintained by Animizio. Not affiliated with or endorsed by Immich/FUTO or Amazon. Previous Amazon candidate: 8.0.1 (156), source branch `amazon-release/8.0.1`. The Mimmich name and new artwork are proposed branding; no trademark clearance or Amazon certification is claimed.

## Exact tested source and binary

- Build source commit: `ff4fdf28a689a6bbdd07f6f07faef19886259e8b`
- Source: https://github.com/Manantra/Immich-Android-TV/tree/ff4fdf28a689a6bbdd07f6f07faef19886259e8b
- Package ID: `io.github.manantra.immichtv`
- Version name/code: `8.0.2` / `157`
- Unsigned APK SHA-256: `c18917700deb1422544c4db5cd5d4f3ec4ec91c435155b15909fe9ba8d60ca7a`
- Production-signed APK SHA-256: `60a07fb0d21cffff28a5bf855410b2791f5a4e043f8eeb1c00a7514073bf191b`

Build using JDK 17, Android SDK (compile/target API 37) and the project Gradle wrapper:

```sh
bash ./gradlew -Pdistribution=amazon -PamazonUnsignedRelease=true :app:assembleAmazonRelease --offline --no-daemon --max-workers=2
```

Offline build requires the relevant Gradle dependencies already cached. Output: `app/build/outputs/apk/amazon/release/Mimmich-8.0.2.apk`. Production signing credentials are intentionally not included. Original upstream CI definitions are preserved in `ci-reference/` but not activated. See LICENSE, THIRD-PARTY-NOTICES, BUILD-TOOL-NOTICES, TEST-FIXTURE-SETUP.md and SOURCE-DRAFT-LIMITATIONS.txt for the existing licensing/build context. Dependency companion and full corresponding-source completeness still require verification; this is the tracked source snapshot, not an assurance of final GPLv3 distribution compliance or a fresh independently reproduced build.

## Validation and release status (2026-12-23)

627 automated tests passed (no failures/errors/skips). Production certificate matches 8.0.1; Android TV API 33 isolated emulator install/update, launch and D-pad smoke test passed, no fatal crash. No physical Fire TV test claimed. Amazon developer draft has received the signed 8.0.2 APK, with DRM disabled and existing 98 Fire TV selections. Public distribution has not been initiated. Remaining gates include new actual UI screenshots, updated in-app legal information, source/notice and dependency review, trademark acceptability and GPLv3 case 24269507821. See `branding/mimmich/STATUS.md` for details.
