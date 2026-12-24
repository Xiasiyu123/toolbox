import SwiftUI
import AVFoundation
import AVKit
import UIKit
import CommonCrypto
import KSPlayer
#if os(iOS)
import MediaPlayer
#endif

struct PlayRequest: Identifiable, Hashable {
    let id = UUID()
    let animeId: String
    let animeName: String
    let pic: String
    let source: AnimeSource
    let startIndex: Int
    let resumePosition: Double
}

// MARK: - KSPlayer 回调（FFmpeg 内核，能放源站 H265）

final class KSPlayerDelegateProxy: NSObject, MediaPlayerDelegate {
    // MediaPlayerDelegate 协议本身是 @MainActor，类被推断为隔离；
    // init 与回调属性标 nonisolated，才能在 ViewModel 的非隔离上下文里创建/赋值
    nonisolated override init() { super.init() }
    nonisolated(unsafe) var onReady: (() -> Void)?
    nonisolated(unsafe) var onFinish: ((Error?) -> Void)?
    @MainActor func readyToPlay(player: some MediaPlayerProtocol) { DispatchQueue.main.async { [weak self] in self?.onReady?() } }
    @MainActor func changeLoadState(player: some MediaPlayerProtocol) {}
    @MainActor func changeBuffering(player: some MediaPlayerProtocol, progress: Int) {}
    @MainActor func playBack(player: some MediaPlayerProtocol, loopCount: Int) {}
    @MainActor func finish(player: some MediaPlayerProtocol, error: Error?) { DispatchQueue.main.async { [weak self] in self?.onFinish?(error) } }
}


// MARK: - 离线下载管理（共享状态：播放页/详情页发起，设置页查看；2026-12-24 下载速度与失败重试优化，再触发编译）

struct DownloadedFile: Identifiable, Hashable {
    let url: URL
    let size: Int64
    let date: Date
    let animeName: String
    let episodeName: String
    var id: String { url.path }
    var name: String { url.deletingPathExtension().lastPathComponent }
}

struct ActiveDownload: Identifiable {
    let id = UUID()
    let name: String
    var progress: Double = 0
    var speedBytesPerSec: Double = 0
    var downloadedBytes: Int64 = 0
    var speedText: String {
        guard speedBytesPerSec > 0 else { return "" }
        if speedBytesPerSec >= 1_048_576 { return String(format: "%.1f MB/s", speedBytesPerSec / 1_048_576) }
        return String(format: "%.0f KB/s", speedBytesPerSec / 1024)
    }
}

/// 批量下载队列里的一集（播放地址下载时才解析，避免排队久了链接过期）
struct QueuedDownload: Identifiable {
    let id = UUID()
    let animeId: String
    let animeName: String
    let episodeName: String
    let play: String
    let quality: String
    var fileName: String { AnimeDownloadManager.fileName(anime: animeName, episode: episodeName) }
}

/// 断点续传状态（与 .part 临时文件配套，存 Downloads/{fileName}.resume.json）
struct DownloadResumeState: Codable {
    var sourceURL: String
    var partFileName: String      // 如 {fileName}.ts.part / {fileName}.mp4.part
    var segmentCount: Int = 0     // m3u8 总分片数（mp4 为 0）
    var completedSegments: Int = 0 // m3u8 已保序写入的分片数（续传起点）
    var bytes: Int64 = 0          // .part 已写入字节数（校验用）
    var fingerprint: String = ""  // m3u8 分片列表指纹，变了就不能续
}

/// 可续传的未完成下载（离线缓存页展示）
struct ResumableDownload: Identifiable {
    let fileName: String
    let animeName: String
    let episodeName: String
    let progress: Double   // 0~1，mp4 未知总大小时为 0
    let bytes: Int64
    var id: String { fileName }
}

/// 下载速度平滑计算盒（引用类型，跨回调共享）
final class DownloadSpeedBox {
    var lastTime = Date()
    var lastBytes: Int64 = 0
    var speed: Double = 0
    var lastUI = Date.distantPast
}

final class AnimeDownloadManager: ObservableObject {
    static let shared = AnimeDownloadManager()
    @Published var active: [ActiveDownload] = []
    @Published var queue: [QueuedDownload] = []
    @Published var files: [DownloadedFile] = []
    @Published var resumables: [ResumableDownload] = []
    @Published var lastQueueError: String?

    /// 同时下载集数上限
    static let maxConcurrentEpisodes = 3
    /// 批量下载时单集分片并发（3 集 × 5 路 = 15 条连接，避免总连接爆炸）
    static let batchSegmentConcurrency = 5

    private var queueWorkers: [UUID: Task<Void, Never>] = [:]
    private var activeTasks: [String: Task<URL, Error>] = [:]
    private var batchActiveNames: Set<String> = []
    private var batchCancelled = false

