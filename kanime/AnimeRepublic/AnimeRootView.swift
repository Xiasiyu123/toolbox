import SwiftUI

enum AnimeTab: String, CaseIterable, Identifiable {
    case home
    case favorites
    case history
    case settings

    var id: String { rawValue }

    var title: String {
        switch self {
        case .home: return "首页"
        case .favorites: return "收藏"
        case .history: return "历史"
        case .settings: return "设置"
        }
    }

    var icon: String {
        switch self {
        case .home: return "house.fill"
        case .favorites: return "heart.fill"
        case .history: return "clock.arrow.circlepath"
        case .settings: return "gearshape.fill"
        }
    }
}

struct AnimeRootView: View {
    @State private var tab: AnimeTab = .home
    @State private var keyboardShown = false
    @AppStorage("anime.appearance") private var appearance = "system"
    @StateObject private var library = AnimeLibrary()
    @StateObject private var toast = AnimeToastCenter()
    @State private var updateInfo: AnimeUpdateInfo?

    private var colorScheme: ColorScheme? {
        switch appearance {
        case "light": return .light
        case "dark": return .dark
        default: return nil
        }
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            AnimeBackground()

            ZStack {
                AnimeHomeView()
                    .opacity(tab == .home ? 1 : 0)
                    .allowsHitTesting(tab == .home)

                AnimeFavoritesView()
                    .opacity(tab == .favorites ? 1 : 0)
                    .allowsHitTesting(tab == .favorites)

                AnimeHistoryView()
                    .opacity(tab == .history ? 1 : 0)
                    .allowsHitTesting(tab == .history)

                AnimeSettingsView(onSelectTab: { target in
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.9)) { tab = target }
                })
                    .opacity(tab == .settings ? 1 : 0)
                    .allowsHitTesting(tab == .settings)
            }

            AnimeTabBar(selection: $tab)
                .padding(.horizontal, 28)
                .opacity(keyboardShown ? 0 : 1)
                .ignoresSafeArea(.keyboard, edges: .bottom)
        }
        .ignoresSafeArea(.keyboard, edges: .bottom)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            withAnimation(.easeOut(duration: 0.18)) { keyboardShown = true }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            withAnimation(.easeOut(duration: 0.18)) { keyboardShown = false }
        }
        .preferredColorScheme(colorScheme)
        .task {
            if let info = await AnimeUpdateChecker.autoCheck() {
                updateInfo = info
            }
        }
        .alert("有新版本", isPresented: Binding(
            get: { updateInfo != nil },
            set: { if !$0 { updateInfo = nil } }
        ), presenting: updateInfo) { info in
            Button("立即更新") { UIApplication.shared.open(info.downloadURL) }
            Button("以后再说", role: .cancel) {}
            Button("不再提醒") { AnimeUpdateChecker.dismiss(info) }
        } message: { info in
            Text("新版\(info.versionText)更新于 \(info.updatedText)。\(info.notes.isEmpty ? "" : "\n\n更新内容：\(info.notes)")\n\n点「立即更新」会打开浏览器下载安装包，下载后用你的证书自签安装即可，数据保留。")
        }
        .animeToast()
        .environmentObject(library)
        .environmentObject(toast)
    }
}

struct AnimeTabBar: View {
    @Binding var selection: AnimeTab

    var body: some View {
        HStack(spacing: 0) {
            ForEach(AnimeTab.allCases) { item in
                tabButton(item)
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 5)
        .background {
            Capsule().fill(.regularMaterial)
        }
        .overlay {
            Capsule().strokeBorder(Color.primary.opacity(0.10), lineWidth: 1)
        }
        .shadow(color: Color.black.opacity(0.22), radius: 12, x: 0, y: 6)
        .padding(.bottom, 6)
    }

    @ViewBuilder
    private func tabButton(_ item: AnimeTab) -> some View {
        let isSelected = selection == item
        Button {
            guard !isSelected else { return }
            withAnimation(.spring(response: 0.32, dampingFraction: 0.9)) {
                selection = item
            }
        } label: {
            VStack(spacing: 3) {
                Image(systemName: isSelected ? item.icon : item.icon.replacingOccurrences(of: ".fill", with: ""))
                    .font(.system(size: 17, weight: .semibold))
                    .frame(height: 20)
                Text(item.title)
                    .font(.system(size: 10.5, weight: isSelected ? .semibold : .medium))
            }
            .foregroundStyle(isSelected ? AnimeColor.blue : Color.primary.opacity(0.45))
            .frame(maxWidth: .infinity)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .animation(.easeOut(duration: 0.2), value: isSelected)
    }
}
