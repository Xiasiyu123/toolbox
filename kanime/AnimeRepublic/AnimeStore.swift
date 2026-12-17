import Foundation
import SwiftUI

// MARK: - 收藏与播放历史（本地持久化）

struct FavAnime: Codable, Identifiable, Hashable {
    let id: String
    let name: String
    let pic: String
    let remark: String
    let year: String
    let area: String
    var addedAt: Double

    var item: AnimeItem {
        AnimeItem(id: id, name: name, pic: pic, remark: remark, year: year, area: area)
    }
}

struct WatchRecord: Codable, Hashable, Identifiable {
    var id: String { animeId }
    let animeId: String
    let name: String
    let pic: String
    var sourceName: String
    var play: String
    var quality: String
    var episode: Int
    var position: Double
    var duration: Double
    var updatedAt: Double

    var progress: Double {
        guard duration > 0 else { return 0 }
        return min(1, max(0, position / duration))
    }

    var residualText: String {
        let pos = Int(max(0, position))
        let dur = Int(max(0, duration))
        return String(format: "%d:%02d / %d:%02d", pos / 60, pos % 60, dur / 60, dur % 60)
    }
}

final class AnimeLibrary: ObservableObject {
    @Published private(set) var favorites: [FavAnime] = []
    @Published private(set) var history: [WatchRecord] = []
    // GitHub 账号同步
    @Published private(set) var githubUser: String?
    @Published private(set) var syncStatus: String = ""
    @Published private(set) var isSyncing = false
    private var pushWork: DispatchWorkItem?

    private let favKey = "anime.favorites.v1"
    private let historyKey = "anime.history.v1"

    init() {
        load()
        githubUser = UserDefaults.standard.string(forKey: "github.username")
        if githubUser != nil {
            Task { await self.syncNow() }
        }
        NotificationCenter.default.addObserver(forName: Notification.Name("AnimeSkipSettingsChanged"),
                                               object: nil, queue: .main) { [weak self] _ in
            self?.scheduleSyncPush()
        }
    }

    private func load() {
        let defaults = UserDefaults.standard
        if let data = defaults.data(forKey: favKey),
           let list = try? JSONDecoder().decode([FavAnime].self, from: data) {
            favorites = list
        }
        if let data = defaults.data(forKey: historyKey),
           let list = try? JSONDecoder().decode([WatchRecord].self, from: data) {
            history = list.sorted { $0.updatedAt > $1.updatedAt }
        }
    }

    private func persistFavorites() {
        if let data = try? JSONEncoder().encode(favorites) {
            UserDefaults.standard.set(data, forKey: favKey)
        }
        scheduleSyncPush()
    }

    private func persistHistory() {
        if let data = try? JSONEncoder().encode(history) {
            UserDefaults.standard.set(data, forKey: historyKey)
        }
        scheduleSyncPush()
    }

    // MARK: 收藏

    func isFavorite(_ id: String) -> Bool {
        favorites.contains { $0.id == id }
    }

    func toggleFavorite(_ item: AnimeItem) {
        if isFavorite(item.id) {
            favorites.removeAll { $0.id == item.id }
        } else {
            favorites.insert(FavAnime(id: item.id,
                                      name: item.name,
                                      pic: item.pic,
                                      remark: item.remark,
                                      year: item.year,
                                      area: item.area,
                                      addedAt: Date().timeIntervalSince1970), at: 0)
        }
        persistFavorites()
    }

    func removeFavorite(_ id: String) {
        favorites.removeAll { $0.id == id }
        persistFavorites()
    }

    // MARK: 历史

    func record(for id: String) -> WatchRecord? {
        history.first { $0.animeId == id }
    }

    func upsertHistory(_ record: WatchRecord) {
        history.removeAll { $0.animeId == record.animeId }
        history.insert(record, at: 0)
        if history.count > 200 { history = Array(history.prefix(200)) }
        persistHistory()
    }

    func removeHistory(_ id: String) {
        history.removeAll { $0.animeId == id }
        persistHistory()
    }

    func clearHistory() {
        history = []
        persistHistory()
    }
}

// MARK: - GitHub 账号同步（收藏 / 播放进度 / 跳过设置）
// 数据存在用户自己 GitHub 账号下的一个私有 Gist 文件里，
// 登录只需粘贴一次带 gist 权限的令牌；换手机/重装后登录即可恢复。

struct AnimeSyncPayload: Codable {
    var favorites: [FavAnime] = []
    var history: [WatchRecord] = []
    var skipSettings: [String: [Double]] = [:]
    var updatedAt: Double = 0
}

extension AnimeLibrary {
    private var githubToken: String? {
        get { UserDefaults.standard.string(forKey: "github.token") }
        set { UserDefaults.standard.set(newValue, forKey: "github.token") }
    }
    private var gistId: String? {
        get { UserDefaults.standard.string(forKey: "github.gistId") }
        set { UserDefaults.standard.set(newValue, forKey: "github.gistId") }
    }

