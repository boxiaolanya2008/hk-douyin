# Progress

Updated: 2026-12-20

## Done

- [x] Stage 0: environment recon (project scaffold, JDK 17, Android SDK 37, adb, apktool 3.0.3, LSPosed v2.0.1 on PLR110/Android 17).
- [x] Pulled Douyin 40.7.0 `base.apk` (360 MB, 55 dex) into `analysis/raw/base.apk`.
- [x] Decoded smali only with `apktool_3.0.3.jar d -r` → `analysis/decoded/douyin` (resources skipped).
- [x] Analysis of save/download, IM recall and ad model hook points → `docs/ANALYSIS.md`.
- [x] Implemented module code: XposedInit, NoWatermarkHook, AntiRecallHook, AdBlockHook, HookLog, ConfigProvider/RemoteConfig/ModuleConfig, Compose settings UI with en + zh-CN strings.
- [x] `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk` (BUILD SUCCESSFUL).
- [x] `./gradlew :app:testDebugUnitTest` → 4/4 passed.
- [x] Verified APK packaging (xposed_init, manifest metadata, provider export) with unzip + aapt2.

## Round 3 (2026-12-20)

- [x] Added `DownloadUnlockHook` + `enable_unlock_download` toggle (default on): unlocks save for AI-generated / `allow_download=false` / `prevent_download` / link-only restricted videos; wired into config provider, UI (6 switches), en/zh strings, unit tests. Build + 4/4 tests pass. Device untouched per user request.

## Round 4 (2026-12-20)

- [x] Recovered `LX/0wSc` (DownloadAction) via `dexdump` of classes27.dex (Windows case collision with `LX/0wSC`).
- [x] Added hooks: `X.0wSc.LIZ(Aweme,Z)` → false; `ConsumerPermissionServiceImp.LJ(Aweme)` result forced to `LX/0wQU(NORMAL, ...)` (fixes “作品暂时无法保存,链接已复制” and author-disabled downloads). Build + 4/4 tests pass.
- [x] Watermark hardening: overwrite `Video.v/z/A/B/D` with clean play address in `0wW4.LJIILLIIL` and `ShareDependServiceImpl/DMTImpl.LJJLIIIIJ` (share copy).
- [ ] On-device verification pending (device untouched per user request).

## Round 5 (2026-12-20)

- [x] Found recall persistence gap: `X.1Ud3` (RecallMsgCmdProcessor) and `X.1Ubg` override `V2/e0` on `X.1UdN`, and `X.1Ud3` writes recalled state to SQLite via `g3`/`f3`/`updateMsgOnRecall` — this caused recalled messages to remain cached/recalled after restart.
- [x] AntiRecallHook hardened: skip `X.1Ud3.V2/e0` (and fallback `f3/g3`), skip `X.1UdX.k3`, sanitize ext on all three command-save classes, `Message.getExtValue` returns null for recall keys. Build + 4/4 tests pass (APK 23:29).

## Round 6 (2026-12-20)

- [x] Added `RecallTip` + `RecallTipHook`: recalled messages (intercepted recalls + old cached messages with recall ext) keep original text and get `tip: 可能是撤回消息` appended below in chat text cells (`AbsTextCellLogic.LJJIJIIJIL`). Integrated marking in `AntiRecallHook`. Build + 4/4 tests pass; verified `RecallTip`/`RecallTipHook`/tip string present in APK classes8.dex.

## Round 7 (2026-12-20)

- [x] Recall tip refined: uppercase `TIP: 可能是撤回消息`, rendered on its own line with grey smaller hint styling (SpannableStringBuilder, preserves original spans). Build + 4/4 tests pass; TIP string verified in APK classes8.dex.

## Round 8 (2026-12-20)

- [x] Added Feed Monitor: `FeedMonitorHook` (bytedance retrofit2 `SsHttpCall.getResponseWithInterceptorChain`), `FeedMonitorStore`, `ConfigProvider.pushFeedRecord/getFeedRecords/clearFeedRecords`, `FeedMonitorActivity` screen, `enable_feed_monitor` switch + entry card, en/zh strings. Build + 4/4 tests pass.

## Round 9 (2026-12-21)

- [x] Feed monitor fix pass: response body read via `getBody()` (was wrong `body()`), accept `/aweme/v1/feed` and `/aweme/v2/feed` plus any `/aweme/.../feed`, added NetX `PartnerInterceptor.intercept` hook and diagnostic logs for unmatched feed URLs / unreadable bodies. Build + 4/4 tests pass.

## Round 10 (2026-12-21)

- [x] Removed feed monitor feature (FeedMonitorHook, FeedMonitorActivity, FeedMonitorStore, ConfigProvider feed endpoints, `enable_feed_monitor` switch, strings, manifest activity) per user request.
- [x] Added `docs/VIRAL_GUIDE.md` (10k+ views playbook and avoiding recommendation throttling), cleaned READMEs and docs references, linked from READMEs. Build + tests pass.

