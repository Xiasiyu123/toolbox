import SwiftUI

struct AnimeDetailView: View {
    let item: AnimeItem
    var autoResume: Bool = false

    @EnvironmentObject private var library: AnimeLibrary
    @EnvironmentObject private var toast: AnimeToastCenter

    @State private var detail: AnimeDetail?
    @State private var sources: [AnimeSource] = []
    @State private var sourceIndex = 0
    @State private var loading = true
    @State private var buildingSources = false
    @State private var errorText: String?
    @State private var expanded = false
    @State private var playRequest: PlayRequest?
    @State private var didAutoResume = false
    @State private var showBatchDownload = false

    private let epColumns = [GridItem(.adaptive(minimum: 78), spacing: 8)]

    private var isFav: Bool { library.isFavorite(item.id) }
    private var history: WatchRecord? { library.record(for: item.id) }
    private var currentSource: AnimeSource? {
        sources.indices.contains(sourceIndex) ? sources[sourceIndex] : nil
    }

    var body: some View {
        ZStack {
            detailBackground
            ScrollView(showsIndicators: false) {
                LazyVStack(spacing: 14) {
                    if loading && detail == nil {
                        VStack(spacing: 12) {
                            ProgressView()
                            Text("正在加载详情…")
                                .font(.system(size: 12))
                                .foregroundStyle(Color.primary.opacity(0.45))
                        }
                        .padding(.top, 90)
                    } else if let errorText, detail == nil {
                        VStack(spacing: 12) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .font(.system(size: 30))
                                .foregroundStyle(AnimeColor.orange)
                            Text(errorText)
                                .font(.system(size: 13))
                                .foregroundStyle(Color.primary.opacity(0.6))
                                .multilineTextAlignment(.center)
                            AnimeMainButton(title: "重试", icon: "arrow.clockwise") {
                                Task { await load() }
                            }
                            .frame(width: 130)
                        }
                        .padding(.top, 80)
                    } else if let detail {
                        headerCard(detail)
                        actionRow(detail)
                        sourceSection
                        episodeSection
                        synopsisCard(detail)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 50)
            }
        }
        .navigationTitle(detail?.name ?? item.name)
        .navigationBarTitleDisplayMode(.inline)
        .fullScreenCover(item: $playRequest) { req in
            AnimePlayerView(request: req)
                .environmentObject(library)
        }
        .sheet(isPresented: $showBatchDownload) {
            if let detail, let source = currentSource {
                AnimeBatchDownloadView(animeId: item.id, animeName: detail.name, source: source)
            }
        }
        .task {
            if detail == nil { await load() }
        }
    }

    // MARK: 海报模糊背景

    @ViewBuilder
    private var detailBackground: some View {
        let poster = detail?.pic ?? item.pic
        if !poster.isEmpty {
            GeometryReader { geo in
                AnimeImage(urlString: poster, corner: 0)
                    .frame(width: geo.size.width, height: geo.size.height)
                    .clipped()
                    .blur(radius: 46)
                    .overlay(Color(uiColor: .systemBackground).opacity(0.62))
                    .overlay(
                        LinearGradient(colors: [Color(uiColor: .systemBackground).opacity(0.35), Color(uiColor: .systemBackground).opacity(0.92)],
                                       startPoint: .top, endPoint: .bottom)
                    )
                    .clipped()
            }
            .ignoresSafeArea()
            .animation(.easeInOut(duration: 0.35), value: poster)
        } else {
            AnimeBackground()
        }
    }

    // MARK: 头部卡片

