import SwiftUI
import KSPlayer

// MARK: - 收藏

struct AnimeFavoritesView: View {
    @EnvironmentObject private var library: AnimeLibrary
    @EnvironmentObject private var toast: AnimeToastCenter

    private let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        NavigationStack {
            ZStack {
                AnimeBackground()
                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 12) {
                        HStack(alignment: .center) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("我的收藏")
                                    .font(.system(size: 26, weight: .heavy))
                                    .foregroundStyle(Color.primary)
                                Text(library.favorites.isEmpty ? "收藏的动漫会出现在这里" : "共 \(library.favorites.count) 部动漫")
                                    .font(.system(size: 12))
                                    .foregroundStyle(Color.primary.opacity(0.45))
                            }
                            Spacer()
                        }
                        .padding(.top, 4)

                        if library.favorites.isEmpty {
                            VStack(spacing: 10) {
                                Image(systemName: "heart")
                                    .font(.system(size: 36, weight: .light))
                                    .foregroundStyle(Color.primary.opacity(0.25))
                                Text("还没有收藏")
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundStyle(Color.primary.opacity(0.55))
                                Text("在动漫详情页点「收藏」即可加入")
                                    .font(.system(size: 12))
                                    .foregroundStyle(Color.primary.opacity(0.38))
                            }
                            .padding(.top, 90)
                        } else {
                            LazyVGrid(columns: columns, spacing: 14) {
                                ForEach(library.favorites) { fav in
                                    ZStack(alignment: .topLeading) {
                                        NavigationLink(value: fav.item) {
                                            AnimeGridCard(item: fav.item)
                                        }
                                        .buttonStyle(.plain)

                                        Button {
                                            library.removeFavorite(fav.id)
                                            toast.show("已取消收藏")
                                        } label: {
                                            Image(systemName: "xmark")
                                                .font(.system(size: 9, weight: .bold))
                                                .foregroundStyle(.white)
                                                .frame(width: 22, height: 22)
                                                .background(Color.black.opacity(0.55), in: Circle())
                                        }
                                        .buttonStyle(.plain)
                                        .padding(6)
                                    }
                                    .contextMenu {
                                        Button(role: .destructive) {
                                            library.removeFavorite(fav.id)
                                            toast.show("已取消收藏")
                                        } label: {
                                            Label("取消收藏", systemImage: "heart.slash")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 120)
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: AnimeItem.self) { item in
                AnimeDetailView(item: item)
            }
        }
    }
}

// MARK: - 历史

struct AnimeHistoryView: View {
    @EnvironmentObject private var library: AnimeLibrary
    @EnvironmentObject private var toast: AnimeToastCenter
    @State private var confirmClear = false

    var body: some View {
        NavigationStack {
            ZStack {
                AnimeBackground()
                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 10) {
                        HStack(alignment: .center) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("播放历史")
                                    .font(.system(size: 26, weight: .heavy))
                                    .foregroundStyle(Color.primary)
                                Text(library.history.isEmpty ? "看过的动漫会记录在这里" : "共 \(library.history.count) 条记录")
                                    .font(.system(size: 12))
                                    .foregroundStyle(Color.primary.opacity(0.45))
                            }
                            Spacer()
                            if !library.history.isEmpty {
                                Button {
                                    confirmClear = true
                                } label: {
                                    Text("清空")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(AnimeColor.pink)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 7)
                                        .background(AnimeColor.pink.opacity(0.10), in: Capsule())
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.top, 4)

                        if library.history.isEmpty {
                            VStack(spacing: 10) {
                                Image(systemName: "clock.arrow.circlepath")
                                    .font(.system(size: 36, weight: .light))
                                    .foregroundStyle(Color.primary.opacity(0.25))
                                Text("还没有播放记录")
                                    .font(.system(size: 13.5, weight: .semibold))
                                    .foregroundStyle(Color.primary.opacity(0.55))
                                Text("随便点开一集动画，这里就会记住进度")
                                    .font(.system(size: 12))
                                    .foregroundStyle(Color.primary.opacity(0.38))
                            }
                            .padding(.top, 90)
                        } else {
                            ForEach(library.history) { rec in
                                historyRow(rec)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 120)
                }
            }
            .toolbar(.hidden, for: .navigationBar)
        .alert("清空播放历史？", isPresented: $confirmClear) {
                Button("取消", role: .cancel) {}
                Button("清空", role: .destructive) {
                    library.clearHistory()
                    toast.show("播放历史已清空")
                }
            } message: {
                Text("清空后无法恢复，收藏不受影响。")
            }
        }
    }

    private func itemFor(_ rec: WatchRecord) -> AnimeItem {
        AnimeItem(id: rec.animeId, name: rec.name, pic: rec.pic, remark: "", year: "", area: "")
    }

    private func historyRow(_ rec: WatchRecord) -> some View {
        HStack(spacing: 10) {
            NavigationLink {
                AnimeDetailView(item: itemFor(rec), autoResume: true)
            } label: {
                HStack(spacing: 12) {
                    AnimeImage(urlString: rec.pic, corner: 10)
                        .frame(width: 62, height: 82)

                    VStack(alignment: .leading, spacing: 5) {
                        Text(rec.name)
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(Color.primary.opacity(0.92))
                            .lineLimit(1)
                        Text("看到 第 \(rec.episode + 1) 集 · \(rec.residualText)")
                            .font(.system(size: 11.5))
                            .foregroundStyle(Color.primary.opacity(0.5))
                            .lineLimit(1)
                        HStack(spacing: 6) {
                            AnimeTag(text: rec.sourceName, color: AnimeColor.blue)
                            Text("继续观看")
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(AnimeColor.blue)
                        }
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(Color.primary.opacity(0.08))
                                Capsule().fill(AnimeColor.blue)
                                    .frame(width: max(4, geo.size.width * rec.progress))
                            }
                        }
                        .frame(height: 3.5)
                    }

                    Spacer(minLength: 0)

                    Image(systemName: "chevron.right")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Color.primary.opacity(0.3))
                }
                .padding(10)
                .background(Color(uiColor: .secondarySystemGroupedBackground).opacity(0.86),
                            in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.06), lineWidth: 1)
                }
                .shadow(color: Color.black.opacity(0.06), radius: 10, x: 0, y: 4)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                library.removeHistory(rec.animeId)
                toast.show("已删除这条记录")
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(Color.primary.opacity(0.45))
                    .frame(width: 28, height: 28)
                    .background(Color.primary.opacity(0.07), in: Circle())
            }
            .buttonStyle(.plain)
        }
    }
}