    static var downloadsDir: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return docs.appendingPathComponent("Downloads", isDirectory: true)
    }

    var totalSize: Int64 { files.reduce(0) { $0 + $1.size } }

    /// 统一文件名：{剧名}-{集名}，去掉路径非法字符
    static func fileName(anime: String, episode: String) -> String {
        "\(anime)-\(episode)"
            .components(separatedBy: CharacterSet(charactersIn: "/\\:*?\"<>|")).joined(separator: "_")
    }

    // MARK: 元数据（剧名/集名，新下载写入；旧文件靠文件名解析兜底）

    private struct DownloadMeta: Codable {
        var anime: String
        var episode: String
    }

    private static var metaURL: URL { downloadsDir.appendingPathComponent("metadata.json") }

    private static func loadMeta() -> [String: DownloadMeta] {
        guard let data = try? Data(contentsOf: metaURL),
              let dict = try? JSONDecoder().decode([String: DownloadMeta].self, from: data) else { return [:] }
        return dict
    }

    private static func saveMeta(_ meta: [String: DownloadMeta]) {
        try? FileManager.default.createDirectory(at: downloadsDir, withIntermediateDirectories: true)
        if let data = try? JSONEncoder().encode(meta) {
            try? data.write(to: metaURL, options: .atomic)
        }
    }

    private static func recordMeta(fileName: String, anime: String, episode: String) {
        guard !anime.isEmpty else { return }
        var meta = loadMeta()
        meta[fileName] = DownloadMeta(anime: anime, episode: episode)
        saveMeta(meta)
    }

    // MARK: 断点续传状态文件

    static func resumeStateURL(fileName: String) -> URL {
        downloadsDir.appendingPathComponent(fileName + ".resume.json")
    }

    static func loadResumeState(fileName: String) -> DownloadResumeState? {
        guard let data = try? Data(contentsOf: resumeStateURL(fileName: fileName)) else { return nil }
        return try? JSONDecoder().decode(DownloadResumeState.self, from: data)
    }

    static func saveResumeState(_ state: DownloadResumeState, fileName: String) {
        try? FileManager.default.createDirectory(at: downloadsDir, withIntermediateDirectories: true)
        if let data = try? JSONEncoder().encode(state) {
            try? data.write(to: resumeStateURL(fileName: fileName), options: .atomic)
        }
    }

    /// 删除某集的断点临时文件与状态（下载完成/用户删续传/换线路时调用）
    static func clearResume(fileName: String) {
        if let state = loadResumeState(fileName: fileName) {
            try? FileManager.default.removeItem(at: downloadsDir.appendingPathComponent(state.partFileName))
        }
        // 兜底：两种扩展名的 .part 都清
        for ext in ["ts.part", "mp4.part"] {
            try? FileManager.default.removeItem(at: downloadsDir.appendingPathComponent(fileName + "." + ext))
        }
        try? FileManager.default.removeItem(at: resumeStateURL(fileName: fileName))
    }

    /// 某集是否有可续传的断点（返回其源地址，队列选线时优先用同一条）
    static func resumeSourceURL(fileName: String) -> String? {
        guard let state = loadResumeState(fileName: fileName),
              FileManager.default.fileExists(atPath: downloadsDir.appendingPathComponent(state.partFileName).path)
        else { return nil }
        return state.sourceURL
    }

    /// 文件名解析兜底：{剧名}-{集名}，取最后一个连字符（集名一般不含连字符）
    static func parseName(_ fileName: String) -> (anime: String, episode: String) {
        if let idx = fileName.lastIndex(of: "-"), idx > fileName.startIndex {
            let anime = String(fileName[..<idx])
            let episode = String(fileName[fileName.index(after: idx)...])
            if !anime.isEmpty, !episode.isEmpty { return (anime, episode) }
        }
        return (fileName, "")
    }

    func refresh() {
        let dir = Self.downloadsDir
        let meta = Self.loadMeta()
        let urls = (try? FileManager.default.contentsOfDirectory(
            at: dir, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])) ?? []
        let list: [DownloadedFile] = urls.compactMap { url in
            guard !url.lastPathComponent.hasSuffix(".part"),
                  ["ts", "mp4", "mkv", "mov"].contains(url.pathExtension.lowercased()) else { return nil }
            let v = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
            let base = url.deletingPathExtension().lastPathComponent
            let parsed = Self.parseName(base)
            let m = meta[base]
            return DownloadedFile(url: url, size: Int64(v?.fileSize ?? 0),
                                  date: v?.contentModificationDate ?? Date(),
                                  animeName: m?.anime ?? parsed.anime,
                                  episodeName: m?.episode ?? parsed.episode)
        }.sorted { $0.date > $1.date }
        // 可续传列表：有 .resume.json 且 .part 还在、且不是已完成文件
        let doneNames = Set(list.map(\.name))
        let resumeList: [ResumableDownload] = urls.compactMap { url in
            guard url.lastPathComponent.hasSuffix(".resume.json") else { return nil }
            let base = String(url.lastPathComponent.dropLast(".resume.json".count))
            guard !doneNames.contains(base),
                  let state = Self.loadResumeState(fileName: base),
                  FileManager.default.fileExists(atPath: dir.appendingPathComponent(state.partFileName).path)
            else { return nil }
            let parsed = Self.parseName(base)
            let m = meta[base]
            let progress = state.segmentCount > 0
                ? Double(state.completedSegments) / Double(state.segmentCount) : 0
            return ResumableDownload(fileName: base,
                                     animeName: m?.anime ?? parsed.anime,
                                     episodeName: m?.episode ?? parsed.episode,
                                     progress: progress, bytes: state.bytes)
        }.sorted { $0.fileName < $1.fileName }
        DispatchQueue.main.async {
            self.files = list
            self.resumables = resumeList
        }
    }

    /// 某集是否已下载/下载中/排队中（批量选择页标记用）
    @MainActor
    func downloadState(fileName: String) -> String? {
        if active.contains(where: { $0.name == fileName }) { return "下载中" }
        if queue.contains(where: { $0.fileName == fileName }) { return "已排队" }
        if files.contains(where: { $0.name == fileName }) { return "已下载" }
        return nil
    }

    /// 删除可续传断点（临时文件一起删，下次从头下）
    func deleteResumable(_ item: ResumableDownload) {
        guard !active.contains(where: { $0.name == item.fileName }) else { return }
        Self.clearResume(fileName: item.fileName)
        refresh()
    }

    func delete(_ file: DownloadedFile) {
        // 正在下载的同名文件不能删（active.name 是不带扩展名的 fileName）
        guard !active.contains(where: { $0.name == file.name }) else { return }
        Self.clearResume(fileName: file.name)
        try? FileManager.default.removeItem(at: file.url)
        var meta = Self.loadMeta()
        meta[file.name] = nil
        Self.saveMeta(meta)
        refresh()
    }

    func deleteGroup(animeName: String) {
        for f in files where f.animeName == animeName {
            delete(f)
        }
    }

    func clearAll() {
        var meta = Self.loadMeta()
        for f in files where !active.contains(where: { $0.name == f.name }) {
            Self.clearResume(fileName: f.name)
            try? FileManager.default.removeItem(at: f.url)
            meta[f.name] = nil
        }
        for r in resumables where !active.contains(where: { $0.name == r.fileName }) {
            Self.clearResume(fileName: r.fileName)
            meta[r.fileName] = nil
        }
        Self.saveMeta(meta)
        refresh()
    }

    // MARK: 单集下载（播放页）

    func start(url: URL, fileName: String, animeName: String = "", episodeName: String = "") async throws -> URL {
        try await perform(url: url, fileName: fileName, animeName: animeName, episodeName: episodeName)
    }

    private func perform(url: URL, fileName: String, animeName: String, episodeName: String,
                         segmentConcurrency: Int = 12) async throws -> URL {
        let task: ActiveDownload? = await MainActor.run {
            guard !self.active.contains(where: { $0.name == fileName }) else { return nil }
            let a = ActiveDownload(name: fileName)
            self.active.append(a)
            return a
        }
        guard let task else {
            throw NSError(domain: "download", code: -1,
                          userInfo: [NSLocalizedDescriptionKey: "这一集正在下载中"])
        }
        Self.recordMeta(fileName: fileName, anime: animeName, episode: episodeName)
        // 内层任务登记在册，离线缓存页可单独取消这一集（取消保留断点，下次续传）
        let inner = Task<URL, Error> { [weak self] in
            // 速度计算：按已下载字节增量做指数平滑；UI 更新节流到 4 次/秒，
            // 避免每分片/每数据块都刷 @Published 拖慢主线程
            let box = DownloadSpeedBox()
            let boxLock = NSLock()
            return try await AnimePlayerViewModel.downloadVideo(
                url: url, fileName: fileName, segmentConcurrency: segmentConcurrency) { p, bytes in
                boxLock.lock()
                let now = Date()
                let dt = now.timeIntervalSince(box.lastTime)
                if dt >= 0.5, bytes > box.lastBytes {
                    let inst = Double(bytes - box.lastBytes) / dt
                    box.speed = box.speed == 0 ? inst : box.speed * 0.6 + inst * 0.4
                    box.lastTime = now; box.lastBytes = bytes
                }
                let speed = box.speed
                let shouldUI = p >= 1 || now.timeIntervalSince(box.lastUI) >= 0.25
                if shouldUI { box.lastUI = now }
                boxLock.unlock()
                guard shouldUI else { return }
                DispatchQueue.main.async {
                    guard let self, let i = self.active.firstIndex(where: { $0.id == task.id }) else { return }
                    self.active[i].progress = p
                    self.active[i].speedBytesPerSec = speed
                    self.active[i].downloadedBytes = bytes
                }
            }
        }
        await MainActor.run { self.activeTasks[fileName] = inner }
        do {
            let out = try await withTaskCancellationHandler {
                try await inner.value
            } onCancel: {
                inner.cancel()
            }
            await MainActor.run {
                self.active.removeAll { $0.id == task.id }
                self.activeTasks[fileName] = nil
            }
            refresh()
            return out
        } catch {
            await MainActor.run {
                self.active.removeAll { $0.id == task.id }
                self.activeTasks[fileName] = nil
            }
            refresh()
            throw error
        }
    }

    /// 单独取消正在下载的一集（保留断点，下次下载同一集自动续传）
    @MainActor
    func cancelActive(fileName: String) {
        activeTasks[fileName]?.cancel()
    }

    // MARK: 批量下载队列（同时最多 3 集，单集内 4 路分片并发）

    /// 加入队列，返回实际加入集数（已下载/下载中/已排队的自动跳过）
    @MainActor
    func enqueueBatch(_ items: [QueuedDownload]) -> Int {
        var added = 0
        for item in items {
            guard downloadState(fileName: item.fileName) == nil else { continue }
            queue.append(item)
            added += 1
        }
        if added > 0 {
            lastQueueError = nil
            batchCancelled = false
        }
        startQueueIfNeeded()
        return added
    }

    @MainActor
    func cancelQueued(_ item: QueuedDownload) {
        queue.removeAll { $0.id == item.id }
    }

    /// 取消全部：清空队列并停掉正在下载的批量集数（断点保留，可续传）
    @MainActor
    func cancelBatch() {
        batchCancelled = true
        queue.removeAll()
        for name in batchActiveNames { activeTasks[name]?.cancel() }
        for worker in queueWorkers.values { worker.cancel() }
    }

    @MainActor
    private func startQueueIfNeeded() {
        // 按队列长度补 worker，上限 3 个同时下载
        while queueWorkers.count < Self.maxConcurrentEpisodes,
              queueWorkers.count < queue.count + batchActiveNames.count,
              !queue.isEmpty {
            let workerId = UUID()
            queueWorkers[workerId] = Task { [weak self] in
                guard let self else { return }
                await self.queueWorkerLoop()
                await MainActor.run {
                    self.queueWorkers[workerId] = nil
                    // 收尾瞬间新加入的集数不能卡住：队列非空就补 worker
                    if !self.batchCancelled { self.startQueueIfNeeded() }
                }
                self.refresh()
            }
        }
    }

    private func queueWorkerLoop() async {
        while !Task.isCancelled {
            let next: QueuedDownload? = await MainActor.run {
                guard !self.queue.isEmpty else { return nil }
                let item = self.queue.removeFirst()
                self.batchActiveNames.insert(item.fileName)
                return item
            }
            guard let item = next else { break }
            do {
                try await downloadQueued(item)
            } catch is CancellationError {
                await MainActor.run { self.batchActiveNames.remove(item.fileName) }
                // 全部取消才停 worker；单独取消一集则继续下一集
                if await MainActor.run(body: { self.batchCancelled }) || Task.isCancelled { break }
                continue
            } catch {
                await MainActor.run {
                    self.lastQueueError = "\(item.animeName) \(item.episodeName) 下载失败：\(error.localizedDescription)"
                }
            }
            await MainActor.run { self.batchActiveNames.remove(item.fileName) }
        }
    }

    /// 下载队列里的一集：多线路测速选最快，失败自动换下一条（最多试 3 条）
    private func downloadQueued(_ item: QueuedDownload) async throws {
        // 轮到这一集才解析播放地址，避免排队期间链接过期
        var candidates = try await AnimeAPI.resolveDownloadCandidates(
            vid: item.animeId, play: item.play, episode: item.episodeName, quality: item.quality)
        // 有断点就优先用断点那条线路续传（换线路分片对不上，只能从头下）
        if let resumeURL = Self.resumeSourceURL(fileName: item.fileName) {
            candidates.removeAll { $0 == resumeURL }
            candidates.insert(resumeURL, at: 0)
        } else if candidates.count > 1 {
            candidates = await AnimePlayerViewModel.probeOrder(candidates)
        }
        var lastError: Error?
        for (attempt, urlString) in candidates.prefix(3).enumerated() {
            if Task.isCancelled { throw CancellationError() }
            guard let url = URL(string: urlString) else { continue }
            do {
                _ = try await perform(url: url, fileName: item.fileName,
                                      animeName: item.animeName, episodeName: item.episodeName,
                                      segmentConcurrency: Self.batchSegmentConcurrency)
                return
            } catch is CancellationError {
                throw CancellationError()
            } catch {
                lastError = error
                // 同一条线路先重试 2 次（断点续传接着下，退避 1s/3s），
                // 还失败再换线从头下；单线路时也靠这个重试扛临时抖动
                for retry in 0..<2 {
                    try? await Task.sleep(nanoseconds: UInt64(retry == 0 ? 1_000_000_000 : 3_000_000_000))
                    if Task.isCancelled { throw CancellationError() }
                    do {
                        _ = try await perform(url: url, fileName: item.fileName,
                                              animeName: item.animeName, episodeName: item.episodeName,
                                              segmentConcurrency: Self.batchSegmentConcurrency)
                        return
                    } catch is CancellationError {
                        throw CancellationError()
                    } catch {
                        lastError = error
                    }
                }
                // 换下一条线路：旧线路断点作废
                if attempt < min(3, candidates.count) - 1 {
                    Self.clearResume(fileName: item.fileName)
                }
            }
        }
        throw lastError ?? AnimeError.message("没有可用的下载线路")
    }
}

// MARK: - 画面比例（适应/铺满/拉伸，在线与离线播放共用，选择持久化）

enum VideoAspectMode: String, CaseIterable {
    case fit      // 适应：完整画面，两侧/上下可能有黑边
    case fill     // 铺满：填满屏幕，裁掉超出部分（去黑边）
    case stretch  // 拉伸：填满屏幕，画面变形

    var label: String {
        switch self {
        case .fit: return "适应"
        case .fill: return "铺满"
        case .stretch: return "拉伸"
        }
    }

    var icon: String {
        switch self {
        case .fit: return "aspectratio"
        case .fill: return "aspectratio.fill"
        case .stretch: return "arrow.left.and.right"
        }
    }

    var contentMode: UIView.ContentMode {
        switch self {
        case .fit: return .scaleAspectFit
        case .fill: return .scaleAspectFill
        case .stretch: return .scaleToFill
        }
    }

    var next: VideoAspectMode {
        switch self {
        case .fit: return .fill
        case .fill: return .stretch
        case .stretch: return .fit
        }
    }

    private static let defaultsKey = "player.aspectMode"

    static var saved: VideoAspectMode {
        VideoAspectMode(rawValue: UserDefaults.standard.string(forKey: defaultsKey) ?? "") ?? .fit
    }

    func save() {
        UserDefaults.standard.set(rawValue, forKey: Self.defaultsKey)
    }
}

// MARK: - 播放器视图模型

final class AnimePlayerViewModel: ObservableObject {
    let containerView = UIView()
    private var ksPlayer: KSMEPlayer?
    private let ksDelegate = KSPlayerDelegateProxy()
    let request: PlayRequest

    @Published var isPlaying = false
    @Published var isLoading = true
    @Published var errorText: String?
    @Published var currentTime: Double = 0
    @Published var duration: Double = 0
    @Published var controlsVisible = true
    @Published var speed: Double = 1.0
    @Published var aspectMode: VideoAspectMode = .saved
    @Published var currentIndex: Int
    // 跳过片头片尾（按剧记忆，换剧重新设置）
    @Published var skipIntroEnd: Double = 0      // 片头结束时间点（秒），0 = 未设置
    @Published var skipOutroSeconds: Double = 0  // 片尾长度（距结尾秒数），0 = 未设置
    @Published var skipToast: String?
    // 弹幕与下载
    @Published var danmakuOn = false
    @Published var danmakuItems: [DanmakuItem] = []
    @Published var downloadProgress: Double?
    private(set) var currentPlayURL: String = ""

    var onSaveProgress: ((Double, Double, Int, Bool) -> Void)?

    private var tickTimer: Timer?
    private var hideTimer: Timer?
    private var saveTimer: Timer?
    private var lastInteraction = Date()
    private var loadToken = 0
    private var savedOnExit = false
    private var didSkipIntro = false
    private var didSkipOutro = false
    private var allowIntroSkip = true
    private var toastWork: DispatchWorkItem?

    init(request: PlayRequest) {
        self.request = request
        self.currentIndex = request.startIndex
        let saved = Self.loadSkipSettings(animeId: request.animeId, animeName: request.animeName)
        self.skipIntroEnd = saved.intro
        self.skipOutroSeconds = saved.outro
        containerView.backgroundColor = .black
        installDelegateCallbacks()
        prepareAudioSession()
        startTimers()
    }

