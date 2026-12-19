import Foundation
import ImageIO
import UniformTypeIdentifiers

struct Attachment: Identifiable, Sendable {
    static let limit = 10
    static let maxBytes = 20 * 1024 * 1024
    let id: UUID
    let data: Data
    let thumbnail: CGImage
    let ext: String
    var mime: String { ext == "jpg" ? "image/jpeg" : "image/\(ext)" }

    init(data: Data, id: UUID = UUID()) throws {
        self.id = id
        guard !data.isEmpty, data.count <= Self.maxBytes else {
            throw ChatError.rejected(400, "사진 한 장의 크기는 최대 20MB입니다.")
        }
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let type = CGImageSourceGetType(source) as String?,
              let image = PhotoLoader.decode(source, size: 144) else {
            throw ChatError.rejected(400, "선택한 사진을 읽을 수 없습니다.")
        }
        switch type {
        case UTType.jpeg.identifier: ext = "jpg"
        case UTType.png.identifier: ext = "png"
        case UTType.gif.identifier: ext = "gif"
        default: throw ChatError.rejected(400, "JPG, PNG, GIF 사진을 선택해 주세요.")
        }
        self.data = data
        thumbnail = image
    }

    static func read(_ urls: [URL], remaining: Int) async throws -> [Attachment] {
        guard urls.count <= remaining else { throw ChatError.rejected(400, "사진은 한 번에 최대 10장까지 보낼 수 있습니다.") }
        return try urls.map { url in
            try Task.checkCancellation()
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let info = try url.resourceValues(forKeys: [.fileSizeKey, .isRegularFileKey])
            guard info.isRegularFile == true, (info.fileSize ?? .max) <= maxBytes else {
                throw ChatError.rejected(400, "20MB 이하의 사진 파일을 선택해 주세요.")
            }
            return try Attachment(data: Data(contentsOf: url))
        }
    }
}

struct PhotoUpload: Sendable {
    let boundary = "Chat-\(UUID().uuidString)"
    let body: Data

    init(_ files: [Attachment]) throws {
        guard (1...Attachment.limit).contains(files.count) else {
            throw ChatError.rejected(400, "사진을 1~10장 선택해 주세요.")
        }
        var data = Data()
        data.reserveCapacity(files.reduce(0) { $0 + $1.data.count + 256 })
        for (index, file) in files.enumerated() {
            data.append(contentsOf: "--\(boundary)\r\n".utf8)
            data.append(contentsOf: "Content-Disposition: form-data; name=\"file\"; filename=\"photo\(index).\(file.ext)\"\r\n".utf8)
            data.append(contentsOf: "Content-Type: \(file.mime)\r\n\r\n".utf8)
            data.append(file.data)
            data.append(contentsOf: "\r\n".utf8)
        }
        data.append(contentsOf: "--\(boundary)--\r\n".utf8)
        body = data
    }
}

struct RoomGallery: Decodable {
    struct Item: Decodable, Identifiable {
        let id: Int
        let messageId: String
        let imgSrc: String
        let sentAt: String?
        let senderName: String?
    }

    let images: [Item]
    let nextCursor: Int?
}

extension ChatAPI {
    func upload(_ files: [Attachment], room: String) async throws -> Outgoing {
        struct Receipt: Decodable { let result: Int; let messageId: String }
        let reply = try await request("/api/chat/sendImage", query: ["roomId": room], method: "POST",
                                      upload: PhotoUpload(files))
        let receipt = try JSONDecoder().decode(Receipt.self, from: reply.data)
        guard receipt.result == 1, let uuid = UUID(uuidString: receipt.messageId),
              uuid.uuidString.lowercased() == receipt.messageId else { throw ChatError.invalidResponse }
        return Outgoing(id: receipt.messageId, roomId: room, message: "사진을 보냈습니다", type: "IMAGE")
    }

    func gallery(_ room: String, cursor: Int?) async throws -> RoomGallery {
        var query: [String: String] = [:]
        query["cursor"] = cursor.map(String.init)
        return try await call("/api/chat/rooms/\(key(room))/images", query: query)
    }
}

// Public image requests use an isolated session without account headers or disk caching.
actor PhotoLoader {
    static let shared = PhotoLoader()
    private let session: URLSession
    private let cache = NSCache<NSString, CGImage>()

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.timeoutIntervalForRequest = 30
        session = URLSession(configuration: config)
        cache.totalCostLimit = 80 * 1024 * 1024
    }

    nonisolated static func decode(_ source: CGImageSource, size: Int) -> CGImage? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: size
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    nonisolated static func url(_ path: String) -> URL? {
        guard let raw = path.nonempty, let url = URL(string: raw, relativeTo: URL(string: "https://\(ChatAPI.host)/"))?.absoluteURL,
              url.scheme == "https", let host = url.host?.lowercased(), url.user == nil, url.password == nil,
              url.port == nil || url.port == 443,
              host == ChatAPI.host || host == "kwanwoo.site" || host.hasSuffix(".amazonaws.com") || host.hasSuffix(".cloudfront.net")
        else { return nil }
        return url
    }

    func viewer(_ path: String) async throws -> PhotoSequence {
        guard let url = Self.url(path) else { throw ChatError.invalidResponse }
        let (data, response) = try await session.data(from: url)
        try Task.checkCancellation()
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw ChatError.invalidResponse }
        return try PhotoSequence(data: data)
    }

    func load(_ path: String, pixels: Int) async throws -> CGImage {
        guard let url = Self.url(path) else { throw ChatError.invalidResponse }
        let key = "\(pixels):\(url.absoluteString)" as NSString
        if let image = cache.object(forKey: key) { return image }
        let (data, response) = try await session.data(from: url)
        try Task.checkCancellation()
        guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= Attachment.maxBytes,
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = Self.decode(source, size: pixels) else { throw ChatError.invalidResponse }
        cache.setObject(image, forKey: key, cost: image.height * image.bytesPerRow)
        return image
    }
}

// Decode one frame at a time, outside the main actor. Leave list thumbnails static.
actor PhotoSequence {
    nonisolated let count: Int
    private let source: CGImageSource
    init(data: Data) throws {
        guard data.count <= Attachment.maxBytes, let source = CGImageSourceCreateWithData(data as CFData, nil),
              CGImageSourceGetCount(source) > 0 else { throw ChatError.invalidResponse }
        self.source = source
        count = CGImageSourceGetType(source) as String? == UTType.gif.identifier ? CGImageSourceGetCount(source) : 1
    }

    func frame(_ index: Int) throws -> (image: CGImage, delay: Double) {
        if count == 1, let image = PhotoLoader.decode(source, size: 4096) { return (image, 0) }
        guard (0..<count).contains(index),
              let image = CGImageSourceCreateThumbnailAtIndex(source, index, [
                kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 1440,
                kCGImageSourceShouldCache: false, kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
        else { throw ChatError.invalidResponse }
        let props = CGImageSourceCopyPropertiesAtIndex(source, index, nil) as? [CFString: Any]
        let gif = props?[kCGImagePropertyGIFDictionary] as? [CFString: Any]
        let delay = (gif?[kCGImagePropertyGIFUnclampedDelayTime] ?? gif?[kCGImagePropertyGIFDelayTime]) as? Double ?? 0.1
        return (image, delay < 0.02 ? 0.1 : min(60, delay))
    }
}
