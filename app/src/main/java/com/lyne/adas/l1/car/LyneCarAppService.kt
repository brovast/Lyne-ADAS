package com.lyne.adas.l1.car

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * Car App Library entry point for Android Auto and car head units that ship a Car App host.
 *
 * A host binds this service, hands it a CarContext and renders the templates returned by
 * [LyneCarSession]. Nothing here touches the camera, the inference pipeline or vehicle control:
 * the screen is informational only and Lyne keeps its warning-only role.
 *
 * Reality check: the service is started only when a Car App host is installed and the user opens
 * Lyne from it. Android Auto is not available in mainland China and most Chinese head units ship
 * no Car App host at all, so on those devices this code never runs and nothing changes.
 */
class LyneCarAppService : CarAppService() {

    override fun onCreateSession(): Session = LyneCarSession()

    /**
     * The screen exposes no privileged data, so any host is accepted. A production app would pin
     * the host package and signature with HostValidator.Builder instead.
     */
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
}
