import Foundation
import Testing
@testable import KwanwooChat

let pixel = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")!

@Test func imageRequestsAndValidation() async throws {
    let server = Fixture()
    let api = try await server.session()
    let file = try Attachment(data: pixel)
    #expect(file.mime == "image/png")
    #expect(throws: ChatError.self) { try Attachment(data: Data("bad".utf8)) }
    #expect(throws: ChatError.self) { try PhotoUpload([]) }
    #expect(throws: ChatError.self) { try PhotoUpload(Array(repeating: file, count: 11)) }
    #expect(PhotoLoader.url("file:///private/photo.png") == nil)
    #expect(PhotoLoader.url("https://other.example.invalid/photo") == nil)
    #expect(PhotoLoader.url("/img/avatar.png")?.host == ChatAPI.host)
    await server.stub("POST", "/api/chat/sendImage",
        #"{"result":1,"messageId":"44444444-aaaa-aaaa-aaaa-aaaaaaaaaaaa","list":["one","two"]}"#)
    let sent = try await api.upload([file, file], room: "g-1")
    #expect(sent.type == "IMAGE")
    #expect(sent.id == "44444444-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    let request = try #require(await server.requests.last)
    #expect(request.url?.query == "roomId=g-1")
    let body = String(decoding: try #require(request.httpBody), as: UTF8.self)
    let header = try #require(request.value(forHTTPHeaderField: "Content-Type"))
    let boundary = try #require(header.components(separatedBy: "boundary=").last)
    #expect(body.hasSuffix("--\(boundary)--\r\n"))
    #expect(body.components(separatedBy: "name=\"file\";").count == 3)
    #expect(body.contains("filename=\"photo1.png\"\r\nContent-Type: image/png"))
}

@MainActor @Test func imageEchoRetryPreservesDraftAndDeletesPictures() async throws {
    let server = Fixture()
    let inbox = Inbox(api: try await server.session())
    await inbox.refresh()
    inbox.select(inbox.rooms.first)
    let chat = try #require(inbox.active)
    let channel = Channel(server.peer)
    inbox.channel = channel
    await chat.sync(channel)
    await server.stub("POST", "/api/chat/sendImage",
        #"{"result":1,"messageId":"44444444-aaaa-aaaa-aaaa-aaaaaaaaaaaa"}"#)
    chat.input.attachments = [try Attachment(data: pixel)]
    chat.input.text = "아직 작성 중"
    chat.input.reply = chat.messages.first
    for index in 1...2 {
        chat.sendPhotos()
        for _ in 0..<100 {
            if await server.peer.writes.filter({ $0.hasPrefix("SEND\n") }).count == index { break }
            try await Task.sleep(for: .milliseconds(5))
        }
        if index == 1 { chat.receive(.limited("잠시 후 다시 시도", 0)) }
    }
    let attempts = await server.peer.writes.filter { $0.hasPrefix("SEND\n") }
    #expect(attempts.count == 2)
    #expect(await server.requests.filter { $0.url?.path == "/api/chat/sendImage" }.count == 1)
    for attempt in attempts {
        var parser = FrameBuffer()
        try parser.append(attempt)
        let sent = try JSONDecoder().decode([String:String].self, from: #require(try parser.next()?.body))
        #expect(sent["type"] == "IMAGE")
        #expect(sent["id"] == "44444444-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        #expect(sent["replyToId"] == nil)
    }
    let data = #"{"type":"IMAGE","message":"사진","id":"44444444-aaaa-aaaa-aaaa-aaaaaaaaaaaa","email":"me@example.invalid","registerTime":"2026-12-18T10:10:10","list":["a","b"]}"#
    let frame = Frame(command: "MESSAGE", subscription: chat.subscription, body: Data(data.utf8))
    let event = try Event.decode(frame, room: chat.room.id, subscription: chat.subscription)
    chat.receive(try #require(event))
    #expect(chat.input.attachments.isEmpty)
    #expect(chat.input.text == "아직 작성 중")
    #expect(chat.input.reply?.id == "p1")
    let image = try #require(chat.messages.last)
    #expect(image.photos == ["a", "b"])
    chat.receive(.changed(Change(id: image.id, action: "DELETED_FOR_ALL", message: nil)))
    #expect(chat.message(image.id)?.list == nil)
}

@Test func imageHistoryReferenceAndGallery() async throws {
    let server = Fixture()
    let api = try await server.session()
    let json = #"{"id":"im","message":"사진","type":"IMAGE","registerTime":"2026-12-18T10:00:00"}"#
    let images = #""img":{"im":[{"imgSrc":"a"},{"imgSrc":"b"}]}"#
    await server.stub("GET", "/api/chat/load", "{\"message\":[\(json)],\(images)}")
    await server.stub("GET", "/api/chat/message/im/reference", "{\"message\":\(json),\(images)}")
    #expect(try await api.page("g-1").messages.first?.photos == ["a", "b"])
    #expect(try await api.reference("im", room: "g-1").photos == ["a", "b"])
    await server.stub("GET", "/api/chat/rooms/g-1/images",
        #"{"images":[{"id":4,"messageId":"im","imgSrc":"b","senderName":"회원"}],"nextCursor":4}"#)
    let page = try await api.gallery("g-1", cursor: 9)
    #expect(page.images.first?.messageId == "im")
    #expect(page.nextCursor == 4)
    #expect(await server.requests.last?.url?.query == "cursor=9")
}
