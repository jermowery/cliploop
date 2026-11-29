// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.conversion.gif

import dev.mowery.cliploop.conversion.util.Yuv420Planes
import dev.mowery.cliploop.conversion.util.YuvConverter
import kotlin.math.roundToInt

/** Result of quantizing a frame to a 256-color RGB palette. */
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
    internal val sumR = IntArray(LUT_SIZE)
    internal val sumG = IntArray(LUT_SIZE)
    internal val sumB = IntArray(LUT_SIZE)
    internal val touchedKeys = IntArray(LUT_SIZE)

    internal val entryR = IntArray(LUT_SIZE)
    internal val entryG = IntArray(LUT_SIZE)
    internal val entryB = IntArray(LUT_SIZE)
    internal val entryCount = IntArray(LUT_SIZE)
    internal val order = IntArray(LUT_SIZE)
    internal val orderScratch = IntArray(LUT_SIZE)
    internal val bucketCounts = IntArray(256)

    internal val lutCache = ShortArray(LUT_SIZE)

    // Exact 256-color fast path primitive open-addressing table (power-of-two size 512).
    internal val exactKeys = IntArray(EXACT_TABLE_SIZE)
    internal val exactVals = IntArray(EXACT_TABLE_SIZE)
    internal val exactRgb = IntArray(256)

    internal val boxStart = IntArray(256)
    internal val boxEnd = IntArray(256)
    internal val boxTotalCount = LongArray(256)
    internal val boxMaxRange = IntArray(256)

    internal val palR = IntArray(256)
    internal val palG = IntArray(256)
    internal val palB = IntArray(256)
    internal val palSum = IntArray(256)

    internal var reusableIndices = ByteArray(0)

    internal fun ensureIndices(pixelCount: Int): ByteArray {
        if (reusableIndices.size < pixelCount) {
            reusableIndices = ByteArray(pixelCount)
        }
        return reusableIndices
    }

    internal companion object {
        internal const val LUT_SIZE = 32_768
        internal const val EXACT_TABLE_SIZE = 512
    }
}

/**
 * Pure Kotlin Median Cut color quantizer with subsampled zero-clear histogramming, O(N) counting
 * sort, Cauchy-Schwarz palette search pruning, 5-5-5 RGB lookup cache, ordered 4x4 Bayer dithering,
 * and a fused 1-pass YUV 4:2:0 quantizer.
 */
object MedianCutQuantizer {

    private const val PALETTE_COLORS = 256
    private const val AXIS_R = 0
    private const val AXIS_G = 1
    private const val AXIS_B = 2
    internal const val TARGET_HISTOGRAM_SAMPLES = 65_536
    private const val EXACT_HASH_MULT = 0x9E3779B1.toInt()

