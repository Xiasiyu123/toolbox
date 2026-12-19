#!/usr/bin/env python3
"""把 91vrvd/Coda v1.2.1 的更新通道改成 Kan 自己的 toolbox 仓库。

用法: python3 patch-update-channel.py <coda-src 目录>
封闭通道: 只查 Xiasiyu123/toolbox 的 latest Release, 按附件 updated_at
与本机 CFBundleVersion(UTC 时间戳 YYYYMMDDHHmm)比较; 不走原作者
Sparkle/公告/赞助链接。来源标注保留(AGPL)。
"""
import pathlib
import sys

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else ".")


def edit(rel, pairs):
    p = root / rel
    text = p.read_text(encoding="utf-8")
    for old, new in pairs:
        if old not in text:
            raise SystemExit(f"补丁锚点没找到: {rel}: {old[:80]!r}")
        text = text.replace(old, new, 1)
    p.write_text(text, encoding="utf-8")
    print("patched", rel)


def write(rel, content):
    (root / rel).write_text(content, encoding="utf-8")
    print("rewrote", rel)


# 1) ReleaseChecker: 改查 toolbox latest, 按附件 updated_at 比较
write("Sources/Coda/Core/Storage/ReleaseChecker.swift", '''import Foundation

/// 封闭更新通道: 只查 Kan 自己仓库 Xiasiyu123/toolbox 的 latest Release,
/// 按对应附件的 updated_at 与本机 CFBundleVersion(UTC 时间戳
/// YYYYMMDDHHmm)比较, 不走原作者的更新通道。
enum ReleaseChecker {
    enum UpdateError: LocalizedError {
        case noRelease
        case unreachable
        var errorDescription: String? {
            switch self {
            case .noRelease: return "暂无已发布版本，请稍后再检查更新。"
            case .unreachable: return "连不上更新服务器，已试多个通道都不通。换个网络（或开代理）后再点检查更新重试。"
            }
        }
    }

    struct Release {
        let version: String
        /// The release page (fallback download link).
        let url: URL
        /// Direct download URL of this platform's asset, when present.
        let ipaURL: URL?
        /// Asset upload time on GitHub.
        let updatedAt: Date?
        /// 本次更新说明(update-notes.json 的 coda 段)。
        var notes: String = ""
    }

    static var currentVersion: String {
        Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
    }

    static var currentBuild: String {
        Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "0"
    }

    /// 本平台在 toolbox latest 里的附件名。
    static var assetName: String {
        #if os(macOS)
        return "Coda-Mac-1.2.1-toolbox.zip"
        #else
        return "Coda-iOS.ipa"
        #endif
    }

    /// 更新信息多通道: 国内直连 api.github.com 不稳(限流/被墙),
    /// 先走国内可达 CDN 镜像读 update-notes.json(含构建时间+下载地址+说明),
    /// 都不通再走 GitHub API。任一成功即用。
    private static let notesChannels = [
        "https://gh-proxy.com/https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://cdn.jsdelivr.net/gh/Xiasiyu123/toolbox@main/update-notes.json",
        "https://cdn.statically.io/gh/Xiasiyu123/toolbox/main/update-notes.json",
    ]

    private static func fetchData(_ urlString: String, timeout: TimeInterval = 8) async -> Data? {
        guard let url = URL(string: urlString) else { return nil }
        var request = URLRequest(url: url)
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.setValue("Coda", forHTTPHeaderField: "User-Agent")
        request.timeoutInterval = timeout
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode) else { return nil }
        return data
    }

    private static func fetchNotesSection() async -> [String: Any]? {
        var fallback: [String: Any]?
        for channel in notesChannels {
            guard let data = await fetchData(channel),
                  let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let section = obj["coda"] as? [String: Any] else { continue }
            // CDN 可能缓存旧版(无 updatedAt), 继续试下一通道找新版
            if section["updatedAt"] is String { return section }
            if fallback == nil { fallback = section }
        }
        return fallback
    }

    static func latest() async throws -> Release {
        // 通道一: update-notes.json 镜像
        if let section = await fetchNotesSection(),
           let updatedRaw = section["updatedAt"] as? String,
           let updatedAt = ISO8601DateFormatter().date(from: updatedRaw),
           let downloads = section["downloads"] as? [String: Any] {
            #if os(macOS)
            let urlRaw = downloads["mac"] as? String
            #else
            let urlRaw = downloads["ios"] as? String
            #endif
            if let urlRaw, let assetURL = URL(string: urlRaw) {
                let fmt = DateFormatter()
                fmt.locale = Locale(identifier: "zh_CN")
                fmt.dateFormat = "yyyy-MM-dd HH:mm"
                return Release(version: "\(currentVersion)（\(fmt.string(from: updatedAt)) 更新）",
                               url: URL(string: "https://github.com/Xiasiyu123/toolbox/releases/tag/latest")!,
                               ipaURL: assetURL, updatedAt: updatedAt,
                               notes: section["notes"] as? String ?? "")
            }
        }
        // 通道二: GitHub API
        if let data = await fetchData("https://api.github.com/repos/Xiasiyu123/toolbox/releases/tags/latest", timeout: 10),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let html = obj["html_url"] as? String, let url = URL(string: html) {
            let assets = obj["assets"] as? [[String: Any]] ?? []
            let asset = assets.first { ($0["name"] as? String) == assetName }
            let assetURL = (asset?["browser_download_url"] as? String).flatMap(URL.init)
            let updatedAt = (asset?["updated_at"] as? String).flatMap { ISO8601DateFormatter().date(from: $0) }
            var version = currentVersion
            if let updatedAt {
                let fmt = DateFormatter()
                fmt.locale = Locale(identifier: "zh_CN")
                fmt.dateFormat = "yyyy-MM-dd HH:mm"
                version = "\(currentVersion)（\(fmt.string(from: updatedAt)) 更新）"
            }
            let notes = await fetchNotesSection()?["notes"] as? String ?? ""
            return Release(version: version, url: url, ipaURL: assetURL, updatedAt: updatedAt, notes: notes)
        }
        throw UpdateError.unreachable
    }

    /// 附件比本机构建新(留 1 小时容差, 避免同版附件上传晚于编译误报)。
    static func hasUpdate(_ release: Release) -> Bool {
        guard let updatedAt = release.updatedAt, release.ipaURL != nil else { return false }
        guard let buildDate = buildDate(from: currentBuild) else { return true }
        return updatedAt.timeIntervalSince(buildDate) > 3600
    }

    static func buildDate(from build: String) -> Date? {
        guard build.count == 12, build.allSatisfy(\\.isNumber) else { return nil }
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.timeZone = TimeZone(identifier: "UTC")
        fmt.dateFormat = "yyyyMMddHHmm"
        return fmt.date(from: build)
    }

    /// True when `remote` is newer than `local` (numeric dotted compare).
    static func isNewer(_ remote: String, than local: String) -> Bool {
        let a = remote.split(separator: ".").map { Int($0) ?? 0 }
        let b = local.split(separator: ".").map { Int($0) ?? 0 }
        for i in 0..<max(a.count, b.count) {
            let x = i < a.count ? a[i] : 0
            let y = i < b.count ? b[i] : 0
            if x != y { return x > y }
        }
        return false
    }
}
''')