    /// stopPlayback 会把回调置 nil 防排队回调误触发；重新进入播放页时靠这里装回
    private func installDelegateCallbacks() {
        ksDelegate.onReady = { [weak self] in
            guard let self else { return }
            self.isLoading = false
            // 切集/跳过后确保自动播放（seek 会把状态停在 seeking，不恢复）
            if self.isPlaying { self.ksPlayer?.play() }
            if self.duration <= 0, let d = self.ksPlayer?.duration, d.isFinite, d > 0 { self.duration = d }
        }
        ksDelegate.onFinish = { [weak self] error in
            guard let self else { return }
            if error != nil {
                self.isLoading = false
                self.isPlaying = false
                self.errorText = "这一集播放失败，可能是源站线路问题。点重试，或换一条线路/清晰度再试。"
            } else {
                self.nextEpisode(auto: true)
            }
        }
    }

    /// 先 invalidate 旧的再建，避免 stop 后 timer 已死、或重复 start 时叠加两套
    private func startTimers() {
        tickTimer?.invalidate()
        hideTimer?.invalidate()
        saveTimer?.invalidate()
        tickTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
            self?.tick()
        }
        hideTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            self?.hideTick()
        }
        saveTimer = Timer.scheduledTimer(withTimeInterval: 5.0, repeats: true) { [weak self] _ in
            self?.save(completed: false)
        }
    }

    deinit {
        save(completed: false)
        stopPlayback()
        hideTimer?.invalidate()
        saveTimer?.invalidate()
        tickTimer?.invalidate()
    }

    /// 离开播放页：保存进度并立即停止播放（防止回到首页/其它页面还有声音）
    func stop() {
        save(completed: false)
        stopPlayback()
    }

    private func stopPlayback() {
        loadToken += 1
        // 先断回调再 shutdown：已排队到主队列的 finish/onReady 执行时读到 nil，
        // 不会在退出播放页后触发 nextEpisode 继续出声/多跳一集
        ksDelegate.onFinish = nil
        ksDelegate.onReady = nil
        ksPlayer?.pause()
        ksPlayer?.shutdown()
        ksPlayer = nil
        containerView.subviews.forEach { $0.removeFromSuperview() }
        isPlaying = false
        isLoading = false
        hideTimer?.invalidate()
        saveTimer?.invalidate()
    }

    // MARK: 对外

    func start() {
        // 重新进入播放页：装回 stopPlayback 置 nil 的回调、重建已 invalidate 的 timer；
        // 旧播放器实例在 load 里先 pause+shutdown 再建新的，不会叠加
        installDelegateCallbacks()
        startTimers()
        load(index: currentIndex, resume: request.resumePosition)
    }

    func retry() {
        load(index: currentIndex, resume: currentTime)
    }

    func togglePlay() {
        if isPlaying {
            ksPlayer?.pause()
            isPlaying = false
        } else {
            if duration > 0 && currentTime >= duration - 0.3 {
                seek(to: 0)
            }
            ksPlayer?.playbackRate = Float(speed)
            ksPlayer?.play()
            isPlaying = true
        }
    }

    func seek(to value: Double) {
        let clamped = min(max(value, 0), max(duration, 0))
        // KSPlayer seek 后 playbackState 停在 .seeking 不会自动恢复播放，
        // 完成回调里按当前意图恢复，否则跳过片头/拖动后画面停住须手动点播放
        let resumePlay = isPlaying
        ksPlayer?.seek(time: clamped) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self, resumePlay else { return }
                self.ksPlayer?.playbackRate = Float(self.speed)
                self.ksPlayer?.play()
                self.isPlaying = true
            }
        }
        currentTime = clamped
    }

    func setSpeed(_ value: Double) {
        speed = value
        ksPlayer?.playbackRate = Float(value)
    }

    /// 切换画面比例：适应 → 铺满 → 拉伸，记住选择
    func cycleAspectMode() {
        aspectMode = aspectMode.next
        aspectMode.save()
        let mode = aspectMode
        // contentMode 是 @MainActor 属性，本类非隔离，派发到主队列再赋值
        DispatchQueue.main.async { [weak self] in
            self?.ksPlayer?.contentMode = mode.contentMode
        }
        showSkipToast("画面：\(mode.label)")
    }

    func nextEpisode(auto: Bool = false) {
        guard currentIndex + 1 < request.source.episodes.count else {
            if auto { save(completed: true); isPlaying = false; controlsVisible = true }
            return
        }
        save(completed: false)
        currentIndex += 1
        load(index: currentIndex, resume: 0)
    }

    func previousEpisode() {
        guard currentIndex > 0 else { return }
        save(completed: false)
        currentIndex -= 1
        load(index: currentIndex, resume: 0)
    }

    func playEpisode(at index: Int) {
        guard request.source.episodes.indices.contains(index), index != currentIndex else { return }
        save(completed: false)
        currentIndex = index
        load(index: currentIndex, resume: 0)
    }

    // MARK: 跳过片头片尾设置

    private static let skipStoreKey = "skipSettingsByAnime.v1"

    private static func loadSkipSettings(animeId: String, animeName: String = "") -> (intro: Double, outro: Double) {
        let dict = UserDefaults.standard.dictionary(forKey: skipStoreKey) as? [String: [Double]] ?? [:]
        // 离线页按剧名存的设置也认（name:剧名），在线离线共用一份
        let v = dict[animeId] ?? dict["name:" + animeName] ?? []
        return (v.count > 0 ? v[0] : 0, v.count > 1 ? v[1] : 0)
    }

    private func saveSkipSettings() {
        var dict = UserDefaults.standard.dictionary(forKey: Self.skipStoreKey) as? [String: [Double]] ?? [:]
        if skipIntroEnd <= 0 && skipOutroSeconds <= 0 {
            dict.removeValue(forKey: request.animeId)
            dict.removeValue(forKey: "name:" + request.animeName)
        } else {
            dict[request.animeId] = [skipIntroEnd, skipOutroSeconds]
            // 同步一份剧名键，离线缓存页只有剧名、没有 animeId，靠它匹配
            dict["name:" + request.animeName] = [skipIntroEnd, skipOutroSeconds]
        }
        UserDefaults.standard.set(dict, forKey: Self.skipStoreKey)
        NotificationCenter.default.post(name: Notification.Name("AnimeSkipSettingsChanged"), object: nil)
    }

    /// 把当前播放位置设为这部剧的片头结束点
    func setIntroEndHere() {
        guard currentTime > 1 else { showSkipToast("先拖到片头结束处再点"); return }
        skipIntroEnd = currentTime
        didSkipIntro = true
        saveSkipSettings()
        showSkipToast("已记住：本剧片头跳到 \(Self.timeText(currentTime))")
    }

    /// 把当前播放位置设为这部剧的片尾开始点（按距结尾秒数记，每集都适用）
    func setOutroStartHere() {
        guard duration > 0, currentTime > 1, currentTime < duration - 1 else {
            showSkipToast("先拖到片尾开始处再点"); return
        }
        skipOutroSeconds = duration - currentTime
        didSkipOutro = true
        saveSkipSettings()
        showSkipToast("已记住：本剧跳过最后 \(Int(skipOutroSeconds)) 秒片尾")
    }

    func clearSkipSettings() {
        skipIntroEnd = 0
        skipOutroSeconds = 0
        saveSkipSettings()
        showSkipToast("已清除本剧跳过设置")
    }

    private func showSkipToast(_ text: String) {
        skipToast = text
        toastWork?.cancel()
        let work = DispatchWorkItem { [weak self] in self?.skipToast = nil }
        toastWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.0, execute: work)
    }

    private static func timeText(_ seconds: Double) -> String {
        let total = Int(seconds)
        return String(format: "%d:%02d", total / 60, total % 60)
    }

    func bumpInteraction() {
        lastInteraction = Date()
        if !controlsVisible {
            withAnimation(.easeInOut(duration: 0.18)) { controlsVisible = true }
        }
    }

    /// 手势滑动时只重置自动隐藏计时，不把控制条唤出来
    func noteInteraction() {
        lastInteraction = Date()
    }

    func toggleControls() {
        withAnimation(.easeInOut(duration: 0.18)) {
            controlsVisible.toggle()
            lastInteraction = Date()
        }
    }

    func save(completed: Bool = false) {
        onSaveProgress?(currentTime, duration, currentIndex, completed)
    }

    var episodeTitle: String {
        let eps = request.source.episodes
        return eps.indices.contains(currentIndex) ? eps[currentIndex] : "第 \(currentIndex + 1) 集"
    }

    var hasNext: Bool { currentIndex + 1 < request.source.episodes.count }
    var hasPrevious: Bool { currentIndex > 0 }

    // MARK: 内部

    private func prepareAudioSession() {
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        #endif
    }

    private func tick() {
        if downloadProgress != nil {
            downloadProgress = AnimeDownloadManager.shared.active.first?.progress ?? downloadProgress
        }
        guard let ksPlayer else { return }
        let seconds = ksPlayer.currentPlaybackTime
        if seconds.isFinite && seconds >= 0 { currentTime = seconds }
        let total = ksPlayer.duration
        if total.isFinite && total > 0 { duration = total }
        checkAutoSkip()
    }

    private func checkAutoSkip() {
        guard duration > 0, isPlaying else { return }
        // 片头：每集开始时跳一次；断点续播（resume 较大）时不跳
        if allowIntroSkip, !didSkipIntro, skipIntroEnd > 1 {
            if currentTime < skipIntroEnd {
                didSkipIntro = true
                seek(to: skipIntroEnd)
                showSkipToast("已跳过片头")
                return
            } else {
                didSkipIntro = true
            }
        }
        // 片尾：到片尾开始点自动下一集（没下一集则播完）
        if !didSkipOutro, skipOutroSeconds > 0,
           duration > skipOutroSeconds + 60,
           currentTime >= duration - skipOutroSeconds,
           currentTime < duration - 1 {
            didSkipOutro = true
            showSkipToast("已跳过片尾")
            nextEpisode(auto: true)
        }
    }

    private func load(index: Int, resume: Double) {
        guard request.source.episodes.indices.contains(index) else { return }
        loadToken += 1
        let token = loadToken
        isPlaying = false
        isLoading = true
        errorText = nil
        currentTime = 0
        duration = 0
        didSkipIntro = false
        didSkipOutro = false
        danmakuItems = []
        if danmakuOn { loadDanmaku() }
        allowIntroSkip = resume <= 1.5
        ksPlayer?.pause()
        ksPlayer?.shutdown()
        ksPlayer = nil
        containerView.subviews.forEach { $0.removeFromSuperview() }

        let episode = request.source.episodes[index]
        let vid = request.animeId
        let play = request.source.play
        let quality = request.source.quality

        Task {
            do {
                let urlString = try await AnimeAPI.resolvePlayURL(vid: vid, play: play, episode: episode, quality: quality)
                guard let url = URL(string: urlString) else {
                    throw AnimeError.message("播放地址无效")
                }
                await MainActor.run {
                    guard token == self.loadToken else { return }
                    self.currentPlayURL = urlString
                    let options = KSOptions()
                    options.userAgent = AnimeAPI.ua
                    options.referer = "https://www.cinemo.fun/"
                    options.appendHeader(["User-Agent": AnimeAPI.ua,
                                          "Referer": "https://www.cinemo.fun/"])
                    // 硬解优先：4K H265 纯软解卡顿明显；VideoToolbox 建会话失败时 KSPlayer 自动回退 FFmpeg 软解
                    options.hardwareDecode = true
                    options.asynchronousDecompression = true
                    options.preferredForwardBufferDuration = 5
                    options.maxBufferDuration = 60
                    // 跳片头直接从片头结束位置起播（startPlayTime 在解码前定位），
                    // 不再先播片头再 seek——seek 会清空画面等关键帧，出现一段黑屏
                    let startAt: Double
                    if resume > 1.5 {
                        startAt = resume
                    } else if self.skipIntroEnd > 1 {
                        startAt = self.skipIntroEnd
                        self.didSkipIntro = true
                        self.showSkipToast("已跳过片头")
                    } else {
                        startAt = 0
                    }
                    options.startPlayTime = startAt
                    // 非精确 seek：落到附近关键帧即可，出画更快（默认已是 false，写明防版本变更）
                    options.isAccurateSeek = false
                    options.startPlayRate = Float(self.speed)
                    let ks = KSMEPlayer(url: url, options: options)
                    ks.delegate = self.ksDelegate
                    ks.contentMode = self.aspectMode.contentMode
                    self.ksPlayer = ks
                    if let videoView = ks.view {
                        videoView.translatesAutoresizingMaskIntoConstraints = false
                        self.containerView.addSubview(videoView)
                        NSLayoutConstraint.activate([
                            videoView.topAnchor.constraint(equalTo: self.containerView.topAnchor),
                            videoView.bottomAnchor.constraint(equalTo: self.containerView.bottomAnchor),
                            videoView.leadingAnchor.constraint(equalTo: self.containerView.leadingAnchor),
                            videoView.trailingAnchor.constraint(equalTo: self.containerView.trailingAnchor),
                        ])
                    }
                    ks.prepareToPlay()
                    ks.playbackRate = Float(self.speed)
                    ks.play()
                    self.isPlaying = true
                    if startAt > 0 { self.currentTime = startAt }
                }
            } catch {
                await MainActor.run {
                    guard token == self.loadToken else { return }
                    self.isLoading = false
                    self.errorText = "播放地址解析失败，请检查网络后点重试，或换一条线路再试。"
                }
            }
        }
    }

    private func hideTick() {
        guard isPlaying, controlsVisible else { return }
        if Date().timeIntervalSince(lastInteraction) > 3.5 {
            withAnimation(.easeInOut(duration: 0.2)) { controlsVisible = false }
        }
    }
}

