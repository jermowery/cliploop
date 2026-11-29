// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import kotlin.math.roundToInt

/** Result of quantizing an ARGB frame to a 256-color RGB palette. */
class QuantizedFrame(
    val paletteRgb: ByteArray,
    val colorIndices: ByteArray,
)

/**
 * Per-worker reusable primitive scratch buffers for [MedianCutQuantizer] to eliminate per-frame
 * heap allocations during multi-frame GIF encoding.
 */
class QuantizerScratch {
    internal val counts = IntArray(LUT_SIZE)
    internal val sumR = LongArray(LUT_SIZE)
    internal val sumG = LongArray(LUT_SIZE)
    internal val sumB = LongArray(LUT_SIZE)

    internal val entryR = IntArray(LUT_SIZE)
    internal val entryG = IntArray(LUT_SIZE)
    internal val entryB = IntArray(LUT_SIZE)
    internal val entryCount = IntArray(LUT_SIZE)
    internal val order = IntArray(LUT_SIZE)
    internal val orderScratch = IntArray(LUT_SIZE)
    internal val bucketCounts = IntArray(256)

    internal val lutCache = IntArray(LUT_SIZE)

    // Exact 256-color fast path primitive open-addressing table (power-of-two size 512).
    internal val exactKeys = IntArray(EXACT_TABLE_SIZE)
    internal val exactVals = IntArray(EXACT_TABLE_SIZE)

    internal val boxStart = IntArray(256)
    internal val boxEnd = IntArray(256)
    internal val boxTotalCount = LongArray(256)
    internal val boxMaxRange = IntArray(256)

    internal val palR = IntArray(256)
    internal val palG = IntArray(256)
    internal val palB = IntArray(256)
    internal val palSum = IntArray(256)

    internal var errCurR = IntArray(0)
    internal var errCurG = IntArray(0)
    internal var errCurB = IntArray(0)
    internal var errNextR = IntArray(0)
    internal var errNextG = IntArray(0)
    internal var errNextB = IntArray(0)

    internal fun ensureErrorWidth(width: Int) {
        val needed = width + 2
        if (errCurR.size < needed) {
            errCurR = IntArray(needed)
            errCurG = IntArray(needed)
            errCurB = IntArray(needed)
            errNextR = IntArray(needed)
            errNextG = IntArray(needed)
            errNextB = IntArray(needed)
        } else {
            errCurR.fill(0, 0, needed)
            errCurG.fill(0, 0, needed)
            errCurB.fill(0, 0, needed)
        }
    }

    internal companion object {
        internal const val LUT_SIZE = 32_768
        internal const val EXACT_TABLE_SIZE = 512
    }
}

/**
 * Pure Kotlin Median Cut color quantizer with primitive O(N) counting sort, Cauchy-Schwarz palette
 * search pruning, 5-5-5 RGB lookup cache, and branchless fixed-point Floyd-Steinberg dithering.
 */
object MedianCutQuantizer {

    private const val PALETTE_COLORS = 256
    private const val AXIS_R = 0
    private const val AXIS_G = 1
    private const val AXIS_B = 2

    /** Quantizes [argb] (`width * height` pixels) into a 256-entry RGB palette and byte indices. */
    fun quantize(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
    ): QuantizedFrame = quantize(argb, width, height, dither, QuantizerScratch())

    /**
     * Quantizes [argb] using caller-owned [scratch] buffers (must not be shared across threads
     * concurrently).
     */
    fun quantize(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
        scratch: QuantizerScratch,
    ): QuantizedFrame {
        require(width > 0 && height > 0) { "Dimensions must be positive: ${width}x$height" }
        val totalPixels = width.toLong() * height.toLong()
        require(totalPixels <= Int.MAX_VALUE.toLong()) { "Frame too large: ${width}x$height" }
        val pixelCount = totalPixels.toInt()
        require(argb.size >= pixelCount) { "ARGB array too small: ${argb.size} < $pixelCount" }

        tryQuantizeExact(argb, pixelCount, scratch)?.let {
            return it
        }

        val entryCount = buildColorEntries(argb, pixelCount, scratch)
        val boxCount = splitIntoBoxes(entryCount, scratch)
        val palette = ByteArray(PALETTE_COLORS * 3)
        populateAndSortPalettes(boxCount, palette, scratch)

        val indices = quantizePixels(argb, width, height, dither, boxCount, scratch)
        return QuantizedFrame(palette, indices)
    }

