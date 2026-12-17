package com.kwanwoo.app.core.network

internal enum class MobileFeature(val key: String) {
    BOOKMARKS("bookmarks"), WEEK("weekReview"), COLLECTION("collectionTotal"), CONTACT("memberContact"),
    RECIPIENTS("transferRecipients"), ADMIN_ROOMS("adminChatRooms"), RECURRING_TODOS("recurringTodos"),
    HUB("personalHub"), MEMO_HISTORY("memoHistory"),
    BUG_REPORTS("bugReports"), DAILY_QUOTE("dailyQuote"), RECOMMENDED_VIDEO("recommendedVideo"),
    PROFILE("profileInfo"), ROOFTOP_COUNT("rooftopCount"), BOARD_MATCHES("boardMatches"),
    ADMIN_ROOM_PAGES("adminRoomPages"), DEVICES("deviceSessions"), PUSH_OPTIONS("pushPreferences"),
    PUSH("mobilePush"), CHAT_RECEIPT("chatReceipt"), ORGANIZER("organizer"), STUDIO("memberStudio"),
}
