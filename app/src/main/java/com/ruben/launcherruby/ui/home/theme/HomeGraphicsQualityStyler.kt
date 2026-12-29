package com.ruben.launcherruby.ui.home.theme

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.ImageViewCompat
import androidx.constraintlayout.widget.ConstraintLayout
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ContrastMath
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import com.ruben.launcherruby.ui.views.CircularGaugeView
import com.ruben.launcherruby.ui.views.SafeRouteView

/** Applies the optional matte finish to dashboard surfaces outside render/update loops. */
internal object HomeGraphicsQualityStyler {
    private const val QUALITY_ENHANCED = "enhanced"
    private const val RIM_ALPHA = 0x30
    private const val ENHANCED_RIM_ALPHA = 0x42
    private const val ENTRY_FEEDBACK_DURATION_MS = 160L
    private var cachedInterBold: Typeface? = null

    private data class SurfaceStyle(
        val dashboard: String,
        val enhanced: Boolean,
        val minimal: Boolean,
        val accent: Int,
        val artworkAccent: Boolean,
        val opaqueMusicBackdrop: Boolean,
        val primary: Int?,
        val secondary: Int?
    )

    private data class MinimalSurfaces(
        val base: Int,
        val stroke: Int,
        val isLight: Boolean,
        val contrastSurface: Int,
        val contrastStroke: Int
    )

    private data class MinimalTextStyle(
        val original: ColorStateList,
        var appliedColor: Int? = null
    )

    fun apply(
        root: View,
        dashboardType: String,
        quality: String?,
        accentColor: Int,
        artworkAccentColor: Int? = null,
        artworkVibrantColor: Int? = null,
        artworkAccentViews: List<View> = emptyList(),
        allowEntryFeedback: Boolean,
        primaryColor: Int? = null,
        secondaryColor: Int? = null,
        resolvedAccents: HomeArtworkAccentPolicy.ResolvedAccents? = null
    ) {
        val enhanced = quality == QUALITY_ENHANCED
        val artworkAccentApplied = enhanced && artworkAccentColor != null
        val accents = resolvedAccents ?: if (enhanced) {
            HomeArtworkAccentPolicy.resolveBundle(
                dominantColor = artworkAccentColor,
                vibrantColor = artworkVibrantColor,
                themeAccent = accentColor
            )
        } else {
            HomeArtworkAccentPolicy.ResolvedAccents(
                surface = accentColor,
                decorativeText = accentColor,
                homeButton = accentColor
            )
        }
        val surfaceAccent = accents.surface
        val decorativeAccent = if (artworkAccentApplied) accents.decorativeText else accentColor
        ThemeManager.applyAccentColor(artworkAccentViews, decorativeAccent)
        val btnHome = root.findViewById<View>(R.id.btnHome)
        ThemeManager.applyAccentToView(btnHome, accents.homeButton)
        if (btnHome is ImageView) {
            val iconColor = if (ContrastMath.contrastRatio(Color.WHITE, accents.homeButton) >= 4.5) {
                Color.WHITE
            } else {
                0xFF111111.toInt()
            }
            ImageViewCompat.setImageTintList(btnHome, ColorStateList.valueOf(iconColor))
        }
        val opaqueMusicBackdrop = dashboardType == "card" &&
            root.findViewById<View>(R.id.musicAnimatedBackground)?.visibility == View.VISIBLE
        val minimal = (dashboardType == "classic" || dashboardType == "card" || dashboardType == "performance") &&
            quality == "minimal"
        val style = SurfaceStyle(dashboardType, enhanced, minimal, surfaceAccent, artworkAccentApplied, opaqueMusicBackdrop, primaryColor, secondaryColor)
        if (root.getTag(R.id.tag_home_surface_style) != style) {
            when (dashboardType) {
                "classic" -> styleClassic(root, style, decorativeAccent)
                "card" -> styleCard(root, style, decorativeAccent)
                "performance" -> stylePerformance(root, style, decorativeAccent)
            }
            root.setTag(R.id.tag_home_surface_style, style)
        }
        applyEntryFeedback(root, dashboardType, enhanced && allowEntryFeedback)
    }

