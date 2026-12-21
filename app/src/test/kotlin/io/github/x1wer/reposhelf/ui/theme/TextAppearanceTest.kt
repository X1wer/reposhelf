// SPDX-FileCopyrightText: 2026 RepoShelf contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.x1wer.reposhelf.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import io.github.x1wer.reposhelf.ui.common.TextSize
import io.github.x1wer.reposhelf.ui.common.TextWeight
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A szövegméret és -vastagság (D-153) számítása. */
class TextAppearanceTest {

    @Test
    fun normalWeight_keepsTheMaterialTypography() {
        val base = Typography()
        assertSame(base, weightedTypography(TextWeight.NORMAL, base))
    }

    @Test
    fun boldWeight_makesEveryStyleAtLeastBold_andNeverThinner() {
        val bold = weightedTypography(TextWeight.BOLD)
        val styles = listOf(
            bold.displayLarge, bold.headlineSmall, bold.titleLarge, bold.titleMedium, bold.titleSmall,
            bold.bodyLarge, bold.bodyMedium, bold.bodySmall, bold.labelLarge, bold.labelMedium, bold.labelSmall,
        )
        assertTrue(styles.all { (it.fontWeight ?: FontWeight.Normal) >= FontWeight.Bold })
        val semi = weightedTypography(TextWeight.SEMIBOLD)
        assertEquals(FontWeight.SemiBold, semi.bodyLarge.fontWeight)
        // A sorközök és méretek nem változnak, csak a vastagság.
        assertEquals(Typography().bodyLarge.fontSize, semi.bodyLarge.fontSize)
    }

    @Test
    fun textSize_multipliesTheSystemScale_withAnUpperLimit() {
        assertEquals(1.0f, combinedFontScale(1.0f, TextSize.NORMAL))
        assertEquals(1.5f, combinedFontScale(1.0f, TextSize.LARGEST))
        assertEquals(2.6f, combinedFontScale(1.3f, TextSize.MAXIMUM), 0.0001f)
        // 2,0 × 2,0 = 4,0 → a felső korlát.
        assertEquals(MAX_COMBINED_FONT_SCALE, combinedFontScale(2.0f, TextSize.MAXIMUM))
    }
}
