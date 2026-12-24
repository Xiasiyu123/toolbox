import SwiftUI

// MARK: - 首页

struct AnimeHomeView: View {
    @State private var channels: [AnimeChannel] = []
    @State private var selectedChannelID: String = ""
    @State private var filters = AnimeFilters()
    @State private var items: [AnimeItem] = []
    @State private var page = 1
    @State private var total = 0
    @State private var loading = false
    @State private var loadingMore = false
    @State private var errorText: String?
    @State private var initialized = false
    @State private var showSearch = false

    private let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    private var selectedChannel: AnimeChannel? {
        channels.first { $0.id == selectedChannelID }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                AnimeBackground()
                ScrollView(showsIndicators: false) {
                    LazyVStack(spacing: 12) {
                        header
                        channelBar
                        if selectedChannel != nil { filterBar }
                        content
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 120)
                }
                .refreshable { await reload() }
            }
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: AnimeItem.self) { item in
                AnimeDetailView(item: item)
            }
            .fullScreenCover(isPresented: $showSearch) {
                NavigationStack {
                    AnimeSearchView(onClose: { showSearch = false })
                        .navigationDestination(for: AnimeItem.self) { item in
                            AnimeDetailView(item: item)
                        }
                }
            }
        }
        .task {
            if !initialized {
                initialized = true
                await initialLoad()
            }
        }
    }

    private var header: some View {
        HStack(alignment: .center, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                Text("追个漫")
                    .font(.system(size: 26, weight: .heavy))
                    .foregroundStyle(Color.primary)
                Text("日漫 · 国漫 · 剧场版 · 在线高清播放")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.45))
            }
            Spacer(minLength: 0)
            Button {
                showSearch = true
            } label: {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(AnimeColor.blue)
                    .frame(width: 38, height: 38)
                    .background(AnimeColor.blue.opacity(0.12), in: Circle())
            }
            .buttonStyle(.plain)
        }
        .padding(.top, 4)
    }

    private var channelBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(channels) { ch in
                    let active = ch.id == selectedChannelID
                    Button {
                        guard !active else { return }
                        selectedChannelID = ch.id
                        filters = AnimeFilters()
                        Task { await reload() }
                    } label: {
                        Text(ch.name)
                            .font(.system(size: 13.5, weight: active ? .semibold : .medium))
                            .foregroundStyle(active ? .white : Color.primary.opacity(0.72))
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(active ? AnimeColor.blue : Color.primary.opacity(0.06), in: Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.vertical, 2)
        }
    }

    private var filterBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                filterMenu(title: "类型", current: filters.type, options: selectedChannel?.types ?? []) { value in
                    filters.type = value
                    Task { await reload() }
                }
                filterMenu(title: "地区", current: filters.area, options: selectedChannel?.areas ?? []) { value in
                    filters.area = value
                    Task { await reload() }
                }
                filterMenu(title: "年份", current: filters.year, options: selectedChannel?.years ?? []) { value in
                    filters.year = value
                    Task { await reload() }
                }
                Menu {
                    Button("综合") { setSort("default") }
                    Button("最新") { setSort("time") }
                    Button("最热") { setSort("hits") }
                    Button("评分") { setSort("score") }
                } label: {
                    filterChip(text: sortTitle(filters.sort), active: filters.sort != "default")
                }
            }
            .padding(.vertical, 2)
        }
    }

    private func setSort(_ value: String) {
        filters.sort = value
        Task { await reload() }
    }

    private func sortTitle(_ value: String) -> String {
        switch value {
        case "time": return "最新"
        case "hits": return "最热"
        case "score": return "评分"
        default: return "综合"
        }
    }

    private func filterMenu(title: String, current: String, options: [String], onSelect: @escaping (String) -> Void) -> some View {
        Menu {
            Button("全部") { onSelect("") }
            ForEach(options.prefix(60), id: \.self) { option in
                Button(option) { onSelect(option) }
            }
        } label: {
            filterChip(text: current.isEmpty ? title : current, active: !current.isEmpty)
        }
    }

    private func filterChip(text: String, active: Bool) -> some View {
        HStack(spacing: 4) {
            Text(text)
                .font(.system(size: 12.5, weight: active ? .semibold : .medium))
            Image(systemName: "chevron.down")
                .font(.system(size: 8, weight: .bold))
        }
        .foregroundStyle(active ? AnimeColor.blue : Color.primary.opacity(0.6))
        .padding(.horizontal, 11)
        .padding(.vertical, 7)
        .background(active ? AnimeColor.blue.opacity(0.12) : Color.primary.opacity(0.055), in: Capsule())
    }

    @ViewBuilder
    private var content: some View {
        if let errorText, items.isEmpty {
            VStack(spacing: 12) {
                Image(systemName: "wifi.exclamationmark")
                    .font(.system(size: 34, weight: .light))
                    .foregroundStyle(Color.primary.opacity(0.3))
                Text(errorText)
                    .font(.system(size: 13))
                    .foregroundStyle(Color.primary.opacity(0.6))
                    .multilineTextAlignment(.center)
                AnimeMainButton(title: "重新加载", icon: "arrow.clockwise") {
                    Task { await reload() }
                }
                .frame(width: 150)
            }
            .padding(.top, 60)
        } else if loading && items.isEmpty {
            VStack(spacing: 12) {
                ProgressView()
                Text("正在加载…")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.45))
            }
            .padding(.top, 70)
        } else if items.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "film")
                    .font(.system(size: 34, weight: .light))
                    .foregroundStyle(Color.primary.opacity(0.25))
                Text("这个分类暂时没有内容")
                    .font(.system(size: 13))
                    .foregroundStyle(Color.primary.opacity(0.45))
            }
            .padding(.top, 60)
        } else {
            LazyVGrid(columns: columns, spacing: 14) {
                ForEach(items) { item in
                    NavigationLink(value: item) {
                        AnimeGridCard(item: item)
                    }
                    .buttonStyle(.plain)
                    .onAppear {
                        if item.id == items.last?.id { loadMoreIfNeeded() }
                    }
                }
            }

            if loadingMore {
                ProgressView().padding(.vertical, 12)
            } else if items.count >= total && total > 0 {
                Text("已经到底啦 · 共 \(total) 部")
                    .font(.system(size: 11.5))
                    .foregroundStyle(Color.primary.opacity(0.35))
                    .padding(.vertical, 10)
            }
        }
    }

    // MARK: 数据

    private func initialLoad() async {
        await MainActor.run { loading = true; errorText = nil }
        do {
            let list = try await AnimeAPI.channels()
            await MainActor.run {
                channels = list
                if selectedChannelID.isEmpty { selectedChannelID = list.first?.id ?? "" }
            }
            if selectedChannelID.isEmpty {
                await MainActor.run { loading = false; errorText = "没有获取到分类" }
                return
            }
            await reload()
        } catch {
            await MainActor.run {
                loading = false
                errorText = error.localizedDescription
            }
        }
    }

    private func reload() async {
        let channel = selectedChannelID
        guard !channel.isEmpty else { return }
        await MainActor.run { loading = true; errorText = nil }
        do {
            let result = try await AnimeAPI.videos(channel: channel, page: 1, filters: filters)
            await MainActor.run {
                items = result.items
                total = result.total
                page = 1
                loading = false
                errorText = nil
            }
        } catch {
            await MainActor.run {
                loading = false
                errorText = error.localizedDescription
            }
        }
    }

    private func loadMoreIfNeeded() {
        guard !loadingMore, !loading, items.count < total else { return }
        loadingMore = true
        let channel = selectedChannelID
        let nextPage = page + 1
        let currentFilters = filters
        Task {
            do {
                let result = try await AnimeAPI.videos(channel: channel, page: nextPage, filters: currentFilters)
                await MainActor.run {
                    let existing = Set(items.map { $0.id })
                    let fresh = result.items.filter { !existing.contains($0.id) }
                    items.append(contentsOf: fresh)
                    total = max(total, result.total)
                    page = nextPage
                    loadingMore = false
                    if fresh.isEmpty { total = items.count }
                }
            } catch {
                await MainActor.run { loadingMore = false }
            }
        }
    }
}