// MARK: - 弹幕与下载

struct DanmakuItem: Identifiable {
    let id = UUID()
    let time: Double
    let mode: Int      // 1 滚动 4 底部 5 顶部
    let color: Int
    let text: String
}

extension AnimePlayerViewModel {
    private var danmakuBase: String {
        var base = UserDefaults.standard.string(forKey: "danmaku.apiBase") ?? ""
        base = base.trimmingCharacters(in: .whitespacesAndNewlines)
        while base.hasSuffix("/") { base.removeLast() }
        if base.hasSuffix("/api/v2") { base = String(base.dropLast(7)) }
        return base
    }

    func toggleDanmaku() {
        danmakuOn.toggle()
        if danmakuOn {
            if danmakuBase.isEmpty {
                showSkipToast("先到设置页填弹幕 API 地址")
                danmakuOn = false
                return
            }
            loadDanmaku()
        }
    }

    private func danmakuGET(_ path: String) async throws -> [String: Any] {
        guard let url = URL(string: danmakuBase + path) else {
            throw NSError(domain: "danmaku", code: 0,
                          userInfo: [NSLocalizedDescriptionKey: "弹幕地址无效"])
        }
        var req = URLRequest(url: url)
        req.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            throw NSError(domain: "danmaku", code: code,
                          userInfo: [NSLocalizedDescriptionKey: "弹幕服务返回 \(code)"])
        }
        return (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    func loadDanmaku() {
        let name = request.animeName
        let epNumber = Self.episodeNumber(from: episodeTitle) ?? (currentIndex + 1)
        showSkipToast("正在匹配弹幕…")
        Task {
            do {
                // Cloudflare 版 danmu_api 无状态：search 后再查 bangumi 会 404（内存缓存跨实例丢失），
                // comment/:id 也常返回空。改用 search/episodes 一次拿到各平台播放链接，
                // 腾讯链接直连腾讯弹幕接口，其余链接走 comment?url=，逐个候选试到有弹幕为止。
                let kw = name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? name
                let search = try await danmakuGET("/api/v2/search/episodes?anime=\(kw)&episode=\(epNumber)")
                let animes = search["animes"] as? [[String: Any]] ?? []
                var candidates: [(title: String, url: String)] = []
                for anime in animes {
                    let title = anime["animeTitle"] as? String ?? ""
                    guard title.contains(name) else { continue }
                    for ep in anime["episodes"] as? [[String: Any]] ?? [] {
                        if let url = ep["url"] as? String, !url.isEmpty {
                            candidates.append((title, url))
                        }
                    }
                }
                guard !candidates.isEmpty else {
                    await MainActor.run { self.showSkipToast("没匹配到本集弹幕（弹幕源还没收录这一集）") }
                    return
                }
                // 腾讯直连最可靠优先，其次优酷/爱奇艺/芒果（海外可取），B站最后
                func rank(_ url: String) -> Int {
                    if url.contains("v.qq.com") { return 0 }
                    if url.contains("youku.com") || url.contains("iqiyi.com") || url.contains("mgtv.com") { return 1 }
                    if url.contains("bilibili.com") { return 3 }
                    return 2
                }
                candidates.sort { rank($0.url) < rank($1.url) }
                var seen = Set<String>()
                for cand in candidates {
                    guard seen.insert(cand.url).inserted else { continue }
                    let items = (try? await fetchDanmakuItems(from: cand.url)) ?? []
                    if !items.isEmpty {
                        let sorted = items.sorted { $0.time < $1.time }
                        await MainActor.run {
                            self.danmakuItems = sorted
                            self.showSkipToast("弹幕已加载 \(sorted.count) 条")
                        }
                        return
                    }
                }
                await MainActor.run { self.showSkipToast("本集暂无弹幕（各平台源都没取到）") }
            } catch {
                await MainActor.run { self.showSkipToast("弹幕加载失败：\(error.localizedDescription)") }
            }
        }
    }

    private func fetchDanmakuItems(from playURL: String) async throws -> [DanmakuItem] {
        if playURL.contains("v.qq.com"), let vid = Self.tencentVid(from: playURL) {
            return try await fetchTencentDanmaku(vid: vid)
        }
        let enc = playURL.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? playURL
        let comment = try await danmakuGET("/api/v2/comment?url=\(enc)&format=json")
        let comments = comment["comments"] as? [[String: Any]] ?? []
        var items: [DanmakuItem] = []
        for c in comments {
            guard let p = c["p"] as? String, let m = c["m"] as? String, !m.isEmpty else { continue }
            let parts = p.split(separator: ",")
            guard parts.count >= 3, let t = Double(parts[0]) else { continue }
            items.append(DanmakuItem(time: t, mode: Int(parts[1]) ?? 1,
                                     color: Int(parts[2]) ?? 16777215, text: m))
        }
        return items
    }

    private static func tencentVid(from url: String) -> String? {
        // https://v.qq.com/x/cover/{cid}/{vid}.html
        guard let last = url.split(separator: "/").last else { return nil }
        let vid = last.split(separator: ".").first.map(String.init) ?? ""
        return vid.isEmpty ? nil : vid
    }

    private func fetchTencentDanmaku(vid: String) async throws -> [DanmakuItem] {
        func getJSON(_ urlStr: String) async throws -> [String: Any] {
            guard let url = URL(string: urlStr) else { return [:] }
            var req = URLRequest(url: url)
            req.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
            req.setValue("https://v.qq.com/", forHTTPHeaderField: "Referer")
            let (data, _) = try await URLSession.shared.data(for: req)
            return (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        }
        let base = try await getJSON("https://dm.video.qq.com/barrage/base/\(vid)")
        let index = base["segment_index"] as? [String: Any] ?? [:]
        let starts = index.keys.compactMap { Int($0) }.sorted()
        guard !starts.isEmpty else { return [] }
        // 分片每 30 秒一段，并发拉取（最多同时 8 段）
        var items: [DanmakuItem] = []
        var cursor = 0
        while cursor < starts.count {
            let batch = Array(starts[cursor..<min(cursor + 8, starts.count)])
            cursor += batch.count
            let batchItems = await withTaskGroup(of: [DanmakuItem].self) { group in
                for start in batch {
                    group.addTask {
                        let seg = (try? await getJSON(
                            "https://dm.video.qq.com/barrage/segment/\(vid)/t/v1/\(start)/\(start + 30000)")) ?? [:]
                        var out: [DanmakuItem] = []
                        for b in seg["barrage_list"] as? [[String: Any]] ?? [] {
                            guard let content = b["content"] as? String, !content.isEmpty,
                                  let offset = Double(b["time_offset"] as? String ?? "") else { continue }
                            var color = 16777215
                            var mode = 1
                            if let styleStr = b["content_style"] as? String,
                               let styleData = styleStr.data(using: .utf8),
                               let style = try? JSONSerialization.jsonObject(with: styleData) as? [String: Any] {
                                if let hex = style["color"] as? String, let v = Int(hex, radix: 16) { color = v }
                                if let pos = Self.intValue(style["position"]) {
                                    mode = pos == 2 ? 4 : (pos == 3 ? 5 : 1)
                                }
                            }
                            out.append(DanmakuItem(time: offset / 1000, mode: mode, color: color, text: content))
                        }
                        return out
                    }
                }
                var all: [DanmakuItem] = []
                for await part in group { all.append(contentsOf: part) }
                return all
            }
            items.append(contentsOf: batchItems)
        }
        return items
    }

    private static func episodeNumber(from title: String) -> Int? {
        // 匹配「第12集」「第 12 话」「EP12」等
        let patterns = ["第\\s*(\\d+)\\s*[集话話期]", "[Ee][Pp]\\s*(\\d+)", "^(\\d+)$"]
        for pat in patterns {
            if let re = try? NSRegularExpression(pattern: pat),
               let m = re.firstMatch(in: title, range: NSRange(title.startIndex..., in: title)),
               m.numberOfRanges > 1,
               let r = Range(m.range(at: 1), in: title) {
                return Int(title[r])
            }
        }
        return nil
    }

    private static func intValue(_ v: Any?) -> Int? {
        if let i = v as? Int { return i }
        if let n = v as? NSNumber { return n.intValue }
        if let str = v as? String { return Int(str) }
        return nil
    }

    // MARK: 下载

    func copyDownloadLink() {
        guard !currentPlayURL.isEmpty else { showSkipToast("播放地址还没解析出来"); return }
        UIPasteboard.general.string = currentPlayURL
        showSkipToast("下载链接已复制（链接有时效，尽快下载）")
    }

    func downloadCurrentEpisode() {
        guard downloadProgress == nil else { showSkipToast("正在下载中…"); return }
        guard !currentPlayURL.isEmpty, let url = URL(string: currentPlayURL) else {
            showSkipToast("播放地址还没解析出来"); return
        }
        let fileName = AnimeDownloadManager.fileName(anime: request.animeName, episode: episodeTitle)
        downloadProgress = 0
        showSkipToast("开始下载本集…")
        Task {
            do {
                let fileURL = try await AnimeDownloadManager.shared.start(url: url, fileName: fileName, animeName: self.request.animeName, episodeName: self.episodeTitle)
                await MainActor.run {
                    self.downloadProgress = nil
                    self.showSkipToast("下载完成")
                    Self.shareFile(fileURL)
                }
            } catch {
                await MainActor.run {
                    self.downloadProgress = nil
                    self.showSkipToast("下载失败：\(error.localizedDescription)")
                }
            }
        }
    }

    private static func shareFile(_ url: URL) {
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene,
              var top = scene.windows.first(where: { $0.isKeyWindow })?.rootViewController else { return }
        while let presented = top.presentedViewController { top = presented }
        let vc = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        vc.popoverPresentationController?.sourceView = top.view
        top.present(vc, animated: true)
    }

    /// 下载专用会话：默认 shared 会话单主机连接数少、无超时配置，
    /// 一个慢分片能挂 60 秒拖死整集。这里放宽连接数、设无数据超时，
    /// 慢分片早失败早重试；waitsForConnectivity 让短暂断网自动等恢复。
    private static let downloadSession: URLSession = {
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 20      // 20 秒无数据判定卡死
        config.timeoutIntervalForResource = 180
        config.httpMaximumConnectionsPerHost = 16
        config.waitsForConnectivity = true
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.urlCache = nil
        return URLSession(configuration: config)
    }()

    private static func fetchData(_ url: URL) async throws -> Data {
        var req = URLRequest(url: url)
        req.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.cinemo.fun/", forHTTPHeaderField: "Referer")
        let (data, resp) = try await downloadSession.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            throw NSError(domain: "download", code: code,
                          userInfo: [NSLocalizedDescriptionKey: "服务器返回 \(code)"])
        }
        return data
    }

    /// 4xx（除 408/429）重试也没用（链接过期/无权限），直接抛；
    /// 其余失败指数退避+抖动重试，避免源站抖动就整集失败。
    private static func isRetryable(_ error: Error) -> Bool {
        let ns = error as NSError
        if ns.domain == "download", (400..<500).contains(ns.code),
           ns.code != 408, ns.code != 429 { return false }
        return true
    }

    private static func fetchDataRetry(_ url: URL, attempts: Int = 4) async throws -> Data {
        var lastError: Error?
        for attempt in 0..<attempts {
            if Task.isCancelled { throw CancellationError() }
            do { return try await fetchData(url) }
            catch {
                if Task.isCancelled { throw CancellationError() }
                lastError = error
                guard isRetryable(error), attempt < attempts - 1 else { throw error }
                let base = pow(2.0, Double(attempt)) * 0.5   // 0.5/1/2/4 秒
                let jitter = Double.random(in: 0...0.3)
                try? await Task.sleep(nanoseconds: UInt64((base + jitter) * 1_000_000_000))
            }
        }
        throw lastError ?? NSError(domain: "download", code: 0,
                                   userInfo: [NSLocalizedDescriptionKey: "下载失败"])
    }

    /// 线路测速排序：并发探前 4 条候选（m3u8 拉播放列表、直链拉首 64KB），
    /// 成功的按耗时升序，失败的按原序垫底；其余候选保持原序排在后面。
    static func probeOrder(_ candidates: [String]) async -> [String] {
        let head = Array(candidates.prefix(4))
        let tail = Array(candidates.dropFirst(4))
        let results: [(String, TimeInterval?)] = await withTaskGroup(of: (String, TimeInterval?).self) { group in
            for c in head {
                group.addTask { (c, await probe(urlString: c)) }
            }
            var out: [(String, TimeInterval?)] = []
            for await r in group { out.append(r) }
            return out
        }
        let byURL = Dictionary(uniqueKeysWithValues: results)
        let ok = head.filter { byURL[$0] != nil && byURL[$0]! != nil }
            .sorted { (byURL[$0]!!) < (byURL[$1]!!) }
        let failed = head.filter { !(byURL[$0] != nil && byURL[$0]! != nil) }
        return ok + failed + tail
    }

    private static func probe(urlString: String) async -> TimeInterval? {
        guard let url = URL(string: urlString) else { return nil }
        var req = URLRequest(url: url)
        req.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.cinemo.fun/", forHTTPHeaderField: "Referer")
        if !urlString.lowercased().contains(".m3u8") {
            req.setValue("bytes=0-65535", forHTTPHeaderField: "Range")
        }
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 5
        config.timeoutIntervalForResource = 6
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        let start = Date()
        do {
            let (_, resp) = try await session.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard (200..<300).contains(code) else { return nil }
            return Date().timeIntervalSince(start)
        } catch {
            return nil
        }
    }

    /// 下载一集：mp4 直下（Range 断点续传）；m3u8 分片下载合并（含 AES-128 解密），
    /// 按已保序写入的分片断点续传。中断/取消保留 .part 与续传状态，下次同集自动接着下。
    static func downloadVideo(url: URL, fileName: String, segmentConcurrency: Int = 12,
                                      progress: @escaping (Double, Int64) -> Void) async throws -> URL {
        let dir = AnimeDownloadManager.downloadsDir
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)

        if !url.absoluteString.lowercased().contains(".m3u8") {
            let out = dir.appendingPathComponent(fileName + ".mp4")
            let part = out.appendingPathExtension("part")
            // 断点校验：源地址对不上就作废重下
            var offset: Int64 = 0
            if let state = AnimeDownloadManager.loadResumeState(fileName: fileName),
               state.sourceURL == url.absoluteString,
               let size = (try? FileManager.default.attributesOfItem(atPath: part.path))?[.size] as? Int64,
               size > 0, size == state.bytes {
                offset = size
            } else {
                AnimeDownloadManager.clearResume(fileName: fileName)
            }
            var state = DownloadResumeState(sourceURL: url.absoluteString,
                                            partFileName: part.lastPathComponent,
                                            bytes: offset)
            AnimeDownloadManager.saveResumeState(state, fileName: fileName)
            var lastSave = Date.distantPast
            var lastWritten = offset
            do {
                try await downloadFileTask(url: url, to: part, resumeOffset: offset) { p, written in
                    lastWritten = written
                    // 断点落盘节流：每数据块都写 JSON 太频繁，2 秒一次足够
                    if Date().timeIntervalSince(lastSave) >= 2 {
                        lastSave = Date()
                        state.bytes = written
                        AnimeDownloadManager.saveResumeState(state, fileName: fileName)
                    }
                    progress(p, written)
                }
            } catch {
                // 失败/取消时补落一次最新断点，下次续传
                state.bytes = lastWritten
                AnimeDownloadManager.saveResumeState(state, fileName: fileName)
                throw error
            }
            try? FileManager.default.removeItem(at: out)
            try FileManager.default.moveItem(at: part, to: out)
            AnimeDownloadManager.clearResume(fileName: fileName)
            progress(1, lastWritten)
            return out
        }

        var playlistURL = url
        var text = String(data: try await fetchDataRetry(playlistURL), encoding: .utf8) ?? ""
        // 主列表：选码率最高的子列表
        if text.contains("#EXT-X-STREAM-INF") {
            var best: (bandwidth: Int, uri: String)?
            var pendingBandwidth = 0
            for line in text.split(separator: "\n") {
                let l = line.trimmingCharacters(in: .whitespacesAndNewlines)
                if l.hasPrefix("#EXT-X-STREAM-INF") {
                    if let r = l.range(of: "BANDWIDTH=") {
                        pendingBandwidth = Int(l[r.upperBound...].prefix(while: { $0.isNumber })) ?? 0
                    }
                } else if !l.isEmpty, !l.hasPrefix("#") {
                    if best == nil || pendingBandwidth > best!.bandwidth {
                        best = (pendingBandwidth, l)
                    }
                    pendingBandwidth = 0
                }
            }
            guard let uri = best?.uri, let sub = URL(string: uri, relativeTo: playlistURL)?.absoluteURL else {
                throw NSError(domain: "download", code: 0,
                              userInfo: [NSLocalizedDescriptionKey: "播放列表解析失败"])
            }
            playlistURL = sub
            text = String(data: try await fetchDataRetry(playlistURL), encoding: .utf8) ?? ""
        }

        struct Segment { let url: URL; let keyURL: URL?; let iv: Data?; let sequence: Int }
        var segments: [Segment] = []
        var initURL: URL?
        var mediaSequence = 0
        var keyURL: URL?
        var keyIV: Data?
        for line in text.split(separator: "\n") {
            let l = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if l.hasPrefix("#EXT-X-MEDIA-SEQUENCE:") {
                mediaSequence = Int(l.dropFirst("#EXT-X-MEDIA-SEQUENCE:".count)) ?? 0
            } else if l.hasPrefix("#EXT-X-MAP:") {
                if let r = l.range(of: "URI=\""),
                   let end = l[r.upperBound...].firstIndex(of: "\"") {
                    initURL = URL(string: String(l[r.upperBound..<end]), relativeTo: playlistURL)?.absoluteURL
                }
            } else if l.hasPrefix("#EXT-X-KEY") {
                if l.contains("METHOD=NONE") {
                    keyURL = nil; keyIV = nil
                } else if l.contains("METHOD=AES-128") {
                    keyIV = nil
                    if let r = l.range(of: "URI=\""),
                       let end = l[r.upperBound...].firstIndex(of: "\"") {
                        keyURL = URL(string: String(l[r.upperBound..<end]), relativeTo: playlistURL)?.absoluteURL
                    }
                    if let r = l.range(of: "IV=0x") {
                        keyIV = Data(hexString: String(l[r.upperBound...].prefix(32)))
                    }
                }
            } else if !l.isEmpty, !l.hasPrefix("#") {
                if let seg = URL(string: l, relativeTo: playlistURL)?.absoluteURL {
                    segments.append(Segment(url: seg, keyURL: keyURL, iv: keyIV,
                                            sequence: mediaSequence + segments.count))
                }
            }
        }
        guard !segments.isEmpty else {
            throw NSError(domain: "download", code: 0,
                          userInfo: [NSLocalizedDescriptionKey: "没有找到视频分片"])
        }
        var keyCache: [URL: Data] = [:]
        for seg in segments {
            if let k = seg.keyURL, keyCache[k] == nil {
                keyCache[k] = try await fetchDataRetry(k)
            }
        }

        let isFMP4 = initURL != nil
        let out = dir.appendingPathComponent(fileName + (isFMP4 ? ".mp4" : ".ts"))
        // 先写 .part 临时文件，全部成功才改名为最终文件；中断保留 .part 供断点续传
        let part = out.appendingPathExtension("part")
        let fingerprint = Self.fingerprint(segments.map { $0.url.absoluteString })
        // 断点校验：源地址/分片列表/已写字节都对上才续，否则作废重下
        var resumeFrom = 0
        var resumeBytes: Int64 = 0
        if let state = AnimeDownloadManager.loadResumeState(fileName: fileName),
           state.sourceURL == url.absoluteString,
           state.partFileName == part.lastPathComponent,
           state.segmentCount == segments.count,
           state.fingerprint == fingerprint,
           state.completedSegments > 0, state.completedSegments < segments.count,
           let size = (try? FileManager.default.attributesOfItem(atPath: part.path))?[.size] as? Int64,
           size == state.bytes, size > 0 {
            resumeFrom = state.completedSegments
            resumeBytes = size
        } else {
            AnimeDownloadManager.clearResume(fileName: fileName)
            try? FileManager.default.removeItem(at: part)
            FileManager.default.createFile(atPath: part.path, contents: nil)
        }
        // 上次全部下完但没来得及改名（杀 App）：直接完成，不重下
        if let state = AnimeDownloadManager.loadResumeState(fileName: fileName),
           state.sourceURL == url.absoluteString,
           state.partFileName == part.lastPathComponent,
           state.segmentCount == segments.count,
           state.fingerprint == fingerprint,
           state.completedSegments >= segments.count,
           let size = (try? FileManager.default.attributesOfItem(atPath: part.path))?[.size] as? Int64,
           size == state.bytes, size > 0 {
            try? FileManager.default.removeItem(at: out)
            try FileManager.default.moveItem(at: part, to: out)
            AnimeDownloadManager.clearResume(fileName: fileName)
            progress(1, size)
            return out
        }
        var state = DownloadResumeState(sourceURL: url.absoluteString,
                                        partFileName: part.lastPathComponent,
                                        segmentCount: segments.count,
                                        completedSegments: resumeFrom,
                                        bytes: resumeBytes,
                                        fingerprint: fingerprint)
        AnimeDownloadManager.saveResumeState(state, fileName: fileName)
        if resumeFrom > 0 { progress(Double(resumeFrom) / Double(segments.count), resumeBytes) }

        let handle: FileHandle
        do {
            handle = try FileHandle(forWritingTo: part)
            if resumeBytes > 0 { try handle.seekToEnd() }
        } catch {
            throw error
        }
        let stateLock = NSLock()
        do {
            var initialBytes = resumeBytes
            if resumeFrom == 0, let initURL {
                let initData = try await fetchDataRetry(initURL)
                try handle.write(contentsOf: initData)
                initialBytes = Int64(initData.count)
                stateLock.lock()
                state.bytes = initialBytes
                AnimeDownloadManager.saveResumeState(state, fileName: fileName)
                stateLock.unlock()
            }
            // 并发下载分片，按顺序写入合并；解密在各分片内完成。
            // 续传时从 resumeFrom 开始派发，已写分片不再重下。
            let total = segments.count
            let writer = OrderedSegmentWriter(handle: handle, startIndex: resumeFrom,
                                              initialBytes: initialBytes)
            var doneCount = resumeFrom
            var downloadedBytes = initialBytes
            var lastSaveTime = Date()
            var lastSavedCount = resumeFrom
            let countLock = NSLock()
            let window = max(8, segmentConcurrency * 2)
            try await withThrowingTaskGroup(of: Void.self) { group in
                var next = resumeFrom
                func enqueue() {
                    // 预取窗口上限：已派发未写入（含在途）达 window 个分片就暂停派发，
                    // 等慢分片到达、保序写入推进后再补，避免 pending 无上限涨内存。
                    // 已派发的分片里必含 nextWrite 那个，写入总能推进，不会死锁。
                    guard next < total, next - writer.writtenCount < window else { return }
                    let i = next; next += 1
                    let seg = segments[i]
                    group.addTask {
                        // 单分片最多试 6 次：坏分片（空数据/错误页/解密失败）单独重下，
                        // 不再一片失败整集作废；退避 0.5→8 秒带抖动
                        var segData: Data?
                        var lastError: Error?
                        for attempt in 0..<6 {
                            if Task.isCancelled { throw CancellationError() }
                            do {
                                var data = try await fetchData(seg.url)
                                guard !data.isEmpty else {
                                    throw NSError(domain: "download", code: -2,
                                                  userInfo: [NSLocalizedDescriptionKey: "分片为空"])
                                }
                                if let k = seg.keyURL, let keyData = keyCache[k] {
                                    // 播放列表没写 IV 时，按 HLS 规范用分片序号作 IV（大端 16 字节）
                                    let iv: Data
                                    if let explicit = seg.iv, explicit.count == 16 {
                                        iv = explicit
                                    } else {
                                        var bytes = [UInt8](repeating: 0, count: 16)
                                        var seq = UInt64(seg.sequence)
                                        for idx in stride(from: 15, through: 8, by: -1) {
                                            bytes[idx] = UInt8(seq & 0xff)
                                            seq >>= 8
                                        }
                                        iv = Data(bytes)
                                    }
                                    guard let decrypted = aesDecrypt(data, key: keyData, iv: iv) else {
                                        throw NSError(domain: "download", code: -3,
                                                      userInfo: [NSLocalizedDescriptionKey: "分片解密失败"])
                                    }
                                    data = decrypted
                                } else if seg.url.path.lowercased().hasSuffix(".ts"),
                                          data.first != 0x47 {
                                    // TS 分片首字节应为同步字节 0x47，不是多半是错误页冒充
                                    throw NSError(domain: "download", code: -4,
                                                  userInfo: [NSLocalizedDescriptionKey: "分片数据异常"])
                                }
                                segData = data
                                break
                            } catch {
                                if Task.isCancelled { throw CancellationError() }
                                lastError = error
                                guard isRetryable(error), attempt < 5 else { break }
                                let base = pow(2.0, Double(attempt)) * 0.5
                                let jitter = Double.random(in: 0...0.3)
                                try? await Task.sleep(nanoseconds: UInt64((base + jitter) * 1_000_000_000))
                            }
                        }
                        guard let finalData = segData else {
                            throw lastError ?? NSError(domain: "download", code: 0,
                                                       userInfo: [NSLocalizedDescriptionKey: "分片下载失败"])
                        }
                        let written = try writer.add(index: i, data: finalData)
                        // 断点落盘节流：每 10 片或 2 秒一次（失败时在 catch 补落）
                        stateLock.lock()
                        if written.count > state.completedSegments {
                            state.completedSegments = written.count
                            state.bytes = written.bytes
                            if written.count - lastSavedCount >= 10
                                || Date().timeIntervalSince(lastSaveTime) >= 2 {
                                lastSavedCount = written.count
                                lastSaveTime = Date()
                                AnimeDownloadManager.saveResumeState(state, fileName: fileName)
                            }
                        }
                        stateLock.unlock()
                        countLock.lock()
                        doneCount += 1; downloadedBytes += Int64(finalData.count)
                        let done = doneCount; let bytes = downloadedBytes
                        countLock.unlock()
                        progress(Double(done) / Double(total), bytes)
                    }
                }
                for _ in 0..<min(segmentConcurrency, total - resumeFrom) { enqueue() }
                while try await group.next() != nil { enqueue() }
            }
            try? handle.close()
            try? FileManager.default.removeItem(at: out)
            try FileManager.default.moveItem(at: part, to: out)
            AnimeDownloadManager.clearResume(fileName: fileName)
        } catch {
            // 中断/取消/失败：补落最新断点，保留 .part 下次同集续传
            stateLock.lock()
            AnimeDownloadManager.saveResumeState(state, fileName: fileName)
            stateLock.unlock()
            try? handle.close()
            throw error
        }
        return out
    }

