# hkDouyin (hk抖音)

An LSPosed/Xposed module that improves the Douyin (抖音) experience on Android.

- Target app: `com.ss.android.ugc.aweme` — Douyin **40.7.0** (versionCode `400701`)
- Module package: `com.boxiaolanya2008.douyin`
- Framework: LSPosed (legacy Xposed API 82, `xposedminversion` 93)

## Features

| Feature | What it does | Hook point (Douyin 40.7.0) |
|---|---|---|
| Watermark-free save — video & images (无水印保存) | Video: “Save to album” downloads from the clean playback URL; images: `download_url_list` is replaced with `watermark_free_download_url_list`. | `X.0wW4.LJIILLIIL(Aweme, Context, Bundle, Bundle)` → replace `video_play_list` with `Video.d/a/b` play URLs; `com.ss.ugc.aweme.ImageUrlStruct` constructors → overwrite `downloadUrlList` with `watermarkFreeDownloadUrlList`. |
| Anti message recall, background-safe (消息防撤回) | Recall marks are stripped before they reach the DB, so messages stay intact even if Douyin was backgrounded or the chat was never opened. | `Message.isRecalled()Z` → `false`; `X.1UdX.y3(Message)` → `TRUE` (no ext write); `X.1UdN.V2/e0` sanitises recall keys from `MessageBody.ext`; `GlobalMsgObserver.onRecallMessage` skipped. |
| Block feed ads (信息流去广告) | Sponsored videos in the feed are no longer treated as ads. | `Aweme.getAd()Z`, `Aweme.getIsAdAweme()Z` → `false`. |
| Skip splash ads (跳过开屏广告) | Dismisses the splash ad activity at launch and skips its report hook. | `SplashAdActivity.onCreate` → `finish()`; `SplashAdServiceImpl.LJJIFFI` skipped. |
| Allow screenshots / recording (允许截屏录屏) | Removes `FLAG_SECURE` from Douyin windows. | `PhoneWindow.setFlags/addFlags` strip `FLAG_SECURE`. |

All switches are **on by default**. **Hot reload**: every hook group is installed once at startup and checks `HotConfig` (400 ms TTL poll of `ConfigProvider`) on each hit — toggling a switch takes effect within ~1 s without restarting Douyin.

## Tech stack

- Kotlin 2.2 + Jetpack Compose (Material 3) for the settings UI
- Legacy Xposed API (`de.robv.android.xposed:api:82`, `compileOnly`)
- SharedPreferences + exported `ContentProvider` (`ConfigProvider`) for cross-process configuration
- Gradle 9.6 / AGP 9.5.3, minSdk 32, compileSdk 37

## Requirements

- Android device with root + **LSPosed** (Zygisk) enabled
- Android Studio / JDK 17+ and the Android SDK (`local.properties` → `sdk.dir`)
- Douyin 40.7.0 installed on the device (hook targets are version-specific)

## Build

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Run unit tests:

```bash
./gradlew :app:testDebugUnitTest
```

## Install & enable

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then open **LSPosed Manager → Modules → hk抖音**, enable it, check the scope **抖音 (com.ss.android.ugc.aweme)**, and force-stop / restart Douyin.

Verify hooks are loaded:

```bash
adb logcat -s HkDouyin
```

You should see `[HkDouyin] hooks installing on com.ss.android.ugc.aweme ...` followed by the installed hook lines.

## Project structure

```
app/src/main/
  AndroidManifest.xml                # xposed metadata, ConfigProvider, MainActivity
  assets/xposed_init                 # entry class: ...xposed.XposedInit
  java/com/boxiaolanya2008/douyin/
    MainActivity.kt                  # Compose settings screen
    config/ModuleConfig.kt           # config keys + defaults + snapshot
    config/ConfigProvider.kt         # cross-process config provider
    config/RemoteConfig.kt           # Xposed-side config client
    xposed/XposedInit.kt             # IXposedHookLoadPackage entry
    xposed/NoWatermarkHook.kt        # watermark-free save hook
    xposed/AntiRecallHook.kt         # anti-recall hooks
    xposed/AdBlockHook.kt            # feed ad filter hooks
    xposed/HookLog.kt                # unified logcat + LSPosed log
  res/values, res/values-zh-rCN     # i18n: English + Simplified Chinese
analysis/                            # decompiled Douyin 40.7.0 smali (not shipped)
tools/scan_smali.py                  # analysis helper script
docs/                                # spec, architecture, acceptance, progress
```

## Development conventions

- Never fail Douyin startup: every hook group is installed inside `runCatching` and uses `XC_MethodHook` defensively.
- All hook targets are documented with the Douyin version they were verified against; re-check smali before bumping the target version.
- UI strings must live in `res/values/strings.xml` and `res/values-zh-rCN/strings.xml`.
- Log through `HookLog` (`TAG = HkDouyin`) so on-device verification is possible via logcat.

## Known limitations

- Hook targets are **obfuscated class names specific to Douyin 40.7.0** (`X.0wW4`, `X.1UdX`, `X.1UdN`). Other Douyin versions will need updated names; hooks fail safe (logged, no crash).
- Some Douyin processes or dynamic plugins may use different save/recall paths; only paths present in the base APK were analysed.
- Saving is only changed for the “Save to album” share-panel flow that uses the `video_play_list` Bundle (see `docs/ANALYSIS.md`).
- The end-to-end device verification (real save + second-account recall) requires the phone to be connected and is tracked in `docs/PROGRESS.md`.

## Contributing

1. Decompile the target Douyin version with `java -jar apktool_3.0.3.jar d -r base.apk -o analysis/decoded/douyin` (resources skipped).
2. Locate hook targets in smali, update the hook classes and `docs/ANALYSIS.md`.
3. Build, install, and verify with `adb logcat -s HkDouyin`.
4. Update `docs/PROGRESS.md` and acceptance records.