// MARK: - 设置

struct AnimeSettingsView: View {
    var onSelectTab: (AnimeTab) -> Void = { _ in }

    @EnvironmentObject private var library: AnimeLibrary
    @EnvironmentObject private var toast: AnimeToastCenter
    @AppStorage("anime.appearance") private var appearance = "system"

    @State private var confirmClear = false
    @State private var githubTokenInput = ""
    @AppStorage("danmaku.apiBase") private var danmakuApiBase = ""
    @State private var confirmLogout = false
    @State private var showDownloads = false
    @State private var checkingUpdate = false
    @State private var updateInfo: AnimeUpdateInfo?
    @State private var updateMessage: String?
    @ObservedObject private var downloads = AnimeDownloadManager.shared

    private var version: String {
        let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0.0"
        let b = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return "\(v) (\(b))"
    }

    var body: some View {
        ZStack {
            AnimeBackground()
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 14) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text("设置")
                            .font(.system(size: 26, weight: .heavy))
                            .foregroundStyle(Color.primary)
                        Text("记录、外观、数据与关于")
                            .font(.system(size: 12))
                            .foregroundStyle(Color.primary.opacity(0.45))
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.top, 4)

                    // GitHub 账号同步
                    VStack(alignment: .leading, spacing: 10) {
                        Label("账号同步", systemImage: "person.crop.circle.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(AnimeColor.blue)
                        if let user = library.githubUser {
                            HStack(spacing: 10) {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundStyle(.green)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("已登录 GitHub：\(user)")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundStyle(Color.primary.opacity(0.88))
                                    Text(library.syncStatus.isEmpty ? "收藏与播放进度自动同步" : library.syncStatus)
                                        .font(.system(size: 11.5))
                                        .foregroundStyle(Color.primary.opacity(0.45))
                                }
                                Spacer()
                                if library.isSyncing { ProgressView() }
                            }
                            HStack(spacing: 8) {
                                Button {
                                    Task { await library.syncNow() }
                                } label: {
                                    Text("立即同步")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 38)
                                        .background(AnimeColor.blue, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                .buttonStyle(.plain)
                                .disabled(library.isSyncing)
                                Button {
                                    confirmLogout = true
                                } label: {
                                    Text("退出登录")
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(Color.primary.opacity(0.72))
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 38)
                                        .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                .buttonStyle(.plain)
                            }
                        } else {
                            Text("登录 GitHub 后，收藏、播放进度、跳过片头片尾设置会同步到你账号下的私有文件，换手机或重装 App 登录即可恢复。")
                                .font(.system(size: 11.5))
                                .foregroundStyle(Color.primary.opacity(0.55))
                                .fixedSize(horizontal: false, vertical: true)
                            SecureField("粘贴 GitHub 令牌（ghp_ 开头）", text: $githubTokenInput)
                                .font(.system(size: 13))
                                .autocorrectionDisabled()
                                .textInputAutocapitalization(.never)
                                .padding(.horizontal, 12)
                                .frame(height: 40)
                                .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                            HStack(spacing: 8) {
                                Button {
                                    if let url = URL(string: "https://github.com/settings/tokens/new?scopes=gist&description=AnimeRepublicSync") {
                                        UIApplication.shared.open(url)
                                    }
                                } label: {
                                    Text("去创建令牌")
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(Color.primary.opacity(0.72))
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 38)
                                        .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                .buttonStyle(.plain)
                                Button {
                                    let token = githubTokenInput
                                    githubTokenInput = ""
                                    Task { await library.githubLogin(token: token) }
                                } label: {
                                    Text(library.isSyncing ? "登录中…" : "登录并同步")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .frame(height: 38)
                                        .background(AnimeColor.blue, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                                .buttonStyle(.plain)
                                .disabled(githubTokenInput.isEmpty || library.isSyncing)
                            }
                            if !library.syncStatus.isEmpty {
                                Text(library.syncStatus)
                                    .font(.system(size: 11.5))
                                    .foregroundStyle(Color.primary.opacity(0.45))
                            }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .animeCard(padding: 14, corner: 18)

                    // 弹幕
                    VStack(alignment: .leading, spacing: 10) {
                        Label("弹幕", systemImage: "text.bubble.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(AnimeColor.blue)
                        Text("填弹幕 API 地址后，播放页点「弹幕」自动按剧名匹配。可用开源 danmu_api 自行部署（Vercel 一键部署，兼容弹弹play 接口），地址形如 https://你的域名/令牌")
                            .font(.system(size: 11.5))
                            .foregroundStyle(Color.primary.opacity(0.55))
                            .fixedSize(horizontal: false, vertical: true)
                        TextField("弹幕 API 地址", text: $danmakuApiBase)
                            .font(.system(size: 13))
                            .autocorrectionDisabled()
                            .textInputAutocapitalization(.never)
                            .keyboardType(.URL)
                            .padding(.horizontal, 12)
                            .frame(height: 40)
                            .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .animeCard(padding: 14, corner: 18)

                    // 离线缓存
                    VStack(spacing: 0) {
                        Button {
                            downloads.refresh()
                            showDownloads = true
                        } label: {
                            settingsRow(icon: "arrow.down.circle.fill", color: AnimeColor.green,
                                        title: "离线缓存",
                                        detail: downloads.active.isEmpty && downloads.queue.isEmpty
                                            ? (downloads.files.isEmpty ? "暂无下载" : "\(downloads.files.count) 集 · \(Self.sizeText(downloads.totalSize))")
                                            : "下载中 \(Int((downloads.active.first?.progress ?? 0) * 100))% · 排队 \(downloads.queue.count) 集")
                        }
                        .buttonStyle(.plain)
                    }
                    .animeCard(padding: 4, corner: 18)

                    // 记录
                    VStack(spacing: 0) {
                        Button {
                            onSelectTab(.history)
                        } label: {
                            settingsRow(icon: "clock.arrow.circlepath", color: AnimeColor.blue,
                                        title: "播放历史",
                                        detail: library.history.isEmpty ? "暂无记录" : "\(library.history.count) 条")
                        }
                        .buttonStyle(.plain)

                        Divider().overlay(Color.primary.opacity(0.08)).padding(.leading, 50)

                        Button {
                            onSelectTab(.favorites)
                        } label: {
                            settingsRow(icon: "heart.fill", color: AnimeColor.pink,
                                        title: "收藏记录",
                                        detail: library.favorites.isEmpty ? "暂无收藏" : "\(library.favorites.count) 部")
                        }
                        .buttonStyle(.plain)
                    }
                    .animeCard(padding: 4, corner: 18)

                    // 外观
                    VStack(alignment: .leading, spacing: 10) {
                        Label("外观", systemImage: "circle.lefthalf.filled")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(AnimeColor.blue)
                        HStack(spacing: 8) {
                            appearanceChip(id: "light", title: "浅色", icon: "sun.max.fill", color: AnimeColor.orange)
                            appearanceChip(id: "dark", title: "深色", icon: "moon.fill", color: Color(red: 0.36, green: 0.40, blue: 0.90))
                            appearanceChip(id: "system", title: "跟随系统", icon: "gearshape.fill", color: AnimeColor.blue)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .animeCard(padding: 14, corner: 18)

                    // 数据
                    VStack(spacing: 0) {
                        Button {
                            confirmClear = true
                        } label: {
                            settingsRow(icon: "trash.fill", color: AnimeColor.pink,
                                        title: "清空播放历史",
                                        detail: library.history.isEmpty ? "暂无记录" : "\(library.history.count) 条")
                        }
                        .buttonStyle(.plain)

                        Divider().overlay(Color.primary.opacity(0.08)).padding(.leading, 50)

                        Button {
                            AnimeImageLoader.shared.clear()
                            AnimeQRLoader.cache.removeAllObjects()
                            URLCache.shared.removeAllCachedResponses()
                            toast.show("封面缓存已清除")
                        } label: {
                            settingsRow(icon: "photo.stack.fill", color: AnimeColor.orange,
                                        title: "清除封面缓存", detail: "")
                        }
                        .buttonStyle(.plain)
                    }
                    .animeCard(padding: 4, corner: 18)

                    // 更新（只查自己仓库）
                    VStack(spacing: 0) {
                        Button {
                            checkUpdate()
                        } label: {
                            settingsRow(icon: "arrow.triangle.2.circlepath", color: AnimeColor.blue,
                                        title: "检查更新", detail: checkingUpdate ? "检查中…" : "版本 \(version)")
                        }
                        .buttonStyle(.plain)
                        .disabled(checkingUpdate)

                        Divider().overlay(Color.primary.opacity(0.08)).padding(.leading, 50)

                        Button {
                            if let url = URL(string: "https://github.com/Xiasiyu123/toolbox") {
                                UIApplication.shared.open(url)
                            }
                        } label: {
                            settingsRow(icon: "shippingbox.fill", color: AnimeColor.pink,
                                        title: "我的仓库", detail: "Xiasiyu123/toolbox")
                        }
                        .buttonStyle(.plain)
                    }
                    .animeCard(padding: 4, corner: 18)

                    // 关于
                    VStack(alignment: .leading, spacing: 12) {
                        HStack(spacing: 12) {
                            ZStack {
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .fill(LinearGradient(colors: [AnimeColor.blue, AnimeColor.purple],
                                                         startPoint: .topLeading, endPoint: .bottomTrailing))
                                Image(systemName: "play.fill")
                                    .font(.system(size: 22, weight: .bold))
                                    .foregroundStyle(.white)
                            }
                            .frame(width: 54, height: 54)

                            VStack(alignment: .leading, spacing: 3) {
                                Text("追个漫")
                                    .font(.system(size: 16, weight: .bold))
                                    .foregroundStyle(Color.primary)
                                Text("版本 \(version)")
                                    .font(.system(size: 12))
                                    .foregroundStyle(Color.primary.opacity(0.5))
                            }
                            Spacer()
                        }

                        Divider().overlay(Color.primary.opacity(0.08))

                        VStack(alignment: .leading, spacing: 4) {
                            Text("功能")
                                .font(.system(size: 12.5, weight: .semibold))
                                .foregroundStyle(AnimeColor.blue)
                            Text("日漫 / 国漫 / 剧场版 / 美漫 / 特摄 / 少儿 / 动态漫 分类浏览；按类型、地区、年份、排序筛选；搜索；多线路与画质切换（4K / 1080P 等）；在线播放；自动连播下一集；倍速播放（0.5x – 2x）；收藏与播放历史（自动记忆进度、断点续播）。")
                                .font(.system(size: 12))
                                .foregroundStyle(Color.primary.opacity(0.66))
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .animeCard(padding: 14, corner: 20)

                    // 免责声明
                    VStack(alignment: .leading, spacing: 6) {
                        Label("免责声明", systemImage: "exclamationmark.shield.fill")
                            .font(.system(size: 12.5, weight: .semibold))
                            .foregroundStyle(AnimeColor.orange)
                        Text("本应用为第三方开源客户端，所有影片信息、播放地址均由第三方接口（漫国动漫 / bkbfdm.cenmo.fun、播放服务 jxbfdm.cenmo.fun）提供，本应用不存储、不分发任何视频内容。影片版权归原作者及版权方所有，仅供个人学习与交流使用，请勿用于任何商业用途。")
                            .font(.system(size: 11.5))
                            .foregroundStyle(Color.primary.opacity(0.55))
                            .lineSpacing(3)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .animeCard(padding: 14, corner: 18)
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 120)
            }
        }
        .onAppear { downloads.refresh() }
        .sheet(isPresented: $showDownloads) {
            AnimeDownloadsView()
        }
        .alert("退出 GitHub 登录？", isPresented: $confirmLogout) {
            Button("取消", role: .cancel) {}
            Button("退出", role: .destructive) {
                library.githubLogout()
            }
        } message: {
            Text("云端数据保留，本地收藏与进度不受影响。")
        }
        .alert("清空播放历史？", isPresented: $confirmClear) {
            Button("取消", role: .cancel) {}
            Button("清空", role: .destructive) {
                library.clearHistory()
                toast.show("播放历史已清空")
            }
        } message: {
            Text("清空后无法恢复，收藏不受影响。")
        }
        .alert(item: $updateInfo) { info in
            Alert(title: Text("有新版本"),
                  message: Text("新版\(info.versionText)更新于 \(info.updatedText)。\(info.notes.isEmpty ? "" : "\n\n更新内容：\(info.notes)")\n\n点「下载更新」会打开浏览器下载安装包，下载后用你的证书自签安装即可，数据保留。"),
                  primaryButton: .default(Text("下载更新")) { UIApplication.shared.open(info.downloadURL) },
                  secondaryButton: .cancel(Text("以后再说")))
        }
        .alert("检查更新", isPresented: Binding(get: { updateMessage != nil },
                                              set: { if !$0 { updateMessage = nil } })) {
            Button("重试") { checkUpdate() }
            Button("好", role: .cancel) {}
        } message: {
            Text(updateMessage ?? "")
        }
    }

    private func appearanceChip(id: String, title: String, icon: String, color: Color) -> some View {
        let active = appearance == id
        return Button {
            withAnimation(.easeInOut(duration: 0.18)) { appearance = id }
        } label: {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(active ? .white : color)
                Text(title)
                    .font(.system(size: 12.5, weight: active ? .semibold : .medium))
                    .foregroundStyle(active ? .white : Color.primary.opacity(0.72))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .frame(height: 38)
            .background(active ? AnimeColor.blue : Color.primary.opacity(0.055),
                        in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(active ? Color.clear : Color.primary.opacity(0.07), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
    }

    static func sizeText(_ bytes: Int64) -> String {
        let f = ByteCountFormatter()
        f.allowedUnits = [.useMB, .useGB, .useKB]
        f.countStyle = .file
        return f.string(fromByteCount: bytes)
    }

    private func settingsRow(icon: String, color: Color, title: String, detail: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(color)
                .frame(width: 28, height: 28)
                .background(color.opacity(0.12), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            Text(title)
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(Color.primary.opacity(0.88))
            Spacer()
            if !detail.isEmpty {
                Text(detail)
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.4))
                    .lineLimit(1)
            }
            Image(systemName: "chevron.right")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(Color.primary.opacity(0.25))
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 11)
        .contentShape(Rectangle())
    }

    private func checkUpdate() {
        checkingUpdate = true
        Task { @MainActor in
            defer { checkingUpdate = false }
            do {
                if let info = try await AnimeUpdateChecker.check() {
                    updateInfo = info
                } else {
                    updateMessage = "已是最新版本（\(version)）"
                }
            } catch {
                updateMessage = "连不上更新服务器。已试多个通道都不通，换个网络（或开代理）后点「重试」。"
            }
        }
    }
}


// MARK: - 离线缓存

struct AnimeDownloadsView: View {
    @ObservedObject private var downloads = AnimeDownloadManager.shared
    @Environment(\.dismiss) private var dismiss
    @State private var playing: DownloadedFile?
    @State private var confirmClearAll = false
    @State private var expandedGroups: Set<String> = []
    @State private var groupToDelete: String?

    /// 按剧名分组：组按最新下载时间排，组内按集数排
    private var groups: [(anime: String, files: [DownloadedFile], size: Int64)] {
        let dict = Dictionary(grouping: downloads.files, by: { $0.animeName })
        return dict.map { anime, files in
            let sorted = files.sorted {
                let a = Self.episodeNumber($0.episodeName) ?? Int.max
                let b = Self.episodeNumber($1.episodeName) ?? Int.max
                return a != b ? a < b : $0.date < $1.date
            }
            return (anime, sorted, files.reduce(0) { $0 + $1.size })
        }.sorted {
            ($0.files.map(\.date).max() ?? .distantPast) > ($1.files.map(\.date).max() ?? .distantPast)
        }
    }

    private static func episodeNumber(_ text: String) -> Int? {
        let digits = text.filter { $0.isNumber }
        return digits.isEmpty ? nil : Int(digits)
    }

    var body: some View {
        NavigationStack {
            List {
                if !downloads.active.isEmpty || !downloads.queue.isEmpty {
                    Section {
                        ForEach(downloads.active) { task in
                            HStack(spacing: 10) {
                                VStack(alignment: .leading, spacing: 6) {
                                    Text(task.name)
                                        .font(.system(size: 14, weight: .medium))
                                        .lineLimit(2)
                                    ProgressView(value: task.progress)
                                        .tint(AnimeColor.green)
                                    Text("下载中 \(Int(task.progress * 100))%\(task.speedText.isEmpty ? "" : " · \(task.speedText)")")
                                        .font(.system(size: 12))
                                        .foregroundStyle(Color.primary.opacity(0.45))
                                }
                                Spacer()
                                Button {
                                    downloads.cancelActive(fileName: task.name)
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundStyle(Color.primary.opacity(0.3))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("取消这一集（保留断点）")
                            }
                            .padding(.vertical, 4)
                        }
                        ForEach(downloads.queue) { item in
                            HStack(spacing: 10) {
                                Image(systemName: "clock")
                                    .foregroundStyle(Color.primary.opacity(0.35))
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(item.animeName) \(item.episodeName)")
                                        .font(.system(size: 14, weight: .medium))
                                        .lineLimit(1)
                                    Text("排队等待")
                                        .font(.system(size: 12))
                                        .foregroundStyle(Color.primary.opacity(0.45))
                                }
                                Spacer()
                                Button {
                                    downloads.cancelQueued(item)
                                } label: {
                                    Image(systemName: "xmark.circle.fill")
                                        .foregroundStyle(Color.primary.opacity(0.3))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("取消这一集")
                            }
                        }
                        if let err = downloads.lastQueueError {
                            Text(err)
                                .font(.system(size: 12))
                                .foregroundStyle(AnimeColor.orange)
                        }
                    } header: {
                        HStack {
                            Text("下载队列（同时 3 集）")
                            Spacer()
                            Button("全部取消", role: .destructive) { downloads.cancelBatch() }
                                .font(.system(size: 12, weight: .semibold))
                        }
                    }
                }
                if !downloads.resumables.isEmpty {
                    Section {
                        ForEach(downloads.resumables) { item in
                            HStack(spacing: 10) {
                                Image(systemName: "arrow.clockwise.circle.fill")
                                    .font(.system(size: 22))
                                    .foregroundStyle(AnimeColor.orange)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("\(item.animeName) \(item.episodeName)")
                                        .font(.system(size: 14, weight: .medium))
                                        .lineLimit(1)
                                    Text(item.progress > 0
                                         ? "已下载 \(Int(item.progress * 100))%，再次下载同一集自动续传"
                                         : "已下载 \(AnimeSettingsView.sizeText(item.bytes))，再次下载同一集自动续传")
                                        .font(.system(size: 12))
                                        .foregroundStyle(Color.primary.opacity(0.45))
                                }
                                Spacer()
                                Button(role: .destructive) {
                                    downloads.deleteResumable(item)
                                } label: {
                                    Image(systemName: "trash")
                                        .font(.system(size: 14))
                                        .foregroundStyle(Color.primary.opacity(0.35))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("删除断点")
                            }
                        }
                    } header: {
                        Text("可续传 \(downloads.resumables.count) 集")
                    }
                }
                Section {
                    if downloads.files.isEmpty {
                        Text("还没有下载的视频。详情页点「批量下载」，或播放页点「下载」，即可离线缓存到这里。")
                            .font(.system(size: 13))
                            .foregroundStyle(Color.primary.opacity(0.5))
                    }
                    ForEach(groups, id: \.anime) { group in
                        DisclosureGroup(isExpanded: Binding(
                            get: { expandedGroups.contains(group.anime) },
                            set: { open in
                                if open { expandedGroups.insert(group.anime) }
                                else { expandedGroups.remove(group.anime) }
                            }
                        )) {
                            ForEach(group.files) { file in
                                Button {
                                    playing = file
                                } label: {
                                    HStack(spacing: 10) {
                                        Image(systemName: "play.circle.fill")
                                            .font(.system(size: 26))
                                            .foregroundStyle(AnimeColor.green)
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(file.episodeName.isEmpty ? file.name : file.episodeName)
                                                .font(.system(size: 14, weight: .medium))
                                                .foregroundStyle(Color.primary.opacity(0.9))
                                                .lineLimit(2)
                                            Text("\(AnimeSettingsView.sizeText(file.size)) · \(file.date.formatted(date: .abbreviated, time: .shortened))")
                                                .font(.system(size: 12))
                                                .foregroundStyle(Color.primary.opacity(0.45))
                                        }
                                        Spacer()
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                            .onDelete { offsets in
                                for i in offsets { downloads.delete(group.files[i]) }
                            }
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: "folder.fill")
                                    .font(.system(size: 22))
                                    .foregroundStyle(AnimeColor.blue)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(group.anime)
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundStyle(Color.primary.opacity(0.92))
                                        .lineLimit(1)
                                    Text("\(group.files.count) 集 · \(AnimeSettingsView.sizeText(group.size))")
                                        .font(.system(size: 12))
                                        .foregroundStyle(Color.primary.opacity(0.45))
                                }
                                Spacer()
                                Button(role: .destructive) {
                                    groupToDelete = group.anime
                                } label: {
                                    Image(systemName: "trash")
                                        .font(.system(size: 14))
                                        .foregroundStyle(Color.primary.opacity(0.35))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("删除整部")
                            }
                            .padding(.vertical, 2)
                        }
                    }
                } header: {
                    Text("已下载 \(downloads.files.count) 集 · \(groups.count) 部 · 共 \(AnimeSettingsView.sizeText(downloads.totalSize))")
                }
            }
            .navigationTitle("离线缓存")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("关闭") { dismiss() }
                }
                if !downloads.files.isEmpty {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("清空全部", role: .destructive) { confirmClearAll = true }
                    }
                }
            }
            .alert("清空全部离线缓存？", isPresented: $confirmClearAll) {
                Button("取消", role: .cancel) {}
                Button("清空", role: .destructive) { downloads.clearAll() }
            } message: {
                Text("共 \(AnimeSettingsView.sizeText(downloads.totalSize))，删除后无法恢复。")
            }
            .alert("删除整部缓存？", isPresented: Binding(
                get: { groupToDelete != nil },
                set: { if !$0 { groupToDelete = nil } }
            )) {
                Button("取消", role: .cancel) { groupToDelete = nil }
                Button("删除", role: .destructive) {
                    if let anime = groupToDelete { downloads.deleteGroup(animeName: anime) }
                    groupToDelete = nil
                }
            } message: {
                Text("「\(groupToDelete ?? "")」的全部已下载集数将被删除，无法恢复。")
            }
            .fullScreenCover(item: $playing) { file in
                AnimeLocalPlayerView(file: file,
                                     siblings: groups.first { $0.anime == file.animeName }?.files ?? [file])
            }
            .onAppear { downloads.refresh() }
        }
    }
}

// MARK: - 本地文件播放（KSPlayer 内核，支持 .ts/.mp4）

// KSMEPlayer 的 view / contentMode 是 @MainActor 属性，整个类标 @MainActor
@MainActor
final class AnimeLocalPlayerViewModel: ObservableObject {
    let containerView = UIView()
    private var ksPlayer: KSMEPlayer?
    private let ksDelegate = KSPlayerDelegateProxy()
    @Published var isPlaying = false
    @Published var currentTime: Double = 0
    @Published var duration: Double = 0
    @Published var speed: Double = 1.0
    @Published var aspectMode: VideoAspectMode = .saved
    @Published var errorText: String?
    @Published var controlsVisible = true
    @Published var currentName = ""
    @Published var skipIntroEnd: Double = 0
    @Published var skipOutroSeconds: Double = 0
    @Published var skipToast: String?
    private var tickTimer: Timer?
    private var lastInteraction = Date()
    private var siblings: [DownloadedFile] = []
    private var currentIndex = 0
    private var animeName = ""
    private var didSkipIntro = false
    private var didSkipOutro = false
    private var toastWork: DispatchWorkItem?

    init() {
        containerView.backgroundColor = .black
        installDelegateCallbacks()
        startTickTimer()
    }

    /// stop 会把回调置 nil 防排队回调误触发；重新进入时靠这里装回
    private func installDelegateCallbacks() {
        ksDelegate.onFinish = { [weak self] error in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.isPlaying = false
                self.controlsVisible = true
                if error != nil { self.errorText = "这个文件播放失败，可能已损坏，请删除后重新下载。" }
            }
        }
    }

    /// 先 invalidate 旧的再建，避免 stop 后 timer 已死、或重复 start 时叠加
    private func startTickTimer() {
        tickTimer?.invalidate()
        tickTimer = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self, let ks = self.ksPlayer else { return }
                if ks.currentPlaybackTime.isFinite { self.currentTime = ks.currentPlaybackTime }
                if ks.duration.isFinite, ks.duration > 0 { self.duration = ks.duration }
                self.checkAutoSkip()
                self.hideTick()
            }
        }
    }

    // deinit 是非隔离上下文，不能调用 @MainActor 的 stop()；离开页面时 onDisappear 已调用 stop()

    func start(file: DownloadedFile, siblings: [DownloadedFile]) {
        self.siblings = siblings
        currentIndex = siblings.firstIndex(of: file) ?? 0
        playCurrent()
    }

    private func playCurrent() {
        guard siblings.indices.contains(currentIndex) else { return }
        let file = siblings[currentIndex]
        let url = file.url
        currentName = file.name
        animeName = file.animeName
        loadSkipSettings()
        didSkipIntro = false
        didSkipOutro = false
        currentTime = 0
        duration = 0
        errorText = nil
        controlsVisible = true
        lastInteraction = Date()
        // 先停旧实例再建新的，避免重复进入时两个播放器叠加出声；回调/timer 一并重装
        ksPlayer?.pause()
        ksPlayer?.shutdown()
        ksPlayer = nil
        containerView.subviews.forEach { $0.removeFromSuperview() }
        installDelegateCallbacks()
        startTickTimer()
        let options = KSOptions()
        options.hardwareDecode = true
        options.asynchronousDecompression = true
        options.preferredForwardBufferDuration = 5
        options.maxBufferDuration = 60
        // 跳片头直接从片头结束位置起播（startPlayTime 在解码前定位），
        // 不再先播片头再 seek——seek 会清空画面等关键帧，出现一段黑屏
        if skipIntroEnd > 1 {
            options.startPlayTime = skipIntroEnd
            currentTime = skipIntroEnd
            didSkipIntro = true
            showSkipToast("已跳过片头")
        }
        // 非精确 seek：落到附近关键帧即可，出画更快（默认已是 false，写明防版本变更）
        options.isAccurateSeek = false
        let ks = KSMEPlayer(url: url, options: options)
        ks.delegate = ksDelegate
        ks.contentMode = aspectMode.contentMode
        ksPlayer = ks
        if let v = ks.view {
            v.translatesAutoresizingMaskIntoConstraints = false
            containerView.addSubview(v)
            NSLayoutConstraint.activate([
                v.topAnchor.constraint(equalTo: containerView.topAnchor),
                v.bottomAnchor.constraint(equalTo: containerView.bottomAnchor),
                v.leadingAnchor.constraint(equalTo: containerView.leadingAnchor),
                v.trailingAnchor.constraint(equalTo: containerView.trailingAnchor),
            ])
        }
        ks.prepareToPlay()
        ks.play()
        isPlaying = true
    }

    func stop() {
        tickTimer?.invalidate()
        // 先断回调再 shutdown，已排队的 finish 不会在退出后误改状态
        ksDelegate.onFinish = nil
        ksDelegate.onReady = nil
        ksPlayer?.pause()
        ksPlayer?.shutdown()
        ksPlayer = nil
        isPlaying = false
    }

    func togglePlay() {
        if isPlaying { ksPlayer?.pause() } else {
            ksPlayer?.playbackRate = Float(speed)
            ksPlayer?.play()
        }
        isPlaying.toggle()
        bumpInteraction()
        if !isPlaying { controlsVisible = true }
    }

    // MARK: 控制条自动隐藏（与在线播放一致：播放中无操作约 3 秒淡出，点屏幕唤出）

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

    private func hideTick() {
        guard isPlaying, controlsVisible else { return }
        if Date().timeIntervalSince(lastInteraction) > 3 {
            withAnimation(.easeInOut(duration: 0.2)) { controlsVisible = false }
        }
    }

    // MARK: 跳过片头片尾（与在线共用 skipSettingsByAnime.v1）

    private static let skipStoreKey = "skipSettingsByAnime.v1"

    /// 在线按 animeId 存、离线只有剧名：先用收藏/历史按剧名对出 animeId，
    /// 对不上就用 name:剧名 键（在线保存时也同步写这个键，两边互通）
    private func skipKeys() -> [String] {
        var keys = ["name:" + animeName]
        let defaults = UserDefaults.standard
        if let data = defaults.data(forKey: "anime.history.v1"),
           let list = try? JSONDecoder().decode([WatchRecord].self, from: data),
           let hit = list.first(where: { $0.name == animeName }) {
            keys.insert(hit.animeId, at: 0)
        } else if let data = defaults.data(forKey: "anime.favorites.v1"),
                  let list = try? JSONDecoder().decode([FavAnime].self, from: data),
                  let hit = list.first(where: { $0.name == animeName }) {
            keys.insert(hit.id, at: 0)
        }
        return keys
    }

    private func loadSkipSettings() {
        let dict = UserDefaults.standard.dictionary(forKey: Self.skipStoreKey) as? [String: [Double]] ?? [:]
        var v: [Double] = []
        for key in skipKeys() {
            if let hit = dict[key] { v = hit; break }
        }
        skipIntroEnd = v.count > 0 ? v[0] : 0
        skipOutroSeconds = v.count > 1 ? v[1] : 0
    }

    private func saveSkipSettings() {
        var dict = UserDefaults.standard.dictionary(forKey: Self.skipStoreKey) as? [String: [Double]] ?? [:]
        for key in skipKeys() {
            if skipIntroEnd <= 0 && skipOutroSeconds <= 0 {
                dict.removeValue(forKey: key)
            } else {
                dict[key] = [skipIntroEnd, skipOutroSeconds]
            }
        }
        UserDefaults.standard.set(dict, forKey: Self.skipStoreKey)
        NotificationCenter.default.post(name: Notification.Name("AnimeSkipSettingsChanged"), object: nil)
    }

    func setIntroEndHere() {
        guard currentTime > 1 else { showSkipToast("先拖到片头结束处再点"); return }
        skipIntroEnd = currentTime
        didSkipIntro = true
        saveSkipSettings()
        showSkipToast("已记住：本剧片头跳到 \(Self.timeText(currentTime))")
    }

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
        let total = max(Int(seconds), 0)
        return String(format: "%d:%02d", total / 60, total % 60)
    }

    private func checkAutoSkip() {
        guard duration > 0, isPlaying else { return }
        if !didSkipIntro, skipIntroEnd > 1 {
            didSkipIntro = true
            if currentTime < skipIntroEnd {
                seek(to: skipIntroEnd)
                showSkipToast("已跳过片头")
                return
            }
        }
        if !didSkipOutro, skipOutroSeconds > 0,
           duration > skipOutroSeconds + 60,
           currentTime >= duration - skipOutroSeconds,
           currentTime < duration - 1 {
            didSkipOutro = true
            if currentIndex + 1 < siblings.count {
                showSkipToast("已跳过片尾，播放下一集")
                currentIndex += 1
                playCurrent()
            } else {
                // 离线列表里没有下一集就停在片尾开始处
                ksPlayer?.pause()
                isPlaying = false
                controlsVisible = true
                showSkipToast("已跳过片尾（没有下一集）")
            }
        }
    }

    func seek(to value: Double) {
        // KSPlayer seek 后状态停在 .seeking，完成后按意图恢复播放
        let resumePlay = isPlaying
        ksPlayer?.seek(time: min(max(value, 0), max(duration, 0))) { [weak self] _ in
            Task { @MainActor in
                guard let self, resumePlay else { return }
                self.ksPlayer?.play()
                self.isPlaying = true
            }
        }
        currentTime = value
    }

    func setSpeed(_ value: Double) {
        speed = value
        ksPlayer?.playbackRate = Float(value)
    }

    /// 切换画面比例：适应 → 铺满 → 拉伸，与在线播放共用同一份记忆
    /// 本类是 @MainActor，contentMode 可直接赋值
    func cycleAspectMode() {
        aspectMode = aspectMode.next
        aspectMode.save()
        ksPlayer?.contentMode = aspectMode.contentMode
    }
}

struct AnimeLocalPlayerView: View {
    let file: DownloadedFile
    var siblings: [DownloadedFile] = []
    @StateObject private var vm = AnimeLocalPlayerViewModel()
    @Environment(\.dismiss) private var dismiss
    @State private var scrubbing = false
    @State private var scrubValue: Double = 0

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            LocalPlayerContainer(view: vm.containerView)
                .ignoresSafeArea()
            // 点击切控制条 + 滑动手势（横滑快进快退、左亮度右音量，与在线一致）
            PlayerGestureOverlay(currentTime: vm.currentTime,
                                 duration: vm.duration,
                                 onTap: { vm.toggleControls() },
                                 onSeek: { vm.seek(to: $0) },
                                 onInteraction: { vm.noteInteraction() })
                .ignoresSafeArea()
            VStack {
                HStack {
                    Button {
                        vm.stop()
                        dismiss()
                    } label: {
                        Image(systemName: "chevron.down")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 38, height: 38)
                            .background(Color.white.opacity(0.14), in: Circle())
                    }
                    Text(vm.currentName.isEmpty ? file.name : vm.currentName)
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    Spacer()
                }
                Spacer()
                if let err = vm.errorText {
                    Text(err)
                        .font(.system(size: 13))
                        .foregroundStyle(.white)
                        .padding(12)
                        .background(Color.white.opacity(0.14), in: RoundedRectangle(cornerRadius: 12))
                }
                HStack(spacing: 14) {
                    Button { vm.togglePlay() } label: {
                        Image(systemName: vm.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 20, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 44, height: 44)
                    }
                    Text(timeText(scrubbing ? scrubValue : vm.currentTime))
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundStyle(.white.opacity(0.85))
                    Slider(value: Binding(
                        get: { scrubbing ? scrubValue : vm.currentTime },
                        set: { scrubValue = $0 }
                    ), in: 0...max(vm.duration, 1)) { editing in
                        scrubbing = editing
                        vm.bumpInteraction()
                        if !editing { vm.seek(to: scrubValue) }
                    }
                    .tint(AnimeColor.green)
                    Text(timeText(vm.duration))
                        .font(.system(size: 12, design: .monospaced))
                        .foregroundStyle(.white.opacity(0.85))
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
                        Text(vm.skipIntroEnd > 0 || vm.skipOutroSeconds > 0 ? "跳过✓" : "跳过")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 10)
                            .frame(height: 34)
                            .background(Color.white.opacity(0.14), in: Capsule())
                    }
                    Menu {
                        ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 2.0], id: \.self) { s in
                            Button("\(s == 1.0 ? "1x" : String(format: "%gx", s))") {
                                vm.setSpeed(s)
                                vm.bumpInteraction()
                            }
                        }
                    } label: {
                        Text(vm.speed == 1.0 ? "1x" : String(format: "%gx", vm.speed))
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 10)
                            .frame(height: 34)
                            .background(Color.white.opacity(0.14), in: Capsule())
                    }
                    Button {
                        vm.cycleAspectMode()
                        vm.bumpInteraction()
                    } label: {
                        Image(systemName: vm.aspectMode.icon)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 38, height: 34)
                            .background(Color.white.opacity(0.14), in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("画面比例：\(vm.aspectMode.label)")
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 18)
            }
            .opacity(vm.controlsVisible ? 1 : 0)
            .animation(.easeInOut(duration: 0.2), value: vm.controlsVisible)
            .allowsHitTesting(vm.controlsVisible)
            if let toast = vm.skipToast {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(Color.black.opacity(0.55), in: Capsule())
                        .padding(.bottom, 84)
                }
                .allowsHitTesting(false)
            }
        }
        .onAppear { vm.start(file: file, siblings: siblings.isEmpty ? [file] : siblings) }
        .onDisappear { vm.stop() }
    }

    private func timeText(_ seconds: Double) -> String {
        let total = max(Int(seconds), 0)
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

struct LocalPlayerContainer: UIViewRepresentable {
    let view: UIView
    func makeUIView(context: Context) -> UIView { view }
    func updateUIView(_ uiView: UIView, context: Context) {}
}


// MARK: - 自有更新通道（只查自己仓库 Xiasiyu123/toolbox 的 latest）

struct AnimeUpdateInfo: Identifiable {
    let id = UUID()
    let updatedAt: Date
    let downloadURL: URL
    var notes: String = ""
    var version: String = ""
    var versionText: String { version.isEmpty ? "" : " \(version)" }

    var updatedText: String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "zh_CN")
        f.dateFormat = "yyyy-MM-dd HH:mm"
        return f.string(from: updatedAt)
    }
}

