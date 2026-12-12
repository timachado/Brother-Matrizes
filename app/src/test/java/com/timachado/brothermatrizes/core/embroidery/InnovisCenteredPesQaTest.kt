package com.timachado.brothermatrizes.core.embroidery

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comparação experimental de origem PEC; não equivale a teste na máquina. */
class InnovisCenteredPesQaTest {
    private fun sample(): EmbroideryDesign = VectorMatrixGenerator.generate(
        VectorArtwork(
            label = "QA Innovis centragem",
            paths = listOf(
                VectorPath(listOf(
                    VectorPoint(0f, 0f), VectorPoint(90f, 0f),
                    VectorPoint(90f, 110f), VectorPoint(0f, 110f)
                ), closed = true),
                VectorPath(listOf(
                    VectorPoint(150f, 5f), VectorPoint(230f, 5f),
                    VectorPoint(230f, 105f), VectorPoint(150f, 105f)
                ), closed = true)
            )
        ),
        VectorMatrixOptions(
            widthMm = 60f,
            fillMode = VectorFillMode.TATAMI,
            tatamiRowSpacingMm = 0.5f,
            hoopProfile = HoopProfile.H100X100,
            outputFormat = "PES"
        )
    ).getOrThrow()

    private data class Needle(val x: Int, val y: Int)
    private data class PecStream(val stitches: List<Needle>, val width: Int, val height: Int)

    // Independent PEC delta decoder: deliberately does not call
    // EmbroideryIO or assume a four-byte origin header.
    private fun decodePec(bytes: ByteArray): PecStream {
        assertEquals("#PES0001", bytes.copyOfRange(0, 8).toString(Charsets.US_ASCII))
        fun u(i: Int) = bytes[i].toInt() and 255
        fun le(i: Int, n: Int): Int =
            (0 until n).fold(0) { value, j -> value or (u(i + j) shl (j * 8)) }
        val block = le(8, 4) + 512
        val end = block + le(block + 2, 3)
        assertTrue(block >= 524 && end <= bytes.size)
        assertEquals(0x31, u(block + 5))
        assertEquals(0xFF, u(block + 6))
        assertEquals(0xF0, u(block + 7))
        var cursor = block + 16
        var x = 0
        var y = 0
        var ended = false
        val stitches = mutableListOf<Needle>()
        fun axis(): Pair<Int, Boolean> {
            check(cursor < end)
            val hi = u(cursor++)
            if (hi and 0x80 == 0) {
                return (if (hi >= 64) hi - 128 else hi) to false
            }
            check(cursor < end)
            val value = ((hi and 15) shl 8) or u(cursor++)
            return (if (value >= 2048) value - 4096 else value) to
                (hi and 0x30 != 0)
        }
        while (cursor < end) {
            if (u(cursor) == 0xFF) {
                ended = true
                break
            }
            if (u(cursor) == 0xFE && cursor + 2 < end && u(cursor + 1) == 0xB0) {
                cursor += 3
                continue
            }
            val (dx, moveX) = axis()
            val (dy, moveY) = axis()
            x += dx
            y += dy
            if (!moveX && !moveY) stitches += Needle(x, y)
        }
        assertTrue("Fim PEC precisa existir dentro do bloco declarado", ended)
        assertTrue("A matriz precisa conter pontadas", stitches.isNotEmpty())
        return PecStream(stitches, le(block + 8, 2), le(block + 10, 2))
    }

    @Test
    fun centeredMachineProfileKeepsEveryNeedlePositionWithoutExtraOriginJump() {
        val original = sample()
        val standard = MatrixConverter.convert(original, "PES", "padrao").getOrThrow()
        val centered = MatrixConverter.convert(
            original, "PES", "central_qa", PesExportProfile.BROTHER_CENTERED_QA
        ).getOrThrow()

        val legacy = decodePec(standard.bytes)
        val corrected = decodePec(centered.bytes)
        assertNotEquals(standard.bytes.toList(), centered.bytes.toList())
        assertEquals(legacy.width, corrected.width)
        assertEquals(legacy.height, corrected.height)
        assertEquals("O perfil nao pode perder pontadas", legacy.stitches.size, corrected.stitches.size)
        val minX = corrected.stitches.minOf { it.x }
        val maxX = corrected.stitches.maxOf { it.x }
        val minY = corrected.stitches.minOf { it.y }
        val maxY = corrected.stitches.maxOf { it.y }
        assertTrue("Toda a geometria deve estar centrada em X", abs(minX + maxX) <= 4)
        assertTrue("Toda a geometria deve estar centrada em Y", abs(minY + maxY) <= 4)
        assertTrue(abs(maxX - minX - original.bounds.widthMm * 10f) < 6f)
        assertTrue(abs(maxY - minY - original.bounds.heightMm * 10f) < 6f)

        val dx = legacy.stitches.first().x - corrected.stitches.first().x
        val dy = legacy.stitches.first().y - corrected.stitches.first().y
        assertTrue("Cada ponto precisa preservar a ordem e o desenho",
            legacy.stitches.zip(corrected.stitches).all { (a, b) ->
                a.x - b.x == dx && a.y - b.y == dy
            })

        for (file in listOf(standard, centered)) {
            val result = EmbroideryIoParser.parse(file.fileName, file.bytes)
            assertTrue("PES reaberto: $result", result is EmbroideryLoadResult.Success)
            val actual = (result as EmbroideryLoadResult.Success).design
            assertTrue(abs(actual.bounds.widthMm - original.bounds.widthMm) < 0.6f)
            assertTrue(abs(actual.bounds.heightMm - original.bounds.heightMm) < 0.6f)
            assertTrue(actual.stitchCount >= original.stitchCount * 0.8f)
            assertTrue(actual.endFound)
        }
    }
}
