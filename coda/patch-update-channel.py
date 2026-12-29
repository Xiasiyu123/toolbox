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
        /// 远端构建号(update-notes.json coda.build, 与 CFBundleVersion 同格式)。
        var build: String = ""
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
        return "Coda-Mac-1.2.1-toolbox.zip"  // workflow 无权限改名, 文件名保持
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
            // CDN 可能缓存旧版(无 build), 继续试下一通道找新版
            if section["build"] is String { return section }
            if fallback == nil { fallback = section }
        }
        return fallback
    }

    static func latest() async throws -> Release {
        // 通道一: update-notes.json 镜像
        if let section = await fetchNotesSection(),
           let downloads = section["downloads"] as? [String: Any] {
            let updatedAt = (section["updatedAt"] as? String).flatMap { ISO8601DateFormatter().date(from: $0) }
            #if os(macOS)
            let urlRaw = downloads["mac"] as? String
            #else
            let urlRaw = downloads["ios"] as? String
            #endif
            if let urlRaw, let assetURL = URL(string: urlRaw) {
                return Release(version: section["version"] as? String ?? currentVersion,
                               url: URL(string: "https://github.com/Xiasiyu123/toolbox/releases/tag/latest")!,
                               ipaURL: await fastestDownloadURL(assetURL), updatedAt: updatedAt,
                               notes: section["notes"] as? String ?? "",
                               build: section["build"] as? String ?? "")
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
            let section = await fetchNotesSection()
            let version = section?["version"] as? String ?? currentVersion
            let notes = section?["notes"] as? String ?? ""
            var fastURL: URL? = nil
            if let assetURL { fastURL = await fastestDownloadURL(assetURL) }
            return Release(version: version, url: url, ipaURL: fastURL, updatedAt: updatedAt, notes: notes,
                           build: section?["build"] as? String ?? "")
        }
        throw UpdateError.unreachable
    }


    /// 更新下载多通道竞速：镜像+直连同时测速（Range 拉前 256KB），
    /// 谁先完成用谁，避免单通道排队卡慢镜像（Kan 2026-12-21 长期规则）。
    static func fastestDownloadURL(_ url: URL) async -> URL {
        let direct = url.absoluteString
            .replacingOccurrences(of: "https://gh-proxy.com/", with: "")
            .replacingOccurrences(of: "https://ghfast.top/", with: "")
        var candidates: [URL] = []
        for prefix in ["https://gh-proxy.com/", "https://ghfast.top/", ""] {
            if let candidate = URL(string: prefix + direct) { candidates.append(candidate) }
        }
        return await withTaskGroup(of: URL?.self) { group in
            for candidate in candidates {
                group.addTask {
                    var request = URLRequest(url: candidate)
                    request.setValue("bytes=0-262143", forHTTPHeaderField: "Range")
                    request.timeoutInterval = 15
                    guard let (data, response) = try? await URLSession.shared.data(for: request),
                          let http = response as? HTTPURLResponse,
                          (200..<300).contains(http.statusCode),
                          data.count > 1024 else { return nil }
                    return candidate
                }
            }
            for await result in group {
                if let result {
                    group.cancelAll()
                    return result
                }
            }
            return url
        }
    }

    /// 是否真有新版: 先比版本号, 同版本再比构建号。
    /// 不再用附件 updatedAt 判断——workflow 每次刷新都会改它,
    /// 同版本重编也会误报(2026-12-27 Kan 截图 1.2.1 弹 1.2.1)。
    /// 无远端构建号时同版本不弹, 宁可漏报不误报。
    static func hasUpdate(_ release: Release) -> Bool {
        guard release.ipaURL != nil else { return false }
        if isNewer(release.version, than: currentVersion) { return true }
        guard release.version == currentVersion,
              let remote = Int64(release.build), let local = Int64(currentBuild) else { return false }
        return remote > local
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
    # 每天首次自动检查: 只有新版才弹; 点过不再提醒的版本不弹(下个新版再弹)
    ("""                    phase = .available(latest)
                    showSheet = true""",
     """                    phase = .available(latest)
                    let dismissedKey = "coda.update.dismissedVersion"
                    let versionKey = "\\(latest.version)-\\(latest.build)"
                    if interactive || UserDefaults.standard.string(forKey: dismissedKey) != versionKey {
                        showSheet = true
                    }"""),
    # 弹窗加不再提醒按钮, 稍后改以后再说(明天首次再弹)
    ("                laterButton",
     """                laterButton
                Button("不再提醒") {
                    let versionKey = "\\(release.version)-\\(release.build)"
                    UserDefaults.standard.set(versionKey, forKey: "coda.update.dismissedVersion")
                    IOSUpdater.shared.showSheet = false
                    dismiss()
                }
                .buttonStyle(.plain).font(Theme.Typography.secondary).foregroundStyle(.secondary)"""),
    ('Button("稍后")', 'Button("以后再说")'),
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
                let dismissedKey = "coda.update.dismissedVersion"
                let versionKey = "\\(latest.version)-\\(latest.build)"
                if ReleaseChecker.hasUpdate(latest),
                   interactive || UserDefaults.standard.string(forKey: dismissedKey) != versionKey {
                    RunLog.info(.update, "发现新版本 \\(latest.version)")
                    let alert = NSAlert()
                    alert.messageText = "发现新版本 \\(latest.version)"
                    alert.informativeText = "当前版本 \\(ReleaseChecker.currentVersion)。\\(latest.notes.isEmpty ? "" : "\\n\\n更新内容：\\(latest.notes)")\\n\\n点「下载更新」下载 Mac 版安装包，解压后拖到「应用程序」覆盖即可，数据保留。"
                    alert.addButton(withTitle: "立即更新")
                    alert.addButton(withTitle: "以后再说")
                    alert.addButton(withTitle: "不再提醒")
                    let response = alert.runModal()
                    if response == .alertFirstButtonReturn, let url = latest.ipaURL {
                        NSWorkspace.shared.open(url)
                    } else if response == .alertThirdButtonReturn {
                        UserDefaults.standard.set(versionKey, forKey: dismissedKey)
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

# 9) 快捷指令: 公开桥接 + coda://play + 一个 public AppIntent
# (网上成熟写法: Release 版 intent 标 public + isDiscoverable,
#  放在 App target; phrases/AppShortcutsProvider 易触发元数据问题先不用)
write("Sources/Coda/Core/Player/CodaPlaybackBridge.swift", '''import Foundation

public enum CodaPlaybackBridge {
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

    public static func handle(url: URL) {
        guard url.scheme?.lowercased() == "coda" else { return }
        Task { @MainActor in await play() }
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
                    CodaPlaybackBridge.handle(url: url)
                }
        }"""),
])

_app_path = root / "Sources/iOS&iPadOS/CodaIOSApp.swift"
_app_text = _app_path.read_text(encoding="utf-8")
if "CodaPlayIntent" not in _app_text:
    _app_text += '''

@available(iOS 17.0, *)
public struct CodaPlayIntent: AudioPlaybackIntent {
    public static var title: LocalizedStringResource = "打开并播放 Coda"
    public static var isDiscoverable: Bool = true
    // 重签后 bundle id 变化, openAppWhenRun=true 前台打开会报
    // The request to open ... failed。AudioPlaybackIntent 在主进程
    // 后台执行并允许起音频, 不依赖打开 App。
    public static var openAppWhenRun: Bool = false
    public init() {}
    public func perform() async throws -> some IntentResult {
        await CodaPlaybackBridge.play()
        return .result()
    }
}
'''
    _app_path.write_text(_app_text, encoding="utf-8")
    print("patched CodaIOSApp.swift (App Intent)")


# 10) 彻底修 CarPlay 进度条卡前几秒/不显示播放时间:
# 根源: 歌词/封面/时长刷新把缓存 info 整包推给系统, Elapsed 是
# 切歌时旧值, 系统按 elapsed+rate 外推, 每推一次进度被拉回开头;
# updateMetadata 默认 elapsed=0 也会重置。成熟写法: 推送时三件套
# duration/elapsed/rate 齐全且为当前值。改法: 所有推送走统一入口
# pushNowPlayingInfo(), 推送前用 livePlaybackTime 刷新三件套;
# 不再每秒 tick: Apple 文档说 elapsed 由系统按 rate 自动外推,
# 频繁推送与系统插值打架; 只在播放/暂停/seek/切歌/歌词刷新时
# 以当前 livePlaybackTime 为锚点推送, 系统自己走表;
# CarPlay 连接时强制全量刷新。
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
                    self.forceRefresh(player: player)
                }
                self.refreshBluetoothLyricsState(immediate: true)
            }"""),
])

_np_path = root / "Sources/Coda/Core/Player/NowPlayingManager.swift"
_np = _np_path.read_text(encoding="utf-8")
# updateMetadata: 同曲刷新时钟, 切歌用传入 elapsed(防旧曲时间串入)
_old = """        lastElapsedPushUptime = ProcessInfo.processInfo.systemUptime
        lastElapsedPushValue = safeElapsed
        lastElapsedPushRate = rate
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = rate > 0 ? .playing : .paused"""
assert _old in _np, "updateMetadata 推送锚点没找到"
_np = _np.replace(_old, "        pushNowPlayingInfo(refreshClock: sameTrack)", 1)
# updateElapsed: 尊重传入 elapsed/rate(seek 目标), 只补 duration
_old = """        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = elapsed
        info[MPNowPlayingInfoPropertyPlaybackRate] = rate
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = rate > 0 ? .playing : .paused"""
assert _old in _np, "updateElapsed 推送锚点没找到"
_np = _np.replace(_old, """        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = elapsed
        info[MPNowPlayingInfoPropertyPlaybackRate] = rate
        pushNowPlayingInfo(refreshClock: false)""", 1)
# 其余歌词/封面/动画封面/时长推送: 一律走统一入口刷新时钟
_np = _np.replace("MPNowPlayingInfoCenter.default().nowPlayingInfo = self.info",
                  "self.pushNowPlayingInfo()")
_np = _np.replace("MPNowPlayingInfoCenter.default().nowPlayingInfo = info",
                  "pushNowPlayingInfo()")
_np_path.write_text(_np, encoding="utf-8")
print("patched NowPlayingManager.swift (统一推送入口)")

edit("Sources/Coda/Core/Player/NowPlayingManager.swift", [
    ("    private var lastElapsedPushRate: Double = -1",
     "    private var lastElapsedPushRate: Double = -1"),
    ("""        liveLyricBoundaryTask?.cancel()
        liveLyricBoundaryTask = nil
        artworkTask?.cancel()""",
     """        liveLyricBoundaryTask?.cancel()
        liveLyricBoundaryTask = nil
        artworkTask?.cancel()"""),
    ("    func forceRefresh(player: PlayerService) {",
     '''    /// 统一推送入口: 推送前把 duration/elapsed/rate 刷成当前值,
    /// 歌词/封面刷新不得用旧 elapsed 覆盖进度。不做每秒 tick,
    /// 系统按 elapsed+rate 自动外推(Apple 文档明确不必频繁更新)。
    func pushNowPlayingInfo(refreshClock: Bool = true) {
        guard !info.isEmpty else { return }
        var clockDuration: TimeInterval =
            info[MPMediaItemPropertyPlaybackDuration] as? TimeInterval ?? 0
        var clockElapsed: TimeInterval =
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? TimeInterval ?? 0
        if let player {
            let dur: TimeInterval = player.duration > 0 ? player.duration : clockDuration
            if dur > 0 { info[MPMediaItemPropertyPlaybackDuration] = dur }
            clockDuration = dur
            if refreshClock {
                let elapsed: TimeInterval = player.livePlaybackTime
                if elapsed.isFinite && elapsed >= 0 {
                    clockElapsed = dur > 0 ? min(elapsed, dur) : elapsed
                    info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = clockElapsed
                }
                info[MPNowPlayingInfoPropertyPlaybackRate] = player.isPlaying
                    ? Double(AudioStudioManager.shared.tuning.effectivePlaybackRate) : 0.0
            }
        }
        // Kan 2026-12-20: 时间改显示在进度条两端(前面已播、
        // 后面总时长), 不要拼在歌名行。查证(Apple 文档/成熟
        // 写法): 两端时间标签由系统根据 duration+elapsed+rate
        // 生成, App 不能自定义位置/格式; 必须齐全且为当前值,
        // isLiveStream 须为 false(true 会隐藏进度条改直播标识),
        // mediaType=audio、defaultRate、persistentID、
        // currentPlaybackDate 一并补齐。仪表盘小卡片系统只给
        // 细进度条不给时间数字, 点开 Now Playing 全屏页才有
        // 两端时间(右端系统显示剩余时长)。歌名行只留歌名歌手,
        // 先剥掉旧版拼的时间前缀/后缀防残留。
        if var artist = info[MPMediaItemPropertyArtist] as? String {
            if let range = artist.range(of: " · ") {
                let prefix = artist[..<range.lowerBound]
                if prefix.contains("/") && prefix.contains(":") {
                    artist = String(artist[range.upperBound...])
                }
            }
            if let range = artist.range(of: " · ", options: .backwards) {
                let suffix = artist[range.upperBound...]
                if suffix.contains("/") && suffix.contains(":") {
                    artist = String(artist[..<range.lowerBound])
                }
            }
            info[MPMediaItemPropertyArtist] = artist
        }
        // 三件套兜底齐全: duration/elapsed/rate 缺一不可
        if info[MPMediaItemPropertyPlaybackDuration] == nil, clockDuration > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = clockDuration
        }
        if info[MPNowPlayingInfoPropertyElapsedPlaybackTime] == nil {
            info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = clockElapsed
        }
        if info[MPNowPlayingInfoPropertyPlaybackRate] == nil {
            info[MPNowPlayingInfoPropertyPlaybackRate] = (player?.isPlaying == true) ? 1.0 : 0.0
        }
        // 播放中 rate 必须 >0, 否则系统按暂停处理不走进度
        if player?.isPlaying == true,
           (info[MPNowPlayingInfoPropertyPlaybackRate] as? Double ?? 0) <= 0 {
            info[MPNowPlayingInfoPropertyPlaybackRate] = 1.0
        }
        let effectiveRate: Double =
            info[MPNowPlayingInfoPropertyPlaybackRate] as? Double ?? 0
        info[MPNowPlayingInfoPropertyDefaultPlaybackRate] =
            effectiveRate > 0 ? effectiveRate : 1.0
        info[MPNowPlayingInfoPropertyIsLiveStream] = false
        info[MPNowPlayingInfoPropertyMediaType] =
            MPNowPlayingInfoMediaType.audio.rawValue
        info[MPMediaItemPropertyMediaType] = MPMediaType.music.rawValue
        info[MPNowPlayingInfoPropertyCurrentPlaybackDate] = Date()
        info.removeValue(forKey: MPNowPlayingInfoPropertyPlaybackProgress)
        if info[MPMediaItemPropertyPersistentID] == nil {
            let seed = "\(info[MPMediaItemPropertyTitle] as? String ?? "")|\(info[MPMediaItemPropertyArtist] as? String ?? "")"
            var hash: UInt64 = 5381
            for byte in seed.utf8 { hash = hash &* 33 &+ UInt64(byte) }
            info[MPMediaItemPropertyPersistentID] = NSNumber(value: hash)
        }
        // Kan 2026-12-21 纠正: 时间要显示在系统进度条两端,
        // 不要画在专辑封面上。封面恢复原图, 不再重绘。
        // 动画封面键会让系统走特殊呈现, 一并去掉, 回到标准
        // Now Playing 呈现(进度条+两端时间标签由系统生成)。
        #if os(iOS)
        if #available(iOS 26.0, *) {
            info.removeValue(forKey: MPNowPlayingInfoProperty3x4AnimatedArtwork)
            info.removeValue(forKey: MPNowPlayingInfoProperty1x1AnimatedArtwork)
        }
        #endif
        let rate: Double = info[MPNowPlayingInfoPropertyPlaybackRate] as? Double ?? 0
        lastElapsedPushUptime = ProcessInfo.processInfo.systemUptime
        lastElapsedPushValue = info[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? TimeInterval ?? 0
        lastElapsedPushRate = rate
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = rate > 0 ? .playing : .paused
    }

    func forceRefresh(player: PlayerService) {'''),
])

# 11) CarPlay 歌词/歌名互换(Kan 2026-12-20): 上面大字当前歌词行,
# 下面小字歌名-歌手。原版已有 .title 模式(title=歌词,
# artist=歌名-歌手), 只是车机走设置里的 .artist 模式; CarPlay
# 连接时强制 .title, 蓝牙/锁屏保持原设置。两处 display 调用都改。
_np = _np_path.read_text(encoding="utf-8")
_old = "            carBluetoothMode: settings.carBluetoothLyricsMode,"
assert _np.count(_old) == 2, f"carBluetoothMode 锚点数量 {_np.count(_old)} != 2"
_np = _np.replace(_old, "            carBluetoothMode: isCarPlay ? .title : settings.carBluetoothLyricsMode,")
_np_path.write_text(_np, encoding="utf-8")
print("patched NowPlayingManager.swift (CarPlay 歌词大字)")

# 12) 微信发语音断触: 中断期间禁止抢回音频会话。
# 根源嫌疑: 原版 interruption began 后(智能共存开时)启动
# OtherAppFinishWatcher, 每 0.9s 查 isOtherAudioPlaying; 微信录音
# 是输入, 该值可能为 false, 约 3 秒后误判"其他 App 已结束",
# reclaim 时 setActive(true)+.playback 无 mix, 直接打断微信录音。
# 成熟处理(Apple 文档): began 只暂停不抢回, ended 按
# shouldResume 恢复。改: 不再启动 watcher; reclaim 入口加
# 中断进行中直接返回的保险(secondary hint 路径也挡住)。
edit("Sources/Coda/Core/Player/PlayerService.swift", [
    ("""                if SettingsManager.shared.mixWithOtherApps {
                    startOtherAppFinishWatcher()
                }""",
     """                // 中断期间不启动"其他 App 结束监听": 微信录音时
                // isOtherAudioPlaying 可能为 false, watcher 会误判
                // 结束并抢回会话打断录音(发语音断触)。等 ended
                // 通知按 shouldResume 恢复。"""),
    ("""    private func reclaimNowPlayingAfterOtherAppFinished(resumePlayback: Bool) {
        ensureAudioSessionActiveForPlayback()""",
     """    private func reclaimNowPlayingAfterOtherAppFinished(resumePlayback: Bool) {
        // 中断进行中绝不抢回会话(会打断微信录音/通话)。
        guard interruptionBeganAt == nil else { return }
        ensureAudioSessionActiveForPlayback()"""),
])

# 13) CarPlay 权限与场景(Kan 2026-12-21: 没有 CarPlay 权限,
# 全屏播放页显示"未在播放")。原版已有完整 CarPlay 界面
# (CarPlayConnector 四标签 + CPNowPlayingTemplate)与场景代理
# CarPlaySceneDelegate, 只是默认不开启: entitlement 与场景声明
# 靠 Scripts/configure-ios.sh --carplay 生成覆盖文件, CI 没跑它。
# 这里用 plistlib 生成等价覆盖(不依赖 macOS PlistBuddy):
# Generated/Info-CarPlay.plist(UISupportsCarPlay + CarPlay 场景)、
# Generated/CodaIOS-CarPlay.entitlements(carplay-audio)、
# CarPlay.local.xcconfig(Shared.xcconfig 用 #include? 拾取)。
# 注意: com.apple.developer.carplay-audio 是受限 entitlement,
# CI 未签名编译不受影响; P12 自签时描述文件不含此权限,
# 签名工具可能剥离它或安装失败, 能否在车机出现以实机为准。
import plistlib

_cfg = root / "Sources/iOS&iPadOS/Config"
_gen = _cfg / "Generated"
_gen.mkdir(parents=True, exist_ok=True)

with open(_cfg / "Info.plist", "rb") as _f:
    _info = plistlib.load(_f)
_info["UISupportsCarPlay"] = True
_info["UIApplicationSceneManifest"] = {
    "UIApplicationSupportsMultipleScenes": True,
    "UISceneConfigurations": {
        "CPTemplateApplicationSceneSessionRoleApplication": [
            {
                "UISceneConfigurationName": "CarPlay",
                "UISceneClassName": "CPTemplateApplicationScene",
                "UISceneDelegateClassName": "$(PRODUCT_MODULE_NAME).CarPlaySceneDelegate",
            }
        ]
    },
}
with open(_gen / "Info-CarPlay.plist", "wb") as _f:
    plistlib.dump(_info, _f)

with open(_cfg / "CodaIOS.entitlements", "rb") as _f:
    _ent = plistlib.load(_f)
_ent["com.apple.developer.carplay-audio"] = True
with open(_gen / "CodaIOS-CarPlay.entitlements", "wb") as _f:
    plistlib.dump(_ent, _f)

(_cfg / "CarPlay.local.xcconfig").write_text(
    "// CarPlay.local.xcconfig — 由 toolbox 补丁生成(等价 make configure-carplay)。\n"
    "CODA_INFOPLIST_FILE = $(CODA_IOS_CONFIG_DIR)/Generated/Info-CarPlay.plist\n"
    "CODA_ENTITLEMENTS_FILE = $(CODA_IOS_CONFIG_DIR)/Generated/CodaIOS-CarPlay.entitlements\n",
    encoding="utf-8",
)
print("patched CarPlay overlay (entitlement + scene)")

# 14) CarPlay 歌词大字在其他手机不触发(Kan 2026-12-28, 只修 iOS):
# 根源两层: ① isCarPlay 只认 CarPlayConnector.isConnected, 那要
# CarPlay 场景连上才为 true, P12 描述文件无 carplay-audio 权限时
# 场景永远连不上; ② 车载歌词开关 carBluetoothLyricsEnabled 新装
# 默认 false。Kan 自己手机开过该开关(存量设置)所以正常, 新手机
# 两条都不满足, 歌词/歌名不互换。改法(与第 8 节自动播放同一套
# 多路检测): CarPlay 场景 / carAudio 路线 / 车载蓝牙分类 / 外接屏
# / 车载设备名任一命中即视为连车机, 强制歌词大字 .title, 不再
# 依赖 carBluetoothLyricsEnabled、carPlayNowPlayingLyricsEnabled
# 与 enhancedFeaturesEnabled 的存量设置; 断开后走原设置恢复。
# Mac 无车机, 检测恒 false, 行为不变。
_np = _np_path.read_text(encoding="utf-8")

def _swap(old, new, count, label):
    global _np
    assert _np.count(old) == count, f"{label} 锚点数量 {_np.count(old)} != {count}"
    _np = _np.replace(old, new)

_swap("""        let isCarPlay: Bool = {
            #if os(iOS)
            return CarPlayConnector.shared.isConnected
            #else
            return false
            #endif
        }()""",
      "        let isCarPlay = Self.isCarConnectedForLyrics()",
      2, "isCarPlay 闭包")
_swap("                let carPlay = CarPlayConnector.shared.isConnected",
      "                let carPlay = Self.isCarConnectedForLyrics()",
      1, "封面回调 carPlay")
_swap("""        let isBluetoothOrCar = BluetoothAudioMonitor.shared.isRouteBluetoothOrCar
            || (isCarPlay && settings.carPlayNowPlayingLyricsEnabled)""",
      """        let isBluetoothOrCar = BluetoothAudioMonitor.shared.isRouteBluetoothOrCar
            || isCarPlay""",
      2, "isBluetoothOrCar")
_swap("""        let effectiveCarLyricsEnabled = settings.enhancedFeaturesEnabled
            && (settings.carBluetoothLyricsEnabled || (isCarPlay && settings.carPlayNowPlayingLyricsEnabled))""",
      """        let effectiveCarLyricsEnabled = isCarPlay
            || (settings.enhancedFeaturesEnabled && settings.carBluetoothLyricsEnabled)""",
      2, "effectiveCarLyricsEnabled")
_swap("                    isBluetoothOrCar: BluetoothAudioMonitor.shared.isRouteBluetoothOrCar || (carPlay && SettingsManager.shared.carPlayNowPlayingLyricsEnabled),",
      "                    isBluetoothOrCar: BluetoothAudioMonitor.shared.isRouteBluetoothOrCar || carPlay,",
      1, "封面回调 isBluetoothOrCar")
_swap("        guard settings.enhancedFeaturesEnabled else { return nil }",
      "        guard settings.enhancedFeaturesEnabled || isCarPlay else { return nil }",
      1, "resolveLiveLyricContext 增强开关")
_swap("        let carLyricsOn = settings.carBluetoothLyricsEnabled || (isCarPlay && settings.carPlayNowPlayingLyricsEnabled)",
      "        let carLyricsOn = settings.carBluetoothLyricsEnabled || isCarPlay",
      1, "carLyricsOn")
_swap("        if isCarPlay && settings.carPlayNowPlayingLyricsEnabled && !BluetoothAudioMonitor.shared.isBluetoothConnected {",
      "        if isCarPlay && !BluetoothAudioMonitor.shared.isBluetoothConnected {",
      1, "CarPlay 歌词提前量")
# 外接屏接入/断开也要刷新(路线不变时蓝牙监听不会触发)
_swap("""        CarPlayConnector.shared.$isConnected
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] connected in
                guard let self else { return }
                if connected, let player = self.player {
                    self.forceRefresh(player: player)
                }
                self.refreshBluetoothLyricsState(immediate: true)
            }
            .store(in: &playbackStateCancellables)""",
      """        CarPlayConnector.shared.$isConnected
            .removeDuplicates()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] connected in
                guard let self else { return }
                if connected, let player = self.player {
                    self.forceRefresh(player: player)
                }
                self.refreshBluetoothLyricsState(immediate: true)
            }
            .store(in: &playbackStateCancellables)
        for name in [UIScreen.didConnectNotification, UIScreen.didDisconnectNotification] {
            NotificationCenter.default.publisher(for: name)
                .receive(on: DispatchQueue.main)
                .sink { [weak self] _ in
                    self?.refreshBluetoothLyricsState(immediate: true)
                }
                .store(in: &playbackStateCancellables)
        }""",
      1, "CarPlay 连接监听")
# 多路车机检测 helper, 插在 refreshBluetoothLyricsState 前
_swap("    func refreshBluetoothLyricsState(immediate: Bool = false) {",
      '''    /// 是否连着车机(歌词大字触发用): CarPlay 场景、carAudio
    /// 路线、车载蓝牙分类、外接屏、车载设备名多路检测。P12 无
    /// CarPlay 权限时场景连不上, 只认场景会在新手机永不触发。
    private static func isCarConnectedForLyrics() -> Bool {
        #if os(iOS)
        if CarPlayConnector.shared.isConnected { return true }
        if BluetoothAudioMonitor.shared.isCarAudioConnected { return true }
        if BluetoothAudioMonitor.shared.isBluetoothConnected,
           BluetoothAudioMonitor.shared.activeDeviceKind == .car { return true }
        if UIScreen.screens.count > 1 { return true }
        let session = AVAudioSession.sharedInstance()
        if session.currentRoute.outputs.contains(where: { $0.portType == .carAudio }) {
            return true
        }
        if session.availableInputs?.contains(where: { $0.portType == .carAudio }) == true {
            return true
        }
        let names = session.currentRoute.outputs.map { $0.portName.lowercased() }
        let carHints = ["carplay", "carup", "diplay", "车载", "汽车", "车机"]
        return names.contains { name in carHints.contains { name.contains($0) } }
        #else
        return false
        #endif
    }

    func refreshBluetoothLyricsState(immediate: Bool = false) {''',
      1, "车机检测 helper")
_np_path.write_text(_np, encoding="utf-8")
print("patched NowPlayingManager.swift (CarPlay 歌词多路检测强制触发)")

# 15) 版本号递增(Kan 2026-12-28: 每次更新版本号往后加):
# 单一来源 coda/VERSION, patch 写进 iOS Info.plist(覆盖 workflow
# 写死的 MARKETING_VERSION)与 Mac build-app.sh, update-notes 同步。
_version = (pathlib.Path(__file__).resolve().parent / "VERSION").read_text(encoding="utf-8").strip()
for _plist in [_cfg / "Info.plist", _gen / "Info-CarPlay.plist"]:
    with open(_plist, "rb") as _f:
        _d = plistlib.load(_f)
    _d["CFBundleShortVersionString"] = _version
    with open(_plist, "wb") as _f:
        plistlib.dump(_d, _f)
edit("Scripts/build-app.sh", [
    ('[ -n "$ENV_MARKETING_VERSION" ] && MARKETING_VERSION="$ENV_MARKETING_VERSION"',
     f'MARKETING_VERSION="{_version}"  # toolbox coda/VERSION 单一来源'),
    # 编译失败把 error 行打成 GitHub 标注(日志接口无权限时也能看根源)
    ("set -euo pipefail",
     """set -euo pipefail
exec > >(tee /tmp/coda-build-app.log) 2>&1
trap 'rc=$?; sleep 1; if [ $rc -ne 0 ]; then grep -E "error:|ERROR|fatal" /tmp/coda-build-app.log | tail -8 | while IFS= read -r line; do echo "::error::${line//%/%25}"; done; tail -3 /tmp/coda-build-app.log | while IFS= read -r line; do echo "::error::TAIL ${line//%/%25}"; done; fi' EXIT"""),
    ('''  swift build -c "$CONF" ${EXTRA_FLAGS[@]+"${EXTRA_FLAGS[@]}"} \\
    ${triple_flags[@]+"${triple_flags[@]}"} --product "$APP_NAME"''',
     '''  if ! swift build -c "$CONF" ${EXTRA_FLAGS[@]+"${EXTRA_FLAGS[@]}"} \\
    ${triple_flags[@]+"${triple_flags[@]}"} --product "$APP_NAME" > /tmp/coda-mac-build.log 2>&1; then
    grep -E "error:|fatal error|Undefined symbols|^ld: " /tmp/coda-mac-build.log | head -8 | while IFS= read -r line; do echo "::error::${line//%/%25}"; done
    tail -3 /tmp/coda-mac-build.log | while IFS= read -r line; do echo "::error::TAIL ${line//%/%25}"; done
    exit 1
  fi
  tail -5 /tmp/coda-mac-build.log'''),
])
print("patched version", _version)

# 16) 当天首次启动自动查更新(Kan 2026-12-28): 原逻辑被
# settings.autoCheckUpdates 存量 false 挡住(默认改 true 只对新装
# 生效), 去掉设置门, 每天节流在 IOSUpdater.check 内; 有新版才弹,
# 弹窗加右上角关闭按钮(以后再说/不再提醒已有, 下滑也可关)。
edit("Sources/Coda/Features/IOSMainWindow.swift", [
    ("""                if settings.autoCheckUpdates {
                    IOSUpdater.shared.check(interactive: false)
                }""",
     "                IOSUpdater.shared.check(interactive: false)"),
])
edit("Sources/Coda/Features/Pages/IOSUpdater.swift", [
    ("""    var body: some View {
        VStack(spacing: 22) {""",
     """    var body: some View {
        VStack(spacing: 22) {
            HStack {
                Spacer()
                Button {
                    IOSUpdater.shared.showSheet = false
                    dismiss()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 24)).foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("关闭")
            }"""),
    (".presentationDetents([.height(360)])", ".presentationDetents([.height(460), .large])"),
])

print("Coda 更新通道补丁完成")

# 2026-12-28 重新触发编译（macos-26 排队 15 分钟被容量取消，未拿到机器）
# 2026-12-28 再次重新触发编译（macos-26 第二次容量取消）
# 2026-12-28 第三次重新触发编译（macos-26 容量取消）
# 2026-12-28 第四次重新触发编译（macos-26 容量取消）
# 2026-12-28 第五次重新触发编译（macos-26 容量取消）
# 2026-12-28 重新触发编译（macos-26 排队容量取消）
# 2026-12-28 第二次重新触发编译（macos-26 排队容量取消）
# 2026-12-28 第三次重新触发编译（macos-26 排队容量取消）
