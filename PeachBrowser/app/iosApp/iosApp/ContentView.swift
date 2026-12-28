import UIKit
import SwiftUI
import QuickLook
import UniformTypeIdentifiers
import Shared

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Self.Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Self.Context) {}
}

struct ContentView: View {
    @State private var document: PreviewDocument?
    @State private var previewFailed = false

    var body: some View {
        ComposeView()
            .ignoresSafeArea()
            .quickLookPreview(Binding(
                get: { document?.url },
                set: { if $0 == nil { document = nil } }
            ))
            .alert("Unable to preview this document", isPresented: $previewFailed) {
                Button("OK", role: .cancel) {}
            }
            .onOpenURL { url in
                if url.isFileURL {
                    document = PreviewDocument(url)
                    previewFailed = document == nil
                } else {
                    document = nil
                    ExternalLinkRouter.shared.handleIncomingUrl(rawUri: url.absoluteString)
                }
            }
    }
}

// Quick Look reads asynchronously. Keep the grant until dismissal or replacement,
// without ever passing a local file into a browsing tab or its history.
private final class PreviewDocument {
    let url: URL
    private let scoped: Bool

    init?(_ url: URL) {
        guard url.isFileURL else { return nil }
        let granted = url.startAccessingSecurityScopedResource()
        // Files imported into our own Inbox may arrive without a security scope.
        let inbox = URL.documentsDirectory.appendingPathComponent("Inbox", isDirectory: true)
        guard granted || url.resolvingSymlinksInPath().deletingLastPathComponent().path == inbox.resolvingSymlinksInPath().path,
              let metadata = try? url.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey, .contentTypeKey]),
              metadata.isRegularFile == true, metadata.isSymbolicLink != true,
              let type = metadata.contentType,
              type.conforms(to: .html) || type.identifier == "public.xhtml" ||
                type.conforms(to: .plainText) || type.conforms(to: .pdf),
              QLPreviewController.canPreview(url as NSURL) else {
            if granted { url.stopAccessingSecurityScopedResource() }
            return nil
        }
        self.url = url
        scoped = granted
    }

    deinit {
        if scoped { url.stopAccessingSecurityScopedResource() }
    }
}
