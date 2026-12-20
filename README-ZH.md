<div align="center">

<img src="https://img.shields.io/badge/README-中文文档-ff6b6b?style=for-the-badge&labelColor=2b2d42&logo=googletranslate&logoColor=white" alt="中文文档" height="34">
&nbsp;
<a href="README.md"><img src="https://img.shields.io/badge/README-English-4dab7f?style=for-the-badge&labelColor=2b2d42&logo=readme&logoColor=white" alt="English" height="34"></a>

</div>

<div align="center">

<img src="https://img.shields.io/github/stars/boxiaolanya2008/hk-douyin?style=for-the-badge&labelColor=2b2d42&color=ffd43b&logo=github&logoColor=white" alt="GitHub Stars" height="28">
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


# hk抖音

一个用于优化抖音（Android）使用体验的 LSPosed / Xposed 模块。

- 目标应用：`com.ss.android.ugc.aweme` —— 抖音 **40.7.0**（versionCode `400701`）
- 模块包名：`com.boxiaolanya2008.douyin`
- 框架：LSPosed（legacy Xposed API 82，`xposedminversion` 93）

## 功能

| 功能 | 说明 | Hook 点（抖音 40.7.0） |
|---|---|---|
| 无水印保存（视频 + 图片） | 视频：用无水印播放源替换带水印的 `download_addr`；图片：用 `watermark_free_download_url_list` 覆盖 `download_url_list`。 | `X.0wW4.LJIILLIIL(Aweme, Context, Bundle, Bundle)` 替换 Bundle 的 `video_play_list` 为 `Video.d/a/b` 播放地址；`com.ss.ugc.aweme.ImageUrlStruct` 构造后用 `watermarkFreeDownloadUrlList` 覆盖 `downloadUrlList`。 |
| 消息防撤回（后台生效） | 撤回标记在写库前被剔除，即使没进抖音/停留在后台，对方撤回的消息仍保留原始内容。 | `Message.isRecalled()Z` → `false`；`X.1UdX.y3(Message)` 返回 `TRUE` 不写 ext；`X.1UdN.V2/e0` 执行前从 `MessageBody.ext` 剔除 `s:is_recalled` 等 key；跳过 `GlobalMsgObserver.onRecallMessage`。 |
| 信息流去广告 | 信息流中的广告视频不再按广告渲染。 | `Aweme.getAd()Z`、`Aweme.getIsAdAweme()Z` 固定返回 `false`。 |
| 跳过开屏广告 | 启动时立即关闭开屏广告页并拦截其上报。 | `SplashAdActivity.onCreate` 执行后 `finish()`；`SplashAdServiceImpl.LJJIFFI` 直接返回。 |
| 允许截屏 / 录屏 | 移除抖音窗口的 `FLAG_SECURE`。 | `PhoneWindow.setFlags/addFlags` 剥离 `FLAG_SECURE`。 |
| 解除下载限制（AI 视频 / 限制作品） | 绕过下载权限校验，AI 生成视频、作者关闭下载、只给链接的作品也出现“保存到相册”并真正下载。 | `ShareExtServiceImpl.needDownloadAction` → true；`AwemePermissionCtrlUtils*` 的 `LIZ/LIZIZ` → false；`AwemeUtils.LJJLI/LJJIIZ` → false；ACL `ServerExtra.LIZ` 后置 `ap=false, avp=0`；`X.0wSc.LIZ(Aweme,Z)` → false；`ConsumerPermissionServiceImp.LJ(Aweme)` 结果强制为 `LX/0wQU(NORMAL, …)`（避免“作品暂时无法保存,链接已复制”）。 |
| 无水印（加固） | 下载时任何读取 `download_addr` 的路径都拿到播放源。 | `NoWatermarkHook` 把 `Video.v/z/A/B/D` 覆盖为播放地址（`d/a/b`）并把 `has_watermark` 置 false，作用于 `0wW4.LJIILLIIL` 与 `ShareDependServiceImpl/DMTImpl.LJJLIIIIJ` 返回的 Aweme 副本。 |

