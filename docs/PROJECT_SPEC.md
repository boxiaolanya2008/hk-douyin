# Project Spec — hk抖音

## Vision

A lightweight, safe LSPosed module that removes the most annoying parts of Douyin 40.7.0 without modifying the APK: watermark-free saving, anti message recall, and feed ad filtering.

## Target users

Rooted Android users running LSPosed who want a cleaner Douyin experience with a simple toggle UI.

## Feature priority

| Priority | Feature | Rationale | Status |
|---|---|---|---|
| P0 | 无水印保存 (watermark-free save) | Explicitly requested; core value. | Implemented (hook on `X.0wW4.LJIILLIIL`) |
| P0 | 消息防撤回 (anti recall) | Explicitly requested. | Implemented (`Message.isRecalled` + `X.1UdX.y3`) |
| P1 | 信息流去广告 (feed ad filter) | High-value “etc.” feature; low risk. | Implemented (`Aweme.getAd/getIsAdAweme`) |
| P1 | In-app toggles + i18n (en / zh-CN) | Control and usability. | Implemented |
| P2 | 去更新弹窗 | Useful, not yet analysed to hook level. | Backlog |
| P2 | 开屏广告跳过 | Explicitly deprioritised by user. | Backlog |
| P3 | 评论/图片批量保存 | Needs more analysis. | Backlog |

## Default decisions

| Decision | Choice | Reason | Adjustable |
|---|---|---|---|
| Language / stack | Kotlin + Compose Material 3 (existing scaffold) | Follow project conventions | Yes |
| Config transport | Exported `ConfigProvider` + SharedPreferences | Works across processes on modern Android/SELinux without world-readable files | Yes |
| Default state | All features ON | Enable-and-go after scoping in LSPosed | Yes |
| Hook failure policy | Fail-safe, log only | Never crash Douyin | Yes |
| Target version | Douyin 40.7.0 (400701) | Device version | Yes |
| i18n | English default + zh-rCN | Project rule | Yes |

## Out of scope

- Modifying or repackaging Douyin APK.
- Bypassing account, payment, or anti-cheat protections.
- Server-side API calls.
