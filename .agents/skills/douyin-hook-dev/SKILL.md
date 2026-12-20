---
name: douyin-hook-dev
description: Develop and maintain the hkDouyin LSPosed module hooking Douyin 40.7.0 (watermark-free save, anti-recall, ad filter). Use when editing hooks, updating for a new Douyin version, or verifying on a connected device.
---

# douyin-hook-dev

## Purpose

Guide changes to this repository: locate/verify smali hook points in the decompiled Douyin 40.7.0 APK, update the Kotlin hook classes, build the LSPosed module, and verify it on a rooted device.

## When to use

- Adding or fixing an Xposed hook in `app/src/main/java/com/boxiaolanya2008/douyin/xposed/`.
- Supporting a new Douyin version (obfuscated class names change).
- Debugging why a feature does not fire on device.

## Inputs

- `analysis/raw/base.apk` (pulled from device) or a fresh APK for the new version.
- `apktool_3.0.3.jar` at repo root.
- Connected adb device with LSPosed.

## Steps

1. Decode smali only (no resources): `java -jar apktool_3.0.3.jar d -r -f analysis/raw/base.apk -o analysis/decoded/douyin`.
2. Find targets in `analysis/decoded/douyin/smali*` (see `references/hook-points.md` for current signatures). Use targeted `rg` on specific package dirs — avoid full-tree recursive searches, they are slow on this 4 GB / 600k-file tree.
3. Update the hook class and `docs/ANALYSIS.md`.
4. Build: `JAVA_HOME=/d/jdk-17.0.2 ./gradlew :app:assembleDebug` (use JDK 17; Android Studio's bundled jbr is broken on this machine).
5. Test: `./gradlew :app:testDebugUnitTest`.
6. Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
7. Enable in LSPosed (scope `com.ss.android.ugc.aweme`), restart Douyin, check `adb logcat -s HkDouyin`.

## Constraints

- Never decode resources (`-r` flag).
- Hook callbacks must never throw; wrap reflection and always fail safe.
- Do not launch parallel long-running searches; run targeted, bounded commands.
- Keep all UI strings in `res/values/strings.xml` and `res/values-zh-rCN/strings.xml`.

## Error handling

- `ClassNotFoundException` / `NoSuchMethodError` in logs → the obfuscated name changed; re-locate in smali for the installed version.
- `hooks installing ...` missing in logcat → module not enabled/scoped in LSPosed, or wrong process.

## Acceptance

- Build succeeds, unit tests pass, logcat shows the hook-installed lines, and the specific feature behaviour is observed on device.
