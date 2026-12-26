package com.oriel.app.autofill

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BlendMode
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.FillRequest
import android.service.autofill.InlinePresentation
import android.view.View
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.oriel.app.MainActivity
import com.oriel.app.R

/** One line of what autofill offers. */
class Suggestion(val title: String, val subtitle: String?, val mark: Icon, val onChoose: PendingIntent)

/**
 * Draws suggestions in the keyboard, or in a list where the keyboard cannot. They have names, but no
 * secrets: those come only after the user has chosen.
 */
class Suggestions(private val context: Context, request: FillRequest) {
    private val keyboard =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Keyboard.of(context, request) else null

    fun toDataset(ask: Ask, suggestion: Suggestion, position: Int): Dataset {
        val view = RemoteViews(context.packageName, R.layout.autofill_row).apply {
            setTextViewText(R.id.title, suggestion.title)
            setTextViewText(R.id.subtitle, suggestion.subtitle)
            setViewVisibility(R.id.subtitle, if (suggestion.subtitle == null) View.GONE else View.VISIBLE)
            setImageViewIcon(R.id.mark, suggestion.mark)
        }

        @Suppress("DEPRECATION")
        val builder = Dataset.Builder(view)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            keyboard?.addTo(builder, suggestion, position)
        }
        for (slot in ask.slots) {
            @Suppress("DEPRECATION")
            builder.setValue(slot.id, null)
        }
        return builder.setAuthentication(suggestion.onChoose.intentSender).build()
    }

    /** How many there is room for. */
    val room: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && keyboard != null) {
            keyboard.room
        } else {
            MOST
        }

    private companion object {
        const val MOST = 6
    }
}

/**
 * Suggestions in the keyboard. The classes for them are missing before Android 11, where only naming one
 * of them ends the app, so nothing outside of this class does.
 */
@RequiresApi(Build.VERSION_CODES.R)
private class Keyboard(private val context: Context, private val request: InlineSuggestionsRequest) {
    val room get() = request.maxSuggestionCount

    fun addTo(builder: Dataset.Builder, suggestion: Suggestion, position: Int) {
        val spec = specOf(position) ?: return
        @Suppress("DEPRECATION")
        builder.setInlinePresentation(inline(suggestion, spec))
    }

    private fun specOf(position: Int): InlinePresentationSpec? {
        val specs = request.inlinePresentationSpecs.takeIf { it.isNotEmpty() } ?: return null
        val spec = specs[position.coerceAtMost(specs.lastIndex)]
        return spec.takeIf { UiVersions.INLINE_UI_VERSION_1 in UiVersions.getVersions(it.style) }
    }

    // It only makes the slice that the keyboard draws.
    @SuppressLint("RestrictedApi")
    private fun inline(suggestion: Suggestion, spec: InlinePresentationSpec): InlinePresentation {
        val about = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val content = InlineSuggestionUi.newContentBuilder(about)
            .setTitle(suggestion.title)
            // In its own colors.
            .setStartIcon(suggestion.mark.setTintBlendMode(BlendMode.DST))
            .setContentDescription(listOfNotNull(suggestion.title, suggestion.subtitle).joinToString(", "))
        suggestion.subtitle?.let(content::setSubtitle)
        return InlinePresentation(content.build().slice, spec, false)
    }

    companion object {
        /** `null` if the keyboard has no place for them. */
        fun of(context: Context, request: FillRequest) =
            request.inlineSuggestionsRequest?.let { Keyboard(context, it) }
    }
}
