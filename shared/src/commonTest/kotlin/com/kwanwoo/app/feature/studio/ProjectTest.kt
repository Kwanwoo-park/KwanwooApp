package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import com.kwanwoo.app.core.network.num
import com.kwanwoo.app.core.network.str
import kotlinx.serialization.json.*
import kotlin.test.*

class ProjectTest {
    @Test fun boardLinksUseOnlyThePostIdFromTheCurrentServer() {
        val base = com.kwanwoo.app.data.KwanwooApi.BASE_URL
        assertEquals(42L, projectBoardId("42"))
        assertEquals(42L, projectBoardId("/board/view?id=42"))
        assertEquals(42L, projectBoardId("$base/board/view?id=42&comment=17"))
        assertNull(projectBoardId("/board/view?id=1&id=42"))
        assertNull(projectBoardId("https://example.invalid/board/view?id=42"))
        assertNull(projectBoardId("/member/search/detail?id=42"))
        assertNull(projectBoardId("0"))
    }

    @Test fun subheadingsRespectAncestorsAndTablesKeepCells() {
        val rows = splitBlocks("# 첫째\n## 중간\n### 아래\n개요\n## 다음\n# 둘째")
        assertEquals(mapOf(0 to emptyList(),1 to listOf(0),2 to listOf(0,1),4 to listOf(0),5 to emptyList()), headingParents(rows))
        assertEquals(listOf(listOf("이름","상태"),listOf("일","완료")),
            tableRows("|이름|상태|\n|---|---|\n| 일 | 완료 |"))
    }

    @Test fun mergeKeepsSharedLinesOnceAndPreservesBothEdits() {
        val diff = compareLines("제목\n최신\n공통\n마지막","제목\n내 글\n공통\n추가\n마지막")
        assertEquals("제목\n최신\n\n내 글\n공통\n추가\n마지막", diff.merged)
        assertEquals("한 줄", compareLines("한 줄","한 줄").merged)
    }

    @Test fun typingAndBlockEditsShareUndoHistory() {
        val history = BlockHistory("처음")
        history.record("# 처음")
        history.record("# 처음에", typing = true)
        history.record("# 처음에 입력", typing = true)
        assertEquals("# 처음", history.undo())
        assertEquals("# 처음에 입력", history.redo())
        assertEquals("# 처음", history.undo())
        history.record("다른 내용", typing = true)
        assertFalse(history.canRedo)
        assertEquals("# 처음", history.undo())
        assertEquals("처음", history.undo())
    }

    @Test fun insertAtMiddleAndReplaceSelection() {
        val inMiddle = insertAt("처음\n/\n마지막", androidx.compose.ui.text.TextRange(4), "# 제목")
        assertEquals("처음\n# 제목\n마지막",inMiddle.text)
        assertEquals(7,inMiddle.cursor)
        assertEquals("앞\n새 내용\n뒤", insertAt("앞교체뒤",androidx.compose.ui.text.TextRange(1,3),"새 내용").text)
    }

    @Test fun menuFormatsSelectedTextWithoutDiscardingTheOriginalLines() {
        assertEquals("# 제목", formatBlock("제목", "# 제목", ""))
        assertEquals("# 정리", formatBlock("제목", "# 제목", "정리"))
        assertEquals("- [ ] 하나\n- [ ] 둘", formatBlock("체크리스트", "- [ ] 확인할 내용", "하나\n둘"))
        assertEquals("- [ ] 보내기 @+0", formatBlock("할 일", "- [ ] 할 일 @+0", "보내기"))
        assertEquals("> 하나\n> 둘", formatBlock("인용문", "> 인용문", "하나\n둘"))
    }

    @Test fun privateWorkspacesAreGatedAndLinksAreValidated() {
        assertFalse(StudioTab.PROJECTS in StudioTab.menu(projects = false))
        assertTrue(StudioTab.TEMPLATES in StudioTab.menu(projects = true))
        val key = "e18e6ba5-1234-4a76-8aca-6bf3c70a9ad6"
        val path = "/studio#templates/$key"
        val route = assertIs<FeatureRoute.Studio>(studyFeature(path, false))
        assertEquals(key, route.templateKey)
        assertEquals(StudioTab.TEMPLATES, route.tab)
        assertNull(studyFeature("$path/more", false))
        assertNull(studyFeature("/studio#projects/-4", false))
        assertEquals(95L, assertIs<FeatureRoute.Studio>(studyFeature("/studio#projects/95", false)).project)
        assertEquals(key, templateCode("[템플릿] $path"))
        assertNull(templateCode("[템플릿] https://example.test$path"))
    }

    @Test fun markdownStaysLosslessAndCodeIsNotATask() {
        val original = "# 계획\n- [ ] 신청 @+1\n```\n- [x] 코드\n```\n| A | B |\n| --- | --- |"
        val blocks = splitBlocks(original)
        assertEquals(4, blocks.size)
        assertEquals(original, blocks.joinToString("\n"))
        assertEquals("- [x] 신청 @+1", toggleBlock(blocks[1], true))
        assertEquals(blocks[2], toggleBlock(blocks[2], false))
        assertEquals("시작\n# 제목", insertBlock("시작\n/", "# 제목"))
    }

    @Test fun movesDoNotOverwriteOtherFields() {
        val card = Json.parseToJsonElement("""{"body":"내용","state":"OPEN","revision":7}""").jsonObject
        val payload = moveCard(card, "DOING")
        assertEquals(setOf("from","state","revision"), payload.keys)
        assertEquals("OPEN", payload.str("from"))
        assertEquals("DOING", payload.str("state"))
        assertEquals(7L, payload.num("revision"))
    }
}
