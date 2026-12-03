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

    private fun pecOrigins(bytes: ByteArray): Pair<Int, Int> {
        assertEquals("#PES0001", bytes.copyOfRange(0, 8).toString(Charsets.US_ASCII))
        val offset = (bytes[8].toInt() and 255) or
            ((bytes[9].toInt() and 255) shl 8) or
            ((bytes[10].toInt() and 255) shl 16) or
            ((bytes[11].toInt() and 255) shl 24)
        val start = offset + 512 + 16
        fun word(index: Int): Int =
            ((bytes[start + index].toInt() and 255) shl 8) or
                (bytes[start + index + 1].toInt() and 255)
        val x = word(0)
        val y = word(2)
        assertEquals(0x9000, x and 0xF000)
        assertEquals(0x9000, y and 0xF000)
        return (x and 0x0FFF) to (y and 0x0FFF)
    }

    @Test
    fun optInProfileCentersOriginWithoutChangingBoundsOrStitchCount() {
        val original = sample()
        val standard = MatrixConverter.convert(original, "PES", "padrao").getOrThrow()
        val centered = MatrixConverter.convert(
            original, "PES", "central_qa", PesExportProfile.BROTHER_CENTERED_QA
        ).getOrThrow()

        assertEquals(0 to 0, pecOrigins(standard.bytes))
        val (x, y) = pecOrigins(centered.bytes)
        assertTrue("Origem centralizada deve codificar metade da largura", x > 100)
        assertTrue("Origem centralizada deve codificar metade da altura", y > 100)
        assertTrue(abs(x - original.bounds.widthMm * 5f) < 4f)
        assertTrue(abs(y - original.bounds.heightMm * 5f) < 4f)
        assertNotEquals(standard.bytes.toList(), centered.bytes.toList())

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
