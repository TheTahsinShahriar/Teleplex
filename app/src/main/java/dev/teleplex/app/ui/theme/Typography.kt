package dev.teleplex.app.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Typography
import dev.teleplex.app.R

/** Google Sans Flex, with Hind Siliguri for Bengali letters and Noto Serif Bengali for Bengali digits. See tools/build_fonts.py. */
val TeleplexSans: FontFamily = FontFamily(
    Font(R.font.teleplex_sans_medium, FontWeight.Medium),
    Font(R.font.teleplex_sans_semibold, FontWeight.SemiBold),
    Font(R.font.teleplex_sans_bold, FontWeight.Bold),
)

private fun style(size: Int, line: Int, weight: FontWeight) =
    TextStyle(fontFamily = TeleplexSans, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

/** A TV is 960 x 540 dp, so these sizes read large even though the numbers look like a phone's. */
val TeleplexTypography = Typography(
    headlineLarge = style(36, 42, FontWeight.Bold),
    headlineMedium = style(28, 34, FontWeight.Bold),
    titleLarge = style(21, 27, FontWeight.SemiBold),
    titleMedium = style(17, 22, FontWeight.SemiBold),
    titleSmall = style(15, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 23, FontWeight.Medium),
    bodyMedium = style(14, 20, FontWeight.Medium),
    bodySmall = style(12, 16, FontWeight.SemiBold),
    labelLarge = style(15, 20, FontWeight.SemiBold),
    labelMedium = style(13, 17, FontWeight.SemiBold),
    labelSmall = style(12, 16, FontWeight.SemiBold),
)
