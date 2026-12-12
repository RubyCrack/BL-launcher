package com.ruben.launcherruby.ui.home

import android.view.View
import android.view.ViewStub
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.core.theme.LauncherBackgrounds
import com.ruben.launcherruby.ui.views.AngularTachoView
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import com.ruben.launcherruby.ui.views.HorizontalFillProgressView
import com.ruben.launcherruby.ui.views.PillProgressView
import com.ruben.launcherruby.ui.views.RadioWaveView
import com.ruben.launcherruby.ui.views.SafeRouteView
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropForegroundAnchors

/** Resolved Home views; Media and Dashboard clear their groups during terminal detach. */
class HomeViews {
    // ── Cards (v3.5.0, dashboard "card") ──────────────────────────────────
    var cardRpm:     MaterialCardView? = null
    var cardWeather: MaterialCardView? = null
    var cardMusic:   MaterialCardView? = null

    // ── Mapa / navegación / iconos de estado ──────────────────────────────
    var stubMapView:    ViewStub? = null
    var iconGps:        ImageView? = null
    var iconBluetooth:  ImageView? = null
    var navInfoCard:    View? = null
    var navProgressBar: ProgressBar? = null
    var txtNavDist:     TextView? = null
    var txtNavStreet:   TextView? = null
    var imgNavTurn:     ImageView? = null
    var txtNavEta:      TextView? = null
    var btnZoomInCard:  View? = null
    var btnZoomOutCard: View? = null
    var btnVolume:      View? = null
    var btnCompass:     View? = null

    // ── Widget de música ──────────────────────────────────────────────────
    var txtSongName:        TextView? = null
    var txtArtistAndAlbum:  TextView? = null
    var txtNextTrack:       TextView? = null
    var imgAppActual:       ImageView? = null
    var btnSpotifyPlaylists: ImageView? = null
    var btnPlayPause:       View? = null
    var imgAlbum:           ImageView? = null
    var albumCard:          View? = null
    var musicWidget:        View? = null
    var btnSelectorMusica:  View? = null
    var musicProgress:      ProgressBar? = null
    var musicProgressBlock: HorizontalFillProgressView? = null
    var musicProgressRing:  PillProgressView? = null
    var musicProgressTouch: View? = null
    var musicProgressContainer: View? = null
    var musicAlbumBackdrop:  ImageView? = null
    var musicBackdropHost: View? = null
    internal var musicBackdropProfile: HomeMusicBackdropProfile = HomeMusicBackdropProfile.CLASSIC
    internal var musicBackdropForegroundAnchors: HomeMusicBackdropForegroundAnchors? = null
    var musicAnimatedBackground: AnimatedGradientView? = null

    // ── Phone card (sustituye al music widget durante una llamada BT) ──────
    var phoneWidget:             View? = null
    var phoneAnimatedBackground: AnimatedGradientView? = null
    var imgPhoneIcon:            ImageView? = null
    var txtPhoneStatus:          TextView? = null
    var txtPhonePrimary:         TextView? = null
    var txtPhoneSecondary:       TextView? = null

    // ── Textos (reloj, velocidad, tiempo, clima, térmico, progreso de pista) ──
    var txtClock:               TextView? = null
    var txtVelocidad:           TextView? = null
    var txtTiempoDock:          TextView? = null
    var txtThermalWarningGlobal: TextView? = null
    var txtTimeCurrent:         TextView? = null
    var txtTimeTotal:           TextView? = null
    var txtKmh:                 TextView? = null

    // ── Fondos / visualizador / tacho / controles ─────────────────────────
    var radioWaveView:      RadioWaveView? = null
    var animatedBackground: AnimatedGradientView? = null
    var backgroundGradient: ImageView? = null
    var controlsLayout:     View? = null
    var tachoViewCard:      AngularTachoView? = null
    var safeRouteViewCard:  SafeRouteView? = null
    internal val activeSafeRouteView get() = safeRouteViewPerformance ?: safeRouteViewCard ?: safeRouteViewClassic
    var safeRouteViewPerformance: SafeRouteView? = null
    var safeRouteViewClassic: SafeRouteView? = null
    var btnNext:            View? = null
    var btnPrev:            View? = null
    var btnShuffle:         android.widget.ImageButton? = null
    var btnRepeat:          android.widget.ImageButton? = null
    var btnModoNoche:       View? = null

    // ── Dock inferior (siempre presente en los 3 dashboards) ──────────────
    private var btnHomeRef: View? = null
    var btnHome: View
        get() = checkNotNull(btnHomeRef)
        set(value) { btnHomeRef = value }
    private var btnPhoneRef: View? = null
    var btnPhone: View
        get() = checkNotNull(btnPhoneRef)
        set(value) { btnPhoneRef = value }
    private var btnAppsRef: View? = null
    var btnApps: View
        get() = checkNotNull(btnAppsRef)
        set(value) { btnAppsRef = value }
    private var btnMusicRef: ImageView? = null
    var btnMusic: ImageView
        get() = checkNotNull(btnMusicRef)
        set(value) { btnMusicRef = value }
    private var btnNavRef: View? = null
    var btnNav: View
        get() = checkNotNull(btnNavRef)
        set(value) { btnNavRef = value }
    private var btnWebRef: View? = null
    var btnWeb: View
        get() = checkNotNull(btnWebRef)
        set(value) { btnWebRef = value }
    private var btnSettingsRef: View? = null
    var btnSettings: View
        get() = checkNotNull(btnSettingsRef)
        set(value) { btnSettingsRef = value }
    var btnProfile:           ImageView? = null
    var btnProfileTouchTarget: View? = null