# 2) iOS 更新器: 打开自有通道 + 每天自动查一次
edit("Sources/Coda/Features/Pages/IOSUpdater.swift", [
    ("static let upstreamUpdatesDisabled = true",
     "static let upstreamUpdatesDisabled = false"),
    ("""        phase = .checking
        if interactive { showSheet = true }""",
     """        if !interactive {
            // 启动自动检查每天最多一次。
            let key = "coda.update.lastAutoCheck"
            let today = Calendar.current.startOfDay(for: Date())
            if let last = UserDefaults.standard.object(forKey: key) as? Date,
               Calendar.current.isDate(last, inSameDayAs: today) { return }
            UserDefaults.standard.set(today, forKey: key)
        }
        phase = .checking
        if interactive { showSheet = true }"""),
    ("if ReleaseChecker.isNewer(latest.version, than: ReleaseChecker.currentVersion) {",
     "if ReleaseChecker.hasUpdate(latest) {"),
    ('pendingDownloadFilename = "Coda-\\(release.version).ipa"',
     'pendingDownloadFilename = "Coda-iOS.ipa"'),
    # 失败页加重试按钮; 下载失败也给中文人话(不再露 NSURLError 英文)
    ("""                Text(message).font(Theme.Typography.secondary)
                    .multilineTextAlignment(.center).foregroundStyle(.secondary)
                doneButton""",
     """                Text(message).font(Theme.Typography.secondary)
                    .multilineTextAlignment(.center).foregroundStyle(.secondary)
                primaryButton("重试") { updater.check(interactive: true) }
                doneButton"""),

    ('''                Text("已装 TrollStore（巨魔）将自动安装；否则用「下载 IPA」手动侧载")''',
     '''                if !release.notes.isEmpty {
                    Text("更新内容：\\(release.notes)")
                        .font(Theme.Typography.caption).foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                }
                Text("已装 TrollStore（巨魔）将自动安装；否则用「下载 IPA」手动侧载")'''),
])

