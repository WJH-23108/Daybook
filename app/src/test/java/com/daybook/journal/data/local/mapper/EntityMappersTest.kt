package com.daybook.journal.data.local.mapper

import com.daybook.journal.data.local.entity.BlockEntity
import com.daybook.journal.data.local.entity.EntryEntity
import com.daybook.journal.domain.model.BlockType
import com.daybook.journal.domain.model.EntryBlock
import com.daybook.journal.domain.model.Mood
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EntityMappersTest {

    private fun entryEntity(
        id: String = "e1",
        plainText: String = "",
        mood: Int? = Mood.GOOD.level,
        moodEmoji: String? = null,
        pinned: Boolean = false,
    ) = EntryEntity(
        id = id,
        createdAt = 1_700_000_000_000,
        updatedAt = 1_700_000_600_000,
        dayKey = 20261014,
        plainText = plainText,
        mood = mood,
        moodEmoji = moodEmoji,
        pinned = pinned,
        // 置顶时间只有「置顶」动作会写；这里给个值，验证排序用的字段能被读出来
        pinnedAt = if (pinned) 1_700_000_600_000 else null,
        deletedAt = null,
        syncState = SYNC_STATE_LOCAL,
    )

    @Test
    fun `entry entity survives a round trip through the domain model`() {
        val entity = entryEntity(pinned = true)

        val domain = entity.toDomain()
        val back = domain.toEntity()

        assertThat(domain.mood).isEqualTo(Mood.GOOD)
        assertThat(domain.pinned).isTrue()
        /*
         * pinnedAt 不在领域模型里 —— 它只由「置顶」这个动作写入，而 domain 只关心是否置顶。
         * 所以往返之后它为 null 是预期的；保存正文时 Repository 会把原值读回来补上。
         */
        assertThat(back).isEqualTo(entity.copy(pinnedAt = null))
    }

    @Test
    fun `unknown mood level degrades to null instead of throwing`() {
        assertThat(entryEntity(mood = 99).toDomain().mood).isNull()
    }

    @Test
    fun `custom mood emoji wins over the mood level when displayed`() {
        val entry = entryEntity(mood = Mood.LOW.level, moodEmoji = "🥱").toDomain()
        assertThat(entry.moodGlyph()).isEqualTo("🥱")
    }

    @Test
    fun `blocks keep their order index and type when written`() {
        val text = EntryBlock.Text(id = "b1", text = "第一段")
        val image = EntryBlock.Image(id = "b2", imageId = "img-1")

        val entities = listOf(
            text.toEntity("e1", 0),
            image.toEntity("e1", 1),
        )

        assertThat(entities.map { it.orderIndex }).containsExactly(0, 1).inOrder()
        assertThat(entities.map { it.type })
            .containsExactly(BlockType.TEXT.wire, BlockType.IMAGE.wire)
            .inOrder()
        assertThat(entities[0].text).isEqualTo("第一段")
        assertThat(entities[0].imageId).isNull()
        assertThat(entities[1].imageId).isEqualTo("img-1")
        assertThat(entities[1].text).isNull()
    }

    @Test
    fun `a corrupt image block is dropped rather than breaking the entry`() {
        val orphanImage = BlockEntity(
            id = "b9",
            entryId = "e1",
            orderIndex = 0,
            type = BlockType.IMAGE.wire,
            text = null,
            imageId = null, // 数据坏了
        )
        assertThat(orphanImage.toDomainOrNull()).isNull()
    }

    @Test
    fun `deprecated divider block is dropped instead of showing as an empty paragraph`() {
        // 0.2.0 移除了分隔线，但老数据里还留着 type=divider 的行
        val legacyDivider = BlockEntity(
            id = "b-divider",
            entryId = "e1",
            orderIndex = 0,
            type = "divider",
            text = null,
            imageId = null,
        )
        assertThat(legacyDivider.toDomainOrNull()).isNull()
    }

    @Test
    fun `unknown future block type is dropped rather than misread as text`() {
        assertThat(BlockType.fromWire("video")).isNull()

        val futureBlock = BlockEntity(
            id = "b10",
            entryId = "e1",
            orderIndex = 0,
            type = "video",
            text = "来自未来版本的数据",
            imageId = null,
        )
        assertThat(futureBlock.toDomainOrNull()).isNull()
    }

    @Test
    fun `a text block keeps its content even when empty`() {
        val emptyText = BlockEntity(
            id = "b3",
            entryId = "e1",
            orderIndex = 0,
            type = BlockType.TEXT.wire,
            text = null,
            imageId = null,
        )
        assertThat(emptyText.toDomainOrNull()).isEqualTo(EntryBlock.Text(id = "b3", text = ""))
    }

    @Test
    fun `summary uses the first non blank line and truncates with an ellipsis`() {
        val entry = entryEntity(plainText = "\n\n  第一行有内容  \n第二行\n", mood = null).toDomain()

        assertThat(entry.summary()).isEqualTo("第一行有内容")
        assertThat(entry.summary(maxLength = 3)).isEqualTo("第一行…")
    }
}
