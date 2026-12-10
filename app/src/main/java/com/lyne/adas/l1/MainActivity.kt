package com.lyne.adas.l1

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.togetherWith
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lyne.adas.l1.config.DayNightMode
import com.lyne.adas.l1.config.HomeLauncher
import com.lyne.adas.l1.config.SettingsStore
import com.lyne.adas.l1.startup.CarConnectPolicy
import com.lyne.adas.l1.startup.CarConnectReceiver
import com.lyne.adas.l1.ui.BtDeviceChoice
import com.lyne.adas.l1.ui.CarReminderCard
import com.lyne.adas.l1.ui.DisclaimerScreen
import com.lyne.adas.l1.pipeline.AdasController
import com.lyne.adas.l1.ui.CalibrationScreen
import com.lyne.adas.l1.ui.HudScreen
import com.lyne.adas.l1.ui.OnboardingScreen
import com.lyne.adas.l1.ui.ClipsScreen
import com.lyne.adas.l1.ui.SessionScreen
import com.lyne.adas.l1.ui.SettingsScreen
import com.lyne.adas.l1.ui.TripsScreen
import com.lyne.adas.l1.ui.theme.LyneTheme

class MainActivity : ComponentActivity() {

    private lateinit var controller: AdasController
    private lateinit var previewView: PreviewView
    private val cameraGranted = mutableStateOf(false)
    private val locationGranted = mutableStateOf(false)
    private val locationOn = mutableStateOf(true)
    /** Asked once per time the app comes to the foreground, so declining isn't met with a nag loop. */
    private var askedLocationThisVisit = false
    private val onboarded = mutableStateOf(false)
    private val disclaimerOk = mutableStateOf(false)

    // Home screen (launcher) role: opt-in, and read back from the platform so the switch never
    // claims something the system settings could have changed behind our back.
    private val launcherOffered = mutableStateOf(false)
    private val launcherIsHome = mutableStateOf(false)
    /** Bumped by every Home press that lands back here, so the HUD comes back to the front. */
    private val homePresses = mutableStateOf(0)

    // "Remind me when my car connects" (Bluetooth) setting.
    private lateinit var settings: SettingsStore
    private val carReminder = mutableStateOf(false)
    private val carAddress = mutableStateOf<String?>(null)
    private val carStatus = mutableStateOf<String?>(null)

