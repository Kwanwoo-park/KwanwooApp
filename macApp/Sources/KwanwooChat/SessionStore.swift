import Foundation
import Security

protocol SessionStore: Sendable {
    func read() throws -> String?
    func write(_ token: String) throws
    func clear() throws
}

// Separate device-local services for the refresh token and each account's offline key.
struct KeychainSession: SessionStore {
    var service = "com.kwanwoo.app.macchat.session"
    private var offline: Bool { service.hasPrefix("com.kwanwoo.app.macchat.cache.") }
    private var item: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: ChatAPI.host]
    }

    private var failure: ChatError {
        .rejected(0, offline ? "보관함 키에 접근할 수 없습니다. Mac 키체인을 확인해 주세요." :
                    "맥 키체인에 접근할 수 없습니다. 키체인을 확인하거나 자동 로그인을 해제해 주세요.")
    }

    func read() throws -> String? {
        var query = item
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data,
              let value = String(data: data, encoding: .utf8)?.nonempty else { throw failure }
        return value
    }

    func write(_ token: String) throws {
        let changes = [kSecValueData as String: Data(token.utf8)]
        var status = SecItemUpdate(item as CFDictionary, changes as CFDictionary)
        if status == errSecItemNotFound {
            var record = item
            record[kSecValueData as String] = Data(token.utf8)
            record[kSecAttrLabel as String] = offline ? "Kwanwoo Chat 오프라인 보관함" : "Kwanwoo Chat 자동 로그인"
            record[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            status = SecItemAdd(record as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw failure }
    }

    func clear() throws {
        let status = SecItemDelete(item as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw failure }
    }
}
