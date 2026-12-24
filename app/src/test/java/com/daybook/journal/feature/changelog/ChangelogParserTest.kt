package com.daybook.journal.feature.changelog

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * 更新日志解析的回归测试。
 *
 * 这份解析很"窄"：只认版本标题、简介段、小节和条目。正因为窄，格式一漂移就会静默丢内容
 * （比如简介被当成普通段落忽略掉），所以把契约钉在这里。
 */
class ChangelogParserTest {

    @Test
    fun `release notes for 0 19 0 have a summary and flat items`() {
        val changelog = generateSequence(File(".").canonicalFile) { it.parentFile }
            .map { it.resolve("CHANGELOG.md") }.first { it.isFile }
        val release = parseChangelog(changelog.readText()).first { it.version == "0.19.0" }
        assertThat(release.summary).isNotEmpty()
        assertThat(release.groups.single().title.orEmpty()).isEmpty()
        assertThat(release.groups.single().items).isNotEmpty()
    }

    @Test
    fun `parses version, date, summary and grouped items`() {
        val markdown = """
            # 更新日志

            本文件记录每一次改动。

            | 改动性质 | 版本变化 |
            |---|---|
            | 只修 bug | 修订号 +1 |

            ---

            ## 0.2.1 — 2026-10-15

            这次改的是更新日志本身。

            ### 变更

            - 新增简介段。
            - 补齐旧版本的简介。
        """.trimIndent()

        val releases = parseChangelog(markdown)

        assertThat(releases).hasSize(1)
        val release = releases.first()
        assertThat(release.version).isEqualTo("0.2.1")
        assertThat(release.date).isEqualTo("2026-10-15")
        assertThat(release.summary).isEqualTo("这次改的是更新日志本身。")
        assertThat(release.groups).hasSize(1)
        assertThat(release.groups.first().title).isEqualTo("变更")
        assertThat(release.groups.first().items)
            .containsExactly("新增简介段。", "补齐旧版本的简介。")
            .inOrder()
    }

    @Test
    fun `a summary written over several lines becomes one paragraph`() {
        val markdown = """
            ## 0.2.0 — 2026-10-15

            一次做减法的更新：拿掉了两个用不上的元素，
            并修掉了打字抽搐的老毛病。

            ### 移除

            - 分隔线。
        """.trimIndent()

        val summary = parseChangelog(markdown).first().summary

        assertThat(summary).isEqualTo("一次做减法的更新：拿掉了两个用不上的元素， 并修掉了打字抽搐的老毛病。")
        assertThat(summary).doesNotContain("\n")
    }

    @Test
    fun `document header, rule and table are not mistaken for a summary`() {
        val markdown = """
            # 更新日志

            | 改动性质 | 版本变化 |
            |---|---|

            ---

            ## 0.1.0 — 2026-10-15

            ### 包含

            - 第一个可用版本。
        """.trimIndent()

        val release = parseChangelog(markdown).first()
        assertThat(release.summary).isEmpty()
        assertThat(release.groups.first().items).containsExactly("第一个可用版本。")
    }

    @Test
    fun `several versions come back in document order`() {
        val markdown = """
            ## 0.2.0 — 2026-10-15

            第二版。

            ### 新增

            - b

            ## 0.1.0 — 2026-10-14

            第一版。

            ### 新增

            - a
        """.trimIndent()

        val releases = parseChangelog(markdown)

        assertThat(releases.map { it.version }).containsExactly("0.2.0", "0.1.0").inOrder()
        assertThat(releases.map { it.summary }).containsExactly("第二版。", "第一版。").inOrder()
    }

    @Test
    fun `groups inside one version are kept separate`() {
        val markdown = """
            ## 0.2.0 — 2026-10-15

            简介。

            ### 移除

            - 移除了 A

            ### 修复

            - 修好了 B
            - 修好了 C
        """.trimIndent()

        val groups = parseChangelog(markdown).first().groups

        assertThat(groups.map { it.title }).containsExactly("移除", "修复").inOrder()
        assertThat(groups[0].items).containsExactly("移除了 A")
        assertThat(groups[1].items).containsExactly("修好了 B", "修好了 C").inOrder()
    }

    @Test
    fun `items without a section heading are collected under an implicit group`() {
        val markdown = """
            ## 0.2.2 — 2026-10-15

            更新日志改成短句。

            - 新增：A
            - 修复：B
        """.trimIndent()

        val release = parseChangelog(markdown).first()

        assertThat(release.summary).isEqualTo("更新日志改成短句。")
        assertThat(release.groups).hasSize(1)
        assertThat(release.groups.first().title).isEmpty()
        assertThat(release.groups.first().items).containsExactly("新增：A", "修复：B").inOrder()
    }

    @Test
    fun `an empty or prose only document yields nothing`() {
        assertThat(parseChangelog("")).isEmpty()
        assertThat(parseChangelog("# 更新日志\n\n只有一段说明文字。")).isEmpty()
    }
}