    private func githubRequest(_ path: String, method: String = "GET",
                               body: [String: Any]? = nil) async throws -> [String: Any] {
        guard let token = githubToken, !token.isEmpty,
              let url = URL(string: "https://api.github.com" + path) else {
            throw NSError(domain: "sync", code: 0,
                          userInfo: [NSLocalizedDescriptionKey: "未登录"])
        }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        if let body {
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            let msg = code == 401 ? "令牌无效或已过期" : "GitHub 请求失败（\(code)）"
            throw NSError(domain: "sync", code: code,
                          userInfo: [NSLocalizedDescriptionKey: msg])
        }
        if data.isEmpty { return [:] }
        return (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
    }

    private func githubRequestList(_ path: String) async throws -> [[String: Any]] {
        guard let token = githubToken, !token.isEmpty,
              let url = URL(string: "https://api.github.com" + path) else { return [] }
        var req = URLRequest(url: url)
        req.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else {
            throw NSError(domain: "sync", code: code,
                          userInfo: [NSLocalizedDescriptionKey: "GitHub 请求失败（\(code)）"])
        }
        return (try? JSONSerialization.jsonObject(with: data) as? [[String: Any]]) ?? []
    }

    /// 登录：验证令牌 → 找/建同步文件 → 拉取合并 → 推回
    func githubLogin(token: String) async {
        let clean = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return }
        await MainActor.run { isSyncing = true; syncStatus = "正在登录…" }
        githubToken = clean
        do {
            let me = try await githubRequest("/user")
            let login = me["login"] as? String ?? ""
            guard !login.isEmpty else { throw NSError(domain: "sync", code: 0,
                userInfo: [NSLocalizedDescriptionKey: "没拿到账号信息"]) }
            try await ensureGist()
            await MainActor.run {
                githubUser = login
                UserDefaults.standard.set(login, forKey: "github.username")
            }
            await syncNow()
        } catch {
            githubToken = nil
            await MainActor.run {
                isSyncing = false
                syncStatus = "登录失败：\(error.localizedDescription)"
            }
        }
    }

    func githubLogout() {
        githubToken = nil
        gistId = nil
        githubUser = nil
        UserDefaults.standard.removeObject(forKey: "github.username")
        syncStatus = "已退出登录，本地数据保留"
    }

    private func ensureGist() async throws {
        if gistId != nil { return }
        let gists = try await githubRequestList("/gists?per_page=100")
        for g in gists {
            if (g["description"] as? String) == "AnimeRepublicSync",
               let id = g["id"] as? String {
                gistId = id
                return
            }
        }
        let created = try await githubRequest("/gists", method: "POST", body: [
            "description": "AnimeRepublicSync",
            "public": false,
            "files": ["animerepublic-sync.json": ["content": "{}"]]
        ])
        gistId = created["id"] as? String
    }

    private func currentPayload() -> AnimeSyncPayload {
        let skip = UserDefaults.standard.dictionary(forKey: "skipSettingsByAnime.v1")
            as? [String: [Double]] ?? [:]
        return AnimeSyncPayload(favorites: favorites, history: history,
                                skipSettings: skip,
                                updatedAt: Date().timeIntervalSince1970)
    }

    private func merge(remote: AnimeSyncPayload) {
        // 收藏：并集
        var favById: [String: FavAnime] = [:]
        for f in remote.favorites + favorites {
            if let old = favById[f.id] {
                if f.addedAt < old.addedAt { favById[f.id] = f }
            } else { favById[f.id] = f }
        }
        favorites = favById.values.sorted { $0.addedAt > $1.addedAt }
        // 历史：同一部剧留更新时间晚的
        var histById: [String: WatchRecord] = [:]
        for r in remote.history + history {
            if let old = histById[r.animeId] {
                if r.updatedAt > old.updatedAt { histById[r.animeId] = r }
            } else { histById[r.animeId] = r }
        }
        history = histById.values.sorted { $0.updatedAt > $1.updatedAt }
        if history.count > 200 { history = Array(history.prefix(200)) }
        // 跳过设置：并集，本地优先
        var skip = remote.skipSettings
        let localSkip = UserDefaults.standard.dictionary(forKey: "skipSettingsByAnime.v1")
            as? [String: [Double]] ?? [:]
        for (k, v) in localSkip { skip[k] = v }
        UserDefaults.standard.set(skip, forKey: "skipSettingsByAnime.v1")
        // 落盘（直接写，避免触发重复推送）
        if let data = try? JSONEncoder().encode(favorites) {
            UserDefaults.standard.set(data, forKey: favKey)
        }
        if let data = try? JSONEncoder().encode(history) {
            UserDefaults.standard.set(data, forKey: historyKey)
        }
    }

    /// 拉取云端 → 合并 → 推回云端
    func syncNow() async {
        guard githubToken != nil else { return }
        await MainActor.run { isSyncing = true }
        do {
            try await ensureGist()
            guard let id = gistId else { throw NSError(domain: "sync", code: 0,
                userInfo: [NSLocalizedDescriptionKey: "同步文件创建失败"]) }
            let gist = try await githubRequest("/gists/\(id)")
            let files = gist["files"] as? [String: Any] ?? [:]
            let file = files["animerepublic-sync.json"] as? [String: Any] ?? [:]
            if let content = file["content"] as? String,
               let data = content.data(using: .utf8),
               let remote = try? JSONDecoder().decode(AnimeSyncPayload.self, from: data) {
                await MainActor.run { self.merge(remote: remote) }
            }
            let payload = await MainActor.run { self.currentPayload() }
            let json = String(data: try JSONEncoder().encode(payload), encoding: .utf8) ?? "{}"
            _ = try await githubRequest("/gists/\(id)", method: "PATCH", body: [
                "files": ["animerepublic-sync.json": ["content": json]]
            ])
            let time = DateFormatter.localizedString(from: Date(), dateStyle: .none, timeStyle: .short)
            await MainActor.run {
                isSyncing = false
                syncStatus = "已同步 \(time) · 收藏 \(favorites.count) 部 · 历史 \(history.count) 条"
            }
        } catch {
            await MainActor.run {
                isSyncing = false
                syncStatus = "同步失败：\(error.localizedDescription)"
            }
        }
    }

    /// 数据变更后延迟推送（播放进度每 5 秒存一次，合并成一次推送）
    func scheduleSyncPush() {
        guard githubToken != nil else { return }
        pushWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            Task { await self?.syncNow() }
        }
        pushWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 8.0, execute: work)
    }
}
