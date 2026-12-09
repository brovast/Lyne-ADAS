package com.lyne.adas.l1.camera

/**
 * One camera device as the OS reports it. Marketing names ("超广角", "长焦") are not exposed to
 * apps, so the label carries what can be measured: facing, focal length, sensor pixels and the id.
 *
 * [selectable] is false when the system lists the device but CameraX cannot open it for a third-party
 * app (some ROMs keep the auxiliary rear lenses for their own camera app). Such entries are shown,
 * greyed out, so the driver sees the whole hardware instead of a silently shortened list.
 */
data class CameraChoice(
    val id: String,
    val backFacing: Boolean,
    val focalMm: Float,
    val mp: Int = 0,
    val selectable: Boolean = true,
    /** True when the id is only reachable as a physical lens behind a logical camera. */
    val physicalOnly: Boolean = false,
) {
    val label: String
        get() {
            if (physicalOnly) return "物理镜头（#$id）"
            val side = if (backFacing) "后置" else "前置"
            val focal = if (focalMm > 0f) " · %.1fmm".format(focalMm) else ""
            val mega = if (mp > 0) " · ${mp}MP" else ""
            return "$side$focal$mega（#$id）"
        }
}