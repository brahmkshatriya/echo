import SwiftUI
import EchoApp

private final class ApplicationOwner: ObservableObject {
    let application = EchoApplication()

    deinit {
        application.close()
    }
}

@main
struct iOSApp: App {
    @StateObject private var owner = ApplicationOwner()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView(application: owner.application)
                .onOpenURL { url in
                    owner.application.handleIncomingUrl(url: url.absoluteString)
                }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .active {
                owner.application.refreshClipboardUrlHint()
            }
        }
    }
}