    private func headerCard(_ d: AnimeDetail) -> some View {
        HStack(alignment: .top, spacing: 14) {
            AnimeImage(urlString: d.pic.isEmpty ? item.pic : d.pic, corner: 14)
                .frame(width: 108, height: 150)
                .shadow(color: Color.black.opacity(0.18), radius: 12, x: 0, y: 6)

            VStack(alignment: .leading, spacing: 8) {
                Text(d.name)
                    .font(.system(size: 19, weight: .bold))
                    .foregroundStyle(Color.primary)
                    .lineLimit(3)

                HStack(spacing: 6) {
                    if !d.year.isEmpty { AnimeTag(text: d.year, color: AnimeColor.purple) }
                    if !d.area.isEmpty { AnimeTag(text: d.area, color: AnimeColor.green) }
                    if !d.remark.isEmpty { AnimeTag(text: d.remark, color: AnimeColor.orange) }
                }

                if !d.director.isEmpty {
                    Text("导演：\(d.director)")
                        .font(.system(size: 11.5))
                        .foregroundStyle(Color.primary.opacity(0.5))
                        .lineLimit(1)
                }
                if !d.actor.isEmpty {
                    Text("声优：\(d.actor)")
                        .font(.system(size: 11.5))
                        .foregroundStyle(Color.primary.opacity(0.5))
                        .lineLimit(2)
                }
                if let rec = history {
                    Text("看到 \(episodeName(rec.episode)) · \(rec.residualText)")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(AnimeColor.blue)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 0)
        }
        .animeCard(padding: 12, corner: 20)
    }

    private func actionRow(_ d: AnimeDetail) -> some View {
        HStack(spacing: 10) {
            Button {
                library.toggleFavorite(item)
                toast.show(isFav ? "已取消收藏" : "已加入收藏")
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: isFav ? "heart.fill" : "heart")
                        .font(.system(size: 14, weight: .semibold))
                    Text(isFav ? "已收藏" : "收藏")
                        .font(.system(size: 14, weight: .semibold))
                }
                .foregroundStyle(isFav ? AnimeColor.pink : Color.primary.opacity(0.75))
                .padding(.horizontal, 16)
                .frame(height: 44)
                .background((isFav ? AnimeColor.pink.opacity(0.12) : Color.primary.opacity(0.07)),
                            in: Capsule())
            }
            .buttonStyle(.plain)

            if let rec = history {
                AnimeMainButton(title: "继续观看 \(episodeName(rec.episode)) · \(shortTime(rec.position))",
                                icon: "play.fill",
                                enabled: !sources.isEmpty) {
                    let idx = sources.firstIndex { $0.play == rec.play && $0.quality == rec.quality } ?? sourceIndex
                    startPlay(sourceIndex: idx, episode: rec.episode)
                }
            } else {
                AnimeMainButton(title: "立即播放", icon: "play.fill", enabled: !sources.isEmpty) {
                    startPlay(sourceIndex: sourceIndex, episode: 0)
                }
            }
        }
    }

    // MARK: 播放线路

    private var sourceSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "rectangle.stack.fill")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(AnimeColor.blue)
                Text("播放线路")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.primary.opacity(0.8))
                if buildingSources {
                    ProgressView().scaleEffect(0.7)
                    Text("正在探测画质…")
                        .font(.system(size: 11))
                        .foregroundStyle(Color.primary.opacity(0.4))
                }
                Spacer()
            }

            if sources.isEmpty && !buildingSources {
                Text("暂无可用线路")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.45))
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Array(sources.enumerated()), id: \.element.id) { index, source in
                            let active = index == sourceIndex
                            Button {
                                guard !active else { return }
                                sourceIndex = index
                            } label: {
                                Text(source.name)
                                    .font(.system(size: 12.5, weight: active ? .semibold : .medium))
                                    .foregroundStyle(active ? .white : Color.primary.opacity(0.7))
                                    .lineLimit(1)
                                    .padding(.horizontal, 13)
                                    .padding(.vertical, 8)
                                    .background(active ? AnimeColor.blue : Color.primary.opacity(0.06), in: Capsule())
                                    .overlay {
                                        Capsule().strokeBorder(active ? Color.clear : Color.primary.opacity(0.08), lineWidth: 1)
                                    }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 2)
                }
            }
        }
    }

    // MARK: 剧集

    private var episodeSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "list.number")
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(AnimeColor.blue)
                Text("选集")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Color.primary.opacity(0.8))
                if let s = currentSource {
                    Text("· \(s.episodes.count) 集")
                        .font(.system(size: 12))
                        .foregroundStyle(Color.primary.opacity(0.4))
                }
                Spacer()
                if currentSource != nil {
                    Button {
                        showBatchDownload = true
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: "arrow.down.circle.fill")
                            Text("批量下载")
                        }
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(AnimeColor.green)
                    }
                    .buttonStyle(.plain)
                }
            }

            if let source = currentSource {
                LazyVGrid(columns: epColumns, spacing: 8) {
                    ForEach(Array(source.episodes.enumerated()), id: \.offset) { index, ep in
                        episodeButton(ep, index: index, source: source)
                    }
                }
            } else if buildingSources {
                Text("正在准备剧集…")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.4))
            }
        }
        .animeCard(padding: 12, corner: 18)
    }

    private func episodeButton(_ ep: String, index: Int, source: AnimeSource) -> some View {
        let rec = history
        let watched = rec != nil && rec?.episode == index && rec?.play == source.play && rec?.quality == source.quality
        return Button {
            startPlay(sourceIndex: sourceIndex, episode: index)
        } label: {
            VStack(spacing: 3) {
                Text(ep)
                    .font(.system(size: 12, weight: watched ? .bold : .medium))
                    .foregroundStyle(watched ? .white : Color.primary.opacity(0.82))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                if watched, let rec {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.white.opacity(0.3))
                            Capsule().fill(Color.white)
                                .frame(width: max(4, geo.size.width * rec.progress))
                        }
                    }
                    .frame(height: 2.5)
                    .padding(.horizontal, 8)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 40)
            .background(watched ? AnimeColor.blue : Color.primary.opacity(0.055),
                        in: RoundedRectangle(cornerRadius: 11, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .strokeBorder(watched ? Color.clear : Color.primary.opacity(0.07), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
    }

    // MARK: 简介

    private func synopsisCard(_ d: AnimeDetail) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Label("剧情简介", systemImage: "text.alignleft")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(AnimeColor.blue)
                Spacer()
                if d.content.count > 90 {
                    Button(expanded ? "收起" : "展开") {
                        withAnimation(.easeInOut(duration: 0.2)) { expanded.toggle() }
                    }
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(AnimeColor.blue)
                    .buttonStyle(.plain)
                }
            }
            Text(d.content.isEmpty ? "暂无简介" : d.content)
                .font(.system(size: 12.5))
                .foregroundStyle(Color.primary.opacity(0.68))
                .lineSpacing(4)
                .lineLimit(expanded ? nil : 4)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .animeCard(padding: 12, corner: 18)
    }

    // MARK: 逻辑

    private func load() async {
        loading = true
        errorText = nil
        do {
            let d = try await AnimeAPI.detail(id: item.id)
            await MainActor.run {
                detail = d
                loading = false
            }
            buildingSources = true
            let built = await AnimeAPI.buildSources(detail: d)
            await MainActor.run {
                sources = built
                buildingSources = false
                if let rec = library.record(for: item.id),
                   let idx = built.firstIndex(where: { $0.play == rec.play && $0.quality == rec.quality }) {
                    sourceIndex = idx
                } else {
                    sourceIndex = 0
                }
            }
            if autoResume, !didAutoResume, let rec = library.record(for: item.id) {
                didAutoResume = true
                await MainActor.run {
                    let idx = built.firstIndex { $0.play == rec.play && $0.quality == rec.quality } ?? sourceIndex
                    startPlay(sourceIndex: idx, episode: rec.episode)
                }
            }
        } catch {
            await MainActor.run {
                loading = false
                errorText = error.localizedDescription
            }
        }
    }

    private func startPlay(sourceIndex idx: Int, episode: Int) {
        guard sources.indices.contains(idx), let d = detail else { return }
        let source = sources[idx]
        guard source.episodes.indices.contains(episode) || episode >= 0 else { return }
        var resume = 0.0
        if let rec = library.record(for: item.id), rec.episode == episode, rec.play == source.play {
            resume = rec.position
        }
        playRequest = PlayRequest(animeId: item.id,
                                  animeName: d.name,
                                  pic: d.pic,
                                  source: source,
                                  startIndex: max(0, min(episode, max(0, source.episodes.count - 1))),
                                  resumePosition: resume)
    }

    private func episodeName(_ index: Int) -> String {
        if let s = sources.indices.contains(sourceIndex) ? sources[sourceIndex] : sources.first,
           s.episodes.indices.contains(index) {
            return s.episodes[index]
        }
        return "第 \(index + 1) 集"
    }

    private func shortTime(_ sec: Double) -> String {
        let s = Int(max(0, sec))
        return String(format: "%d:%02d", s / 60, s % 60)
    }
}

