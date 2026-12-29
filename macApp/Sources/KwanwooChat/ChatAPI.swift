import Foundation

protocol Transport: Sendable {
    func fetch(_ request: URLRequest) async throws -> (Data, HTTPURLResponse)
    func open(_ request: URLRequest) -> any Socket
}

private final class NoRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

struct Network: Transport {
    private let session: URLSession

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForRequest = 20
        session = URLSession(configuration: config, delegate: NoRedirects(), delegateQueue: nil)
    }

    func fetch(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw ChatError.invalidResponse }
        return (data, http)
    }

    func open(_ request: URLRequest) -> any Socket {
        let socket = session.webSocketTask(with: request)
        socket.resume()
        return socket
    }
}

private struct Tokens: Decodable {
    let accessToken: String
    let refreshToken: String
    let accessTokenExpiresAt: String?
    let member: Member?

    var needsRefresh: Bool {
        guard let raw = accessTokenExpiresAt,
              let expiry = (try? Date(raw, strategy: .iso8601.time(includingFractionalSeconds: true)))
                ?? (try? Date(raw, strategy: .iso8601)) else { return false }
        return expiry.timeIntervalSinceNow < 15
    }
}

private struct ResultBody: Decodable {
    let result: Int?
    let message: String?
}

private struct RoomList: Decodable { let list: [Room] }
private struct Created: Decodable {
    struct Reference: Decodable { let roomId: String }
    let room: Reference
}

struct AdminChallenge: Decodable, Error, Identifiable {
    let challenge: String
    let emailSent: Bool?
    let authenticator: Bool?
    let recoveryAvailable: Bool?
    var id: String { challenge }
}

struct Reply: Sendable {
    let data: Data
    let status: Int
    let hasNext: Bool
}

private struct Server: Sendable {
    static let host = "www.kwanwoo.site"
    let transport: any Transport

    func request(_ path: String, query: [String: String] = [:], body: [String: String]? = nil,
                 method: String? = nil, token: String? = nil, upload: PhotoUpload? = nil,
                 json: Data? = nil, binary: Data? = nil) async throws -> Reply {
        var url = URLComponents()
        url.scheme = "https"
        url.host = Self.host
        url.path = path
        if !query.isEmpty { url.queryItems = query.map(URLQueryItem.init) }
        // Spring interprets literal + as a space in query parameters.
        url.percentEncodedQuery = url.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let endpoint = url.url else { throw ChatError.invalidResponse }
        var request = URLRequest(url: endpoint)
        request.setValue("MACOS", forHTTPHeaderField: "X-Chat-Platform")
        if ["/api/mobile/auth/login", "/api/mobile/auth/oauth/exchange", "/api/mobile/auth/admin-login"].contains(path) {
            let key = "security.installation"
            let installation = UserDefaults.standard.string(forKey: key) ?? UUID().uuidString
            UserDefaults.standard.set(installation, forKey: key)
            request.setValue(installation, forHTTPHeaderField: "X-Study-Device")
        }
        let accept = path == "/member/search/detail" ? "text/html" : (path.contains("/files/") ? "*/*" : "application/json")
        request.setValue(accept, forHTTPHeaderField: "Accept")
        if let token { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        request.httpMethod = method ?? (body == nil ? "GET" : "POST")
        if let binary {
            request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
            request.httpBody = binary
        } else if let upload {
            request.setValue("multipart/form-data; boundary=\(upload.boundary)", forHTTPHeaderField: "Content-Type")
            request.httpBody = upload.body
            request.timeoutInterval = 120
        } else if let json {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = json
        } else if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONEncoder().encode(body)
        }
        let (data, response) = try await transport.fetch(request)
        let status = response.statusCode
        if path == "/member/search/detail", (300...399).contains(status),
           let location = response.value(forHTTPHeaderField: "Location"),
           URL(string: location, relativeTo: endpoint)?.path == "/member/login" {
            // The HTML detail route redirects on expiry. Reuse the normal token refresh and retry.
            throw ChatError.rejected(401, "로그인이 필요합니다.")
        }
        guard (200...299).contains(status) else {
            let parsed = try? JSONDecoder().decode(ResultBody.self, from: data)
            let seconds = Int(response.value(forHTTPHeaderField: "Retry-After") ?? "") ?? 0
            let fallback: String
            switch status {
            case 401: fallback = "이메일 또는 비밀번호를 확인해 주세요."
            case 403: fallback = "접근 권한이 없습니다."
            case 404: fallback = "요청한 대상을 찾을 수 없습니다."
            case 409: fallback = "다른 변경 사항이 있습니다. 입력한 내용을 복사하고 새로고침해 주세요."
            case 429, 503:
                fallback = seconds > 0 ? "\(seconds)초 후 다시 시도해 주세요." : "잠시 후 다시 시도해 주세요."
            default: fallback = "서버에서 요청을 처리하지 못했습니다. (\(status))"
            }
            if status == 403 && path.hasPrefix("/api/chat/message/") && parsed?.result == -3 {
                throw ChatError.expired
            }
            let message = parsed?.message?.nonempty ?? fallback
            throw ChatError.rejected(status, message, retryAfter: seconds)
        }
        return Reply(data: data, status: status, hasNext: response.value(forHTTPHeaderField: "X-Has-Next") == "true")
    }
}