所有开关默认开启，可在模块设置界面中单独切换。**热加载**：所有 hook 启动时一次性安装，命中时通过 `HotConfig`（400ms TTL 轮询 `ConfigProvider`）实时读取开关，切换后约 1 秒内生效，无需重启抖音。

## 技术栈

- Kotlin 2.2 + Jetpack Compose（Material 3）设置界面
- Legacy Xposed API（`de.robv.android.xposed:api:82`，`compileOnly`）
- SharedPreferences + 导出的 `ConfigProvider`（ContentProvider）实现跨进程配置读取
- Gradle 9.6 / AGP 9.5.3，minSdk 32，compileSdk 37

## 环境要求

- 已 root 并启用 **LSPosed**（Zygisk）的 Android 设备
- JDK 17+ 与 Android SDK（配置 `local.properties` 中的 `sdk.dir`）
- 设备上安装抖音 40.7.0（hook 目标与版本强相关）

## 构建

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew :app:assembleDebug
# APK：app/build/outputs/apk/debug/app-debug.apk
```

运行单元测试：

```bash
./gradlew :app:testDebugUnitTest
```

## 安装与启用

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

然后在 **LSPosed 管理器 → 模块 → hk抖音** 中启用模块，勾选作用域 **抖音（com.ss.android.ugc.aweme）**，强行停止并重新打开抖音。

验证 hook 是否加载：

```bash
adb logcat -s HkDouyin
```

正常应看到 `[HkDouyin] hooks installing on com.ss.android.ugc.aweme ...` 以及各组 hook 安装日志。

## 项目结构

```
app/src/main/
  AndroidManifest.xml                # xposed 元数据、ConfigProvider、MainActivity
  assets/xposed_init                 # 入口类：...xposed.XposedInit
  java/com/boxiaolanya2008/douyin/
    MainActivity.kt                  # Compose 设置界面
    config/ModuleConfig.kt           # 配置 key、默认值、快照
    config/ConfigProvider.kt         # 跨进程配置 Provider
    config/RemoteConfig.kt           # Xposed 侧配置读取客户端
    xposed/XposedInit.kt             # IXposedHookLoadPackage 入口
    xposed/NoWatermarkHook.kt        # 无水印保存
    xposed/AntiRecallHook.kt         # 消息防撤回
    xposed/AdBlockHook.kt            # 信息流去广告
    xposed/HookLog.kt                # 统一日志（logcat + LSPosed 日志）
  res/values, res/values-zh-rCN     # 国际化：英文 + 简体中文
analysis/                            # 反编译得到的抖音 40.7.0 smali（不打包）
tools/scan_smali.py                  # 分析用扫描脚本
docs/                                # 规格、架构、验收标准、进度
```

## 开发规范

- 任何 hook 失败都不能影响抖音启动：每组 hook 都用 `runCatching` 包裹，回调内捕获异常并记录日志。
- 每个 hook 目标都注明已验证的抖音版本；升级目标版本前必须重新核对 smali。
- 界面文案统一放在 `res/values/strings.xml` 与 `res/values-zh-rCN/strings.xml`。
- 日志统一走 `HookLog`（TAG=`HkDouyin`），便于真机 logcat 验证。

## 已知限制

- hook 目标为**抖音 40.7.0 专用的混淆类名**（`X.0wW4`、`X.1UdX`、`X.1UdN`），其它版本需要更新类名；失败时安全降级（仅记录日志，不崩溃）。
- 抖音部分进程或动态插件可能走不同的保存/撤回路径，目前仅分析了 base APK 中存在的路径。
- 无水印保存目前只覆盖使用 `video_play_list` Bundle 的“保存到相册”分享面板流程（详见 `docs/ANALYSIS.md`）。
- 端到端真机验证（真实保存视频 + 第二账号撤回消息）需要设备连接，进度见 `docs/PROGRESS.md`。

## 贡献指南

1. 用 `java -jar apktool_3.0.3.jar d -r base.apk -o analysis/decoded/douyin` 反编译目标版本抖音（跳过资源）。
2. 在 smali 中定位 hook 目标，更新 hook 类与 `docs/ANALYSIS.md`。
3. 构建、安装，并用 `adb logcat -s HkDouyin` 验证。
4. 更新 `docs/PROGRESS.md` 与验收记录。