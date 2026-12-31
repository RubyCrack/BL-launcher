package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.features.music.session.SessionSelector.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tests JVM puros de la política de selección de sesión (sin Android, sin Robolectric).
 * El payload es un String identificador para verificar qué candidato gana.
 */
class SessionSelectorTest {
    @Test fun confirmedRadioFallsBackToFmWithoutCompatibleSessions() {
        for (active in listOf(true, false)) {
            val spotify = cand("spotify", active = active)
            assertNull(select(listOf(spotify), preferred = "spotify", radioActiveNative = true))
            assertEquals("proxy", select(listOf(spotify, cand("proxy", proxy = true)),
                preferred = "spotify", radioActiveNative = true))
        }
    }

    @Test fun confirmedRadioWinsOverResidualPreferredSpotify() {
        val candidates = listOf(cand("spotify", active = true), cand("proxy", active = true, proxy = true))
        assertEquals("proxy", select(candidates, preferred = "spotify", radioActiveNative = true))
        assertEquals("spotify", select(candidates, preferred = "spotify", radioActiveNative = false))
    }
    @Test fun confirmedRadioPreservesPreferredNativeSessionOverEarlierProxy() {
        assertEquals("radio", select(listOf(cand("proxy", active = true, proxy = true),
            cand("radio", active = true, nativeRadio = true)), preferred = "radio", radioActiveNative = true))
    }


    @Test fun confirmedBluetoothSurvivesRadioPreference() {
        val candidates = listOf(cand("com.jancar.bluetooth", active = true, bt = true, proxy = true))
        val selected = SessionSelector.select(candidates, "com.jancar.radio", true, false, true)
        assertEquals("com.jancar.bluetooth", selected)
    }

    @Test fun confirmedBluetoothWinsOverStillActivePreferredRadio() {
        val candidates = listOf(
            cand("com.jancar.radio", active = true, nativeRadio = true),
            cand("com.jancar.bluetooth", active = true, bt = true, proxy = true)
        )
        assertEquals("com.jancar.bluetooth", SessionSelector.select(candidates, "com.jancar.radio", true, false, true))
    }

    @Test fun confirmedBluetoothRetiresRadioWhenNoBluetoothSessionExists() {
        val candidates = listOf(cand("com.jancar.radio", active = true, nativeRadio = true))
        assertNull(SessionSelector.select(candidates, "com.jancar.radio", true, false, true))
    }

    private fun cand(
        id: String,
        pkg: String? = id,
        active: Boolean = false,
        bt: Boolean = false,
        proxy: Boolean = false,
        nativeRadio: Boolean = false
    ) = Candidate(
        payload = id,
        packageName = pkg,
        isActive = active,
        isNativeBluetoothSource = bt,
        isOemProxySource = proxy,
        isNativeRadioSource = nativeRadio
    )

    private fun select(
        candidates: List<Candidate<String>>,
        preferred: String? = null,
        preferredIsNativeRadio: Boolean = false,
        radioActiveNative: Boolean = false
    ): String? = SessionSelector.select(
        candidates, preferred, preferredIsNativeRadio, radioActiveNative
    )

    // ── Vacío / trivial ───────────────────────────────────────────────────

    @Test fun listaVacia_devuelveNull() {
        assertNull(select(emptyList()))
    }

    @Test fun unicoCandidato_seElige_aunqueNoEsteActivo() {
        assertEquals("spotify", select(listOf(cand("spotify"))))
    }

    // ── Prioridad básica ──────────────────────────────────────────────────

    @Test fun preferidoActivo_ganaSobreOtroActivo() {
        val r = select(
            listOf(cand("spotify", active = true), cand("deezer", active = true)),
            preferred = "deezer"
        )
        assertEquals("deezer", r)
    }

    @Test fun sinPreferido_ganaElPrimerActivo() {
        val r = select(listOf(cand("spotify", active = false), cand("deezer", active = true)))
        assertEquals("deezer", r)
    }

    @Test fun preferidoInactivo_peroActivoPresente_ganaElActivo() {
        // Prioridad 2 (cualquiera activo) supera a prioridad 3 (preferido inactivo).
        val r = select(
            listOf(cand("spotify", active = true), cand("deezer", active = false)),
            preferred = "deezer"
        )
        assertEquals("spotify", r)
    }

    @Test fun nadaActivo_ganaElPreferidoAunqueInactivo() {
        val r = select(
            listOf(cand("spotify", active = false), cand("deezer", active = false)),
            preferred = "deezer"
        )
        assertEquals("deezer", r)
    }

    @Test fun nadaActivo_niPreferido_ganaElPrimero() {
        val r = select(listOf(cand("spotify"), cand("deezer")))
        assertEquals("spotify", r)
    }

    // ── El caso histórico regresado: preferido=radio pero suena Bluetooth ──

    @Test fun preferidoRadio_suenaBT_sinFuenteRadioReal_descartaBT() {
        // Usuario fijó la radio como preferida; lo que suena es BT music (proxy). NO debe
        // representarse esa sesión BT como si fuera la radio → se filtra, no hay otra → null.
        val r = select(
            listOf(cand("com.jancar.music", active = true, bt = true)),
            preferred = "com.jancar.radio",
            preferredIsNativeRadio = true,
            radioActiveNative = false
        )
        assertNull(r)
    }

