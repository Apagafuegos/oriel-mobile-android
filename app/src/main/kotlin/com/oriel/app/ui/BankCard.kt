package com.oriel.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oriel.app.ui.VaultViewModel.Companion.mainPath
import com.oriel.design.OrielTokens
import com.oriel.design.OrielTokens.Space
import com.oriel.vault.ItemKind

/** A payment card as it looks in a wallet. The fields below it say the same to screen readers. */
@Composable
fun BankCard(shown: VaultViewModel.Shown) = Box(
    Modifier.fillMaxWidth(),
    contentAlignment = Alignment.Center
) {
    val detail = shown.detail
    fun field(name: String) = detail.fields.find { it.path == "/data/payment_card/$name" }?.value
    val number = shown.revealed[ItemKind.PAYMENT_CARD.mainPath]
    val hidden =
        "•••• •••• •••• " + (detail.item.subtitle?.substringAfter('*', "")?.ifEmpty { null } ?: "••••")
    val shape = RoundedCornerShape(OrielTokens.Radius.xl)
    // A drawing. Its text is as large as the card, not as large as the rest.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        OnRail {
            Box(
                Modifier
                    .widthIn(max = 380.dp)
                    .aspectRatio(CARD)
                    .clip(shape)
                    .background(OrielTokens.light.brandAnchor)
                    .border(OrielTokens.Stroke.thin, Oriel.colors.borderControl.copy(alpha = 0.3f), shape)
                    .clearAndSetSemantics {}
            ) {
                WindowMark(
                    360.dp,
                    Modifier
                        .align(Alignment.Center)
                        .requiredWidth(460.dp)
                        .alpha(0.07f)
                )
                Column(
                    verticalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(Space.x5)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = field("brand").orEmpty(),
                            style = OrielTokens.Typography.title.toTextStyle(),
                            modifier = Modifier.weight(1f)
                        )
                        WindowMark(28.dp)
                    }
                    Crossfade(number, animationSpec = Motion.small(), label = "number") {
                        BasicText(
                            text = it?.let(::grouped) ?: hidden,
                            style = OrielTokens.Typography.secretLarge.toTextStyle()
                                .copy(fontFamily = Oriel.mono, color = Oriel.colors.textDefault),
                            maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 21.sp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.x4)) {
                        Text(
                            text = field("cardholder_name").orEmpty(),
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        val expiry = listOfNotNull(field("exp_month"), field("exp_year")?.takeLast(2))
                        Text(expiry.joinToString("/"), fontFamily = Oriel.mono)
                    }
                }
            }
        }
    }
}

/** As on the cards themselves: `4111 1111 1111 1111`, `3782 822463 10005`. */
internal fun grouped(number: String): String {
    val digits = number.filterNot { it == ' ' || it == '-' }
    if (digits.length == AMEX.sum()) {
        val (first, second) = AMEX
        return listOf(digits.take(first), digits.drop(first).take(second), digits.drop(first + second))
            .joinToString(" ")
    }
    return digits.chunked(GROUP).joinToString(" ")
}

private const val GROUP = 4
private val AMEX = listOf(4, 6, 5)
private const val CARD = 1.586f
