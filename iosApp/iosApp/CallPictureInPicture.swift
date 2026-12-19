import AVKit
import UIKit
import WebRTC

/// AVKit renders the selected participant independently of the Compose call screen.
final class CallPictureInPicture: NSObject, AVPictureInPictureControllerDelegate {
    private weak var source: UIView?
    private var controller: AVPictureInPictureController?
    private var observation: NSKeyValueObservation?
    private let content = AVPictureInPictureVideoCallViewController()
    private let display = CallVideoDisplay()
    private var track: RTCVideoTrack?
    private var displaying = false
    var visibilityChanged: (() -> Void)?

    var visible: Bool {
        displaying && controller?.isPictureInPictureSuspended == false
    }

    override init() {
        super.init()
        content.preferredContentSize = CGSize(width: 480, height: 360)
        content.view = display
    }

    func show(_ track: RTCVideoTrack, from view: UIView) {
        guard AVPictureInPictureController.isPictureInPictureSupported() else { return }
        if self.track !== track {
            if displaying { self.track?.remove(display) }
            self.track = track
            if displaying { track.add(display) }
        }
        if source === view { return }
        source = view
        let input = AVPictureInPictureController.ContentSource(
            activeVideoCallSourceView: view, contentViewController: content)
        if let controller {
            controller.contentSource = input
            return
        }
        let controller = AVPictureInPictureController(contentSource: input)
        controller.delegate = self
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        self.controller = controller
        observation = controller.observe(\.isPictureInPictureSuspended) { [weak self] _, _ in
            DispatchQueue.main.async { self?.visibilityChanged?() }
        }
    }

    func pictureInPictureControllerWillStartPictureInPicture(_ controller: AVPictureInPictureController) {
        if !displaying { track?.add(display) }
        displaying = true
        visibilityChanged?()
    }

    func pictureInPictureControllerDidStartPictureInPicture(_ controller: AVPictureInPictureController) {
        visibilityChanged?()
    }

    func pictureInPictureControllerDidStopPictureInPicture(_ controller: AVPictureInPictureController) {
        stopDisplaying()
    }

    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    failedToStartPictureInPictureWithError error: Error) {
        stopDisplaying()
    }

    func pictureInPictureController(_ controller: AVPictureInPictureController,
                                    restoreUserInterfaceForPictureInPictureStopWithCompletionHandler done: @escaping (Bool) -> Void) {
        done(source != nil)
    }

    private func stopDisplaying() {
        if displaying { track?.remove(display) }
        displaying = false
        display.flush()
        visibilityChanged?()
    }

    func close() {
        observation = nil
        controller?.delegate = nil
        controller?.stopPictureInPicture()
        controller = nil
        source = nil
        stopDisplaying()
        track = nil
    }
}

private final class CallVideoDisplay: UIView, RTCVideoRenderer {
    private let video = AVSampleBufferDisplayLayer()
    private var angle = 0
    private let slot = DispatchSemaphore(value: 1)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        video.videoGravity = .resizeAspect
        layer.addSublayer(video)
    }

    required init?(coder: NSCoder) { fatalError("Programmatic view") }

    override func layoutSubviews() {
        super.layoutSubviews()
        let rotated = angle == 90 || angle == 270
        video.bounds = CGRect(x: 0, y: 0, width: rotated ? bounds.height : bounds.width,
                              height: rotated ? bounds.width : bounds.height)
        video.position = CGPoint(x: bounds.midX, y: bounds.midY)
        video.setAffineTransform(CGAffineTransform(rotationAngle: CGFloat(angle) * .pi / 180))
    }

    func setSize(_ size: CGSize) {}
    func flush() { video.flushAndRemoveImage() }

    func renderFrame(_ frame: RTCVideoFrame?) {
        guard let frame, slot.wait(timeout: .now()) == .success else { return }
        guard let pixels = Self.pixels(frame.buffer) else { slot.signal(); return }
        var description: CMVideoFormatDescription?
        CMVideoFormatDescriptionCreateForImageBuffer(allocator: kCFAllocatorDefault,
            imageBuffer: pixels, formatDescriptionOut: &description)
        guard let description else { slot.signal(); return }
        var timing = CMSampleTimingInfo(duration: .invalid, presentationTimeStamp: CMClockGetTime(CMClockGetHostTimeClock()),
                                        decodeTimeStamp: .invalid)
        var sample: CMSampleBuffer?
        CMSampleBufferCreateReadyWithImageBuffer(allocator: kCFAllocatorDefault, imageBuffer: pixels,
            formatDescription: description, sampleTiming: &timing, sampleBufferOut: &sample)
        guard let sample else { slot.signal(); return }
        let rotation = Int(frame.rotation.rawValue)
        DispatchQueue.main.async { [self] in
            defer { slot.signal() }
            if angle != rotation {
                angle = rotation
                setNeedsLayout()
            }
            if video.status == .failed { video.flush() }
            if video.isReadyForMoreMediaData { video.enqueue(sample) }
        }
    }

    // Hardware decoders already supply Core Video buffers. Interleave chroma for software I420 decoders.
    private static func pixels(_ buffer: RTCVideoFrameBuffer) -> CVPixelBuffer? {
        if let native = buffer as? RTCCVPixelBuffer { return native.pixelBuffer }
        let src = buffer.toI420()
        let width = Int(src.width), height = Int(src.height)
        var result: CVPixelBuffer?
        let options = [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary
        guard CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
                                  options, &result) == kCVReturnSuccess, let result,
              CVPixelBufferLockBaseAddress(result, []) == kCVReturnSuccess else { return nil }
        defer { CVPixelBufferUnlockBaseAddress(result, []) }
        guard let luma = CVPixelBufferGetBaseAddressOfPlane(result, 0),
              let chroma = CVPixelBufferGetBaseAddressOfPlane(result, 1) else { return nil }
        let yStride = CVPixelBufferGetBytesPerRowOfPlane(result, 0)
        let uvStride = CVPixelBufferGetBytesPerRowOfPlane(result, 1)
        for row in 0..<height {
            memcpy(luma.advanced(by: row * yStride), src.dataY.advanced(by: row * Int(src.strideY)), width)
        }
        for row in 0..<Int(src.chromaHeight) {
            let to = chroma.advanced(by: row * uvStride).assumingMemoryBound(to: UInt8.self)
            let u = src.dataU.advanced(by: row * Int(src.strideU))
            let v = src.dataV.advanced(by: row * Int(src.strideV))
            for col in 0..<Int(src.chromaWidth) {
                to[2 * col] = u[col]
                to[2 * col + 1] = v[col]
            }
        }
        return result
    }
}
