# 车机分支（car-headunit）

这条分支从 `main`（v2.3）切出，**只做车机侧的两件事**，主线代码与主线行为不受影响：

1. **CarAppService（Android Auto / 车机模板应用）**：让 Lyne 能在提供了 Android Auto 宿主的车机上以模板卡片形式被拉起。
2. **设备与摄像头自检报告**：一次运行就能把「这台车机到底向应用暴露了什么摄像头」导出成文本，用来决定下一步该写哪种采集路径。

> 先把话说清楚：**CarAppService 不会让摄像头出现**。它是车机模板 UI 的入口，需要有 Android Auto 宿主（手机投射或内置 Auto）。国内多数 Android 8.1 车机没有宿主，装上去这块代码不会被任何东西调用。真正决定 Lyne 能否在车机上跑的是第 2 项查出来的结论。

## 为什么先做自检，而不是直接写 UVC

车机上的「摄像头」有四种完全不同的来源，代码路径差别很大：

| 实际情况 | 应用侧能否直接用 | 需要的改造 |
|---|---|---|
| 走 Android Camera2 HAL（厂商把摄像头接进了标准摄像头服务） | 能，现有 CameraX 直接可用 | 无需改造 |
| USB UVC 摄像头（`/dev/video*` + USB class 14） | 不能，Camera2 看不到 | 需要 UVC 采集（libuvc + JNI，或成熟的三方 UVC 库），再把帧送进现有推理管线 |
| 倒车影像走 CVBS/AVM 私有通道 | 完全不能 | 需要厂商 SDK / 私有 HAL，公开手段基本无解 |
| 根本没有摄像头 | — | 只能外接 USB 摄像头，回到上一种情况 |

在不知道属于哪一种之前写 native 采集代码，等于闭着眼睛编：大概率编译能过、到机器上拿不到帧，而且没法验证。所以这条分支先给出一份可复现的证据。

## 怎么拿到自检报告（车机上操作）

1. 装这条分支构建出的 debug APK（包名 `com.lyne.adas.l1.debug`，会与 main 的 debug 包互相覆盖）：

   ```bash
   adb install -r LyneADAS-<tag>-debug.apk
   # 或用 U 盘拷贝后在车机文件管理器里点开安装
   ```

2. 打开 Lyne → 设置 → 高级 → 开发者选项 → **设备与摄像头自检** → 分享/导出。
3. 把导出的文本（或截图）发回。文档同样可以直接看：报告是纯文本，长这样：

   ```
   build: manufacturer=..., model=..., sdk=27, release=8.1.0, abis=[armeabi-v7a, arm64-v8a]
   camera2: count=0  (getCameraIdList 返回空)      <- 关键行
   usb: 1 device(s); uvcInterface=false; ...
   devNodes: /dev/video0 exists=false; ...
   backend: gpuDelegateSupported=..., nnapi=octets, ...
   verdict: ...
   ```

## 报告怎么读（判定规则）

- **`camera2: count > 0`** → 车机把摄像头交给了标准服务，现有代码就能用。若仍黑屏，问题在权限/预览尺寸/旋转，属于可修的 bug。
- **`camera2: count = 0` 且 `uvcInterface=true` 或 `devNodes` 里有 `/dev/video*`** → 典型的 UVC 场景，下一步在这条分支上加 UVC 采集源。
- **两者都没有** → 该车机没有向应用暴露摄像头。可行方向只有：外接 USB 摄像头（回到 UVC）、或拿到厂商的私有 SDK。软件层面无法凭空造出图像。

## CarAppService 这块到底做了什么

- `app/src/main/java/com/lyne/adas/l1/car/LyneCarAppService.kt`：`CarAppService` + `Session` + 一个只读的 `MessageTemplate` 屏幕，内容说明 Lyne 只预警不控车、驾驶画面在手机/车机全屏 App 里。
- `AndroidManifest.xml`：注册 `androidx.car.app.CarAppService` 的 `<service>` 与库要求的 meta-data。
- `androidx.car.app:app` 依赖加入 `gradle/libs.versions.toml` 与 `app/build.gradle.kts`。

它不会改动驾驶主流程，也不会把 HUD 投到车机仪表：模板应用的画面由**宿主**渲染，能画什么由模板 API 决定，不是任意自定义 View。

**一个还没定的点（需要你拍板）**：`<intent-filter>` 里目前只有 `androidx.car.app.CarAppService` 这个 action，没有声明 `androidx.car.app.category.*`。很多宿主（包括 Android Auto 启动器）只列出声明了类别的应用，所以即便有宿主，Lyne 也可能不会出现在列表里。类别是「这个应用是什么」的对外声明（可选 `IOT` / `SETTINGS` / `POI` 等），报错的类别影响上架审核，属于产品定位决策，所以我没替你选。

## 如果要继续往前推

1. 先拿到自检报告。
2. 若是 UVC：在这条分支上新增一个采集源（USB 授权 → 打开 UVC 设备 → 取 YUV/MJPEG 帧 → 转成现有 `CameraFrame`），`FrameAnalyzer` 之后的推理、跟踪、融合、HUD 全部复用，不用改主线算法。
3. 若是私有通道：需要厂商提供的 SDK 或 HAL 文档，代码侧无法自行解决。

## 一个踩过的坑：car-app 的 Guava 会打掉 CameraX

`androidx.car.app:app:1.7.0` 的 POM 里带 `com.google.guava:guava:31.1-android`（runtime scope），而 Guava 会把 `com.google.guava:listenablefuture` 顶成那个**空的** `9999.0-empty-to-avoid-conflict-with-guava` 桩包。CameraX 的 `ProcessCameraProvider` API 返回 `ListenableFuture`，一旦这个类从**编译**类路径消失，`CameraController.kt` 会报一片 `Unresolved reference: addListener / bindToLifecycle / unbindAll`——看起来像 CameraX 坏了，实际是依赖冲突。

修法（本分支已做）：把 `com.google.guava:guava:31.1-android` 显式声明为 `implementation`，让 `ListenableFuture` 重新出现在编译类路径上；它本来就是运行时已有的构件，不新增体积。同时给 R8 加了 `-dontwarn com.google.common.**`。

## 与主线的关系

- 这条分支不改 `main` 的任何行为；合并与否由你决定，主线（v2.3）保持干净。
- 分支产物与主线 debug 包同名同签名，安装会互相覆盖，注意别把主线的 debug 包顶掉。
