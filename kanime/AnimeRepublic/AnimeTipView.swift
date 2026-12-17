import SwiftUI
import UIKit
import ImageIO
import Photos

// MARK: - 赞赏开发者（与 Greasy Tool 同款：微信 / 支付宝赞赏码，点一下存相册）

struct TipTarget: Identifiable {
    let id = UUID()
    let title: String
    let subtitle: String
    let urlString: String
    let brand: TipBrand

    enum TipBrand {
        case wechat
        case alipay
    }

    var iconURL: String {
        switch brand {
        case .wechat: return "https://ab.tizkornews.top/WeChat.png"
        case .alipay: return "https://ab.tizkornews.top/ZFB.png"
        }
    }
}

enum AnimeQRLoader {
    static let cache = NSCache<NSString, UIImage>()

    static func load(_ urlString: String, maxPixel: CGFloat = 2400) async -> UIImage? {
        guard let url = URL(string: urlString) else { return nil }
        if let hit = cache.object(forKey: urlString as NSString) { return hit }

        var request = URLRequest(url: url)
        request.timeoutInterval = 30
        request.cachePolicy = .returnCacheDataElseLoad
        request.setValue(AnimeAPI.ua, forHTTPHeaderField: "User-Agent")

        guard let (data, response) = try? await URLSession.shared.data(for: request) else { return nil }
        if let http = response as? HTTPURLResponse, http.statusCode >= 400 { return nil }

        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel
        ]

        var image: UIImage?
        if let source = CGImageSourceCreateWithData(data as CFData, nil),
           let cg = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) {
            image = UIImage(cgImage: cg)
        } else {
            image = UIImage(data: data)
        }
        if let image { cache.setObject(image, forKey: urlString as NSString) }
        return image
    }
}

enum AnimePhotoSaver {
    static func saveImage(_ image: UIImage) async throws {
        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard status == .authorized || status == .limited else {
            throw AnimeError.message("没有相册写入权限，请到系统设置里允许「动漫共和国」访问照片")
        }
        try await PHPhotoLibrary.shared().performChanges {
            PHAssetChangeRequest.creationRequestForAsset(from: image)
        }
    }
}

struct AnimeTipSheet: View {
    @Environment(\.dismiss) private var dismiss
    @EnvironmentObject private var toast: AnimeToastCenter

    @State private var savingID: UUID?
    @State private var savedIDs: Set<UUID> = []

    private let items: [TipTarget] = [
        TipTarget(title: "微信赞赏", subtitle: "赞赏请个咖啡",
                  urlString: "https://ab.tizkornews.top/WeChat.JPG", brand: .wechat),
        TipTarget(title: "支付宝", subtitle: "赞赏请个咖啡",
                  urlString: "https://ab.tizkornews.top/zfb.jpg", brand: .alipay)
    ]

    var body: some View {
        NavigationStack {
            ZStack {
                AnimeBackground()
                ScrollView(showsIndicators: false) {
                    VStack(spacing: 14) {
                        header

                        VStack(spacing: 8) {
                            ForEach(items) { item in
                                TipRow(item: item,
                                       isSaving: savingID == item.id,
                                       isSaved: savedIDs.contains(item.id)) {
                                    save(item)
                                }
                            }
                        }
                        .padding(10)
                        .background(Color(uiColor: .secondarySystemGroupedBackground).opacity(0.86),
                                    in: RoundedRectangle(cornerRadius: 22, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 22, style: .continuous)
                                .strokeBorder(Color.primary.opacity(0.06), lineWidth: 1)
                        }

                        Text("赞赏码会保存到相册，用微信或支付宝扫一扫即可")
                            .font(.system(size: 11))
                            .foregroundStyle(Color.primary.opacity(0.38))
                            .multilineTextAlignment(.center)

                        Text("为爱发电 · 你的支持是更新的动力")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(Color.primary.opacity(0.45))
                            .padding(.top, 2)

                        Button {
                            dismiss()
                        } label: {
                            Text("知道了")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .frame(height: 50)
                                .background(AnimeColor.blue, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 8)
                    .padding(.bottom, 28)
                }
            }
            .navigationTitle("赞赏开发者")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("关闭") { dismiss() }
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(AnimeColor.blue)
                }
            }
        }
    }

