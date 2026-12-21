# Douyin 40.7.0 Analysis Notes

Source: `base.apk` pulled from device (`com.ss.android.ugc.aweme`, versionName 40.7.0, versionCode 400701, 55 dex).
Decoded with `apktool_3.0.3.jar d -r` (resources **not** decoded; `-r` only baksmalis dex files).

## Target package facts

- Application class: `com.ss.android.ugc.aweme.app.host.AwemeHostApplication`
- Launcher: `com.ss.android.ugc.aweme.splash.SplashActivity`
- Model classes are lightly obfuscated (fields renamed to single letters, but kept `@SerializedName` annotations and readable getters).

## 1. Watermark-free save

Model facts:

- `com.ss.android.ugc.aweme.feed.model.Aweme` → field `video: Lcom/ss/android/ugc/aweme/feed/model/Video;`
- `com.ss.android.ugc.aweme.feed.model.Video` → `@SerializedName` annotated fields:
  - `a` = `play_addr` (`VideoUrlModel`) — playback, no watermark
  - `b` = `play_addr_265` (`VideoUrlModel`)
  - `d` = `play_addr_h264` (`VideoUrlModel`)
  - `v` = `download_addr` (`UrlModel`) — download address, carries watermark
  - `z` = `new_download_addr`, `A` = `download_suffix_logo_addr`, `B` = `ui_alike_download_addr`, `D` = `caption_download_addr`
  - `w` = `has_watermark`
- `com.ss.android.ugc.aweme.feed.model.VideoUrlModel` extends `com.ss.android.ugc.aweme.base.model.UrlModel`, which declares `urlList:Ljava/util/List;`.

Share/save bundle builder:

- `X.0wW4.LJIILLIIL(Lcom/ss/android/ugc/aweme/feed/model/Aweme;Landroid/content/Context;Landroid/os/Bundle;Landroid/os/Bundle;)V`
  reads `Video.v.urlList` into the output Bundle key `video_play_list` (StringArrayList), together with `aweme_vid`, `video_cover`, `aweme_duration`, etc.

Hook strategy: `afterHookedMethod` on `X.0wW4.LJIILLIIL`, replace `video_play_list` with the URL list from `Video.d` (h264) → `Video.a` → `Video.b`, remove `has_watermark`. Original call still runs so all other metadata stays valid.

Caveat: only one occurrence of the literal `video_play_list` was found in the base APK (inside `X.0wW4`). If the save flow in some builds/processes reads download addresses from another bundle key or a dynamic plugin, additional hook points must be added after on-device testing.

## 2. Anti message recall

IM core (`com.bytedance.im.core.*`):

- `com.bytedance.im.core.model.Message.isRecalled()Z` reads ext key `s:is_recalled` == `"true"`.
- Recall command handling: `X.1UdX.k3(LX/1Uo9;LX/1UZ3;)V`
  - if `p1.b3()` is true: reads the `Message` (arg index 0 of `1Uo9`), calls `X.1UdX.y3(Message)Boolean`, then posts `X.1UdY` runnable (which calls `onRecallMessage` on observers when `y3` returned true).
  - `X.1UdX.y3(Message)`: `getExt().put("s:is_recalled","true")`, writes `s:recall_role` / `s:text_recall_timestamp`, deletes mentions, updates conversation state. It does **not** overwrite the message text content.
- App observer: `com.ss.android.ugc.aweme.im.sdk.chat.GlobalMsgObserver.onRecallMessage(Message)` also sets `s:is_recalled=true` into the conversation last-message property ext.
- Recall UI cell: `com.ss.android.ugc.aweme.im.business.chat.msgcell.common.content.recallcell.RecallTextCellLogic`.

Hook strategy:
1. `Message.isRecalled()Z` → always `false` (last line of defence for UI rendering).
2. `X.1UdX.y3(Message)` → skip original, return `Boolean.TRUE` (keeps SDK flow consistent, prevents `s:is_recalled` from being written by the main recall path).
3. Read-only observer on `X.1UdN.V2(CommonPreSaveData, MessageBody, CommandMessage)` logging when incoming command ext contains `s:is_recalled`/`s:recalled` (used to discover alternative paths during device testing).

## 3. Feed ads

`com.ss.android.ugc.aweme.feed.model.Aweme`:

