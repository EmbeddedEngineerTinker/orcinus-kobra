package app.orcinus.shadow.core.ui.anycubic

import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** A filament the print really uses; [index] counts from 0, as T0, T1 in the G-code. */
data class AnycubicFilament(val index: Int, val material: String, val rgb: Int, val grams: Double?)

/** What the upload needs to know of a G-code file of OrcaSlicer. */
data class AnycubicGcodeInfo(
    val filaments: List<AnycubicFilament>,
    val hasPaintInfo: Boolean,
    /** Where the line "; HEADER_BLOCK_END" starts, in bytes; -1 without a header. */
    val headerEnd: Long,
) {
    val canAddPaintInfo: Boolean get() = !hasPaintInfo && headerEnd >= 0 && filaments.isNotEmpty()
}

/**
 * Anycubic's app builds its filament selection, an ACE slot for every filament,
 * from the line "; paint_info = [...]", which Anycubic Slicer Next writes and
 * OrcaSlicer does not. OrcaSlicer names the filaments a plate uses in the
 * header ("; filament: 1,3", counted from 1), and their types and colours in
 * the settings at the end of the file.
 */
object AnycubicGcode {
    private const val HEADER_END = "; HEADER_BLOCK_END"
    private const val MAX_LINE = 32 * 1024
    private const val WHITE = 0xFFFFFF

    /** The longest file name the cloud takes is 120 characters. */
    private const val MAX_NAME = 100

    fun read(input: InputStream): AnycubicGcodeInfo {
        var headerEnd = -1L
        var paintInfo = false
        var used: String? = null
        var weights: String? = null
        var types: String? = null
        var colours: String? = null
        forEachComment(input) { offset, line ->
            when {
                headerEnd < 0 && line.startsWith(HEADER_END) -> headerEnd = offset
                line.startsWith("; paint_info = ") -> paintInfo = true
                headerEnd < 0 && line.startsWith("; filament: ") -> used = line.substring(12)
                line.startsWith("; filament used [g] = ") -> weights = line.substring(22)
                line.startsWith("; filament_type = ") -> types = line.substring(18)
                line.startsWith("; filament_colour = ") -> colours = line.substring(20)
            }
        }
        val grams = weights?.split(',')?.map { it.trim().toDoubleOrNull() }.orEmpty()
        val typeList = configList(types)
        val colourList = configList(colours)
        val indices = used?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.map { it - 1 }?.filter { it >= 0 }?.takeIf { it.isNotEmpty() }
            ?: grams.indices.filter { (grams[it] ?: 0.0) > 0.0 }.takeIf { it.isNotEmpty() }
            ?: if (typeList.isEmpty()) emptyList() else listOf(0)
        val filaments = indices.distinct().sorted().map { index ->
            AnycubicFilament(
                index = index,
                material = typeList.getOrNull(index)?.takeIf { it.isNotBlank() } ?: "PLA",
                rgb = colour(colourList.getOrNull(index)),
                grams = grams.getOrNull(index),
            )
        }
        return AnycubicGcodeInfo(filaments, paintInfo, headerEnd)
    }

    /** Copies [source] with the filament list in the header and at the end, where Anycubic Slicer Next writes it. */
    fun addPaintInfo(source: File, target: File, info: AnycubicGcodeInfo) {
        require(info.canAddPaintInfo) { "The G-code has no header or no filaments" }
        val line = paintInfoLine(info.filaments)
        source.inputStream().buffered().use { input ->
            BufferedOutputStream(target.outputStream()).use { out ->
                copy(input, out, info.headerEnd)
                out.write(line.toByteArray())
                var last = '\n'.code
                val buffer = ByteArray(COPY_BUFFER)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) {
                        out.write(buffer, 0, count)
                        last = buffer[count - 1].toInt()
                    }
                }
                if (last != '\n'.code) out.write('\n'.code)
                out.write("; ams_info = begin\n$line; ams_info = end\n".toByteArray())
            }
        }
    }

    fun paintInfoLine(filaments: List<AnycubicFilament>): String =
        filaments.joinToString(",", "; paint_info = [", "]\n") { filament ->
            val red = filament.rgb shr 16 and 0xFF
            val green = filament.rgb shr 8 and 0xFF
            val blue = filament.rgb and 0xFF
            """{"material_type":"${escape(filament.material)}","paint_color":[$red,$green,$blue],"paint_index":${filament.index}}"""
        }

    /** The name the file gets in the cloud, without the characters its page refuses. */
    fun cloudName(name: String?): String {
        val base = name.orEmpty()
            .substringAfterLast('/')
            .replace(Regex("(?i)\\.(gcode|gco|g)$"), "")
            .replace(Regex("[:*?\"\\\\<>|\\p{Cntrl}]"), "_")
            .trim()
            .take(MAX_NAME)
            .trim()
        return base.ifEmpty { "plate" } + ".gcode"
    }

    private fun escape(text: String) = text.filter { it >= ' ' }.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun configList(value: String?): List<String> = value?.split(';')?.map { it.trim().trim('"').trim() }.orEmpty()

    private fun colour(value: String?): Int {
        val digits = value?.removePrefix("#")?.take(6) ?: return WHITE
        return digits.takeIf { it.length == 6 }?.toIntOrNull(16) ?: WHITE
    }

    private fun copy(input: InputStream, out: OutputStream, count: Long) {
        val buffer = ByteArray(COPY_BUFFER)
        var left = count
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            check(read > 0) { "The G-code is shorter than expected" }
            out.write(buffer, 0, read)
            left -= read
        }
    }

    /** Calls [block] for every line that starts with ";" and only skips the others, so a file of 100 MB is read quickly. */
    private inline fun forEachComment(input: InputStream, block: (offset: Long, line: String) -> Unit) {
        val buffer = ByteArray(COPY_BUFFER)
        val line = ByteArray(MAX_LINE)
        val newline = '\n'.code.toByte()
        var length = 0
        var lineStart = 0L
        var position = 0L
        var atStart = true
        var comment = false
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            for (i in 0 until count) {
                val byte = buffer[i]
                if (atStart) {
                    atStart = false
                    comment = byte == ';'.code.toByte()
                    lineStart = position
                    length = 0
                }
                position++
                if (byte == newline) {
                    if (comment) block(lineStart, String(line, 0, length, Charsets.UTF_8).trimEnd('\r'))
                    atStart = true
                } else if (comment && length < MAX_LINE) {
                    line[length++] = byte
                }
            }
        }
        if (!atStart && comment) block(lineStart, String(line, 0, length, Charsets.UTF_8).trimEnd('\r'))
    }

    private const val COPY_BUFFER = 64 * 1024
}