edit("Sources/Coda/Features/Pages/IOSUpdater.swift", [
    ("""            } catch {
                phase = .failed(error.localizedDescription)
            }
        }
    }

    func openReleasePage(_ release: ReleaseChecker.Release) {""",
     """            } catch {
                phase = .failed("下载失败，网络不稳。换个网络后点「重试」。")
            }
        }
    }

    func openReleasePage(_ release: ReleaseChecker.Release) {"""),
])

# 3) Mac 更新器: 不用 Sparkle, 同一套 GitHub 检查 + 弹窗下载
write("Sources/Coda/Core/UpdaterManager.swift", '''#if os(macOS)
import AppKit
import Combine
import SwiftUI

/// 封闭更新通道(Mac): 不走 Sparkle/原作者 appcast, 与 iOS 同一套
/// toolbox latest 检查, 有新版弹窗点下载。
@MainActor
final class UpdaterManager: ObservableObject {
    static let shared = UpdaterManager()

    @Published private(set) var canCheckForUpdates = true

    static let upstreamUpdatesDisabled = false

    private init() {
        if SettingsManager.shared.autoCheckUpdates {
            check(interactive: false)
        }
    }

    func setAutomaticChecks(_ enabled: Bool) {
        if enabled { check(interactive: false) }
    }

    func checkForUpdates() {
        RunLog.info(.update, "手动检查更新")
        check(interactive: true)
    }

    private func check(interactive: Bool) {
        if !interactive {
            let key = "coda.update.lastAutoCheck"
            let today = Calendar.current.startOfDay(for: Date())
            if let last = UserDefaults.standard.object(forKey: key) as? Date,
               Calendar.current.isDate(last, inSameDayAs: today) { return }
            UserDefaults.standard.set(today, forKey: key)
        }
        Task {
            do {
                let latest = try await ReleaseChecker.latest()
                if ReleaseChecker.hasUpdate(latest) {
                    RunLog.info(.update, "发现新版本 \\(latest.version)")
                    let alert = NSAlert()
                    alert.messageText = "发现新版本 \\(latest.version)"
                    alert.informativeText = "当前版本 \\(ReleaseChecker.currentVersion)。\\(latest.notes.isEmpty ? "" : "\\n\\n更新内容：\\(latest.notes)")\\n\\n点「下载更新」下载 Mac 版安装包，解压后拖到「应用程序」覆盖即可，数据保留。"
                    alert.addButton(withTitle: "下载更新")
                    alert.addButton(withTitle: "稍后")
                    if alert.runModal() == .alertFirstButtonReturn, let url = latest.ipaURL {
                        NSWorkspace.shared.open(url)
                    }
                } else if interactive {
                    let alert = NSAlert()
                    alert.messageText = "已是最新版本"
                    alert.informativeText = "当前版本 \\(ReleaseChecker.currentVersion)。"
                    alert.addButton(withTitle: "好")
                    alert.runModal()
                }
            } catch {
                RunLog.warning(.update, "检查更新失败：\\(RunLog.describe(error))")
                if interactive {
                    let alert = NSAlert()
                    alert.messageText = "检查更新失败"
                    alert.informativeText = "连不上更新服务器，已试多个通道都不通。换个网络（或开代理）后重试。"
                    alert.addButton(withTitle: "重试")
                    alert.addButton(withTitle: "好")
                    if alert.runModal() == .alertFirstButtonReturn { check(interactive: true) }
                    return
                }
            }
        }
    }
}

struct CheckForUpdatesButton: View {
    @ObservedObject private var updater = UpdaterManager.shared

    var body: some View {
        Button("检查更新…") {
            updater.checkForUpdates()
        }
        .disabled(!updater.canCheckForUpdates)
    }
}
#else
import SwiftUI

struct CheckForUpdatesButton: View {
    var body: some View {
        EmptyView()
    }
}
#endif
''')

