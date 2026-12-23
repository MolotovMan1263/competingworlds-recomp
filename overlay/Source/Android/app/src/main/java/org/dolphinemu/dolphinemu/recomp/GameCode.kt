// SPDX-License-Identifier: GPL-3.0-or-later

package org.dolphinemu.dolphinemu.recomp

import java.io.File
import java.nio.ByteBuffer

/**
 * The parts of building the game's code that aren't done by the recompiler or the compiler.
 * The same steps as recomp/link.py, recomp/hooks.py and gen_module_tables.py on a PC.
 */
object GameCode {
    /** Where the game always loads its field and battle modules. */
    private class Slot(val file: String, val id: Int, val base: Long, val bss: Long)

    private val slots = listOf(
        Slot("US_r_Top2field.rel", 2, 0x80C00020, 0x80C6EC20),
        Slot("US_r_Top2Btl.rel", 1, 0x81200020, 0x812BFD20)
    )
    val modules = slots.map { it.file }

    private fun ByteBuffer.u32(at: Int) = getInt(at).toLong() and 0xFFFFFFFFL
    private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xFFFF

    /** Adds the code of the [modules] to the main program, so that all of it can be recompiled at once. */
    fun link(dol: ByteArray, modules: Map<String, ByteArray>): ByteArray {
        val head = ByteBuffer.wrap(dol.copyOf(0x100))
        var place = (0 until 7).first { head.u32(0x90 + it * 4) == 0L }
        val parts = mutableListOf(dol)
        var size = dol.size
        for (slot in slots) {
            val (at, text) = relocate(modules.getValue(slot.file), slot)
            val padding = (32 - size % 32) % 32
            parts += ByteArray(padding)
            size += padding
            check(place < 7) { "No room for ${slot.file}." }
            head.putInt(place * 4, size)
            head.putInt(0x48 + place * 4, at.toInt())
            head.putInt(0x90 + place * 4, text.size)
            parts += text
            size += text.size
            place++
        }
        val out = ByteBuffer.allocate(size)
        parts.forEach(out::put)
        head.array().copyInto(out.array())
        return out.array()
    }

    private fun relocate(rel: ByteArray, slot: Slot): Pair<Long, ByteArray> {
        val d = ByteBuffer.wrap(rel)
        val img = ByteBuffer.wrap(rel.copyOf())
        check(d.getInt(0) == slot.id) { "${slot.file} isn't the expected module." }
        val count = d.getInt(0x0C)
        val info = d.getInt(0x10)
        val address = LongArray(count)
        val code = mutableListOf<IntRange>()
        for (i in 0 until count) {
            val offset = d.getInt(info + i * 8)
            val length = d.getInt(info + i * 8 + 4)
            if (length == 0) continue
            val start = offset and 1.inv()
            address[i] = if (start != 0) slot.base + start else slot.bss
            if (offset and 1 != 0) code += start until start + length
        }
        fun replace(at: Int, mask: Long, value: Long) =
            img.putInt(at, ((img.u32(at) and mask.inv()) or (value and mask)).toInt())

        val imports = d.getInt(0x28)
        for (k in 0 until d.getInt(0x2C) step 8) {
            val source = d.getInt(imports + k)
            var p = d.getInt(imports + k + 4)
            check(source == 0 || source == slot.id) { "${slot.file} uses an unknown module." }
            var section = 0
            var pos = 0L
            while (true) {
                pos += d.u16(p)
                val type = d.get(p + 2).toInt() and 0xFF
                val s = d.get(p + 3).toInt() and 0xFF
                val add = d.u32(p + 4)
                p += 8
                if (type == 203) break
                if (type == 202) {
                    section = s
                    pos = 0
                    continue
                }
                if (type == 0 || type == 201) continue
                val target = (if (source == 0) add else address[s] + add) and 0xFFFFFFFFL
                val pc = address[section] + pos
                val at = (pc - slot.base).toInt()
                when (type) {
                    1 -> img.putInt(at, target.toInt())
                    3, 4 -> img.putShort(at, target.toShort())
                    5 -> img.putShort(at, (target shr 16).toShort())
                    6 -> img.putShort(at, ((target + 0x8000) shr 16).toShort())
                    2 -> replace(at, 0x03FFFFFC, target)
                    10 -> replace(at, 0x03FFFFFC, target - pc)
                    7, 8, 9 -> replace(at, 0xFFFC, target)
                    11, 12, 13 -> replace(at, 0xFFFC, target - pc)
                    else -> error("${slot.file}: unknown relocation $type.")
                }
            }
        }
        val text = code.single()
        return slot.base + text.first to img.array().copyOfRange(text.first, text.last + 1)
    }

    private const val MARK = "/* widescreen */ "
    private val chunkStart = Regex("""_([0-9A-F]{8})\.c$""")