- field `isAd:Z`
- `getIsAdAweme()Z` returns `isAd`
- `getAd()Z` returns `isAd && getAwemeRawAd() != null`
- `isAdNearbyCard()Z` checks `adNearbyCardStruct != null`

Hook strategy: `getAd()` and `getIsAdAweme()` return `false`; log when the underlying `isAd` field was true (throttled).

## 4. Image watermark-free save

- `com.ss.android.ugc.aweme.feed.model.Aweme.images` → `List<com.ss.ugc.aweme.ImageUrlStruct>`.
- `com.ss.ugc.aweme.ImageUrlStruct` has public mutable fields:
  - `downloadUrlList` (`@SerializedName("download_url_list")`) — watermarked download URLs
  - `watermarkFreeDownloadUrlList` (`@SerializedName("watermark_free_download_url_list")`) — clean URLs
  - `urlList` (`@SerializedName("url_list")`) — display URLs
- Hook: `XposedBridge.hookAllConstructors(ImageUrlStruct)` → after ctor, if `watermarkFreeDownloadUrlList` has http URLs, set `downloadUrlList` to a copy of it. (Works when model is built through constructors/builders; if Gson uses Unsafe allocation in some path, verify on device via logs.)

## 5. Background anti-recall (DB-level paths)

- `X.1UdN.V2(CommonPreSaveData, MessageBody, CommandMessage)` handles update-message-ext commands (`MESSAGE_TYPE_UPDATE_MESSAGE_EXT`): merges `MessageBody.ext` into the target message (`ConvertUtils.S2`) and persists via `DbUpdateMessageParam` / `UPDATE_PARAM_BY_PARAMETER`. `s:is_recalled`/`s:recalled` in body ext drive the recall branch and are persisted.
- `X.1UdN.e0(int, CommandMessage, MessageBody)` is the other command-save entry referencing `s:is_recalled`.
- `GlobalMsgObserver.onRecallMessage(Message)` (app layer, `com.ss.android.ugc.aweme.im.sdk.chat`) re-marks the conversation's last message ext with `s:is_recalled=true`.
- Hook strategy: in `V2`/`e0` before-hooks remove `s:is_recalled`, `s:recalled`, `is_recalled`, `s:recall_role` and any `s:recall*` keys from `MessageBody.ext` (mutable map); skip `GlobalMsgObserver.onRecallMessage`. Combined with `isRecalled()=false` and `y3` no-op.

## 6. Splash ad activity & screenshot flag

- Splash ad UI activity: `com.bytedance.ies.ugc.aweme.commercialize.splash.show.SplashAdActivity` (launcher splash is a different class `com.ss.android.ugc.aweme.splash.SplashActivity`, untouched). Hook `onCreate(Bundle)` after → `finish()`.
- `SplashAdServiceImpl.LJJIFFI(AwemeRawAd, String, String, Map, Map)V` skipped when blocking splash (report/preload side).
- Screenshot: framework `com.android.internal.policy.PhoneWindow#setFlags(int,int)` / `addFlags(int)`; strip `WindowManager.LayoutParams.FLAG_SECURE`.

## 7. Hot reload

- `XposedInit` installs all hook groups unconditionally after `Application.attach`.
- `HotConfig.current()` returns a `ModuleConfig.Snapshot` refreshed at most every 400 ms via `ConfigProvider` (`content://com.boxiaolanya2008.douyin.config`, method `getConfig`). Failed reads keep the last snapshot.

## 8. Download restrictions (AI-generated videos / link-only restricted videos)

- `VideoControl` (`smali_classes46/.../feed/model/VideoControl.smali`) carries `allowDownload:Boolean` (`allow_download`), `preventDownloadType:Int` (`prevent_download_type`), `allowShare/shareGrayed`, `allowRecord` (`allow_record`), `downloadSetting`.
- `Aweme.preventDownload:Z` (`prevent_download`) and `Aweme.downloadWithoutWatermark:Z` (`without_watermark`).
- `LPPSaveVideoModule.LJIL/LJJIJIL` (long-press panel “保存到相册” visibility):
  - hidden (visibility 8) when `ShareExtServiceImpl.needDownloadAction(aweme, scene)` != true;
  - hidden when `AwemePermissionCtrlUtils.LIZIZ(Aweme)` returns true (checks `allowDownload == FALSE` etc. via `AwemePermissionCtrlUtilsService` in `smali_classes46/.../payment/service/`);
  - hidden when `AwemeUtils.LJJLI` (awemeType 0x87 panoramic video) or `AwemeUtils.LJJIIZ` (awemeType 0xa3) returns true;
  - visible otherwise (plus own-video / flag branch via `AwemeUtils.LJJJI`).