    private fun tryQuantizeExact(
        argb: IntArray,
        pixelCount: Int,
        scratch: QuantizerScratch,
    ): QuantizedFrame? {
        val keys = scratch.exactKeys
        val vals = scratch.exactVals
        keys.fill(-1)
        val mask = QuantizerScratch.EXACT_TABLE_SIZE - 1
        var distinct = 0
        val palette = ByteArray(PALETTE_COLORS * 3)

        for (i in 0 until pixelCount) {
            val rgb = argb[i] and 0x00FFFFFF
            var slot = ((rgb * 2654435761L).toInt() ushr 23) and mask
            while (keys[slot] != -1 && keys[slot] != rgb) {
                slot = (slot + 1) and mask
            }
            if (keys[slot] == -1) {
                if (distinct >= PALETTE_COLORS) return null
                keys[slot] = rgb
                vals[slot] = distinct
                palette[distinct * 3] = ((rgb ushr 16) and 0xFF).toByte()
                palette[distinct * 3 + 1] = ((rgb ushr 8) and 0xFF).toByte()
                palette[distinct * 3 + 2] = (rgb and 0xFF).toByte()
                distinct++
            }
        }

        val indices = ByteArray(pixelCount)
        for (i in 0 until pixelCount) {
            val rgb = argb[i] and 0x00FFFFFF
            var slot = ((rgb * 2654435761L).toInt() ushr 23) and mask
            while (keys[slot] != rgb) {
                slot = (slot + 1) and mask
            }
            indices[i] = vals[slot].toByte()
        }
        return QuantizedFrame(palette, indices)
    }

    private fun buildColorEntries(
        argb: IntArray,
        pixelCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        val counts = scratch.counts
        val sumR = scratch.sumR
        val sumG = scratch.sumG
        val sumB = scratch.sumB
        counts.fill(0)
        sumR.fill(0L)
        sumG.fill(0L)
        sumB.fill(0L)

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

        var n = 0
        for (key in 0 until QuantizerScratch.LUT_SIZE) {
            val c = counts[key]
            if (c > 0) {
                scratch.entryR[n] = (sumR[key] / c).toInt()
                scratch.entryG[n] = (sumG[key] / c).toInt()
                scratch.entryB[n] = (sumB[key] / c).toInt()
                scratch.entryCount[n] = c
                scratch.order[n] = n
                n++
            }
        }
        return n
    }

    private fun splitIntoBoxes(
        entryCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        var boxCount = 1
        initBox(0, 0, entryCount, scratch)

        while (boxCount < PALETTE_COLORS) {
            val bestIdx = selectBestBoxIndex(boxCount, scratch)
            if (bestIdx < 0) break

            val start = scratch.boxStart[bestIdx]
            val end = scratch.boxEnd[bestIdx]
            val totalWeight = scratch.boxTotalCount[bestIdx]
            val axis = computeBoxAxis(start, end, scratch)
            val splitIdx = sortAndFindSplit(start, end, totalWeight, axis, scratch)

            initBox(bestIdx, start, splitIdx, scratch)
            initBox(boxCount, splitIdx, end, scratch)
            boxCount++
        }
        return boxCount
    }

    private fun selectBestBoxIndex(
        boxCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        var bestIdx = -1
        var bestScore = -1L
        for (i in 0 until boxCount) {
            if (scratch.boxEnd[i] - scratch.boxStart[i] > 1) {
                val score = scratch.boxMaxRange[i].toLong() * scratch.boxTotalCount[i]
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }
        }
        return if (bestScore > 0L) bestIdx else -1
    }

    private fun initBox(
        boxIdx: Int,
        start: Int,
        end: Int,
        scratch: QuantizerScratch,
    ) {
        var count = 0L
        var loR = 255
        var hiR = 0
        var loG = 255
        var hiG = 0
        var loB = 255
        var hiB = 0
        for (i in start until end) {
            val entryIdx = scratch.order[i]
            count += scratch.entryCount[entryIdx]
            val r = scratch.entryR[entryIdx]
            val g = scratch.entryG[entryIdx]
            val b = scratch.entryB[entryIdx]
            if (r < loR) loR = r
            if (r > hiR) hiR = r
            if (g < loG) loG = g
            if (g > hiG) hiG = g
            if (b < loB) loB = b
            if (b > hiB) hiB = b
        }
        scratch.boxStart[boxIdx] = start
        scratch.boxEnd[boxIdx] = end
        scratch.boxTotalCount[boxIdx] = count
        scratch.boxMaxRange[boxIdx] = maxOf(hiR - loR, hiG - loG, hiB - loB)
    }

    private fun computeBoxAxis(
        start: Int,
        end: Int,
        scratch: QuantizerScratch,
    ): Int {
        var loR = 255
        var hiR = 0
        var loG = 255
        var hiG = 0
        var loB = 255
        var hiB = 0
        for (i in start until end) {
            val entryIdx = scratch.order[i]
            val r = scratch.entryR[entryIdx]
            val g = scratch.entryG[entryIdx]
            val b = scratch.entryB[entryIdx]
            if (r < loR) loR = r
            if (r > hiR) hiR = r
            if (g < loG) loG = g
            if (g > hiG) hiG = g
            if (b < loB) loB = b
            if (b > hiB) hiB = b
        }
        val rangeR = hiR - loR
        val rangeG = hiG - loG
        val rangeB = hiB - loB
        return when {
            rangeR >= rangeG && rangeR >= rangeB -> AXIS_R
            rangeG >= rangeR && rangeG >= rangeB -> AXIS_G
            else -> AXIS_B
        }
    }

