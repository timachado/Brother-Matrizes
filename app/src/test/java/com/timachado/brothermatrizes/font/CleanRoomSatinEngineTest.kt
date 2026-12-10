package com.timachado.brothermatrizes.font

import com.timachado.brothermatrizes.core.embroidery.EmbroideryPoint
import com.timachado.brothermatrizes.core.embroidery.SatinUnderlayMode
import com.timachado.brothermatrizes.core.embroidery.StitchCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class CleanRoomSatinEngineTest {
    private fun rectangle(
        left: Float, top: Float, width: Float, height: Float
    ) = listOf(
        CleanRoomSatinEngine.V(left, top),
        CleanRoomSatinEngine.V(left + width, top),
        CleanRoomSatinEngine.V(left + width, top + height),
        CleanRoomSatinEngine.V(left, top + height)
    )

    @Test
    fun horizontalGlyphExpansionKeepsLetterCentersUnlikeWordWidth() {
        fun glyph(left: Float) = listOf(listOf(
            AndroidSkiaOutlineExtractor.Point(left, 0f),
            AndroidSkiaOutlineExtractor.Point(left + 10f, 0f),
            AndroidSkiaOutlineExtractor.Point(left + 10f, 20f),
            AndroidSkiaOutlineExtractor.Point(left, 20f)
        ))
        val original = listOf(glyph(0f), glyph(30f))
        val expanded = CleanRoomSatinEngine.expandGlyphWidths(original, 1.4f)
        fun center(points: List<List<AndroidSkiaOutlineExtractor.Point>>): Float {
            val xs = points.flatMap { it }.map { it.x }
            return (xs.min() + xs.max()) / 2f
        }
        assertEquals(5f, center(expanded[0]), .001f)
        assertEquals(35f, center(expanded[1]), .001f)
        assertEquals(-2f, expanded[0][0][0].x, .001f)
        assertEquals(28f, expanded[1][0][0].x, .001f)
        val wordScale = CleanRoomSatinEngine.scaleGlyphContours(original,
            widthScale = 1.4f, heightScale = 1f)
        assertEquals(7f, center(wordScale[0]), .001f)
        assertEquals(49f, center(wordScale[1]), .001f)
        assertTrue("Os controles precisam produzir resultados diferentes",
            wordScale != expanded)
    }

    @Test
    fun rejectsHorizontalGlyphExpansionOutsideSafeRange() {
        val glyph = listOf(listOf(listOf(
            AndroidSkiaOutlineExtractor.Point(0f, 0f),
            AndroidSkiaOutlineExtractor.Point(10f, 0f)
        )))
        assertTrue(runCatching {
            CleanRoomSatinEngine.expandGlyphWidths(glyph, 1.41f)
        }.isFailure)
        assertTrue(runCatching {
            CleanRoomSatinEngine.expandGlyphWidths(glyph, .69f)
        }.isFailure)
    }

    @Test
    fun satinRailsMustAlternateDirectionInsteadOfSewingLongDiagonals() {
        // Regressão do defeito: duas colunas verticais consecutivas
        // têm 5 mm de altura e 0,4 mm de avanço horizontal.
        // A transição costurada tem de seguir a borda (4 unidades),
        // NÃO atravessar diagonalmente toda a letra (50 unidades).
        val rails = (0..5).map { n ->
            val x = n * 4f
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(x, 0f),
                CleanRoomSatinEngine.V(x, 50f)
            )
        }
        val plan = CleanRoomSatinEngine.PlannedGlyph(
            rails = listOf(rails), sampledEdges = rails.size,
            duplicateRailsDiscarded = 0
        )
        val result = CleanRoomSatinEngine.stitchPlannedGlyphForTest(plan)
        val diagonals = result.zipWithNext().filter { (a, b) ->
            b.command == StitchCommand.STITCH &&
                kotlin.math.abs(a.xUnits - b.xUnits) >= 3 &&
                kotlin.math.abs(a.yUnits - b.yUnits) >= 15
        }
        assertTrue(
            "A fonte cursiva não pode ficar emaranhada com diagonais entre barras Satin.",
            diagonals.isEmpty()
        )
        assertTrue(result.count { it.command == StitchCommand.STITCH } >= 11)
        val direction = result.windowed(2).mapNotNull { pair ->
            val a = pair[0]
            val b = pair[1]
            if (b.command == StitchCommand.STITCH &&
                a.xUnits == b.xUnits &&
                kotlin.math.abs(a.yUnits - b.yUnits) >= 40
            ) (b.yUnits - a.yUnits).coerceIn(-1, 1) else null
        }
        assertTrue("Passadas Satin devem alternar subida e descida.",
            direction.size >= 6 && direction.zipWithNext().all { (a,b) -> a != b })
    }

    @Test
    fun disconnectedSatinBarsMustJumpRatherThanDrawLinkingThread() {
        val isolated = listOf(
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(0f, 0f),
                CleanRoomSatinEngine.V(0f, 36f)
            ),
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(40f, 0f),
                CleanRoomSatinEngine.V(40f, 36f)
            )
        )
        val stitched = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            CleanRoomSatinEngine.PlannedGlyph(
                rails = listOf(isolated), sampledEdges = 2,
                duplicateRailsDiscarded = 0
            )
        )
        assertTrue("Separação grande deve usar JUMP.",
            stitched.any { it.command == StitchCommand.JUMP && it.xUnits == 40 })
        val bridges = stitched.zipWithNext().filter { (a, b) ->
            b.command == StitchCommand.STITCH &&
                kotlin.math.abs(a.xUnits - b.xUnits) >= 30
        }
        assertTrue("Nunca costurar ligação entre partes isoladas da letra.",
            bridges.isEmpty())
    }

    @Test
    fun jitteredVerticalScriptCenterlineKeepsHorizontalRails() {
        // A raster skeleton alternates by one pixel while walking a long
        // vertical M stem. Neighbouring Satin bars must not flip 90 degrees.
        val route = (0..50).map { i ->
            CleanRoomSatinEngine.V(
                if (i % 2 == 0) 10f else 11.7f,
                i * 2.6f
            )
        }
        val normals = route.indices.mapNotNull {
            CleanRoomSatinEngine.satinNormalAlongRoute(route, it)
        }
        assertEquals(route.size, normals.size)
        assertTrue("Satin deve permanecer transversal à haste, sem girar no ruído.",
            normals.all { kotlin.math.abs(it.x) >= 0.92f })
        assertTrue("Normal calculada precisa ser unitária.",
            normals.all {
                kotlin.math.abs(
                    kotlin.math.hypot(it.x, it.y) - 1f
                ) < 0.001f
            })
    }

    @Test
    fun curvedScriptCenterlineRotatesRailsWithoutAbruptFlips() {
        val route = (0..60).map { i ->
            val radians = Math.PI * i / 120.0
            CleanRoomSatinEngine.V(
                (100 * kotlin.math.cos(radians)).toFloat(),
                (100 * kotlin.math.sin(radians)).toFloat()
            )
        }
        val normals = route.indices.map {
            requireNotNull(CleanRoomSatinEngine.satinNormalAlongRoute(route, it))
        }
        assertTrue("Arco precisa girar orientação das carreiras.",
            kotlin.math.abs(normals.first().x - normals.last().x) > .55f)
        val smallestAlignment = normals.zipWithNext().minOf { (a,b) ->
            a.x * b.x + a.y * b.y
        }
        assertTrue("Curva não pode criar giros bruscos entre barras consecutivas.",
            smallestAlignment > .90f)
    }

    @Test
    fun bertildaMIsolatedOverwideSatinBarIsReducedWithoutMovingItsCentre() {
        fun rail(x: Float, width: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, -width * .5f),
            CleanRoomSatinEngine.V(x, width * .5f)
        )
        val original = (0..14).map { i ->
            rail(i * 4f, if (i == 7) 59f else 13f)
        }
        val refined = CleanRoomSatinEngine.smoothIsolatedSatinWidthSpikes(original)
            .filterNotNull()
        assertEquals(original.size, refined.size)
        assertEquals(original[7].middle, refined[7].middle)
        val wide = kotlin.math.abs(refined[7].a.y - refined[7].b.y)
        assertTrue("Não deixar bloco Satin isolado de 5,9 mm.", wide <= 25f)
        assertTrue("Demais pontos precisam ficar intactos.",
            original.indices.filter { it != 7 }.all { i -> original[i] == refined[i] })
    }

    @Test
    fun realLongThickCalligraphicDownstrokeKeepsOriginalWidth() {
        fun rail(x: Float, width: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, 0f),
            CleanRoomSatinEngine.V(x, width)
        )
        val original = (0..17).map { rail(it * 4f, 35f) }
        assertEquals(
            original,
            CleanRoomSatinEngine.smoothIsolatedSatinWidthSpikes(original)
        )
    }

    @Test
    fun gapAndCounterNeverFilledBySatinSpikeRepair() {
        fun rail(x: Float, width: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, 0f),
            CleanRoomSatinEngine.V(x, width)
        )
        val rows: List<CleanRoomSatinEngine.Rail?> =
            List(8) { rail(it * 4f, 13f) } +
                listOf(null) +
                List(8) { rail((it + 9) * 4f, 13f) }
        val result = CleanRoomSatinEngine.smoothIsolatedSatinWidthSpikes(rows)
        assertNull(result[8])
        assertEquals(rows, result)
    }

    @Test
    fun cursiveJunctionLimitsLongCrossBranchSatinSpikes() {
        val extents = CleanRoomSatinEngine.constrainCrossStrokeExtents(
            negativeExtent = 3f,
            positiveExtent = 28f
        )
        assertEquals(3f, extents.first, .001f)
        assertEquals(7.5f, extents.second, .001f)
        // Normal strokes keep their exact TTF/OTF rail geometry.
        val normal = CleanRoomSatinEngine.constrainCrossStrokeExtents(9f, 12f)
        assertEquals(9f, normal.first, .001f)
        assertEquals(12f, normal.second, .001f)
    }

    @Test
    fun exactVectorSatinAtWideJunctionNeverExceedsSixMillimeters() {
        val largeFilledRectangle = rectangle(0f, 0f, 100f, 100f)
        val rail = requireNotNull(CleanRoomSatinEngine.exactVectorRail(
            listOf(largeFilledRectangle),
            center = CleanRoomSatinEngine.V(50f, 50f),
            normal = CleanRoomSatinEngine.V(1f, 0f),
            pullUnits = 2f
        ))
        val width = kotlin.math.hypot(
            rail.a.x - rail.b.x, rail.a.y - rail.b.y
        )
        assertTrue("A barra Satin excedeu o limite físico de 6mm.", width <= 60.01f)
    }

    @Test
    fun tallScriptStemGetsTransverseRailsInsteadOfVerticalStitchBands() {
        // Regressão da fonte Bertilda: as hastes longas do M são verticais,
        // logo as barras Satin precisam atravessá-las horizontalmente.
        val stem = rectangle(0f, 0f, 16f, 140f)
        val rails = CleanRoomSatinEngine.planContours(
            listOf(stem), densityMm = .45f, pullMm = .12f
        ).rails.flatten()
        assertTrue("Haste vertical precisa de várias carreiras.", rails.size >= 20)
        val transverse = rails.count { rail ->
            kotlin.math.abs(rail.a.x - rail.b.x) >
                2f * kotlin.math.abs(rail.a.y - rail.b.y)
        }
        assertTrue("Satin deve atravessar a haste e não percorrê-la no sentido longo.",
            transverse >= rails.size * 0.7f)
        assertTrue("Nenhuma barra pode exceder 6 mm.",
            rails.all { kotlin.math.hypot(
                it.a.x - it.b.x, it.a.y - it.b.y
            ) <= 60.5f })
    }

    @Test
    fun curvedScriptStrokeMustRotateSatinRailsWithLocalDirection() {
        // Arco manuscrito como os de M/a/r: o eixo do traço gira,
        // portanto uma sequência de barras Satin exclusivamente verticais
        // deixa as partes íngremes com preenchimento deformado.
        val outer = (0..60).map { i ->
            val t = Math.PI * i / 60.0
            CleanRoomSatinEngine.V(
                (75 + 55 * kotlin.math.cos(t)).toFloat(),
                (55 + 55 * kotlin.math.sin(t)).toFloat()
            )
        }
        val inner = (60 downTo 0).map { i ->
            val t = Math.PI * i / 60.0
            CleanRoomSatinEngine.V(
                (75 + 39 * kotlin.math.cos(t)).toFloat(),
                (55 + 39 * kotlin.math.sin(t)).toFloat()
            )
        }
        val rails = CleanRoomSatinEngine.planContours(
            listOf(outer + inner), densityMm = .45f, pullMm = .10f
        ).rails.flatten()
        assertTrue("O arco precisa de carreiras contínuas.", rails.size > 15)
        val horizontal = rails.count {
            kotlin.math.abs(it.a.x - it.b.x) >
                1.5f * kotlin.math.abs(it.a.y - it.b.y)
        }
        val vertical = rails.count {
            kotlin.math.abs(it.a.y - it.b.y) >
                1.5f * kotlin.math.abs(it.a.x - it.b.x)
        }
        assertTrue("Curva exige barras com orientações distintas.",
            horizontal >= 4 && vertical >= 4)
    }

    @Test
    fun enlargedCursiveGlyphReplansSatinAtOriginalDensity() {
        // Regressão: expandir 2x o nome NÃO deve expandir 2x a distância
        // entre as colunas Satin. Primeiro dimensionamos o contorno TTF.
        fun point(x: Float, y: Float) = AndroidSkiaOutlineExtractor.Point(x, y)
        val glyph = listOf(listOf(listOf(
            point(0f, 0f), point(24f, 0f),
            point(24f, 90f), point(0f, 90f)
        )))
        val enlarged = CleanRoomSatinEngine.scaleGlyphContours(
            glyph, widthScale = 2f, heightScale = 1.5f
        )
        assertEquals(48f, enlarged[0][0][1].x, .01f)
        assertEquals(135f, enlarged[0][0][2].y, .01f)

        fun plan(g: List<List<List<AndroidSkiaOutlineExtractor.Point>>>) =
            CleanRoomSatinEngine.planContextualFill(
                g[0].map { ring -> ring.map {
                    CleanRoomSatinEngine.V(it.x, it.y)
                } }, densityMm = .45f
            )
        val standard = plan(glyph).rails.flatten()
        val expanded = plan(enlarged).rails.flatten()
        assertTrue("O bordado deve ter mais carreiras após expansão.",
            expanded.size > standard.size * 1.65f)
        val columns = expanded.map { it.middle.x }.distinct().sorted()
        assertTrue("A largura foi preservada.", columns.last() > 38f)
        assertTrue("Nenhuma falha grande entre as carreiras Satin.",
            columns.zipWithNext().all { (a, b) -> b - a <= 8f })
        assertTrue("Comprimento de ponto deve respeitar limite físico.",
            expanded.all { kotlin.math.abs(it.a.y - it.b.y) <= 60.5f })
    }

    @Test
    fun overlappingLongCursiveBandsMustNotReturnHalfwayAcrossName() {
        // Regressão do vídeo: duas faixas longas cobrem a mesma região X.
        // A ordem antiga costurava toda a primeira e voltava para o começo
        // da segunda, causando retorno de mais de 12mm.
        fun lane(top: Float) = (0..48).map { index ->
            val x = index * 4f
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(x, top),
                CleanRoomSatinEngine.V(x, top + 20f)
            )
        }
        val first = lane(0f)
        val second = lane(70f)
        val ordered = CleanRoomSatinEngine.orderContextualTracks(
            listOf(first, second), maxBacktrackUnits = 80f
        )
        assertEquals(first.size + second.size, ordered.sumOf { it.size })
        assertEquals((first + second).toSet(),
            ordered.flatten().toSet())
        val maxBacktrack = ordered.zipWithNext().maxOf { (a,b) ->
            a.last().middle.x - b.first().middle.x
        }
        assertTrue("A agulha não pode regressar por metade do nome.",
            maxBacktrack <= 80.1f)
        val simulated = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            CleanRoomSatinEngine.PlannedGlyph(
                ordered, ordered.sumOf { it.size }, 0
            )
        )
        assertTrue("As regiões desconectadas devem usar JUMP.",
            simulated.count { it.command == StitchCommand.JUMP } >= 2)
        val accidentalCrossings = simulated.zipWithNext().filter { (a,b) ->
            b.command == StitchCommand.STITCH &&
                kotlin.math.abs(a.yUnits - b.yUnits) > 35
        }
        assertTrue("Nunca costurar diagonais cruzando outras letras.",
            accidentalCrossings.isEmpty())
    }

    @Test
    fun singleCursiveBandKeepsAlreadyApprovedTravelAndCoverage() {
        val rails = (0..22).map { i ->
            val x = i * 4f
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(x, 0f),
                CleanRoomSatinEngine.V(x, 18f)
            )
        }
        assertEquals(
            listOf(rails),
            CleanRoomSatinEngine.orderContextualTracks(listOf(rails))
        )
    }

    @Test
    fun bertildaVectorSatinEndsOnExactSlopingOutline() {
        // Linear ramp is an analytic proxy for a curved cursive segment.
        // Quantizing to the raster grid used to yield stepped/flat tips.
        val outline = listOf(
            CleanRoomSatinEngine.V(0f, 0f),
            CleanRoomSatinEngine.V(100f, 20f),
            CleanRoomSatinEngine.V(100f, 60f),
            CleanRoomSatinEngine.V(0f, 40f)
        )
        for (x in 10..90 step 10) {
            val xf = x.toFloat()
            val middle = CleanRoomSatinEngine.V(xf, 20f + xf * .2f)
            val rail = requireNotNull(
                CleanRoomSatinEngine.exactVectorRail(
                    listOf(outline), middle,
                    CleanRoomSatinEngine.V(0f, 1f), 0f
                )
            )
            assertEquals(xf * .2f, rail.a.y, .025f)
            assertEquals(40f + xf * .2f, rail.b.y, .025f)
            assertEquals(0f, rail.a.x - xf, .025f)
            assertEquals(40f, rail.b.y - rail.a.y, .025f)
        }
    }

    @Test
    fun rasterFallbackCannotBridgeInnerCounterOfLetterA() {
        val outer = rectangle(0f, 0f, 100f, 100f)
        val counter = rectangle(30f, 30f, 40f, 40f).reversed()
        val geometry = listOf(outer, counter)
        val a = CleanRoomSatinEngine.V(15f, 50f)
        val b = CleanRoomSatinEngine.V(85f, 50f)
        assertFalse("O raster não pode fechar o vazado do 'a'.",
            CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                geometry, a, b
            ))
        assertFalse("Ponto dentro do vazado não faz parte da fonte.",
            CleanRoomSatinEngine.insideOriginalVector(
                geometry, CleanRoomSatinEngine.V(50f, 50f)
            ))
        assertTrue("A parte esquerda deve continuar bordável.",
            CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                geometry, CleanRoomSatinEngine.V(8f, 50f),
                CleanRoomSatinEngine.V(24f, 50f)
            ))
    }

    @Test
    fun rasterFallbackNeverJoinsDetachedStrokeFragments() {
        val left = rectangle(0f, 0f, 10f, 55f)
        val right = rectangle(18f, 0f, 10f, 55f)
        assertFalse("Não bordar através de um espaço vazio.",
            CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                listOf(left, right),
                CleanRoomSatinEngine.V(3f, 28f),
                CleanRoomSatinEngine.V(25f, 28f)
            ))
        assertTrue("Uma haste estreita válida deve permanecer.",
            CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                listOf(left, right),
                CleanRoomSatinEngine.V(2f, 28f),
                CleanRoomSatinEngine.V(8f, 28f)
            ))
    }

    @Test
    fun rasterFallbackDoesNotBridgeHairlineSizedGapBetweenSamplePositions() {
        // The five fractional samples all land in filled areas; only exact
        // outline intersections detect this 0.05 mm break between strokes.
        val left = rectangle(0f, 0f, 28f, 20f)
        val right = rectangle(28.5f, 0f, 31.5f, 20f)
        assertFalse("Um espaço vetorial estreito não pode virar ponto Satin.",
            CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                listOf(left, right),
                CleanRoomSatinEngine.V(0.5f, 10f),
                CleanRoomSatinEngine.V(59.5f, 10f)
            ))
    }

    @Test
    fun rasterFallbackNeverProducesSatinLongerThanSixMillimeters() {
        assertFalse(CleanRoomSatinEngine.rasterRailStaysInsideOutline(
            listOf(rectangle(0f, 0f, 100f, 100f)),
            CleanRoomSatinEngine.V(10f, 40f),
            CleanRoomSatinEngine.V(80f, 40f)
        ))
    }

    @Test
    fun bertildaVectorRailDoesNotFillCounterOrDetachedSpace() {
        val outer = rectangle(0f, 0f, 100f, 100f)
        val inner = rectangle(25f, 25f, 50f, 50f).reversed()
        val centreInHole = CleanRoomSatinEngine.exactVectorRail(
            listOf(outer, inner),
            CleanRoomSatinEngine.V(50f, 50f),
            CleanRoomSatinEngine.V(1f, 0f), 0f
        )
        assertNull("Nunca fechar o vazado do a/o com Satin.", centreInHole)
        val withinStroke = CleanRoomSatinEngine.exactVectorRail(
            listOf(outer, inner),
            CleanRoomSatinEngine.V(12f, 50f),
            CleanRoomSatinEngine.V(1f, 0f), 0f
        )
        assertNotNull(withinStroke)
        assertTrue(withinStroke!!.a.x >= -.01f &&
            withinStroke.b.x <= 25.01f)
    }

    @Test
    fun vectorOutlineKeepsCurvedEdgesInsteadOfPixelStaircase() {
        // Slanted stem: its upper border has continuously varying Y.
        // Nearest-neighbour raster coordinates used to make stair steps.
        val trapezoid = listOf(
            CleanRoomSatinEngine.V(0f, 0f),
            CleanRoomSatinEngine.V(100f, 40f),
            CleanRoomSatinEngine.V(100f, 100f),
            CleanRoomSatinEngine.V(0f, 100f)
        )
        val result = CleanRoomSatinEngine.planContextualFill(
            listOf(trapezoid), densityMm = .4f
        )
        val rails = result.rails.flatten()
        assertTrue("Precisamos de várias colunas para testar curva.",
            rails.size >= 15)
        val byX = rails.groupBy { it.middle.x }
        val upperEdges = byX.mapNotNull { (x, fragments) ->
            if (x <= 10f || x >= 90f) null
            else x to fragments.minOf { minOf(it.a.y, it.b.y) }
        }
        assertTrue(upperEdges.size >= 12)
        assertTrue("Limites Satin precisam seguir o vetor sem degraus de 1 pixel.",
            upperEdges.all { (x, y) -> kotlin.math.abs(y - .4f * x) <= .22f })
        assertTrue("As faixas Satin devem ter no máximo 6 mm.",
            rails.all { kotlin.math.abs(it.a.y - it.b.y) <= 60.1f })
    }

    @Test
    fun vectorScanlinePreservesCounterInLetter() {
        val outer = rectangle(0f, 0f, 100f, 100f)
        val inner = rectangle(20f, 20f, 60f, 60f).reversed()
        val bands = CleanRoomSatinEngine.vectorSpansAtX(
            listOf(outer, inner), 50f
        )
        assertEquals(2, bands.size)
        assertEquals(0f, bands[0].first, .001f)
        assertEquals(20f, bands[0].second, .001f)
        assertEquals(80f, bands[1].first, .001f)
        assertEquals(100f, bands[1].second, .001f)
    }

    @Test
    fun contextualCursiveFillMaintainsWordFootprintWithoutOverlappingRows() {
        val contours = listOf(
            rectangle(0f, 0f, 24f, 85f),
            rectangle(34f, 0f, 24f, 85f),
            rectangle(68f, 0f, 24f, 85f)
        )
        val fill = CleanRoomSatinEngine.planContextualFill(
            contours, densityMm = 0.4f
        )
        val all = fill.rails.flatten()
        assertTrue("Três letras devem manter seus contornos.",
            all.any { it.middle.x < 25f } &&
                all.any { it.middle.x in 35f..60f } &&
                all.any { it.middle.x > 68f })
        assertTrue("Uma faixa de letra não deve gerar Satin exagerado.",
            all.all { it.a.x <= it.b.x &&
                it.b.x - it.a.x <= 35.1f })
        val stitches = CleanRoomSatinEngine.stitchPlannedGlyphForTest(fill)
        assertTrue(stitches.count { it.command == StitchCommand.STITCH } > 20)
        assertTrue("Nenhuma passagem costurada entre letras distintas.",
            stitches.count { it.command == StitchCommand.JUMP } > 2)
    }

    @Test
    fun contextualCursiveFillDoesNotStitchThroughLetterCounter() {
        val outer = rectangle(0f, 0f, 100f, 100f)
        val hole = rectangle(30f, 30f, 40f, 40f).reversed()
        val fill = CleanRoomSatinEngine.planContextualFill(
            listOf(outer, hole), densityMm = 0.4f
        )
        // Faixas Satin VERTICAIS: considerar interseção com o intervalo
        // do furo em Y, e não o ponto médio de cada barra.
        val aroundHole = fill.rails.flatten().filter {
            minOf(it.a.y, it.b.y) <= 62f &&
                maxOf(it.a.y, it.b.y) >= 38f
        }
        assertTrue("Faixas ao lado esquerdo do vazado.", aroundHole.any {
            it.middle.x < 30f
        })
        assertTrue("Faixas ao lado direito do vazado.", aroundHole.any {
            it.middle.x > 70f
        })
        assertTrue("O contraformato interno deve permanecer vazio.",
            aroundHole.none { it.middle.x in 35f..65f })
    }

    @Test
    fun firstLegOfMUsesOneTransverseSatinCoverageWithoutReturningToSameRail() {
        val plan = CleanRoomSatinEngine.planContours(
            listOf(rectangle(0f, 0f, 24f, 132f)), densityMm = 0.4f
        )
        val rails = plan.rails.flatten()
        assertTrue("A perna deve ter linhas Satin reais.", rails.size >= 15)
        val centers = rails.map { r ->
            r.middle.y.toInt() to r.middle.x.toInt()
        }
        assertEquals(
            "O eixo central da perna nao pode ser atravessado novamente.",
            centers.size,
            centers.distinct().size
        )
        val physical = CleanRoomSatinEngine.stitchPlannedGlyphForTest(plan)
        assertTrue("A perna deve ter cobertura, nao apenas deslocamentos.",
            physical.count { it.command == StitchCommand.STITCH } > 25)
        assertEquals("Sem underlay, nao se pode costurar um segundo passe.",
            0, physical.count { it.command == StitchCommand.TRIM })
    }

    @Test
    fun separateLegsRemainCoveredWithoutReusingTheFirstStroke() {
        val glyph = CleanRoomSatinEngine.planContours(
            listOf(
                rectangle(0f, 0f, 24f, 132f),
                rectangle(64f, 0f, 24f, 132f)
            ), densityMm = 0.4f
        )
        val all = glyph.rails.flatten()
        assertTrue("A primeira perna existe.", all.any { it.middle.x < 30f })
        assertTrue("A segunda perna existe.", all.any { it.middle.x > 60f })
        val stream = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph)
        assertTrue(
            "A proxima perna deve ser alcancada sem bordar linha solta de viagem.",
            stream.count { it.command == StitchCommand.JUMP } >= 2
        )
    }

    @Test
    fun overlappingTrueTypeOutlinesDoNotEraseCursiveStrokes() {
        // Contornos com mesma orientação se sobrepõem em letras ornamentais.
        // Pela regra non-zero winding, a área comum permanece preenchida.
        // Pelo antigo even-odd, dois contornos iguais se anulavam inteiros.
        val stem = rectangle(0f, 0f, 24f, 132f)
        val plan = CleanRoomSatinEngine.planContours(
            listOf(stem, stem), densityMm = 0.4f
        )
        assertTrue(
            "Hastes com sobreposição de contornos não podem desaparecer.",
            plan.rails.flatten().size >= 15
        )
        val stitched = CleanRoomSatinEngine.stitchPlannedGlyphForTest(plan)
        assertTrue(
            "A geometria sobreposta deve produzir cobertura Satin.",
            stitched.any { it.command == StitchCommand.STITCH }
        )
    }

    @Test
    fun isolatedDotOfLetterIIsNotOmitted() {
        val glyph = CleanRoomSatinEngine.planContours(
            listOf(
                rectangle(0f, 0f, 20f, 75f),
                rectangle(5f, -33f, 10f, 10f)
            ), densityMm = 0.4f
        )
        val rails = glyph.rails.flatten()
        assertTrue("Haste do i mantida.", rails.any { it.middle.y > 0f })
        assertTrue("Pingo isolado do i precisa ser preenchido.",
            rails.any { it.middle.y < -22f })
    }

    @Test
    fun smallDetachedDotKeepsMultipleSatinRowsInsteadOfOneDash() {
        // Em alturas pequenas, a esqueletização pode reduzir um pingo a
        // um pixel; a forma original precisa de várias barras transversais.
        val plan = CleanRoomSatinEngine.planContours(
            listOf(
                rectangle(0f, 0f, 18f, 92f),
                rectangle(5f, -26f, 9f, 10f)
            ),
            densityMm = 0.4f
        )
        val dot = plan.rails.flatten().filter { it.middle.y < -15f }
        assertTrue("O pingo precisa de ao menos 3 barras Satin.", dot.size >= 3)
        assertTrue("As barras precisam preencher alturas distintas.",
            dot.map { it.middle.y.roundToInt() }.distinct().size >= 3)
        val stitches = CleanRoomSatinEngine.stitchPlannedGlyphForTest(plan)
        assertTrue("Pingo deve aparecer na sequência física de pontadas.",
            stitches.count { it.command == StitchCommand.STITCH && it.yUnits < -15 } >= 5)
    }

    @Test
    fun branchesContinueForwardBeforeVisitingOtherPartsOfTheLetter() {
        val ordered = CleanRoomSatinEngine.orderSkeletonRoutes(
            listOf(
                listOf(CleanRoomSatinEngine.V(0f, 0f), CleanRoomSatinEngine.V(30f, 0f)),
                listOf(CleanRoomSatinEngine.V(30f, 0f), CleanRoomSatinEngine.V(60f, 0f)),
                listOf(CleanRoomSatinEngine.V(60f, 0f), CleanRoomSatinEngine.V(90f, 0f)),
                listOf(CleanRoomSatinEngine.V(30f, 0f), CleanRoomSatinEngine.V(30f, -30f))
            ),
            gridStep = 1.2f
        )
        assertEquals(4, ordered.size)
        assertEquals(0f, ordered.first().first().x)
        // Continue no mesmo segmento do traço (x=30 -> x=60), em vez
        // de subir pelo ramo lateral logo após alcançar o entroncamento.
        assertEquals(60f, ordered[1].last().x)
        assertEquals(90f, ordered[2].last().x)
    }

    @Test
    fun disconnectedBranchesUseJumpWithoutSewingLooseConnectors() {
        val railA = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, 0f), CleanRoomSatinEngine.V(6f, 0f)
        )
        val railB = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(17f, 0f), CleanRoomSatinEngine.V(23f, 0f)
        )
        val design = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            CleanRoomSatinEngine.PlannedGlyph(
                rails = listOf(listOf(railA), listOf(railB)),
                sampledEdges = 2,
                duplicateRailsDiscarded = 0
            )
        )
        assertTrue("O motor deve saltar até o segundo ramo sem costurar ligação.",
            design.any { it.command == StitchCommand.JUMP && it.xUnits == 17 })
    }

    @Test
    fun subpixelImportedFontCentreSnapsOnlyToItsActualVectorStroke() {
        val slender = listOf(rectangle(3.15f, 0f, .85f, 82f))
        val snapped = CleanRoomSatinEngine.snapRasterCenterToVector(
            slender, CleanRoomSatinEngine.V(4.19f, 25f),
            CleanRoomSatinEngine.V(1f, 0f), rasterStep = 1.04f
        )
        assertNotNull("Recuperar uma haste TTF estreita, sem inventar glifos.", snapped)
        assertTrue(CleanRoomSatinEngine.insideOriginalVector(slender, snapped!!))
        // A máscara pode escolher exatamente a borda x=3.15: o centro
        // ainda precisa ser movido para o INTERIOR antes das interseções.
        val onBoundary = CleanRoomSatinEngine.snapRasterCenterToVector(
            slender, CleanRoomSatinEngine.V(3.15f, 25f),
            CleanRoomSatinEngine.V(1f, 0f), rasterStep = 1.04f
        )
        assertNotNull("O pixel na borda não pode eliminar a haste.", onBoundary)
        assertTrue(onBoundary!!.x > 3.15f && onBoundary.x < 4f)

        val separated = listOf(
            rectangle(0f, 0f, 10f, 50f),
            rectangle(13f, 0f, 10f, 50f)
        )
        val forbidden = CleanRoomSatinEngine.snapRasterCenterToVector(
            separated, CleanRoomSatinEngine.V(11.5f, 25f),
            CleanRoomSatinEngine.V(1f, 0f), rasterStep = 1f
        )
        assertNull("Uma lacuna real entre letras nunca pode virar haste.", forbidden)
    }

    @Test
    fun subpixelThinStemPreservesSatinCoverageAtSmallHoopSize() {
        // A letra cursiva reduzida pode ter regiões abaixo de 0,2 mm.
        // O contorno é real, mas não intercepta todos os centros do raster.
        val planned = CleanRoomSatinEngine.planContours(
            listOf(rectangle(3.15f, 0f, 0.85f, 82f)),
            densityMm = 0.4f,
            pullMm = 0.2f
        )
        val rails = planned.rails.flatten()
        assertTrue("Não descartar haste fina da TTF/OTF.", rails.size >= 10)
        assertTrue("A haste fina precisa atingir a região inferior.",
            rails.any { it.middle.y > 65f })
        assertTrue("A haste fina precisa atingir a região superior.",
            rails.any { it.middle.y < 16f })
    }

    @Test
    fun diagonalHairlineRetainsBothEndsWithoutGaps() {
        // Faixa diagonal mais fina que um pixel de raster, semelhante aos
        // arremates de M, a e r em fontes ornamentais reduzidas.
        val diagonal = listOf(
            CleanRoomSatinEngine.V(0f, 0f),
            CleanRoomSatinEngine.V(1.2f, 0f),
            CleanRoomSatinEngine.V(61.2f, 60f),
            CleanRoomSatinEngine.V(60f, 60f)
        )
        val planned = CleanRoomSatinEngine.planContours(
            listOf(diagonal), densityMm = 0.4f, pullMm = 0.2f
        )
        val rails = planned.rails.flatten()
        assertTrue("A faixa diagonal fina deve produzir pontadas Satin.",
            rails.size >= 8)
        assertTrue("Preservar o início da diagonal.",
            rails.any { it.middle.y < 12f })
        assertTrue("Preservar o fim da diagonal.",
            rails.any { it.middle.y > 48f })
    }

    @Test
    fun smallFontFidelityDoesNotReorderApprovedStrokeTraversal() {
        val planned = CleanRoomSatinEngine.planContours(
            listOf(rectangle(0f, 0f, 20f, 100f)),
            densityMm = 0.4f
        )
        val stitched = CleanRoomSatinEngine.stitchPlannedGlyphForTest(planned)
        assertTrue("O preenchimento Satin continua presente.",
            stitched.count { it.command == StitchCommand.STITCH } >= 15)
        assertEquals("A preservação da fonte não altera o tipo de comandos.",
            0, stitched.count { it.command == StitchCommand.TRIM })
    }

    @Test
    fun tinyRealTTFGapBetweenCurvesIsNotClosedByRasterBasedRepair() {
        // Um intervalo de 0,05 mm entre duas hastes cursivas é menor que
        // alguns pixels do raster. Amostras isoladas podem mascará-lo.
        // A continuidade exata do contorno deve vetar a barra interpolada.
        val geometry = listOf(
            rectangle(0f, 0f, 20f, 30f),
            rectangle(20.5f, 0f, 20f, 30f)
        )
        fun rail(x: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, 8f),
            CleanRoomSatinEngine.V(x, 20f)
        )
        val original = listOf(rail(12f), rail(16f), null, rail(24f), rail(28f))
        val route = (0..4).map { i ->
            CleanRoomSatinEngine.V(12f + i * 4f, 14f)
        }
        val repaired = CleanRoomSatinEngine.repairShortRailGaps(
            original, route, gridStep = 1.1f,
            uninterruptedVector = { a, b ->
                CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                    geometry, a, b
                )
            }
        ) { true /* raster equivocadamente declara todos como preenchidos */ }
        assertNull("Não juntar letras através de uma abertura vetorial real.",
            repaired[2])
        assertEquals("Os trechos preservados não podem ser alterados.",
            original[1], repaired[1])
        assertEquals(original[3], repaired[3])
    }

    @Test
    fun missingCursiveRailMustNotFillCounterEvenWhenCentrelineIsInsideLetter() {
        // An inner counter above the medial route: centreline-only tests
        // would reconstruct a large Satin bar across the real font hole.
        val outer = rectangle(0f, 0f, 80f, 60f)
        val hollow = listOf(outer, rectangle(28f, 25f, 24f, 10f).asReversed())
        val solid = listOf(outer)
        fun rail(x: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, 0f),
            CleanRoomSatinEngine.V(x, 40f)
        )
        val rows = listOf(rail(16f), rail(28f), null, rail(52f), rail(64f))
        val route = listOf(16f, 28f, 40f, 52f, 64f)
            .map { CleanRoomSatinEngine.V(it, 20f) }
        assertTrue(CleanRoomSatinEngine.insideOriginalVector(
            hollow, CleanRoomSatinEngine.V(40f, 20f)))
        assertFalse(CleanRoomSatinEngine.insideOriginalVector(
            hollow, CleanRoomSatinEngine.V(40f, 30f)))
        fun repair(outline: List<List<CleanRoomSatinEngine.V>>) =
            CleanRoomSatinEngine.repairShortRailGaps(
                rows, route, gridStep = 2f,
                uninterruptedVector = { from, to ->
                    CleanRoomSatinEngine.rasterRailStaysInsideOutline(outline, from, to)
                },
                reconstructedRailSafe = { bar ->
                    fun inset(t: Float) = CleanRoomSatinEngine.V(
                        bar.a.x + (bar.b.x - bar.a.x) * t,
                        bar.a.y + (bar.b.y - bar.a.y) * t
                    )
                    CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                        outline, inset(.30f), inset(.70f))
                }
            ) { point ->
                CleanRoomSatinEngine.insideOriginalVector(outline, point)
            }
        val rejected = repair(hollow)
        assertNull("Não tapar vazado de letras cursivas.", rejected[2])
        assertEquals(rows[1], rejected[1])
        assertEquals(rows[3], rejected[3])
        val preserved = repair(solid)
        assertNotNull("A mesma faixa válida deve continuar sendo reparada.",
            preserved[2])
        assertEquals(40f, preserved[2]!!.middle.x, 0.01f)
    }

    @Test
    fun legitimateShortGapInsideOneContinuousVectorStrokeIsRestored() {
        val geometry = listOf(rectangle(0f, 0f, 40f, 30f))
        fun rail(x: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, 8f),
            CleanRoomSatinEngine.V(x, 20f)
        )
        val original = listOf(rail(12f), rail(16f), null, rail(24f), rail(28f))
        val route = (0..4).map { i ->
            CleanRoomSatinEngine.V(12f + i * 4f, 14f)
        }
        val repaired = CleanRoomSatinEngine.repairShortRailGaps(
            original, route, gridStep = 1.1f,
            uninterruptedVector = { a, b ->
                CleanRoomSatinEngine.rasterRailStaysInsideOutline(
                    geometry, a, b
                )
            }
        ) { v -> CleanRoomSatinEngine.insideOriginalVector(geometry, v) }
        assertNotNull("Falhas de uma barra dentro da mesma haste devem ser reparadas.",
            repaired[2])
        assertEquals(20f, repaired[2]!!.middle.x, .01f)
        assertEquals(original[1], repaired[1])
        assertEquals(original[3], repaired[3])
    }

    @Test
    fun tinyMissingSatinRailIsRestoredOnlyInsideOriginalFontGeometry() {
        fun rail(y: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, y),
            CleanRoomSatinEngine.V(12f, y)
        )
        val route = (0..4).map { CleanRoomSatinEngine.V(6f, it * 4f) }
        val source = listOf(rail(0f), rail(4f), null, rail(12f), rail(16f))
        val result = CleanRoomSatinEngine.repairShortRailGaps(
            source, route, gridStep = 1.1f
        ) { true }
        assertTrue("O pulo de uma coluna deve ser preenchido.", result[2] != null)
        assertEquals(8f, result[2]!!.middle.y, 0.01f)
        assertEquals("Colunas existentes não devem mudar.", source[1], result[1])
        assertEquals("Colunas existentes não devem mudar.", source[3], result[3])
    }

    @Test
    fun realFontCounterOrDisconnectedStrokeMustStayOpen() {
        fun rail(y: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, y),
            CleanRoomSatinEngine.V(12f, y)
        )
        val route = (0..4).map { CleanRoomSatinEngine.V(6f, it * 4f) }
        val source = listOf(rail(0f), rail(4f), null, rail(12f), rail(16f))
        val result = CleanRoomSatinEngine.repairShortRailGaps(
            source, route, gridStep = 1.1f
        ) { p -> p.y != 8f }
        assertEquals("Espaço real no contorno não deve virar ponto Satin.",
            null, result[2])
    }

    @Test
    fun largerMissingSectionIsNotConnectedArtificially() {
        fun rail(y: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, y),
            CleanRoomSatinEngine.V(12f, y)
        )
        val route = (0..6).map { CleanRoomSatinEngine.V(6f, it * 4f) }
        val source = listOf(rail(0f), rail(4f), null, null, null, rail(20f), rail(24f))
        val result = CleanRoomSatinEngine.repairShortRailGaps(
            source, route, gridStep = 1.1f
        ) { true }
        assertEquals("Regiões maiores permanecem separadas.", 3,
            result.count { it == null })
    }

    @Test
    fun underlayAddsOneRunNotMultipleFullWidthLayers() {
        val glyph = CleanRoomSatinEngine.planContours(
            listOf(rectangle(0f, 0f, 20f, 160f)), densityMm = 0.4f
        )
        val without = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            glyph, SatinUnderlayMode.NONE
        )
        val with = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            glyph, SatinUnderlayMode.CENTER
        )
        val plainStitches = without.count { it.command == StitchCommand.STITCH }
        val underlayStitches = with.count { it.command == StitchCommand.STITCH }
        assertTrue("O underlay e uma passada central curta.", underlayStitches > plainStitches)
        assertTrue(
            "O underlay nao pode duplicar o preenchimento completo.",
            underlayStitches < plainStitches * 1.5f
        )
    }

    @Test
    fun longSatinTravelGetsOneCutAndLocalLocksWithoutChangingRails() {
        fun p(x: Int, cmd: StitchCommand) = EmbroideryPoint(x, 0, cmd, 0)
        val source = listOf(
            p(0, StitchCommand.JUMP), p(20, StitchCommand.STITCH),
            p(50, StitchCommand.JUMP), p(100, StitchCommand.JUMP),
            p(120, StitchCommand.STITCH), p(130, StitchCommand.STITCH)
        )
        val result = CleanRoomSatinEngine.finishLongSatinTravel(source)
        assertEquals(listOf(
            source[0], source[1], p(16, StitchCommand.STITCH), source[1],
            p(20, StitchCommand.TRIM), source[2], source[3],
            p(104, StitchCommand.STITCH), p(100, StitchCommand.STITCH),
            source[4], source[5]
        ), result)
        assertEquals(result, CleanRoomSatinEngine.finishLongSatinTravel(result))
    }

    @Test
    fun shortTravelAndUnsafeAnchorsRemainUnchanged() {
        fun p(x: Int, cmd: StitchCommand) = EmbroideryPoint(x, 0, cmd, 0)
        val short = listOf(p(0, StitchCommand.JUMP), p(20, StitchCommand.STITCH),
            p(70, StitchCommand.JUMP), p(90, StitchCommand.STITCH))
        val unsafe = listOf(p(0, StitchCommand.JUMP), p(1, StitchCommand.STITCH),
            p(100, StitchCommand.JUMP), p(120, StitchCommand.STITCH))
        val initial = listOf(p(100, StitchCommand.JUMP), p(120, StitchCommand.STITCH))
        listOf(short, unsafe, initial).forEach {
            assertEquals(it, CleanRoomSatinEngine.finishLongSatinTravel(it))
        }
    }

    @Test
    fun existingShortLocksAreNotDuplicatedAtLongTravel() {
        fun p(x: Int, cmd: StitchCommand) = EmbroideryPoint(x, 0, cmd, 0)
        val source = listOf(p(0, StitchCommand.JUMP), p(20, StitchCommand.STITCH),
            p(16, StitchCommand.STITCH), p(20, StitchCommand.STITCH),
            p(100, StitchCommand.JUMP), p(104, StitchCommand.STITCH),
            p(100, StitchCommand.STITCH), p(120, StitchCommand.STITCH))
        val result = CleanRoomSatinEngine.finishLongSatinTravel(source)
        assertEquals(1, result.count { it.command == StitchCommand.TRIM })
        assertEquals(source, result.filter { it.command != StitchCommand.TRIM })
    }

    @Test
    fun widerPitchKeepsContinuousSatinEdgeInsteadOfJumpingEveryRow() {
        val rails = (0..2).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(i * 10f, 0f),
                CleanRoomSatinEngine.V(i * 10f, 10f)
            )
        }
        val glyph = CleanRoomSatinEngine.PlannedGlyph(listOf(rails), 3, 0)
        val outline = listOf(rectangle(-2f, -2f, 24f, 14f))
        val old = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph)
        val improved = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph,
            continuousEdge = { a, b ->
                CleanRoomSatinEngine.canContinueSatinEdge(outline, a, b, 1f)
            })
        assertEquals(3, old.count { it.command == StitchCommand.JUMP })
        assertEquals(1, improved.count { it.command == StitchCommand.JUMP })
        assertEquals(old.map { it.xUnits to it.yUnits },
            improved.map { it.xUnits to it.yUnits })
    }

    @Test
    fun adaptiveSatinEdgeRejectsCounterDetachedRegionsAndLongChord() {
        val a = CleanRoomSatinEngine.V(0f, 10f)
        val b = CleanRoomSatinEngine.V(10f, 10f)
        val outer = rectangle(-2f, -2f, 24f, 16f)
        val hole = rectangle(4f, 8f, 2f, 4f).reversed()
        assertFalse(CleanRoomSatinEngine.canContinueSatinEdge(
            listOf(outer, hole), a, b, 1f))
        assertFalse(CleanRoomSatinEngine.canContinueSatinEdge(
            listOf(rectangle(-2f, -2f, 6f, 16f),
                rectangle(6f, -2f, 16f, 16f)), a, b, 1f))
        assertFalse(CleanRoomSatinEngine.canContinueSatinEdge(
            listOf(outer), a, CleanRoomSatinEngine.V(20f, 10f), 1.2f))
        assertFalse(CleanRoomSatinEngine.canContinueSatinEdge(
            listOf(outer), a, b, 0.4f))
    }

    @Test
    fun adaptiveSatinEdgeNeverJoinsSeparatePlannedPaths() {
        val rails = listOf(0f, 10f).map { x ->
            listOf(CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(x, 0f),
                CleanRoomSatinEngine.V(x, 10f)))
        }
        val glyph = CleanRoomSatinEngine.PlannedGlyph(rails, 2, 0)
        val old = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph)
        val improved = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph,
            continuousEdge = { _, _ -> true })
        assertEquals(old, improved)
    }

    @Test
    fun centerRunTurnsIntoReverseSatinWithoutUnnecessaryJump() {
        val rails = (0..5).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(i * 4f, 0f),
                CleanRoomSatinEngine.V(i * 4f, 20f))
        }
        val glyph = CleanRoomSatinEngine.PlannedGlyph(listOf(rails), 6, 0)
        val outline = listOf(rectangle(-2f, -2f, 24f, 24f))
        val old = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            glyph, SatinUnderlayMode.CENTER)
        val improved = CleanRoomSatinEngine.stitchPlannedGlyphForTest(
            glyph, SatinUnderlayMode.CENTER,
            underlayTurn = { a, b ->
                CleanRoomSatinEngine.canSewUnderlayTurn(outline, a, b)
            })
        assertEquals(old.count { it.command == StitchCommand.JUMP } - 1,
            improved.count { it.command == StitchCommand.JUMP })
        assertEquals(old.map { it.xUnits to it.yUnits },
            improved.map { it.xUnits to it.yUnits })
        assertEquals(StitchCommand.STITCH,
            improved.first { it.xUnits == 20 && it.yUnits == 0 }.command)
        assertEquals(6, improved.zipWithNext().count { (a, b) ->
            b.command == StitchCommand.STITCH && a.xUnits == b.xUnits &&
                kotlin.math.abs(a.yUnits - b.yUnits) == 20
        })
    }

    @Test
    fun underlayTurnCannotCrossCounterOrExtendBeyondThreeMillimeters() {
        val outer = rectangle(-2f, -2f, 50f, 24f)
        val hole = rectangle(4f, 8f, 2f, 4f).reversed()
        val a = CleanRoomSatinEngine.V(0f, 10f)
        val b = CleanRoomSatinEngine.V(10f, 10f)
        assertTrue(CleanRoomSatinEngine.canSewUnderlayTurn(listOf(outer), a, b))
        assertFalse(CleanRoomSatinEngine.canSewUnderlayTurn(listOf(outer, hole), a, b))
        assertFalse(CleanRoomSatinEngine.canSewUnderlayTurn(listOf(outer), a,
            CleanRoomSatinEngine.V(35f, 10f)))
    }

    @Test
    fun reverseTurnDoesNotAddCoverageWhenUnderlayIsDisabled() {
        val rails = (0..5).map { i ->
            CleanRoomSatinEngine.Rail(CleanRoomSatinEngine.V(i * 4f, 0f),
                CleanRoomSatinEngine.V(i * 4f, 20f))
        }
        val glyph = CleanRoomSatinEngine.PlannedGlyph(listOf(rails), 6, 0)
        val old = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph)
        val improved = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph,
            underlayTurn = { _, _ -> true })
        assertEquals(old, improved)
    }

    @Test
    fun contextualFillUsesExactIntervalsEvenWhenRasterMergesNarrowCounter() {
        val outer = rectangle(0f, 0f, 80f, 40f)
        val counter = rectangle(10f, 19.2f, 60f, .8f).reversed()
        val contours = listOf(outer, counter)
        val result = CleanRoomSatinEngine.planContextualFill(contours, .4f)
        val interior = result.rails.flatten().filter { it.middle.x in 12f..68f }
        assertTrue(interior.isNotEmpty())
        assertTrue(interior.any { it.b.y <= 19.201f })
        assertTrue(interior.any { it.a.y >= 19.999f })
        assertTrue("A máscara não pode fechar o vazado vetorial fino.",
            interior.none { it.a.y < 19.5f && it.b.y > 19.5f })
    }

    @Test
    fun detachedDiamondMarkUsesVectorEdgesRatherThanRasterEnvelope() {
        val diamond = listOf(
            CleanRoomSatinEngine.V(10f, -32f),
            CleanRoomSatinEngine.V(18f, -24f),
            CleanRoomSatinEngine.V(10f, -16f),
            CleanRoomSatinEngine.V(2f, -24f)
        )
        val plan = CleanRoomSatinEngine.planContours(
            listOf(rectangle(0f, 0f, 20f, 92f), diamond),
            densityMm = .3f, pullMm = 0f)
        val mark = plan.rails.flatten().filter { it.middle.y < -15f }
        assertTrue(mark.size >= 3)
        assertTrue("O pingo mantém as bordas inclinadas do vetor.",
            mark.all { r ->
                val radius = 8f - kotlin.math.abs(r.middle.y + 24f)
                r.a.x >= 10f - radius - .02f &&
                    r.b.x <= 10f + radius + .02f
            })
    }

    @Test
    fun centerRunShortensStrideToFollowCurvedStroke() {
        val centers = (0..8).map { i ->
            val x = i * 4f
            CleanRoomSatinEngine.V(x, if (i <= 4) x else 32f - x)
        }
        val rows = centers.map { c ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(c.x, c.y - 1f),
                CleanRoomSatinEngine.V(c.x, c.y + 1f))
        }
        // At the bend, a shortcut may cross empty fabric. Only allow
        // chords entirely on one side of the apex in this fixture.
        val route = CleanRoomSatinEngine.safeCenterRun(rows) { a, b ->
            (a.x <= 16f && b.x <= 16f) ||
                (a.x >= 16f && b.x >= 16f)
        }
        assertNotNull(route)
        assertEquals(listOf(centers.first(), centers[4], centers.last()), route)
    }

    @Test
    fun guardedCenterRunRejectsCounterWithoutChangingCover() {
        val rails = (0..5).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(i * 4f, 0f),
                CleanRoomSatinEngine.V(i * 4f, 20f))
        }
        val glyph = CleanRoomSatinEngine.PlannedGlyph(listOf(rails), 6, 0)
        val contours = listOf(rectangle(-2f, -2f, 24f, 24f),
            rectangle(9f, 8f, 2f, 4f).reversed())
        val guard = { a: CleanRoomSatinEngine.V, b: CleanRoomSatinEngine.V ->
            CleanRoomSatinEngine.canSewUnderlayTurn(contours, a, b)
        }
        assertNull(CleanRoomSatinEngine.safeCenterRun(rails, guard))
        val baseline = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph)
        val actual = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph,
            underlay = SatinUnderlayMode.CENTER,
            underlayTurn = guard, centerRunSegment = guard)
        assertEquals(baseline, actual)
    }

    @Test
    fun guardedCenterRunKeepsSingleReverseSatinCoverage() {
        val rails = (0..5).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(i * 4f, 0f),
                CleanRoomSatinEngine.V(i * 4f, 20f))
        }
        val glyph = CleanRoomSatinEngine.PlannedGlyph(listOf(rails), 6, 0)
        val contours = listOf(rectangle(-2f, -2f, 24f, 24f))
        val guard = { a: CleanRoomSatinEngine.V, b: CleanRoomSatinEngine.V ->
            CleanRoomSatinEngine.canSewUnderlayTurn(contours, a, b)
        }
        val actual = CleanRoomSatinEngine.stitchPlannedGlyphForTest(glyph,
            underlay = SatinUnderlayMode.CENTER,
            underlayTurn = guard, centerRunSegment = guard)
        assertEquals(1, actual.count { it.command == StitchCommand.JUMP })
        assertEquals(6, actual.zipWithNext().count { (a, b) ->
            b.command == StitchCommand.STITCH && a.xUnits == b.xUnits &&
                kotlin.math.abs(a.yUnits - b.yUnits) == 20
        })
    }

    @Test
    fun adaptiveCurveAddsVectorRailOnlyWhenBothEdgesHaveRoom() {
        val before = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, 0f), CleanRoomSatinEngine.V(0f, 20f))
        val after = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(4f, 0f), CleanRoomSatinEngine.V(7.9f, 19.6f))
        val middle = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(2f, 0f), CleanRoomSatinEngine.V(3.95f, 19.8f))
        val actual = CleanRoomSatinEngine.refineCurvedSatinRows(
            listOf(before, after), 4f, { _, _ -> middle }, { _, _ -> true })
        assertEquals(listOf(before, middle, after), actual)
    }

    @Test
    fun adaptiveCurveDoesNotCrowdInnerEdgeOrChangeStraightRuns() {
        val before = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, 0f), CleanRoomSatinEngine.V(0f, 20f))
        val tight = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(1f, 0f), CleanRoomSatinEngine.V(10f, 18f))
        val straight = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(4f, 0f), CleanRoomSatinEngine.V(4f, 20f))
        for (after in listOf(tight, straight)) {
            val original = listOf(before, after)
            val actual = CleanRoomSatinEngine.refineCurvedSatinRows(
                original, 4f, { _, _ -> error("Do not add a rail") }, { _, _ -> true })
            assertEquals(original, actual)
        }
    }

    @Test
    fun adaptiveCurveRejectsUnsafeCenterChordOrMissingVectorRail() {
        val before = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(0f, 0f), CleanRoomSatinEngine.V(0f, 20f))
        val after = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(4f, 0f), CleanRoomSatinEngine.V(7.9f, 19.6f))
        val middle = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(2f, 0f), CleanRoomSatinEngine.V(3.95f, 19.8f))
        val original = listOf(before, after)
        assertEquals(original, CleanRoomSatinEngine.refineCurvedSatinRows(
            original, 4f, { _, _ -> middle }, { _, _ -> false }))
        assertEquals(original, CleanRoomSatinEngine.refineCurvedSatinRows(
            original, 4f, { _, _ -> null }, { _, _ -> true }))
    }

    @Test
    fun overlappingCursiveOutlinesDoNotTruncateSatinAtInternalEdges() {
        val contours = listOf(
            rectangle(0f, 0f, 18f, 30f),
            rectangle(12f, 0f, 18f, 30f))
        val center = CleanRoomSatinEngine.V(15f, 15f)
        val rail = CleanRoomSatinEngine.exactVectorRail(
            contours, center, CleanRoomSatinEngine.V(1f, 0f), 0f)
        assertNotNull(rail)
        assertEquals(0f, rail!!.a.x, .001f)
        assertEquals(30f, rail.b.x, .001f)
        val reverse = CleanRoomSatinEngine.exactVectorRail(
            contours, center, CleanRoomSatinEngine.V(-1f, 0f), 0f)
        assertEquals(rail.b, reverse!!.a)
        assertEquals(rail.a, reverse.b)
    }

    @Test
    fun coincidentCursiveContourEdgesDoNotCreateFalseSeam() {
        val contours = listOf(
            rectangle(0f, 0f, 15f, 30f),
            rectangle(15f, 0f, 15f, 30f))
        val rail = CleanRoomSatinEngine.exactVectorRail(
            contours, CleanRoomSatinEngine.V(12f, 15f),
            CleanRoomSatinEngine.V(1f, 0f), 0f)
        assertNotNull(rail)
        assertEquals(0f, rail!!.a.x, .001f)
        assertEquals(30f, rail.b.x, .001f)
    }

    @Test
    fun trueNarrowCounterStillStopsSatinAtItsActualBoundary() {
        val contours = listOf(rectangle(0f, 0f, 30f, 30f),
            rectangle(12f, 4f, .2f, 22f).reversed())
        val rail = CleanRoomSatinEngine.exactVectorRail(
            contours, CleanRoomSatinEngine.V(6f, 15f),
            CleanRoomSatinEngine.V(1f, 0f), 0f)
        assertNotNull(rail)
        assertEquals(0f, rail!!.a.x, .001f)
        assertEquals(12f, rail.b.x, .001f)
        assertNull(CleanRoomSatinEngine.exactVectorRail(
            contours, CleanRoomSatinEngine.V(12.1f, 15f),
            CleanRoomSatinEngine.V(1f, 0f), 0f))
    }

    @Test
    fun junctionOwnershipRemovesFullyCoveredCrossStrokeButKeepsNewBranch() {
        val owner = (0..4).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(0f, i * 4f),
                CleanRoomSatinEngine.V(20f, i * 4f))
        }
        val redundant = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(10f, 0f),
            CleanRoomSatinEngine.V(10f, 16f))
        val uncovered = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(14f, 0f),
            CleanRoomSatinEngine.V(14f, 30f))
        val plan = CleanRoomSatinEngine.partitionCoveredJunctions(
            listOf(owner, listOf(redundant, uncovered)), 4f)
        assertEquals(listOf(owner, listOf(uncovered)), plan)
    }

    @Test
    fun junctionOwnershipPreservesActualGapBetweenPriorStitches() {
        val owner = listOf(0f, 4f, 12f, 16f).map { y ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(0f, y),
                CleanRoomSatinEngine.V(20f, y))
        }
        val branch = listOf(CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(10f, 0f),
            CleanRoomSatinEngine.V(10f, 16f)))
        val plan = listOf(owner, branch)
        assertEquals(plan, CleanRoomSatinEngine.partitionCoveredJunctions(plan, 4f))
    }

    @Test
    fun junctionOwnershipNeverPrunesWithinSameColumnOrParallelColumn() {
        val rows = (0..4).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(0f, i * 4f),
                CleanRoomSatinEngine.V(20f, i * 4f))
        }
        assertEquals(listOf(rows),
            CleanRoomSatinEngine.partitionCoveredJunctions(listOf(rows), 4f))
        val adjacent = rows.map { r -> CleanRoomSatinEngine.Rail(
            r.a.copy(y = r.a.y + 2f), r.b.copy(y = r.b.y + 2f)) }
        val plan = listOf(rows, adjacent)
        assertEquals(plan, CleanRoomSatinEngine.partitionCoveredJunctions(plan, 4f))
    }

    @Test
    fun junctionOwnershipSplitsPathAtRemovedBarWithoutConnectingSeparatePieces() {
        val owner = (0..4).map { i ->
            CleanRoomSatinEngine.Rail(
                CleanRoomSatinEngine.V(0f, i * 4f),
                CleanRoomSatinEngine.V(20f, i * 4f))
        }
        fun vertical(x: Float, bottom: Float) = CleanRoomSatinEngine.Rail(
            CleanRoomSatinEngine.V(x, 0f), CleanRoomSatinEngine.V(x, bottom))
        val first = vertical(6f, 30f)
        val middle = vertical(10f, 16f)
        val last = vertical(14f, 30f)
        assertEquals(listOf(owner, listOf(first), listOf(last)),
            CleanRoomSatinEngine.partitionCoveredJunctions(
                listOf(owner, listOf(first, middle, last)), 4f))
    }
}