- `AwemeACLStruct$ServerExtra` (`smali_classes27/.../share/`) packs ACL fields for the share panel: `ap` = `Aweme.preventDownload`, `avp` = `VideoControl.preventDownloadType`, `aad` = `User.downloadSetting`.
- Hook `DownloadUnlockHook`: `ShareExtServiceImpl.needDownloadAction` → true; `AwemePermissionCtrlUtils` & `AwemePermissionCtrlUtilsService` `LIZ/LIZIZ(Aweme)` → false; `AwemeUtils.LJJLI/LJJIIZ` → false; `AwemeACLStruct$ServerExtra.LIZ(Aweme)` after → `ap=false`, `avp=0`. All gated by `HotConfig.current().unlockDownload`.

## 9. Real save action: DownloadAction (`LX/0wSc`) — recovered via dexdump (Windows case collision)

Note: on Windows the decoded tree loses one of two classes differing only by case in the same folder
(e.g. `LX/0wSc` vs `LX/0wSC` inside `smali_classes27/X`). `LX/0wSc` was recovered with
`dexdump -d classes27.dex` (dump kept at `analysis/dex27_dump.txt`, class extract `analysis/0wSc_class.txt`);
single-dex re-decode helper output is in `analysis/dex27`.

- `LX/0wSc` implements `com.ss.android.ugc.aweme.sharer.ui.SheetAction`; returned by
  `ShareExtServiceImpl.LJJIJL(Activity, Aweme, String, String, LX/0wSk)` and executed by the long-press “保存到相册” click lambda.
- `LX/0wSc.LIZ(Aweme, Z)Z` (static): returns `true` (block) when not self video and
  `IPrivacyPermissionService.LJJJJIZL(aweme) == 1`. Non-self blocked videos show a toast and stop.
- `LX/0wSc.execute(Context, SharePackage)`:
  - `v4 = ShareDependService.LJJLIIIIJ(aweme)` (copy used downstream);
  - `v2 = IConsumerPermissionService.LJ(v4)` → `LX/0wQU(LIZ: LX/0wQS, LIZIZ: LX/0wSg)`;
    `LX/0wQS` enum: `NORMAL` (0), `GRAYED` (1), `HIDDEN` (2).
  - NORMAL branch → `UGFileUtilsKt.LJIILL(activity, tokenCert, callback)` → real download.
  - non-NORMAL branch → `ShareActionService.LJJJJL/LJFF` then `LX/0wDJ.LIZ(aweme, sharePackage, "作品暂时无法保存,链接已复制")`.
- `ConsumerPermissionServiceImp.LJ(Aweme)` builds `LX/0wQU` via `LX/1ViL.LIZLLL(LX/1WNo)`.

Hook additions (`DownloadUnlockHook`):
- `X.0wSc.LIZ(Aweme, Z)` → `false`;
- `ConsumerPermissionServiceImp.LJ(Aweme)` after → replace result with `LX/0wQU(LX/0wQS.NORMAL, old.LIZIZ)`;
- existing: `needDownloadAction` → true, `AwemePermissionCtrlUtils*` `LIZ/LIZIZ` → false, `AwemeUtils.LJJLI/LJJIIZ` → false, ACL `ap/avp`.

Watermark hardening (`NoWatermarkHook`):
- `Video` download fields `v` (download_addr), `z` (new_download_addr), `A` (download_suffix_logo_addr), `B` (ui_alike_download_addr), `D` (caption_download_addr) are overwritten with the clean play address (`d`/`a`/`b`, i.e. `play_addr_h264`/`play_addr`/`play_addr_265`) and `w` (`has_watermark`) set to false.
- Applied in `0wW4.LJIILLIIL` after-hook and in `ShareDependServiceImpl.LJJLIIIIJ` / `ShareDependServiceDMTImpl.LJJLIIIIJ` after-hook (the Aweme copy used by DownloadAction).

## 10. Recall persistence / cache paths (`LX/1Ud3` RecallMsgCmdProcessor)