    private var header: some View {
        VStack(spacing: 8) {
            ZStack {
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(LinearGradient(colors: [AnimeColor.blue, AnimeColor.purple],
                                         startPoint: .topLeading, endPoint: .bottomTrailing))
                Image(systemName: "play.fill")
                    .font(.system(size: 26, weight: .bold))
                    .foregroundStyle(.white)
            }
            .frame(width: 62, height: 62)
            .shadow(color: AnimeColor.blue.opacity(0.35), radius: 12, x: 0, y: 6)

            Text("赞赏 动漫共和国")
                .font(.system(size: 18, weight: .heavy))
                .foregroundStyle(Color.primary)
            Text("如果这个 App 对你有用，欢迎扫码支持")
                .font(.system(size: 12))
                .foregroundStyle(Color.primary.opacity(0.45))
        }
        .padding(.top, 4)
    }

    private func save(_ item: TipTarget) {
        guard savingID == nil else { return }
        savingID = item.id
        Task {
            do {
                guard let image = await AnimeQRLoader.load(item.urlString, maxPixel: 2400) else {
                    throw AnimeError.message("赞赏码下载失败，请检查网络")
                }
                try await AnimePhotoSaver.saveImage(image)
                await MainActor.run {
                    savingID = nil
                    savedIDs.insert(item.id)
                    toast.show("\(item.title)赞赏码已存入相册")
                }
            } catch {
                await MainActor.run {
                    savingID = nil
                    toast.show(error.localizedDescription)
                }
            }
        }
    }
}

struct TipRow: View {
    let item: TipTarget
    let isSaving: Bool
    let isSaved: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                TipBrandBadge(brand: item.brand)
                VStack(alignment: .leading, spacing: 3) {
                    Text(item.title)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Color.primary.opacity(0.9))
                    Text(item.subtitle)
                        .font(.system(size: 11))
                        .foregroundStyle(Color.primary.opacity(0.42))
                }
                Spacer(minLength: 6)
                if isSaving {
                    ProgressView().scaleEffect(0.85)
                } else if isSaved {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(AnimeColor.green)
                } else {
                    Image(systemName: "arrow.down.circle")
                        .foregroundStyle(Color.primary.opacity(0.35))
                }
            }
            .padding(10)
            .background(Color.primary.opacity(0.045), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(isSaving)
    }
}

struct TipBrandBadge: View {
    let brand: TipTarget.TipBrand
    @State private var icon: UIImage?

    private var fallbackColor: Color {
        switch brand {
        case .wechat: return Color(red: 0.09, green: 0.72, blue: 0.35)
        case .alipay: return Color(red: 0.10, green: 0.47, blue: 0.95)
        }
    }

    private var urlString: String {
        switch brand {
        case .wechat: return "https://ab.tizkornews.top/WeChat.png"
        case .alipay: return "https://ab.tizkornews.top/ZFB.png"
        }
    }

    var body: some View {
        ZStack {
            if let icon {
                Image(uiImage: icon)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFit()
            } else {
                RoundedRectangle(cornerRadius: 13, style: .continuous)
                    .fill(fallbackColor)
                switch brand {
                case .wechat:
                    Image(systemName: "bubble.left.and.bubble.right.fill")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundStyle(.white)
                case .alipay:
                    Text("支")
                        .font(.system(size: 21, weight: .heavy))
                        .foregroundStyle(.white)
                }
            }
        }
        .frame(width: 54, height: 54)
        .clipShape(RoundedRectangle(cornerRadius: 13, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 1)
        }
        .shadow(color: fallbackColor.opacity(0.22), radius: 8, x: 0, y: 4)
        .task(id: urlString) {
            icon = await AnimeQRLoader.load(urlString, maxPixel: 200)
        }
    }
}
