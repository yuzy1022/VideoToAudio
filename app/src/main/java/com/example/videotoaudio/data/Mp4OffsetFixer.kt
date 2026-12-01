package com.example.videotoaudio.data

import java.io.File
import java.io.RandomAccessFile

/**
 * jaudiotagger 는 mp4/m4a 태그(특히 커버 이미지)가 커져서 moov 박스가 늘어나면 mdat 을 뒤로 밀어내지만,
 * 64비트 청크 오프셋 테이블(co64)은 갱신하지 않는다. Media3 가 만드는 파일은 co64 를 쓰므로
 * 그대로 두면 오디오·비디오 데이터 위치가 어긋나 깨진다.
 * 태그 저장 전에 [snapshot] 을 떠 두고, 저장 후 [fix] 로 mdat 이동량만큼 갱신되지 않은 테이블을 바로잡는다.
 * (트랙이 여러 개인 영상도 테이블마다 따로 판단)
 */
object Mp4OffsetFixer {

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl")

    /** 태그 저장 전 상태: mdat 페이로드 위치와 각 오프셋 테이블의 첫 항목 */
    class Snapshot internal constructor(val mdatStart: Long, val firstEntries: List<Long?>)

    fun snapshot(file: File): Snapshot? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val atoms = topLevel(raf)
            val mdat = atoms.firstOrNull { it.type == "mdat" } ?: return null
            val moov = atoms.firstOrNull { it.type == "moov" } ?: return null
            val tables = findTables(raf, moov.offset + moov.headerSize, moov.offset + moov.size)
            Snapshot(mdat.offset + mdat.headerSize, tables.map { firstEntry(raf, it) })
        }
    }.getOrNull()

    /** 저장 후: mdat 이 움직였는데 첫 항목이 그대로인 테이블은 이동량만큼 더한다 */
    fun fix(file: File, before: Snapshot) {
        RandomAccessFile(file, "rw").use { raf ->
            val atoms = topLevel(raf)
            val mdat = atoms.firstOrNull { it.type == "mdat" } ?: return
            val delta = mdat.offset + mdat.headerSize - before.mdatStart
            if (delta == 0L) return
            val moov = atoms.firstOrNull { it.type == "moov" } ?: return
            val tables = findTables(raf, moov.offset + moov.headerSize, moov.offset + moov.size)
            if (tables.size != before.firstEntries.size) return
            tables.forEachIndexed { i, table ->
                val now = firstEntry(raf, table)
                if (now != null && now == before.firstEntries[i]) shiftTable(raf, table, delta)
            }
        }
    }

    private data class Atom(val type: String, val offset: Long, val size: Long, val headerSize: Int)

    private fun readAtom(raf: RandomAccessFile, offset: Long, limit: Long): Atom? {
        if (offset + 8 > limit) return null
        raf.seek(offset)
        var size = raf.readInt().toLong() and 0xFFFFFFFFL
        val type = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
        var header = 8
        if (size == 1L) {
            size = raf.readLong()
            header = 16
        } else if (size == 0L) {
            size = limit - offset
        }
        if (size < header || offset + size > limit) return null
        return Atom(type, offset, size, header)
    }

    private fun children(raf: RandomAccessFile, start: Long, end: Long): List<Atom> {
        val out = mutableListOf<Atom>()
        var pos = start
        while (true) {
            val a = readAtom(raf, pos, end) ?: break
            out += a
            pos += a.size
        }
        return out
    }

    private fun topLevel(raf: RandomAccessFile) = children(raf, 0, raf.length())

    private fun findTables(raf: RandomAccessFile, start: Long, end: Long): List<Atom> =
        children(raf, start, end).flatMap { a ->
            when (a.type) {
                "stco", "co64" -> listOf(a)
                in CONTAINERS -> findTables(raf, a.offset + a.headerSize, a.offset + a.size)
                else -> emptyList()
            }
        }

    private fun firstEntry(raf: RandomAccessFile, table: Atom): Long? {
        val base = table.offset + table.headerSize + 4 // version/flags 다음
        raf.seek(base)
        val count = raf.readInt().toLong() and 0xFFFFFFFFL
        if (count == 0L) return null
        return if (table.type == "co64") raf.readLong() else raf.readInt().toLong() and 0xFFFFFFFFL
    }

    private fun shiftTable(raf: RandomAccessFile, table: Atom, delta: Long) {
        val is64 = table.type == "co64"
        val base = table.offset + table.headerSize + 4
        raf.seek(base)
        val count = raf.readInt().toLong() and 0xFFFFFFFFL
        val entrySize = if (is64) 8 else 4
        for (i in 0 until count) {
            val pos = base + 4 + i * entrySize
            raf.seek(pos)
            val v = (if (is64) raf.readLong() else raf.readInt().toLong() and 0xFFFFFFFFL) + delta
            raf.seek(pos)
            if (is64) raf.writeLong(v) else {
                if (v > 0xFFFFFFFFL || v < 0) return
                raf.writeInt(v.toInt())
            }
        }
    }
}
