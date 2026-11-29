// SPDX-License-Identifier: GPL-3.0-or-later

package dev.mowery.cliploop.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

/** Text value that can be either a runtime error string or a localizable Android resource. */
sealed interface UiText {
    data class DynamicString(val value: String) : UiText

    data class StringResource(@param:StringRes val resId: Int) : UiText

    data class FormattedStringResource(@param:StringRes val resId: Int, val arg: Any) : UiText

    @Composable
    fun asString(): String =
        when (this) {
            is DynamicString -> value
            is StringResource -> stringResource(resId)
            is FormattedStringResource -> stringResource(resId, arg)
        }

    fun asString(context: Context): String =
        when (this) {
            is DynamicString -> value
            is StringResource -> context.getString(resId)
            is FormattedStringResource -> context.getString(resId, arg)
        }

    companion object {
        fun fromMessageOrResource(
            message: String?,
            @StringRes fallbackResId: Int,
        ): UiText = message?.let(::DynamicString) ?: StringResource(fallbackResId)
    }
}
