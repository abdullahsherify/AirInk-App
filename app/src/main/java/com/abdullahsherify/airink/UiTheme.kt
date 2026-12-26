package com.abdullahsherify.airink

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable

/**
 * AirInk design tokens — calm, luxurious, warm black + gold to match the
 * chosen gold-A icon. Token discipline borrowed from Astryx (semantic
 * surfaces, spacing rhythm, radius scale); native Android implementation.
 */
object UiTheme {
    // Surfaces (warm charcoal, never blue)
    val bg = Color.rgb(11, 10, 8)            // #0B0A08
    val surface = Color.rgb(23, 20, 16)      // #171410
    val surfaceRaised = Color.rgb(33, 28, 21) // #211C15
    val surfaceTranslucent = Color.argb(232, 18, 15, 11)
    val border = Color.rgb(58, 50, 38)       // #3A3226

    // Accent + text
    val gold = Color.rgb(201, 162, 39)       // #C9A227
    val goldLight = Color.rgb(232, 199, 102) // #E8C766
    val onGold = Color.rgb(26, 20, 5)        // #1A1405
    val cream = Color.rgb(245, 239, 227)     // #F5EFE3
    val muted = Color.rgb(184, 172, 150)     // #B8AC96
    val rose = Color.rgb(192, 138, 138)      // dusty rose, secondary only

    // Radius scale
    const val radiusSm = 12
    const val radiusMd = 16
    const val radiusLg = 24
    const val radiusPill = 999

    private var tajawalRegular: Typeface? = null
    private var tajawalMedium: Typeface? = null
    private var tajawalBold: Typeface? = null

    private fun assetFont(context: Context, name: String, fallback: Typeface): Typeface =
        try {
            Typeface.createFromAsset(context.assets, "fonts/$name")
        } catch (_: Throwable) {
            fallback
        }

    fun arabic(context: Context): Typeface =
        tajawalRegular ?: assetFont(context, "tajawal_regular.ttf", Typeface.SANS_SERIF)
            .also { tajawalRegular = it }

    fun arabicMedium(context: Context): Typeface =
        tajawalMedium ?: assetFont(context, "tajawal_medium.ttf", Typeface.SANS_SERIF)
            .also { tajawalMedium = it }

    fun arabicBold(context: Context): Typeface =
        tajawalBold ?: assetFont(context, "tajawal_bold.ttf", Typeface.DEFAULT_BOLD)
            .also { tajawalBold = it }

    /** Georgia-style serif for Latin display text. */
    fun serif(bold: Boolean = true): Typeface =
        Typeface.create("serif", if (bold) Typeface.BOLD else Typeface.NORMAL)

    fun rounded(
        fill: Int,
        radiusDp: Int,
        density: Float,
        strokeColor: Int? = null,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusDp * density
        if (strokeColor != null) setStroke((strokeDp * density).toInt(), strokeColor)
    }
}
