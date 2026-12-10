# SlutyGram

SlutyGram is a rebranded fork of **AyuGram4A** (https://github.com/AyuGram/AyuGram4A, branch `rewrite`,
commit 7013145). AyuGram4A is based on exteraGram and Telegram for Android. As upstream asks: this project
exists thanks to **AyuGram** and **exteraGram** - all credit for the app goes to them.
Licence: GNU GPL v2 (see `LICENSE`). If you distribute the APK you must also offer this source code.

## What changed (branding only)
- App name / launcher label `SlutyGram` (`exteraAppName`), SlutyGram strings in `ayu.xml` (all languages).
  Credit line in Settings keeps naming AyuGram / Radolyn Labs.
- New default launcher icon (pink background, white "S"): `ic_slutygram_*` resources. Optional alternate
  icons in the icon chooser are untouched.
- Media folder prefix `AyuConstants.APP_NAME` -> `SlutyGram`; push-service channel name.
- APK file name prefix; `.github/workflows/build-slutygram.yml` (new).
Deliberately NOT changed: package/application id (`com.radolyn.ayugram`), source package names,
GitHub links, update checker, Firebase config, API id/hash.

## The two missing classes
Upstream keeps `AyuMessageUtils` and `AyuHistoryHook` in a private repository, so the public code cannot
compile. SlutyGram contains **independent implementations** in `com.slutygram.history` (written from the
public call sites, not from AyuGram's closed code; the three import lines were pointed at them).
They save deleted/edited messages (text, entities, forward/reply info, reactions, photos, files,
stickers) and re-insert deleted messages into chats. NOT saved: polls, locations, contacts, link previews.
They compile-check cleanly against the project sources with javac, but were NEVER run: test on a phone.
This repo contains no code that bypasses "restrict saving content" on chats.

## Other things to know
1. `google-services.json` is AyuGram's real Firebase project (`ayugram-c6a31`): crash reports would go to
   them. Replace it with your own (then you can also change `APP_PACKAGE` in `gradle.properties`).
2. Package id is still `com.radolyn.ayugram`; it cannot be installed next to the real AyuGram.
3. In-app updater still points at AyuGram's GitHub releases.
4. API id 6 is upstream's; get your own at https://my.telegram.org.

## Build
GitHub Actions: put this repo on your GitHub, open Actions > "Build SlutyGram APK" > Run workflow;
download `SlutyGram.apk` from the run's artifacts (each run uses a fresh throwaway signing key).
Locally: Android Studio (open, don't import), JDK 17, SDK 33, NDK 21.4.7075529, CMake 3.10.2, create
`API_KEYS` as in upstream README, then `./gradlew assembleAfatRelease`.