    internal val BAYER_4X4 = intArrayOf(-8, 0, -6, 2, 4, -4, 6, -2, -5, 3, -7, 1, 7, -1, 5, -3)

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
    ): QuantizedFrame = quantizeInternal(argb, width, height, dither, scratch, reuseIndices = false)

    /**
     * Quantizes [planes] directly from `YUV_420_888` to a 256-entry palette and byte indices,
     * returning a right-sized [ByteArray] safe for standalone callers.
     */
    fun quantizeYuv420(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        dither: Boolean,
        scratch: QuantizerScratch = QuantizerScratch(),
    ): QuantizedFrame {
        val frame = quantizeYuv420Into(planes, targetWidth, targetHeight, dither, scratch)
        val pixelCount = targetWidth * targetHeight
        return if (frame.colorIndices.size == pixelCount) {
            frame
        } else {
            QuantizedFrame(frame.paletteRgb, frame.colorIndices.copyOf(pixelCount))
        }
    }

    /**
     * Internal [GifEncoder] entry point that writes indices into [QuantizerScratch.reusableIndices]
     * (caller must treat [width * height] as valid length).
     */
    internal fun quantizeInto(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
        scratch: QuantizerScratch,
    ): QuantizedFrame = quantizeInternal(argb, width, height, dither, scratch, reuseIndices = true)

    /**
     * Fused 1-pass `YUV_420_888` quantizer writing indices into [QuantizerScratch.reusableIndices]
     * without allocating an intermediate `ARGB_8888` frame.
     */
    internal fun quantizeYuv420Into(
        planes: Yuv420Planes,
        targetWidth: Int,
        targetHeight: Int,
        dither: Boolean,
        scratch: QuantizerScratch,
    ): QuantizedFrame {
        require(targetWidth > 0 && targetHeight > 0) {
            "Dimensions must be positive: ${targetWidth}x$targetHeight"
        }
        val totalPixels = targetWidth.toLong() * targetHeight.toLong()
        require(totalPixels <= Int.MAX_VALUE.toLong()) {
            "Frame too large: ${targetWidth}x$targetHeight"
        }

        val entryCount =
            YuvQuantizer.buildYuvColorEntries(planes, targetWidth, targetHeight, scratch)
        val boxCount = splitIntoBoxes(entryCount, scratch)
        val palette = ByteArray(PALETTE_COLORS * 3)
        populateAndSortPalettes(boxCount, palette, scratch)

        scratch.lutCache.fill(-1)
        val indices = scratch.ensureIndices(totalPixels.toInt())
        YuvQuantizer.mapYuvPixels(planes, targetWidth, targetHeight, dither, boxCount, scratch)
        return QuantizedFrame(palette, indices)
    }

    private fun quantizeInternal(
        argb: IntArray,
        width: Int,
        height: Int,
        dither: Boolean,
        scratch: QuantizerScratch,
        reuseIndices: Boolean,
    ): QuantizedFrame {
        require(width > 0 && height > 0) { "Dimensions must be positive: ${width}x$height" }
        val totalPixels = width.toLong() * height.toLong()
        require(totalPixels <= Int.MAX_VALUE.toLong()) { "Frame too large: ${width}x$height" }
        val pixelCount = totalPixels.toInt()
        require(argb.size >= pixelCount) { "ARGB array too small: ${argb.size} < $pixelCount" }

        tryQuantizeExact(argb, pixelCount, scratch, reuseIndices)?.let {
            return it
        }

        val entryCount = buildArgbColorEntries(argb, pixelCount, scratch)
        val boxCount = splitIntoBoxes(entryCount, scratch)
        val palette = ByteArray(PALETTE_COLORS * 3)
        populateAndSortPalettes(boxCount, palette, scratch)

        scratch.lutCache.fill(-1)
        val indices = if (reuseIndices) scratch.ensureIndices(pixelCount) else ByteArray(pixelCount)
        if (!dither) {
            quantizeFlatArgb(argb, pixelCount, boxCount, scratch, indices)
        } else {
            ditherBayerArgb(argb, width, height, boxCount, scratch, indices)
        }
        return QuantizedFrame(palette, indices)
    }

    private fun tryQuantizeExact(
        argb: IntArray,
        pixelCount: Int,
        scratch: QuantizerScratch,
        reuseIndices: Boolean,
    ): QuantizedFrame? {
        val keys = scratch.exactKeys
        val vals = scratch.exactVals
        val rgbColors = scratch.exactRgb
        keys.fill(-1)
        val mask = QuantizerScratch.EXACT_TABLE_SIZE - 1
        var distinct = 0

        for (i in 0 until pixelCount) {
            val rgb = argb[i] and 0x00FFFFFF
            var slot = ((rgb * EXACT_HASH_MULT) ushr 23) and mask
            while (keys[slot] != -1 && keys[slot] != rgb) {
                slot = (slot + 1) and mask
            }
            if (keys[slot] == -1) {
                if (distinct >= PALETTE_COLORS) return null
                keys[slot] = rgb
                vals[slot] = distinct
                rgbColors[distinct] = rgb
                distinct++
            }
        }

        val palette = ByteArray(PALETTE_COLORS * 3)
        for (i in 0 until distinct) {
            val rgb = rgbColors[i]
            palette[i * 3] = ((rgb ushr 16) and 0xFF).toByte()
            palette[i * 3 + 1] = ((rgb ushr 8) and 0xFF).toByte()
            palette[i * 3 + 2] = (rgb and 0xFF).toByte()
        }
        val indices = if (reuseIndices) scratch.ensureIndices(pixelCount) else ByteArray(pixelCount)
        for (i in 0 until pixelCount) {
            val rgb = argb[i] and 0x00FFFFFF
            var slot = ((rgb * EXACT_HASH_MULT) ushr 23) and mask
            while (keys[slot] != rgb) {
                slot = (slot + 1) and mask
            }
            indices[i] = vals[slot].toByte()
        }
        return QuantizedFrame(palette, indices)
    }

    private fun buildArgbColorEntries(
        argb: IntArray,
        pixelCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        val step =
            if (pixelCount > TARGET_HISTOGRAM_SAMPLES) {
                (pixelCount / TARGET_HISTOGRAM_SAMPLES) or 1
            } else {
                1
            }
        var touched = 0
        var i = 0
        while (i < pixelCount) {
            val pixel = argb[i]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            touched = accumulateColor(r, g, b, touched, scratch)
            i += step
        }
        return compactHistogram(touched, scratch)
    }

    internal fun accumulateColor(
        r: Int,
        g: Int,
        b: Int,
        touched: Int,
        scratch: QuantizerScratch,
    ): Int {
        val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
        var nextTouched = touched
        if (scratch.counts[key] == 0) {
            scratch.touchedKeys[nextTouched++] = key
            scratch.counts[key] = 1
            scratch.sumR[key] = r
            scratch.sumG[key] = g
            scratch.sumB[key] = b
        } else {
            scratch.counts[key]++
            scratch.sumR[key] += r
            scratch.sumG[key] += g
            scratch.sumB[key] += b
        }
        return nextTouched
    }

    internal fun compactHistogram(
        touchedCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        val counts = scratch.counts
        val touchedKeys = scratch.touchedKeys
        var n = 0
        for (t in 0 until touchedCount) {
            val key = touchedKeys[t]
            val c = counts[key]
            counts[key] = 0
            scratch.entryR[n] = scratch.sumR[key] / c
            scratch.entryG[n] = scratch.sumG[key] / c
            scratch.entryB[n] = scratch.sumB[key] / c
            scratch.entryCount[n] = c
            scratch.order[n] = n
            n++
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

    private fun quantizeFlatArgb(
        argb: IntArray,
        pixelCount: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
        outIndices: ByteArray,
    ) {
        val lutCache = scratch.lutCache
        for (i in 0 until pixelCount) {
            val pixel = argb[i]
            val key =
                (((pixel ushr 19) and 0x1F) shl 10) or
                    (((pixel ushr 11) and 0x1F) shl 5) or
                    ((pixel ushr 3) and 0x1F)
            var idx = lutCache[key].toInt()
            if (idx < 0) {
                idx = cacheNearest555(key, paletteCount, scratch)
            }
            outIndices[i] = idx.toByte()
        }
    }

    private fun ditherBayerArgb(
        argb: IntArray,
        width: Int,
        height: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
        outIndices: ByteArray,
    ) {
        val c5R = YuvConverter.CLAMP_5R
        val c5G = YuvConverter.CLAMP_5G
        val c5B = YuvConverter.CLAMP_5B
        val lutCache = scratch.lutCache
        val bayer = BAYER_4X4
        val bias = YuvConverter.CLAMP_OFFSET

        for (y in 0 until height) {
            val rowOff = y * width
            val bRow = (y and 3) shl 2
            var x = 0
            while (x + 3 < width) {
                for (dx in 0..3) {
                    val pixel = argb[rowOff + x + dx]
                    val off = bayer[bRow + dx] + bias
                    val key =
                        c5R[((pixel ushr 16) and 0xFF) + off] or
                            c5G[((pixel ushr 8) and 0xFF) + off] or
                            c5B[(pixel and 0xFF) + off]
                    var idx = lutCache[key].toInt()
                    if (idx < 0) idx = cacheNearest555(key, paletteCount, scratch)
                    outIndices[rowOff + x + dx] = idx.toByte()
                }
                x += 4
            }
            while (x < width) {
                val pixel = argb[rowOff + x]
                val off = bayer[bRow + (x and 3)] + bias
                val key =
                    c5R[((pixel ushr 16) and 0xFF) + off] or
                        c5G[((pixel ushr 8) and 0xFF) + off] or
                        c5B[(pixel and 0xFF) + off]
                var idx = lutCache[key].toInt()
                if (idx < 0) idx = cacheNearest555(key, paletteCount, scratch)
                outIndices[rowOff + x] = idx.toByte()
                x++
            }
        }
    }

    internal fun cacheNearest555(
        key: Int,
        paletteCount: Int,
        scratch: QuantizerScratch,
    ): Int {
        val r = ((key ushr 10) shl 3) + 4
        val g = (((key ushr 5) and 31) shl 3) + 4
        val b = ((key and 31) shl 3) + 4
        val idx = findNearest(r, g, b, paletteCount, scratch)
        scratch.lutCache[key] = idx.toShort()
        return idx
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
}