## Round 11 (2026-12-21)

- [x] Rewrote `docs/VIRAL_GUIDE.md` for high-tier growth targets (100k / 1M / 10M / 100M+ views): tier gates, seven-factor formula, five viral topic models, script/production standards, amplification ops (comment ops, homepage/series/live/DOU+, hot topics, matrix), high-traffic risk control, tier data benchmarks, replication SOP, 30-day sprint plan.

## Round 12 (2026-12-21)

- [x] Added `AccountRecoverProbeHook` (read-only interception probe for the "find/recover account" page): hooks bytedance-retrofit2 `SsHttpCall.getResponseWithInterceptorChain()` for account/recover-related URLs and logs request URL + nickname/mask-related JSON fields, hooks `WebView.loadUrl` to log candidate H5 page URLs. Build + 4/4 tests pass.
- Note: base APK has no native candidate-list model/endpoint for this page; nickname masking is likely applied server-side (H5/dynamic page), so this probe gathers runtime evidence before any unmasking patch is possible.

## Round 13 (2026-12-21)

- [x] Fixed profile-page jank: `HotConfig.current()` no longer performs synchronous Provider IPC on the calling thread (moved to a background `hk-config-poller` daemon thread, 800 ms interval, volatile snapshot read in hooks); cached reflected `Field` lookups in `NoWatermarkHook`; sampled reflection logging in `AdBlockHook`. Build + 4/4 tests pass.

## Round 14 (2026-12-21)

- [x] Added real-time Log Viewer: HookLog asynchronously pushes logs from Douyin process via ConfigProvider.pushLog to LogStore (ring buffer 500 lines); LogViewerActivity polls every 500 ms with pause/resume/clear, monospace cards, error highlighting. Added entry card in MainActivity.
- [x] Added missing toggle for the account-recovery probe (enable_account_probe, default on, hot reload). Build + 4/4 tests pass.

## Round 15 (2026-12-21)

- [x] Fixed multi-process hook storm seen in logs: XposedInit now installs only in the main process (`lpparam.processName == com.ss.android.ugc.aweme`) and only once per process (AtomicBoolean), eliminating dozens of repeated full hook-install sequences from :push/:webview/other processes; logs much quieter.
- [x] Fixed ScreenshotHook `NoSuchMethodError: PhoneWindow#setFlags(int,int)#exact` on Android 17: reflect over PhoneWindow class hierarchy, hook every declared setFlags(int,int)/addFlags(int) via XposedBridge.hookMethod.
- Build + 4/4 tests pass.

## Round 16 (2026-12-21)

- [x] Account recover probe broadened after "no capture" feedback: network keywords include account/passport/login/recover/retrieve/find/uid/register/user search; logs nick/mask/mobile/phone JSON fields; hooks all WebView.loadUrl overloads + loadDataWithBaseURL + BulletContainerView.loadUri + LynxView.renderTemplateWithBaseUrl/loadTemplate; subprocesses now install only this lightweight probe (main hooks stay main-process only); same URL throttled 10s. Build + 4/4 tests pass.

## Round 17 (2026-12-21)

- [x] Added `VpnHideHook` + `enable_hide_vpn` toggle (default on): hides TRANSPORT_VPN from NetworkCapabilities.hasTransport/getTransportTypes/getTransportInfo, returns null for ConnectivityManager.getDefaultProxy / android.net.Proxy.getDefaultHost, hides http(s)/socks proxy System.getProperty keys. Wired into config/provider/UI/strings/tests; build + 4/4 tests pass.

## Round 18 (2026-12-21)

- [x] Fixed recover-account white screen risk: AccountRecoverProbeHook.readBody now only reads repeatable in-memory body types (TypedByteArray/TypedString) and skips streaming/other TypedInput implementations, avoiding consuming the response stream before Douyin's converter parses it (broadened probe keywords — account/login/uid — could match login/account APIs and break their responses). Build + 4/4 tests pass.

## Round 19 (2026-12-21)

- [x] VpnHideHook reworked to fix white screen: removed System.getProperty proxy-props hook; getTransportInfo()/hasTransport()/getDefaultProxy()/android.net.Proxy hooks now skip callers inside the network stack (Chromium/Cronet/TTNet/OkHttp/WebView/system networking) via stack-frame filter, so TTNet/WebView keep real transport info and don't NPE or lose connectivity, while app-level VPN/proxy detection still sees no VPN/no proxy. Build + 4/4 tests pass.

## Round 20 (2026-12-21)

