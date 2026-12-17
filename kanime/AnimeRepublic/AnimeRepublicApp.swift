import SwiftUI

@main
struct AnimeRepublicApp: App {
    var body: some Scene {
        WindowGroup {
            AnimeRootView()
                .tint(AnimeColor.blue)
        }
    }
}