enum AnimeUpdateChecker {
    /// 本机构建时间：CFBundleVersion 为编译时 UTC 时间戳 yyyyMMddHHmm
    static var buildDate: Date? {
        guard let raw = Bundle.main.infoDictionary?["CFBundleVersion"] as? String else { return nil }
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyyMMddHHmm"
        return f.date(from: raw)
    }

    private static var assetName: String {
        #if targetEnvironment(macCatalyst)
        return "zhuigeman-Mac.dmg"
        #else
        return "zhuigeman-iOS.ipa"
        #endif
    }

    /// 更新信息多通道: 国内直连 api.github.com 不稳(限流/被墙),
    /// 先走国内可达的 CDN 镜像读 update-notes.json(含构建时间+下载地址+说明),
    /// 都不通再走 GitHub API, 最后 gh-proxy 镜像。任一成功即用。
    private static let notesChannels = [
        "https://gh-proxy.com/https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://gh-proxy.org/https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://raw.githubusercontent.com/Xiasiyu123/toolbox/main/update-notes.json",
        "https://cdn.jsdelivr.net/gh/Xiasiyu123/toolbox@main/update-notes.json",
        "https://cdn.statically.io/gh/Xiasiyu123/toolbox/main/update-notes.json",
    ]

    private static func fetchData(_ urlString: String, timeout: TimeInterval = 8) async -> Data? {
        guard let url = URL(string: urlString) else { return nil }
        var req = URLRequest(url: url)
        req.cachePolicy = .reloadIgnoringLocalCacheData
        req.setValue("zhuigeman", forHTTPHeaderField: "User-Agent")
        req.timeoutInterval = timeout
        guard let (data, response) = try? await URLSession.shared.data(for: req),
              let http = response as? HTTPURLResponse,
              (200..<300).contains(http.statusCode) else { return nil }
        return data
    }

