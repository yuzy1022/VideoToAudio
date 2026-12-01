package com.example.videotoaudio.data

import java.io.File
import java.io.RandomAccessFile

/**
 * jaudiotagger 는 m4a 태그(특히 커버 이미지)가 커져서 moov 박스가 늘어나면 mdat 을 뒤로 밀어내지만,
 * 64비트 청크 오프셋 테이블(co64)은 갱신하지 않는다. Media3 가 만드는 파일은 co64 를 쓰므로
 * 그대로 두면 오디오 데이터 위치가 어긋나 앞부분이 깨진다.
 * 태그 저장 전후의 mdat 위치를 비교해, 어긋난 stco/co64 항목을 바로잡는다.
 */
object Mp4OffsetFixer {

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl")

    /** 파일의 mdat 페이로드 시작 위치 (없으면 null) */
    fun mdatPayloadStart(file: File): Long? = RandomAccessFile(file, "r").use { raf ->
        topLevel(raf).firstOrNull { it.type == "mdat" }?.let { it.offset + it.headerSize }
    }

    /**
     * [oldMdatStart]: 태그 저장 전 mdat 페이로드 위치.
     * 저장 후 mdat 이 이동했는데 오프셋 테이블이 여전히 옛 위치를 가리키면 이동량만큼 더한다.
     */
    fun fix(file: File, oldMdatStart: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            val atoms = topLevel(raf)
            val mdat = atoms.firstOrNull { it.type == "mdat" } ?: return
            val newStart = mdat.offset + mdat.headerSize
            val delta = newStart - oldMdatStart
            if (delta == 0L) return
            val moov = atoms.firstOrNull { it.type == "moov" } ?: return
            for (table in findTables(raf, moov.offset + moov.headerSize, moov.offset + moov.size)) {
                patchTable(raf, table, newStart, mdat.offset + mdat.size, delta)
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

    private fun patchTable(raf: RandomAccessFile, table: Atom, mdatStart: Long, mdatEnd: Long, delta: Long) {
        val is64 = table.type == "co64"
        val base = table.offset + table.headerSize + 4 // version/flags 다음
        raf.seek(base)
        val count = raf.readInt().toLong() and 0xFFFFFFFFL
        if (count == 0L) return
        val entrySize = if (is64) 8 else 4
        fun read(i: Long): Long {
            raf.seek(base + 4 + i * entrySize)
            return if (is64) raf.readLong() else raf.readInt().toLong() and 0xFFFFFFFFL
        }
        // 첫 청크가 어디를 가리키는지로 '옛 위치 그대로인지(stale)' 판단한다
        val first = read(0)
        val oldStart = mdatStart - delta
        val stale = when {
            first == mdatStart -> false                 // 이미 올바름 (jaudiotagger 가 갱신한 stco 등)
            first == oldStart -> true                   // 옛 mdat 시작을 그대로 가리킴
            first !in mdatStart until mdatEnd && (first + delta) in mdatStart until mdatEnd -> true
            else -> false                               // 판단 불가 → 그대로 둠
        }
        if (!stale) return
        for (i in 0 until count) {
            val v = read(i) + delta
            raf.seek(base + 4 + i * entrySize)
            if (is64) raf.writeLong(v) else {
                if (v > 0xFFFFFFFFL) return
                raf.writeInt(v.toInt())
            }
        }
    }
}
