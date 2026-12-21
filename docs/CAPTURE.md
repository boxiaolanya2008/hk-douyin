# 电脑连手机抓包脚本（防 VPN / 代理检测）

脚本位置：

- `tools/capture/douyin_capture.py`（Python 3，仅用标准库 + adb）
- `tools/capture/capture.cmd`（Windows 双击/命令行入口）

## 原理：为什么不会被抖音检测到

1. **抓包在手机本机完成**：通过 `adb shell su -c tcpdump ...` 用 root 直接在手机网卡上抓包，不创建 VPN 服务、不设置 HTTP 代理，抖音的 VPN / 代理检测看到的就是正常网络，无从检测。
2. **不经过电脑代理**：流量全程在手机上，只有抓完的 `.pcap` 才会 `adb pull` 到电脑，不存在“代理特征”。
3. **模块辅助**：
   - 模块的“隐藏 VPN / 代理检测”默认开启；即使你同时开着 VPN/抓包 App，也会在抖音进程内隐藏 VPN/代理状态；
   - 如果抓包时想同时看模块功能日志，加 `--logcat` 会保存 `HkDouyin` 日志。

## 前置条件

- 手机已开启 USB 调试并连接电脑（`adb devices` 能看到 `device`）
- 手机已 root（`su` 可用），系统里有 `tcpdump`（本机测试设备路径 `/system/bin/tcpdump`，脚本会自动探测常见路径）
- 模块 `hkDouyin` 已安装并在 LSPosed 中勾选抖音（可选，但推荐开启“隐藏 VPN / 代理检测”）

## 用法

在项目根目录执行：

```bash
# 默认：抓所有网卡全部流量，Ctrl+C 停止并把 pcap 拉到 captures/
python tools/capture/douyin_capture.py

# Windows 也可以直接：
tools\capture\capture.cmd

# 只抓 HTTPS 443 端口，同时保存模块日志，结束后自动用 Wireshark 打开
python tools/capture/douyin_capture.py --filter "tcp port 443" --logcat --open

# 指定输出目录 / 多设备时指定序列号 / 定时 30 秒自动停止
python tools/capture/douyin_capture.py --out D:\caps --serial 3B669V01AG200000 --duration 30
```

流程：
1. 脚本检查设备、root、tcpdump，并打印模块安装状态和当前是否有 VPN 网卡
2. 开始抓包后，在手机上打开抖音做你要抓的操作（例如进“找回账号”、刷视频、保存作品等）
3. 回到终端按 `Ctrl+C`，脚本会停止 tcpdump、把 `.pcap` 拉到 `captures/douyin_<时间>.pcap`（带 `--logcat` 时同时生成 `hk_douyin_<时间>.log`）

## 结果说明

- `.pcap` 可以用 Wireshark 打开：能看到域名、IP、TLS 握手、SNI、包大小与时间线
- HTTPS 的正文是 TLS 加密的，pcap 里看不到明文 JSON；要看接口明文需要 MITM 代理 + 证书信任（更复杂，且需要模块隐藏代理/证书检测），本脚本走的是“无代理、不可检测”的路线
- 模块 `account_probe` 日志（可在模块 App 的日志界面或 `--logcat` 文件里看）会打印命中关键词的接口 URL 与昵称/脱敏字段，可与 pcap 对照分析
