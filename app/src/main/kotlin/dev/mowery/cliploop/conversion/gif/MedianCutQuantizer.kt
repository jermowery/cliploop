// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import kotlin.math.roundToInt

/** Result of quantizing an ARGB frame to a 256-color RGB palette. */
class QuantizedFrame(
    val paletteRgb: ByteArray,
    val colorIndices: ByteArray,
)

/**
 * Pure Kotlin Median Cut color quantizer with a 5-5-5 RGB lookup cache and optional Floyd-Steinberg
 * error-diffusion dithering.
 */
object MedianCutQuantizer {

    private const val PALETTE_COLORS = 256
    private const val LUT_SIZE = 32_768 // 5-5-5 RGB
    private val BY_R = Comparator<ColorEntry> { a, b -> a.r.compareTo(b.r) }
    private val BY_G = Comparator<ColorEntry> { a, b -> a.g.compareTo(b.g) }
    private val BY_B = Comparator<ColorEntry> { a, b -> a.b.compareTo(b.b) }

    private data class ColorEntry(
        val r: Int,
        val g: Int,
        val b: Int,
        val count: Int,
    )

    private class ColorBox(
        val entries: Array<ColorEntry>,
        val start: Int,
        val end: Int, // exclusive
    ) {
        var totalCount: Long = 0L
        var minR = 255
        var maxR = 0
        var minG = 255
        var maxG = 0
        var minB = 255
        var maxB = 0

        init {
            recomputeBounds()
        }

        fun recomputeBounds() {
            var count = 0L
            var loR = 255
            var hiR = 0
            var loG = 255
            var hiG = 0
            var loB = 255
            var hiB = 0
            for (i in start until end) {
                val e = entries[i]
                count += e.count
                if (e.r < loR) loR = e.r
                if (e.r > hiR) hiR = e.r
                if (e.g < loG) loG = e.g
                if (e.g > hiG) hiG = e.g
                if (e.b < loB) loB = e.b
                if (e.b > hiB) hiB = e.b
            }
            totalCount = count
            minR = loR
            maxR = hiR
            minG = loG
            maxG = hiG
            minB = loB
            maxB = hiB
        }

        val length: Int
            get() = end - start

        val maxRange: Int
            get() = maxOf(maxR - minR, maxG - minG, maxB - minB)
    }

    /** Quantizes [argb] (`width * height` pixels) into a 256-entry RGB palette and byte indices. */
    fun quantize(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
    ): QuantizedFrame {
        require(width > 0 && height > 0) { "Dimensions must be positive: ${width}x$height" }
        val totalPixels = width.toLong() * height.toLong()
        require(totalPixels <= Int.MAX_VALUE.toLong()) { "Frame too large: ${width}x$height" }
        val pixelCount = totalPixels.toInt()
        require(argb.size >= pixelCount) { "ARGB array too small: ${argb.size} < $pixelCount" }

        tryQuantizeExact(argb, pixelCount)?.let {
            return it
        }

        val entries = buildColorEntries(argb, pixelCount)
        val boxes = splitIntoBoxes(entries)
        val paletteCount = boxes.size
        val palette = ByteArray(PALETTE_COLORS * 3)
        val palR = IntArray(paletteCount)
        val palG = IntArray(paletteCount)
        val palB = IntArray(paletteCount)
        populatePalettes(boxes, palette, palR, palG, palB)

        val indices = quantizePixels(argb, width, height, dither, palR, palG, palB, paletteCount)
        return QuantizedFrame(palette, indices)
    }

    private fun tryQuantizeExact(
        argb: IntArray,
        pixelCount: Int,
    ): QuantizedFrame? {
        val exactMap = LinkedHashMap<Int, Int>(256)
        for (i in 0 until pixelCount) {
            val rgb = argb[i] and 0x00FFFFFF
            if (!exactMap.containsKey(rgb)) {
                if (exactMap.size >= PALETTE_COLORS) return null
                exactMap[rgb] = exactMap.size
            }
        }
        val palette = ByteArray(PALETTE_COLORS * 3)
        for ((rgb, idx) in exactMap) {
            palette[idx * 3] = ((rgb ushr 16) and 0xFF).toByte()
            palette[idx * 3 + 1] = ((rgb ushr 8) and 0xFF).toByte()
            palette[idx * 3 + 2] = (rgb and 0xFF).toByte()
        }
        val indices =
            ByteArray(pixelCount) { i ->
                exactMap.getValue(argb[i] and 0x00FFFFFF).toByte()
            }
        return QuantizedFrame(palette, indices)
    }

