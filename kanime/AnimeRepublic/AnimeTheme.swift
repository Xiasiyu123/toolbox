import SwiftUI
import UIKit

enum AnimeColor {
    static let blue = Color(red: 0.10, green: 0.47, blue: 0.95)
    static let blueSoft = Color(red: 0.35, green: 0.62, blue: 1.0)
    static let purple = Color(red: 0.55, green: 0.36, blue: 0.96)
    static let orange = Color(red: 0.95, green: 0.55, blue: 0.15)
    static let green = Color(red: 0.13, green: 0.72, blue: 0.45)
    static let pink = Color(red: 0.95, green: 0.30, blue: 0.42)
}

struct AnimeBackground: View {
    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color(uiColor: .systemGroupedBackground)
                RadialGradient(colors: [AnimeColor.blue.opacity(0.20), .clear],
                               center: .topLeading, startRadius: 0, endRadius: max(geo.size.width, geo.size.height) * 0.9)
                RadialGradient(colors: [AnimeColor.purple.opacity(0.14), .clear],
                               center: .bottomTrailing, startRadius: 0, endRadius: max(geo.size.width, geo.size.height) * 0.8)
            }
        }
        .ignoresSafeArea()
    }
}

struct AnimeCardModifier: ViewModifier {
    var padding: CGFloat = 14
    var corner: CGFloat = 18
    func body(content: Content) -> some View {
        content
            .padding(padding)
            .background(Color(uiColor: .secondarySystemGroupedBackground).opacity(0.86),
                        in: RoundedRectangle(cornerRadius: corner, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.06), lineWidth: 1)
            }
            .shadow(color: Color.black.opacity(0.07), radius: 14, x: 0, y: 6)
    }
}

extension View {
    func animeCard(padding: CGFloat = 14, corner: CGFloat = 18) -> some View {
        modifier(AnimeCardModifier(padding: padding, corner: corner))
    }
}

/// 主按钮（蓝底白字胶囊）
struct AnimeMainButton: View {
    let title: String
    var icon: String? = nil
    var color: Color = AnimeColor.blue
    var enabled: Bool = true
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let icon {
                    Image(systemName: icon).font(.system(size: 13, weight: .semibold))
                }
                Text(title).font(.system(size: 14, weight: .semibold))
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity)
            .frame(height: 44)
            .background(color.opacity(enabled ? 1 : 0.4), in: Capsule())
            .shadow(color: color.opacity(enabled ? 0.35 : 0), radius: 10, x: 0, y: 5)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
    }
}

/// 小胶囊标签
struct AnimeTag: View {
    let text: String
    var color: Color = AnimeColor.blue
    var body: some View {
        Text(text)
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(color)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(color.opacity(0.12), in: Capsule())
    }
}

// MARK: - 图片加载（带 UA、内存缓存）

final class AnimeImageLoader {
    static let shared = AnimeImageLoader()
    private let cache = NSCache<NSString, UIImage>()
    private let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        return URLSession(configuration: config, delegate: AnimeSessionDelegate.shared, delegateQueue: nil)
    }()

    func cached(_ url: String) -> UIImage? { cache.object(forKey: url as NSString) }

    func load(_ urlString: String) async -> UIImage? {
        guard !urlString.isEmpty else { return nil }
        let safe = urlString.hasPrefix("http://") ? "https://" + urlString.dropFirst("http://".count) : urlString
        if let hit = cache.object(forKey: safe as NSString) { return hit }
        if let hit = cache.object(forKey: urlString as NSString) { return hit }
        guard let url = URL(string: urlString) ?? URL(string: safe) else { return nil }
        var request = URLRequest(url: url)
        request.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
        request.setValue("https://www.cinemo.fun/", forHTTPHeaderField: "Referer")
        if let (data, _) = try? await session.data(for: request), let image = UIImage(data: data) {
            let down = downscale(image, maxPixel: 600)
            cache.setObject(down, forKey: safe as NSString)
            cache.setObject(down, forKey: urlString as NSString)
            return down
        }
        if safe != urlString, let url2 = URL(string: safe) {
            var request2 = URLRequest(url: url2)
            request2.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")
            if let (data, _) = try? await session.data(for: request2), let image = UIImage(data: data) {
                let down = downscale(image, maxPixel: 600)
                cache.setObject(down, forKey: safe as NSString)
                return down
            }
        }
        return nil
    }

    func clear() {
        cache.removeAllObjects()
    }

    private func downscale(_ image: UIImage, maxPixel: CGFloat) -> UIImage {
        let size = image.size
        let maxSide = max(size.width, size.height)
        guard maxSide > maxPixel, maxSide > 0 else { return image }
        let scale = maxPixel / maxSide
        let newSize = CGSize(width: max(1, size.width * scale), height: max(1, size.height * scale))
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        return UIGraphicsImageRenderer(size: newSize, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: newSize))
        }
    }
}

struct AnimeImage: View {
    let urlString: String
    var corner: CGFloat = 12
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .fill(Color.primary.opacity(0.07))
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Image(systemName: "photo")
                    .font(.system(size: 22, weight: .light))
                    .foregroundStyle(Color.primary.opacity(0.18))
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        .task(id: urlString) {
            if let hit = AnimeImageLoader.shared.cached(urlString) {
                image = hit
                return
            }
            image = await AnimeImageLoader.shared.load(urlString)
        }
    }
}

// MARK: - Toast

final class AnimeToastCenter: ObservableObject {
    @Published var message: String?
    func show(_ text: String) {
        message = text
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.8) { [weak self] in
            if self?.message == text { self?.message = nil }
        }
    }
}

struct AnimeToastModifier: ViewModifier {
    @EnvironmentObject var toast: AnimeToastCenter
    func body(content: Content) -> some View {
        content.overlay(alignment: .top) {
            if let message = toast.message {
                Text(message)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .background(Color.black.opacity(0.82), in: Capsule())
                    .padding(.top, 10)
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .animation(.spring(response: 0.35, dampingFraction: 0.85), value: toast.message)
    }
}

extension View {
    func animeToast() -> some View { modifier(AnimeToastModifier()) }
}
