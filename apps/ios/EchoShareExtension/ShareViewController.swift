import UIKit
import UniformTypeIdentifiers

final class ShareViewController: UIViewController {
    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        extractSharedUrl { [weak self] urlString in
            DispatchQueue.main.async {
                guard let self else { return }
                let complete = { [weak self] in
                    self?.extensionContext?.completeRequest(returningItems: nil)
                }
                if let urlString, let echoUrl = self.buildEchoOpenUrl(from: urlString) {
                    self.openEchoUrl(echoUrl, completion: complete)
                } else {
                    complete()
                }
            }
        }
    }

    private func buildEchoOpenUrl(from raw: String) -> URL? {
        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "&=+#")
        guard let encoded = raw.addingPercentEncoding(withAllowedCharacters: allowed) else { return nil }
        return URL(string: "echo://open?url=\(encoded)")
    }

    private func openEchoUrl(_ url: URL, completion: @escaping () -> Void) {
        var responder: UIResponder? = self
        while let current = responder {
            if let application = current as? UIApplication {
                application.open(url, options: [:]) { _ in
                    completion()
                }
                return
            }
            responder = current.next
        }
        completion()
    }

    private func extractSharedUrl(completion: @escaping (String?) -> Void) {
        guard let item = extensionContext?.inputItems.first as? NSExtensionItem,
              let providers = item.attachments, !providers.isEmpty else {
            completion(nil)
            return
        }

        let urlType = UTType.url.identifier
        let textType = UTType.plainText.identifier

        if let urlProvider = providers.first(where: { $0.hasItemConformingToTypeIdentifier(urlType) }) {
            urlProvider.loadItem(forTypeIdentifier: urlType, options: nil) { data, _ in
                if let url = data as? URL {
                    completion(url.absoluteString)
                } else {
                    completion(nil)
                }
            }
            return
        }

        if let textProvider = providers.first(where: { $0.hasItemConformingToTypeIdentifier(textType) }) {
            textProvider.loadItem(forTypeIdentifier: textType, options: nil) { data, _ in
                if let text = data as? String {
                    completion(Self.firstUrl(in: text))
                } else {
                    completion(nil)
                }
            }
            return
        }

        completion(nil)
    }

    private static func firstUrl(in text: String) -> String? {
        let pattern = "[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s\"'<>]+"
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        guard let match = regex.firstMatch(in: text, range: range),
              let swiftRange = Range(match.range, in: text) else { return nil }
        return String(text[swiftRange])
    }
}
