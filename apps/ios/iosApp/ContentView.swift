import UIKit
import SwiftUI
import EchoApp

struct ComposeView: UIViewControllerRepresentable {
    let application: EchoApplication
    @Binding var fullscreen: Bool

    final class Coordinator: NSObject, IosFullscreenListener {
        @Binding private var fullscreen: Bool

        init(fullscreen: Binding<Bool>) {
            _fullscreen = fullscreen
        }

        func fullscreenChanged(isFullscreen: Bool) {
            fullscreen = isFullscreen
        }
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(fullscreen: $fullscreen)
    }

    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(
            application: application,
            fullscreenListener: context.coordinator
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    let application: EchoApplication
    @State private var fullscreen = false

    var body: some View {
        let compose = ComposeView(application: application, fullscreen: $fullscreen)
            .ignoresSafeArea()
        if #available(iOS 16.0, *) {
            compose.persistentSystemOverlays(fullscreen ? .hidden : .automatic)
        } else {
            compose.statusBar(hidden: fullscreen)
        }
    }
}
