# Lyne ADAS 中文说明

> 本文件对应根目录 [README](../../README.md) 的简体中文说明版。当两者出现冲突时，以根 README、`ARCHITECTURE.md` 与代码为准。

Lyne ADAS 是一套**只预警、不控车的 Level 1 驾驶辅助**。把手机横屏固定在挡风玻璃上，它就会持续观察前方道路：正在接近的车辆、路径上的行人与骑手、跟车过近、车道偏离，以及路边的限速标志。所有模型都在手机端推理，画面与数据不出设备，无需联网与账号。安装包只有一个，装好后按机型能力自动选档，从 2 GB 内存的入门机一路到旗舰机都能用。

## 这是什么

- 只做提示：语音、提示音、震动和 HUD 警示，任何情况下都不接管车辆。
- 端侧运行：无云端推理、无账号体系，断网可用。
- 一个 APK 自适应：由设备探测结果决定推理后端、模型分辨率与像素格式，不需要按机型分发版本。

## 技术路线概览

```
CameraX 采集（传感器时间戳）
  → 帧转换（ARGB_8888 / RGB_565，帧缓冲复用）
  → LiteRT 推理（NNAPI / GPU / XNNPACK 三种后端，装机探测后择优）
  → 跟踪与逆深度测距（地面平面几何 + 宽高先验，逐目标卡尔曼滤波）
  → 融合决策与时间门控（按秒计时，1 次事件 1 条预警）
  → HUD / 语音 / 事件录像 / CSV 日志
```

- 采集端不阻塞：相机分析器把每帧拷入池化缓冲后交给单条推理线程，忙时丢帧；分割另起线程。
- **推理后端是实测出来的，不是假设的**：`app/src/main/java/com/lyne/adas/l1/perf/DeviceProber.kt` 只负责装机能力探测（内存、CPU 核数、GPU 与 NNAPI 可用性、CPU 微基准）并据此判定档位；真正决定后端的是两处——`app/src/main/java/com/lyne/adas/l1/inference/DelegateFactory.kt` 构造 NNAPI / GPU / XNNPACK 三种 delegate（GPU 先过 CompatibilityList 检测，默认 fp16，激活值溢出时退回 fp32），`app/src/main/java/com/lyne/adas/l1/inference/LiteRtEngine.kt` 按候选顺序逐个 build，跑 warm-up 校验输出有效后计时择优（GPU 允许比最快的 CPU 慢 1.5 倍仍被选中）。
- 候选顺序由 `app/src/main/java/com/lyne/adas/l1/config/TierProfile.kt` 按档位给出：A/B 为 NNAPI → GPU → XNNPACK，C 只有 XNNPACK；测出的获胜后端按模型缓存，并持久化到 `lyne_backend` 偏好（系统或应用升级后重测），因此计时只发生一次，不是每次启动都重来。
- 测距与跟踪的数学细节（逆深度滤波、视锥单位、时间戳语义）见 [ARCHITECTURE.md](../../ARCHITECTURE.md)。

## 模型清单

下表只列 `app/src/main/assets/models/` 中实际随包发布的文件（清单同步于该目录内的 `README.txt`）：

| 文件 | 用途 | 格式 |
|---|---|---|
| `object_yolov8n_int8.tflite` | Tier A/B 目标检测（车辆、行人、骑手、动物等） | INT8 TFLite |
| `object_yolov8n_nano_int8.tflite` | Tier C 目标检测（输入分辨率更小） | INT8 TFLite |
| `drivable_twinlite.tflite` | 可行驶区域分割（绿色路面提示 + 车道偏离依据） | TFLite |
| `sign_mobilenetv3_int8.tflite` | 交通标志 / 限速分类 | INT8 TFLite |

标签文件 `object_labels.txt`、`sign_labels.txt` 同目录随包发布。模型缺失或加载失败不会崩溃：目标检测与标志分类退化为空桩（stub），车道偏离退化为经典 CV 路径。

## 一个 APK，所有机型

装机后执行一次能力探测（内存、CPU 核数、GPU、NNAPI、CPU 微基准），据此选出档位：

| | Tier A | Tier B | Tier C |
|---|---|---|---|
| 目标模型 | YOLOv8n 320 | YOLOv8n 256 | YOLOv8n 256 |
| 可行驶区域 | 神经网络 | 神经网络（异步） | 经典 CV |
| 推理后端 | NNAPI / GPU | NNAPI / GPU | XNNPACK CPU |
| 像素格式 | ARGB_8888 | ARGB_8888 | RGB_565 |
| 限速识别 | 开 | 开 | 关 |

（档位划分引自根 README 的 “One APK, every phone” 一节，代码侧对应 `DeviceProber` 与 `TierProfile`。）运行中若出现过热或内存压力，处理节奏会自动放慢，冷却后恢复；预警逻辑按时间计算，因此帧率变化不影响判定行为。

## 构建与安装

需要 JDK 17 与 Android SDK（CI 使用 platform 36）。`app/build.gradle.kts` 中 `minSdk 26`。

