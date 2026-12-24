import AVFAudio
import SwiftUI
import Shared

@main
struct iOSApp: App {
    init() {
        KoinKt.doInitKoin()
        PlaybackSession.shared.configure()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onOpenURL { url in
                    if url.isFileURL {
                        // Security-scoped access for local files (AirDrop, Files app, Mail)
                        guard url.startAccessingSecurityScopedResource() else { return }
                        defer { url.stopAccessingSecurityScopedResource() }
                        ExternalLinkRouter.shared.handleIncomingUrl(rawUri: url.absoluteString)
                    } else {
                        ExternalLinkRouter.shared.handleIncomingUrl(rawUri: url.absoluteString)
                    }
                }
        }
    }
}

private final class PlaybackSession: NSObject {
    static let shared = PlaybackSession()
    private let audio = AVAudioSession.sharedInstance()
    private var interrupted = false
    private var activated = false

    func configure() {
        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(started(_:)), name: Notification.Name("PeachPlaybackStarted"), object: nil)
        center.addObserver(self, selector: #selector(paused(_:)), name: Notification.Name("PeachPlaybackPaused"), object: nil)
        center.addObserver(self, selector: #selector(handleInterruption(_:)), name: AVAudioSession.interruptionNotification, object: audio)
        center.addObserver(self, selector: #selector(routeChanged(_:)), name: AVAudioSession.routeChangeNotification, object: audio)
    }

    @objc private func started(_ notification: Notification) {
        guard !interrupted, !activated, audio.category != .playAndRecord else { return }
        do {
            try audio.setCategory(.playback, mode: .default)
            try audio.setActive(true)
            activated = true
        } catch {
            // Leave WebKit in charge when another session has priority.
        }
    }

    @objc private func paused(_ notification: Notification) {
        guard activated else { return }
        activated = false
        if audio.category == .playback {
            try? audio.setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    @objc private func handleInterruption(_ notification: Notification) {
        guard let info = notification.userInfo,
              let raw = info[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
        switch type {
        case .began:
            activated = false
            interrupted = true
            IosTabWebViewPool.shared.beginInterruption()
        case .ended:
            guard interrupted else { return }
            interrupted = false
            let options = AVAudioSession.InterruptionOptions(rawValue: info[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0)
            IosTabWebViewPool.shared.endInterruption(shouldResume: options.contains(.shouldResume))
        @unknown default:
            break
        }
    }

    @objc private func routeChanged(_ notification: Notification) {
        guard let raw = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
              raw == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue else { return }
        DispatchQueue.main.async {
            IosTabWebViewPool.shared.endInterruption(shouldResume: false)
        }
    }
}
