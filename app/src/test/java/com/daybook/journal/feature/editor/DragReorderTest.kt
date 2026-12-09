package com.daybook.journal.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 图片拖动排序的判定。
 *
 * 这几条盯的是同一个用户可见的毛病：**拿起来（或没拖够）时正文就自己让开一格，松手却
 * 什么都没有换** —— 也就是「明明让位了，松手又回去了」。让位必须是「落点真的变了」的信号，
 * 否则它就是在骗人。
 */
class DragReorderTest {

    /*
     * 一列典型布局，单位是像素：
     *
     *   t0  文本       top 0   高 100    中心 50
     *   i1  第一张图   top 100 高 600    中心 400
     *   t1  文本       top 700 高 100    中心 750
     *   i2  第二张图   top 800 高 400    中心 1000
     */
    private val ids = listOf("t0", "i1", "t1", "i2")
    private val layouts = mapOf(
        "t0" to BlockLayout(top = 0f, height = 100),
        "i1" to BlockLayout(top = 100f, height = 600),
        "t1" to BlockLayout(top = 700f, height = 100),
        "i2" to BlockLayout(top = 800f, height = 400),
    )

    private fun dropIndexFor(draggedId: String?, centerY: Float?): Int? =
        resolveDropIndex(
            blockIds = ids,
            layouts = layouts,
            draggedId = draggedId,
            draggedCenterY = centerY,
        )

    // ---------- 落点 ----------

    @Test
    fun `拿起不动时落点就是原位`() {
        // i1 的中心在 400；其它块的中心（50、750、1000）没有一个在它上面
        assertEquals(1, dropIndexFor("i1", centerY = 400f))
    }

    @Test
    fun `往下拖过一格落点加一`() {
        // 越过 t1 的中心 750
        assertEquals(2, dropIndexFor("i1", centerY = 760f))
    }

    @Test
    fun `一直拖到底落到最后`() {
        assertEquals(3, dropIndexFor("i1", centerY = 2000f))
    }

    @Test
    fun `往上拖回顶部落到最前`() {
        assertEquals(0, dropIndexFor("i1", centerY = 0f))
    }

    @Test
    fun `没有在拖或位置未知时没有落点`() {
        assertNull(dropIndexFor(null, centerY = 500f))
        assertNull(dropIndexFor("i1", centerY = null))
    }

    @Test
    fun `还没量到位置的块不参与落点`() {
        val partial = resolveDropIndex(
            blockIds = ids,
            layouts = layouts - "t1",
            draggedId = "i1",
            draggedCenterY = 500f,
        )
        // 只剩 t0(50) 与 i2(1000)：只有 t0 在 500 之上
        assertEquals(1, partial)
    }

    // ---------- 让位 ----------

    @Test
    fun `拿起来还没挪动时谁都不让位`() {
        val drop = dropIndexFor("i1", centerY = 400f)!!

        ids.forEach { id ->
            assertFalse(
                "落点仍在原位时 $id 不该让位 —— 让了就是假的「已经挪到位」",
                shouldMakeRoom(blockId = id, blockIds = ids, draggedId = "i1", dropIndex = drop),
            )
        }
    }

    @Test
    fun `往下拖过一格后下方的块让位`() {
        val drop = dropIndexFor("i1", centerY = 760f)!!

        // t1 会顶到前面去（它从 700 上移到 100），不该让
        assertFalse(shouldMakeRoom(blockId = "t1", blockIds = ids, draggedId = "i1", dropIndex = drop))
        // i2 得给插进来的图让一格
        assertTrue(shouldMakeRoom(blockId = "i2", blockIds = ids, draggedId = "i1", dropIndex = drop))
        // 前面的 t0 不动
        assertFalse(shouldMakeRoom(blockId = "t0", blockIds = ids, draggedId = "i1", dropIndex = drop))
    }

    @Test
    fun `往上拖时沿途的块全部让位`() {
        val drop = dropIndexFor("i2", centerY = 0f)!!
        assertEquals(0, drop)

        assertTrue(shouldMakeRoom(blockId = "t0", blockIds = ids, draggedId = "i2", dropIndex = drop))
        assertTrue(shouldMakeRoom(blockId = "i1", blockIds = ids, draggedId = "i2", dropIndex = drop))
        assertTrue(shouldMakeRoom(blockId = "t1", blockIds = ids, draggedId = "i2", dropIndex = drop))
    }

    @Test
    fun `被拖的那个块自己永远不让位`() {
        val drop = dropIndexFor("i1", centerY = 0f)!!
        assertFalse(shouldMakeRoom(blockId = "i1", blockIds = ids, draggedId = "i1", dropIndex = drop))
    }

    @Test
    fun `没在拖或位置未知时不让位`() {
        assertFalse(shouldMakeRoom(blockId = "i2", blockIds = ids, draggedId = null, dropIndex = 2))
        assertFalse(shouldMakeRoom(blockId = "i2", blockIds = ids, draggedId = "i1", dropIndex = null))
    }
}
