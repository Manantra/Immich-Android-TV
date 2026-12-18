# Immich TV (Unofficial) — Amazon Fire OS 8.0.1 (156)

Independent GPLv3 client derived from giejay/Immich-Android-TV.
This branch corresponds to the Amazon submission of December 18, 2026.
Amazon certification is pending. No claim of official Immich affiliation.

Build with JDK 17 and Android SDK using:
    bash ./gradlew -Pdistribution=amazon -PamazonUnsignedRelease=true :app:assembleAmazonRelease --offline --no-daemon --max-workers=2

Offline build requires the relevant Gradle dependencies already cached.
Unsigned APK SHA-256:
4a86cf2a9bf25b5bfe54c957eb891c5274d4d3db06569c76f75b1ae3216ce388

Original upstream CI definitions are preserved in ci-reference/ but not activated.
The separate source archive preserves the original build tree.
627 unit tests passed; emulator navigation and combined Play/Pause verified.
Physical Fire TV hardware and audible audio not independently verified.
