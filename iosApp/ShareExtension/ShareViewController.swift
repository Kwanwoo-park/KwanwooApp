import UIKit
import UniformTypeIdentifiers
import ImageIO

private enum ShareError: LocalizedError {
    case unavailable, oversized, unsupported
    var errorDescription: String? {
        switch self {
        case .unavailable: return "공유한 항목을 열 수 없습니다."
        case .oversized: return "사진은 한 장에 20MB까지 공유할 수 있습니다."
        case .unsupported: return "지원하지 않는 사진 형식입니다."
        }
    }
}

private struct Payload: Encodable {
    let text: String
    let files: [String]
}

final class ShareViewController: UIViewController {
    private let status = UILabel()
    private let editor = UITextView()
    private let save = UIButton(type: .system)
    private var staging: URL?
    private var names = [String]()
    private var loading: Task<Void, Never>?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        let cancel = UIButton(type: .system)
        cancel.setTitle("취소", for: .normal)
        cancel.addTarget(self, action: #selector(cancelShare), for: .touchUpInside)
        save.setTitle("초안 저장", for: .normal)
        save.addTarget(self, action: #selector(saveShare), for: .touchUpInside)
        save.isEnabled = false
        status.text = "공유한 항목을 불러오는 중…"
        status.numberOfLines = 0
        status.font = .preferredFont(forTextStyle: .headline)
        editor.font = .preferredFont(forTextStyle: .body)
        let controls = UIStackView(arrangedSubviews: [cancel, UIView(), save])
        let stack = UIStackView(arrangedSubviews: [controls, status, editor])
        stack.axis = .vertical
        stack.spacing = 12
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        let layout = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: layout.topAnchor, constant: 16),
            stack.leadingAnchor.constraint(equalTo: layout.leadingAnchor, constant: 20),
            stack.trailingAnchor.constraint(equalTo: layout.trailingAnchor, constant: -20),
            stack.bottomAnchor.constraint(equalTo: view.keyboardLayoutGuide.topAnchor, constant: -12)
        ])
        loading = Task { do { try await loadItems() } catch { status.text = error.localizedDescription } }
    }

    private func loadItems() async throws {
        guard let root = SharedStorage.directory else { throw ShareError.unavailable }
        let inbox = root.appendingPathComponent("inbox", isDirectory: true)
        let id = "\(Int64(Date().timeIntervalSince1970 * 1000))_\(UUID().uuidString.lowercased())"
        let folder = inbox.appendingPathComponent("." + id, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        staging = folder
        let items = extensionContext?.inputItems as? [NSExtensionItem] ?? []
        var text = [String]()
        for item in items {
            if let caption = item.attributedContentText?.string, !caption.isEmpty { text.append(caption) }
            for provider in item.attachments ?? [] {
                try Task.checkCancellation()
                if provider.hasItemConformingToTypeIdentifier(UTType.image.identifier) {
                    guard names.count < 10 else { throw ShareError.unavailable }
                    names.append(try await copyImage(provider, into: folder))
                } else if provider.hasItemConformingToTypeIdentifier(UTType.url.identifier) {
                    if let url = try await provider.loadItem(forTypeIdentifier: UTType.url.identifier) as? URL,
                       ["https", "http"].contains(url.scheme?.lowercased() ?? "") { text.append(url.absoluteString) }
                } else if provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier),
                          let value = try await provider.loadItem(forTypeIdentifier: UTType.plainText.identifier) as? String {
                    text.append(value)
                }
            }
        }
        try Task.checkCancellation()
        editor.text = text.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }.joined(separator: "\n")
        guard !names.isEmpty || !editor.text.isEmpty else { throw ShareError.unavailable }
        status.text = names.isEmpty ? "저장 후 Kwanwoo를 열면 메모를 이어서 작성합니다." : "사진 \(names.count)장 · 저장 후 Kwanwoo에서 게시글을 작성합니다."
        save.isEnabled = true
    }

    private func copyImage(_ provider: NSItemProvider, into folder: URL) async throws -> String {
        try await withCheckedThrowingContinuation { continuation in
            provider.loadFileRepresentation(forTypeIdentifier: UTType.image.identifier) { url, error in
                do {
                    guard let url else { throw error ?? ShareError.unavailable }
                    guard (try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) <= 20 * 1024 * 1024 else { throw ShareError.oversized }
                    guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
                          let uti = CGImageSourceGetType(source) as String? else { throw ShareError.unsupported }
                    let extensions = [UTType.jpeg.identifier: "jpg", UTType.png.identifier: "png", UTType.gif.identifier: "gif"]
                    let name = "photo-\(UUID().uuidString.lowercased()).\(extensions[uti] ?? "jpg")"
                    let output = folder.appendingPathComponent(name)
                    if extensions[uti] != nil {
                        try FileManager.default.copyItem(at: url, to: output)
                    } else {
                        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true,
                            kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: 4096]
                        guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary),
                              let dest = CGImageDestinationCreateWithURL(output as CFURL, UTType.jpeg.identifier as CFString, 1, nil)
                        else { throw ShareError.unsupported }
                        CGImageDestinationAddImage(dest, image, [kCGImageDestinationLossyCompressionQuality: 0.85] as CFDictionary)
                        guard CGImageDestinationFinalize(dest) else { throw ShareError.unsupported }
                    }
                    continuation.resume(returning: name)
                } catch { continuation.resume(throwing: error) }
            }
        }
    }

    @objc private func saveShare() {
        guard let folder = staging else { return }
        do {
            let text = editor.text ?? ""
            guard text.utf16.count <= 20_000, !names.isEmpty || !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                status.text = "내용은 1자부터 20,000자까지 입력할 수 있습니다."
                return
            }
            let data = try JSONEncoder().encode(Payload(text: text, files: names))
            try data.write(to: folder.appendingPathComponent("manifest.json"), options: .atomic)
            let destination = folder.deletingLastPathComponent().appendingPathComponent(String(folder.lastPathComponent.dropFirst()))
            try FileManager.default.moveItem(at: folder, to: destination)
            staging = nil
            extensionContext?.completeRequest(returningItems: nil)
        } catch { status.text = error.localizedDescription }
    }

    @objc private func cancelShare() {
        loading?.cancel()
        if let staging { try? FileManager.default.removeItem(at: staging) }
        extensionContext?.cancelRequest(withError: NSError(domain: NSCocoaErrorDomain, code: NSUserCancelledError))
    }
}
