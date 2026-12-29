package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import com.kwanwoo.app.core.time.koreanTime
import com.kwanwoo.app.core.time.monthWeeks
import com.kwanwoo.app.core.time.serviceDay
import com.kwanwoo.app.core.time.serviceWeek
import com.kwanwoo.app.core.time.validMonth
import com.kwanwoo.app.data.focusPath
import kotlin.test.*
import kotlin.time.Instant
import kotlinx.serialization.json.*

class WorkspaceTest {
    @Test fun koreaWeekSpansTwoCalendarYearsAndMovesAtMidnight() {
        val midnight = Instant.parse("2024-12-29T15:00:00Z")
        assertEquals("2024-12-30", serviceDay(midnight))
        assertEquals(listOf("2024-12-30", "2024-12-31", "2025-01-01", "2025-01-02", "2025-01-03", "2025-01-04", "2025-01-05"),
            serviceWeek(midnight, 0))
        assertEquals("2024-12-29", serviceWeek(midnight, -1).last())
        assertEquals("2025-01-06", serviceWeek(midnight, 1).first())
        assertEquals("2024-12-23", serviceWeek(Instant.parse("2024-12-29T14:59:59Z"), 0).first())
        assertEquals("2024-12-30 00:00", koreanTime(midnight.toEpochMilliseconds()))
    }

    @Test fun monthKeepsSundayColumnsAndLeapDay() {
        assertTrue(validMonth("2024-02"))
        assertFalse(validMonth("2024-13"))
        assertFalse(validMonth("0000-01"))
        assertFalse(validMonth("0999-12", "1000-01"))
        val leap = monthWeeks("2024-02")
        assertTrue(leap.all { it.size == 7 })
        assertEquals("2024-02-01", leap.first()[4])
        assertEquals("2024-02-29", leap.last()[4])
        assertEquals(28, monthWeeks("2025-02").flatten().count(String::isNotBlank))
        assertEquals(6, monthWeeks("2026-08").size)
        assertEquals("2026-11-01", monthWeeks("2026-11").first().first())
    }

    @Test fun taskConflictKeepsLocalChangesAndRemoteProgress() {
        val base = TaskFields("기존", 15, "2026-12-24")
        val local = base.copy(body = "변경", due = null)
        val remote = base.copy(assignee = 47, state = "DOING")
        assertEquals(TaskFields("변경", 47, null, "DOING"), local.mergeUnchanged(base, remote))
    }

    @Test fun meetingTaskCreatesUseTheSameKeyAndEditsUseTheBaseRevision() {
        val fields = TaskFields("  정리  ", 17, null, "DOING")
        val create = fields.payload(null, 87, "retry")
        assertEquals("정리", create.str("body"))
        assertEquals(17L, create.num("assignee"))
        assertEquals(87L, create.num("meetingId"))
        assertEquals(create, fields.payload(null, 87, "retry"))
        assertEquals("retry", create.str("key"))
        assertFalse("revision" in create)
        assertFalse("meetingId" in fields.payload(null, null, "new"))
        val edit = fields.payload(0, 87, "unused")
        assertEquals(JsonNull, edit["due"])
        assertEquals("DOING", edit.str("state"))
        assertEquals("0", edit.str("revision"))
        assertFalse("key" in edit || "meetingId" in edit)
    }

    @Test fun focusUsesOnlySupportedTargetsAndMinutes() {
        assertEquals("/focus/target?minutes=25&kind=TASK&id=23", focusPath(25, "TASK", 23))
        assertTrue(focusPath(5, "TODO", 1).contains("minutes=5"))
        assertFailsWith<IllegalArgumentException> { focusPath(91, "TASK", 1) }
        assertFailsWith<IllegalArgumentException> { focusPath(25, "OTHER", 1) }
        assertFailsWith<IllegalArgumentException> { focusPath(25, "TASK", -1) }
    }

    @Test fun linksAreSeparatedByPathAndKeepMessageAndQuery() {
        val results = extractRoomLinks("m-7", "https://files.invalid/paper.PDF?download=1, https://docs.invalid/q?name=pic.jpg " +
            "https://user@bad.invalid/secret https://docs.invalid/q?name=pic.jpg javascript:void(0)")
        assertEquals(listOf(RoomLink("https://files.invalid/paper.PDF?download=1", true, "m-7"),
            RoomLink("https://docs.invalid/q?name=pic.jpg", false, "m-7")), results)
    }

    @Test fun draftKeepsInputOnConcurrentEditAndSavesAgainstChosenVersion() {
        val first = NoteRevision(NoteText("제목", "처음"), 1)
        val mine = NoteText("제목", "내 입력")
        val other = NoteRevision(NoteText("바뀐 제목", "수정됨"), 2)
        val draft = SharedDraft(first)
        draft.input = mine
        draft.receive(first)
        assertNull(draft.latest)
        draft.receive(other)
        assertEquals(mine, draft.input)
        assertEquals(other, draft.latest)
        assertEquals(first, draft.base)
        draft.resolve(other, keep = true)
        assertTrue(draft.dirty)
        val request = draft.input.request(draft.base.version, "retry")
        assertEquals("retry", request.str("operationKey"))
        assertEquals(2L, request.num("version"))
        assertEquals(mine.content, request.str("content"))
        draft.receive(first)
        assertNull(draft.latest)
        draft.resolve(other, keep = false)
        assertFalse(draft.dirty)
        assertEquals(other.text, draft.input)
    }

    @Test fun saveResponseDoesNotDiscardTypingDuringRequest() {
        val draft = SharedDraft(NoteRevision(NoteText("", "처음"), 0))
        val submitted = NoteRevision(NoteText("제목", "보냄"), 1)
        draft.input = NoteText("제목", "보낸 뒤 입력")
        draft.resolve(submitted, keep = true)
        draft.receive(submitted)
        assertTrue(draft.dirty)
        assertEquals("보낸 뒤 입력", draft.input.content)
        assertNull(draft.latest)
    }

    @Test fun diagnosticsWeightHourlyDataAndSkipMissingSamples() {
        val rows = Json.parseToJsonElement("""[{"samples":1,"cpu":40},{"samples":3,"cpu":20},{"samples":99,"cpu":null}]""")
            .jsonArray.map { it.jsonObject }
        assertEquals(25.0, weightedAverage(rows, "cpu"))
        assertNull(weightedAverage(rows, "heapBytes"))
        assertNull(weightedAverage(emptyList(), "cpu"))
    }

    @Test fun maintenanceIsLocalTimeAndValidatesWindow() {
        val start = "2026-12-31 23:59"
        val end = "2027-01-01 00:30"
        val plan = assertNotNull(maintenancePayload(" 안내 ", start, end))
        assertEquals("안내", plan.str("message"))
        assertEquals("2026-12-31T23:59", plan.str("start"))
        assertEquals("2027-01-01T00:30", plan.str("end"))
        assertNull(maintenancePayload("안내", end, start))
        assertNull(maintenancePayload("안내", "2026-02-29 11:00", end))
        assertNull(maintenancePayload(" ", start, end))
    }
}
