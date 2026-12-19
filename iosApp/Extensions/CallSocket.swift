import Darwin
import Foundation

// The App Group contains only the socket name. Video frames never go to disk.
enum CallSocket {
    static let maximumFrame = 1_048_576

    static var path: String? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "StudyAppGroup") as? String,
              let root = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) else { return nil }
        return root.appendingPathComponent("call.sock").path
    }

    static func open(listener: Bool) -> Int32? {
        guard let path else { return nil }
        var address = sockaddr_un()
        let bytes = Array(path.utf8) + [0]
        guard bytes.count <= MemoryLayout.size(ofValue: address.sun_path) else { return nil }
        address.sun_family = sa_family_t(AF_UNIX)
        address.sun_len = UInt8(MemoryLayout<sockaddr_un>.size)
        withUnsafeMutableBytes(of: &address.sun_path) { $0.copyBytes(from: bytes) }
        let fd = socket(AF_UNIX, SOCK_STREAM, 0)
        guard fd >= 0 else { return nil }
        var noSignal: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, &noSignal, socklen_t(MemoryLayout<Int32>.size))
        if listener { unlink(path) }
        let length = socklen_t(address.sun_len)
        let opened = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { addr in
                if listener {
                    return bind(fd, addr, length) == 0 && listen(fd, 1) == 0 && fcntl(fd, F_SETFL, O_NONBLOCK) == 0
                }
                return connect(fd, addr, length) == 0
            }
        }
        guard opened else { close(fd); return nil }
        return fd
    }
}
