import Foundation
@preconcurrency import ChatAudio
@preconcurrency import ScreenCaptureKit
@preconcurrency import WebRTC

// ScreenCaptureKit only produces samples for the window or display the user
// chose in the system picker. System audio requires a separate opt-in.
private final class ScreenFrames: NSObject, SCStreamOutput {
    private let capturer: RTCVideoCapturer
    private let source: RTCVideoSource
    let audio: CallAudioDevice?
    init(_ source: RTCVideoSource, audio: CallAudioDevice?) {
        self.audio = audio
        self.source = source
        capturer = RTCVideoCapturer(delegate: source)
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        if type == .audio { audio?.enqueueAudio(sample); return }
        guard type == .screen, sample.isValid, let buffer = sample.imageBuffer,
              let attachments = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: false)
                  as? [[SCStreamFrameInfo: Any]],
              let status = attachments.first?[.status] as? Int, status == SCFrameStatus.complete.rawValue else { return }
        let time = sample.presentationTimeStamp.convertScale(1_000_000_000, method: .default)
        guard time.isNumeric else { return }
        let frame = RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer: buffer), rotation: ._0, timeStampNs: time.value)
        source.capturer(capturer, didCapture: frame)
    }
}

@MainActor
final class ScreenShare: NSObject {
    private let frames: ScreenFrames
    private let queue = DispatchQueue(label: "com.kwanwoo.app.macchat.screen", qos: .userInitiated)
    private var stream: SCStream?
    private var watching = false
    private let started: () -> Void
    private let stopped: (String?) -> Void

    init(source: RTCVideoSource, audio: CallAudioDevice?, started: @escaping () -> Void, stopped: @escaping (String?) -> Void) {
        frames = ScreenFrames(source, audio: audio)
        self.started = started
        self.stopped = stopped
    }

    func choose() {
        guard !watching else { return }
        watching = true
        let picker = SCContentSharingPicker.shared
        var configuration = SCContentSharingPickerConfiguration()
        configuration.allowedPickerModes = [.singleWindow, .singleDisplay]
        configuration.allowsChangingSelectedContent = false
        picker.defaultConfiguration = configuration
        picker.maximumStreamCount = 1
        picker.add(self)
        picker.isActive = true
        picker.present()
    }

    static func size(for size: CGSize, scale: CGFloat) -> (Int, Int) {
        guard size.width > 0, size.height > 0 else { return (1280, 720) }
        let factor = min(max(1, scale), 1920 / size.width, 1080 / size.height)
        return (max(2, Int(size.width * factor) / 2 * 2), max(2, Int(size.height * factor) / 2 * 2))
    }

    private func begin(_ filter: SCContentFilter) async {
        guard watching, stream == nil else { return }
        let config = SCStreamConfiguration()
        (config.width, config.height) = Self.size(for: filter.contentRect.size, scale: CGFloat(filter.pointPixelScale))
        config.pixelFormat = kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        config.minimumFrameInterval = CMTime(value: 1, timescale: 15)
        config.scalesToFit = true
        config.preservesAspectRatio = true
        config.queueDepth = 3
        config.capturesAudio = frames.audio != nil
        config.excludesCurrentProcessAudio = true
        config.sampleRate = 48_000
        config.channelCount = 1
        config.showsCursor = true
        let capture = SCStream(filter: filter, configuration: config, delegate: self)
        stream = capture
        do {
            try capture.addStreamOutput(frames, type: .screen, sampleHandlerQueue: queue)
            if frames.audio != nil { try capture.addStreamOutput(frames, type: .audio, sampleHandlerQueue: queue) }
            try await capture.startCapture()
            guard watching, stream === capture else {
                try? await capture.stopCapture()
                return
            }
            started()
        } catch {
            finish("화면 공유를 시작할 수 없습니다. 공유 대상과 화면 녹화 권한을 확인해 주세요.")
        }
    }

    func finish(_ message: String? = nil) {
        guard watching else { return }
        watching = false
        let picker = SCContentSharingPicker.shared
        picker.remove(self)
        picker.isActive = false
        if let stream {
            self.stream = nil
            try? stream.removeStreamOutput(frames, type: .screen)
            if frames.audio != nil { try? stream.removeStreamOutput(frames, type: .audio) }
            stream.stopCapture { _ in }
        }
        stopped(message)
    }
}

extension ScreenShare: SCContentSharingPickerObserver, SCStreamDelegate {
    nonisolated func contentSharingPicker(_ picker: SCContentSharingPicker, didUpdateWith filter: SCContentFilter,
                                          for stream: SCStream?) {
        guard stream == nil else { return }
        Task { @MainActor [weak self] in await self?.begin(filter) }
    }
    nonisolated func contentSharingPicker(_ picker: SCContentSharingPicker, didCancelFor stream: SCStream?) {
        Task { @MainActor [weak self] in self?.finish() }
    }
    nonisolated func contentSharingPickerStartDidFailWithError(_ error: Error) {
        Task { @MainActor [weak self] in self?.finish("화면 선택기를 열 수 없습니다.") }
    }
    nonisolated func stream(_ stream: SCStream, didStopWithError error: Error) {
        Task { @MainActor [weak self] in self?.finish("화면 공유가 중단되었습니다. 공유 대상과 화면 녹화 권한을 확인해 주세요.") }
    }
}