    @Test fun preferidoRadio_suenaBT_peroHayOtraSesionNoBT_eligeLaNoBT() {
        val r = select(
            listOf(
                cand("com.jancar.music", active = true, bt = true),
                cand("spotify", active = true, bt = false)
            ),
            preferred = "com.jancar.radio",
            preferredIsNativeRadio = true,
            radioActiveNative = false
        )
        assertEquals("spotify", r)
    }

    @Test fun preferidoRadio_yRadioEsFuenteRealOEM_noFiltraElProxyBT() {
        // IMedia confirma radio activa: la radio se surfacea por el proxy del paquete BT.
        // NO debe filtrarse — se elige para reetiquetarla como "Radio".
        val r = select(
            listOf(cand("com.jancar.music", active = true, bt = true)),
            preferred = "com.jancar.radio",
            preferredIsNativeRadio = true,
            radioActiveNative = true
        )
        assertEquals("com.jancar.music", r)
    }

    @Test fun preferidoNoRadio_nuncaFiltraSesionesBT() {
        // protegerRadioNativa solo aplica cuando el preferido es radio nativa.
        val r = select(
            listOf(cand("com.jancar.music", active = true, bt = true)),
            preferred = "spotify",
            preferredIsNativeRadio = false,
            radioActiveNative = false
        )
        assertEquals("com.jancar.music", r)
    }

    // ── Prioridad del proxy OEM cuando IMedia confirma radio (revisión Codex #2) ──

    @Test fun radioActiva_proxyOemActivo_ganaSobreSpotifyActivo() {
        // Spotify activo residual aparece ANTES en la lista, pero IMedia confirma radio: debe ganar
        // el proxy OEM, no Spotify. El preferido (radio nativa) no casa con el packageName del proxy.
        val r = select(
            listOf(
                cand("spotify", active = true),
                cand("com.jancar.music", active = true, bt = true, proxy = true)
            ),
            preferred = "com.jancar.radio",
            preferredIsNativeRadio = true,
            radioActiveNative = true
        )
        assertEquals("com.jancar.music", r)
    }

    @Test fun radioActiva_preferidoRadioActivo_ganaSiEstaActivo() {
        // Si la propia app de radio nativa publica sesión activa, "preferido activo" la captura
        // primero (tier 1), antes que el desempate del proxy.
        val r = select(
            listOf(
                cand("com.jancar.radio", active = true, nativeRadio = true),
                cand("com.jancar.music", active = true, proxy = true)
            ),
            preferred = "com.jancar.radio",
            preferredIsNativeRadio = true,
            radioActiveNative = true
        )
        assertEquals("com.jancar.radio", r)
    }

    // ── Separación Jancar/OEM vs apps normales (Spotify, Deezer, RockFM) ──

    @Test fun appNormalActiva_ganaSobreProxyOemActivo_cuandoRadioNoEsFuenteReal() {
        // REGRESIÓN 3.6.x: al registrar IMediaInfoCallback el proxy OEM publica una sesión
        // "activa" con metadata vacía y, apareciendo antes en la lista, ganaba por "primer activo"
        // → el widget mostraba "Sin reproducción" mientras Spotify sonaba. Una app normal que
        // reproduce debe ganar al proxy OEM salvo que la radio sea la fuente real (radioActiveNative).
        val r = select(
            listOf(
                cand("com.jancar.music", active = true, proxy = true),
                cand("spotify", active = true)
            ),
            preferred = null,
            radioActiveNative = false
        )
        assertEquals("spotify", r)
    }

    @Test fun appNormalActiva_ganaSobreSesionBtOem_cuandoNoHayPreferido() {
        val r = select(
            listOf(
                cand("com.jancar.music", active = true, bt = true),
                cand("deezer", active = true)
            ),
            preferred = null,
            radioActiveNative = false
        )
        assertEquals("deezer", r)
    }

    @Test fun soloProxyOemActivo_siNoHayAppNormal_siguienEligiendoElProxy() {
        // Sin app normal reproduciendo, el proxy OEM activo sigue siendo la única opción válida.
        val r = select(
            listOf(cand("com.jancar.music", active = true, proxy = true)),
            preferred = null,
            radioActiveNative = false
        )
        assertEquals("com.jancar.music", r)
    }

    @Test fun radioNoActiva_mantieneProteccionContraProxyBT() {
        // Sin confirmación de IMedia, la prioridad del proxy NO aplica y se mantiene el filtro BT:
        // preferido=radio + suena BT proxy → se descarta, gana la sesión no-BT.
        val r = select(
            listOf(
                cand("com.jancar.music", active = true, bt = true, proxy = true),
                cand("spotify", active = true)
            ),
            preferred = "com.jancar.radio",
            preferredIsNativeRadio = true,
            radioActiveNative = false
        )
        assertEquals("spotify", r)
    }
}
