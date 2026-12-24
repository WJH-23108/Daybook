package com.daybook.journal.feature.search

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SearchSnippetTest {
    @Test
    fun `does not split emoji at snippet boundaries`() {
        assertThat(snippetAroundMatch("前🌷match🌻后", "match", radius = 1))
            .isEqualTo("…🌷match🌻…")
    }

    @Test
    fun `shows both sides of a late case insensitive match`() {
        val text = "远".repeat(200) + "河边\n看见 Magnolia 花开" + "远".repeat(100)
        val snippet = snippetAroundMatch(text, " magnolia ", radius = 12)
        assertThat(snippet).startsWith("…")
        assertThat(snippet).endsWith("…")
        assertThat(snippet).contains("河边 看见 Magnolia 花开")
    }

    @Test
    fun `keeps the opening when the match is near the start`() {
        val snippet = snippetAroundMatch("开头命中词" + "余".repeat(100), "命中词", radius = 8)
        assertThat(snippet).startsWith("开头命中词")
        assertThat(snippet).endsWith("…")
    }

    @Test
    fun `keeps the full keyword when it exceeds the context window`() {
        val keyword = "magnolia".repeat(8)
        assertThat(snippetAroundMatch("前".repeat(100) + keyword, keyword, radius = 4))
            .isEqualTo("…前前前前" + keyword)
    }
}