    /// 分片列表指纹（FNV-1a，够区分播放列表是否变了）
    private static func fingerprint(_ parts: [String]) -> String {
        var hash: UInt64 = 0xcbf29ce484222325
        for part in parts {
            for byte in part.utf8 {
                hash ^= UInt64(byte)
                hash &*= 0x100000001b3
            }
            hash ^= 0x2f
            hash &*= 0x100000001b3
        }
        return String(hash, radix: 16)
    }

    /// 直链文件下载（Range 续传：已有 offset 字节就从 offset 接着下；
    /// 服务器不支持 Range 返回 200 时自动截断重下）。progress 回调 (比例, 已写总字节)。
    private static func downloadFileTask(url: URL, to out: URL, resumeOffset: Int64,
                                         progress: @escaping (Double, Int64) -> Void) async throws {
        // 直链断线自动重试：每次从 .part 现有大小 Range 续传，最多 4 次
        var offset = resumeOffset
        var lastError: Error?
        for attempt in 0..<4 {
            if Task.isCancelled { throw CancellationError() }
            do {
                try await downloadFileOnce(url: url, to: out, resumeOffset: offset, progress: progress)
                return
            } catch {
                if Task.isCancelled { throw CancellationError() }
                lastError = error
                guard isRetryable(error), attempt < 3 else { throw error }
                if let size = (try? FileManager.default.attributesOfItem(atPath: out.path))?[.size] as? Int64 {
                    offset = size
                }
                let base = pow(2.0, Double(attempt)) * 1.0
                try? await Task.sleep(nanoseconds: UInt64((base + Double.random(in: 0...0.3)) * 1_000_000_000))
            }
        }
        throw lastError ?? NSError(domain: "download", code: 0,
                                   userInfo: [NSLocalizedDescriptionKey: "下载失败"])
    }