- `X.1Ud3` (in `smali_classes46/X/1Ud3.smali`, superclass `X/1UdN`) is the recall command processor (`"RecallMsgCmdProcessor MESSAGE_TYPE_RECALL_MSG_COMMAND"`, `"updateMsgOnRecall"`, `"recall msg execute fail"`):
  - `V2(CommonPreSaveData, MessageBody, CommandMessage)`: finds the local target message by `s:target_server_message_id` / `s:target_client_message_id`, calls `1UdN.Y2(...)` to apply the recall body, `Uil.R2(message, content, bool)` to rewrite content, `g3(preSaveData, message)` to persist, removes target ids from ext map and calls `Message.putExt(map)`.
  - `e0(int, CommandMessage, MessageBody)`: alternate entry, calls `f3(Message)` which does `IIMMsgDaoDelegate.updateMessage(message)` (DB write), wraps result in `LX/1UcZ`.
  - `f3(Message)Z`, `g3(CommonPreSaveData, Message)V`: DB update helpers.
- `X.1Ubg` (`smali_classes46/X/1Ubg.1.smali`, class `LX/1Ubg`, superclass `X/1UdN`) also overrides `V2` and `e0` — the earlier hook on `X/1UdN` alone missed both subclasses, so recalled state could still be persisted to SQLite and reappear after re-entering chat/restart (the “cache” issue).
- `X.1UdX.k3(1Uo9, 1UZ3)`: real-time recall command handler entry (calls `y3` and dispatches `onRecallMessage`); `X.1UcZ` is the command result wrapper with a public no-arg constructor.

AntiRecallHook additions:
- `X.1Ud3.V2` before → return arg0 (`CommonPreSaveData`); `X.1Ud3.e0` before → return new `LX/1UcZ`; fallback skip `X.1Ud3.f3` (→ false) and `g3` (skip).
- `X.1UdX.k3(1Uo9, 1UZ3)` before → skip entirely.
- Recall-ext sanitizer now applied to `X.1UdN`, `X.1Ubg`, `X.1Ud3` (`V2`/`e0`).
- `Message.getExtValue(String)` returns null for `s:is_recalled` / `s:recalled` / `is_recalled` / `s:recall*` keys (so already-cached ext on old messages is also treated as not recalled), alongside `Message.isRecalled()` → false.

## 11. Recall tip (`tip: 可能是撤回消息`)

- Text message rendering: `com.ss.android.ugc.aweme.im.business.chat.msgcell.common.content.root.text.AbsTextCellLogic.LJJIJIIJIL(ILjava/lang/String;ZLjava/util/ArrayList;IZ)Ljava/lang/CharSequence;` builds the final shown CharSequence; `AbsCellLogic.LJIILLIIL()` returns the current `Message`. Only `GroupAssistantAITextCellLogic` also references this signature.
- `RecallTip` keeps an in-process id set (msgId / uuid) fed from: `X.1UdX.y3` message, `X.1UdX.k3` via `1Uo9.U2(0)`, `X.1Ud3.V2/e0` and ext-sanitizer `MessageBody.ext` (`s:target_server_message_id`, `s:target_client_message_id`, `s:client_message_id`, `s:server_message_id`), and `GlobalMsgObserver.onRecallMessage`. Old cached recalled messages are detected by raw `Message.getExt()` containing `s:is_recalled`/`s:recalled` == `"true"`.
- `RecallTipHook` (after `LJJIJIIJIL`): when `antiRecall` is on and the message is recalled, append a separate hint line `"\n" + "TIP: 可能是撤回消息"` using `SpannableStringBuilder` (keeps original spans; tip styled grey 0xFF999999 + RelativeSizeSpan 0.8 so it reads as a hint below the message text). Chat bubbles are Compose-rendered (`MsgCellComposeViewHolder`), so a separate view outside the bubble is not added via Xposed.

## 12. Feed algorithm / recommend feed monitor

