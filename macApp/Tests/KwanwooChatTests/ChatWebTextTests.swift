import Foundation
import Testing
@testable import KwanwooChat

@Test func standaloneAndInlineChatLinks() {
    let single = ChatWebText(" www.example.test/a?x=1&y=2#here ")
    #expect(single.onlyURL?.absoluteString == "https://www.example.test/a?x=1&y=2#here")
    let original = "📚 자료 (https://example.test/wiki/A_(B)).\nhttp://example.test/next!"
    let mixed = ChatWebText(original)
    #expect(mixed.onlyURL == nil)
    #expect(String(mixed.content.characters) == original)
    #expect(mixed.content.runs.compactMap { $0.link?.absoluteString } == [
        "https://example.test/wiki/A_(B)", "http://example.test/next"
    ])
}

@Test func unsupportedOrModeratedMessagesHaveNoActions() {
    for text in ["안녕하세요", "javascript:alert(1)", "file:///tmp/a", "ftp://www.example.test", "http://",
                 "user@www.example.test", "https://user@example.test", "https:///invalid", "https://example.test\\test"] {
        #expect(ChatWebText.links(in: text).isEmpty)
    }
    let hidden = ChatWebText("https://example.test", enabled: false)
    #expect(hidden.onlyURL == nil)
    #expect(hidden.content.runs.allSatisfy { $0.link == nil })
}