    /** Adds our changes to the generated C. [hooks] has a line for each: address, tab, code. */
    fun addHooks(chunks: File, hooks: String) {
        val files = chunks.listFiles().orEmpty()
            .mapNotNull { f -> chunkStart.find(f.name)?.let { it.groupValues[1].toLong(16) to f } }.sortedBy { it.first }
        val sites = hooks.lines().filter { it.isNotBlank() }.map { line ->
            line.substringBefore('\t').toLong(16) to line.substringAfter('\t')
        }
        for ((file, here) in sites.groupBy { site -> files.last { it.first <= site.first }.second }) {
            var text = file.readText(Charsets.ISO_8859_1)
            for ((site, code) in here) {
                val start = text.indexOf("\nlabel_%08X:".format(site))
                val end = text.indexOf("\nlabel_%08X:".format(site + 4), maxOf(start, 0))
                check(start >= 0 && end >= 0) { "The place for a change is missing: %08X.".format(site) }
                val body = text.substring(start, end).split('\n').filterNot { MARK in it }.joinToString("\n").trimEnd('\n')
                text = text.substring(0, start) + body + "\n    " + MARK + code + "\n" + text.substring(end)
            }
            file.writeText(text, Charsets.ISO_8859_1)
        }
    }

    private val guard = Regex("""address >= (0x[0-9A-Fa-f]+)u && address < (0x[0-9A-Fa-f]+)u""")
    private val offset = Regex("""u32\s+offset\s*=\s*address\s*-\s*(0x[0-9A-Fa-f]+)u\s*;\s*if\s*\(\s*offset\s*<\s*(0x[0-9A-Fa-f]+)u""")
    private val function = Regex("""void func_([0-9A-Fa-f]{8})\(CPUState\* ctx\);""")
    private val smcLine = Regex("""^(0x[0-9A-Fa-f]+)-(0x[0-9A-Fa-f]+)""")

    /** Lists which addresses the code covers, with a checksum of the original for each part. */
    fun moduleTables(header: String, smc: String, dol: ByteArray): String {
        fun hex(text: String) = text.removePrefix("0x").toLong(16)
        val code = (guard.findAll(header).map { hex(it.groupValues[1]) to hex(it.groupValues[2]) } +
            offset.findAll(header).map { hex(it.groupValues[1]).let { a -> a to a + hex(it.groupValues[2]) } })
            .distinct().sortedWith(compareBy({ it.first }, { it.second })).toList()
        val starts = function.findAll(header).map { it.groupValues[1].toLong(16) }.distinct().sorted().toList()
        check(code.isNotEmpty() && starts.isNotEmpty()) { "The recompiled code is incomplete." }
        val chunks = starts.mapIndexed { i, start ->
            val range = code.first { start >= it.first && start < it.second }
            val next = starts.getOrNull(i + 1)?.takeIf { it >= range.first && it < range.second }
            start to (next ?: range.second)
        }
        val smcRanges = smc.lines().mapNotNull { smcLine.find(it.trim()) }
            .map { hex(it.groupValues[1]) to hex(it.groupValues[2]) + 4 }.sortedWith(compareBy({ it.first }, { it.second }))

        val d = ByteBuffer.wrap(dol)
        val sections = (0 until 18).map { Triple(d.u32(0x48 + it * 4), d.u32(0x90 + it * 4), d.u32(it * 4)) }
            .filter { it.first != 0L && it.second != 0L && it.third != 0L }

        fun checksum(from: Long, to: Long): ULong {
            val (start, _, file) = sections.first { it.first <= from && to <= it.first + it.second }
            var h = 0xCBF29CE484222325UL
            for (i in (file + from - start).toInt() until (file + to - start).toInt()) {
                h = (h xor (dol[i].toULong() and 0xFFUL)) * 0x100000001B3UL
            }
            return h
        }

        return buildString {
            fun table(name: String, ranges: List<Pair<Long, Long>>) {
                append("static const StaticRecompRange $name[] = {\n")
                for ((a, b) in ranges) append("    {0x%08Xu, 0x%08Xu},\n".format(a, b))
                if (ranges.isEmpty()) append("    {0u, 0u},\n")
                append("};\n")
            }
            table("s_code_ranges", code)
            append("#define MODULE_CODE_RANGE_COUNT ${code.size}u\n")
            table("s_smc_ranges", smcRanges)
            append("#define MODULE_SMC_RANGE_COUNT ${smcRanges.size}u\n")
            table("s_chunk_ranges", chunks)
            append("#define MODULE_CHUNK_RANGE_COUNT ${chunks.size}u\n")
            append("static const u64 s_chunk_hashes[] = {\n")
            for ((a, b) in chunks) append("    0x%016Xu,\n".format(checksum(a, b).toLong()))
            append("};\n")
        }
    }
}