// MARK: - 批量下载（多选集数加入队列，同时下载 3 集）
// 翻页优先：默认不挂任何拖动手势，普通上下滑就是滚动列表（此前每行挂长按拖动、
// 圆圈挂高优先级拖动，手指稍停顿就被连选捕获，导致不能翻页）。
// 滑动连选只在明确触发时生效：点「滑动选择」进入模式后整表拖动连选/连取消，
// 或长按左侧圆圈后上下滑。起始行已选则整段滑动为批量取消。

struct AnimeBatchDownloadView: View {
    let animeId: String
    let animeName: String
    let source: AnimeSource

    @ObservedObject private var downloads = AnimeDownloadManager.shared
    @EnvironmentObject private var toast: AnimeToastCenter
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<Int> = []
    // 滑动选择模式（默认关，保证列表能正常上下翻页）
    @State private var dragSelectMode = false
    // 滑动选择状态：起始行 + 本次滑动是勾选还是取消 + 起始时的已选快照（滑回可撤销）
    @State private var dragStart: Int?
    @State private var dragSelecting = true
    @State private var dragSnapshot: Set<Int> = []
    @State private var suppressTap = false

    private let rowHeight: CGFloat = 46

    // downloadState 是 @MainActor 方法，调用方也标 @MainActor（body/手势回调都在主线程）
    @MainActor
    private func state(_ index: Int) -> String? {
        downloads.downloadState(fileName: AnimeDownloadManager.fileName(anime: animeName, episode: source.episodes[index]))
    }

