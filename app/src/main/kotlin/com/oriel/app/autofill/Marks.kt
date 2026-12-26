package com.oriel.app.autofill

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Icon
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.oriel.app.R
import com.oriel.app.ui.Logos
import com.oriel.app.ui.MarkSizes
import com.oriel.app.ui.icon
import com.oriel.vault.ItemKind
import com.oriel.vault.ListedItem

/** The same marks as in the app, for what the system draws. */
class Marks(private val context: Context) {
    private val size = (SIZE_DP * context.resources.displayMetrics.density).toInt()

    fun of(item: ListedItem): Icon {
        Logos.loadNow(context.assets)
        val logo = Logos.of(item.addresses)?.takeIf { item.kind == ItemKind.LOGIN }
        val letter = item.name.firstOrNull(Char::isLetterOrDigit)?.uppercase()
        val ground = logo?.color
        val ink = if (ground != null && ground.luminance() > MarkSizes.LIGHT) DARK_INK else WHITE
        return drawn(ground?.toArgb() ?: context.getColor(R.color.logo_ground)) { canvas ->
            val path = logo?.path
            when {
                path != null -> canvas.withTranslation(inset, inset) {
                    scale(inner / Logos.SIZE, inner / Logos.SIZE)
                    drawPath(path.asAndroidPath(), paint(ink))
                }

                item.kind == ItemKind.LOGIN && letter != null -> letter(canvas, letter, ink)

                else -> icon(canvas, item.kind.icon, ink)
            }
        }
    }

    fun of(@DrawableRes drawable: Int, @ColorRes ground: Int = R.color.logo_ground): Icon =
        drawn(context.getColor(ground)) { icon(it, drawable, WHITE) }

    private val inner = size * MarkSizes.INNER
    private val inset = (size - inner) / 2

    private fun drawn(ground: Int, draw: (Canvas) -> Unit): Icon {
        val picture = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val corner = size * MarkSizes.CORNER
        canvas.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), corner, corner, paint(ground))
        draw(canvas)
        return Icon.createWithBitmap(picture)
    }

    private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }

    private fun letter(canvas: Canvas, letter: String, ink: Int) {
        val paint = paint(ink)
        paint.textSize = size / 2f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textAlign = Paint.Align.CENTER
        val bounds = Rect().also { paint.getTextBounds(letter, 0, letter.length, it) }
        canvas.drawText(letter, size / 2f, size / 2f - bounds.exactCenterY(), paint)
    }

    private fun icon(canvas: Canvas, @DrawableRes drawable: Int, ink: Int) {
        val icon = checkNotNull(ContextCompat.getDrawable(context, drawable)).mutate()
        icon.setTint(ink)
        val edge = inset.toInt()
        icon.setBounds(edge, edge, size - edge, size - edge)
        icon.draw(canvas)
    }

    private companion object {
        const val SIZE_DP = 40
        const val WHITE = android.graphics.Color.WHITE
        val DARK_INK = android.graphics.Color.rgb(0x0D, 0x22, 0x30)
    }
}
