package com.ruben.launcherruby.ui.home

import android.view.View
import android.view.ViewStub
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.ui.views.AngularTachoView
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import com.ruben.launcherruby.ui.views.CircularGaugeView
import com.ruben.launcherruby.ui.views.HorizontalFillProgressView
import com.ruben.launcherruby.ui.views.PillProgressView
import com.ruben.launcherruby.ui.views.RadioWaveView
import com.ruben.launcherruby.ui.views.SafeRouteView
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropProfile
import com.ruben.launcherruby.ui.home.music.HomeMusicBackdropForegroundAnchors

/**
 * HomeViews — contenedor de las vistas resueltas de HomeActivity.
 *
 * Paso 1 del troceado de HomeActivity: las ~65 referencias de vista que vivían como
 * campos sueltos en la Activity se trasladan aquí, y la resolución (findViewById /
 * binding por dashboard) pasará a HomeDashboardBinder. La migración es incremental,
 * grupo por grupo, compilando entre cada uno.
 *
 * Sin nueva superficie de leak: el holder lo posee la Activity (campo de instancia) y
 * muere con ella, igual que los campos previos. Solo guarda referencias de vista
 * nulables; no captura Context ni nada de vida más larga.
 *
 * Grupos migrados hasta ahora:
 *  - Performance gauges (dashboard "performance").
 *  - Cards (RPM / weather / music) (dashboard "card").
 */
class HomeViews {
    // ── Performance Dashboard Gauges ──────────────────────────────────────
    var gaugeTurbo:   CircularGaugeView? = null
    var gaugeCoolant: CircularGaugeView? = null
    var gaugeLoad:    CircularGaugeView? = null
    var gaugeIntake:  CircularGaugeView? = null
    var gaugeVoltage: CircularGaugeView? = null
    var gaugeOil:     CircularGaugeView? = null
    var gaugeThrottle: CircularGaugeView? = null
    var gaugeMap:      CircularGaugeView? = null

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
    var safeRouteViewPerformance: SafeRouteView? = null
    var safeRouteViewClassic: SafeRouteView? = null
    var btnNext:            View? = null
    var btnPrev:            View? = null
    var btnShuffle:         android.widget.ImageButton? = null
    var btnRepeat:          android.widget.ImageButton? = null
    var btnModoNoche:       View? = null

    // ── Dock inferior (siempre presente en los 3 dashboards) ──────────────
    lateinit var btnHome:     View
    lateinit var btnPhone:    View
    lateinit var btnApps:     View
    lateinit var btnMusic:    ImageView
    lateinit var btnNav:      View
    lateinit var btnWeb:      View
    lateinit var btnSettings: View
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
        if (::btnMusic.isInitialized) {
            btnMusic.setOnClickListener(null)
            btnMusic.animate().withEndAction(null).setListener(null).cancel()
            btnMusic.setImageDrawable(null)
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

}
