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
    # 每天首次自动检查: 只有新版才弹; 点过不再提醒的版本不弹(下个新版再弹)
    ("""                    phase = .available(latest)
                    showSheet = true""",
     """                    phase = .available(latest)
                    let dismissedKey = "coda.update.dismissedVersion"
                    let versionKey = "\\(latest.version)-\\(latest.updatedAt?.timeIntervalSince1970 ?? 0)"
                    if interactive || UserDefaults.standard.string(forKey: dismissedKey) != versionKey {
                        showSheet = true
                    }"""),
    # 弹窗加不再提醒按钮, 稍后改以后再说(明天首次再弹)
    ("                laterButton",
     """                laterButton
                Button("不再提醒") {
                    let versionKey = "\\(release.version)-\\(release.updatedAt?.timeIntervalSince1970 ?? 0)"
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
                let versionKey = "\\(latest.version)-\\(latest.updatedAt?.timeIntervalSince1970 ?? 0)"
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
# 播放中每秒 tick 一次(CarPlay 车机不靠系统外推时也能走);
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
     "    private var lastElapsedPushRate: Double = -1\n    private var progressTickTask: Task<Void, Never>?\n    private var progressArtworkKey: String?"),
    ("""        liveLyricBoundaryTask?.cancel()
        liveLyricBoundaryTask = nil
        artworkTask?.cancel()""",
     """        progressTickTask?.cancel()
        progressTickTask = nil
        liveLyricBoundaryTask?.cancel()
        liveLyricBoundaryTask = nil
        artworkTask?.cancel()"""),
    ("    func forceRefresh(player: PlayerService) {",
     '''    /// 统一推送入口: 推送前把 duration/elapsed/rate 刷成当前值,
    /// 歌词/封面刷新不得用旧 elapsed 覆盖进度。播放中每秒 tick。
    nonisolated static func codaClockText(_ seconds: TimeInterval) -> String {
        let total = max(0, Int(seconds.rounded()))
        if total >= 3600 {
            return String(format: "%d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
        }
        return String(format: "%d:%02d", total / 60, total % 60)
    }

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
        // Kan 2026-12-21 选定: 仪表盘小卡片系统不给时间数字,
        // 把已播/总时长画进封面底部进度条两端, 每秒 tick 重绘。
        applyProgressArtwork(elapsed: clockElapsed, duration: clockDuration)
        let rate: Double = info[MPNowPlayingInfoPropertyPlaybackRate] as? Double ?? 0
        lastElapsedPushUptime = ProcessInfo.processInfo.systemUptime
        lastElapsedPushValue = info[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? TimeInterval ?? 0
        lastElapsedPushRate = rate
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = rate > 0 ? .playing : .paused
        if rate > 0 { startProgressTicker() }
    }

    /// 封面底部进度条: 半透明条 + 左端已播 + 右端总时长 + 进度线。
    /// 600x600 小图, 只在秒/曲目变化时重绘, 其余推送复用缓存图。
    private func applyProgressArtwork(elapsed: TimeInterval, duration: TimeInterval) {
        #if os(iOS)
        guard duration > 0, let base = baseArtworkImage else { return }
        let key = "\(baseTrackKey ?? "")|\(Int(elapsed))|\(Int(duration))"
        guard progressArtworkKey != key else { return }
        progressArtworkKey = key
        let image = Self.renderProgressCover(baseImage: base, elapsed: elapsed, duration: duration)
        info[MPMediaItemPropertyArtwork] =
            MPMediaItemArtwork(boundsSize: image.size) { _ in image }
        #endif
    }

    #if os(iOS)
    nonisolated static func renderProgressCover(baseImage: UIImage,
                                                elapsed: TimeInterval,
                                                duration: TimeInterval) -> UIImage {
        let side: CGFloat = 600
        let size = CGSize(width: side, height: side)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        return renderer.image { ctx in
            let rect = CGRect(origin: .zero, size: size)
            let imgSize = baseImage.size
            if imgSize.width > 0 && imgSize.height > 0 {
                let scale = max(side / imgSize.width, side / imgSize.height)
                let drawW = imgSize.width * scale
                let drawH = imgSize.height * scale
                baseImage.draw(in: CGRect(x: (side - drawW) / 2, y: (side - drawH) / 2,
                                          width: drawW, height: drawH))
            } else {
                UIColor.black.setFill()
                ctx.fill(rect)
            }
            // 底部半透明条
            let barH: CGFloat = 72
            let barRect = CGRect(x: 0, y: side - barH, width: side, height: barH)
            UIColor.black.withAlphaComponent(0.55).setFill()
            ctx.fill(barRect)
            // 两端时间
            let font = UIFont.monospacedDigitSystemFont(ofSize: 30, weight: .semibold)
            let attrs: [NSAttributedString.Key: Any] = [
                .font: font, .foregroundColor: UIColor.white,
            ]
            let left = codaClockText(elapsed) as NSString
            let right = codaClockText(duration) as NSString
            let pad: CGFloat = 24
            let textY = side - barH + 8
            left.draw(at: CGPoint(x: pad, y: textY), withAttributes: attrs)
            let rightW = right.size(withAttributes: attrs).width
            right.draw(at: CGPoint(x: side - pad - rightW, y: textY), withAttributes: attrs)
            // 进度线
            let trackY = side - 18
            let trackRect = CGRect(x: pad, y: trackY, width: side - pad * 2, height: 7)
            UIColor.white.withAlphaComponent(0.35).setFill()
            UIBezierPath(roundedRect: trackRect, cornerRadius: 3.5).fill()
            let frac = min(1, max(0, elapsed / duration))
            if frac > 0 {
                let fillRect = CGRect(x: pad, y: trackY,
                                      width: (side - pad * 2) * CGFloat(frac), height: 7)
                UIColor.white.setFill()
                UIBezierPath(roundedRect: fillRect, cornerRadius: 3.5).fill()
            }
        }
    }
    #endif

    private func startProgressTicker() {
        guard progressTickTask == nil else { return }
        progressTickTask = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                guard let self, let player = self.player,
                      player.isPlaying, !self.info.isEmpty else { break }
                self.pushNowPlayingInfo()
            }
            self?.progressTickTask = nil
        }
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

print("Coda 更新通道补丁完成")