    internal fun clearMusicViews() {
        (btnSelectorMusica as? com.ruben.launcherruby.ui.views.MiniEqualizerView)?.setAnimationBudget(null)
        musicAnimatedBackground?.pausarAnimador()
        listOfNotNull(btnPlayPause, btnNext, btnPrev, btnSelectorMusica,
            btnShuffle, btnRepeat, btnSpotifyPlaylists, musicWidget).forEach {
            it.setOnClickListener(null)
            it.animate().withEndAction(null).setListener(null).cancel()
        }
        btnMusicRef?.let { btnMusic ->
            btnMusic.setOnClickListener(null)
            btnMusic.animate().withEndAction(null).setListener(null).cancel()
            btnMusic.setImageDrawable(null)
        }
        listOfNotNull(musicProgressTouch, musicProgressRing).forEach { view ->
            ViewCompat.setAccessibilityDelegate(view, null)
            view.accessibilityDelegate = null
            view.setOnTouchListener(null)
        }
        imgAlbum?.setImageDrawable(null)
        musicAlbumBackdrop?.setImageDrawable(null)
        imgAppActual?.setImageDrawable(null)
        imgAlbum = null
        musicAlbumBackdrop = null
        imgAppActual = null
        albumCard = null
        musicWidget = null
        musicBackdropHost = null
        musicBackdropForegroundAnchors = null
        musicAnimatedBackground = null
        txtSongName = null
        txtArtistAndAlbum = null
        txtNextTrack = null
        txtTimeCurrent = null
        txtTimeTotal = null
        musicProgress = null
        musicProgressBlock = null
        musicProgressRing = null
        musicProgressTouch = null
        musicProgressContainer = null
        controlsLayout = null
        btnPlayPause = null
        btnNext = null
        btnPrev = null
        btnShuffle = null
        btnRepeat = null
        btnSelectorMusica = null
        btnSpotifyPlaylists = null
        radioWaveView = null
        cardMusic = null
    }

    internal fun clearDashboardViews() {
        backgroundGradient?.let(LauncherBackgrounds::cancelWallpaper)
        listOfNotNull(
            cardRpm, cardWeather,
            stubMapView, iconGps, iconBluetooth, navInfoCard, navProgressBar,
            txtNavDist, txtNavStreet, imgNavTurn, txtNavEta, btnZoomInCard,
            btnZoomOutCard, btnVolume, btnCompass, phoneWidget, phoneAnimatedBackground,
            imgPhoneIcon, txtPhoneStatus, txtPhonePrimary, txtPhoneSecondary, txtClock,
            txtVelocidad, txtTiempoDock, txtThermalWarningGlobal, txtKmh, animatedBackground,
            backgroundGradient, tachoViewCard, safeRouteViewCard, safeRouteViewPerformance, safeRouteViewClassic,
            btnModoNoche, btnHomeRef, btnPhoneRef, btnAppsRef, btnMusicRef,
            btnNavRef, btnWebRef, btnSettingsRef, btnProfile, btnProfileTouchTarget
        ).forEach {
            it.setOnClickListener(null)
            it.setOnTouchListener(null)
            it.animate().withEndAction(null).setListener(null).cancel()
            it.clearAnimation()
            (it as? ImageView)?.setImageDrawable(null)
        }
        stubMapView?.setOnInflateListener(null)
        tachoViewCard?.setMotionActive(false)
        animatedBackground?.pausarAnimador()
        phoneAnimatedBackground?.pausarAnimador()
        safeRouteViewCard?.onLogBadgeClick = null
        safeRouteViewClassic?.onLogBadgeClick = null
        safeRouteViewPerformance?.onLogBadgeClick = null
        cardRpm = null
        cardWeather = null
        stubMapView = null
        iconGps = null
        iconBluetooth = null
        navInfoCard = null
        navProgressBar = null
        txtNavDist = null
        txtNavStreet = null
        imgNavTurn = null
        txtNavEta = null
        btnZoomInCard = null
        btnZoomOutCard = null
        btnVolume = null
        btnCompass = null
        phoneWidget = null
        phoneAnimatedBackground = null
        imgPhoneIcon = null
        txtPhoneStatus = null
        txtPhonePrimary = null
        txtPhoneSecondary = null
        txtClock = null
        txtVelocidad = null
        txtTiempoDock = null
        txtThermalWarningGlobal = null
        txtKmh = null
        animatedBackground = null
        backgroundGradient = null
        tachoViewCard = null
        safeRouteViewCard = null
        safeRouteViewPerformance = null
        safeRouteViewClassic = null
        btnModoNoche = null
        btnHomeRef = null
        btnPhoneRef = null
        btnAppsRef = null
        btnMusicRef = null
        btnNavRef = null
        btnWebRef = null
        btnSettingsRef = null
        btnProfile = null
        btnProfileTouchTarget = null
    }

}
