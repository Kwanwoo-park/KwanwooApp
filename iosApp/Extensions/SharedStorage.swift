import Foundation

enum SharedStorage {
    static var directory: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "StudyAppGroup") as? String else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?
            .appendingPathComponent("mobile", isDirectory: true)
    }
}