# 4) 公告改指 toolbox(仓库里没有 announcement.json 时静默失败, 等于关掉)
edit("Sources/Coda/Core/Network/RemoteAnnouncementService.swift", [
    ('URL(string: "https://cdn.jsdelivr.net/gh/91vrvd/Coda@main/announcement.json")!,',
     'URL(string: "https://cdn.jsdelivr.net/gh/Xiasiyu123/toolbox@main/announcement.json")!,'),
    ('URL(string: "https://raw.githubusercontent.com/91vrvd/Coda/main/announcement.json")!,',
     'URL(string: "https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/announcement.json")!,'),
    ('ctaTitle: "访问 91vrvd 主页",', 'ctaTitle: "访问我的仓库",'),
    ('ctaURL: "https://github.com/91vrvd",', 'ctaURL: "https://github.com/Xiasiyu123/toolbox",'),
])

# 5) 关于页: 换 toolbox、去赞助、保留来源标注
edit("Sources/Coda/Core/AppAboutInfo.swift", [
    ('static let customAccountHandle = "91vrvd"',
     'static let customAccountHandle = "Xiasiyu123"'),
    ('static let customRepositorySlug = "91vrvd/Coda"',
     'static let customRepositorySlug = "Xiasiyu123/toolbox"'),
    ('static let customEditionBadge = "91vrvd Studio 开源版"',
     'static let customEditionBadge = "github.com/Xiasiyu123/toolbox"'),
    ('var customSponsorURL: URL? { URL(string: "https://ifdian.net/a/\\(Self.customAccountHandle)") }',
     'var customSponsorURL: URL? { nil }'),
    ('var communityURL: URL? { URL(string: "https://t.me/+pn4N_e-CBCZiMTc9") }',
     'var communityURL: URL? { nil }'),
])

# 关于页更新行: 静态文字换成真检查按钮; 赞助入口去掉
edit("Sources/Coda/Features/Pages/AboutView.swift", [
    ("""private struct AboutUpdateRows: View {
    var body: some View {
        HStack(spacing: 10) {
            Label("官方更新提示已关闭", systemImage: "checkmark.shield")
            Spacer()
            Text(AppAboutInfo.customEditionBadge)
                .font(Theme.Typography.caption)
                .foregroundStyle(.secondary)
        }
    }
}""",
     """private struct AboutUpdateRows: View {
    var body: some View {
        HStack(spacing: 10) {
            #if os(iOS)
            Button {
                IOSUpdater.shared.check(interactive: true)
            } label: {
                Label("检查更新", systemImage: "arrow.down.circle")
            }
            #else
            Button {
                UpdaterManager.shared.checkForUpdates()
            } label: {
                Label("检查更新", systemImage: "arrow.down.circle")
            }
            #endif
            Spacer()
            Text(AppAboutInfo.customEditionBadge)
                .font(Theme.Typography.caption)
                .foregroundStyle(.secondary)
        }
    }
}"""),
    ("""            NavigationLink(value: Destination.settings(.sponsor)) {
                LabeledContent {
                    Text("爱发电 · 赞助 / 专属定制")
                        .foregroundStyle(.secondary)
                } label: {
                    Label("赞助支持与专属定制", systemImage: "heart.circle.fill")
                }
            }
            .pageFormNavigationRow()
""", ""),
])

