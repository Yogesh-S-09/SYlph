package com.msy.sylph.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal val SylphTypography = Typography()

/** Spaced capitals used for the "SYLPH" wordmark. */
val WordmarkTextStyle = TextStyle(
    fontWeight = FontWeight.Medium,
    fontSize = 28.sp,
    letterSpacing = 10.sp,
)