    /// 国内外通道并行竞速读 update-notes.json 的 zhuigeman 段，
    /// 谁先返回带 updatedAt 的新版用谁，不再依次排队等慢通道。
    private static func fetchNotesSection() async -> [String: Any]? {
        await withTaskGroup(of: [String: Any]?.self) { group in
            for channel in notesChannels {
                group.addTask {
                    guard let data = await fetchData(channel, timeout: 6),
                          let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                          let section = obj["zhuigeman"] as? [String: Any],
                          section["updatedAt"] is String else { return nil }
                    return section
                }
            }
            for await result in group {
                if let result {
                    group.cancelAll()
                    return result
                }
            }
            return nil
        }
    }

    /// 有新版返回信息，无新版返回 nil；所有通道都失败抛错
    static func check() async throws -> AnimeUpdateInfo? {
        // 通道一: update-notes.json 镜像(jsdelivr/statically/raw/gh-proxy)
        if let section = await fetchNotesSection(),
           let updatedRaw = section["updatedAt"] as? String,
           let updatedAt = ISO8601DateFormatter().date(from: updatedRaw),
           let downloads = section["downloads"] as? [String: Any] {
            #if targetEnvironment(macCatalyst)
            let urlRaw = downloads["mac"] as? String
            #else
            let urlRaw = downloads["ios"] as? String
            #endif
            if let urlRaw, let url = URL(string: urlRaw) {
                if let build = buildDate, updatedAt <= build.addingTimeInterval(3600) {
                    return nil
                }
                return AnimeUpdateInfo(updatedAt: updatedAt, downloadURL: await fastestDownloadURL(url),
                                       notes: section["notes"] as? String ?? "", version: section["version"] as? String ?? "")
            }
        }
        // 通道二: GitHub API 查 latest Release 附件
        let api = "https://api.github.com/repos/Xiasiyu123/toolbox/releases/tags/latest"
        if let data = await fetchData(api, timeout: 10),
           let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let assets = obj["assets"] as? [[String: Any]],
           let asset = assets.first(where: { ($0["name"] as? String) == assetName }),
           let updatedRaw = asset["updated_at"] as? String,
           let updatedAt = ISO8601DateFormatter().date(from: updatedRaw),
           let urlRaw = asset["browser_download_url"] as? String,
           let url = URL(string: urlRaw) {
            if let build = buildDate, updatedAt <= build.addingTimeInterval(3600) {
                return nil
            }
            let sec = await fetchNotesSection()
            return AnimeUpdateInfo(updatedAt: updatedAt, downloadURL: await fastestDownloadURL(url), notes: sec?["notes"] as? String ?? "", version: sec?["version"] as? String ?? "")
        }
        throw AnimeError.message("连不上更新服务器")
    }