# 设置页赞助行去掉(纯净版 + 增强版两处, Mac/iOS 共用同一 SettingsView)
_sponsor_row = """            SettingsPageLink(page: .sponsor, title: "赞助支持与专属定制", systemImage: "heart.circle.fill") {
                Text("爱发电")
            }
"""
edit("Sources/Coda/Features/Pages/SettingsView.swift", [
    (_sponsor_row, ""),
    (_sponsor_row, ""),
    ("    case sponsor\n", ""),
    ("        case .sponsor: SponsorSupportView()\n", ""),
])
# 赞助页文件一并删掉, 全 App 无赞助/爱发电入口
(root / "Sources/Coda/Features/Pages/SponsorSupportView.swift").unlink()
print("removed SponsorSupportView.swift")

# 6) 身份配置: 仓库指向 toolbox(Mac Info.plist 的 CodaReleaseRepository)
edit("Config/AppIdentity.xcconfig", [
    ("CODA_REPOSITORY = Wow-CaiCai/Coda", "CODA_REPOSITORY = Xiasiyu123/toolbox"),
])

# 7) 自动检查默认开(启动每天查一次, 上面已做节流)
edit("Sources/Coda/Core/Storage/SettingsManager.swift", [
    ("autoCheckUpdates = defaults.object(forKey: Keys.autoCheckUpdates) as? Bool ?? false",
     "autoCheckUpdates = defaults.object(forKey: Keys.autoCheckUpdates) as? Bool ?? true"),
])


# 8) CarPlay 快捷指令自动播放(Kan 本地自编版功能, v1.2.1 原版没有):
# 快捷指令自动化「已连接 CarPlay -> 打开 Coda」打开 App 后, 检测
# CarPlay 屏幕/音频路线/输入设备(CarUp/DiPlay 不一定走 carAudio),
# 延迟重试三次自动播当前平台每日推荐; 已在播不打扰, 设置可关。
edit("Sources/Coda/Core/Storage/SettingsManager.swift", [
    ('        static let autoResumeOnHeadphonesReconnect = "settings.autoResumeOnHeadphonesReconnect"',
     '        static let autoResumeOnHeadphonesReconnect = "settings.autoResumeOnHeadphonesReconnect"\n        static let carPlayAutoPlay = "settings.carPlayAutoPlay"'),
    ("""    @Published var autoResumeOnHeadphonesReconnect: Bool {
        didSet {
            RunLog.setting("戴上耳机自动恢复播放", oldValue, autoResumeOnHeadphonesReconnect)
            UserDefaults.standard.set(autoResumeOnHeadphonesReconnect, forKey: Keys.autoResumeOnHeadphonesReconnect)
        }
    }""",
     """    @Published var autoResumeOnHeadphonesReconnect: Bool {
        didSet {
            RunLog.setting("戴上耳机自动恢复播放", oldValue, autoResumeOnHeadphonesReconnect)
            UserDefaults.standard.set(autoResumeOnHeadphonesReconnect, forKey: Keys.autoResumeOnHeadphonesReconnect)
        }
    }

    /// 连接 CarPlay(含 CarUp/DiPlay)打开 App 时自动播放每日推荐。
    @Published var carPlayAutoPlay: Bool {
        didSet {
            UserDefaults.standard.set(carPlayAutoPlay, forKey: Keys.carPlayAutoPlay)
        }
    }"""),
    ("        autoResumeOnHeadphonesReconnect = defaults.object(forKey: Keys.autoResumeOnHeadphonesReconnect) as? Bool ?? true",
     "        autoResumeOnHeadphonesReconnect = defaults.object(forKey: Keys.autoResumeOnHeadphonesReconnect) as? Bool ?? true\n        carPlayAutoPlay = defaults.object(forKey: Keys.carPlayAutoPlay) as? Bool ?? true"),
])

edit("Sources/Coda/Features/Studio/StemModelsSettingsView.swift", [
    ('        Section("音量、听歌统计与自定义定时") {',
     """        Section("音量、听歌统计与自定义定时") {
            #if os(iOS)
            Toggle(isOn: $settings.carPlayAutoPlay) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("连接 CarPlay 自动播放")
                    Text("快捷指令自动化打开 Coda 后，检测到 CarPlay（含 CarUp/DiPlay）自动播放每日推荐；已在播放不打扰")
                        .font(Theme.Typography.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .tint(Theme.accent)
            #endif"""),
])