- Feed API path observed in app code: `/aweme/v1/feed/`; response model `com.ss.android.ugc.aweme.feed.model.FeedItemList` (fields: `items` = `aweme_list`, `hasMore`, `cursor`, `status_code`, `logPb.imprId`, `extraInfo`, `filterInfos`, `invalidItemCount`, `enableReRank`, ...).
- Network layer: bytedance-retrofit2 (`com.bytedance.retrofit2.*`). `SsHttpCall` is the `Call` implementation; `getResponseWithInterceptorChain()` returns `SsResponse` (`raw()` → `com.bytedance.retrofit2.client.Response` with `body(): TypedInput`; impls: `TypedByteArray`, `TypedString`). `Request.getUrl()` / `getUri()` provide the request URL (path + query).
- > 注：推流采集功能已按用户要求从模块中移除，以下仅保留对客户端推荐流接口的分析结论，供文档参考；不再有对应 hook 代码。
- Hook design (removed): after `SsHttpCall.getResponseWithInterceptorChain()`, filter URL contains `/aweme/v1/feed/`, read `raw().body().in()` bytes (byte-array backed, re-readable, does not consume Douyin's stream), parse JSON: `status_code`, `has_more`, `cursor`, `log_pb.impr_id`, `aweme_list[]` (`aweme_id`, `desc`, `aweme_type`, `is_ads`, `is_aigc_media`, `author.nickname`, `video.duration`, `recommend_info`, `create_time`), query params (`count`, `refresh_index`, `pull_type`, `filter_warn`, `is_non_personalized`, `max_cursor`, `min_cursor`, ...).
- Bugfix (Round 9): `com.bytedance.retrofit2.client.Response` exposes `getBody()` (no `body()`), so the first version returned null body silently; NetX partner `com.ss.android.ugc.aweme.net.partner.ApiFeedTimeHandler` checks both `/aweme/v2/feed/` and `/aweme/v1/feed/`, so the URL filter now accepts v1/v2 and any `/aweme/.../feed` path. Also added a second capture hook on `com.bytedance.frameworks.baselib.netx.partner.NetworkPartnerGroup$PartnerInterceptor.intercept(Interceptor$Chain)` plus throttled diagnostic logs (`non-feed url seen`, `body unreadable`, `not aweme_list JSON`).
- Reporting: `ConfigProvider.call("pushFeedRecord")` (only accepts `com.ss.android.ugc.aweme`) → `FeedMonitorStore` (`filesDir/feed_records.json`, max 60 records) → `FeedMonitorActivity` (Compose) in the module app. Gated by hot-reload switch `feedMonitor` (`enable_feed_monitor`, default on).

## 13. 找回账号 (account_recover) flow — H5 + passport APIs

Observed from runtime probe logs (hook_logs(1)~(4)) on Douyin 40.7.0:

- Page is an H5 web page opened via Bullet WebView (`snssdk1128://webview/`), real URL:
  `https://api.amemv.com/ucenter_web/app/aweme/account_rebind_auth_verify?enter_from=login_panel&use_saas=1&native_enable_preload=1`
  (web analytics script `browser.cn.js?bid=douyin_account_recover`).
- Step 1: `GET https://aweme.snssdk.com/passport/user/recall/filter_user/?request_tag_from=h5&...`
  Response body (streamed via `BaseSsCall$1`):
  `{"data":{"filter_uids":["3737343c...","32323433...","37373531..."]},"message":"success"}`
  `filter_uids` are hex-encoded ASCII digits XOR 0x04 (decoded: `3308365398448152`, `6607084596533128166`, `3315828184745137`).
- Step 2: `GET https://aweme.snssdk.com/passport/safe/query_account/?...`
  Response body example:
  `{"data":{"account":[{"uid_hash":"ea9f...","register_time":"","nickname":"b***","avatar_url":"...","not_login_ticket":"...","reason":"","passport_enterprise_user_type":0,"account_status_code":0,"cert_type":2,"account_type":0,"account_group_id":1,"has_two_element":false},{"uid_hash":"1eec...","nickname":"情***",...}]}}`
- **Conclusion**: the server itself returns masked nicknames (first character + `***`). The full name is never sent to the client, so a client-side hook cannot restore it; the “只显示一个字” behaviour is intended privacy masking, not a bug.
- Probe implementation: `AccountRecoverProbeHook` (read-side tee on `BaseSsCall$1.LIZ()` + `X.1PHB`/`X.1PH6` read methods) — diagnostic only, toggle `enable_account_probe`.

## Other observed areas (not hooked yet)

- Splash / top-view ads: `com.bytedance.ies.ugc.aweme.commercialize.splash.*` (`SplashAdServiceImpl`, `SplashService`, `SplashAdActivity`).
- Update popups: `com.ss.android.ugc.aweme.update.*` (`UpdateHelper`, `update.popview.UpdateDialogTrigger`, ...).
- Download-related model flags: `Aweme.downloadWithoutWatermark` (`@SerializedName("without_watermark")`), `Aweme.preventDownload`.
