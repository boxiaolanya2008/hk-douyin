# Hook points — Douyin 40.7.0 (400701)

| Feature | Class / method | Behaviour |
|---|---|---|
| Watermark-free save | `X.0wW4.LJIILLIIL(Lcom/ss/android/ugc/aweme/feed/model/Aweme;Landroid/content/Context;Landroid/os/Bundle;Landroid/os/Bundle;)V` | after: replace Bundle arg[2] key `video_play_list` with URLs from `Aweme.video` fields `d`/`a`/`b` (`play_addr_h264`/`play_addr`/`play_addr_265`); remove `has_watermark`. Original uses `Video.v` = `download_addr`. |
| Anti-recall (display) | `com.bytedance.im.core.model.Message.isRecalled()Z` | before: result = false |
| Anti-recall (marking) | `X.1UdX.y3(Lcom/bytedance/im/core/model/Message;)Ljava/lang/Boolean;` | before: result = Boolean.TRUE, skip original (`s:is_recalled` / `s:recall_role` not written) |
| Recall observer (log only) | `X.1UdN.V2(CommonPreSaveData, com.bytedance.im.core.proto.MessageBody, CommandMessage)` | after: log ext keys when `s:is_recalled` or `s:recalled` is `true` |
| Feed ads | `com.ss.android.ugc.aweme.feed.model.Aweme.getAd()Z` | before: result = false |
| Feed ads | `com.ss.android.ugc.aweme.feed.model.Aweme.getIsAdAweme()Z` | before: result = false |

## Model field map (Video)

- `a` = `play_addr`, `b` = `play_addr_265`, `d` = `play_addr_h264` (all `VideoUrlModel`, list at `UrlModel.urlList`)
- `v` = `download_addr`, `z` = `new_download_addr`, `A` = `download_suffix_logo_addr`, `B` = `ui_alike_download_addr`, `D` = `caption_download_addr`
- `w` = `has_watermark`

## Backlog targets

- Update popups: `com.ss.android.ugc.aweme.update.*` (`UpdateHelper`, `update.popview.UpdateDialogTrigger`).
- Splash ads: `com.bytedance.ies.ugc.aweme.commercialize.splash.service.SplashAdServiceImpl`, `...core.SplashService`, `...show.SplashAdActivity`.