edit("Sources/Coda/Core/Player/PlayerService.swift", [
    ("""        NotificationCenter.default.addObserver(
            forName: AVAudioSession.mediaServicesWereResetNotification,
            object: AVAudioSession.sharedInstance(), queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.handleMediaServicesReset() }
        }""",
     """        NotificationCenter.default.addObserver(
            forName: AVAudioSession.mediaServicesWereResetNotification,
            object: AVAudioSession.sharedInstance(), queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.handleMediaServicesReset() }
        }
        // CarPlay 快捷指令自动播放: 打开 App / CarPlay 连接 / 外接屏接入时检测。
        for name in [UIApplication.didBecomeActiveNotification,
                     Notification.Name.codaCarPlayDidConnect,
                     UIScreen.didConnectNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.scheduleCarPlayAutoPlay() }
            }
        }
        scheduleCarPlayAutoPlay()"""),
    ("    func resumePlaybackReliably(reason: String) {",
     """    #if os(iOS)
    private var lastCarPlayAutoPlayAt: Date?

    /// 是否连着车机: CarPlay 外接屏、carAudio 路线, 或车载设备名。
    /// CarUp/DiPlay 是第三方 CarPlay, 路线不一定是 carAudio, 故多路检测。
    private func isCarConnected() -> Bool {
        if UIScreen.screens.count > 1 { return true }
        let session = AVAudioSession.sharedInstance()
        let outputs = session.currentRoute.outputs.map(\\.portType)
        if outputs.contains(.carAudio) { return true }
        let inputs = session.availableInputs?.map(\\.portType) ?? []
        if inputs.contains(.carAudio) { return true }
        let names = session.currentRoute.outputs.map { $0.portName.lowercased() }
        let carHints = ["carplay", "carup", "diplay", "车载", "汽车", "车机"]
        if names.contains(where: { name in carHints.contains { name.contains($0) } }) { return true }
        return false
    }

    /// 延迟重试三次(连接初期路线/屏幕可能还没就绪), 已在播不打扰。
    func scheduleCarPlayAutoPlay() {
        guard SettingsManager.shared.carPlayAutoPlay, !isPlaying else { return }
        if let last = lastCarPlayAutoPlayAt, Date().timeIntervalSince(last) < 60 { return }
        for delay in [1.0, 3.0, 6.0] {
            DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
                MainActor.assumeIsolated {
                    guard let self, SettingsManager.shared.carPlayAutoPlay,
                          !self.isPlaying, self.isCarConnected() else { return }
                    if let last = self.lastCarPlayAutoPlayAt,
                       Date().timeIntervalSince(last) < 60 { return }
                    self.lastCarPlayAutoPlayAt = Date()
                    if self.hasCurrentTrack {
                        self.resumePlaybackReliably(reason: "carplay-autoplay")
                    } else {
                        Task { @MainActor in
                            if let tracks = try? await MusicLibrary.dailyRecommendSongs(),
                               !tracks.isEmpty, !self.isPlaying {
                                self.play(tracks: tracks, source: .daily, context: .daily)
                            }
                        }
                    }
                }
            }
        }
    }
    #endif

    func resumePlaybackReliably(reason: String) {"""),
])