- [x] Added PC capture scripts `tools/capture/douyin_capture.py` + `capture.cmd` + `docs/CAPTURE.md`: device-side root tcpdump via adb (no VPN/proxy -> undetectable), checks device/root/tcpdump/module/VPN interfaces, optional `--logcat`, `--filter`, `--duration`, `--open` (Wireshark), pulls pcap to `captures/`. Smoke-tested on connected device: captured 1.45 MB pcap in 4 s and pulled successfully.

## Round 21 (2026-12-21)

- [x] Added in-app Root System Proxy tool (`ProxyToolActivity` + settings entry card): set/clear Android global `http_proxy` via `su -c settings put/delete global http_proxy`, shows root uid + current proxy value, host/port inputs, anti-detection checklist showing hide-vpn switch state. Used with VpnHideHook (stack-filtered) to test whether system-proxy capture can bypass Douyin detection. Build + 4/4 tests pass.

## Round 22 (2026-12-21)

- [x] Per user request: removed PC-side capture scripts/docs (tools/capture, docs/CAPTURE.md); keep phone-only Root System Proxy tool in app.
- [x] VpnHideHook: removed network-stack caller whitelist so VPN/proxy hiding applies to every caller; added NetworkInterface hiding (getNetworkInterfaces/getByName filter tun/ppp/wg/ipsec, keep tunl0); System.getProperty proxy hook stays removed. Build + 4/4 tests pass.
- [ ] 找回账号 page implementation still not present in base APK (only resource strings); probe active, waiting for runtime `account_probe:` logs.

## Round 23 (2026-12-21)

- [x] From user's hook_logs(1).txt identified the recover-account page: H5 page (`browser.cn.js?bid=douyin_account_recover`) and API `https://aweme.snssdk.com/passport/user/recall/filter_user/?request_tag_from=h5...`; response body type `BaseSsCall$1` (streaming) was skipped to avoid white screen.
- [x] Added non-destructive tee capture: hooks `X.1PHB.<init>(InputStream,SsCall)` / `X.1PH6.<init>(InputStream,SsCall,BaseHttpRequestInfo)`, wraps input stream with TeeInputStream for recall/filter_user URLs and logs full JSON body (`account_probe: recall body=...`) without consuming Douyin's stream. Build + 4/4 tests pass.

## Round 24 (2026-12-21)

- [x] Second log (hook_logs(2)) confirmed recover-account H5 URL (`account_rebind_auth_verify`), API `/passport/user/recall/filter_user/?request_tag_from=h5` and `/passport/safe/query_account/`; constructor-based tee produced no output, so switched to read-side capture: hook `BaseSsCall$1.LIZ()` to register the returned stream + request URL, hook `X.1PHB`/`X.1PH6` `read` overloads to copy bytes on success and log full JSON at EOF (-1). Build + 4/4 tests pass.

## Round 25 (2026-12-21)

- [x] Third log captured `/passport/user/recall/filter_user/` body via read-side tee: `{"data":{"filter_uids":[...hex...]},"message":"success"}` — filter_uids are hex-encoded ASCII bytes XOR 0x04 (decoded digits e.g. 3308365398448152). Next API `/passport/safe/query_account/` identified as candidate list endpoint; added query_account / safe/query / recall/query URL keys to tee capture (and filtered static .js/slardar noise). Build + 4/4 tests pass.

## Round 26 (2026-12-21)

- [x] Fourth log captured `/passport/safe/query_account/` body: server returns masked nicknames (`b***`, `情***` = first char + ***). Confirmed找 回账号 name masking is server-side privacy design — cannot be restored client-side; documented full flow in docs/ANALYSIS.md §13.

## Round 27 (2026-12-21)

- [x] Removed Root System Proxy tool (ProxyToolActivity, manifest entry, settings card, strings) per user request.
- [x] New custom adaptive app icon: dark indigo/purple gradient background, teal→pink gradient disc with dark center, white play triangle and yellow spark bolt; added monochrome drawable for themed icons. Build + 4/4 tests pass.

## In progress / pending

- [x] Round 2 features implemented: hot reload (`HotConfig`, 400ms TTL), image watermark-free hook, DB-level background anti-recall (`V2`/`e0` ext sanitize + `GlobalMsgObserver` skip), splash ad skip, FLAG_SECURE removal; UI + en/zh strings + unit tests updated; build + 4/4 tests pass.
- [ ] Install APK on device — blocked: `adb devices` shows no device (disconnected during session).
- [ ] Enable module in LSPosed (DB edit or LSPosed Manager) and scope to `com.ss.android.ugc.aweme`.
- [ ] On-device verification C1–C7, iterate on hook points if logs show a different path (especially: image save path may use a non-constructor deserializer; video save flow callers could not be fully traced offline).
- [ ] Project SKILL files (`.agents/skills/`, `.claude/skills/`).

## Next steps when device reconnects

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -c && adb shell am force-stop com.ss.android.ugc.aweme
adb logcat -s HkDouyin
```
