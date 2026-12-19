import AuthenticationServices
import AppKit

enum LoginProvider: String, CaseIterable {
    case google, naver
    var name: String { self == .google ? "Google" : "네이버" }

    static func exchangeCode(_ url: URL) throws -> String {
        guard let parts = URLComponents(url: url, resolvingAgainstBaseURL: false),
              parts.scheme == "kwanwooapp", parts.host == "oauth", parts.path == "/callback",
              parts.user == nil, parts.password == nil, parts.port == nil, parts.fragment == nil,
              let fields = parts.queryItems, fields.count == 1, fields[0].name == "code",
              let code = fields.first?.value, code.utf8.count == 32,
              code.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else {
            throw ChatError.rejected(400, "로그인 결과를 확인할 수 없습니다. 다시 시도해 주세요.")
        }
        return code
    }
}

@MainActor final class SocialLogin: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var session: ASWebAuthenticationSession?
    private var anchor: NSWindow?
    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        anchor ?? ASPresentationAnchor()
    }

    func signIn(_ provider: LoginProvider) async throws -> String {
        guard session == nil, let window = NSApp.keyWindow ?? NSApp.mainWindow,
              let url = URL(string: "https://\(ChatAPI.host)/api/mobile/auth/oauth/\(provider.rawValue)")
        else { throw ChatError.invalidResponse }
        anchor = window
        defer { session = nil; anchor = nil }
        let callback: URL = try await withCheckedThrowingContinuation { continuation in
            let auth = ASWebAuthenticationSession(url: url, callbackURLScheme: "kwanwooapp") { url, error in
                if let url { continuation.resume(returning: url) }
                else if (error as? ASWebAuthenticationSessionError)?.code == .canceledLogin {
                    continuation.resume(throwing: CancellationError())
                } else { continuation.resume(throwing: ChatError.rejected(0, "소셜 로그인에 실패했습니다.")) }
            }
            session = auth
            auth.presentationContextProvider = self
            auth.prefersEphemeralWebBrowserSession = true
            if !auth.start() { continuation.resume(throwing: ChatError.rejected(0, "로그인 창을 열 수 없습니다.")) }
        }
        return try LoginProvider.exchangeCode(callback)
    }
}
