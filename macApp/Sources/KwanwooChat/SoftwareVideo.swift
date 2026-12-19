@preconcurrency import Accelerate
import CoreGraphics
import Foundation
@preconcurrency import WebRTC

// On Macs without an available Metal device the WebRTC Metal view creates
// no backing view and raises an AppKit exception during constraint layout.
final class SoftwareVideo: NSObject, RTCVideoRenderer {
    private let queue = DispatchQueue(label: "com.kwanwoo.app.macchat.video", qos: .userInitiated)
    private let available = DispatchSemaphore(value: 1)
    private let display: @MainActor @Sendable (CGImage, Int) -> Void

    init(display: @escaping @MainActor @Sendable (CGImage, Int) -> Void) {
        self.display = display
    }

    func setSize(_ size: CGSize) {}

    func renderFrame(_ frame: RTCVideoFrame?) {
        // Drop a frame rather than retaining a backlog of camera pixels.
        guard let frame, available.wait(timeout: .now()) == .success else { return }
        let rotation = Int(frame.rotation.rawValue)
        queue.async { [available, display] in
            let image = Self.image(frame)
            DispatchQueue.main.async {
                defer { available.signal() }
                if let image { display(image, rotation) }
            }
        }
    }

    private static func image(_ frame: RTCVideoFrame) -> CGImage? {
        let planes = frame.buffer.toI420()
        let width = Int(planes.width), height = Int(planes.height)
        guard width > 0, height > 0,
              let canvas = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                     space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue)
        else { return nil }
        var range = vImage_YpCbCrPixelRange(Yp_bias: 16, CbCr_bias: 128, YpRangeMax: 235, CbCrRangeMax: 240,
                                             YpMax: 255, YpMin: 0, CbCrMax: 255, CbCrMin: 0)
        var conversion = vImage_YpCbCrToARGB()
        let flags = vImage_Flags(kvImageNoFlags)
        guard vImageConvert_YpCbCrToARGB_GenerateConversion(kvImage_YpCbCrToARGBMatrix_ITU_R_601_4, &range,
            &conversion, kvImage420Yp8_Cb8_Cr8, kvImageARGB8888, flags) == kvImageNoError else { return nil }
        func plane(_ address: UnsafePointer<UInt8>, _ stride: Int32, chroma: Bool) -> vImage_Buffer {
            vImage_Buffer(data: UnsafeMutableRawPointer(mutating: address),
                          height: vImagePixelCount(chroma ? planes.chromaHeight : planes.height),
                          width: vImagePixelCount(chroma ? planes.chromaWidth : planes.width), rowBytes: Int(stride))
        }
        var y = plane(planes.dataY, planes.strideY, chroma: false)
        var u = plane(planes.dataU, planes.strideU, chroma: true)
        var v = plane(planes.dataV, planes.strideV, chroma: true)
        var dest = vImage_Buffer(data: canvas.data, height: vImagePixelCount(height), width: vImagePixelCount(width),
                                 rowBytes: canvas.bytesPerRow)
        let status = withExtendedLifetime(planes) {
            vImageConvert_420Yp8_Cb8_Cr8ToARGB8888(&y, &u, &v, &dest, &conversion, nil, 255, flags)
        }
        return status == kvImageNoError ? canvas.makeImage() : nil
    }
}
