// SPDX-License-Identifier: GPL-3.0-or-later

@file:OptIn(ExperimentalWasmJsInterop::class)

package org.khronos.webgl

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.js

/** Minimal Kotlin/Wasm external binding for the browser global `Uint8Array`. */
external class Uint8Array(length: Int) : JsAny {
    val length: Int
}

/** Minimal Kotlin/Wasm external binding for the browser global `Int32Array`. */
external class Int32Array(length: Int) : JsAny {
    val length: Int
}

/** Minimal Kotlin/Wasm external binding for the browser global `Float64Array`. */
external class Float64Array(length: Int) : JsAny {
    val length: Int
}

@Suppress("UNUSED_PARAMETER")
internal fun getUint8Element(
    arr: Uint8Array,
    index: Int,
): Int = js("arr[index]")

@Suppress("UNUSED_PARAMETER")
internal fun setUint8Element(
    arr: Uint8Array,
    index: Int,
    value: Int,
) {
    js("arr[index] = value")
}

@Suppress("UNUSED_PARAMETER")
internal fun setInt32Element(
    arr: Int32Array,
    index: Int,
    value: Int,
) {
    js("arr[index] = value")
}

@Suppress("UNUSED_PARAMETER")
internal fun setFloat64Element(
    arr: Float64Array,
    index: Int,
    value: Double,
) {
    js("arr[index] = value")
}
