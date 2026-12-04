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
        val raised: Int,
        val stroke: Int,
        val isLight: Boolean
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
        secondaryColor: Int? = null
    ) {
        val enhanced = quality == QUALITY_ENHANCED
        val surfaceAccent = if (enhanced) {
            HomeArtworkAccentPolicy.resolve(artworkAccentColor, accentColor, artworkVibrantColor)
        } else {
            accentColor
        }
        val artworkAccentApplied = enhanced && artworkAccentColor != null
        val homeButtonAccent = HomeArtworkAccentPolicy.buttonAccent(
            dominantColor = artworkAccentColor.takeIf { artworkAccentApplied },
            vibrantColor = artworkVibrantColor.takeIf { artworkAccentApplied },
            themeAccent = accentColor
        )
        val safeAccentColor = if (artworkAccentApplied) {
            HomeArtworkAccentPolicy.decorativeTextColor(surfaceAccent)
        } else {
            accentColor
        }
        ThemeManager.applyAccentColor(artworkAccentViews, safeAccentColor)
        val btnHome = root.findViewById<View>(R.id.btnHome)
        ThemeManager.applyAccentToView(btnHome, homeButtonAccent)
        if (btnHome is ImageView) {
            val iconColor = if (ContrastMath.contrastRatio(Color.WHITE, homeButtonAccent) >= 4.5) {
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
                "classic" -> styleClassic(root, enhanced, minimal, surfaceAccent, artworkAccentApplied, primaryColor, secondaryColor)
                "card" -> styleCard(root, enhanced, minimal, surfaceAccent, artworkAccentApplied, primaryColor, secondaryColor)
                "performance" -> stylePerformance(
                    root, enhanced, minimal, surfaceAccent, artworkAccentApplied, primaryColor, secondaryColor
                )
            }
            root.setTag(R.id.tag_home_surface_style, style)
        }
        applyEntryFeedback(root, dashboardType, enhanced && allowEntryFeedback)
    }

    private fun styleClassic(
        root: View,
        enhanced: Boolean,
        minimal: Boolean,
        accentColor: Int,
        artworkAccentApplied: Boolean,
        primaryColor: Int?,
        secondaryColor: Int?
    ) {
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
        val minimalText = if (ColorUtils.calculateContrast(Color.WHITE, minimalBackground) >=
            ColorUtils.calculateContrast(Color.BLACK, minimalBackground)) Color.WHITE else Color.BLACK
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
        root.findViewById<TextView>(R.id.txtWeatherSource)?.let { badge ->
            if (isLightMinimal) {
                badge.background = GradientDrawable().apply {
                    setColor(0x14000000)
                    cornerRadius = dp(root, 999f).toFloat()
                }
            } else {
                badge.setBackgroundResource(R.drawable.bg_classic_pill_badge)
            }
        }
        clock?.setTextColor(
            if (minimal) minimalText else if (enhanced && artworkAccentApplied) {
                HomeArtworkAccentPolicy.decorativeTextColor(accentColor)
            } else {
                accentColor
            }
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
        val minimalCardBg = if (isLightMinimal) {
            withAlpha(
                if (ColorUtils.calculateLuminance(minimalBackground) > 0.9) {
                    ColorUtils.blendARGB(minimalBackground, Color.BLACK, 0.04f)
                } else Color.WHITE,
                0xCC
            )
        } else {
            withAlpha(ColorUtils.blendARGB(minimalBackground, Color.WHITE, 0.04f), 0xB8)
        }
        val minimalMusicCardBg = if (isLightMinimal) {
            withAlpha(ColorUtils.blendARGB(0xFF1B2230.toInt(), accentColor, 0.06f), 0xE6)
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

    private fun styleCard(
        root: View,
        enhanced: Boolean,
        minimal: Boolean,
        accentColor: Int,
        artworkAccentApplied: Boolean,
        primaryColor: Int?,
        secondaryColor: Int?
    ) {
        val minimalSurfaces = minimalSurfaces(primaryColor, secondaryColor)
        val minimalBase = minimalSurfaces.base
        val minimalRaised = minimalSurfaces.raised
        val minimalStroke = minimalSurfaces.stroke
        val darkSurfaceStroke = withAlpha(Color.WHITE, MINIMAL_CARD_STROKE_ALPHA)
        root.findViewById<MaterialCardView>(R.id.mapContainer)
            ?.takeIf { it.tag != "freeform_hidden" }
            ?.setCardBackgroundColor(if (minimal) minimalBase else CARD_MAP_BASE)
        // The RPM card fill follows album art; its telemetry stroke remains state-owned.
        val instrumentSurface = if (minimal && minimalSurfaces.isLight) {
            minimalDarkDockSurface(primaryColor)
        } else {
            minimalBase
        }
        root.findViewById<MaterialCardView>(R.id.rpmWidget)?.setCardBackgroundColor(
            if (minimal) instrumentSurface else HomeArtworkAccentPolicy.rpmSurfaceColor(
                accentColor.takeIf { enhanced && artworkAccentApplied }
            )
        )
        styleCardRim(
            root.findViewById(R.id.rpmWidget), enhanced, minimal,
            if (minimal && minimalSurfaces.isLight) darkSurfaceStroke else minimalStroke,
            accentColor
        )
        // Weather fill belongs to HomeActivity's weather-state renderer.
        hideGlassOverlays(root, CARD_GLASS_OVERLAYS)
        val clock = root.findViewById<TextView>(R.id.txtClockStrip)
        styleClock(clock, enhanced)
        clock?.setTextColor(
            if (artworkAccentApplied) {
                HomeArtworkAccentPolicy.decorativeTextColor(accentColor)
            } else {
                Color.WHITE
            }
        )
        // Keep the capped music palette opaque, including over custom wallpaper.
        val musicAnimatedBackground = root.findViewById<View>(R.id.musicAnimatedBackground)?.apply {
            alpha = 1f
        }
        root.findViewById<View>(R.id.phoneAnimatedBackground)?.alpha =
            if (enhanced) MEDIA_BACKGROUND_ALPHA else 1f
        root.findViewById<MaterialCardView>(R.id.mapContainer)
            ?.takeIf { it.tag != "freeform_hidden" }
            ?.let {
                styleCardRim(
                    it, enhanced, minimal, minimalStroke, accentColor
                )
            }
        styleCardRim(
            root.findViewById(R.id.weatherWidget),
            enhanced,
            minimal,
            if (minimal && minimalSurfaces.isLight) darkSurfaceStroke else minimalStroke,
            accentColor
        )
        root.findViewById<MaterialCardView>(R.id.musicWidget)?.let { card ->
            val opaqueAnimatedBackdrop = musicAnimatedBackground?.visibility == View.VISIBLE
            styleCardRim(
                card, enhanced, minimal,
                if (minimal && minimalSurfaces.isLight) darkSurfaceStroke else minimalStroke,
                accentColor
            )
            val mediaSurface = if (minimal && minimalSurfaces.isLight) {
                minimalDarkDockSurface(primaryColor)
            } else {
                minimalRaised
            }
            card.setCardBackgroundColor(
                when {
                    opaqueAnimatedBackdrop -> Color.TRANSPARENT
                    enhanced -> ColorUtils.blendARGB(CLASSIC_CARD_ENHANCED_BASE, accentColor, 0.04f)
                    minimal -> mediaSurface
                    else -> ContextCompat.getColor(root.context, R.color.classic_card)
                }
            )
            applyMinimalTextContrast(card, false, minimalRaised)
        }
        val phoneSurface = if (minimal && minimalSurfaces.isLight) {
            minimalDarkDockSurface(primaryColor)
        } else {
            minimalRaised
        }
        styleCardSurface(
            root.findViewById(R.id.phoneWidget), enhanced, accentColor, minimal, phoneSurface,
            if (minimal && minimalSurfaces.isLight) darkSurfaceStroke else minimalStroke
        )
        applyMinimalTextContrast(root.findViewById(R.id.phoneWidget), false, phoneSurface)
        applyMinimalTextContrast(
            root.findViewById(R.id.cardMapDisabledMessage),
            minimal && minimalSurfaces.isLight,
            minimalBase
        )
        root.findViewById<SafeRouteView>(R.id.safeRouteViewCard)?.setLightSurface(false)
        styleBottomDock(
            root, enhanced, accentColor, minimal,
            if (minimal && minimalSurfaces.isLight) minimalDarkDockSurface(primaryColor) else minimalBase
        )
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

    private fun stylePerformance(
        root: View,
        enhanced: Boolean,
        minimal: Boolean,
        accentColor: Int,
        artworkAccentApplied: Boolean,
        primaryColor: Int?,
        secondaryColor: Int?
    ) {
        val clock = root.findViewById<TextView>(R.id.txtWeatherTimeCruise)
        styleClock(clock, enhanced)
        clock?.setTextColor(
            if (artworkAccentApplied) {
                HomeArtworkAccentPolicy.decorativeTextColor(accentColor)
            } else {
                Color.WHITE
            }
        )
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
        val surfaces = minimalSurfaces(primaryColor, secondaryColor)
        val minimalSurface = surfaces.base
        val minimalStroke = surfaces.stroke
        for (id in PERFORMANCE_PANEL_BACKGROUNDS) {
            val panel = root.findViewById<View>(id) ?: continue
            if (minimal) {
                val darkContrastSurface = surfaces.isLight && id in PERFORMANCE_DARK_CONTRAST_PANELS
                val panelSurface = if (darkContrastSurface) {
                    minimalDarkDockSurface(primaryColor)
                } else {
                    minimalSurface
                }
                panel.background = GradientDrawable().apply {
                    setColor(panelSurface)
                    cornerRadius = panelRadius
                    setStroke(
                        panelStroke,
                        if (darkContrastSurface) withAlpha(Color.WHITE, MINIMAL_CARD_STROKE_ALPHA) else minimalStroke
                    )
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
            root.findViewById<CircularGaugeView>(id)?.apply {
                setPresentationAccentColor(accentColor.takeIf { minimal })
                setLightSurface(minimal && surfaces.isLight)
            }
        }
        styleBottomDock(
            root, enhanced, accentColor, minimal,
            if (minimal && surfaces.isLight) minimalDarkDockSurface(primaryColor) else minimalSurface
        )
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
                raised = ColorUtils.blendARGB(themeSecondary, themePrimary, MINIMAL_LIGHT_RAISED_BLEND),
                stroke = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(base, Color.BLACK, 0.2f), MINIMAL_LIGHT_STROKE_ALPHA),
                isLight = true
            )
        } else {
            MinimalSurfaces(
                base = ColorUtils.blendARGB(PANEL_BOTTOM_BASE, themePrimary, MINIMAL_THEME_TINT),
                raised = ColorUtils.blendARGB(PANEL_TOP_BASE, themeSecondary, MINIMAL_THEME_TINT),
                stroke = withAlpha(Color.WHITE, MINIMAL_CARD_STROKE_ALPHA),
                isLight = false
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
    private const val MINIMAL_LIGHT_RAISED_BLEND = 0.18f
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
        R.id.txtMinimalSpeed, R.id.txtWeatherTemperature, R.id.txtClassicHvac,
        R.id.txtBluetoothTitle, R.id.txtWifiTitle, R.id.txtGpsTitle,
        R.id.txtClassicRange, R.id.txtClassicConsumption, R.id.txtClassicAverage,
        R.id.txtClassicFapDistance, R.id.txtClassicBattery, R.id.txtClassicFapSoot,
        R.id.txtClassicFapPressure, R.id.txtClassicCoolant, R.id.txtClassicTurbo, R.id.txtClassicLoad
    )

    private val CLASSIC_SECONDARY_TEXTS = intArrayOf(
        R.id.txtMinimalUnit, R.id.txtWeatherDescription,
        R.id.txtBluetoothDetail, R.id.txtWifiDetail, R.id.txtGpsDetail,
        R.id.txtClassicAverageLabel, R.id.txtClassicRangeLabel, R.id.txtClassicConsumptionLabel,
        R.id.txtClassicHvacLabel, R.id.txtClassicObdStatus, R.id.txtClassicFapTitle,
        R.id.txtClassicBatteryLabel, R.id.txtClassicFapSootLabel, R.id.txtClassicFapPressureLabel,
        R.id.txtClassicCoolantLabel, R.id.txtClassicTurboLabel, R.id.txtClassicLoadLabel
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

/** Keeps bright neutral cover art visible as a silver accent on dark dashboard surfaces. */
internal object HomeArtworkAccentPolicy {
    private const val WEATHER_ARTWORK_BLEND = 0.18
    private const val RPM_SURFACE_ARTWORK_BLEND = 0.28
    private const val RPM_SURFACE_BASE = 0xFF10151D.toInt()
    private const val TRANSPARENT = 0x00000000
    private const val NEAR_WHITE_MIN_CHANNEL = 224
    private const val NEAR_WHITE_MAX_CHANNEL_SPREAD = 24
    private const val DARK_ACCENT_LUMINANCE = 96.0
    private const val DARK_DOMINANT_MAX_LUMINANCE = 148.0
    private const val LOW_SATURATION_CHANNEL_SPREAD = 28
    private const val CHROMATIC_SWATCH_MIN_SPREAD = 32
    private const val MAX_LIFTED_ARTWORK_LUMINANCE = 160.0
    private const val DARK_CHROMATIC_TARGET_CHANNEL = 220
    private const val NEAR_BLACK_MAX_CHANNEL = 18
    private const val DARK_NEUTRAL_MAX_CHANNEL_SPREAD = 28
    private const val WHITE_ICON_MIN_CONTRAST_RATIO = 4.5
    private const val MAX_WHITE_ICON_BACKGROUND_LUMINANCE =
        (1.05 / WHITE_ICON_MIN_CONTRAST_RATIO) - 0.05
    private const val RGB_SCALE_SEARCH_ITERATIONS = 24
    private const val DARK_WIDGET_REFERENCE = 0xFF454545.toInt()
    private const val SILVER_ACCENT = 0xFFB8C1CA.toInt()
    private const val DARK_ARTWORK_NEUTRAL = 0xFF77838F.toInt()

    fun buttonAccent(dominantColor: Int?, vibrantColor: Int?, themeAccent: Int): Int {
        if (dominantColor == null) return themeAccent
        return darkenForWhiteForeground(resolve(dominantColor, themeAccent, vibrantColor))
    }

    fun rpmSurfaceColor(artworkAccentColor: Int?): Int =
        artworkAccentColor?.let { blendColor(RPM_SURFACE_BASE, it, RPM_SURFACE_ARTWORK_BLEND) }
            ?: TRANSPARENT

    /** Tints weather only slightly and keeps its original warm/cold color cue and alpha. */
    fun weatherBackgroundColor(weatherColor: Int, artworkAccentColor: Int?): Int {
        if (artworkAccentColor == null) return weatherColor
        val opaqueWeather = (weatherColor and 0x00FFFFFF) or 0xFF000000.toInt()
        val blended = blendColor(opaqueWeather, artworkAccentColor, WEATHER_ARTWORK_BLEND)
        return (weatherColor and 0xFF000000.toInt()) or (blended and 0x00FFFFFF)
    }

    private fun blendColor(first: Int, second: Int, fraction: Double): Int {
        fun blendChannel(shift: Int): Int {
            val from = first ushr shift and 0xFF
            val to = second ushr shift and 0xFF
            return (from * (1.0 - fraction) + to * fraction + 0.5).toInt()
        }
        return (first and 0xFF000000.toInt()) or
            (blendChannel(16) shl 16) or
            (blendChannel(8) shl 8) or
            blendChannel(0)
    }

    fun resolve(dominantColor: Int?, themeAccent: Int, vibrantColor: Int? = null): Int {
        val dominant = dominantColor ?: return themeAccent
        val dominantRed = dominant ushr 16 and 0xFF
        val dominantGreen = dominant ushr 8 and 0xFF
        val dominantBlue = dominant and 0xFF
        val dominantLuminance = weightedLuminance(dominantRed, dominantGreen, dominantBlue)
        val dominantSpread = maxOf(dominantRed, dominantGreen, dominantBlue) -
            minOf(dominantRed, dominantGreen, dominantBlue)
        val minDominantChannel = minOf(dominantRed, dominantGreen, dominantBlue)
        if (minDominantChannel >= NEAR_WHITE_MIN_CHANNEL &&
            dominantSpread <= NEAR_WHITE_MAX_CHANNEL_SPREAD
        ) {
            return SILVER_ACCENT
        }

        val vibrantSpread = vibrantColor?.let(::channelSpread) ?: 0
        val shouldUseVibrant =
            (dominantLuminance < DARK_DOMINANT_MAX_LUMINANCE ||
                dominantSpread <= LOW_SATURATION_CHANNEL_SPREAD) &&
                vibrantColor != null && vibrantSpread >= CHROMATIC_SWATCH_MIN_SPREAD
        if (shouldUseVibrant) {
            return resolveDominantColor(checkNotNull(vibrantColor))
        }

        if (dominantLuminance < DARK_ACCENT_LUMINANCE &&
            (maxOf(dominantRed, dominantGreen, dominantBlue) <= NEAR_BLACK_MAX_CHANNEL ||
                dominantSpread <= LOW_SATURATION_CHANNEL_SPREAD)
        ) {
            return DARK_ARTWORK_NEUTRAL
        }
        return resolveDominantColor(dominant)
    }

    fun decorativeTextColor(accentColor: Int): Int {
        val contrast = ContrastMath.contrastRatio(accentColor, DARK_WIDGET_REFERENCE)
        return if (contrast >= WHITE_ICON_MIN_CONTRAST_RATIO) accentColor else Color.WHITE
    }

    private fun resolveDominantColor(color: Int): Int {
        val red = color ushr 16 and 0xFF
        val green = color ushr 8 and 0xFF
        val blue = color and 0xFF
        val minChannel = minOf(red, green, blue)
        val maxChannel = maxOf(red, green, blue)
        if (
            minChannel >= NEAR_WHITE_MIN_CHANNEL &&
            maxChannel - minChannel <= NEAR_WHITE_MAX_CHANNEL_SPREAD
        ) {
            return SILVER_ACCENT
        }
        val luminance = (0.299 * red + 0.587 * green + 0.114 * blue)
        if (luminance >= DARK_ACCENT_LUMINANCE) return color or 0xFF000000.toInt()

        if (maxChannel <= NEAR_BLACK_MAX_CHANNEL ||
            maxChannel - minChannel <= DARK_NEUTRAL_MAX_CHANNEL_SPREAD
        ) {
            return DARK_ARTWORK_NEUTRAL
        }

        // Scale each channel equally so dark chromatic art keeps its hue and saturation.
        val lift = DARK_CHROMATIC_TARGET_CHANNEL.toFloat() / maxChannel
        var liftedRed = (red * lift + 0.5f).toInt().coerceIn(0, 255)
        var liftedGreen = (green * lift + 0.5f).toInt().coerceIn(0, 255)
        var liftedBlue = (blue * lift + 0.5f).toInt().coerceIn(0, 255)
        val liftedLuminance =
            0.299 * liftedRed + 0.587 * liftedGreen + 0.114 * liftedBlue
        if (liftedLuminance > MAX_LIFTED_ARTWORK_LUMINANCE) {
            val contrastScale = (MAX_LIFTED_ARTWORK_LUMINANCE / liftedLuminance).toFloat()
            liftedRed = (liftedRed * contrastScale + 0.5f).toInt().coerceIn(0, 255)
            liftedGreen = (liftedGreen * contrastScale + 0.5f).toInt().coerceIn(0, 255)
            liftedBlue = (liftedBlue * contrastScale + 0.5f).toInt().coerceIn(0, 255)
        }
        return 0xFF000000.toInt() or
            (liftedRed shl 16) or
            (liftedGreen shl 8) or
            liftedBlue
    }

    private fun channelSpread(color: Int): Int {
        val red = color ushr 16 and 0xFF
        val green = color ushr 8 and 0xFF
        val blue = color and 0xFF
        return maxOf(red, green, blue) - minOf(red, green, blue)
    }

    private fun weightedLuminance(red: Int, green: Int, blue: Int): Double =
        0.299 * red + 0.587 * green + 0.114 * blue

    private fun darkenForWhiteForeground(color: Int): Int {
        val opaqueColor = color or 0xFF000000.toInt()
        if (ContrastMath.relativeLuminance(opaqueColor) <= MAX_WHITE_ICON_BACKGROUND_LUMINANCE) {
            return opaqueColor
        }

        // Scale RGB channels together to preserve the accent's hue while meeting 4.5:1.
        var darkestSafeScale = 0.0
        var brightestSafeScale = 1.0
        repeat(RGB_SCALE_SEARCH_ITERATIONS) {
            val scale = (darkestSafeScale + brightestSafeScale) / 2.0
            if (ContrastMath.relativeLuminance(scaleRgb(opaqueColor, scale)) <=
                MAX_WHITE_ICON_BACKGROUND_LUMINANCE
            ) {
                darkestSafeScale = scale
            } else {
                brightestSafeScale = scale
            }
        }
        return scaleRgb(opaqueColor, darkestSafeScale)
    }

    private fun scaleRgb(color: Int, scale: Double): Int {
        fun channel(shift: Int): Int =
            (((color ushr shift) and 0xFF) * scale + 0.5).toInt().coerceIn(0, 255)

        return 0xFF000000.toInt() or
            (channel(16) shl 16) or
            (channel(8) shl 8) or
            channel(0)
    }
}
