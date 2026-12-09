package com.lyne.adas.l1.config

/**
 * Which inference backend the driver wants to try FIRST. AUTO keeps the measured choice (the engine
 * times every candidate and remembers the fastest); everything else is an explicit override that is
 * used if it builds and validates, and silently falls back to the automatic order if it does not -
 * the app never loses inference because of a setting.
 */
enum class BackendChoice(val label: String, val blurb: String) {
    AUTO("自动", "逐个实测后端，取最快的一个"),
    GPU("GPU", "优先用 GPU：CPU 留给相机与界面，发热更低；不支持时自动回退"),
    NNAPI("NNAPI", "优先用系统 NPU/NNAPI：延迟低，但部分机型实现比 CPU 慢"),
    CPU("CPU", "只用 XNNPACK 多线程 CPU：最稳、兼容性最好，最占 CPU 也最热"),
}