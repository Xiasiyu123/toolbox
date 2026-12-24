# 工具箱

> ⚠️ 仅供自己使用，请勿传播。

Kan 自用的两个软件放在同一个仓库里，分别编译、分别安装（两个独立 App，不能合并成一个二进制）。

## ⬇️ 安装包下载（点开直接下）

| 软件 | iOS 版 | Mac 版 | 安卓版 |
|---|---|---|---|
| **追个漫**（追漫） | [zhuigeman-iOS.ipa](https://github.com/Xiasiyu123/toolbox/releases/download/latest/zhuigeman-iOS.ipa) | [zhuigeman-Mac.dmg](https://github.com/Xiasiyu123/toolbox/releases/download/latest/zhuigeman-Mac.dmg) | [zhuigeman-tv.apk](https://github.com/Xiasiyu123/toolbox/releases/download/latest/zhuigeman-tv.apk) |
| **Coda 1.2.1**（音乐） | [Coda-iOS.ipa](https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-iOS.ipa) | [Coda-Mac-1.2.1-toolbox.zip](https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Mac-1.2.1-toolbox.zip) | [Coda-Android.apk](https://github.com/Xiasiyu123/toolbox/releases/download/latest/Coda-Android.apk) |
| **液态桌面**（电视桌面） | — | — | [kan-tv-launcher.apk](https://github.com/Xiasiyu123/toolbox/releases/download/latest/kan-tv-launcher.apk) |

iOS 版是未签名 IPA，需自签安装；Mac 版拖到应用程序，被拦就右键解除拦截。全部版本见 [Releases](https://github.com/Xiasiyu123/toolbox/releases)。

## 1. 追个漫（动漫，`kanime/`）

来源：基于开源项目 [004124/AnimeRepublic](https://github.com/004124/AnimeRepublic) 修改，原始链接：https://github.com/004124/AnimeRepublic

追漫软件，iOS + Mac（Mac Catalyst，Intel 可用）：
- 分类浏览、搜索、多线路多画质、在线播放（KSPlayer/FFmpeg 内核，H265 能放）
- 按剧记忆跳过片头片尾、弹幕（三行不重叠）、画面适应/铺满/拉伸
- 批量下载、离线缓存按剧分组、同时下 3 集、断点续传、线路测速换线
- 收藏/播放进度/跳过设置用 GitHub 私有 Gist 同步
- iOS 未签名 IPA 需自签；Mac 版 DMG 拖到应用程序即可

## 2. Coda（音乐，`coda/`）

来源：[91vrvd/Coda](https://github.com/91vrvd/Coda) v1.2.1 增强版（复刻增强自 [Wow-CaiCai/Coda](https://github.com/Wow-CaiCai/Coda)），原始链接：https://github.com/91vrvd/Coda ，许可证 AGPL-3.0-or-later。本仓库不存放 Coda 的 IPA/二进制；Actions 编译时自动克隆 v1.2.1 标签源码编译 Mac 通用包。

音乐软件，iPhone/iPad + Mac 原生 SwiftUI 客户端（不是 Catalyst 移植，源码本身支持 Mac）：
- 网易云、QQ、酷狗、汽水、波点多平台一个入口搜索/收藏/播放，灰歌自动换源
- 逐字同步歌词、翻译/罗马音、动态封面、插件系统（设置里装插件后才能搜播在线内容）
- 系统要求：macOS 15+（Intel 与 Apple 芯片通用包）、iOS/iPadOS 16+
- Mac 版 ad-hoc 签名未公证，首次打开需在「系统设置 › 隐私与安全性」允许，或右键解除拦截

## 3. 液态桌面（电视桌面，`tv-launcher/`）

安卓 TV 桌面（1.1.0 起主页按 HaloTV 5.0 界面、设置页按 Aerial 风左右分栏改版）：底部玻璃底栏驼峰跟随焦点+名称气泡、神奇 App 配色壁纸、第二排预览、上键全部应用、下键控制中心、翻页时钟屏保。动态壁纸三种模式可切：神奇 App、我的动态壁纸（手机浏览器上传：设置 → 壁纸与屏保 → 手机上传，电视上显示地址，手机连同一 WiFi 打开选视频/图片即可，上限 500MB，推荐 1080p MP4，4K 可能卡；或本地/U盘选择）、内置动态主题。长按 OK 置顶/隐藏应用。

雷鸟电视安装第三方应用只能通过「多屏互动」App 从手机推送，把 `kan-tv-launcher.apk` 推过去安装。设为默认桌面在液态桌面设置里点「设为默认桌面」；雷鸟系统可能不让第三方桌面当默认，拦截时就从应用列表打开液态桌面使用，功能不受影响。

## 编译

推到 GitHub 后 Actions 自动编译，产物在 Actions 运行页的 Artifacts 里下载：
- `kanime-iOS-Mac`：追个漫未签名 IPA + Mac DMG
- `Coda-Mac`：Coda Mac 通用包（arm64 + x86_64）

本地编译：追个漫进 `kanime/` 跑 `bash build.sh`（iOS）或 `bash build-mac.sh`（Mac）；Coda 克隆 91vrvd/Coda v1.2.1 后跑 `make app`。
