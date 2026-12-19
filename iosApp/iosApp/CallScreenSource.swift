import CoreImage
import Darwin
import Foundation
import WebRTC

// Listen only while the in-call system picker is open, and accept a single broadcast.
final class CallScreenSource {
    private var listener: DispatchSourceRead?
    private var reader: DispatchSourceRead?
    private let queue = DispatchQueue(label: "call.screen.frames", qos: .userInitiated)
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let source: RTCVideoSource
    private let capturer: RTCVideoCapturer
    private var buffer = Data()
    private let available = DispatchSemaphore(value: 1)
    private(set) var active = false
    var started: (() -> Void)?
    var stopped: (() -> Void)?

    init?(source: RTCVideoSource) {
        guard let fd = CallSocket.open(listener: true) else { return nil }
        self.source = source
        capturer = RTCVideoCapturer(delegate: source)
        let incoming = DispatchSource.makeReadSource(fileDescriptor: fd, queue: .main)
        listener = incoming
        incoming.setCancelHandler { close(fd) }
        incoming.setEventHandler { [weak self] in self?.acceptBroadcast(fd) }
        incoming.resume()
    }

    private func acceptBroadcast(_ fd: Int32) {
        guard listener != nil else { return }
        let client = accept(fd, nil, nil)
        guard client >= 0 else { return }
        stopListening()
        let stream = DispatchSource.makeReadSource(fileDescriptor: client, queue: queue)
        reader = stream
        stream.setCancelHandler { close(client) }
        stream.setEventHandler { [weak self] in
            autoreleasepool { self?.readFrames(client, stream: stream) }
        }
        stream.resume()
    }

    private func readFrames(_ client: Int32, stream: DispatchSourceRead) {
        var bytes = [UInt8](repeating: 0, count: 65_536)
        let count = recv(client, &bytes, bytes.count, MSG_DONTWAIT)
        if count < 0 && (errno == EINTR || errno == EAGAIN) { return }
        guard count > 0 else { disconnected(stream); return }
        buffer.append(contentsOf: bytes.prefix(count))
        while buffer.count >= 4 {
            let size = buffer.prefix(4).reduce(0) { ($0 << 8) | Int($1) }
            guard size > 0, size <= CallSocket.maximumFrame else { disconnected(stream); return }
            guard buffer.count >= 4 + size else { return }
            let jpeg = Data(buffer.dropFirst(4).prefix(size))
            buffer.removeFirst(size + 4)
            guard available.wait(timeout: .now()) == .success else { continue }
            guard let frame = decode(jpeg) else { available.signal(); continue }
            DispatchQueue.main.async { [weak self] in
                guard let self, self.reader != nil else { return }
                defer { self.available.signal() }
                if !self.active {
                    self.active = true
                    self.started?()
                }
                guard self.active else { return }
                self.source.capturer(self.capturer, didCapture: frame)
            }
        }
    }

    private func decode(_ data: Data) -> RTCVideoFrame? {
        guard let image = CIImage(data: data),
              image.extent.width <= 1290, image.extent.height <= 1290 else { return nil }
        let width = Int(image.extent.width) & ~1
        let height = Int(image.extent.height) & ~1
        var pixels: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey: [:] as [String: Any]] as CFDictionary
        guard CVPixelBufferCreate(nil, width, height, kCVPixelFormatType_32BGRA, attributes, &pixels) == kCVReturnSuccess,
              let pixels else { return nil }
        context.render(image, to: pixels)
        let timestamp = Int64(DispatchTime.now().uptimeNanoseconds)
        return RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer: pixels), rotation: ._0, timeStampNs: timestamp)
    }

    private func disconnected(_ stream: DispatchSourceRead) {
        // EOF stays readable. Stop dispatching reads before scheduling the UI transition.
        stream.cancel()
        DispatchQueue.main.async { [weak self] in
            guard let self, self.reader != nil else { return }
            self.stopped?()
        }
    }

    private func stopListening() {
        guard let listener else { return }
        listener.cancel()
        self.listener = nil
        if let path = CallSocket.path { unlink(path) }
    }

    func stop() {
        stopListening()
        reader?.cancel()
        reader = nil
        active = false
    }
}
