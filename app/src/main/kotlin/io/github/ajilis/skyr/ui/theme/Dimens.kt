package io.github.ajilis.skyr.ui.theme

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Skyr's sizes, as docs/design-system/MASTER.md sets them. Spacing stays on the 4 dp grid (4, 8, 12, 16, 24, 32), and
 * literal values in the screens keep to it; these are the sizes that have a name.
 */
object Dimens {
    /** an icon beside small text, decorative (the date line's pencil) */
    val IconSmall = 16.dp
    /** every other icon: Icon()'s own size */
    val Icon = 24.dp
    /** the smallest thing a finger touches, Android's minimum */
    val TouchTarget = 48.dp
    /** the widest a screen's content gets: a readable line on tablets and in landscape, centred beyond */
    val ReadingWidth = 640.dp
}

/** at most [Dimens.ReadingWidth] wide, centred in the width there is: phones don't change, tablets and landscape do */
fun Modifier.readingWidth(): Modifier = wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = Dimens.ReadingWidth).fillMaxWidth()