```bash
git clone https://github.com/Sherin-SEF-AI/Lyne-ADAS.git
cd Lyne-ADAS
./gradlew :app:assembleDebug
adb install -r <构建产出的 debug APK>
```

也可以直接下载 [Releases](https://github.com/Sherin-SEF-AI/Lyne-ADAS/releases/latest) 中的 APK 侧载安装。本地没有 Android SDK 时，把提交推上去由 GitHub Actions 构建即可（见 `.github/workflows/ci.yml`：跑单元测试 + `:app:assembleDebug`，并上传 APK 与测试报告）。

## Release 签名与出包

签名配置在 `app/build.gradle.kts` 里按「先本地文件、后环境变量」的顺序读取：

- 本地：项目根目录的 `keystore.properties`（该文件被 gitignore），键为 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。
- CI 或临时构建：环境变量 `LYNE_KEYSTORE_FILE`、`LYNE_KEYSTORE_PASSWORD`、`LYNE_KEY_ALIAS`、`LYNE_KEY_PASSWORD`。
- 两者都没有时，release 包构建为未签名，构建本身不会失败。

发布流程：推送 `v*` 形式的 tag，会触发 `.github/workflows/release.yml` —— 它同时构建 `:app:assembleRelease` 与 `:app:assembleDebug`，把可安装的那个包上传到 GitHub Release，并创建对应 Release。配置了上面四个密钥时附带 release 签名包，否则回退为 debug 签名包；未签名的 release 产物不会被发布。

## 单元测试

```bash
./gradlew :app:testDebugUnitTest
```

测试全部在 JVM 上跑仿真回放（含检测框抖动、漏检、路面起伏等噪声模型），不需要真机。其中稳态跟车等场景的约束是**零误报碰撞预警**：只要出现一次不该有的碰撞告警，测试就失败。仿真数字只代表仿真，不是路面认证。

## 校准流程

首次使用建议走完 App 内的「标定」，共 5 步（文案见 `app/src/main/java/com/lyne/adas/l1/ui/CalibrationScreen.kt`）：

1. **固定手机**：横屏、居中偏上、镜头擦净，略微朝下。
2. **摄像头高度**：选车型预置，或按已知支架高度微调。
3. **视场角**：按设备实际取景确认。
4. **自动标定**：用车流统计持续修正摄像头高度，全程在本机运行。
5. **静止测距校验**：停在已知间距后方，量出对方后保险杠到手机的距离，录制 5 s，立即得到误差并写入 `rangecheck.csv`；可按多个间距重复。

## 精度验证与回归工具

- `tools/validate_accuracy.py`（Python 3.8+，无第三方依赖）：用 `python3 tools/validate_accuracy.py selftest` 自检脚本可用；用 `static` 子命令分析静止测距导出的 CSV，会给出逐档误差表以及「比例误差 / 随距离增长误差」的归因建议。完整协议见 [VALIDATION.md](../../VALIDATION.md)。
- `tools/regression_check.py`：精度回归门禁脚本，提供 `--selftest` 自检模式（不依赖真实采集数据即可验证脚本本身可用），CI 以 `python3 tools/regression_check.py --selftest` 调用（见 `.github/workflows/ci.yml`，说明同步于 `ARCHITECTURE.md` 的「Build / verify」）。它随本仓库的这轮改动一并引入，具体参数以脚本自身为准。
- 仓库根目录 `models/` 下只放训练、转换脚本与权重说明，不进 APK；APK 只打包 `app/src/main/assets/models/` 内的文件。

## 已知限制

- **单目、平路假设**：车距与 TTC 都是单目估计，基于平坦路面与摄像头高度。误差随距离增长：20 m 处大致为 ±5–10%，50 m 以外更差（该区间引自根 README 的 “Safety and limitations”）。坡道、遮挡与不常见车型会让精度进一步下降。
- **低置信度不会升级**：置信度不足的距离估计不会被拔高成刹车级告警。
- **车道线走经典 CV**：默认使用 `LaneLineCore` 加可行驶区域掩码的经典路径；`AdasConfig` 中引用的 `lane_ufld_int8.tflite` / `lane_ufld_nano_int8.tflite` **并未随包附带**，把兼容的导出文件放进 `app/src/main/assets/models/` 即可切到模型路径，无需改代码。
- **依赖成像条件**：强光、夜间、雨雾、挡风玻璃反光与手机摄像头素质都会影响检出率。
- **不是认证安全系统**：本项目是研究与教育性质的软件，不是经过任何机构认证的安全系统，也不替代驾驶员的判断。

## 免责声明

> Lyne 只是提示工具，**不控制车辆**。请始终把视线放在路上、双手握住方向盘。软件按原样提供，不附带任何明示或暗示的担保。

## 贡献与许可证

欢迎提交 issue 与 PR，尤其是真实路测日志（精度 CSV + 参考距离来源）、`app/src/test` 中的新仿真场景以及模型改进。合并前请保证 `./gradlew :app:testDebugUnitTest` 通过。

项目采用 [MIT 许可证](../../LICENSE)。