    private fun buildColorEntries(
        argb: IntArray,
        pixelCount: Int,
    ): Array<ColorEntry> {
        // Accumulate pixels into 5-5-5 RGB buckets with exact channel sums for weighted centroids.
        val counts = IntArray(LUT_SIZE)
        val sumR = LongArray(LUT_SIZE)
        val sumG = LongArray(LUT_SIZE)
        val sumB = LongArray(LUT_SIZE)

        for (i in 0 until pixelCount) {
            val pixel = argb[i]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
            counts[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
        }

        val entryList = ArrayList<ColorEntry>(4096)
        for (key in 0 until LUT_SIZE) {
            val c = counts[key]
            if (c > 0) {
                entryList.add(
                    ColorEntry(
                        r = (sumR[key] / c).toInt(),
                        g = (sumG[key] / c).toInt(),
                        b = (sumB[key] / c).toInt(),
                        count = c,
                    )
                )
            }
        }
        return entryList.toTypedArray()
    }

    private fun splitIntoBoxes(entries: Array<ColorEntry>): List<ColorBox> {
        val boxes = ArrayList<ColorBox>(PALETTE_COLORS)
        boxes.add(ColorBox(entries, 0, entries.size))

        while (boxes.size < PALETTE_COLORS) {
            var bestIdx = -1
            var bestScore = -1L
            for (i in boxes.indices) {
                val box = boxes[i]
                if (box.length > 1) {
                    val score = box.maxRange.toLong() * box.totalCount
                    if (score > bestScore) {
                        bestScore = score
                        bestIdx = i
                    }
                }
            }
            if (bestIdx < 0 || bestScore <= 0L) break

            val target = boxes.removeAt(bestIdx)
            val (left, right) = splitBox(target)
            boxes.add(left)
            boxes.add(right)
        }
        return boxes
    }

    private fun populatePalettes(
        boxes: List<ColorBox>,
        palette: ByteArray,
        palR: IntArray,
        palG: IntArray,
        palB: IntArray,
    ) {
        for (i in boxes.indices) {
            val box = boxes[i]
            var rAcc = 0L
            var gAcc = 0L
            var bAcc = 0L
            var total = 0L
            for (j in box.start until box.end) {
                val e = box.entries[j]
                val w = e.count.toLong()
                rAcc += e.r * w
                gAcc += e.g * w
                bAcc += e.b * w
                total += w
            }
            val safeTotal = total.coerceAtLeast(1L)
            val avgR = (rAcc.toDouble() / safeTotal).roundToInt().coerceIn(0, 255)
            val avgG = (gAcc.toDouble() / safeTotal).roundToInt().coerceIn(0, 255)
            val avgB = (bAcc.toDouble() / safeTotal).roundToInt().coerceIn(0, 255)
            palR[i] = avgR
            palG[i] = avgG
            palB[i] = avgB
            palette[i * 3] = avgR.toByte()
            palette[i * 3 + 1] = avgG.toByte()
            palette[i * 3 + 2] = avgB.toByte()
        }
    }

    private fun quantizePixels(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
        palR: IntArray,
        palG: IntArray,
        palB: IntArray,
        paletteCount: Int,
    ): ByteArray {
        val pixelCount = width * height
        val lutCache = IntArray(LUT_SIZE) { -1 }
        val indices = ByteArray(pixelCount)
        if (!dither) {
            for (i in 0 until pixelCount) {
                val pixel = argb[i]
                val r = (pixel ushr 16) and 0xFF
                val g = (pixel ushr 8) and 0xFF
                val b = pixel and 0xFF
                indices[i] =
                    findNearestCached(r, g, b, palR, palG, palB, paletteCount, lutCache).toByte()
            }
        } else {
            ditherFloydSteinberg(
                argb,
                width,
                height,
                palR,
                palG,
                palB,
                paletteCount,
                lutCache,
                indices,
            )
        }
        return indices
    }

    private fun splitBox(box: ColorBox): Pair<ColorBox, ColorBox> {
        val rangeR = box.maxR - box.minR
        val rangeG = box.maxG - box.minG
        val rangeB = box.maxB - box.minB
        val comparator =
            when {
                rangeR >= rangeG && rangeR >= rangeB -> BY_R
                rangeG >= rangeR && rangeG >= rangeB -> BY_G
                else -> BY_B
            }

        box.entries.sortWith(comparator, box.start, box.end)

        val halfWeight = box.totalCount / 2L
        var running = 0L
        var splitIdx = box.start + 1
        for (i in box.start until box.end - 1) {
            running += box.entries[i].count
            splitIdx = i + 1
            if (running >= halfWeight) break
        }

        return ColorBox(box.entries, box.start, splitIdx) to
            ColorBox(box.entries, splitIdx, box.end)
    }

    private fun findNearestCached(
        r: Int,
        g: Int,
        b: Int,
        palR: IntArray,
        palG: IntArray,
        palB: IntArray,
        paletteCount: Int,
        lutCache: IntArray,
    ): Int {
        val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
        val cached = lutCache[key]
        if (cached >= 0) return cached

        val best = findNearest(r, g, b, palR, palG, palB, paletteCount)
        lutCache[key] = best
        return best
    }

    private fun findNearest(
        r: Int,
        g: Int,
        b: Int,
        palR: IntArray,
        palG: IntArray,
        palB: IntArray,
        paletteCount: Int,
    ): Int {
        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (i in 0 until paletteCount) {
            val dr = r - palR[i]
            val dg = g - palG[i]
            val db = b - palB[i]
            val dist = dr * dr + dg * dg + db * db
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
                if (dist == 0) break
            }
        }
        return bestIdx
    }