// One instance per login. Requests from a closed session can never use a different account's tokens.
actor ChatAPI {
    nonisolated let member: Member
    private let server: Server
    private let store: (any SessionStore)?
    nonisolated var remembersLogin: Bool { store != nil }
    private var tokens: Tokens?
    private var renewing: Task<Tokens, Error>?

    private init(server: Server, tokens: Tokens, member: Member, store: (any SessionStore)?) {
        self.server = server
        self.store = store
        self.tokens = tokens
        self.member = member
    }

    static func login(email: String, password: String, transport: any Transport,
                      rememberIn store: (any SessionStore)? = nil) async throws -> ChatAPI {
        let server = Server(transport: transport)
        let response = try await server.request("/api/mobile/auth/login", body: ["email": email.trimmed, "password": password])
        return try await authenticated(server: server, response: response, store: store)
    }

    static func exchange(code: String, transport: any Transport,
                         rememberIn store: (any SessionStore)? = nil) async throws -> ChatAPI {
        let server = Server(transport: transport)
        let response = try await server.request("/api/mobile/auth/oauth/exchange", body: ["code": code])
        return try await authenticated(server: server, response: response, store: store)
    }

    static func verifyAdmin(_ pending: AdminChallenge, code: String, transport: any Transport,
                            rememberIn store: (any SessionStore)?) async throws -> ChatAPI {
        let server = Server(transport: transport)
        let response = try await server.request("/api/mobile/auth/admin-login", body: ["challenge": pending.challenge, "code": code])
        return try await authenticated(server: server, response: response, store: store)
    }

    private static func authenticated(server: Server, response: Reply, store: (any SessionStore)?) async throws -> ChatAPI {
        if response.status == 202 { throw try JSONDecoder().decode(AdminChallenge.self, from: response.data) }
        let auth = try JSONDecoder().decode(Tokens.self, from: response.data)
        guard let member = auth.member, !member.email.isEmpty, !auth.accessToken.isEmpty,
              !auth.refreshToken.isEmpty else { throw ChatError.invalidResponse }
        do {
            try store?.write(auth.refreshToken)
        } catch {
            _ = try? await server.request("/api/mobile/auth/logout", body: ["refreshToken": auth.refreshToken])
            throw error
        }
        return ChatAPI(server: server, tokens: auth, member: member, store: store)
    }

    static func restore(from store: any SessionStore, transport: any Transport) async throws -> ChatAPI? {
        guard let saved = try store.read() else { return nil }
        let server = Server(transport: transport)
        do {
            let response = try await server.request("/api/mobile/auth/refresh", body: ["refreshToken": saved])
            let auth = try JSONDecoder().decode(Tokens.self, from: response.data)
            guard !auth.refreshToken.isEmpty, !auth.accessToken.isEmpty else { throw ChatError.invalidResponse }
            // Rotation consumes the saved token, even if the profile request subsequently fails.
            try store.write(auth.refreshToken)
            let profile = try await server.request("/api/mobile/auth/me", token: auth.accessToken)
            let member = try JSONDecoder().decode(Member.self, from: profile.data)
            guard !member.email.isEmpty else { throw ChatError.invalidResponse }
            return ChatAPI(server: server, tokens: auth, member: member, store: store)
        } catch ChatError.rejected(401, _, _) {
            try store.clear()
            throw ChatError.expired
        }
    }

    func forget() throws {
        tokens = nil
        try store?.clear()
    }

    func logout() async throws {
        guard let current = tokens else { return }
        let removed = Result { try forget() }
        // If refresh was already in flight, revoke the replacement instead of the spent token.
        let latest = try? await renewing?.value
        _ = try await server.request("/api/mobile/auth/logout",
                                     body: ["refreshToken": (latest ?? current).refreshToken])
        try removed.get()
    }

    private func access(replacing rejected: String? = nil) async throws -> String {
        guard let old = tokens else { throw ChatError.expired }
        guard old.needsRefresh || rejected == old.accessToken else { return old.accessToken }
        // Non-cancellable, shared refresh. The server consumes a refresh token on first use.
        if renewing == nil {
            renewing = Task { [server] in
                let response = try await server.request("/api/mobile/auth/refresh", body: ["refreshToken": old.refreshToken])
                return try JSONDecoder().decode(Tokens.self, from: response.data)
            }
        }
        guard let operation = renewing else { throw ChatError.expired }
        defer { if renewing == operation { renewing = nil } }
        do {
            let updated = try await operation.value
            guard tokens != nil else { throw ChatError.expired }
            if tokens?.refreshToken == old.refreshToken {
                tokens = updated
                try store?.write(updated.refreshToken)
            }
            return updated.accessToken
        } catch ChatError.rejected(401, _, _) {
            if tokens != nil { try forget() }
            throw ChatError.expired
        }
    }

    func call<T: Decodable>(_ path: String, query: [String: String] = [:], body: [String: String]? = nil,
                            method: String? = nil) async throws -> T {
        let response = try await request(path, query: query, body: body, method: method)
        return try JSONDecoder().decode(T.self, from: response.data)
    }

    @discardableResult
    func request(_ path: String, query: [String: String] = [:], body: [String: String]? = nil,
                 method: String? = nil, upload: PhotoUpload? = nil, json: Data? = nil, binary: Data? = nil) async throws -> Reply {
        var token = try await access()
        let response: Reply
        do {
            try Task.checkCancellation()
            response = try await server.request(path, query: query, body: body, method: method, token: token, upload: upload, json: json, binary: binary)
        } catch ChatError.rejected(401, _, _) {
            token = try await access(replacing: token)
            try Task.checkCancellation()
            do {
                response = try await server.request(path, query: query, body: body, method: method, token: token, upload: upload, json: json, binary: binary)
            } catch ChatError.rejected(401, _, _) {
                throw ChatError.expired
            }
        }
        try Task.checkCancellation()
        guard tokens != nil else { throw ChatError.expired }
        return response
    }

    func rooms() async throws -> [Room] {
        let result: RoomList = try await call("/api/chat/rooms")
        return result.list
    }

    func direct(email: String) async throws -> String {
        let result: Created = try await call("/api/chat/create", body: ["email": email.trimmed])
        return result.room.roomId
    }

    func page(_ room: String, before: String? = nil) async throws -> Page {
        var query = ["roomId": room, "limit": String(Page.limit)]
        if let before { query["before"] = before }
        return try await call(before == nil ? "/api/chat/load" : "/api/chat/previous/load", query: query)
    }

    func missed(_ room: String, after: String) async throws -> Page {
        try await call("/api/chat/missed", query: ["roomId": room, "after": after])
    }

    func check(_ text: String) async throws {
        let result: ResultBody = try await call("/api/chat/message/check", body: ["message": text])
        guard result.result == 1 else { throw ChatError.rejected(400, result.message ?? "메시지를 확인해 주세요.") }
    }

    func receipt(_ sent: Outgoing) async throws -> Message {
        let saved: Message = try await call("/api/chat/message/\(sent.id)/receipt", query: ["roomId": sent.roomId])
        guard saved.id == sent.id, saved.sender == member.email else { throw ChatError.invalidResponse }
        return saved
    }

    func presence(_ room: String, through: String?) async throws {
        var query = ["roomId": room]
        query["through"] = through
        let path = through == nil ? "inactive" : "active"
        let _: ResultBody = try await call("/api/chat/presence/\(path)", query: query, body: [:])
    }

    func socket() async throws -> any Socket {
        let token = try await access()
        try Task.checkCancellation()
        var request = URLRequest(url: URL(string: "wss://\(Server.host)/ws/chat/websocket")!)
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        request.setValue("v12.stomp", forHTTPHeaderField: "Sec-WebSocket-Protocol")
        return server.transport.open(request)
    }

    nonisolated static var host: String { Server.host }
}
