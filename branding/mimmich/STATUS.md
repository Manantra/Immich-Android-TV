# Mimmich — Amazon Fire OS rebranding candidate

## Scope
- Isolated worktree from submitted corresponding-source commit 9f20fc7 (8.0.1/156).
- Amazon-only release 8.0.2 / version code 157; existing package ID io.github.manantra.immichtv unchanged.
- Amazon release label and German/English legal display names updated; upstream copyright, license and server compatibility references preserved.
- Selected artwork imported and all seven graphics verified against the supplied archive checksums.

## Build and verification
- Offline release build with JDK 17: successful (100 tasks).
- Regression suite: 627 tests, zero failures, errors or skips (117 XML reports).
- Manifest / AAPT: Mimmich, version 8.0.2 (157), minSdk 24, targetSdk 37, existing package ID and leanback activity.
- APK icon: zero pixel differences against supplied 512px source; APK banner: identical bytes.
- Production signature: verified v2/v3 and SHA-256 certificate matches original 8.0.1 production APK; zipalign check passed.
- Unsigned APK SHA-256: c18917700deb1422544c4db5cd5d4f3ec4ec91c435155b15909fe9ba8d60ca7a
- Signed APK: runtime-evidence/Mimmich-8.0.2-PRODUCTION-SIGNED.apk
- Signed APK SHA-256: 60a07fb0d21cffff28a5bf855410b2791f5a4e043f8eeb1c00a7514073bf191b

## Outstanding gates
- Practical emulator smoke test passed: isolated Android TV API 33 install of production 8.0.1, update to 8.0.2, launch and D-pad events, no fatal crash. No physical hardware test claimed.
- Review all rendered UI, store screenshots and public support/privacy/source pages; check Amazon store metadata and trademark acceptability. Old legal draft statements require verification/update before release.
- Exact tested source revision ff4fdf2 published in the public repository. Resolve outstanding GPLv3 distribution questions and verify complete corresponding-source mechanism before public distribution.
- Amazon draft now has the 8.0.2 APK, Mimmich title, three verified new icons and new background. No Amazon resubmission or public app distribution. The original source branch and dirty development worktree remain untouched.
- Generated local test credentials and APK artifacts must not enter the source commit.