# 9) 快捷指令支持(Kan 反馈快捷指令里找不到 Coda):
# v1.2.1 原版没有 App Intents, Info.plist 只有 coda URL scheme 声明
# 但没有处理函数, 所以快捷指令动作里搜不到、coda:// 打开也不播放。
# 加公开桥接(CodaCore 内部 PlayerService 供 App 壳调用)+ App 壳里的
# AppIntent/AppShortcutsProvider(中文标题)+ onOpenURL 处理 coda://play。
write("Sources/Coda/Core/Player/CodaPlaybackBridge.swift", '''import Foundation

/// 供 iOS App 壳的快捷指令(App Intents)与 URL Scheme 调用的公开桥接。
/// PlayerService 是 CodaCore 内部类型, App 壳 target 访问不到, 故经此转发。
public enum CodaPlaybackBridge {
    /// 打开并播放: 已在播不打扰; 有当前歌曲续播; 没有则播每日推荐。
    @MainActor
    public static func play() async {
        let player = PlayerService.shared
        guard !player.isPlaying else { return }
        if player.hasCurrentTrack {
            player.resumePlaybackReliably(reason: "shortcut-play")
            return
        }
        if let tracks = try? await MusicLibrary.dailyRecommendSongs(),
           !tracks.isEmpty, !player.isPlaying {
            player.play(tracks: tracks, source: .daily, context: .daily)
        }
    }

    /// 播放/暂停切换; 没有当前歌曲时等同打开并播放。
    @MainActor
    public static func togglePlayPause() async {
        let player = PlayerService.shared
        if player.hasCurrentTrack {
            player.togglePlayPause()
        } else {
            await play()
        }
    }

    @MainActor
    public static func pause() {
        PlayerService.shared.pause()
    }

    /// URL Scheme 兜底: coda://play 播放, coda://toggle 播放/暂停,
    /// coda://pause 暂停。快捷指令「打开 URL」填 coda://play 即可触发。
    @MainActor
    public static func handle(url: URL) {
        guard url.scheme?.lowercased() == "coda" else { return }
        let action = (url.host ?? url.path.trimmingCharacters(in: CharacterSet(charactersIn: "/")))
            .lowercased()
        switch action {
        case "play", "":
            Task { @MainActor in await play() }
        case "toggle":
            Task { @MainActor in await togglePlayPause() }
        case "pause":
            pause()
        default:
            break
        }
    }
}
''')

edit("Sources/iOS&iPadOS/CodaIOSApp.swift", [
    ("import SwiftUI\nimport CodaCore",
     "import SwiftUI\nimport AppIntents\nimport CodaCore"),
    ("""        WindowGroup {
            IOSMainWindow()
        }""",
     """        WindowGroup {
            IOSMainWindow()
                .onOpenURL { url in
                    // coda://play 等 URL Scheme 兜底(快捷指令「打开 URL」可用)。
                    CodaPlaybackBridge.handle(url: url)
                }
        }"""),
])

# App Intents 追加到 App 壳文件末尾(该文件已在 CodaIOS target 里,
# 无需改工程文件; AppShortcutsProvider 必须在 App target 才会被系统发现)。
_app_path = root / "Sources/iOS&iPadOS/CodaIOSApp.swift"
_app_text = _app_path.read_text(encoding="utf-8")
if "CodaPlayIntent" not in _app_text:
    _app_text += '''

// MARK: - 快捷指令(App Intents)

/// 「打开并播放 Coda」: 快捷指令自动化(CarPlay 连接等)或手动运行,
/// 打开 App 并自动播放(续播当前歌曲, 没有则播每日推荐)。
struct CodaPlayIntent: AppIntent {
    static let title: LocalizedStringResource = "打开并播放 Coda"
    static let description = IntentDescription("打开 Coda 并自动播放音乐（续播当前歌曲，没有则播放每日推荐）")
    static let openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        await CodaPlaybackBridge.play()
        return .result()
    }
}

/// 「播放/暂停 Coda」。
struct CodaTogglePlayPauseIntent: AppIntent {
    static let title: LocalizedStringResource = "播放/暂停 Coda"
    static let description = IntentDescription("切换 Coda 的播放/暂停状态")
    static let openAppWhenRun: Bool = true

    @MainActor
    func perform() async throws -> some IntentResult {
        await CodaPlaybackBridge.togglePlayPause()
        return .result()
    }
}

/// 注册到系统快捷指令: 装新版并打开一次 Coda 后, 在快捷指令 App
/// 搜索「Coda」即可看到「打开并播放」「播放/暂停」两个动作。
struct CodaAppShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: CodaPlayIntent(),
            phrases: [
                "用 \\(.applicationName) 播放音乐",
                "打开 \\(.applicationName) 并播放",
            ],
            shortTitle: "打开并播放",
            systemImageName: "play.circle.fill"
        )
        AppShortcut(
            intent: CodaTogglePlayPauseIntent(),
            phrases: [
                "用 \\(.applicationName) 播放或暂停",
                "\\(.applicationName) 播放暂停",
            ],
            shortTitle: "播放/暂停",
            systemImageName: "playpause.fill"
        )
    }
}
'''
    _app_path.write_text(_app_text, encoding="utf-8")
    print("patched Sources/iOS&iPadOS/CodaIOSApp.swift (App Intents)")

