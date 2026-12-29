package app.orcinus.shadow.core.ui.anycubic

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnycubicGcodeTest {
    private val folder: File = kotlin.io.path.createTempDirectory("anycubic").toFile()

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private val sample = """
        ; HEADER_BLOCK_START
        ; filament: 1,3
        ; HEADER_BLOCK_END
        T0
        G1 X1 E1
        ; filament used [g] = 1.50, 0, 2.25
        ; filament_colour = #FF0000;#00FF00;#0000FF
        ; filament_type = PLA;PETG;"PLA+"
    """.trimIndent()

    private fun read(text: String) = AnycubicGcode.read(text.byteInputStream())

    @Test
    fun `the filaments the plate uses`() {
        val info = read(sample)
        assertEquals(
            listOf(AnycubicFilament(0, "PLA", 0xFF0000, 1.5), AnycubicFilament(2, "PLA+", 0x0000FF, 2.25)),
            info.filaments,
        )
        assertTrue(info.canAddPaintInfo)
        assertEquals(info.filaments, read(sample.replace("\n", "\r\n")).filaments)
    }

    @Test
    fun `the weights name the filaments when the header does not`() {
        val info = read(sample.replace("; filament: 1,3\n", "").replace("1.50, 0, 2.25", "0, 4.20"))
        assertEquals(listOf(AnycubicFilament(1, "PETG", 0x00FF00, 4.2)), info.filaments)
    }

    @Test
    fun `G-code without a header is left alone`() {
        assertFalse(read("G28\nG1 X1\n").canAddPaintInfo)
    }

    @Test
    fun `the header is found behind long lines`() {
        val text = "; HEADER_BLOCK_START\n" + "; x".padEnd(200_000, 'x') + "\n" + "G1 X1\n".repeat(50_000) + "; HEADER_BLOCK_END\n"
        assertEquals(text.indexOf("; HEADER_BLOCK_END").toLong(), read(text).headerEnd)
    }

    @Test
    fun `names the cloud takes`() {
        assertEquals("Holder.gcode", AnycubicGcode.cloudName("Holder.gcode"))
        assertEquals("Größe 1_2.gcode", AnycubicGcode.cloudName("Größe 1:2.gcode"))
        assertEquals("plate.gcode", AnycubicGcode.cloudName(null))
        assertTrue(AnycubicGcode.cloudName("a".repeat(300)).length <= 106)
    }

    @Test
    fun `only Anycubic printers print from the cloud`() {
        assertTrue(isAnycubicPrinter("Anycubic Kobra X"))
        assertFalse(isAnycubicPrinter("Bambu Lab A1"))
        assertFalse(isAnycubicPrinter(null))
    }

    /** G-code of OrcaSlicer 2.5.3 for the Kobra X that uses the filaments 1 and 3 of three. */
    @Test
    fun `the list goes into real G-code and nothing else changes`() {
        val source = File("src/androidTest/assets/kobra_x.gcode")
        val info = source.inputStream().use(AnycubicGcode::read)
        assertEquals(listOf(0 to 0xFF0000, 2 to 0x0000FF), info.filaments.map { it.index to it.rgb })

        val target = File(folder, "anycubic.gcode")
        AnycubicGcode.addPaintInfo(source, target, info)
        val before = source.readBytes()
        val after = target.readBytes()
        val line = AnycubicGcode.paintInfoLine(info.filaments).toByteArray()
        val at = info.headerEnd.toInt()
        assertContentEquals(before.copyOfRange(0, at), after.copyOfRange(0, at))
        assertContentEquals(line, after.copyOfRange(at, at + line.size))
        assertContentEquals(before.copyOfRange(at, before.size), after.copyOfRange(at + line.size, line.size + before.size))
        // Sent a second time, the file keeps its one list.
        assertFalse(target.inputStream().use(AnycubicGcode::read).canAddPaintInfo)
    }
}