    private fun sortAndFindSplit(
        start: Int,
        end: Int,
        totalWeight: Long,
        axis: Int,
        scratch: QuantizerScratch,
    ): Int {
        val channel =
            when (axis) {
                AXIS_R -> scratch.entryR
                AXIS_G -> scratch.entryG
                else -> scratch.entryB
            }
        val bucketCounts = scratch.bucketCounts
        bucketCounts.fill(0)
        for (i in start until end) {
            bucketCounts[channel[scratch.order[i]]]++
        }
        var offset = start
        for (v in 0 until 256) {
            val c = bucketCounts[v]
            bucketCounts[v] = offset
            offset += c
        }
        for (i in start until end) {
            val entryIdx = scratch.order[i]
            val dest = bucketCounts[channel[entryIdx]]++
            scratch.orderScratch[dest] = entryIdx
        }
        System.arraycopy(scratch.orderScratch, start, scratch.order, start, end - start)

        val halfWeight = totalWeight / 2L
        var running = 0L
        var splitIdx = start + 1
        for (i in start until end - 1) {
            running += scratch.entryCount[scratch.order[i]]
            splitIdx = i + 1
            if (running >= halfWeight) break
        }
        return splitIdx
    }

    private fun populateAndSortPalettes(
        boxCount: Int,
        palette: ByteArray,
        scratch: QuantizerScratch,
    ) {
        for (i in 0 until boxCount) {
            var rAcc = 0L
            var gAcc = 0L
            var bAcc = 0L
            var total = 0L
            for (j in scratch.boxStart[i] until scratch.boxEnd[i]) {
                val idx = scratch.order[j]
                val w = scratch.entryCount[idx].toLong()
                rAcc += scratch.entryR[idx] * w
                gAcc += scratch.entryG[idx] * w
                bAcc += scratch.entryB[idx] * w
                total += w
            }
            val safeTotal = total.coerceAtLeast(1L)
            scratch.palR[i] = (rAcc.toDouble() / safeTotal).roundToInt().coerceIn(0, 255)
            scratch.palG[i] = (gAcc.toDouble() / safeTotal).roundToInt().coerceIn(0, 255)
            scratch.palB[i] = (bAcc.toDouble() / safeTotal).roundToInt().coerceIn(0, 255)
            scratch.palSum[i] = scratch.palR[i] + scratch.palG[i] + scratch.palB[i]
        }

        // Insertion sort by RGB sum (N <= 256) for exact Cauchy-Schwarz range pruning.
        for (i in 1 until boxCount) {
            val kr = scratch.palR[i]
            val kg = scratch.palG[i]
            val kb = scratch.palB[i]
            val ks = scratch.palSum[i]
            var j = i - 1
            while (j >= 0 && scratch.palSum[j] > ks) {
                scratch.palR[j + 1] = scratch.palR[j]
                scratch.palG[j + 1] = scratch.palG[j]
                scratch.palB[j + 1] = scratch.palB[j]
                scratch.palSum[j + 1] = scratch.palSum[j]
                j--
            }
            scratch.palR[j + 1] = kr
            scratch.palG[j + 1] = kg
            scratch.palB[j + 1] = kb
            scratch.palSum[j + 1] = ks
        }

        for (i in 0 until boxCount) {
            palette[i * 3] = scratch.palR[i].toByte()
            palette[i * 3 + 1] = scratch.palG[i].toByte()
            palette[i * 3 + 2] = scratch.palB[i].toByte()
        }
    }

    private fun quantizePixels(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ): ByteArray {
        val pixelCount = width * height
        scratch.lutCache.fill(-1)
        val indices = ByteArray(pixelCount)
        if (!dither) {
            quantizeFlat(argb, pixelCount, paletteCount, scratch, indices)
        } else {
            ditherFloydSteinberg(argb, width, height, paletteCount, scratch, indices)
        }
        return indices
    }

    private fun quantizeFlat(
        argb: IntArray,
        pixelCount: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
        outIndices: ByteArray,
    ) {
        val lutCache = scratch.lutCache
        for (i in 0 until pixelCount) {
            val pixel = argb[i]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
            var cached = lutCache[key]
            if (cached < 0) {
                cached = findNearest(r, g, b, paletteCount, scratch)
                lutCache[key] = cached
            }
            outIndices[i] = cached.toByte()
        }
    }