    private fun ditherFloydSteinberg(
        argb: IntArray,
        width: Int,
        height: Int,
        palR: IntArray,
        palG: IntArray,
        palB: IntArray,
        paletteCount: Int,
        lutCache: IntArray,
        outIndices: ByteArray,
    ) {
        var curErrR = FloatArray(width)
        var curErrG = FloatArray(width)
        var curErrB = FloatArray(width)
        var nextErrR = FloatArray(width)
        var nextErrG = FloatArray(width)
        var nextErrB = FloatArray(width)

        for (y in 0 until height) {
            val rowOffset = y * width
            nextErrR.fill(0f)
            nextErrG.fill(0f)
            nextErrB.fill(0f)

            for (x in 0 until width) {
                val pixel = argb[rowOffset + x]
                val r = (((pixel ushr 16) and 0xFF) + curErrR[x]).roundToInt().coerceIn(0, 255)
                val g = (((pixel ushr 8) and 0xFF) + curErrG[x]).roundToInt().coerceIn(0, 255)
                val b = ((pixel and 0xFF) + curErrB[x]).roundToInt().coerceIn(0, 255)

                val idx = findNearestCached(r, g, b, palR, palG, palB, paletteCount, lutCache)
                outIndices[rowOffset + x] = idx.toByte()

                val errR = (r - palR[idx]).toFloat()
                val errG = (g - palG[idx]).toFloat()
                val errB = (b - palB[idx]).toFloat()

                if (x + 1 < width) {
                    curErrR[x + 1] += errR * (7f / 16f)
                    curErrG[x + 1] += errG * (7f / 16f)
                    curErrB[x + 1] += errB * (7f / 16f)
                }
                if (y + 1 < height) {
                    if (x > 0) {
                        nextErrR[x - 1] += errR * (3f / 16f)
                        nextErrG[x - 1] += errG * (3f / 16f)
                        nextErrB[x - 1] += errB * (3f / 16f)
                    }
                    nextErrR[x] += errR * (5f / 16f)
                    nextErrG[x] += errG * (5f / 16f)
                    nextErrB[x] += errB * (5f / 16f)
                    if (x + 1 < width) {
                        nextErrR[x + 1] += errR * (1f / 16f)
                        nextErrG[x + 1] += errG * (1f / 16f)
                        nextErrB[x + 1] += errB * (1f / 16f)
                    }
                }
            }

            val tmpR = curErrR
            curErrR = nextErrR
            nextErrR = tmpR
            val tmpG = curErrG
            curErrG = nextErrG
            nextErrG = tmpG
            val tmpB = curErrB
            curErrB = nextErrB
            nextErrB = tmpB
        }
    }
}