# 10) 修复连接 CarPlay 后进度条卡在前几秒不走:
# 根源: 歌词/封面刷新把缓存的 info 字典整包推给系统, 里面
# ElapsedPlaybackTime 是切歌时那一刻的旧值(前几秒), 系统按
# elapsed+rate 外推, 每推一次进度就被拉回旧值; CarPlay 歌词刷新
# 频繁, 于是进度条一直卡在开头。改法: 所有推送走统一入口,
# 推送前用 livePlaybackTime 刷新 elapsed/rate 并同步锚点;
# CarPlay 连接时强制全量刷新一次(原来只刷歌词, 标题没变就早退)。
edit("Sources/Coda/Core/Player/NowPlayingManager.swift", [
    ("""        CarPlayConnector.shared.$isConnected
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in
                self?.refreshBluetoothLyricsState(immediate: true)
            }""",
     """        CarPlayConnector.shared.$isConnected
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] connected in
                guard let self else { return }
                if connected, let player = self.player {
                    // 连接 CarPlay 后强制推一次最新 elapsed/rate,
                    // 否则车机进度条停在连接前那一刻不走。
                    self.forceRefresh(player: player)
                }
                self.refreshBluetoothLyricsState(immediate: true)
            }"""),
    ("    func updateMetadata(for track: Track, duration: TimeInterval,",
     """    /// 统一推送入口: 推送前刷新 elapsed/rate 为当前实时值。
    /// 直接推缓存 info 会把旧 elapsed(切歌时前几秒)反复发给系统,
    /// CarPlay/锁屏进度条被拉回开头卡住不动。
    private func pushNowPlayingInfo() {
        if let player, !info.isEmpty {
            let rate = player.isPlaying
                ? Double(AudioStudioManager.shared.tuning.effectivePlaybackRate) : 0.0
            let elapsed = player.livePlaybackTime
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = elapsed
            info[MPNowPlayingInfoPropertyPlaybackRate] = rate
            lastElapsedPushUptime = ProcessInfo.processInfo.systemUptime
            lastElapsedPushValue = elapsed
            lastElapsedPushRate = rate
            MPNowPlayingInfoCenter.default().nowPlayingInfo = info
            MPNowPlayingInfoCenter.default().playbackState = rate > 0 ? .playing : .paused
        } else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        }
    }

    func updateMetadata(for track: Track, duration: TimeInterval,"""),
])

_np_path = root / "Sources/Coda/Core/Player/NowPlayingManager.swift"
_np_text = _np_path.read_text(encoding="utf-8")
_np_count = _np_text.count("MPNowPlayingInfoCenter.default().nowPlayingInfo = info") \
    + _np_text.count("MPNowPlayingInfoCenter.default().nowPlayingInfo = self.info")
# 统一入口内部保留 2 处直推, 其余全部改走 pushNowPlayingInfo()
if _np_count < 8:
    raise SystemExit(f"NowPlaying 推送点数量异常: {_np_count}")
_np_text = _np_text.replace(
    "MPNowPlayingInfoCenter.default().nowPlayingInfo = self.info",
    "pushNowPlayingInfo()")
# 只替换入口之外的 "= info": 入口在 updateMetadata 之前, 其后全部替换
_head, _sep, _tail = _np_text.partition("    func updateMetadata(for track: Track")
_tail = _tail.replace(
    "MPNowPlayingInfoCenter.default().nowPlayingInfo = info",
    "pushNowPlayingInfo()")
_np_path.write_text(_head + _sep + _tail, encoding="utf-8")
print("patched Sources/Coda/Core/Player/NowPlayingManager.swift (elapsed 统一刷新)")

print("Coda 更新通道补丁完成")
