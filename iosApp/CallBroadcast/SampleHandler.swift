import CoreImage
import Darwin
import ReplayKit

final class SampleHandler: RPBroadcastSampleHandler {
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let queue = DispatchQueue(label: "call.broadcast")
    private var connection: DispatchSourceRead?
    private var lastFrame: TimeInterval = 0

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        queue.sync {
            guard let fd = CallSocket.open(listener: false) else { finish(); return }
            var timeout = timeval(tv_sec: 2, tv_usec: 0)
            setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))
            let monitor = DispatchSource.makeReadSource(fileDescriptor: fd, queue: queue)
            monitor.setCancelHandler { close(fd) }
            // The app never writes. EOF means the call ended, locked or stopped sharing.
            monitor.setEventHandler { [weak self] in self?.finish() }
            connection = monitor
            monitor.resume()
        }
    }

    override func broadcastFinished() {
        queue.sync {
            connection?.cancel()
            connection = nil
        }
        context.clearCaches()
    }

    private func finish() {
        connection?.cancel()
        connection = nil
        let error = NSError(domain: "CallBroadcast", code: 1,
                            userInfo: [NSLocalizedDescriptionKey: "통화 화면 공유가 종료되었습니다."])
        DispatchQueue.main.async { [weak self] in self?.finishBroadcastWithError(error) }
    }

    override func processSampleBuffer(_ buffer: CMSampleBuffer, with type: RPSampleBufferType) {
        // WebRTC owns the microphone. Never forward ReplayKit microphone or system audio.
        guard type == .video, let pixels = CMSampleBufferGetImageBuffer(buffer) else { return }
        let now = ProcessInfo.processInfo.systemUptime
        guard now - lastFrame >= 0.1 else { return }
        lastFrame = now
        autoreleasepool {
            var image = CIImage(cvPixelBuffer: pixels)
            if let value = CMGetAttachment(buffer, key: RPVideoSampleOrientationKey as CFString,
                                            attachmentModeOut: nil) as? NSNumber {
                image = image.oriented(forExifOrientation: value.int32Value)
            }
            let scale = min(1, 1280 / max(image.extent.width, image.extent.height))
            image = image.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
            guard let data = context.jpegRepresentation(of: image, colorSpace: colorSpace,
                options: [kCGImageDestinationLossyCompressionQuality as CIImageRepresentationOption: 0.72]),
                !data.isEmpty, data.count <= CallSocket.maximumFrame else { return }
            var size = UInt32(data.count).bigEndian
            var packet = Data(bytes: &size, count: 4)
            packet.append(data)
            // Backpressure stays on the ReplayKit callback. No frame queue accumulates in the extension.
            queue.sync {
                guard let fd = connection?.handle else { return }
                packet.withUnsafeBytes { bytes in
                    var offset = 0
                    while offset < bytes.count {
                        let sent = send(Int32(fd), bytes.baseAddress!.advanced(by: offset), bytes.count - offset, 0)
                        if sent < 0 && errno == EINTR { continue }
                        guard sent > 0 else { finish(); return }
                        offset += sent
                    }
                }
            }
        }
    }
}