    @MainActor
    private var selectable: [Int] {
        source.episodes.indices.filter { state($0) == nil }
    }

    /// 滑动到 y 位置时，把起始行到当前行整段设为勾选/取消（不可选行跳过）；
    /// 以起始快照为基准，往回滑可撤销刚才划过的部分
    @MainActor
    private func applyDrag(from start: Int, toY y: CGFloat) {
        let current = min(max(Int(y / rowHeight), 0), source.episodes.count - 1)
        var next = dragSnapshot
        for i in min(start, current)...max(start, current) where state(i) == nil {
            if dragSelecting { next.insert(i) } else { next.remove(i) }
        }
        selected = next
    }

    @MainActor
    @discardableResult
    private func beginDrag(at index: Int) -> Bool {
        guard dragStart == nil, source.episodes.indices.contains(index), state(index) == nil else { return false }
        dragStart = index
        suppressTap = true
        dragSelecting = !selected.contains(index)
        dragSnapshot = selected
        applyDrag(from: index, toY: CGFloat(index) * rowHeight + 1)
        return true
    }

    /// 滑动选择模式下按落点 y 开始连选；落点是不可选行时滑到可选行再开始
    @MainActor
    private func beginDrag(atY y: CGFloat) {
        beginDrag(at: min(max(Int(y / rowHeight), 0), source.episodes.count - 1))
    }

