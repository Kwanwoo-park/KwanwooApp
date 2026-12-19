import Testing
import ChatAudio
@preconcurrency import WebRTC
@testable import KwanwooChat

@MainActor @Test func nativeAudioDeviceIsBoundToFactory() async throws {
    let audio = CallAudioDevice()
    #expect(audio.micEnabled && !audio.mixEnabled)
    let factory = PeerConnection.factory(audio: audio)
    let track = factory.audioTrack(withTrackId: "test-audio")
    #expect(track.trackId == "test-audio")
    let connection = try PeerConnection(id: "test", factory: factory, servers: [], microphone: track, video: nil,
                                        playAudio: true) { _ in }
    defer { connection.close() }
    _ = try await connection.offer(restart: false)
    #expect(audio.isInitialized)
}
