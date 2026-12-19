import CoreVideo
import Foundation
import Testing
@preconcurrency import WebRTC
@testable import KwanwooChat

private final class ProbeRenderer: NSObject, RTCVideoRenderer {
    let widths = AsyncStream<Int32>.makeStream(bufferingPolicy: .bufferingNewest(1))
    func setSize(_ size: CGSize) {}
    func renderFrame(_ frame: RTCVideoFrame?) {
        if let frame { widths.continuation.yield(frame.width) }
    }
}

private func syntheticFrame(_ width: Int) throws -> RTCVideoFrame {
    var image: CVPixelBuffer?
    let result = CVPixelBufferCreate(nil, width, width / 2, kCVPixelFormatType_32BGRA, nil, &image)
    try #require(result == kCVReturnSuccess)
    let buffer = try #require(image)
    CVPixelBufferLockBaseAddress(buffer, [])
    if let bytes = CVPixelBufferGetBaseAddress(buffer) {
        memset(bytes, width == 320 ? 80 : 175, CVPixelBufferGetDataSize(buffer))
    }
    CVPixelBufferUnlockBaseAddress(buffer, [])
    return RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer: buffer), rotation: ._0,
                         timeStampNs: Int64(DispatchTime.now().uptimeNanoseconds))
}

@MainActor @Test func softwareViewConvertsFrameAndClearsItWhenDetached() async throws {
    let factory = PeerConnection.factory()
    let source = factory.videoSource()
    let track = factory.videoTrack(with: source, trackId: "camera")
    let capturer = RTCVideoCapturer(delegate: source)
    let view = VideoContainer(frame: CGRect(x: 0, y: 0, width: 640, height: 320), useMetal: false)
    view.setTrack(track)
    for _ in 0..<30 where view.image == nil {
        source.capturer(capturer, didCapture: try syntheticFrame(320))
        try await Task.sleep(for: .milliseconds(30))
    }
    #expect(view.image?.width == 320 && view.image?.height == 160)
    view.setTrack(nil)
    #expect(view.image == nil)
}

@MainActor @Test func nativeCameraAndScreenSourcesDeliverFramesToRenderer() async throws {
    let factory = PeerConnection.factory()
    for (feed, width) in [(factory.videoSource(), 320), (factory.videoSource(forScreenCast: true), 640)] {
        let track = factory.videoTrack(with: feed, trackId: "test")
        let renderer = ProbeRenderer()
        let capturer = RTCVideoCapturer(delegate: feed)
        track.add(renderer)
        defer { track.remove(renderer) }
        var received: Int32?
        let read = Task { for await value in renderer.widths.stream { received = value; return } }
        defer { read.cancel() }
        for _ in 0..<30 where received == nil {
            feed.capturer(capturer, didCapture: try syntheticFrame(width))
            try await Task.sleep(for: .milliseconds(30))
        }
        #expect(received == Int32(width))
    }
}

// Optional integration test. Use only loopback candidates and generated
// pixel buffers. No services, accounts, camera, microphone or display access.
@MainActor @Test(.enabled(if: ProcessInfo.processInfo.environment["RTC_LOOPBACK"] == "1"))
func nativeVideoLoopback() async throws {
    let factory = PeerConnection.factory()
    let options = RTCPeerConnectionFactoryOptions()
    options.ignoreVPNNetworkAdapter = true
    options.ignoreEthernetNetworkAdapter = true
    options.ignoreCellularNetworkAdapter = true
    options.ignoreWiFiNetworkAdapter = true
    options.ignoreLoopbackNetworkAdapter = false
    factory.setOptions(options)
    let source = factory.videoSource()
    let screen = factory.videoSource(forScreenCast: true)
    let camera = factory.videoTrack(with: source, trackId: "cam")
    let slide = factory.videoTrack(with: screen, trackId: "slides")
    let sink = ProbeRenderer()
    var candidates = [(String, IceCandidate)]()
    var connected = Set<String>()
    var remote: RTCVideoTrack?
    let output: (MediaEvent) -> Void = { event in
        switch event {
        case .video("a", let track):
            remote = track
            track?.add(sink)
        case .ice(let peer, let ice):
            let parts = ice.value.split(separator: " ")
            if parts.count > 5 && (parts[4] == "127.0.0.1" || parts[4] == "::1") { candidates.append((peer, ice)) }
        case .connection(let peer, true): connected.insert(peer)
        default: break
        }
    }
    let a = try PeerConnection(id: "b", factory: factory, servers: [], microphone: nil, video: camera,
                               playAudio: false, output: output)
    defer { a.close() }
    let b = try PeerConnection(id: "a", factory: factory, servers: [], microphone: nil,
                               video: factory.videoTrack(with: factory.videoSource(), trackId: "peer"),
                               playAudio: false, output: output)
    defer { remote?.remove(sink); b.close() }
    let offer = try await a.offer(restart: false)
    let answer = try await b.answer(offer)
    try await a.receiveAnswer(answer)
    var sent = 0
    for _ in 0..<160 where connected.count < 2 {
        for (peer, ice) in candidates.dropFirst(sent) {
            (peer == "a" ? a : b).add(ice)
            sent += 1
        }
        try await Task.sleep(for: .milliseconds(25))
    }
    try #require(sent > 0, "No loopback ICE candidates were available")
    try #require(connected.count == 2, "No local connection")
    var widths = Set<Int32>()
    let read = Task { for await width in sink.widths.stream { widths.insert(width) } }
    defer { read.cancel() }
    for (feed, width) in [(source, 320), (screen, 640)] {
        if width == 640 { a.replaceVideo(slide) }
        let capturer = RTCVideoCapturer(delegate: feed)
        for _ in 0..<65 where !widths.contains(Int32(width)) {
            feed.capturer(capturer, didCapture: try syntheticFrame(width))
            try await Task.sleep(for: .milliseconds(50))
        }
        #expect(widths.contains(Int32(width)))
    }
}
