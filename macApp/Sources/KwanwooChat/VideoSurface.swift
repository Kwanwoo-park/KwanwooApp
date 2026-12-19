import SwiftUI
@preconcurrency import WebRTC

// The track outlives a tile when the call is minimized or a participant is
// enlarged. Attach only while visible and detach the exact same renderer.
struct VideoSurface: NSViewRepresentable {
    let track: RTCVideoTrack

    func makeNSView(context: Context) -> VideoContainer { VideoContainer(frame: .zero) }
    func updateNSView(_ view: VideoContainer, context: Context) { view.setTrack(track) }
    static func dismantleNSView(_ view: VideoContainer, coordinator: ()) { view.setTrack(nil) }
}

final class VideoContainer: NSView, RTCVideoViewDelegate {
    private let metal: RTCMTLNSVideoView?
    private var renderer: (any RTCVideoRenderer)?
    private var track: RTCVideoTrack?
    private var videoSize: CGSize = .zero
    private var generation = 0
    private(set) var image: CGImage?
    private var rotation = 0

    init(frame: NSRect, useMetal: Bool = true) {
        metal = useMetal && RTCMTLNSVideoView.isMetalAvailable() ? RTCMTLNSVideoView(frame: frame) : nil
        super.init(frame: frame)
        if let metal {
            metal.delegate = self
            addSubview(metal)
        } else {
            wantsLayer = true
        }
    }
    required init?(coder: NSCoder) { nil }

    func setTrack(_ next: RTCVideoTrack?) {
        guard track !== next else { return }
        if let renderer { track?.remove(renderer) }
        generation += 1
        let version = generation
        renderer = nil
        metal?.renderFrame(nil)
        image = nil
        needsDisplay = true
        track = next
        guard let next else { return }
        let output: any RTCVideoRenderer
        if let metal { output = metal }
        else {
            output = SoftwareVideo { [weak self] image, rotation in
                guard let self, self.generation == version else { return }
                self.image = image
                self.rotation = rotation
                self.needsDisplay = true
            }
        }
        renderer = output
        next.add(output)
    }

    override func draw(_ dirtyRect: NSRect) {
        guard metal == nil, let context = NSGraphicsContext.current?.cgContext else { return }
        context.setFillColor(CGColor(gray: 0, alpha: 1))
        context.fill(bounds)
        guard let image else { return }
        let width = CGFloat(image.width), height = CGFloat(image.height)
        let rotated = rotation == 90 || rotation == 270
        let scale = min(bounds.width / (rotated ? height : width), bounds.height / (rotated ? width : height))
        context.saveGState()
        context.translateBy(x: bounds.midX, y: bounds.midY)
        context.rotate(by: -CGFloat(rotation) * .pi / 180)
        context.scaleBy(x: scale, y: scale)
        context.draw(image, in: CGRect(x: -width / 2, y: -height / 2, width: width, height: height))
        context.restoreGState()
    }

    nonisolated func videoView(_ videoView: any RTCVideoRenderer, didChangeVideoSize size: CGSize) {
        DispatchQueue.main.async { [weak self] in
            self?.videoSize = size
            self?.needsLayout = true
        }
    }

    override func layout() {
        super.layout()
        guard let renderer = metal else { return }
        guard videoSize.width > 0, videoSize.height > 0 else { renderer.frame = bounds; return }
        let scale = min(bounds.width / videoSize.width, bounds.height / videoSize.height)
        let size = CGSize(width: videoSize.width * scale, height: videoSize.height * scale)
        renderer.frame = NSRect(x: (bounds.width - size.width) / 2, y: (bounds.height - size.height) / 2,
                                width: size.width, height: size.height).integral
    }
}