// MARK: - 卡片

struct AnimeGridCard: View {
    let item: AnimeItem

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ZStack(alignment: .topTrailing) {
                AnimeImage(urlString: item.pic, corner: 11)
                    .aspectRatio(3.0 / 4.0, contentMode: .fit)
                if !item.remark.isEmpty {
                    Text(item.remark)
                        .font(.system(size: 9, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .background(Color.black.opacity(0.6), in: Capsule())
                        .padding(5)
                }
            }
            Text(item.name)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Color.primary.opacity(0.92))
                .lineLimit(2)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                .frame(height: 30, alignment: .top)
            HStack(spacing: 4) {
                if !item.year.isEmpty { Text(item.year) }
                if !item.year.isEmpty && !item.area.isEmpty { Text("·") }
                if !item.area.isEmpty { Text(item.area) }
            }
            .font(.system(size: 9.5))
            .foregroundStyle(Color.primary.opacity(0.4))
            .lineLimit(1)
        }
        .contentShape(Rectangle())
    }
}

// MARK: - 搜索

struct AnimeSearchView: View {
    var onClose: () -> Void = {}
    @State private var query = ""
    @State private var results: [AnimeItem] = []
    @State private var page = 1
    @State private var loading = false
    @State private var loadingMore = false
    @State private var searched = false
    @State private var errorText: String?
    @State private var history: [String] = UserDefaults.standard.stringArray(forKey: "anime.searchHistory.v1") ?? []

