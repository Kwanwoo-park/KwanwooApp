import AppKit
import Testing
@preconcurrency import WebRTC
@testable import KwanwooChat

@MainActor @Test func nativePeersNegotiateVideoAndReplaceCameraWithoutDeviceAccess() async throws {
    let factory = PeerConnection.factory()
    let options = RTCPeerConnectionFactoryOptions()
    options.ignoreVPNNetworkAdapter = true
    options.ignoreEthernetNetworkAdapter = true
    options.ignoreCellularNetworkAdapter = true
    options.ignoreWiFiNetworkAdapter = true
    factory.setOptions(options)
    let camera = factory.videoTrack(with: factory.videoSource(), trackId: "cam")
    let screen = factory.videoTrack(with: factory.videoSource(forScreenCast: true), trackId: "screen")
    var tracks = Set<String>()
    let output: (MediaEvent) -> Void = { event in
        if case .video(let id, let track) = event, track != nil { tracks.insert(id) }
    }
    let first = try PeerConnection(id: "other", factory: factory, servers: [], microphone: nil,
                                   video: camera, playAudio: false, output: output)
    defer { first.close() }
    let second = try PeerConnection(id: "host", factory: factory, servers: [], microphone: nil,
                                    video: factory.videoTrack(with: factory.videoSource(), trackId: "peer"),
                                    playAudio: false, output: output)
    defer { second.close() }
    let offer = try await first.offer(restart: false)
    #expect(offer.contains("m=video") && !offer.contains("m=audio"))
    let answer = try await second.answer(offer)
    try await first.receiveAnswer(answer)
    for _ in 0..<40 where tracks.count < 2 { try await Task.sleep(for: .milliseconds(10)) }
    #expect(tracks == ["host", "other"])
    first.replaceVideo(screen)
    let newOffer = try await first.offer(restart: true)
    let newAnswer = try await second.answer(newOffer)
    try await first.receiveAnswer(newAnswer)
    #expect(newOffer.contains("m=video"))
    first.replaceVideo(camera)
}

@MainActor @Test func screenSizePreservesAspectRatioAndEvenDimensions() {
    let dimensions = ScreenShare.size(for: CGSize(width: 2560, height: 1440), scale: 2)
    #expect(dimensions.0 == 1920 && dimensions.1 == 1080)
    let tall = ScreenShare.size(for: CGSize(width: 803, height: 1519), scale: 2)
    #expect(tall.1 == 1080 && tall.0 % 2 == 0 && tall.0 < tall.1)
}

@MainActor @Test func nativeVideoViewLaysOutAndDetachesWithOrWithoutMetal() throws {
    _ = NSApplication.shared
    let factory = PeerConnection.factory()
    let track = factory.videoTrack(with: factory.videoSource(forScreenCast: true), trackId: "demo")
    let view = VideoContainer(frame: NSRect(x: 0, y: 0, width: 600, height: 400))
    view.setTrack(track)
    view.layoutSubtreeIfNeeded()
    let metal = view.subviews.first is RTCMTLNSVideoView
    #expect(metal == RTCMTLNSVideoView.isMetalAvailable())
    view.setTrack(nil)
}
