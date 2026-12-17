package com.looplearn.player

enum class SortMode(val code: String, val label: String) {
    NAME_ASC("NAME_ASC", "檔名自然排序 (A → Z)"),
    NAME_DESC("NAME_DESC", "檔名自然排序 (Z → A)"),
    DATE_ASC("DATE_ASC", "修改日期 (舊 → 新)"),
    DATE_DESC("DATE_DESC", "修改日期 (新 → 舊)"),
    SIZE_ASC("SIZE_ASC", "檔案大小 (小 → 大)"),
    SIZE_DESC("SIZE_DESC", "檔案大小 (大 → 小)");

    companion object {
        fun fromCode(code: String?): SortMode {
            return entries.firstOrNull { it.code == code } ?: NAME_ASC
        }
    }
}

data class Bookshelf(
    val id: Long,
    val name: String,
    val folderUri: String,
    val windowSize: Int = 5,
    val cyclesPerShift: Int = 5,
    val sortMode: SortMode = SortMode.NAME_ASC,
    val windowStartIdx: Int = 0,
    val currentSlotOffset: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val stageNumber: Int = 1
)

data class Track(
    val id: Long,
    val bookshelfId: Long,
    val fileUri: String,
    val displayName: String,
    val lastModified: Long,
    val fileSize: Long,
    val sortOrder: Int,
    val totalPlayCount: Int = 0,
    val stagePlayCount: Int = 0,
    val resumePositionMs: Long = 0L,
    val durationMs: Long = 0L
)

data class ScannedMediaFile(
    val fileUri: String,
    val displayName: String,
    val lastModified: Long,
    val fileSize: Long
)

data class WindowAdvanceResult(
    val advanced: Boolean,
    val newWindowStartIdx: Int,
    val newStageNumber: Int,
    val minStageCount: Int
)