    private let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        ZStack {
            AnimeBackground()
            ScrollView(showsIndicators: false) {
                LazyVStack(spacing: 12) {
                    searchBar
                    content
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 60)
            }
        }
        .navigationTitle("搜索")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button { onClose() } label: {
                    Image(systemName: "xmark")
                        .font(.system(size: 14, weight: .semibold))
                }
            }
        }
    }

    private var searchBar: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(AnimeColor.blue)
            TextField("搜索动漫名称", text: $query)
                .font(.system(size: 14))
                .foregroundStyle(Color.primary)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .onSubmit { startSearch() }
            if !query.isEmpty {
                Button {
                    query = ""
                    results = []
                    searched = false
                    errorText = nil
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(Color.primary.opacity(0.3))
                }
                .buttonStyle(.plain)
            }
            Button {
                startSearch()
            } label: {
                Text("搜索")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(AnimeColor.blue, in: Capsule())
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
        }
    }

    @ViewBuilder
    private var content: some View {
        if loading {
            VStack(spacing: 12) {
                ProgressView()
                Text("正在搜索…")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.45))
            }
            .padding(.top, 70)
        } else if let errorText {
            VStack(spacing: 12) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .font(.system(size: 28))
                    .foregroundStyle(AnimeColor.orange)
                Text(errorText)
                    .font(.system(size: 13))
                    .foregroundStyle(Color.primary.opacity(0.6))
                    .multilineTextAlignment(.center)
                AnimeMainButton(title: "重试", icon: "arrow.clockwise") { startSearch() }
                    .frame(width: 130)
            }
            .padding(.top, 50)
        } else if !searched {
            if history.isEmpty {
                VStack(spacing: 8) {
                    Image(systemName: "sparkle.magnifyingglass")
                        .font(.system(size: 36, weight: .light))
                        .foregroundStyle(Color.primary.opacity(0.28))
                    Text("输入片名开始搜索，比如「进击的巨人」")
                        .font(.system(size: 13))
                        .foregroundStyle(Color.primary.opacity(0.45))
                }
                .padding(.top, 70)
            } else {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text("搜索记录")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(Color.primary.opacity(0.85))
                        Spacer()
                        Button("清空") {
                            history = []
                            UserDefaults.standard.removeObject(forKey: "anime.searchHistory.v1")
                        }
                        .font(.system(size: 12.5))
                        .foregroundStyle(Color.primary.opacity(0.45))
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], alignment: .leading, spacing: 8) {
                        ForEach(history, id: \.self) { term in
                            Button {
                                query = term
                                startSearch()
                            } label: {
                                Text(term)
                                    .font(.system(size: 12.5))
                                    .foregroundStyle(Color.primary.opacity(0.75))
                                    .lineLimit(1)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 7)
                                    .frame(maxWidth: .infinity)
                                    .background(Color.primary.opacity(0.055), in: Capsule())
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                Button(role: .destructive) {
                                    history.removeAll { $0 == term }
                                    UserDefaults.standard.set(history, forKey: "anime.searchHistory.v1")
                                } label: { Label("删除这条", systemImage: "trash") }
                            }
                        }
                    }
                }
                .padding(.top, 6)
            }
        } else if results.isEmpty {
            VStack(spacing: 8) {
                Image(systemName: "film")
                    .font(.system(size: 34, weight: .light))
                    .foregroundStyle(Color.primary.opacity(0.25))
                Text("没有找到相关动漫")
                    .font(.system(size: 13))
                    .foregroundStyle(Color.primary.opacity(0.45))
            }
            .padding(.top, 70)
        } else {
            LazyVGrid(columns: columns, spacing: 14) {
                ForEach(results) { item in
                    NavigationLink(value: item) {
                        AnimeGridCard(item: item)
                    }
                    .buttonStyle(.plain)
                    .onAppear {
                        if item.id == results.last?.id { loadMore() }
                    }
                }
            }
            if loadingMore {
                ProgressView().padding(.vertical, 10)
            }
        }
    }

    private func startSearch() {
        let key = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { return }
        history.removeAll { $0 == key }
        history.insert(key, at: 0)
        if history.count > 20 { history = Array(history.prefix(20)) }
        UserDefaults.standard.set(history, forKey: "anime.searchHistory.v1")
        hideKeyboard()
        loading = true
        searched = true
        errorText = nil
        page = 1
        Task {
            do {
                let list = try await AnimeAPI.search(key: key, page: 1)
                await MainActor.run {
                    results = list
                    loading = false
                }
            } catch {
                await MainActor.run {
                    loading = false
                    results = []
                    errorText = error.localizedDescription
                }
            }
        }
    }

    private func loadMore() {
        guard !loadingMore, !loading else { return }
        let key = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { return }
        loadingMore = true
        let nextPage = page + 1
        Task {
            do {
                let list = try await AnimeAPI.search(key: key, page: nextPage)
                await MainActor.run {
                    let existing = Set(results.map { $0.id })
                    let fresh = list.filter { !existing.contains($0.id) }
                    results.append(contentsOf: fresh)
                    page = nextPage
                    loadingMore = false
                    if fresh.isEmpty { loadingMore = false }
                }
            } catch {
                await MainActor.run { loadingMore = false }
            }
        }
    }

    private func hideKeyboard() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }
}
