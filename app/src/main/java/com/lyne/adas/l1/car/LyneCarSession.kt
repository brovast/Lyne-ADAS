package com.lyne.adas.l1.car

import android.content.Intent
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template

/**
 * A single-session car app: one informational screen and no navigation stack.
 *
 * Kept out of [LyneCarAppService] so the service stays a thin binder and the template can grow
 * later without touching the manifest-declared entry point.
 */
class LyneCarSession : Session() {

    override fun onCreateScreen(intent: Intent): Screen = LyneInfoScreen(carContext)
}

/**
 * The only screen the car app exposes. [MessageTemplate] is the cheapest template the library
 * offers: no map surface, no list data and no navigation state, so it renders on any host that
 * supports Car App API level 2.
 */
class LyneInfoScreen(context: CarContext) : Screen(context) {

    override fun onGetTemplate(): Template =
        MessageTemplate.Builder(MESSAGE)
            .setTitle(TITLE)
            .addAction(
                Action.Builder()
                    .setTitle("关闭")
                    .setOnClickListener { carContext.finishCarApp() }
                    .build(),
            )
            .build()

    private companion object {
        const val TITLE = "Lyne ADAS"

        /** User-visible copy in Simplified Chinese, matching the rest of the app's resources. */
        const val MESSAGE =
            "Lyne 只在检测到风险时提醒，不会控制车辆的转向、制动或油门。\n\n" +
                "本屏只是车机上的模板入口，实际驾驶画面在手机或车机的全屏 Lyne App 内。\n\n" +
                "本分支不改变主线的摄像头实现。"
    }
}
