package com.daybook.journal.feature.editor

/**
 * 一个块在正文那一列里的位置与高度（单位：像素，坐标系是正文 Column 的内容坐标）。
 *
 * 记录的是**没有让位位移**的位置：写这个值的 `onGloballyPositioned` 挂在 `offset` 之前，
 * 否则让位一发生，被让位的块就把「让位后的位置」写了进来，落点计算会加上手指偏移再算一次，
 * 位移被算了两遍。
 */
internal data class BlockLayout(val top: Float, val height: Int) {
    val centerY: Float get() = top + height / 2f
}

/**
 * 落点下标：被拖块的中心落在「把它拿走之后」那串块的第几个位置。
 *
 * 数的是中心在被拖中心之上的块有几个 —— 它们会留在前面，其余往后让，于是这个数
 * 正好就是被拖块插入后的下标。
 *
 * [draggedCenterY] 为 null（块还没有布局信息）时返回 null，调用方据此不做任何事。
 * 缺少布局信息（还没量到）的块会被跳过，免得按半个正文算出一个错的落点。
 */
internal fun resolveDropIndex(
    blockIds: List<String>,
    layouts: Map<String, BlockLayout>,
    draggedId: String?,
    draggedCenterY: Float?,
): Int? {
    if (draggedId == null || draggedCenterY == null) return null

    return blockIds
        .filter { it != draggedId }
        .mapNotNull { layouts[it] }
        .count { it.centerY < draggedCenterY }
}

/**
 * 这个块此刻是否该为被拖块**让出一格**。
 *
 * 让位是给用户看的：「松手会落在这里」。所以它必须只在**落点真的变了**时出现 ——
 * 否则就是一句假话：用户看见正文让开了，松手却原地不动（见下）。
 *
 * 三种情况不让位：
 *
 *   · [draggedId] 为空（没在拖）、[dropIndex] 为空（位置未知）；
 *   · 这个块就是被拖的那个 —— 它自己跟着手指走，不参与让位；
 *   · **落点还是被拖块原来的位置**。这一条是关键：原地下标时「插入后」与「插入前」
 *     完全一样，让位只是凭空把正文推开一格。可用户看到的就是「已经挪到位了」，
 *     于是松手时落点仍是原位、一切弹回去 —— 也就是「明明让位了，松手又回去了」。
 */
internal fun shouldMakeRoom(
    blockId: String,
    blockIds: List<String>,
    draggedId: String?,
    dropIndex: Int?,
): Boolean {
    if (draggedId == null || dropIndex == null) return false
    if (blockId == draggedId) return false

    val draggedIndex = blockIds.indexOf(draggedId)
    if (draggedIndex < 0 || dropIndex == draggedIndex) return false

    // 下标按「拿走被拖块之后」算，与 [dropIndex] 同一套坐标系
    val indexAfterRemoval = blockIds.filter { it != draggedId }.indexOf(blockId)
    return indexAfterRemoval >= dropIndex
}
