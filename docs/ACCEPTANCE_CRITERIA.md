# Acceptance Criteria

Target device: PLR110 (Android 17 / API 37, arm64-v8a) with LSPosed v2.0.1 (7639), Douyin 40.7.0 (400701).

## A. Build & packaging

| ID | Criterion | Verification | Status |
|---|---|---|---|
| A1 | `./gradlew :app:assembleDebug` succeeds | build log | PASS |
| A2 | APK contains `assets/xposed_init` → `com.boxiaolanya2008.douyin.xposed.XposedInit` | `unzip -l` | PASS |
| A3 | Manifest has `xposedmodule`, `xposeddescription`, `xposedminversion=93`, `xposedscope` | `aapt2 dump xmltree` | PASS |
| A4 | `ConfigProvider` exported with authority `com.boxiaolanya2008.douyin.config` | `aapt2 dump xmltree` | PASS |
| A5 | Xposed API classes are not packaged in the APK (`compileOnly`) | unzip dex check | PASS |

## B. Unit tests

| ID | Criterion | Verification | Status |
|---|---|---|---|
| B1 | `./gradlew :app:testDebugUnitTest` passes (4 tests) | JUnit XML report | PASS |

## C. On-device runtime (requires connected device)

| ID | Criterion | Verification | Status |
|---|---|---|---|
| C1 | Module installed and enabled in LSPosed with scope `com.ss.android.ugc.aweme` | LSPosed DB / logcat | PENDING (device disconnected) |
| C2 | logcat shows `hooks installing on com.ss.android.ugc.aweme v40.7.0(400701)` and all 3 hook groups installed | `adb logcat -s HkDouyin` | PENDING |
| C3 | Settings screen launches and toggles persist; disabled feature logs no hooks | manual + logcat | PENDING |
| C4 | Watermark-free save: save a video via “保存到相册” → log shows `replaced video_play_list original=N -> clean=M`; saved video has no Douyin watermark | logcat + pull file + inspect frame | PENDING |
| C5 | Anti-recall: message recalled from second account still shows original content; log shows `blocked recall mark on msgId=...` | manual + logcat | PENDING |
| C6 | Feed ads: ad video no longer renders ad components; log shows `filtered ad aweme via getAd()` | manual + logcat | PENDING |
| C7 | Douyin cold start and normal browsing have no crash caused by module | logcat crash buffer | PENDING |
| C8 | Hot reload: toggle a switch in module UI while Douyin is running → logcat shows `hot_config reloaded: ...` within ~1s and the feature stops/starts without restarting Douyin | logcat + manual | PENDING |
| C9 | Image save: save an image note → log shows `image downloadUrlList replaced old=N -> free=M`; saved image has no watermark | logcat + pull file | PENDING |
| C10 | Background anti-recall: recall from second account while Douyin is in background / chat not open → log shows `stripped recall ext` or `blocked recall mark`; opening chat later still shows original content | logcat + manual | PENDING |
| C11 | Splash skip: cold start → log shows `SplashAdActivity dismissed` and no splash ad is shown | logcat + manual | PENDING |
| C12 | Screenshot: protected page (e.g. live room) can be captured; log shows `stripped FLAG_SECURE` | manual + logcat | PENDING |
