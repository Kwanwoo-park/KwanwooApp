package com.kwanwoo.app.feature.studio

import com.kwanwoo.app.core.navigation.FeatureRoute
import com.kwanwoo.app.core.navigation.studyFeature
import kotlinx.serialization.json.*
import kotlin.test.*

class ProjectTest {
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
