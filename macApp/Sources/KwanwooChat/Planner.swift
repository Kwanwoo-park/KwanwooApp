import Foundation
import Observation

@MainActor @Observable
final class Planner {
    let api: ChatAPI
    private(set) var settings: [String: RoomSettings] = [:]
    private(set) var agenda: Agenda?
    private(set) var preview = false
    private var synchronized = Date.distantPast
    private var cachedMute: [String: (Bool, Date)] = [:]
    private var generation = 0
    private var previewVersion = 0
    private var muteVersions: [String: Int] = [:]

    init(api: ChatAPI) { self.api = api }

    func row(_ room: String) -> RoomSettings {
        settings[room] ?? RoomSettings(roomId: room, placement: .standard, bypassQuiet: false)
    }

    func list(_ rooms: [Room], archived: Bool) -> [Room] {
        let filtered = rooms.filter { (row($0.id).placement == .archived) == archived }
        return filtered.filter { row($0.id).placement == .pinned } + filtered.filter { row($0.id).placement != .pinned }
    }

    func refresh() async throws {
        let current = generation
        async let rooms = api.organizerRooms()
        async let snapshot = api.agenda()
        let (entries, value) = try await (rooms, snapshot)
        guard current == generation else { return }
        settings = Dictionary(entries.map { ($0.roomId, $0) }, uniquingKeysWith: { _, last in last })
        agenda = value
        synchronized = Date()
    }

    func place(_ room: String, placement: Placement? = nil, bypass: Bool? = nil) async throws {
        try await api.settings(room, placement: placement, bypass: bypass)
        generation += 1
        var entry = row(room)
        if let placement { entry.placement = placement }
        if let bypass { entry.bypassQuiet = bypass }
        settings[room] = entry
    }

    func previewSetting(_ value: Bool? = nil) async throws {
        let version = previewVersion
        do {
            let result = try await api.push(enabled: value)
            guard version == previewVersion || value != nil else { return }
            if value != nil { previewVersion += 1 }
            preview = result
        } catch {
            if value == nil && version == previewVersion { preview = false }
            throw error
        }
    }

    func mute(_ room: String, value: Bool? = nil) async throws -> Bool {
        let version = muteVersions[room]
        let result = try await api.push(room: room, enabled: value)
        if version != muteVersions[room], value == nil { return cachedMute[room]?.0 ?? true }
        if value != nil { muteVersions[room, default: 0] += 1 }
        cachedMute[room] = (result, Date())
        return result
    }

    func allowsAlert(_ room: String, at date: Date = Date()) async throws -> Bool {
        if Date().timeIntervalSince(synchronized) > 45 {
            try await refresh()
            try await previewSetting()
        }
        if !row(room).bypassQuiet && agenda?.quiet.contains(KoreaTime.stamp(date, timeOnly: true)) == true {
            return false
        }
        if let (muted, time) = cachedMute[room], Date().timeIntervalSince(time) < 30 { return !muted }
        return try await !mute(room)
    }
}
