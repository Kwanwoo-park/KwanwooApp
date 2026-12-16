import Foundation

enum SharedStorage {
    static let todoWidgetKind = "TodoWidget"
    static var todoSnapshot: URL? { directory?.appendingPathComponent("todos.json") }

    static var directory: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "StudyAppGroup") as? String else { return nil }
        let environment = Bundle.main.object(forInfoDictionaryKey: "StudyEnvironment") as? String ?? "production"
        let host = Bundle.main.object(forInfoDictionaryKey: "StudyHost") as? String ?? ""
        let folder = environment == "production" ? "mobile" : "mobile-\(environment)-\(host)"
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?
            .appendingPathComponent(folder, isDirectory: true)
    }
}