    private val carPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onCarPermissionsResult() }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            cameraGranted.value = grants[Manifest.permission.CAMERA] ?: hasCamera()
            refreshLocationState()
            if (locationGranted.value) { controller.onLocationPermissionGranted(); promptLocationOn() }
            maybeStart()
        }

    /** Google Play services' one-tap "Turn on location" system dialog. */
    private val locationSettingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { refreshLocationState() }

    /** The platform's own "make Lyne the home app?" dialog (API 29+); declining leaves the HUD as it is. */
    private val homeRoleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { syncLauncher() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        goImmersive()
        controller = AdasController(this, this)
        previewView = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        cameraGranted.value = hasCamera()
        refreshLocationState()
        onboarded.value = controller.isOnboarded()
        disclaimerOk.value = !controller.needsDisclaimer()
        settings = SettingsStore(this)
        syncCarReminder()
        syncLauncher()

        setContent { Root() }
        // First run: permissions are asked on the onboarding Permissions step, after explaining why.
    }

    @Composable
    private fun Root() {
        val state by controller.state.collectAsStateWithLifecycle()
        // The manifest no longer forces the screen on: the Display setting drives the window flag
        // instead, so the switch can actually turn it off.
        LaunchedEffect(state.keepScreenOn) {
            if (state.keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        LyneTheme(night = state.isNight) {
            var screen by remember { mutableStateOf(Screen.HUD) }
            // Where back returns to for screens reachable from more than one place.
            var clipsBack by remember { mutableStateOf(Screen.SESSION) }
            var calibBack by remember { mutableStateOf(Screen.HUD) }
            var config by remember { mutableStateOf(controller.currentConfig()) }

            // As the phone's home screen Back must not dump the driver on an empty screen: it returns
            // to the HUD and stops there. Everywhere else Back keeps its usual meaning.
            BackHandler(enabled = launcherIsHome.value) { if (screen != Screen.HUD) screen = Screen.HUD }
            // Home key while Lyne is already up (singleTask) resumes the driving screen, not the page
            // the driver happened to leave behind.
            LaunchedEffect(homePresses.value) { if (homePresses.value > 0 && screen != Screen.HUD) screen = Screen.HUD }

            // First-run onboarding gates everything until completed.
            if (!onboarded.value) {
                OnboardingScreen(
                    cameraGranted = cameraGranted.value,
                    locationGranted = locationGranted.value,
                    locationOn = locationOn.value,
                    onTurnOnLocation = { promptLocationOn(force = true) },
                    vehicle = state.vehiclePreset,
                    onPickVehicle = { v -> controller.setCameraHeight(v.cameraHeightM, v) },
                    disclaimerAccepted = disclaimerOk.value,
                    onAcceptDisclaimer = { controller.acceptDisclaimer(); disclaimerOk.value = true },
                    onRequestPermissions = { requestPermissions() },
                    onFinish = {
                        controller.setOnboarded(); onboarded.value = true; maybeStart()
                    },
                )
                return@LyneTheme
            }

            // A changed safety disclaimer must be re-accepted before the HUD starts.
            if (!disclaimerOk.value) {
                DisclaimerScreen(onAccept = { controller.acceptDisclaimer(); disclaimerOk.value = true; maybeStart() })
                return@LyneTheme
            }

            androidx.compose.animation.AnimatedContent(
                screen,
                transitionSpec = {
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160))
                },
                label = "screen",
            ) { current -> when (current) {
                Screen.HUD -> HudScreen(
                    state = state,
                    previewView = previewView,
                    onToggleMute = { controller.toggleMute() },
                    onOpenCalibration = { calibBack = Screen.HUD; screen = Screen.CALIB },
                    onOpenSettings = { screen = Screen.SETTINGS },
                    onOpenSession = { screen = Screen.SESSION },
                    onCycleDayNight = { controller.setDayNightMode(nextMode(state.dayNightMode)) },
                    onFixLocation = ::fixLocation,
                )
                Screen.SETTINGS -> SettingsScreen(
                    state = state,
                    config = config,
                    onApplyConfig = { config = it; controller.applyConfig(it) },
                    onSetSensitivity = { controller.setSensitivity(it); config = controller.currentConfig() },
                    onSetTier = { controller.setTierOverride(it) },
                    onSetDayNight = { controller.setDayNightMode(it) },
                    onTogglePerf = { controller.togglePerf() },
                    onToggleKeepScreenOn = { controller.toggleKeepScreenOn() },
                    onShareAccuracyLog = { controller.shareAccuracyLog() },
                    onClose = { screen = Screen.HUD },
                    onSetLocationSource = { controller.setLocationSource(it) },
                    onSetConstellation = { controller.setConstellation(it) },
                    onSetCamera = { controller.setCamera(it) },
                    onSetBackend = { controller.setBackend(it) },
                    onOpenCalibration = { calibBack = Screen.SETTINGS; screen = Screen.CALIB },
                    onOpenClips = { clipsBack = Screen.SETTINGS; screen = Screen.CLIPS },
                    launcherOffered = launcherOffered.value,
                    launcherIsHome = launcherIsHome.value,
                    onSetLauncher = ::setLauncher,
                    onOpenHomeAppSettings = { HomeLauncher.openHomeAppSettings(this@MainActivity) },
                    extraCards = {
                        CarReminderCard(
                            enabled = carReminder.value,
                            chosenAddress = carAddress.value,
                            status = carStatus.value,
                            pairedDevices = ::pairedDevices,
                            onToggle = ::setCarReminder,
                            onChoose = { d ->
                                settings.carDeviceAddress = d?.address; settings.carDeviceName = d?.name
                                carAddress.value = d?.address
                            },
                        )
                    },
                )
                Screen.CALIB -> CalibrationScreen(
                    state = state,
                    onSetFov = { controller.setFovOverride(it) },
                    onSetScale = { controller.setDistanceScale(it) },
                    onSetHeight = { h, preset -> controller.setCameraHeight(h, preset) },
                    onSetAutoCal = { controller.setAutoCal(it) },
                    onResetAutoCal = { controller.resetAutoCal() },
                    onStartRangeCheck = { controller.startRangeCheck(it) },
                    onShareAccuracy = { controller.shareAccuracyLog() },
                    onClose = { screen = calibBack },
                )
                Screen.SESSION -> SessionScreen(
                    state = state,
                    onExport = { controller.shareRovix() },
                    onOpenTrips = { screen = Screen.TRIPS },
                    onOpenClips = { clipsBack = Screen.SESSION; screen = Screen.CLIPS },
                    onClose = { screen = Screen.HUD },
                )
                Screen.TRIPS -> TripsScreen(
                    trips = remember(screen) { controller.recentTrips() },
                    onClose = { screen = Screen.SESSION },
                )
                Screen.CLIPS -> ClipsScreen(
                    clips = remember(screen) { controller.listClips() },
                    onPlay = { controller.playClip(it) },
                    onShare = { controller.shareClip(it) },
                    onClose = { screen = clipsBack },
                )
            } }
        }
    }

    private fun nextMode(m: DayNightMode): DayNightMode = when (m) {
        DayNightMode.AUTO -> DayNightMode.DAY
        DayNightMode.DAY -> DayNightMode.NIGHT
        DayNightMode.NIGHT -> DayNightMode.AUTO
    }

    /** Full-screen HUD: hide status/navigation bars; a swipe from the edge shows them briefly. */
    private fun goImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    /** A 180-degree flip is a configuration change without a recreate: re-apply the immersive flags. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        goImmersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    override fun onStart() {
        super.onStart(); syncCarReminder(); maybeStart()
        refreshLocationState()
        // Every time the driver opens Lyne: without location there is no speed, and the warnings
        // can't tell oncoming or passing traffic from a hazard. Ask for what's missing.
        if (onboarded.value && !askedLocationThisVisit) {
            askedLocationThisVisit = true
            when {
                !cameraGranted.value || !locationGranted.value -> requestPermissions()
                !locationOn.value -> promptLocationOn()
            }
        }
    }
    override fun onResume() { super.onResume(); refreshLocationState(); syncLauncher() }
    override fun onStop() { super.onStop(); controller.stop(); askedLocationThisVisit = false }
    override fun onDestroy() { super.onDestroy(); controller.release() }

    /** The Home key re-delivers the HOME intent to the running instance instead of starting a new one. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses.value++
    }

    private fun maybeStart() {
        if (onboarded.value && disclaimerOk.value && cameraGranted.value) controller.start(previewView)
    }

    // --- Home screen (launcher) role ---

    private fun syncLauncher() {
        launcherOffered.value = HomeLauncher.isOffered(this)
        launcherIsHome.value = HomeLauncher.isDefaultHome(this)
    }

    /**
     * Settings switch. On: Lyne becomes a home candidate and the platform is asked to make it the
     * home (its own dialog where it has one, else its home-app page). Off: the alias is withdrawn and
     * the phone's launcher gets the Home key back immediately.
     */
    private fun setLauncher(on: Boolean) {
        if (!on) { HomeLauncher.returnToSystemLauncher(this); syncLauncher(); return }
        if (!HomeLauncher.setOffered(this, true)) return
        syncLauncher()
        val request = HomeLauncher.roleRequestIntent(this)
        if (request != null) homeRoleLauncher.launch(request) else HomeLauncher.openHomeAppSettings(this)
    }

    // --- Car Bluetooth reminder ---

    private fun missingCarPermissions(): List<String> = CarConnectReceiver.requiredPermissions().filter {
        ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
    }

    /** Re-check on launch: permissions can be revoked from system settings at any time. */
    private fun syncCarReminder() {
        val wanted = settings.carReminder
        val btOk = CarConnectReceiver.hasBluetoothPermission(this)
        CarConnectReceiver.setEnabled(this, wanted && btOk)
        carReminder.value = wanted
        carAddress.value = settings.carDeviceAddress
        carStatus.value = when {
            !wanted -> null
            !btOk -> "蓝牙权限处于关闭状态，Lyne 无法感知车辆连接。请在系统设置中为 Lyne 允许“附近的设备”权限。"
            !CarConnectReceiver.canPostNotifications(this) -> "Lyne 的通知被禁用，提醒无法弹出。请在系统设置中允许通知。"
            else -> null
        }
    }

    private fun setCarReminder(on: Boolean) {
        if (!on) {
            settings.carReminder = false
            syncCarReminder()
            return
        }
        val missing = missingCarPermissions()
        if (missing.isEmpty()) enableCarReminder() else carPermLauncher.launch(missing.toTypedArray())
    }

    private fun onCarPermissionsResult() {
        when {
            !CarConnectReceiver.hasBluetoothPermission(this) -> {
                settings.carReminder = false; syncCarReminder()
                carStatus.value = "没有蓝牙（“附近的设备”）权限，Lyne 无法判断车辆何时连接。提醒已保持关闭。"
            }
            !CarConnectReceiver.canPostNotifications(this) -> {
                settings.carReminder = false; syncCarReminder()
                carStatus.value = "没有通知权限，提醒无法弹出。提醒已保持关闭。"
            }
            else -> enableCarReminder()
        }
    }

    private fun enableCarReminder() {
        CarConnectReceiver.ensureChannel(this)
        settings.carReminder = true
        syncCarReminder()
    }

    /** Paired devices, car stereos / hands-free kits first. Empty without Bluetooth permission. */
    @SuppressLint("MissingPermission")
    private fun pairedDevices(): List<BtDeviceChoice> {
        if (!CarConnectReceiver.hasBluetoothPermission(this)) return emptyList()
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return try {
            adapter.bondedDevices.orEmpty()
                .sortedWith(compareBy({ !CarConnectPolicy.isCarClass(it.bluetoothClass?.deviceClass) }, { it.name ?: it.address }))
                .map { BtDeviceChoice(it.name ?: it.address, it.address) }
        } catch (_: SecurityException) { emptyList() }
    }

    private fun hasCamera(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissions() {
        permLauncher.launch(arrayOf(Manifest.permission.CAMERA) + LOCATION_PERMS)
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun isLocationServiceOn(): Boolean {
        val lm = getSystemService(android.location.LocationManager::class.java) ?: return true
        return try { androidx.core.location.LocationManagerCompat.isLocationEnabled(lm) } catch (_: Throwable) { true }
    }

    private fun refreshLocationState() {
        locationGranted.value = hasLocationPermission()
        locationOn.value = isLocationServiceOn()
    }

    /**
     * Location switched off in quick settings: show the system "Turn on location" dialog (one tap,
     * stays in Lyne). Falls back to the location settings page if Play services can't resolve it.
     * [force] re-asks even if the driver already declined during this visit (an explicit button).
     */
    private fun promptLocationOn(force: Boolean = false) {
        if (!hasLocationPermission() || isLocationServiceOn()) return
        if (!force && locationPromptOpen) return
        locationPromptOpen = true
        val req = com.google.android.gms.location.LocationRequest.Builder(
            com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, 1000L,
        ).build()
        val settingsReq = com.google.android.gms.location.LocationSettingsRequest.Builder()
            .addLocationRequest(req).setAlwaysShow(true).build()
        com.google.android.gms.location.LocationServices.getSettingsClient(this)
            .checkLocationSettings(settingsReq)
            .addOnSuccessListener { locationPromptOpen = false; refreshLocationState() }
            .addOnFailureListener { e ->
                locationPromptOpen = false
                if (e is com.google.android.gms.common.api.ResolvableApiException) {
                    try {
                        locationSettingsLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(e.resolution).build())
                        return@addOnFailureListener
                    } catch (_: Throwable) {}
                }
                try { startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } catch (_: Throwable) {}
            }
    }
    private var locationPromptOpen = false

    /** Tapped the "Location is off" chip: ask again, or open Lyne's settings if it was denied for good. */
    private fun fixLocation() {
        refreshLocationState()
        when {
            locationGranted.value -> promptLocationOn(force = true)
            shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) -> permLauncher.launch(LOCATION_PERMS)
            else -> try {
                startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", packageName, null)))
            } catch (_: Throwable) { permLauncher.launch(LOCATION_PERMS) }
        }
    }

    private companion object {
        val LOCATION_PERMS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    private enum class Screen { HUD, SETTINGS, CALIB, SESSION, TRIPS, CLIPS }
}