    private fun styleClassic(root: View, style: SurfaceStyle, decorativeAccent: Int) {
        val enhanced = style.enhanced
        val minimal = style.minimal
        val accentColor = style.accent
        val artworkAccentApplied = style.artworkAccent
        val primaryColor = style.primary
        val secondaryColor = style.secondary
        val mainSurface = root.findViewById<View>(R.id.classicMainSurface)
        val minimalBackground = primaryColor ?: PANEL_BOTTOM_BASE
        val minimalSecondary = secondaryColor ?: ColorUtils.blendARGB(minimalBackground, Color.BLACK, 0.25f)
        if (minimal) {
            mainSurface?.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(minimalBackground, minimalSecondary)
            ).apply { cornerRadius = root.resources.getDimension(R.dimen.classic_surface_radius) }
        } else if (enhanced) {
            val darkAccent = ColorUtils.blendARGB(PANEL_BOTTOM_BASE, accentColor, 0.06f)
            val darkerAccent = PANEL_BOTTOM_BASE
            mainSurface?.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(darkAccent, darkerAccent)
            ).apply { cornerRadius = root.resources.getDimension(R.dimen.classic_surface_radius) }
        } else {
            mainSurface?.setBackgroundResource(R.drawable.bg_classic_main_surface)
        }
        val clock = root.findViewById<TextView>(R.id.txtClockMap)
        styleClock(clock, enhanced)
        val isLightMinimal = minimal && ThemeManager.isLightColor(minimalBackground)
        val minimalText = if (ContrastMath.contrastRatio(Color.WHITE, minimalBackground) >=
            ContrastMath.contrastRatio(Color.BLACK, minimalBackground)) Color.WHITE else Color.BLACK
        val cardPrimaryText = if (isLightMinimal) 0xFF14181F.toInt()
            else ContextCompat.getColor(root.context, R.color.classic_text_primary)
        val cardSecondaryText = if (isLightMinimal) 0xFF4A5568.toInt()
            else ContextCompat.getColor(root.context, R.color.classic_text_secondary)
        for (id in CLASSIC_PRIMARY_TEXTS) {
            root.findViewById<TextView>(id)?.setTextColor(cardPrimaryText)
        }
        for (id in CLASSIC_SECONDARY_TEXTS) {
            root.findViewById<TextView>(id)?.setTextColor(cardSecondaryText)
        }
        val dividerColor = if (isLightMinimal) 0x24000000 else 0x26FFFFFF
        root.findViewById<View>(R.id.classicVehicleDivider)?.setBackgroundColor(dividerColor)
        root.findViewById<View>(R.id.classicQuickStatusDivider)?.setBackgroundColor(dividerColor)
        root.findViewById<SafeRouteView>(R.id.safeRouteViewClassic)?.setLightSurface(isLightMinimal)
        root.findViewById<com.ruben.launcherruby.ui.views.AngularTachoView>(R.id.classicObdTacho)?.setLightSurface(isLightMinimal)
        clock?.setTextColor(
            if (minimal) minimalText else if (enhanced && artworkAccentApplied) decorativeAccent else accentColor
        )
        clock?.gravity = Gravity.CENTER
        root.findViewById<View>(R.id.txtThermalWarningGlobal)?.let { warning ->
            val params = warning.layoutParams as? ConstraintLayout.LayoutParams
            if (params != null) {
                val targetStart = if (enhanced) ConstraintLayout.LayoutParams.PARENT_ID
                    else ConstraintLayout.LayoutParams.UNSET
                val targetEnd = if (enhanced) ConstraintLayout.LayoutParams.UNSET
                    else ConstraintLayout.LayoutParams.PARENT_ID
                if (params.startToStart != targetStart || params.endToEnd != targetEnd) {
                    params.startToStart = targetStart
                    params.endToEnd = targetEnd
                    warning.layoutParams = params
                }
            }
        }
        styleClassicDock(root, enhanced, accentColor)
        hideGlassOverlays(root, CLASSIC_GLASS_OVERLAYS)
        val standardCardBg = ContextCompat.getColor(root.context, R.color.classic_card)
        val standardSpeedBg = ContextCompat.getColor(root.context, R.color.classic_card_alt)
        val enhancedCardBg = ColorUtils.blendARGB(CLASSIC_CARD_ENHANCED_BASE, accentColor, 0.07f)
        // Pre-blend card surfaces opaque over minimalBackground so PowerVR TBDR avoids alpha-blended overdraw.
        val minimalCardBg = ColorUtils.compositeColors(
            if (isLightMinimal) {
                withAlpha(
                    if (ColorUtils.calculateLuminance(minimalBackground) > 0.9) {
                        ColorUtils.blendARGB(minimalBackground, Color.BLACK, 0.04f)
                    } else Color.WHITE,
                    0xCC
                )
            } else {
                withAlpha(ColorUtils.blendARGB(minimalBackground, Color.WHITE, 0.04f), 0xB8)
            },
            minimalBackground
        )
        val minimalMusicCardBg = if (isLightMinimal) {
            ColorUtils.compositeColors(
                withAlpha(ColorUtils.blendARGB(0xFF1B2230.toInt(), accentColor, 0.06f), 0xE6),
                minimalBackground
            )
        } else {
            minimalCardBg
        }
        val minimalCardStroke = if (isLightMinimal) withAlpha(Color.BLACK, 0x18) else withAlpha(Color.WHITE, 0x1A)
        for (id in CLASSIC_CARDS) {
            val card = root.findViewById<MaterialCardView>(id) ?: continue
            card.strokeWidth = if (enhanced || minimal) dp(root, 1f) else 0
            card.setStrokeColor(
                ColorStateList.valueOf(
                    when {
                        minimal -> minimalCardStroke
                        enhanced -> enhancedRimColor(accentColor)
                        else -> Color.TRANSPARENT
                    }
                )
            )
            card.setCardBackgroundColor(
                when {
                    minimal -> if (id == R.id.classicMusicCard) minimalMusicCardBg else minimalCardBg
                    enhanced -> enhancedCardBg
                    id == R.id.classicSpeedCard -> standardSpeedBg
                    else -> standardCardBg
                }
            )
        }
    }

    private fun styleCard(root: View, style: SurfaceStyle, decorativeAccent: Int) {
        val enhanced = style.enhanced
        val minimal = style.minimal
        val accentColor = style.accent
        val artworkAccentApplied = style.artworkAccent
        val minimalSurfaces = minimalSurfaces(style.primary, style.secondary)
        val minimalBase = minimalSurfaces.base
        val minimalStroke = minimalSurfaces.stroke
        val instrumentSurface = if (minimal) minimalSurfaces.contrastSurface else minimalBase
        val instrumentStroke = if (minimal) minimalSurfaces.contrastStroke else minimalStroke
        root.findViewById<MaterialCardView>(R.id.mapContainer)
            ?.takeIf { it.tag != "freeform_hidden" }
            ?.setCardBackgroundColor(if (minimal) minimalBase else CARD_MAP_BASE)
        // The RPM card fill follows album art; its telemetry stroke remains state-owned.
        root.findViewById<MaterialCardView>(R.id.rpmWidget)?.setCardBackgroundColor(
            if (minimal) instrumentSurface else HomeArtworkAccentPolicy.rpmSurfaceColor(
                accentColor.takeIf { enhanced && artworkAccentApplied }
            )
        )
        styleCardRim(root.findViewById(R.id.rpmWidget), enhanced, minimal, instrumentStroke, accentColor)
        // Weather fill belongs to HomeActivity's weather-state renderer.
        hideGlassOverlays(root, CARD_GLASS_OVERLAYS)
        val clock = root.findViewById<TextView>(R.id.txtClockStrip)
        styleClock(clock, enhanced)
        clock?.setTextColor(if (artworkAccentApplied) decorativeAccent else Color.WHITE)
        // Keep the capped music palette opaque, including over custom wallpaper.
        root.findViewById<View>(R.id.musicAnimatedBackground)?.alpha = 1f
        root.findViewById<com.ruben.launcherruby.ui.views.AnimatedGradientView>(R.id.phoneAnimatedBackground)?.apply {
            alpha = 1f
            setColorIntensity(if (enhanced) MEDIA_BACKGROUND_ALPHA else 1f)
        }
        root.findViewById<MaterialCardView>(R.id.mapContainer)
            ?.takeIf { it.tag != "freeform_hidden" }
            ?.let {
                styleCardRim(it, enhanced, minimal, minimalStroke, accentColor)
            }
        styleCardRim(root.findViewById(R.id.weatherWidget), enhanced, minimal, instrumentStroke, accentColor)
        root.findViewById<MaterialCardView>(R.id.musicWidget)?.let { card ->
            val opaqueAnimatedBackdrop = style.opaqueMusicBackdrop
            styleCardRim(card, enhanced, minimal, instrumentStroke, accentColor)
            card.setCardBackgroundColor(
                when {
                    opaqueAnimatedBackdrop -> Color.TRANSPARENT
                    enhanced -> ColorUtils.blendARGB(CLASSIC_CARD_ENHANCED_BASE, accentColor, 0.04f)
                    minimal -> instrumentSurface
                    else -> ContextCompat.getColor(root.context, R.color.classic_card)
                }
            )
        }
        styleCardSurface(
            root.findViewById(R.id.phoneWidget), enhanced, accentColor, minimal, instrumentSurface, instrumentStroke
        )
        applyMinimalTextContrast(
            root.findViewById(R.id.cardMapDisabledMessage),
            minimal && minimalSurfaces.isLight,
            minimalBase
        )
        root.findViewById<SafeRouteView>(R.id.safeRouteViewCard)?.setLightSurface(false)
        styleBottomDock(root, enhanced, accentColor, minimal, instrumentSurface)
    }

    private fun styleCardRim(
        card: MaterialCardView?,
        enhanced: Boolean,
        minimal: Boolean,
        minimalStroke: Int,
        accentColor: Int
    ) {
        card?.strokeWidth = dp(card, 1f)
        card?.setStrokeColor(
            ColorStateList.valueOf(
                when {
                    minimal -> minimalStroke
                    enhanced -> enhancedRimColor(accentColor)
                    else -> CARD_STANDARD_STROKE_COLOR
                }
            )
        )
    }

    private fun styleCardSurface(
        card: MaterialCardView?,
        enhanced: Boolean,
        accentColor: Int,
        minimal: Boolean,
        minimalSurface: Int,
        minimalStroke: Int
    ) {
        card ?: return
        styleCardRim(card, enhanced, minimal, minimalStroke, accentColor)
        card.setCardBackgroundColor(
            ColorStateList.valueOf(
                when {
                    minimal -> minimalSurface
                    enhanced -> ColorUtils.blendARGB(PANEL_BOTTOM_BASE, accentColor, 0.03f)
                    else -> Color.TRANSPARENT
                }
            )
        )
    }

    private fun stylePerformance(root: View, style: SurfaceStyle, decorativeAccent: Int) {
        val enhanced = style.enhanced
        val minimal = style.minimal
        val accentColor = style.accent
        val artworkAccentApplied = style.artworkAccent
        val clock = root.findViewById<TextView>(R.id.txtWeatherTimeCruise)
        styleClock(clock, enhanced)
        clock?.setTextColor(if (artworkAccentApplied) decorativeAccent else Color.WHITE)
        root.findViewById<AnimatedGradientView>(R.id.animatedBackground)?.apply {
            setColores(
                ColorUtils.blendARGB(PERFORMANCE_BACKGROUND_TOP, accentColor, PERFORMANCE_BACKGROUND_ACCENT_BLEND),
                ColorUtils.blendARGB(PERFORMANCE_BACKGROUND_BOTTOM, accentColor, PERFORMANCE_BACKGROUND_ACCENT_BLEND / 2f)
            )
            setColorIntensity(if (enhanced) PERFORMANCE_BACKGROUND_INTENSITY else 1f)
        }
        val panelRadius = root.resources.getDimension(R.dimen.classic_card_radius)
        val panelStroke = dp(root, PERFORMANCE_STROKE_WIDTH_DP)
        val panelStrokeColor = enhancedRimColor(accentColor)
        val surfaces = minimalSurfaces(style.primary, style.secondary)
        val minimalSurface = surfaces.base
        val minimalStroke = surfaces.stroke
        for (id in PERFORMANCE_PANEL_BACKGROUNDS) {
            val panel = root.findViewById<View>(id) ?: continue
            if (minimal) {
                val darkContrastSurface = surfaces.isLight && id in PERFORMANCE_DARK_CONTRAST_PANELS
                val panelSurface = if (darkContrastSurface) surfaces.contrastSurface else minimalSurface
                panel.background = GradientDrawable().apply {
                    setColor(panelSurface)
                    cornerRadius = panelRadius
                    setStroke(panelStroke, if (darkContrastSurface) surfaces.contrastStroke else minimalStroke)
                }
            } else if (enhanced) {
                panel.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        withAlpha(ColorUtils.blendARGB(PANEL_TOP_BASE, accentColor, 0.08f), 0xFF),
                        withAlpha(ColorUtils.blendARGB(PANEL_BOTTOM_BASE, accentColor, 0.04f), 0xFF)
                    )
                ).apply {
                    cornerRadius = panelRadius
                    setStroke(panelStroke, panelStrokeColor)
                }
            } else {
                panel.setBackgroundResource(R.drawable.bg_card_tacho)
            }
            applyMinimalTextContrast(
                panel,
                minimal && surfaces.isLight && id !in PERFORMANCE_DARK_CONTRAST_PANELS,
                minimalSurface
            )
        }
        root.findViewById<SafeRouteView>(R.id.safeRouteViewPerformance)?.setLightSurface(minimal && surfaces.isLight)
        for (id in PERFORMANCE_GAUGES) {
            root.findViewById<CircularGaugeView>(id)?.setPresentationAccentColor(accentColor.takeIf { minimal })
        }
        styleBottomDock(root, enhanced, accentColor, minimal, surfaces.contrastSurface)
    }

    private fun styleClassicDock(root: View, enhanced: Boolean, accentColor: Int) {
        val dock = root.findViewById<View>(R.id.classicVerticalDock) ?: return
        if (!enhanced) {
            dock.setBackgroundResource(R.drawable.bg_classic_dock_rail)
            return
        }
        val darkAccent = ColorUtils.blendARGB(PANEL_BOTTOM_BASE, accentColor, 0.06f)
        val darkerAccent = PANEL_BOTTOM_BASE
        val surfaceRadius = root.resources.getDimension(R.dimen.classic_surface_radius)
        dock.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(darkAccent, darkerAccent)
        ).apply {
            cornerRadii = floatArrayOf(
                0f, 0f,
                surfaceRadius, surfaceRadius,
                surfaceRadius, surfaceRadius,
                0f, 0f
            )
            setStroke(dp(root, 1f), enhancedRimColor(accentColor))
        }
    }

    private fun styleBottomDock(
        root: View,
        enhanced: Boolean,
        accentColor: Int,
        minimal: Boolean = false,
        minimalSurface: Int = PANEL_BOTTOM_BASE
    ) {
        val dock = root.findViewById<MaterialCardView>(R.id.bottomDockSurface) ?: return
        if (minimal) {
            dock.setCardBackgroundColor(ColorStateList.valueOf(minimalSurface))
            dock.strokeWidth = dp(root, 1f)
            dock.setStrokeColor(ColorStateList.valueOf(withAlpha(Color.WHITE, MINIMAL_CARD_STROKE_ALPHA)))
        } else if (enhanced) {
            val darkAccent = ColorUtils.blendARGB(PANEL_BOTTOM_BASE, accentColor, 0.06f)
            dock.setCardBackgroundColor(
                ColorStateList.valueOf(withAlpha(darkAccent, 0xFF))
            )
            dock.strokeWidth = dp(root, 1f)
            dock.setStrokeColor(ColorStateList.valueOf(enhancedRimColor(accentColor)))
        } else {
            dock.setCardBackgroundColor(ColorStateList.valueOf(BOTTOM_DOCK_STANDARD_BACKGROUND))
            dock.strokeWidth = dp(root, 1f)
            dock.setStrokeColor(ColorStateList.valueOf(BOTTOM_DOCK_STANDARD_STROKE))
        }
    }

    private fun styleClock(clock: TextView?, enhanced: Boolean) {
        clock ?: return
        clock.typeface = if (enhanced) {
            cachedInterBold
                ?: ResourcesCompat.getFont(clock.context.applicationContext, R.font.inter_bold)
                    ?.also { cachedInterBold = it }
                ?: Typeface.create("sans-serif", Typeface.BOLD)
        } else {
            com.ruben.launcherruby.ui.common.UiTypography.condensedBold
        }
        clock.letterSpacing = if (enhanced) CLOCK_LETTER_SPACING else 0f
        clock.gravity = Gravity.CENTER
    }

    private fun applyEntryFeedback(root: View, dashboardType: String, enabled: Boolean) {
        if (!enabled) return
        val ids = secondaryCards(dashboardType)
        for (id in ids) {
            val view = root.findViewById<View>(id) ?: continue
            if (view.visibility == View.VISIBLE) {
                view.alpha = ENTRY_START_ALPHA
                view.animate()
                    .alpha(1f)
                    .setDuration(ENTRY_FEEDBACK_DURATION_MS)
                    .start()
            }
        }
    }

    fun cancelEntryFeedback(root: View, dashboardType: String) {
        for (id in secondaryCards(dashboardType)) {
            root.findViewById<View>(id)?.let {
                it.animate().cancel()
                it.alpha = 1f
            }
        }
    }

    private fun secondaryCards(dashboardType: String): IntArray = when (dashboardType) {
        "classic" -> CLASSIC_SECONDARY_CARDS
        "card" -> CARD_SECONDARY_CARDS
        "performance" -> PERFORMANCE_SECONDARY_CARDS
        else -> intArrayOf()
    }

    private fun enhancedRimColor(accentColor: Int): Int =
        withAlpha(ColorUtils.blendARGB(Color.WHITE, accentColor, 0.35f), ENHANCED_RIM_ALPHA)

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

    private fun minimalSurfaces(primary: Int?, secondary: Int?): MinimalSurfaces {
        val themePrimary = primary ?: PANEL_BOTTOM_BASE
        val themeSecondary = secondary ?: themePrimary
        val isLight = ThemeManager.isLightColor(themePrimary)
        return if (isLight) {
            val base = ColorUtils.blendARGB(themePrimary, themeSecondary, MINIMAL_LIGHT_BASE_BLEND)
            MinimalSurfaces(
                base = base,
                stroke = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(base, Color.BLACK, 0.2f), MINIMAL_LIGHT_STROKE_ALPHA),
                isLight = true,
                contrastSurface = minimalDarkDockSurface(primary),
                contrastStroke = withAlpha(Color.WHITE, MINIMAL_CARD_STROKE_ALPHA)
            )
        } else {
            val base = ColorUtils.blendARGB(PANEL_BOTTOM_BASE, themePrimary, MINIMAL_THEME_TINT)
            val stroke = withAlpha(Color.WHITE, MINIMAL_CARD_STROKE_ALPHA)
            MinimalSurfaces(
                base = base,
                stroke = stroke,
                isLight = false,
                contrastSurface = base,
                contrastStroke = stroke
            )
        }
    }

    private fun minimalDarkDockSurface(primary: Int?): Int =
        ColorUtils.blendARGB(PANEL_BOTTOM_BASE, primary ?: PANEL_BOTTOM_BASE, MINIMAL_THEME_TINT)

    private fun applyMinimalTextContrast(view: View?, enabled: Boolean, surfaceColor: Int) {
        view ?: return
        if (view is TextView) {
            var style = view.getTag(R.id.tag_home_minimal_text_style) as? MinimalTextStyle
            if (style == null && !view.textColors.isStateful && isNeutralTextColor(view.textColors.defaultColor)) {
                style = MinimalTextStyle(view.textColors)
                view.setTag(R.id.tag_home_minimal_text_style, style)
            }
            style?.let { textStyle ->
                val originalColor = textStyle.original.defaultColor
                if (!isNeutralTextColor(originalColor)) return
                val currentColor = view.currentTextColor
                if (enabled && (currentColor == originalColor || currentColor == textStyle.appliedColor)) {
                    val emphasis = if (Color.alpha(originalColor) < MINIMAL_SECONDARY_TEXT_ALPHA) {
                        MINIMAL_SECONDARY_TEXT_BLEND
                    } else {
                        MINIMAL_PRIMARY_TEXT_BLEND
                    }
                    val styledColor = ColorUtils.blendARGB(surfaceColor, Color.BLACK, emphasis)
                    view.setTextColor(styledColor)
                    textStyle.appliedColor = styledColor
                } else if (!enabled) {
                    if (textStyle.appliedColor == currentColor) view.setTextColor(textStyle.original)
                    if (textStyle.appliedColor == currentColor || currentColor == originalColor) {
                        textStyle.appliedColor = null
                    }
                }
            }
            return
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                applyMinimalTextContrast(view.getChildAt(index), enabled, surfaceColor)
            }
        }
    }

    private fun isNeutralTextColor(color: Int): Boolean {
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        return maxOf(red, green, blue) - minOf(red, green, blue) <= MINIMAL_NEUTRAL_TEXT_SPREAD &&
            (red + green + blue) / 3 >= MINIMAL_NEUTRAL_TEXT_MIN
    }

    private fun hideGlassOverlays(root: View, ids: IntArray) {
        for (id in ids) root.findViewById<View>(id)?.visibility = View.GONE
    }

    private fun dp(root: View, value: Float): Int =
        (value * root.resources.displayMetrics.density + 0.5f).toInt()

    private const val PERFORMANCE_STROKE_WIDTH_DP = 1f
    private const val PERFORMANCE_BACKGROUND_INTENSITY = 0.85f
    private const val PERFORMANCE_BACKGROUND_ACCENT_BLEND = 0.20f
    private const val MEDIA_BACKGROUND_ALPHA = 0.18f
    private const val CLOCK_LETTER_SPACING = 0.025f
    private const val ENTRY_START_ALPHA = 0.94f
    private const val CARD_STANDARD_STROKE_COLOR = 0x24FFFFFF
    private const val MINIMAL_CARD_STROKE_ALPHA = 0x16
    private const val MINIMAL_THEME_TINT = 0.08f
    private const val MINIMAL_LIGHT_BASE_BLEND = 0.28f
    private const val MINIMAL_LIGHT_STROKE_ALPHA = 0x38
    private const val MINIMAL_PRIMARY_TEXT_BLEND = 0.88f
    private const val MINIMAL_SECONDARY_TEXT_BLEND = 0.62f
    private const val MINIMAL_SECONDARY_TEXT_ALPHA = 0xE0
    private const val MINIMAL_NEUTRAL_TEXT_SPREAD = 14
    private const val MINIMAL_NEUTRAL_TEXT_MIN = 128
    private const val CARD_MAP_BASE = 0xFF111111.toInt()
    private const val CLASSIC_CARD_ENHANCED_BASE = 0xFF23252A.toInt()
    private const val PANEL_TOP_BASE = 0xFF202023.toInt()
    private const val PANEL_BOTTOM_BASE = 0xFF10151D.toInt()
    private const val PERFORMANCE_BACKGROUND_TOP = 0xFF121920.toInt()
    private const val PERFORMANCE_BACKGROUND_BOTTOM = 0xFF0B1117.toInt()
    private const val BOTTOM_DOCK_STANDARD_BACKGROUND = 0xCC111111.toInt()
    private const val BOTTOM_DOCK_STANDARD_STROKE = 0x24FFFFFF

    private val CLASSIC_CARDS = intArrayOf(
        R.id.classicMusicCard,
        R.id.classicSpeedCard,
        R.id.classicVolumeCard,
        R.id.classicConnectivityCard,
        R.id.classicWeatherCard,
        R.id.classicSafeRouteCard
    )

    private val CLASSIC_PRIMARY_TEXTS = intArrayOf(
        R.id.txtMinimalSpeed, R.id.txtClassicObdSpeed, R.id.txtClassicObdGear, R.id.txtClassicObdRpm, R.id.txtWeatherTemperature, R.id.txtClassicHvac,
        R.id.txtBluetoothTitle, R.id.txtWifiTitle, R.id.txtGpsTitle,
        R.id.txtClassicRange, R.id.txtClassicConsumption, R.id.txtClassicAverage,
        R.id.txtClassicFapDistance, R.id.txtClassicBattery, R.id.txtClassicFapSoot,
        R.id.txtClassicFapPressure, R.id.txtClassicCoolant, R.id.txtClassicTurbo, R.id.txtClassicLoad,
        R.id.txtClassicIntake, R.id.txtClassicThrottle, R.id.txtClassicBarometric, R.id.txtClassicMaf
    )

    private val CLASSIC_SECONDARY_TEXTS = intArrayOf(
        R.id.txtMinimalUnit, R.id.txtWeatherDescription,
        R.id.txtBluetoothDetail, R.id.txtWifiDetail, R.id.txtGpsDetail,
        R.id.txtClassicAverageLabel, R.id.txtClassicRangeLabel, R.id.txtClassicConsumptionLabel,
        R.id.txtClassicHvacLabel, R.id.txtClassicObdStatus, R.id.txtClassicFapTitle,
        R.id.txtClassicBatteryLabel, R.id.txtClassicFapSootLabel, R.id.txtClassicFapPressureLabel,
        R.id.txtClassicCoolantLabel, R.id.txtClassicTurboLabel, R.id.txtClassicLoadLabel,
        R.id.txtClassicIntakeLabel, R.id.txtClassicThrottleLabel,
        R.id.txtClassicBarometricLabel, R.id.txtClassicMafLabel
    )

    private val CLASSIC_GLASS_OVERLAYS = intArrayOf(
        R.id.classicMusicGlassOverlay,
        R.id.classicSpeedGlassOverlay,
        R.id.classicVolumeGlassOverlay,
        R.id.classicConnectivityGlassOverlay,
        R.id.classicWeatherGlassOverlay,
        R.id.classicSafeRouteGlassOverlay
    )

    private val CARD_GLASS_OVERLAYS = intArrayOf(
        R.id.cardRpmGlassOverlay,
        R.id.cardWeatherGlassOverlay,
        R.id.cardMusicGlassOverlay,
        R.id.cardPhoneGlassOverlay
    )

    private val PERFORMANCE_PANEL_BACKGROUNDS = intArrayOf(
        R.id.tachoViewPerformance,
        R.id.safeRouteViewPerformance,
        R.id.cruiseMusicStripPerf,
        R.id.cruiseWeatherStripPerf,
        R.id.cruiseFuelStripPerf,
        R.id.cruiseTripStripPerf,
        R.id.cruiseStatusStripPerf
    )

    private val PERFORMANCE_GAUGES = intArrayOf(
        R.id.gaugeTurbo,
        R.id.gaugeCoolant,
        R.id.gaugeLoad,
        R.id.gaugeIntake,
        R.id.gaugeVoltage,
        R.id.gaugeOil,
        R.id.gaugeThrottle,
        R.id.gaugeMap
    )

    private val PERFORMANCE_DARK_CONTRAST_PANELS = setOf(
        R.id.tachoViewPerformance,
        R.id.cruiseMusicStripPerf,
        R.id.cruiseWeatherStripPerf
    )

    private val CLASSIC_SECONDARY_CARDS = intArrayOf(
        R.id.classicMusicCard,
        R.id.classicVolumeCard,
        R.id.classicWeatherCard
    )

    private val CARD_SECONDARY_CARDS = intArrayOf(
        R.id.weatherWidget,
        R.id.musicWidget,
        R.id.phoneWidget
    )

    private val PERFORMANCE_SECONDARY_CARDS = intArrayOf(
        R.id.cruiseMusicStripPerf
    )
}
