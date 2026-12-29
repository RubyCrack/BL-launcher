package com.ruben.launcherruby.ui.settings

import android.content.Intent
import android.os.SystemClock
import java.time.Instant
import android.content.pm.PackageManager
import android.location.LocationManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.obd.*
import com.ruben.launcherruby.ui.common.DrivingActionGuard
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class SettingsObdController(
    private val activity: AppCompatActivity,
    private val styler: SettingsUiStyler,
    private val requestPermissions: (Array<String>) -> Unit,
    private val export: (String) -> Unit,
    private val discoveryIoDispatcher: CoroutineDispatcher = DispatcherProvider.io,
    private val drivingActionGuard: DrivingActionGuard = DrivingActionGuard(activity)
) {
    private val discovery = ObdDiscovery(activity, discoveryIoDispatcher)
    private val prefs = activity.getSharedPreferences(Prefs.FILE, android.content.Context.MODE_PRIVATE)
    private var binding: TabConnectionsObdBinding? = null
    private var owner: Job? = null
    private var scope: CoroutineScope? = null
    private var operation: Job? = null
    private val liveActive = MutableStateFlow(false)
    private var preserveStatusUntilLiveChange = false
    private var kind = ObdConnectionKind.BLE
    private var trace = ObdTrace()
    private var adapterLabelKey: String? = null
    private var adapterLabel: String? = null
    private var latestLive = ObdLiveState.unavailable
    private var generation = 0
    private val devices = linkedMapOf<String, TextView>()
    private val deviceIconState = mutableMapOf<String, Int>()
    private val identifiedDevices = mutableSetOf<String>()

    fun bind(view: TabConnectionsObdBinding): Job {
        pause()
        val activation = ++generation
        binding = view
        adapterLabelKey = null
        adapterLabel = null
        preserveStatusUntilLiveChange = false
        devices.clear()
        deviceIconState.clear()
        view.obdDevices.removeAllViews()
        view.obdEmpty.setText(R.string.settings_obd_no_devices)
        view.obdEmpty.visibility = android.view.View.VISIBLE
        view.switchObdEnabled.setOnCheckedChangeListener(null)
        view.switchObdEnabled.isChecked = obdEnabled()
        view.switchObdEnabled.setOnCheckedChangeListener { _, enabled ->
            prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, enabled).apply()
            if (!enabled) disconnect(forgetAdapter = true)
            applyEnabled(view, enabled)
        }
        view.btnObdC4Fap.setOnClickListener { drivingActionGuard.runWhenStationary { readFap() } }
        resetC4FapReading(view)
        view.btnObdClassic.setOnClickListener { chooseKind(ObdConnectionKind.CLASSIC) }
        view.btnObdBle.setOnClickListener { chooseKind(ObdConnectionKind.BLE) }
        view.btnObdSearch.setOnClickListener { drivingActionGuard.runWhenStationary { search() } }
        view.btnObdDisconnect.setOnClickListener { disconnect(forgetAdapter = operation?.isActive != true) }
        view.btnObdBluetoothSettings.setOnClickListener {
            drivingActionGuard.runWhenStationary {
                runCatching { activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    .onFailure {
                        view.obdStatus.visibility = View.VISIBLE
                        view.obdStatus.setText(R.string.settings_obd_settings_unavailable)
                    }
            }
        }
        view.btnObdExport.setOnClickListener {
            drivingActionGuard.runWhenStationary {
                val live = latestLive
                val details = compilePidDetails(live, SystemClock.elapsedRealtime())
                val fap = ObdDashboardTelemetry.live(activity).fap.current()
                val summary = buildString {
                    if (details.isNotEmpty() || live.stage != ObdLiveStage.UNAVAILABLE || live.failure != null || fap != null) {
                        appendLine("BL OBD diagnostic utc=${Instant.now()} stage=${live.stage} failure=${live.failure ?: "--"}")
                        if (details.isNotEmpty()) appendLine(details)
                        if (fap != null) appendLine("FAP ${activity.formatObdDiagnostic(fap)}")
                    }
                }
                export(SettingsObdExportController.joinDiagnostic(trace.snapshot(), summary))
            }
        }
        styleKind(view)
        return activity.lifecycleScope.launch(start = CoroutineStart.UNDISPATCHED) {
            coroutineScope {
                scope = this
                applyEnabled(view, obdEnabled())
                launch {
                    activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        val session = ObdDashboardTelemetry.live(activity)
                        launch {
                            session.fap.snapshots.collect {
                                if (generation == activation && binding === view) resetC4FapReading(view)
                            }
                        }
                        liveActive.collectLatest { active ->
                            if (!active) return@collectLatest
                            val awakeStates = JancarMcuEventMonitor.state
                                .map { it.powerAwake }
                                .distinctUntilChanged()
                            var preservedBaseline: Triple<ObdLiveStage, ObdLiveFailure?, Boolean>? = null
                            combine(session.states, awakeStates) { state, awake -> state to awake }
                                .collect { (state, awake) ->
                                    if (generation == activation && binding === view) {
                                        val effectiveState = if (awake) state else ObdLiveState.unavailable
                                        val key = Triple(effectiveState.stage, effectiveState.failure, awake)
                                        if (preserveStatusUntilLiveChange) {
                                            if (preservedBaseline == null) {
                                                preservedBaseline = key
                                            } else if (key != preservedBaseline) {
                                                preserveStatusUntilLiveChange = false
                                                preservedBaseline = null
                                            }
                                        }
                                        renderLiveReading(view, effectiveState, awake, updateStatus = !preserveStatusUntilLiveChange)
                                    }
                                }
                        }
                    }
                }
                try { awaitCancellation() }
                finally {
                    if (generation == activation && binding === view) {
                        releaseView(view)
                    }
                }
            }
        }.also { owner = it }
    }

    fun pause() {
        binding?.let(::releaseView)
        generation++
        identifiedDevices.clear()
        operation?.cancel()
        operation = null
        owner?.cancel()
        owner = null
    }

    private fun releaseView(view: TabConnectionsObdBinding) {
        preserveStatusUntilLiveChange = false
        liveActive.value = false
        latestLive = ObdLiveState.unavailable
        view.obdLiveReading.visibility = View.GONE
        view.obdProgress.visibility = View.GONE
        binding = null
        scope = null
        devices.clear()
        listOf(view.btnObdClassic, view.btnObdBle, view.btnObdSearch, view.btnObdDisconnect,
            view.btnObdBluetoothSettings, view.btnObdExport, view.btnObdC4Fap).forEach { it.setOnClickListener(null) }
        for (i in 0 until view.obdDevices.childCount) {
            view.obdDevices.getChildAt(i).setOnClickListener(null)
        }
        view.obdDevices.removeAllViews()
        view.switchObdEnabled.setOnCheckedChangeListener(null)
    }

    private fun obdEnabled(): Boolean = prefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED)

    private fun setOperationActive(
        view: TabConnectionsObdBinding,
        active: Boolean,
        restoreLiveStatus: Boolean = true
    ) {
        val shouldRead = !active && ObdDashboardTelemetry.hasConfiguredAdapter(prefs)
        view.obdProgress.visibility = if (active) View.VISIBLE else View.GONE
        if (active) view.obdStatus.visibility = View.VISIBLE
        view.btnObdDisconnect.isEnabled = active || shouldRead
        view.btnObdDisconnect.alpha = if (view.btnObdDisconnect.isEnabled) 1f else DISABLED_ALPHA
        view.btnObdDisconnect.setText(if (active) R.string.settings_obd_cancel else R.string.settings_obd_disconnect)
        view.btnObdC4Fap.isEnabled = shouldRead
        view.btnObdC4Fap.alpha = if (shouldRead) 1f else DISABLED_ALPHA
        if (liveActive.value != shouldRead) {
            preserveStatusUntilLiveChange = !active && shouldRead && !restoreLiveStatus
            liveActive.value = shouldRead
            if (restoreLiveStatus) {
                val awake = JancarMcuEventMonitor.state.value.powerAwake
                val state = if (shouldRead && awake) ObdDashboardTelemetry.live(activity).states.value
                    else ObdLiveState.unavailable
                renderLiveReading(view, state, awake)
            }
        }
    }

    private fun renderLiveReading(
        view: TabConnectionsObdBinding,
        state: ObdLiveState,
        awake: Boolean,
        updateStatus: Boolean = true
    ) {
        val stage = state.stage
        view.obdStatus.visibility = View.VISIBLE
        if (!liveActive.value) {
            latestLive = ObdLiveState.unavailable
            view.obdLiveReading.visibility = View.GONE
            return
        }
        view.obdProgress.visibility = if (awake && (stage == ObdLiveStage.CONNECTING ||
                stage == ObdLiveStage.INITIALIZING || stage == ObdLiveStage.CHECKING_ECU ||
                stage == ObdLiveStage.READING_FAP)) View.VISIBLE else View.GONE
        val status = when {
            !awake -> R.string.settings_obd_suspended
            stage == ObdLiveStage.CONNECTING -> R.string.settings_obd_live_connecting
            stage == ObdLiveStage.INITIALIZING -> R.string.settings_obd_live_initializing
            stage == ObdLiveStage.CHECKING_ECU -> R.string.settings_obd_checking_ecu
            stage == ObdLiveStage.READING_FAP -> R.string.settings_obd_c4_fap_checking
            stage == ObdLiveStage.LIVE -> R.string.settings_obd_ecu_live
            state.failure == ObdLiveFailure.BLUETOOTH_UNAVAILABLE -> R.string.settings_obd_bluetooth_unavailable
            state.failure == ObdLiveFailure.BLUETOOTH_DISABLED -> R.string.settings_obd_bluetooth_disabled
            state.failure == ObdLiveFailure.PERMISSION -> R.string.settings_obd_permission_help
            state.failure == ObdLiveFailure.ADAPTER_TIMEOUT -> R.string.settings_obd_timeout
            state.failure == ObdLiveFailure.UNRECOGNIZED_ADAPTER -> R.string.settings_obd_unrecognized
            state.failure == ObdLiveFailure.ECU_UNAVAILABLE -> R.string.settings_obd_ecu_no_supported
            state.failure == ObdLiveFailure.TRANSPORT -> R.string.settings_obd_failed
            else -> R.string.settings_obd_live_unavailable
        }
        val transport = selectedAdapterLabel()
        val text = activity.getString(status)
        val statusText = if (transport == null) text else "$transport · $text"
        if (updateStatus && view.obdStatus.text != statusText) view.obdStatus.text = statusText
        latestLive = if (awake) state else ObdLiveState.unavailable
        val details = compilePidDetails(latestLive, SystemClock.elapsedRealtime()).ifEmpty {
            latestLive.reading?.let { reading ->
                listOfNotNull(reading.rpm?.let { "$it RPM" }, reading.coolantC?.let { "$it °C" },
                    (reading.moduleVoltage ?: reading.adapterVoltage)?.let {
                        activity.getString(R.string.settings_obd_live_voltage, it)
                    }).joinToString(" · ")
            }.orEmpty()
        }
        view.obdLiveReading.visibility = if (details.isNotEmpty()) View.VISIBLE else View.GONE
        if (updateStatus && stage == ObdLiveStage.LIVE) view.obdProbeDetail.visibility = View.GONE
        if (view.obdLiveReading.text != details) view.obdLiveReading.text = details
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun selectedAdapterLabel(): String? {
        val saved = prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) ?: run {
            adapterLabelKey = null
            adapterLabel = null
            return null
        }
        val cacheKey = "$saved|${java.util.Locale.getDefault().toLanguageTag()}"
        if (cacheKey != adapterLabelKey) {
            val parsed = ObdDashboardTelemetry.parseAdapter(saved)
            val transport = when (parsed?.first) {
                ObdConnectionKind.CLASSIC -> activity.getString(R.string.settings_obd_transport_classic)
                ObdConnectionKind.BLE -> activity.getString(R.string.settings_obd_transport_ble)
                null -> null
            }
            adapterLabel = transport
            adapterLabelKey = cacheKey
            if (parsed != null) {
                val expectedKey = cacheKey
                val address = parsed.second
                scope?.launch {
                    val name = kotlinx.coroutines.withContext(discoveryIoDispatcher) {
                        runCatching { discovery.adapter?.getRemoteDevice(address)?.name }.getOrNull()
                    }?.takeIf(String::isNotBlank) ?: return@launch
                    if (adapterLabelKey != expectedKey) return@launch
                    adapterLabel = listOfNotNull(name, transport).joinToString(" · ").ifEmpty { null }
                    binding?.let { view ->
                        if (liveActive.value && !preserveStatusUntilLiveChange) {
                            renderLiveReading(view, latestLive, awake = JancarMcuEventMonitor.state.value.powerAwake)
                        }
                    }
                }
            }
        }
        return adapterLabel
    }

    private fun compilePidDetails(state: ObdLiveState, now: Long): String =
        (state.pids.keys + state.awaitingPids).sorted().joinToString("\n") { command ->
            val sample = state.pids[command]
            val label = when (command) {
                "ATRV" -> activity.getString(R.string.settings_obd_voltage_adapter)
                ObdMode01Pid.VOLTAGE.command -> activity.getString(R.string.settings_obd_voltage_ecu)
                ObdMode01Pid.SPEED.command -> activity.getString(R.string.settings_obd_speed_pid)
                ObdMode01Pid.FUEL_RATE.command -> activity.getString(R.string.settings_obd_fuel_pid)
                ObdMode01Pid.MAF.command -> activity.getString(R.string.settings_obd_maf_pid)
                ObdMode01Pid.MIL_STATUS.command -> activity.getString(R.string.settings_obd_mil_status_pid)
                ObdMode01Pid.MIL_DISTANCE.command -> activity.getString(R.string.settings_obd_mil_distance_pid)
                else -> "PID $command"
            }
            if (sample == null) {
                val message = when {
                    command !in state.awaitingPids -> R.string.settings_obd_pid_unsupported
                    command in ObdDashboardTelemetry.RECORDING_PIDS && ObdDiagnosticRecording.acceptingSessionId == null -> R.string.settings_obd_pid_in_recording
                    else -> R.string.settings_obd_pid_waiting
                }
                activity.getString(message, label)
            } else {
                val pid = ObdMode01Pid.fromCommand(command)
                val scaleLimit = pid?.scaleLimit == true
                val staticDiagnostic = scaleLimit || pid?.sessionOnce == true
                val value = when (sample.status) {
                    ObdPidStatus.OK -> when {
                        scaleLimit && sample.value?.toInt() == 0 -> activity.getString(R.string.settings_obd_pid_default_scale)
                        sample.milOn != null -> "${if (sample.milOn) "MIL ON" else "MIL OFF"} · ${sample.value} ${sample.unit}"
                        else -> "${sample.value} ${sample.unit}"
                    }
                    ObdPidStatus.NO_DATA -> activity.getString(R.string.settings_obd_pid_no_data)
                    ObdPidStatus.INVALID_RESPONSE -> activity.getString(R.string.settings_obd_pid_invalid)
                }
                val age = (now - sample.receivedAtMs).coerceAtLeast(0)
                val stale = if (!staticDiagnostic && sample.value != null && age > 5_000) " · " + activity.getString(R.string.settings_obd_pid_stale) else ""
                activity.getString(R.string.settings_obd_pid_details, label, value, sample.latencyMs,
                    sample.intervalMs?.toString() ?: "—", age) + stale
            }
        }

    private fun newTrace(operation: String): ObdTrace {
        val recording = ObdDiagnosticRecording.acceptingSessionId
        val canToken = CanBusDiagnosticLogger.activeSessionToken.takeIf { CanBusDiagnosticLogger.isAcceptingEvents }
        return ObdTrace { event ->
            if (recording != null) ObdDiagnosticRecording.log(recording, "OBD_PROBE $event")
            else if (canToken != null) CanBusDiagnosticLogger.logObd(event, canToken)
        }.apply { event("PROBE operation=$operation utc=${Instant.now()}") }
    }

    private fun applyEnabled(view: TabConnectionsObdBinding, enabled: Boolean) {
        setOperationActive(view, enabled && operation?.isActive == true)
        listOf(view.btnObdClassic, view.btnObdBle, view.btnObdSearch).forEach {
            it.isEnabled = enabled
            it.alpha = if (enabled) 1f else DISABLED_ALPHA
        }
        if (!enabled) {
            view.obdDevices.removeAllViews()
            devices.clear()
        }
        view.obdStatus.visibility = View.VISIBLE
        if (!liveActive.value) {
            view.obdStatus.setText(if (enabled) R.string.settings_obd_ready else R.string.settings_obd_disabled)
        }
        view.obdEmpty.visibility = if (liveActive.value) View.GONE else View.VISIBLE
    }

    private fun chooseKind(value: ObdConnectionKind) {
        val view = binding ?: return
        if (!obdEnabled() || kind == value) return
        disconnect()
        kind = value
        devices.clear()
        identifiedDevices.clear()
        view.obdDevices.removeAllViews()
        view.obdEmpty.visibility = android.view.View.VISIBLE
        view.obdStatus.setText(R.string.settings_obd_ready)
        styleKind(view)
    }

    private fun styleKind(view: TabConnectionsObdBinding) {
        styler.applySegmentOptionState(view.btnObdClassic, kind == ObdConnectionKind.CLASSIC)
        styler.applySegmentOptionState(view.btnObdBle, kind == ObdConnectionKind.BLE)
        if (!view.btnObdClassic.isEnabled) view.btnObdClassic.alpha = DISABLED_ALPHA
        if (!view.btnObdBle.isEnabled) view.btnObdBle.alpha = DISABLED_ALPHA
    }

    fun refreshTheme() {
        val view = binding ?: return
        val lightTheme = styler.isLightThemeActive()
        deviceIconState.clear()
        styleKind(view)
        for (i in 0 until view.obdDevices.childCount) {
            val row = view.obdDevices.getChildAt(i) as? TextView ?: continue
            val hasObdIcon = row.compoundDrawablesRelative[0] != null
            styler.applyLightThemeContrast(row)
            applyObdIcon(row, hasObdIcon, lightTheme)
        }
    }

    private fun search() {
        val view = binding ?: return
        if (!obdEnabled()) return
        adapterLabelKey = null
        adapterLabel = null
        view.obdStatus.visibility = View.VISIBLE
        val missing = ObdDiscovery.requiredPermissions().filter {
            ContextCompat.checkSelfPermission(activity, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            view.obdStatus.setText(R.string.settings_obd_permission_help)
            requestPermissions(missing.toTypedArray())
            return
        }
        val selectedKind = kind
        runOperation(view, allowReverse = true, restoreLiveStatus = false) {
            val preflightError = kotlinx.coroutines.withContext(discoveryIoDispatcher) {
                val adapter = discovery.adapter ?: return@withContext R.string.settings_obd_unavailable
                try {
                    if (!adapter.isEnabled) return@withContext R.string.settings_obd_bluetooth_off
                    if (android.os.Build.VERSION.SDK_INT < 31 &&
                        activity.getSystemService(LocationManager::class.java)?.isLocationEnabled != true) {
                        return@withContext R.string.settings_obd_location_off
                    }
                    null
                } catch (_: SecurityException) {
                    R.string.settings_obd_permission_help
                }
            }
            if (preflightError != null) {
                if (binding === view) view.obdStatus.setText(preflightError)
                return@runOperation
            }
            devices.clear()
            view.obdDevices.removeAllViews()
            view.obdEmpty.visibility = android.view.View.VISIBLE
            view.obdStatus.setText(R.string.settings_obd_scanning)
            try {
                ObdProbe.awaitSessionIdle(timeoutMs = 3_000L)
                checkStationary()
                discovery.scan(selectedKind) { device ->
                    if (binding === view && kind == selectedKind) addDevice(view, device)
                }
                if (binding === view) view.obdStatus.text = activity.getString(R.string.settings_obd_scan_complete, devices.size)
            } catch (blocked: ObdDashboardTelemetry.ManualReadBlocked) {
                throw blocked
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                if (binding === view && currentCoroutineContext().isActive) view.obdStatus.setText(R.string.settings_obd_permission_help)
            } catch (_: Exception) {
                if (binding === view && currentCoroutineContext().isActive) view.obdStatus.setText(R.string.settings_obd_scan_failed)
            }
        }
    }

    private fun addDevice(view: TabConnectionsObdBinding, observed: ObdDevice) {
        val existing = devices[observed.address]
        // shortcut: cap the diagnostic list at 40 devices; paginate if crowded sites require more.
        if (existing == null && devices.size == ObdDiscovery.MAX_DEVICES) return
        val row = existing ?: LayoutInflater.from(view.obdDevices.context).inflate(R.layout.item_obd_device, view.obdDevices, false) as TextView
        val nameFromScan = observed.name?.takeIf(String::isNotBlank) ?: row.tag as? String
        row.tag = nameFromScan
        val device = observed.copy(name = nameFromScan)
        val name = nameFromScan ?: activity.getString(R.string.settings_obd_unnamed)
        val type = activity.getString(if (kind == ObdConnectionKind.BLE) R.string.settings_obd_ble else R.string.settings_obd_classic)
        val signal = device.rssi?.let { activity.getString(R.string.settings_obd_rssi, it) }
            ?: activity.getString(if (device.bonded) R.string.settings_obd_paired else R.string.settings_obd_discovered)
        val identified = device.address in identifiedDevices
        val hasObdIcon = identified || device.isObdCandidate
        val details = when {
            identified -> activity.getString(R.string.settings_obd_device_identified, signal)
            device.isObdCandidate -> activity.getString(R.string.settings_obd_device_candidate, signal)
            else -> signal
        }
        row.text = activity.getString(R.string.settings_obd_device_row, name, type, device.address.takeLast(5), details)
        row.contentDescription = row.text
        val discoveredKind = kind
        row.setOnClickListener {
            if (binding === view && kind == discoveredKind) {
                drivingActionGuard.runWhenStationary { connect(device, discoveredKind) }
            }
        }
        devices[device.address] = row
        view.obdEmpty.visibility = android.view.View.GONE
        if (existing == null) {
            view.obdDevices.addView(row)
            styler.applyCommonTabStyle(row)
            styler.applyLightThemeContrast(row)
        }
        val lightTheme = styler.isLightThemeActive()
        val iconState = (if (hasObdIcon) 1 else 0) or (if (lightTheme) 2 else 0)
        if (existing == null || deviceIconState[device.address] != iconState) {
            applyObdIcon(row, hasObdIcon, lightTheme)
            deviceIconState[device.address] = iconState
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun connect(device: ObdDevice, selectedKind: ObdConnectionKind) {
        val view = binding ?: return
        if (!obdEnabled()) return
        val name = device.name?.takeIf(String::isNotBlank) ?: activity.getString(R.string.settings_obd_unnamed)
        startOperation(view) { _ ->
            val sessionTrace = newTrace("connect").apply {
                event("SESSION transport=$selectedKind")
            }
            trace = sessionTrace
            view.obdStatus.text = activity.getString(R.string.settings_obd_connecting, name)
            val transport = transport(selectedKind, device.address, sessionTrace)
            ObdProbe.run(
                port = transport,
                trace = sessionTrace,
                onLinked = { if (binding === view) view.obdStatus.text = activity.getString(R.string.settings_obd_linked, name) },
                onIdentity = {
                    if (binding === view && kind == selectedKind) {
                        view.obdStatus.setText(R.string.settings_obd_checking_ecu)
                        identifiedDevices += device.address
                        addDevice(view, device)
                    }
                },
                queryEcu = true,
                onResult = { result ->
                    if (binding === view) {
                        showProbeResult(view, name, result)
                        if (result.ecuConnected) {
                            ObdDashboardTelemetry.remember(prefs, selectedKind, device.address)
                        }
                    }
                }
            )
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun readFap() {
        val view = binding ?: return
        val saved = prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) ?: return
        val (selectedKind, address) = ObdDashboardTelemetry.parseAdapter(saved) ?: return
        runOperation(view, allowReverse = false, restoreLiveStatus = true, pausePolling = false) { powerRevision ->
            if (!obdEnabled() || prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) != saved) return@runOperation
            view.obdC4FapReading.setText(R.string.settings_obd_c4_fap_checking)
            // Keep manual ECU replies local to Export diagnostic, even during a combined recording.
            val sessionTrace = ObdTrace(maxLines = 300).apply { event("PROBE operation=fap utc=${Instant.now()}") }
            val session = ObdDashboardTelemetry.live(activity)
            val fapState = session.fap
            trace = sessionTrace
            view.obdStatus.setText(R.string.settings_obd_checking_ecu)
            fun publish(result: C4FapResult): Boolean {
                if (!fapState.publish(saved, powerRevision, result, trace = sessionTrace)) return false
                sessionTrace.event("FAP_RESULT utc=${Instant.now()} result=${result.diagnosticLabel}")
                return true
            }
            val live = session.states.value
            if (live.failure == null && (live.stage == ObdLiveStage.LIVE || live.stage == ObdLiveStage.READING_FAP)) {
                sessionTrace.event("SESSION transport=$selectedKind shared=true")
                try {
                    fapState.requestRead(saved, powerRevision, sessionTrace)
                } catch (timeout: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    publish(C4FapResult.TimedOut)
                    throw timeout
                } finally {
                    if (binding === view) resetC4FapReading(view)
                }
                return@runOperation
            }
            var publishedProbeResult = false
            try {
                session.pausePolling {
                    currentCoroutineContext().ensureActive()
                    if (!obdEnabled() || prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) != saved) return@pausePolling
                    val transport = transport(selectedKind, address, sessionTrace)
                    ObdProbe.run(transport, sessionTrace, queryC4Fap = true) { result ->
                        val outcome = result.c4FapResult ?: when (result.failureReason) {
                            EcuFailureReason.TIMEOUT, EcuFailureReason.ADAPTER_TIMEOUT, EcuFailureReason.SEND_TIMEOUT ->
                                C4FapResult.TimedOut
                            else -> C4FapResult.Unavailable
                        }
                        if (publish(outcome) && binding === view) {
                            publishedProbeResult = true
                            val label = selectedAdapterLabel() ?: activity.getString(R.string.settings_obd_unnamed)
                            showProbeResult(view, label, result)
                        }
                    }
                }
            } catch (timeout: ObdWriteTimeoutException) {
                currentCoroutineContext().ensureActive()
                if (!publishedProbeResult) publish(C4FapResult.TimedOut)
                throw timeout
            } catch (timeout: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (!publishedProbeResult) publish(C4FapResult.TimedOut)
                throw timeout
            } catch (blocked: ObdDashboardTelemetry.ManualReadBlocked) {
                throw blocked
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (!publishedProbeResult) publish(C4FapResult.Unavailable)
                throw failure
            } finally {
                if (binding === view) resetC4FapReading(view)
            }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun transport(kind: ObdConnectionKind, address: String, trace: ObdTrace): ObdTransport {
        val port = kotlinx.coroutines.withContext(discoveryIoDispatcher) {
            val adapter = discovery.adapter ?: error("Bluetooth unavailable")
            val remote = adapter.getRemoteDevice(address)
            when (kind) {
                ObdConnectionKind.CLASSIC -> ClassicObdTransport(remote, adapter)
                ObdConnectionKind.BLE -> BleObdTransport(activity, remote, trace::event)
            }
        }
        // The probe can wait for the previous ELM session to close before connecting.
        return object : ObdTransport by port {
            override suspend fun connect() {
                checkStationary()
                port.connect()
            }
        }
    }

    private fun checkStationary() {
        if (DrivingActionSignals.currentState() == DrivingState.MOVING) throw ObdDashboardTelemetry.ManualReadBlocked()
    }

    private fun resetC4FapReading(view: TabConnectionsObdBinding) {
        val attempt = ObdDashboardTelemetry.live(activity).fap.current()
        view.obdC4FapReading.text = attempt?.let { activity.formatObdDiagnostic(it) }
            ?: activity.getString(if (ObdDashboardTelemetry.hasConfiguredAdapter(prefs))
                R.string.settings_obd_c4_fap_waiting else R.string.settings_obd_c4_fap_ready)
        val values = attempt?.diagnostics?.diagnosticValues.orEmpty()
        view.obdFapExtra.visibility = if (values.isEmpty()) View.GONE else View.VISIBLE
        view.obdFapExtra.text = activity.formatObdExtraValues(values)
    }

    private fun startOperation(
        view: TabConnectionsObdBinding,
        allowReverse: Boolean = true,
        block: suspend (Long) -> Unit
    ) = runOperation(view, allowReverse, restoreLiveStatus = true, block = block)

    private fun runOperation(
        view: TabConnectionsObdBinding,
        allowReverse: Boolean,
        restoreLiveStatus: Boolean,
        pausePolling: Boolean = true,
        block: suspend (Long) -> Unit
    ) {
        val power = JancarMcuEventMonitor.state.value
        fun canRun(state: McuState): Boolean =
            state.powerAwake && state.powerRevision == power.powerRevision &&
                (allowReverse || !state.reverseActive) &&
                DrivingActionSignals.currentState() != DrivingState.MOVING
        if (!canRun(power)) return
        val currentScope = scope ?: return
        operation?.cancel()
        view.obdProbeDetail.visibility = View.GONE
        val next = currentScope.launch(start = CoroutineStart.LAZY) operation@ {
            operationLock.withLock {
                if (!canRun(JancarMcuEventMonitor.state.value)) {
                    if (binding === view && operation === coroutineContext[Job]) {
                        setOperationActive(view, false, restoreLiveStatus = false)
                        view.obdStatus.setText(R.string.settings_obd_disconnected)
                    }
                    return@withLock
                }
                val powerObserver = launch(start = CoroutineStart.UNDISPATCHED) {
                    JancarMcuEventMonitor.state.first { !canRun(it) }
                    if (binding === view && operation === this@operation.coroutineContext[Job]) {
                        setOperationActive(view, false, restoreLiveStatus = false)
                        view.obdStatus.setText(R.string.settings_obd_disconnected)
                    }
                    this@operation.cancel()
                }
                var showedFailure = false
                try {
                    ensureActive()
                    if (!pausePolling) block(power.powerRevision)
                    else ObdDashboardTelemetry.live(activity).pausePolling {
                        ensureActive()
                        block(power.powerRevision)
                    }
                }
                catch (_: ObdDashboardTelemetry.ManualReadBlocked) {
                    showedFailure = true
                    if (binding === view && isActive) view.obdStatus.text = "Disponible con el vehículo detenido"
                }
                catch (failure: ObdWriteTimeoutException) { showedFailure = true; showFailure(view, R.string.settings_obd_send_timeout, failure) }
                catch (failure: TimeoutCancellationException) { showedFailure = true; showFailure(view, R.string.settings_obd_timeout, failure) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: SecurityException) { showedFailure = true; showFailure(view, R.string.settings_obd_permission_help, failure) }
                catch (failure: ObdUnsupportedGattException) { showedFailure = true; showFailure(view, R.string.settings_obd_gatt_unsupported, failure) }
                catch (failure: ObdIdentityException) { showedFailure = true; showFailure(view, R.string.settings_obd_unrecognized, failure) }
                catch (failure: Exception) { showedFailure = true; showFailure(view, R.string.settings_obd_failed, failure) }
                finally {
                    powerObserver.cancel()
                    if (binding === view && operation === this@operation.coroutineContext[Job]) {
                        setOperationActive(view, false, restoreLiveStatus = restoreLiveStatus && !showedFailure)
                    }
                }
            }
        }
        operation = next
        setOperationActive(view, true)
        next.start()
    }

    private suspend fun showFailure(view: TabConnectionsObdBinding, message: Int, failure: Exception) {
        val typeName = (failure as? java.io.IOException)?.diagnosticObdType() ?: failure.javaClass.simpleName
        trace.event("ERROR $typeName: ${failure.message}")
        if (binding === view && currentCoroutineContext().isActive) view.obdStatus.setText(message)
    }

    internal fun showProbeResult(view: TabConnectionsObdBinding, name: String, result: ObdProbeResult) {
        val fapFailed = result.c4FapResult != null && result.c4FapResult !is C4FapResult.Success
        val partial = result.failureReason != null || !result.ecuConnected || fapFailed
        view.obdStatus.setText(if (partial) R.string.settings_obd_live_unavailable else R.string.settings_obd_ecu_responded)
        view.obdStatus.visibility = View.VISIBLE
        view.obdProbeDetail.text = if (partial) formatProbeResult(name, result) else ""
        view.obdProbeDetail.visibility = if (partial) View.VISIBLE else View.GONE
    }

    internal fun formatProbeResult(name: String, result: ObdProbeResult): String {
        val voltage = result.metrics.voltage?.let { String.format(java.util.Locale.US, "%.1fV", it) }
        val failure = result.failureReason
        if (result.ecuConnected || failure == EcuFailureReason.RESPONSE_PENDING) {
            val parts = listOfNotNull(
                voltage,
                result.metrics.rpm?.let { "$it RPM" },
                result.metrics.coolantTempC?.let { "$it°C" },
                result.metrics.speedKmh?.let { "$it km/h" },
                result.metrics.engineLoadPercent?.let { activity.getString(R.string.settings_obd_live_load, it.toInt()) }
            )
            val summary = if (parts.isEmpty()) "" else " (${parts.joinToString(" · ")})"
            return if (failure == null) {
                activity.getString(R.string.settings_obd_ecu_ok, name, result.identity, summary)
            } else {
                activity.getString(R.string.settings_obd_ecu_partial, name, result.identity, reasonString(failure), summary)
            }
        }

        if (failure == EcuFailureReason.NEGATIVE_RESPONSE) {
            return activity.getString(R.string.settings_obd_ecu_rejected, name, result.identity, voltage?.let { " · $it" }.orEmpty())
        }
        val template = when (failure) {
            EcuFailureReason.SEND_TIMEOUT -> R.string.settings_obd_adapter_send_failed
            EcuFailureReason.ADAPTER_TIMEOUT -> R.string.settings_obd_adapter_offline
            else -> R.string.settings_obd_ecu_offline
        }
        val reason = reasonString(failure ?: EcuFailureReason.NO_DATA)
        val detail = if (voltage == null) reason else "$reason · $voltage"
        return activity.getString(template, name, result.identity, detail)
    }

    private fun reasonString(reason: EcuFailureReason): String = when (reason) {
        EcuFailureReason.NO_DATA -> activity.getString(R.string.settings_obd_fail_no_data)
        EcuFailureReason.UNABLE_TO_CONNECT -> activity.getString(R.string.settings_obd_fail_unable_to_connect)
        EcuFailureReason.BUS_INIT_ERROR -> activity.getString(R.string.settings_obd_fail_bus_init)
        EcuFailureReason.CAN_ERROR -> activity.getString(R.string.settings_obd_fail_can_error)
        EcuFailureReason.NEGATIVE_RESPONSE -> activity.getString(R.string.settings_obd_fail_negative_response)
        EcuFailureReason.RESPONSE_PENDING -> activity.getString(R.string.settings_obd_response_pending)
        EcuFailureReason.TIMEOUT, EcuFailureReason.ADAPTER_TIMEOUT -> activity.getString(R.string.settings_obd_fail_timeout)
        EcuFailureReason.SEND_TIMEOUT -> activity.getString(R.string.settings_obd_fail_send_timeout)
        EcuFailureReason.UNKNOWN -> activity.getString(R.string.settings_obd_fail_unknown)
    }

    private fun disconnect(forgetAdapter: Boolean = false) {
        if (forgetAdapter) ObdDashboardTelemetry.forget(prefs)
        operation?.cancel()
        operation = null
        binding?.let {
            setOperationActive(it, false, restoreLiveStatus = false)
            it.obdProbeDetail.visibility = View.GONE
            it.obdStatus.visibility = View.VISIBLE
            it.obdStatus.setText(R.string.settings_obd_disconnected)
            resetC4FapReading(it)
        }
    }

    companion object {
        private const val DISABLED_ALPHA = 0.45f
        private val operationLock = Mutex()

        internal fun applyObdIcon(row: TextView, visible: Boolean, lightTheme: Boolean) {
            val icon = if (visible) {
                ContextCompat.getDrawable(row.context, if (lightTheme) R.drawable.obd_b else R.drawable.obd_w)?.apply {
                    val size = (48 * row.resources.displayMetrics.density).toInt()
                    setBounds(0, 0, size, size)
                }
            } else null
            row.compoundDrawableTintList = null
            row.setCompoundDrawablesRelative(icon, null, null, null)
            row.compoundDrawablePadding = if (visible) (12 * row.resources.displayMetrics.density).toInt() else 0
        }
    }
}