    private static func downloadFileOnce(url: URL, to out: URL, resumeOffset: Int64,
                                         progress: @escaping (Double, Int64) -> Void) async throws {
        var req = URLRequest(url: url)
        req.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
        req.setValue("https://www.cinemo.fun/", forHTTPHeaderField: "Referer")
        if resumeOffset > 0 {
            req.setValue("bytes=\(resumeOffset)-", forHTTPHeaderField: "Range")
        }
        let delegate = RangeDownloadDelegate(fileURL: out, resumeOffset: resumeOffset, progress: progress)
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 30
        config.waitsForConnectivity = true
        let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        let task = session.dataTask(with: req)
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
                delegate.continuation = cont
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    private static func aesDecrypt(_ data: Data, key: Data, iv: Data) -> Data? {
        let capacity = data.count + kCCBlockSizeAES128
        var out = Data(count: capacity)
        var outLen = 0
        let status = data.withUnsafeBytes { dataPtr in
            out.withUnsafeMutableBytes { outPtr in
                key.withUnsafeBytes { keyPtr in
                    iv.withUnsafeBytes { ivPtr in
                        CCCrypt(CCOperation(kCCDecrypt), CCAlgorithm(kCCAlgorithmAES),
                                CCOptions(kCCOptionPKCS7Padding),
                                keyPtr.baseAddress, key.count,
                                ivPtr.baseAddress,
                                dataPtr.baseAddress, data.count,
                                outPtr.baseAddress, capacity, &outLen)
                    }
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        out.count = outLen
        return out
    }
}


/// 并发分片保序写入：只写已连续到达的分片，其余先缓存。
/// startIndex/initialBytes 为断点续传起点（已写分片数/字节数）。
final class OrderedSegmentWriter {
    private let handle: FileHandle
    private var pending: [Int: Data] = [:]
    private var nextWrite: Int
    private var bytesWritten: Int64
    private let lock = NSLock()
    init(handle: FileHandle, startIndex: Int = 0, initialBytes: Int64 = 0) {
        self.handle = handle
        self.nextWrite = startIndex
        self.bytesWritten = initialBytes
    }
    /// 已保序写入的分片数（供预取窗口判断，线程安全）
    var writtenCount: Int {
        lock.lock(); defer { lock.unlock() }
        return nextWrite
    }
    /// 写入后返回 (已写分片数, 已写字节数)，供落盘断点
    @discardableResult
    func add(index: Int, data: Data) throws -> (count: Int, bytes: Int64) {
        lock.lock(); defer { lock.unlock() }
        pending[index] = data
        while let d = pending.removeValue(forKey: nextWrite) {
            try handle.write(contentsOf: d)
            bytesWritten += Int64(d.count)
            nextWrite += 1
        }
        return (nextWrite, bytesWritten)
    }
}

/// 直链 Range 续传下载：数据边到边追加写 .part，取消/失败已写部分保留。
final class RangeDownloadDelegate: NSObject, URLSessionDataDelegate {
    var continuation: CheckedContinuation<Void, Error>?
    private let fileURL: URL
    private let resumeOffset: Int64
    private let progress: (Double, Int64) -> Void
    private var handle: FileHandle?
    private var written: Int64
    private var total: Int64 = 0
    private var finished = false

    init(fileURL: URL, resumeOffset: Int64, progress: @escaping (Double, Int64) -> Void) {
        self.fileURL = fileURL
        self.resumeOffset = resumeOffset
        self.written = resumeOffset
        self.progress = progress
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask,
                    didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        if code == 416, resumeOffset > 0 {
            // 请求范围超出文件大小：本地已是完整文件，直接当下载完成
            finish(nil)
            completionHandler(.cancel)
            return
        }
        guard (200..<300).contains(code) else {
            finish(NSError(domain: "download", code: code,
                           userInfo: [NSLocalizedDescriptionKey: "服务器返回 \(code)"]))
            completionHandler(.cancel)
            return
        }
        if resumeOffset > 0, code == 206 {
            // 续传成功：追加写；总大小 = 已有 + 本次 Content-Length
            total = resumeOffset + max(0, response.expectedContentLength)
            handle = try? FileHandle(forWritingTo: fileURL)
            try? handle?.seekToEnd()
        } else {
            // 全新下载，或服务器忽略 Range 返回 200：截断重写
            written = 0
            total = max(0, response.expectedContentLength)
            FileManager.default.createFile(atPath: fileURL.path, contents: nil)
            handle = try? FileHandle(forWritingTo: fileURL)
        }
        if handle == nil {
            finish(NSError(domain: "download", code: 0,
                           userInfo: [NSLocalizedDescriptionKey: "无法写入下载文件"]))
            completionHandler(.cancel)
            return
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        do {
            try handle?.write(contentsOf: data)
        } catch {
            dataTask.cancel()
            finish(error)
            return
        }
        written += Int64(data.count)
        progress(total > 0 ? Double(written) / Double(total) : 0, written)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        // 取消时 task.cancel() 走到这里，把错误抛回队列；已写字节留在 .part 供续传
        if let error {
            finish(error)
        } else {
            progress(1, written)
            finish(nil)
        }
    }

    private func finish(_ error: Error?) {
        guard !finished else { return }
        finished = true
        try? handle?.close()
        handle = nil
        if let error {
            continuation?.resume(throwing: error)
        } else {
            continuation?.resume()
        }
        continuation = nil
    }
}

extension Data {
    init?(hexString: String) {
        var hex = hexString
        if hex.count % 2 != 0 { hex = "0" + hex }
        var data = Data()
        var idx = hex.startIndex
        while idx < hex.endIndex {
            let next = hex.index(idx, offsetBy: 2)
            guard let byte = UInt8(hex[idx..<next], radix: 16) else { return nil }
            data.append(byte)
            idx = next
        }
        self = data
    }
}

// MARK: - 弹幕层

struct DanmakuOverlay: View {
    let items: [DanmakuItem]
    let currentTime: Double

    // 固定 3 条轨道。弹幕加载后一次性排程：每条进入时定好轨道和出发时刻，
    // 之后不再重算，避免旧实现按活跃序号取模分配轨道导致的上下跳。
    // 全部匀速移动（同速不会追尾），同轨道前一条尾巴没离开入口足够距离时
    // 后一条延后出发（最多延 2 秒），再挤就丢弃，保证不压盖。
    // 顶部/底部弹幕也统一进这 3 条滚动轨道，不再单独压在画面上。
    private struct Scheduled: Identifiable {
        let item: DanmakuItem
        let lane: Int
        let start: Double
        let textWidth: CGFloat
        var id: UUID { item.id }
    }

    private static let laneCount = 3
    private static let speed: Double = 140          // pt/s，全员同速
    private static let gap: Double = 48             // 同轨道前后最小间距 pt
    private static let maxDelay: Double = 2.0       // 延后上限，超过丢弃

    @State private var schedule: [Scheduled] = []

    private var scheduleKey: String {
        "\(items.count)-\(items.first?.id.uuidString ?? "")-\(items.last?.id.uuidString ?? "")"
    }

    var body: some View {
        GeometryReader { geo in
            ForEach(schedule.filter { entry in
                let travel = (Double(geo.size.width) + Double(entry.textWidth)) / Self.speed
                return currentTime >= entry.start && currentTime < entry.start + travel
            }) { entry in
                Text(entry.item.text)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(color(entry.item.color))
                    .shadow(color: .black.opacity(0.8), radius: 2, x: 0, y: 1)
                    .lineLimit(1)
                    .fixedSize()
                    .position(x: geo.size.width + entry.textWidth / 2
                                - CGFloat((currentTime - entry.start) * Self.speed),
                              y: 40 + CGFloat(entry.lane) * 26)
            }
        }
        .allowsHitTesting(false)
        .animation(.linear(duration: 0.25), value: currentTime)
        .task(id: scheduleKey) { schedule = Self.makeSchedule(items) }
    }

    private static func makeSchedule(_ items: [DanmakuItem]) -> [Scheduled] {
        var laneFreeAt = [Double](repeating: 0, count: laneCount)
        var result: [Scheduled] = []
        result.reserveCapacity(items.count)
        for item in items.sorted(by: { $0.time < $1.time }) {
            let width = estimatedWidth(item.text)
            // 选最早空出来的轨道
            var lane = 0
            for i in 1..<laneCount where laneFreeAt[i] < laneFreeAt[lane] { lane = i }
            let start = max(item.time, laneFreeAt[lane])
            guard start - item.time <= maxDelay else { continue }  // 太挤，丢弃防压盖
            laneFreeAt[lane] = start + (Double(width) + gap) / speed
            result.append(Scheduled(item: item, lane: lane, start: start, textWidth: width))
        }
        return result
    }

    private static func estimatedWidth(_ text: String) -> CGFloat {
        var width: CGFloat = 0
        for scalar in text.unicodeScalars {
            width += scalar.value > 0x2E7F ? 14.5 : 7.5
        }
        return min(max(width, 14), 640)
    }

    private func color(_ value: Int) -> Color {
        if value == 16777215 || value <= 0 { return .white }
        return Color(red: Double((value >> 16) & 0xFF) / 255,
                     green: Double((value >> 8) & 0xFF) / 255,
                     blue: Double(value & 0xFF) / 255)
    }
}


// MARK: - 播放手势层（在线/离线共用）
// 点按：显隐控制条；横滑：快进快退（松手 seek）；左半屏上下滑：亮度；右半屏上下滑：音量

#if os(iOS)
/// 系统音量：隐藏 MPVolumeView 的 slider 设值（标准做法，不弹系统音量条）
@MainActor
enum SystemVolume {
    private static var volumeView: MPVolumeView?

    private static var slider: UISlider? {
        if volumeView == nil {
            let view = MPVolumeView(frame: CGRect(x: -100, y: -100, width: 1, height: 1))
            view.alpha = 0.01
            view.isUserInteractionEnabled = false
            if let window = UIApplication.shared.connectedScenes
                .compactMap({ $0 as? UIWindowScene })
                .flatMap({ $0.windows })
                .first(where: { $0.isKeyWindow }) {
                window.addSubview(view)
                volumeView = view
            }
        }
        return volumeView?.subviews.compactMap { $0 as? UISlider }.first
    }

    static var value: Float {
        AVAudioSession.sharedInstance().outputVolume
    }

    static func set(_ newValue: Float) {
        guard let slider else { return }
        slider.value = min(max(newValue, 0), 1)
        slider.sendActions(for: .valueChanged)
    }
}
#endif

struct PlayerGestureOverlay: View {
    let currentTime: Double
    let duration: Double
    let onTap: () -> Void
    let onSeek: (Double) -> Void
    let onInteraction: () -> Void

    private enum Mode { case undecided, seek, brightness, volume }
    @State private var mode: Mode = .undecided
    @State private var startTime: Double = 0
    @State private var startBrightness: Double = 0.5
    @State private var startVolume: Double = 0.5
    @State private var hintIcon = ""
    @State private var hintText: String?
    @State private var lastTarget: Double = 0

    var body: some View {
        GeometryReader { geo in
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture { onTap() }
                .gesture(
                    DragGesture(minimumDistance: 14)
                        .onChanged { value in
                            onInteraction()
                            handleChanged(value, size: geo.size)
                        }
                        .onEnded { _ in
                            onInteraction()
                            handleEnded()
                        }
                )
                .overlay {
                    if let hintText {
                        VStack(spacing: 8) {
                            Image(systemName: hintIcon)
                                .font(.system(size: 26, weight: .semibold))
                            Text(hintText)
                                .font(.system(size: 15, weight: .semibold, design: .monospaced))
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 22)
                        .padding(.vertical, 16)
                        .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .allowsHitTesting(false)
                    }
                }
        }
    }

    private func handleChanged(_ value: DragGesture.Value, size: CGSize) {
        let dx = value.translation.width
        let dy = value.translation.height
        if mode == .undecided {
            // 方向判定：横向为主 seek，纵向为主按起始点左右半屏分亮度/音量，判定后锁定
            if abs(dx) >= abs(dy) {
                mode = .seek
                startTime = currentTime
            } else if value.startLocation.x < size.width / 2 {
                mode = .brightness
                #if os(iOS)
                startBrightness = Double(UIScreen.main.brightness)
                #endif
            } else {
                mode = .volume
                #if os(iOS)
                startVolume = Double(SystemVolume.value)
                #endif
            }
        }
        switch mode {
        case .seek:
            guard duration > 0, size.width > 0 else { return }
            // 全屏宽滑动 ≈ 90 秒
            let delta = Double(dx / size.width) * 90
            let target = min(max(startTime + delta, 0), duration)
            lastTarget = target
            hintIcon = delta >= 0 ? "forward.fill" : "backward.fill"
            let sign = delta >= 0 ? "+" : "-"
            hintText = "\(sign)\(Int(abs(target - startTime)))秒  \(Self.timeText(target)) / \(Self.timeText(duration))"
        case .brightness:
            #if os(iOS)
            guard size.height > 0 else { return }
            let level = min(max(startBrightness - Double(dy / size.height), 0.02), 1)
            UIScreen.main.brightness = CGFloat(level)
            hintIcon = "sun.max.fill"
            hintText = "亮度 \(Int(level * 100))%"
            #else
            hintIcon = "sun.max.fill"
            hintText = "Mac 上调不了亮度"
            #endif
        case .volume:
            #if os(iOS)
            guard size.height > 0 else { return }
            let level = min(max(startVolume - Double(dy / size.height), 0), 1)
            SystemVolume.set(Float(level))
            hintIcon = level == 0 ? "speaker.slash.fill" : "speaker.wave.2.fill"
            hintText = "音量 \(Int(level * 100))%"
            #else
            hintIcon = "speaker.wave.2.fill"
            hintText = "Mac 上调不了音量"
            #endif
        case .undecided:
            break
        }
    }

    private func handleEnded() {
        if mode == .seek, duration > 0 {
            onSeek(lastTarget)
        }
        mode = .undecided
        hintText = nil
    }

    private static func timeText(_ seconds: Double) -> String {
        let total = max(Int(seconds), 0)
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

// MARK: - 视频画面 UIView（KSPlayer FFmpeg 内核画面）

struct AnimePlayerSurface: UIViewRepresentable {
    let containerView: UIView

    func makeUIView(context: Context) -> UIView {
        containerView.backgroundColor = .black
        return containerView
    }

    func updateUIView(_ uiView: UIView, context: Context) {}
}

// MARK: - 播放页面

struct AnimePlayerView: View {
    let request: PlayRequest

    @EnvironmentObject private var library: AnimeLibrary
    @Environment(\.dismiss) private var dismiss
    @StateObject private var vm: AnimePlayerViewModel

    @State private var scrubbing = false
    @State private var scrubValue: Double = 0
    @State private var showEpisodes = false

    init(request: PlayRequest) {
        self.request = request
        _vm = StateObject(wrappedValue: AnimePlayerViewModel(request: request))
    }

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            AnimePlayerSurface(containerView: vm.containerView)
                .ignoresSafeArea()

            if vm.danmakuOn {
                DanmakuOverlay(items: vm.danmakuItems, currentTime: vm.currentTime)
                    .ignoresSafeArea()
            }

            // 点击切控制条 + 滑动手势（横滑快进快退、左亮度右音量）
            PlayerGestureOverlay(currentTime: vm.currentTime,
                                 duration: vm.duration,
                                 onTap: { vm.toggleControls() },
                                 onSeek: { vm.seek(to: $0) },
                                 onInteraction: { vm.noteInteraction() })
                .ignoresSafeArea()

            if vm.isLoading {
                VStack(spacing: 10) {
                    ProgressView().tint(.white).scaleEffect(1.3)
                    Text("正在解析播放地址…")
                        .font(.system(size: 12))
                        .foregroundStyle(.white.opacity(0.7))
                }
                .padding(20)
                .background(.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            }

            if let errorText = vm.errorText {
                VStack(spacing: 12) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.system(size: 32))
                        .foregroundStyle(AnimeColor.orange)
                    Text(errorText)
                        .font(.system(size: 13))
                        .foregroundStyle(.white.opacity(0.85))
                        .multilineTextAlignment(.center)
                        .lineLimit(4)
                    Button {
                        vm.retry()
                    } label: {
                        Text("重试")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 26)
                            .padding(.vertical, 9)
                            .background(AnimeColor.blue, in: Capsule())
                    }
                    .buttonStyle(.plain)
                }
                .padding(22)
                .background(.black.opacity(0.62), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .padding(.horizontal, 44)
            }

            controlsOverlay
                .opacity(vm.controlsVisible || showEpisodes ? 1 : 0)
                .allowsHitTesting(vm.controlsVisible || showEpisodes)
                .animation(.easeInOut(duration: 0.2), value: vm.controlsVisible)

            if let p = vm.downloadProgress {
                VStack {
                    Spacer()
                    Text("下载中 \(Int(p * 100))%")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(.black.opacity(0.65), in: Capsule())
                        .padding(.bottom, 110)
                }
            }

            if let toast = vm.skipToast {
                VStack {
                    Text(toast)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 9)
                        .background(.black.opacity(0.65), in: Capsule())
                    Spacer()
                }
                .padding(.top, 54)
                .transition(.opacity)
            }
        }
        .statusBarHidden(true)
        .onAppear {
            vm.onSaveProgress = { position, duration, index, completed in
                library.upsertHistory(WatchRecord(animeId: request.animeId,
                                                  name: request.animeName,
                                                  pic: request.pic,
                                                  sourceName: request.source.name,
                                                  play: request.source.play,
                                                  quality: request.source.quality,
                                                  episode: index,
                                                  position: completed ? max(duration, position) : position,
                                                  duration: duration,
                                                  updatedAt: Date().timeIntervalSince1970))
            }
            vm.start()
        }
        .onDisappear {
            vm.stop()
        }
        .sheet(isPresented: $showEpisodes) {
            episodeSheet
        }
    }

    // MARK: 控制层

    private var controlsOverlay: some View {
        VStack(spacing: 0) {
            // 顶部
            Color.clear
                .frame(height: 118)
                .overlay(alignment: .top) {
                    HStack(spacing: 10) {
                        Button {
                            vm.stop()
                            dismiss()
                        } label: {
                            Image(systemName: "chevron.down")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(.white)
                                .frame(width: 38, height: 38)
                                .background(.black.opacity(0.28), in: Circle())
                        }
                        .buttonStyle(.plain)

                        VStack(alignment: .leading, spacing: 2) {
                            Text(request.animeName)
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                            Text(vm.episodeTitle)
                                .font(.system(size: 12))
                                .foregroundStyle(.white.opacity(0.65))
                                .lineLimit(1)
                        }

                        Spacer(minLength: 0)

                        if !request.source.quality.isEmpty {
                            Text(request.source.quality)
                                .font(.system(size: 11, weight: .bold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(AnimeColor.blue.opacity(0.85), in: Capsule())
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 8)
                    .shadow(color: .black.opacity(0.55), radius: 3, x: 0, y: 1)
                }

            Spacer()

            // 中间播放键（控制条显示时才出现）
            if vm.controlsVisible && !vm.isLoading && vm.errorText == nil {
                Button {
                    vm.togglePlay()
                    vm.bumpInteraction()
                } label: {
                    Image(systemName: vm.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 34, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 78, height: 78)
                        .background(.black.opacity(0.45), in: Circle())
                        .overlay(Circle().strokeBorder(.white.opacity(0.22), lineWidth: 1))
                }
                .buttonStyle(.plain)
                .transition(.scale.combined(with: .opacity))
            }

            Spacer()

            // 底部
            Color.clear
                .frame(height: 190)
                .overlay(alignment: .bottom) {
                    VStack(spacing: 12) {
                        progressSection
                        bottomButtons
                    }
                    .padding(.horizontal, 18)
                    .padding(.bottom, 18)
                    .shadow(color: .black.opacity(0.55), radius: 3, x: 0, y: 1)
                }
        }
    }

    private var progressSection: some View {
        VStack(spacing: 4) {
            AnimeSeekBar(value: scrubbing ? scrubValue : vm.currentTime,
                         total: max(vm.duration, 0.01)) { editing in
                if editing {
                    scrubbing = true
                    scrubValue = vm.currentTime
                } else {
                    vm.seek(to: scrubValue)
                    scrubbing = false
                    vm.bumpInteraction()
                }
            } onChanged: { newValue in
                scrubValue = newValue
                vm.bumpInteraction()
            }
            HStack {
                Text(timeText(scrubbing ? scrubValue : vm.currentTime))
                Spacer()
                Text(timeText(vm.duration))
            }
            .font(.system(size: 11.5, weight: .medium, design: .monospaced))
            .foregroundStyle(.white.opacity(0.72))
        }
    }

    private var bottomButtons: some View {
        HStack(spacing: 18) {
            Button {
                vm.previousEpisode()
                vm.bumpInteraction()
            } label: {
                Image(systemName: "backward.end.fill")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(vm.hasPrevious ? .white : .white.opacity(0.3))
                    .frame(width: 46, height: 40)
            }
            .buttonStyle(.plain)
            .disabled(!vm.hasPrevious)

            Button {
                vm.togglePlay()
                vm.bumpInteraction()
            } label: {
                Image(systemName: vm.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 22, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 52, height: 40)
            }
            .buttonStyle(.plain)

            Button {
                vm.nextEpisode()
                vm.bumpInteraction()
            } label: {
                Image(systemName: "forward.end.fill")
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(vm.hasNext ? .white : .white.opacity(0.3))
                    .frame(width: 46, height: 40)
            }
            .buttonStyle(.plain)
            .disabled(!vm.hasNext)

            Spacer(minLength: 0)

            Button {
                vm.toggleDanmaku()
                vm.bumpInteraction()
            } label: {
                Text(vm.danmakuOn ? "弹幕✓" : "弹幕")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(vm.danmakuOn ? AnimeColor.blue : .white)
                    .padding(.horizontal, 10)
                    .frame(height: 34)
                    .background(.white.opacity(0.16), in: Capsule())
            }
            .buttonStyle(.plain)

            Menu {
                Button {
                    vm.downloadCurrentEpisode()
                    vm.bumpInteraction()
                } label: {
                    Label("下载本集", systemImage: "arrow.down.circle.fill")
                }
                Button {
                    vm.copyDownloadLink()
                    vm.bumpInteraction()
                } label: {
                    Label("复制下载链接", systemImage: "link")
                }
            } label: {
                Label("下载", systemImage: "arrow.down.to.line")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .frame(height: 34)
                    .background(.white.opacity(0.16), in: Capsule())
            }

            Menu {
                Button {
                    vm.setIntroEndHere()
                    vm.bumpInteraction()
                } label: {
                    Label("当前位置设为片头结束", systemImage: "forward.end.alt.fill")
                }
                Button {
                    vm.setOutroStartHere()
                    vm.bumpInteraction()
                } label: {
                    Label("当前位置设为片尾开始", systemImage: "backward.end.alt.fill")
                }
                if vm.skipIntroEnd > 0 || vm.skipOutroSeconds > 0 {
                    Divider()
                    if vm.skipIntroEnd > 0 {
                        Text("片头跳到 \(timeText(vm.skipIntroEnd))")
                    }
                    if vm.skipOutroSeconds > 0 {
                        Text("跳过最后 \(Int(vm.skipOutroSeconds)) 秒片尾")
                    }
                    Button(role: .destructive) {
                        vm.clearSkipSettings()
                        vm.bumpInteraction()
                    } label: {
                        Label("清除本剧跳过设置", systemImage: "trash")
                    }
                }
            } label: {
                Label(vm.skipIntroEnd > 0 || vm.skipOutroSeconds > 0 ? "跳过✓" : "跳过",
                      systemImage: "forward.frame.fill")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .frame(height: 34)
                    .background(.white.opacity(0.16), in: Capsule())
            }

            Menu {
                ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 2.0], id: \.self) { value in
                    Button {
                        vm.setSpeed(value)
                        vm.bumpInteraction()
                    } label: {
                        if abs(vm.speed - value) < 0.01 {
                            Label(speedText(value), systemImage: "checkmark")
                        } else {
                            Text(speedText(value))
                        }
                    }
                }
            } label: {
                Text(speedText(vm.speed))
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .frame(height: 34)
                    .background(.white.opacity(0.16), in: Capsule())
            }

            Button {
                vm.cycleAspectMode()
                vm.bumpInteraction()
            } label: {
                Image(systemName: vm.aspectMode.icon)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 38, height: 34)
                    .background(.white.opacity(0.16), in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("画面比例：\(vm.aspectMode.label)")

            Button {
                showEpisodes = true
                vm.bumpInteraction()
            } label: {
                Label("选集", systemImage: "list.bullet")
                    .font(.system(size: 12.5, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .frame(height: 34)
                    .background(.white.opacity(0.16), in: Capsule())
            }
            .buttonStyle(.plain)
        }
    }

    // MARK: 选集面板

    private var episodeSheet: some View {
        ZStack {
            AnimeBackground()
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("选集")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundStyle(Color.primary)
                        Text("\(request.source.name) · \(request.source.episodes.count) 集")
                            .font(.system(size: 12))
                            .foregroundStyle(Color.primary.opacity(0.5))
                    }
                    Spacer()
                    Button("关闭") { showEpisodes = false }
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(AnimeColor.blue)
                        .buttonStyle(.plain)
                }
                .padding(.horizontal, 18)
                .padding(.top, 16)

                ScrollView(showsIndicators: false) {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 78), spacing: 8)], spacing: 8) {
                        ForEach(Array(request.source.episodes.enumerated()), id: \.offset) { index, ep in
                            let active = index == vm.currentIndex
                            Button {
                                vm.playEpisode(at: index)
                                showEpisodes = false
                            } label: {
                                Text(ep)
                                    .font(.system(size: 12, weight: active ? .bold : .medium))
                                    .foregroundStyle(active ? .white : Color.primary.opacity(0.82))
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.7)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 40)
                                    .background(active ? AnimeColor.blue : Color.primary.opacity(0.06),
                                                in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 18)
                    .padding(.bottom, 24)
                }
            }
        }
    }

    private func timeText(_ seconds: Double) -> String {
        guard seconds.isFinite && seconds >= 0 else { return "0:00" }
        let total = Int(seconds)
        if total >= 3600 {
            return String(format: "%d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
        }
        return String(format: "%d:%02d", total / 60, total % 60)
    }

    private func speedText(_ value: Double) -> String {
        if value == 1.0 { return "1x" }
        if value == 0.5 { return "0.5x" }
        if value == 0.75 { return "0.75x" }
        if value == 1.25 { return "1.25x" }
        if value == 1.5 { return "1.5x" }
        return "\(String(format: "%.1f", value))x"
    }
}

// MARK: - 可拖动进度条

struct AnimeSeekBar: View {
    let value: Double
    let total: Double
    let onEditingChanged: (Bool) -> Void
    let onChanged: (Double) -> Void

    @State private var dragging = false

    var body: some View {
        GeometryReader { geo in
            let width = max(geo.size.width, 1)
            let ratio = min(1, max(0, value / max(total, 0.01)))
            ZStack(alignment: .leading) {
                Capsule()
                    .fill(Color.white.opacity(0.22))
                    .frame(height: 4)
                Capsule()
                    .fill(AnimeColor.blue)
                    .frame(width: width * ratio, height: 4)
                Circle()
                    .fill(Color.white)
                    .frame(width: dragging ? 16 : 12, height: dragging ? 16 : 12)
                    .shadow(color: .black.opacity(0.35), radius: 4, x: 0, y: 2)
                    .offset(x: width * ratio - (dragging ? 8 : 6))
                    .animation(.easeOut(duration: 0.12), value: dragging)
            }
            .frame(height: 30)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { gesture in
                        let x = min(max(gesture.location.x, 0), width)
                        if !dragging {
                            dragging = true
                            onEditingChanged(true)
                        }
                        onChanged(Double(x / width) * total)
                    }
                    .onEnded { _ in
                        dragging = false
                        onEditingChanged(false)
                    }
            )
        }
        .frame(height: 30)
    }
}
