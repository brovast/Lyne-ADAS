package com.lyne.adas.l1.config

/**
 * First-run safety disclaimer. The user must explicitly accept it before the HUD starts. Acceptance
 * is stored with [VERSION]; bump the version whenever [POINTS] change meaningfully so every user is
 * asked again.
 */
object SafetyDisclaimer {
    const val VERSION = 1

    const val TITLE = "出车之前"

    val POINTS: List<String> = listOf(
        "仅提示：Lyne 从不刹车、转向，也不会以任何方式控制你的车辆。",
        "未经认证：Lyne 不是经过认证的安全系统，也不能替代车辆自带的驾驶辅助功能。",
        "请目视前方路况。行车中不要看手机或操作手机；安全驾驶始终由你负责。",
        "请把手机牢固固定在不会遮挡视线、安全气囊或操作部件的位置，并遵守当地关于手机支架的法规。",
        "Lyne 可能漏检或预警偏晚，尤其在夜间、雨天、强光或异常车流中。绝不要依赖它来保证安全。",
    )

    const val ACCEPT_LABEL = "我已了解"

    /** True if the user has not yet accepted the current disclaimer text. */
    fun needsAcceptance(acceptedVersion: Int): Boolean = acceptedVersion < VERSION
}