    private fun ditherFloydSteinberg(
        argb: IntArray,
        width: Int,
        height: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
        outIndices: ByteArray,
    ) {
        scratch.ensureErrorWidth(width)
        val clearLen = width + 2
        for (y in 0 until height) {
            scratch.errNextR.fill(0, 0, clearLen)
            scratch.errNextG.fill(0, 0, clearLen)
            scratch.errNextB.fill(0, 0, clearLen)
            ditherRow(argb, y * width, width, paletteCount, scratch, outIndices)
            val tmpR = scratch.errCurR
            scratch.errCurR = scratch.errNextR
            scratch.errNextR = tmpR
            val tmpG = scratch.errCurG
            scratch.errCurG = scratch.errNextG
            scratch.errNextG = tmpG
            val tmpB = scratch.errCurB
            scratch.errCurB = scratch.errNextB
            scratch.errNextB = tmpB
        }
    }

    private fun ditherRow(
        argb: IntArray,
        rowOffset: Int,
        width: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
        outIndices: ByteArray,
    ) {
        val palR = scratch.palR
        val palG = scratch.palG
        val palB = scratch.palB
        val lutCache = scratch.lutCache
        val curErrR = scratch.errCurR
        val curErrG = scratch.errCurG
        val curErrB = scratch.errCurB
        val nextErrR = scratch.errNextR
        val nextErrG = scratch.errNextG
        val nextErrB = scratch.errNextB

        for (x in 0 until width) {
            val ex = x + 1
            val pixel = argb[rowOffset + x]
            val r = clamp255(((pixel ushr 16) and 0xFF) + ((curErrR[ex] + 8) shr 4))
            val g = clamp255(((pixel ushr 8) and 0xFF) + ((curErrG[ex] + 8) shr 4))
            val b = clamp255((pixel and 0xFF) + ((curErrB[ex] + 8) shr 4))

            val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
            var idx = lutCache[key]
            if (idx < 0) {
                idx = findNearest(r, g, b, paletteCount, scratch)
                lutCache[key] = idx
            }
            outIndices[rowOffset + x] = idx.toByte()

            val errR = r - palR[idx]
            val errG = g - palG[idx]
            val errB = b - palB[idx]
            curErrR[ex + 1] += errR * 7
            curErrG[ex + 1] += errG * 7
            curErrB[ex + 1] += errB * 7
            nextErrR[ex - 1] += errR * 3
            nextErrG[ex - 1] += errG * 3
            nextErrB[ex - 1] += errB * 3
            nextErrR[ex] += errR * 5
            nextErrG[ex] += errG * 5
            nextErrB[ex] += errB * 5
            nextErrR[ex + 1] += errR
            nextErrG[ex + 1] += errG
            nextErrB[ex + 1] += errB
        }
    }

    /**
     * Exact nearest Euclidean RGB lookup using Cauchy-Schwarz projection pruning along the sorted
     * luminance sum axis (`sum = r + g + b`): `(dr + dg + db)^2 <= 3 * (dr^2 + dg^2 + db^2)`.
     */
    private fun findNearest(
        r: Int,
        g: Int,
        b: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        val palSum = scratch.palSum
        val qSum = r + g + b
        val lo = lowerBoundPaletteSum(qSum, paletteCount, palSum)
        var bestIdx = lo
        var bestDist = colorDistanceSq(r, g, b, lo, scratch)
        var left = lo - 1
        var right = lo + 1

        while (bestDist > 0 && (left >= 0 || right < paletteCount)) {
            if (left >= 0 && (qSum - palSum[left]).let { it * it < 3 * bestDist }) {
                val d = colorDistanceSq(r, g, b, left, scratch)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = left
                }
                left--
            } else {
                left = -1
            }
            if (
                bestDist > 0 &&
                    right < paletteCount &&
                    (palSum[right] - qSum).let { it * it < 3 * bestDist }
            ) {
                val d = colorDistanceSq(r, g, b, right, scratch)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = right
                }
                right++
            } else {
                right = paletteCount
            }
        }
        return bestIdx
    }

    private fun lowerBoundPaletteSum(
        qSum: Int,
        paletteCount: Int,
        palSum: IntArray,
    ): Int {
        var lo = 0
        var hi = paletteCount - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (palSum[mid] < qSum) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun colorDistanceSq(
        r: Int,
        g: Int,
        b: Int,
        idx: Int,
        scratch: QuantizerScratch,
    ): Int {
        val dr = r - scratch.palR[idx]
        val dg = g - scratch.palG[idx]
        val db = b - scratch.palB[idx]
        return dr * dr + dg * dg + db * db
    }

    private fun clamp255(value: Int): Int =
        when {
            value < 0 -> 0
            value > 255 -> 255
            else -> value
        }
}