    /// 更新下载多通道竞速：镜像+直连同时测速（Range 拉前 256KB），
    /// 谁先完成用谁，避免单通道排队卡慢镜像（Kan 2026-12-21 长期规则）。
    static func fastestDownloadURL(_ url: URL) async -> URL {
        let raw = url.absoluteString
        let direct = raw
            .replacingOccurrences(of: "https://gh-proxy.com/", with: "")
            .replacingOccurrences(of: "https://gh-proxy.org/", with: "")
            .replacingOccurrences(of: "https://ghfast.top/", with: "")
        let candidates = [
            "https://gh-proxy.com/" + direct,
            "https://gh-proxy.org/" + direct,
            direct,
        ].compactMap(URL.init(string:))
        return await withTaskGroup(of: URL?.self) { group in
            for candidate in candidates {
                group.addTask {
                    var req = URLRequest(url: candidate)
                    req.setValue("bytes=0-262143", forHTTPHeaderField: "Range")
                    req.timeoutInterval = 15
                    guard let (data, response) = try? await URLSession.shared.data(for: req),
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

    /// 不再提醒此版本（下个新版 updatedAt 不同会再弹）
    static func dismiss(_ info: AnimeUpdateInfo) {
        UserDefaults.standard.set(info.updatedAt.timeIntervalSince1970,
                                  forKey: "anime.update.dismissedVersion")
    }

    /// 启动自动检查：每天首次打开查一次，只有有新版才返回（没更新不弹）
    static func autoCheck() async -> AnimeUpdateInfo? {
        let key = "anime.update.lastAutoCheckDay"
        let day = DateFormatter()
        day.locale = Locale(identifier: "en_US_POSIX")
        day.dateFormat = "yyyy-MM-dd"
        let today = day.string(from: Date())
        if UserDefaults.standard.string(forKey: key) == today { return nil }
        UserDefaults.standard.set(today, forKey: key)
        guard let info = try? await check() else { return nil }
        let dismissed = UserDefaults.standard.double(forKey: "anime.update.dismissedVersion")
        if dismissed == info.updatedAt.timeIntervalSince1970 { return nil }
        return info
    }
}
