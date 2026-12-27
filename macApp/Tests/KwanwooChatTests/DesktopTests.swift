import CryptoKit
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import KwanwooChat

@Test func exchangeOnlyUsesServerCodeFromExpectedCallback() async throws {
    let token = String(repeating: "7", count: 32)
    let callback = "kwanwooapp://oauth/callback?code=" + token
    let code = try LoginProvider.exchangeCode(#require(URL(string: callback)))
    for invalid in [callback + "&code=" + token, callback + "#other", "kwanwooapp://other/callback?code=" + token,
                    "https://oauth/callback?code=" + token, "kwanwooapp://oauth/callback?error=oauth_failed"] {
        let url = try #require(URL(string: invalid))
        #expect(throws: ChatError.self) { try LoginProvider.exchangeCode(url) }
    }
    let server = Fixture()
    let api = try await ChatAPI.exchange(code: code, transport: server)
    #expect(api.member.email == "me@example.invalid")
    let exchange = try #require(await server.requests.first)
    #expect(exchange.url?.path == "/api/mobile/auth/oauth/exchange" && exchange.url?.query == nil)
    #expect(try exchange.payload()["code"] as? String == token)
}

@Test func macPushRegistrationAndDestinations() async throws {
    let server = Fixture()
    let id = UUID()
    let endpoint = "/api/mobile/push/devices/" + id.uuidString.lowercased()
    await server.stub("PUT", endpoint, "", status: 204)
    await server.stub("DELETE", endpoint, "", status: 204)
    let api = try await server.session()
    try await api.desktopPush(id: id, token: Data(repeating: 10, count: 32))
    let request = try #require(await server.requests.last)
    #expect(try request.payload()["platform"] as? String == "MACOS")
    #expect(try request.payload()["token"] as? String == String(repeating: "0a", count: 32))
    try await api.desktopPush(id: id, token: nil)
    #expect(await server.requests.last?.httpMethod == "DELETE")
    let address = "/chat/chatRoom?roomId=g-1&callId=test-call"
    let call = DesktopNotification(notiGroup: "CALL", url: address, readStatus: "UNREAD")
    #expect(call.destination?.room == "g-1" && call.destination?.call == "test-call")
    #expect(DesktopNotification(notiGroup: "CALL", url: "https://example.invalid" + address, readStatus: "UNREAD").destination == nil)
    #expect(DesktopNotification(notiGroup: "CHAT", url: "g-1", readStatus: "UNREAD").destination?.room == "g-1")
}

@Test func personalTodoFiltersContentAndDate() async throws {
    let server = Fixture()
    let api = try await server.session()
    await server.stub("GET", "/api/todo", #"{"list":[{"id":1,"content":"이전","completed":false,"dueDate":"2026-12-23"}],"page":0,"hasNext":false}"#)
    let list = try await api.todos(.overdue, page: 0)
    #expect(await server.requests.last?.url?.query?.contains("due=OVERDUE") == true)
    await server.stub("PATCH", "/api/todo/1", #"{"result":1}"#)
    await server.stub("PATCH", "/api/todo/1/due-date", #"{"result":1}"#)
    try await api.saveTodo(list.list.first, content: "수정", day: nil, frequency: nil)
    let update = await server.requests.suffix(2)
    #expect(try update.first?.payload()["content"] as? String == "수정")
    #expect(try update.last?.payload()["dueDate"] is NSNull)
    #expect(try update.last?.payload()["startDate"] is NSNull)
    try await api.saveTodo(list.list.first, content: "이전", day: "2026-12-23", frequency: nil, start: "2026-12-21")
    #expect(try await server.requests.last?.payload()["startDate"] as? String == "2026-12-21")
    #expect(try await server.requests.last?.payload()["dueDate"] as? String == "2026-12-23")
    await #expect(throws: ChatError.self) {
        try await api.saveTodo(nil, content: "역순", day: "2026-12-22", frequency: nil, start: "2026-12-23")
    }
    await #expect(throws: ChatError.self) {
        try await api.saveTodo(nil, content: "반복", day: "2026-12-24", frequency: "DAILY", start: "2026-12-23")
    }
    await server.stub("POST", "/api/todo", #"{"result":2}"#)
    try await api.saveTodo(nil, content: "준비", day: "2028-03-01", frequency: nil, start: "2028-02-28")
    #expect(try await server.requests.last?.payload()["startDate"] as? String == "2028-02-28")
    try await api.saveTodo(nil, content: "매주", day: "2026-12-25", frequency: "WEEKLY")
    #expect(try await server.requests.last?.payload()["frequency"] as? String == "WEEKLY")
}

@Test func animatedSequenceReadsFrameDelaysWithoutPhotosOrNetwork() async throws {
    let bytes = NSMutableData()
    let gif = try #require(CGImageDestinationCreateWithData(bytes, UTType.gif.identifier as CFString, 2, nil))
    let source = try #require(CGImageSourceCreateWithData(pixel as CFData, nil))
    let image = try #require(CGImageSourceCreateImageAtIndex(source, 0, nil))
    for delay in [0.15, 0.32] {
        CGImageDestinationAddImage(gif, image, [kCGImagePropertyGIFDictionary: [kCGImagePropertyGIFDelayTime: delay]] as CFDictionary)
    }
    #expect(CGImageDestinationFinalize(gif))
    let sequence = try PhotoSequence(data: bytes as Data)
    #expect(sequence.count == 2)
    #expect(try await sequence.frame(0).delay == 0.15)
    #expect(try await sequence.frame(1).delay == 0.32)
}

@Test func recentCallsEncryptedAndCleared() throws {
    let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    let store = try OfflineStore(directory: directory, key: SymmetricKey(size: .bits256))
    defer { try? store.erase() }
    store.saveCalls([CallRecord(testInvite, "비공개", .missed)])
    #expect(store.callRecords().first?.id == testInvite.callId)
    let bytes = try Data(contentsOf: directory.appendingPathComponent("calls"))
    #expect(bytes.range(of: Data("비공개".utf8)) == nil)
    store.saveCalls([])
    #expect(store.callRecords().isEmpty)
}
