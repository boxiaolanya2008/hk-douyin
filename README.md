<div align="center">

<a href="README-ZH.md"><img src="https://img.shields.io/badge/README-Chinese-ff6b6b?style=for-the-badge&labelColor=2b2d42&logo=googletranslate&logoColor=white" alt="Chinese README" height="34"></a>
&nbsp;
<img src="https://img.shields.io/badge/README-English-4dabf7?style=for-the-badge&labelColor=2b2d42&logo=readme&logoColor=white" alt="English" height="34">

</div>

<div align="center">

<img src="https://img.shields.io/github/stars/boxiaolanya2008/hk-douyin?style=for-the-badge&labelColor=2b2d42&color=ffd43b&logo=github&logoColor=white" alt="GitHub stars" height="28">
&nbsp;
<img src="https://img.shields.io/github/forks/boxiaolanya2008/hk-douyin?style=for-the-badge&labelColor=2b2d42&color=4dabf7&logo=git&logoColor=white" alt="GitHub forks" height="28">
&nbsp;
<img src="https://img.shields.io/github/issues/boxiaolanya2008/hk-douyin?style=for-the-badge&labelColor=2b2d42&color=fa5252&logo=githubissues&logoColor=white" alt="GitHub issues" height="28">
&nbsp;
<img src="https://img.shields.io/github/last-commit/boxiaolanya2008/hk-douyin?style=for-the-badge&labelColor=2b2d42&color=51cf66&logo=git&logoColor=white" alt="Last commit" height="28">
&nbsp;
<a href="https://trendshift.io/"><img src="docs/assets/trendshift-submit.svg" alt="Trendshift - Submit your repository" height="34"></a>
&nbsp;
<a href="https://star-history.com/#boxiaolanya2008/hk-douyin&Date"><img src="https://img.shields.io/badge/Star%20History-view-845ef7?style=for-the-badge&labelColor=2b2d42&logo=starship&logoColor=white" alt="Star History" height="28"></a>

</div>


# hkDouyin

An LSPosed/Xposed module that improves the Douyin experience on Android.

- Target app: `com.ss.android.ugc.aweme` — Douyin **40.7.0** (versionCode `400701`)
- Module package: `com.boxiaolanya2008.douyin`
- Framework: LSPosed (legacy Xposed API 82, `xposedminversion` 93)

## Features

| Feature | What it does | Hook point (Douyin 40.7.0) |
|---|---|---|
| Watermark-free save (video & images) | Video: “Save to album” downloads from the clean playback URL; images: `download_url_list` is replaced with `watermark_free_download_url_list`; all `Video` download address fields are overwritten with the play address. | `X.0wW4.LJIILLIIL(Aweme, Context, Bundle, Bundle)` → replace `video_play_list`; `com.ss.ugc.aweme.ImageUrlStruct` constructors → overwrite `downloadUrlList`; `ShareDependServiceImpl/DMTImpl.LJJLIIIIJ` → patch download fields on the share copy. |
| Unlock download (AI videos & restricted works) | Bypasses download permission checks so AI-generated videos, author-disabled downloads and link-only restricted videos also offer “Save to album” and download for real. | `ShareExtServiceImpl.needDownloadAction` → true; `AwemePermissionCtrlUtils*` `LIZ/LIZIZ` → false; `AwemeUtils.LJJLI/LJJIIZ` → false; `AwemeACLStruct$ServerExtra.LIZ` → `ap=false, avp=0`; `X.0wSc.LIZ(Aweme,Z)` → false; `ConsumerPermissionServiceImp.LJ(Aweme)` → `LX/0wQU(NORMAL, …)`. |
| Anti message recall (background-safe) | Strips recall marks before they reach the database, so messages keep their original content even if Douyin was backgrounded or the chat was never opened. | `Message.isRecalled()Z` → `false`; `Message.getExtValue` → null for recall keys; `X.1UdX.k3/y3` skipped; `X.1Ud3` (RecallMsgCmdProcessor) `V2/e0/f3/g3` skipped; `X.1UdN`/`X.1Ubg`/`X.1Ud3` `V2/e0` ext sanitised; `GlobalMsgObserver.onRecallMessage` skipped. |
| Recall hint | Recalled text messages keep their original text and show a separate grey hint line below: `TIP: ...` (Chinese notice, showing that the message may have been recalled). | `AbsTextCellLogic.LJJIJIIJIL(...)CharSequence` after-hook appends a styled hint line when `RecallTip` detects the message was recalled. |
| Block feed ads | Sponsored videos in the feed are no longer treated as ads. | `Aweme.getAd()Z`, `Aweme.getIsAdAweme()Z` → `false`. |
| Skip splash ads | Dismisses the splash ad activity at launch and skips its report hook. | `SplashAdActivity.onCreate` → `finish()`; `SplashAdServiceImpl.LJJIFFI` skipped. |
| Allow screenshots / recording | Removes `FLAG_SECURE` from Douyin windows. | `PhoneWindow.setFlags/addFlags` strip `FLAG_SECURE`. |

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