    private func endDrag() {
        dragStart = nil
        dragSnapshot = []
        // 滑动结束后短暂屏蔽行点击，避免圆圈点按被 toggle 两次
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { suppressTap = false }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                HStack(spacing: 16) {
                    Button("全选") { selected = Set(selectable) }
                    Button("未下载") { selected = Set(selectable) }
                    Button("清空") { selected.removeAll() }
                    Button(dragSelectMode ? "完成滑动" : "滑动选择") { dragSelectMode.toggle() }
                        .foregroundStyle(dragSelectMode ? AnimeColor.green : Color.primary)
                    Spacer()
                    Text("已选 \(selected.count) 集")
                        .foregroundStyle(Color.primary.opacity(0.45))
                }
                .font(.system(size: 13, weight: .semibold))
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                Divider()
                HStack {
                    Text("\(animeName) · \(source.name) · 共 \(source.episodes.count) 集")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Color.primary.opacity(0.5))
                    Spacer()
                }
                .padding(.horizontal, 16)
                .padding(.top, 10)
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(source.episodes.enumerated()), id: \.offset) { index, ep in
                            row(index: index, episode: ep)
                        }
                    }
                    .coordinateSpace(name: "batchList")
                    // 仅滑动选择模式下挂拖动手势；模式关时 mask=.none，手势完全不参与，
                    // 普通上下滑就是滚动翻页，不会被连选吞掉
                    .gesture(
                        DragGesture(minimumDistance: 0, coordinateSpace: .named("batchList"))
                            .onChanged { value in
                                if dragStart == nil {
                                    beginDrag(atY: value.startLocation.y)
                                    if dragStart == nil { beginDrag(atY: value.location.y) }
                                }
                                if let start = dragStart { applyDrag(from: start, toY: value.location.y) }
                            }
                            .onEnded { _ in endDrag() },
                        including: dragSelectMode ? .all : .none
                    )
                }
                .scrollDisabled(dragSelectMode)
                Text(dragSelectMode
                     ? "滑动选择中：上下滑整段勾选/取消，滑回可撤销；点「完成滑动」恢复翻页。"
                     : "上下滑翻页，点按勾选；点「滑动选择」或长按左侧圆圈后滑动可批量选择/取消。加入队列后同时下载 3 集，中断后下次自动续传。")
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.45))
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
            }
            .navigationTitle("批量下载")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("下载所选（\(selected.count)）") {
                        let items = selected.sorted().map { index in
                            QueuedDownload(animeId: animeId, animeName: animeName,
                                           episodeName: source.episodes[index],
                                           play: source.play, quality: source.quality)
                        }
                        let added = downloads.enqueueBatch(items)
                        toast.show(added > 0 ? "已加入下载队列 \(added) 集" : "所选集数都已下载或在队列中")
                        dismiss()
                    }
                    .fontWeight(.semibold)
                    .disabled(selected.isEmpty)
                }
            }
            .onAppear { downloads.refresh() }
        }
    }

    @ViewBuilder
    private func row(index: Int, episode: String) -> some View {
        let st = state(index)
        HStack(spacing: 0) {
            // 左侧圆圈：长按后上下滑 = 批量选择/取消。普通上下滑（哪怕从圆圈起手）
            // 会先取消长按、正常滚动翻页，不再用高优先级拖动抢滚动
            Image(systemName: st != nil ? "checkmark.circle.fill"
                  : (selected.contains(index) ? "checkmark.circle.fill" : "circle"))
                .font(.system(size: 20))
                .foregroundStyle(st != nil ? Color.primary.opacity(0.25)
                                 : (selected.contains(index) ? AnimeColor.green : Color.primary.opacity(0.3)))
                .frame(width: 52, height: rowHeight)
                .contentShape(Rectangle())
                .gesture(
                    LongPressGesture(minimumDuration: 0.25)
                        .sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .named("batchList")))
                        .onChanged { value in
                            guard case .second(true, let drag?) = value else { return }
                            if dragStart == nil { beginDrag(at: index) }
                            if let start = dragStart { applyDrag(from: start, toY: drag.location.y) }
                        }
                        .onEnded { _ in endDrag() },
                    including: dragSelectMode ? .none : .all
                )
            Text(episode)
                .font(.system(size: 14, weight: .medium))
                .foregroundStyle(st != nil ? Color.primary.opacity(0.4) : Color.primary.opacity(0.9))
                .frame(maxWidth: .infinity, alignment: .leading)
            if let st {
                Text(st)
                    .font(.system(size: 12))
                    .foregroundStyle(Color.primary.opacity(0.4))
                    .padding(.trailing, 16)
            }
        }
        .frame(height: rowHeight)
        .background(selected.contains(index) && st == nil
                    ? AnimeColor.green.opacity(0.08) : Color.clear)
        .overlay(alignment: .bottom) { Divider().padding(.leading, 52) }
        .contentShape(Rectangle())
        .onTapGesture {
            guard st == nil, !suppressTap else { return }
            if selected.contains(index) { selected.remove(index) }
            else { selected.insert(index) }
        }
        // 行本身不挂拖动/长按手势，避免整行抢滚动导致不能翻页
    }
}
