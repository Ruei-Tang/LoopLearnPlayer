package com.looplearn.player

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class DatabaseHelper private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "looplearn_player.db"
        private const val DB_VERSION = 1

        @Volatile
        private var instance: DatabaseHelper? = null

        fun getInstance(context: Context): DatabaseHelper {
            return instance ?: synchronized(this) {
                instance ?: DatabaseHelper(context).also { instance = it }
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE bookshelves (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                folder_uri TEXT NOT NULL,
                window_size INTEGER NOT NULL DEFAULT 5,
                cycles_per_shift INTEGER NOT NULL DEFAULT 5,
                sort_mode TEXT NOT NULL DEFAULT 'NAME_ASC',
                window_start_idx INTEGER NOT NULL DEFAULT 0,
                current_slot_offset INTEGER NOT NULL DEFAULT 0,
                playback_speed REAL NOT NULL DEFAULT 1.0,
                stage_number INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE tracks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                bookshelf_id INTEGER NOT NULL,
                file_uri TEXT NOT NULL,
                display_name TEXT NOT NULL,
                last_modified INTEGER NOT NULL DEFAULT 0,
                file_size INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0,
                total_play_count INTEGER NOT NULL DEFAULT 0,
                stage_play_count INTEGER NOT NULL DEFAULT 0,
                resume_position_ms INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(bookshelf_id) REFERENCES bookshelves(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX idx_tracks_bookshelf ON tracks(bookshelf_id, sort_order)")

        db.execSQL(
            """
            CREATE TABLE app_state (
                k TEXT PRIMARY KEY,
                v TEXT NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Reserved for future schema migrations
    }

    fun getActiveBookshelfId(): Long {
        readableDatabase.rawQuery("SELECT v FROM app_state WHERE k = 'active_bookshelf_id'", null).use { c ->
            if (c.moveToFirst()) {
                return c.getString(0).toLongOrNull() ?: -1L
            }
        }
        return getAllBookshelves().firstOrNull()?.id ?: -1L
    }

    fun setActiveBookshelfId(id: Long) {
        val cv = ContentValues().apply {
            put("k", "active_bookshelf_id")
            put("v", id.toString())
        }
        writableDatabase.insertWithOnConflict("app_state", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun createBookshelf(
        name: String,
        folderUri: String,
        windowSize: Int = 5,
        cyclesPerShift: Int = 5,
        sortMode: SortMode = SortMode.NAME_ASC
    ): Long {
        val cv = ContentValues().apply {
            put("name", name)
            put("folder_uri", folderUri)
            put("window_size", windowSize.coerceIn(1, 50))
            put("cycles_per_shift", cyclesPerShift.coerceIn(1, 100))
            put("sort_mode", sortMode.code)
            put("window_start_idx", 0)
            put("current_slot_offset", 0)
            put("playback_speed", 1.0f)
            put("stage_number", 1)
        }
        return writableDatabase.insert("bookshelves", null, cv)
    }

    fun getAllBookshelves(): List<Bookshelf> {
        val list = mutableListOf<Bookshelf>()
        readableDatabase.rawQuery("SELECT * FROM bookshelves ORDER BY id ASC", null).use { c ->
            while (c.moveToNext()) {
                list.add(readBookshelf(c))
            }
        }
        return list
    }

    fun getBookshelf(id: Long): Bookshelf? {
        readableDatabase.rawQuery("SELECT * FROM bookshelves WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) return readBookshelf(c)
        }
        return null
    }

    private fun readBookshelf(c: Cursor): Bookshelf {
        return Bookshelf(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            name = c.getString(c.getColumnIndexOrThrow("name")),
            folderUri = c.getString(c.getColumnIndexOrThrow("folder_uri")),
            windowSize = c.getInt(c.getColumnIndexOrThrow("window_size")),
            cyclesPerShift = c.getInt(c.getColumnIndexOrThrow("cycles_per_shift")),
            sortMode = SortMode.fromCode(c.getString(c.getColumnIndexOrThrow("sort_mode"))),
            windowStartIdx = c.getInt(c.getColumnIndexOrThrow("window_start_idx")),
            currentSlotOffset = c.getInt(c.getColumnIndexOrThrow("current_slot_offset")),
            playbackSpeed = c.getFloat(c.getColumnIndexOrThrow("playback_speed")),
            stageNumber = c.getInt(c.getColumnIndexOrThrow("stage_number"))
        )
    }

    fun updateBookshelfSettings(
        id: Long,
        name: String,
        windowSize: Int,
        cyclesPerShift: Int,
        sortMode: SortMode
    ) {
        val cv = ContentValues().apply {
            put("name", name)
            put("window_size", windowSize.coerceIn(1, 50))
            put("cycles_per_shift", cyclesPerShift.coerceIn(1, 100))
            put("sort_mode", sortMode.code)
        }
        writableDatabase.update("bookshelves", cv, "id = ?", arrayOf(id.toString()))
        resortTracks(id, sortMode)
    }

    fun updateBookshelfSpeed(id: Long, speed: Float) {
        val cv = ContentValues().apply {
            put("playback_speed", speed.coerceIn(0.75f, 1.5f))
        }
        writableDatabase.update("bookshelves", cv, "id = ?", arrayOf(id.toString()))
    }

    fun updateBookshelfCurrentSlot(id: Long, slotOffset: Int) {
        val cv = ContentValues().apply {
            put("current_slot_offset", slotOffset.coerceAtLeast(0))
        }
        writableDatabase.update("bookshelves", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteBookshelf(id: Long) {
        writableDatabase.delete("bookshelves", "id = ?", arrayOf(id.toString()))
    }

    fun getTracksForBookshelf(bookshelfId: Long): List<Track> {
        val list = mutableListOf<Track>()
        readableDatabase.rawQuery(
            "SELECT * FROM tracks WHERE bookshelf_id = ? ORDER BY sort_order ASC, id ASC",
            arrayOf(bookshelfId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(readTrack(c))
            }
        }
        return list
    }

    fun getTrack(trackId: Long): Track? {
        readableDatabase.rawQuery("SELECT * FROM tracks WHERE id = ?", arrayOf(trackId.toString())).use { c ->
            if (c.moveToFirst()) return readTrack(c)
        }
        return null
    }

    private fun readTrack(c: Cursor): Track {
        return Track(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            bookshelfId = c.getLong(c.getColumnIndexOrThrow("bookshelf_id")),
            fileUri = c.getString(c.getColumnIndexOrThrow("file_uri")),
            displayName = c.getString(c.getColumnIndexOrThrow("display_name")),
            lastModified = c.getLong(c.getColumnIndexOrThrow("last_modified")),
            fileSize = c.getLong(c.getColumnIndexOrThrow("file_size")),
            sortOrder = c.getInt(c.getColumnIndexOrThrow("sort_order")),
            totalPlayCount = c.getInt(c.getColumnIndexOrThrow("total_play_count")),
            stagePlayCount = c.getInt(c.getColumnIndexOrThrow("stage_play_count")),
            resumePositionMs = c.getLong(c.getColumnIndexOrThrow("resume_position_ms")),
            durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms"))
        )
    }

    fun getTrackCount(bookshelfId: Long): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM tracks WHERE bookshelf_id = ?",
            arrayOf(bookshelfId.toString())
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    private fun sortComparator(sortMode: SortMode): Comparator<Track> {
        return when (sortMode) {
            SortMode.NAME_ASC -> Comparator { a, b ->
                NaturalOrderComparator.compare(a.displayName, b.displayName)
            }
            SortMode.NAME_DESC -> Comparator { a, b ->
                NaturalOrderComparator.compare(b.displayName, a.displayName)
            }
            SortMode.DATE_ASC -> compareBy<Track> { it.lastModified }.thenComparator { a, b ->
                NaturalOrderComparator.compare(a.displayName, b.displayName)
            }
            SortMode.DATE_DESC -> compareByDescending<Track> { it.lastModified }.thenComparator { a, b ->
                NaturalOrderComparator.compare(a.displayName, b.displayName)
            }
            SortMode.SIZE_ASC -> compareBy<Track> { it.fileSize }.thenComparator { a, b ->
                NaturalOrderComparator.compare(a.displayName, b.displayName)
            }
            SortMode.SIZE_DESC -> compareByDescending<Track> { it.fileSize }.thenComparator { a, b ->
                NaturalOrderComparator.compare(a.displayName, b.displayName)
            }
        }
    }

    fun syncTracksForBookshelf(
        bookshelfId: Long,
        scannedFiles: List<ScannedMediaFile>,
        sortMode: SortMode
    ): Int {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingByUri = getTracksForBookshelf(bookshelfId).associateBy { it.fileUri }
            val existingByName = existingByUri.values.associateBy { it.displayName }

            val merged = scannedFiles.map { f ->
                val old = existingByUri[f.fileUri] ?: existingByName[f.displayName]
                Track(
                    id = old?.id ?: 0L,
                    bookshelfId = bookshelfId,
                    fileUri = f.fileUri,
                    displayName = f.displayName,
                    lastModified = f.lastModified,
                    fileSize = f.fileSize,
                    sortOrder = 0,
                    totalPlayCount = old?.totalPlayCount ?: 0,
                    stagePlayCount = old?.stagePlayCount ?: 0,
                    resumePositionMs = old?.resumePositionMs ?: 0L,
                    durationMs = old?.durationMs ?: 0L
                )
            }.sortedWith(sortComparator(sortMode))

            val keepIds = mutableSetOf<Long>()
            merged.forEachIndexed { idx, t ->
                val cv = ContentValues().apply {
                    put("bookshelf_id", bookshelfId)
                    put("file_uri", t.fileUri)
                    put("display_name", t.displayName)
                    put("last_modified", t.lastModified)
                    put("file_size", t.fileSize)
                    put("sort_order", idx)
                    put("total_play_count", t.totalPlayCount)
                    put("stage_play_count", t.stagePlayCount)
                    put("resume_position_ms", t.resumePositionMs)
                    put("duration_ms", t.durationMs)
                }
                if (t.id > 0L) {
                    db.update("tracks", cv, "id = ?", arrayOf(t.id.toString()))
                    keepIds.add(t.id)
                } else {
                    val newId = db.insert("tracks", null, cv)
                    keepIds.add(newId)
                }
            }

            for (old in existingByUri.values) {
                if (old.id !in keepIds) {
                    db.delete("tracks", "id = ?", arrayOf(old.id.toString()))
                }
            }

            val bs = getBookshelf(bookshelfId)
            if (bs != null && merged.isNotEmpty()) {
                val safeStart = ((bs.windowStartIdx % merged.size) + merged.size) % merged.size
                val effW = minOf(bs.windowSize.coerceAtLeast(1), merged.size)
                val safeSlot = bs.currentSlotOffset.coerceIn(0, effW - 1)
                val bcv = ContentValues().apply {
                    put("window_start_idx", safeStart)
                    put("current_slot_offset", safeSlot)
                }
                db.update("bookshelves", bcv, "id = ?", arrayOf(bookshelfId.toString()))
            }

            db.setTransactionSuccessful()
            return merged.size
        } finally {
            db.endTransaction()
        }
    }

    fun resortTracks(bookshelfId: Long, sortMode: SortMode) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val sorted = getTracksForBookshelf(bookshelfId).sortedWith(sortComparator(sortMode))
            sorted.forEachIndexed { idx, t ->
                val cv = ContentValues().apply { put("sort_order", idx) }
                db.update("tracks", cv, "id = ?", arrayOf(t.id.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getActiveWindowTracks(bookshelf: Bookshelf): List<Track> {
        val allTracks = getTracksForBookshelf(bookshelf.id)
        if (allTracks.isEmpty()) return emptyList()
        val n = allTracks.size
        val effW = minOf(bookshelf.windowSize.coerceAtLeast(1), n)
        val start = ((bookshelf.windowStartIdx % n) + n) % n
        return (0 until effW).map { offset ->
            allTracks[(start + offset) % n]
        }
    }

    fun updateTrackPosition(trackId: Long, positionMs: Long, durationMs: Long) {
        if (trackId <= 0L) return
        val safePos = if (durationMs > 0L && positionMs >= durationMs - 1500L) 0L else positionMs.coerceAtLeast(0L)
        val cv = ContentValues().apply {
            put("resume_position_ms", safePos)
            if (durationMs > 0L) {
                put("duration_ms", durationMs)
            }
        }
        writableDatabase.update("tracks", cv, "id = ?", arrayOf(trackId.toString()))
    }

    fun resetStageCounts(bookshelfId: Long) {
        val cv = ContentValues().apply { put("stage_play_count", 0) }
        writableDatabase.update("tracks", cv, "bookshelf_id = ?", arrayOf(bookshelfId.toString()))
    }

    fun shiftWindowManually(bookshelfId: Long, delta: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val bs = getBookshelf(bookshelfId) ?: return
            val n = getTrackCount(bookshelfId)
            if (n <= 0) return
            val newStart = (((bs.windowStartIdx + delta) % n) + n) % n
            val newStage = (bs.stageNumber + delta).coerceAtLeast(1)

            val resetCv = ContentValues().apply { put("stage_play_count", 0) }
            db.update("tracks", resetCv, "bookshelf_id = ?", arrayOf(bookshelfId.toString()))

            val bcv = ContentValues().apply {
                put("window_start_idx", newStart)
                put("current_slot_offset", 0)
                put("stage_number", newStage)
            }
            db.update("bookshelves", bcv, "id = ?", arrayOf(bookshelfId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setWindowStartIndex(bookshelfId: Long, startIdx: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val n = getTrackCount(bookshelfId)
            if (n <= 0) return
            val safeStart = ((startIdx % n) + n) % n

            val resetCv = ContentValues().apply { put("stage_play_count", 0) }
            db.update("tracks", resetCv, "bookshelf_id = ?", arrayOf(bookshelfId.toString()))

            val bcv = ContentValues().apply {
                put("window_start_idx", safeStart)
                put("current_slot_offset", 0)
            }
            db.update("bookshelves", bcv, "id = ?", arrayOf(bookshelfId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun recordCompletePlayAndEvaluateWindow(bookshelfId: Long, finishedTrackId: Long): WindowAdvanceResult {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                "UPDATE tracks SET total_play_count = total_play_count + 1, " +
                    "stage_play_count = stage_play_count + 1, " +
                    "resume_position_ms = 0 WHERE id = ?",
                arrayOf(finishedTrackId.toString())
            )

            val bs = getBookshelf(bookshelfId)
                ?: return WindowAdvanceResult(false, 0, 1, 0)
            val allTracks = getTracksForBookshelf(bookshelfId)
            if (allTracks.isEmpty()) {
                db.setTransactionSuccessful()
                return WindowAdvanceResult(false, bs.windowStartIdx, bs.stageNumber, 0)
            }

            val n = allTracks.size
            val effW = minOf(bs.windowSize.coerceAtLeast(1), n)
            val start = ((bs.windowStartIdx % n) + n) % n
            val windowTracks = (0 until effW).map { allTracks[(start + it) % n] }

            val minStageCount = windowTracks.minOfOrNull { it.stagePlayCount } ?: 0

            val result = if (minStageCount >= bs.cyclesPerShift) {
                val newStart = (start + 1) % n
                val newStage = bs.stageNumber + 1

                val resetCv = ContentValues().apply { put("stage_play_count", 0) }
                db.update("tracks", resetCv, "bookshelf_id = ?", arrayOf(bookshelfId.toString()))

                val bcv = ContentValues().apply {
                    put("window_start_idx", newStart)
                    put("current_slot_offset", 0)
                    put("stage_number", newStage)
                }
                db.update("bookshelves", bcv, "id = ?", arrayOf(bookshelfId.toString()))

                WindowAdvanceResult(
                    advanced = true,
                    newWindowStartIdx = newStart,
                    newStageNumber = newStage,
                    minStageCount = 0
                )
            } else {
                WindowAdvanceResult(
                    advanced = false,
                    newWindowStartIdx = start,
                    newStageNumber = bs.stageNumber,
                    minStageCount = minStageCount
                )
            }

            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }
}