Then open **LSPosed Manager → Modules → hkDouyin**, enable it, check the scope **Douyin (`com.ss.android.ugc.aweme`)**, and force-stop / restart Douyin.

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
    xposed/HotConfig.kt              # hot-reload config cache (400 ms TTL)
    xposed/NoWatermarkHook.kt        # watermark-free save hooks
    xposed/DownloadUnlockHook.kt     # download permission unlock hooks
    xposed/DirectDownloader.kt       # fallback in-process downloader for restricted works
    xposed/AntiRecallHook.kt         # anti-recall hooks (real-time + DB-level)
    xposed/RecallTip.kt              # recall tracking + hint text
    xposed/RecallTipHook.kt          # appends the recall hint to text cells
    xposed/AdBlockHook.kt            # feed ad filter hooks
    xposed/SplashAdHook.kt           # splash ad skip
    xposed/ScreenshotHook.kt         # FLAG_SECURE removal
    xposed/HookLog.kt                # unified logcat + LSPosed log
  res/values, res/values-zh-rCN     # i18n: English + Simplified Chinese
analysis/                            # decompiled Douyin smali (git-ignored, not shipped)
tools/                               # analysis helper scripts
docs/                                # spec, architecture, analysis, acceptance, progress
```

## Development conventions

- Never fail Douyin startup: every hook group is installed inside `runCatching` and uses `XC_MethodHook` defensively.
- All hook targets are documented with the Douyin version they were analysed against; re-check smali before bumping the target version.
- UI strings must live in `res/values/strings.xml` and `res/values-zh-rCN/strings.xml`.
- Log through `HookLog` (`TAG = HkDouyin`) so on-device verification is possible via logcat.

## Reverse engineering notes

- Pull the APK from the device and decompile smali only (resources are skipped):

```bash
adb pull "$(adb shell pm path com.ss.android.ugc.aweme | head -1 | cut -d: -f2)" analysis/raw/base.apk
# apktool_3.0.3.jar is not committed to this repo; download it from https://github.com/iBotPeaches/Apktool/releases
java -jar apktool_3.0.3.jar d -r -f analysis/raw/base.apk -o analysis/decoded/douyin
```

- On Windows, classes whose names differ only by case in the same package overwrite each other when decoded; use `dexdump -d` on the specific dex file to recover them (see `docs/ANALYSIS.md`).

## Known limitations

- Hook targets are **obfuscated class names specific to Douyin 40.7.0** (`X.0wW4`, `X.0wSc`, `X.1UdX`, `X.1Ud3`, ...). Other Douyin versions will need updated names; hooks fail safe (logged, no crash).
- Hook points were derived from static smali analysis; end-to-end behaviour on device is tracked in `docs/PROGRESS.md`.
- The recall hint is appended as a styled line inside the text message (grey, smaller font) because chat bubbles are Compose-rendered and cannot be split into separate views via Xposed easily.
- Only text messages get the recall hint; images/videos/voice messages do not.
- Jar archives are git-ignored (except the Gradle wrapper jar), so `apktool_3.0.3.jar` must be obtained separately.

## Contributing

1. Decompile the target Douyin version into `analysis/decoded/douyin`.
2. Locate hook targets in smali, update the hook classes and `docs/ANALYSIS.md`.
3. Build, install, and verify with `adb logcat -s HkDouyin`.
4. Update `docs/PROGRESS.md` and acceptance records.
