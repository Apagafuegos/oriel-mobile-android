package com.oriel.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.oriel.app.R
import com.oriel.design.R as D
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem

/** The corner of a mark, as a part of its size. */
private const val CORNER = 0.26f
private const val INNER = 0.56f
private const val LETTER_HEIGHT = 0.66f

/** The outline of a mark, at every size. */
val MarkShape = GenericShape { size, _ ->
    addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.width * CORNER)))
}

/**
 * What an item is recognized by: the logo of its website, or its first letter, or what kind of thing it
 * is. Everything in it follows the size that it gets, so that it can grow from one screen to another.
 */
@Composable
fun ItemMark(item: ListedItem, size: Dp, modifier: Modifier = Modifier) {
    val colors = Oriel.colors
    val kind = stringResource(item.kind.label)
    val logo = remember(item.addresses, Logos.isReady) { Logos.of(item.addresses) }
    val letter = item.name.firstOrNull(Char::isLetterOrDigit)?.uppercase()
    val measurer = rememberTextMeasurer()
    val text = remember(letter) { letter?.let { measurer.measure(it, LETTER) } }
    val icon = painterResource(item.kind.icon)
    Canvas(
        modifier
            .size(size)
            .semantics { contentDescription = kind }
    ) {
        val path = logo?.path
        val isSite = item.kind == ItemKind.LOGIN && (logo != null || text != null)
        val ground = when {
            !isSite -> colors.surfaceSelected
            logo != null -> logo.color
            else -> colors.railActive
        }
        val ink = if (ground.luminance() > LIGHT) DARK_INK else Color.White
        val corner = CornerRadius(this.size.width * CORNER)
        drawRoundRect(ground, cornerRadius = corner)
        // Some brands are as light or as dark as the screen.
        if (isSite) {
            drawRoundRect(
                colors.textDefault.copy(alpha = 0.12f),
                cornerRadius = corner,
                style = Stroke(1f)
            )
        }
        when {
            !isSite -> icon(icon, colors.textBrand)
            path != null -> inner { scale(it / Logos.SIZE, Offset.Zero) { drawPath(path, ink) } }
            text != null -> letter(text, ink)
        }
    }
}

private val LETTER = TextStyle(fontSize = 40.sp, fontWeight = FontWeight.SemiBold)
private val DARK_INK = Color(0xFF0D2230)
private const val LIGHT = 0.45f

private fun DrawScope.inner(draw: DrawScope.(Float) -> Unit) {
    val length = size.width * INNER
    translate((size.width - length) / 2, (size.height - length) / 2) { draw(length) }
}

private fun DrawScope.icon(icon: Painter, color: Color) = inner {
    with(icon) { draw(Size(it, it), colorFilter = ColorFilter.tint(color)) }
}

private fun DrawScope.letter(text: TextLayoutResult, color: Color) {
    val factor = size.width * LETTER_HEIGHT / text.size.height
    translate((size.width - text.size.width * factor) / 2, (size.height - text.size.height * factor) / 2) {
        scale(factor, Offset.Zero) { drawText(text, color) }
    }
}

@get:DrawableRes
val ItemKind.icon
    get() = when (this) {
        ItemKind.LOGIN -> D.drawable.oriel_ic_item_login
        ItemKind.API_KEY -> D.drawable.oriel_ic_item_api_key
        ItemKind.PAYMENT_CARD -> D.drawable.oriel_ic_item_payment_card
        ItemKind.IDENTITY -> D.drawable.oriel_ic_item_identity
        ItemKind.SECURE_NOTE -> D.drawable.oriel_ic_item_secure_note
        ItemKind.SSH_KEY -> D.drawable.oriel_ic_item_ssh_key
        ItemKind.OTHER -> D.drawable.oriel_ic_item_custom_field
    }

private val ItemKind.label
    get() = when (this) {
        ItemKind.LOGIN -> D.string.oriel_item_type_login
        ItemKind.API_KEY -> D.string.oriel_item_type_api_key
        ItemKind.PAYMENT_CARD -> D.string.oriel_item_type_payment_card
        ItemKind.IDENTITY -> D.string.oriel_item_type_identity
        ItemKind.SECURE_NOTE -> D.string.oriel_item_type_secure_note
        ItemKind.SSH_KEY -> D.string.oriel_item_type_ssh_key
        ItemKind.OTHER -> R.string.item
    }
