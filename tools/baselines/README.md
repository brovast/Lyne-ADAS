# tools/baselines — 精度基线与归档目录

> **警告：本目录里的 `synthetic_rangecheck.csv` 是合成样例，不是实测数据。**
> 里面的距离、分位数、sigma 全部是手写构造出来的数字，只用来演示
> `tools/regression_check.py` 的参数、退出码和报告格式。
> 任何 release note、issue、文档或对外材料都**不得**把它的数字当作 Lyne ADAS 的实测测距精度。
> 真实基线的唯一来源是用户在自己车上做 Range check 之后导出的 `rangecheck.csv`（见下文「提交真实基线」）。

## 目录内容

| 文件 | 说明 |
| --- | --- |
| `synthetic_rangecheck.csv` | 合成样例基线：6 行，`true_m` 覆盖 5 / 10 / 15 / 20 / 30 / 40 m，`samples` 每行 50。**不是实测数据。** |
| `README.md` | 本文件：合成样例的定位、真实基线的获取步骤、两个工具的命令示例。 |

## 合成样例的构造

表头与 App 导出的文件完全一致（`RangeCheck.kt` 写出，字段顺序见 `RangeCheck.kt:84`）：

```
t_ms,true_m,median_m,p10_m,p90_m,sigma_m,samples
```

- `median_m` 相对 `true_m` 的误差按 ±3%…±8% 交替取值（+3 / −4 / +5 / −6 / +7 / −8 %），
  用来模拟一台「校准基本正常、但存在几厘米级偏差」的设备。
- `p10_m` / `p90_m` 关于 `median_m` 对称，半宽 = `0.03 × true_m + 0.10` m。
- `sigma_m` 随距离增大而增大（5 m 处 0.30 m，40 m 处 2.05 m），符合视觉测距误差随距离扩散的直觉。
- `t_ms` 是一个固定的假时间戳序列（2025-01-01Z 起，每 5 分钟一次），仅用于让列不空。
- 每个距离只有 1 次检查，因此每个 5 m 分桶只有 50 个读数——正好越过「读数 < 3 跳过判定」的门槛，
  但也意味着**不要**用它判断真实设备的重复性。

## 提交真实基线（正确做法）

### 1. 在车上采集

1. 找一段平坦、笔直、地面无坡度变化的场地，车头前方视线开阔。
2. 用卷尺或激光测距仪量出**车头到前车尾部（或反光板）的纵向真实距离**，记录到 0.1 m。
3. App 内进入 `Calibrate → Range check`，填入该真实距离，等 5 秒采集结束。
   采集到的有效读数少于 10 帧时 App 会提示重来，这种结果不要留。
4. **同一个距离重复 3 次以上**：门禁按 5 m 分桶，每个桶的读数不足 3 个就不会参与判定。
5. 依次覆盖 5 / 10 / 15 / 20 / 30 / 40 m 等关键距离；高速场景（80 m 以上）单独补一组。
6. 采集完成后从手机取文件：

```
Android/data/<包名>/files/rangecheck.csv
```

（不同 Android 版本路径可能是 `Android/data/<包名>/files/` 或应用私有目录下的 `files/rangecheck.csv`；
用系统文件管理器或 `adb pull` 取都可以。）

### 2. 归档到数据集目录

```bash
# 目录：递归扫描其中所有 *.csv；也可直接列若干 csv 文件
python tools/dataset_ingest.py --in phone_export/ --out data/ --device "测试车 A / Pixel 7"

# 只归档单个文件
python tools/dataset_ingest.py --in rangecheck.csv --out data/ --provenance field

# 明确标注这批是合成数据（例如把本目录的样例归档一遍做演练）
python tools/dataset_ingest.py --in tools/baselines --out /tmp/archive --provenance synthetic
```

归档结果：`<out>/rangecheck/YYYYMMDD-HHMMSS-<原文件名>`、`<out>/accuracy/YYYYMMDD-HHMMSS-<原文件名>`，
以及 `<out>/manifest.json`。同一批文件重跑不会重复拷贝（按 sha256 去重），manifest 只追加不覆盖。

### 3. 提基线 + 跑门禁

把**上一版已验收**的导出当基线，把**当前这版**的导出当待检：

```bash
python tools/regression_check.py \
    --baseline tools/baselines/rangecheck_release_1_4.csv \
    --check    rangecheck_now.csv
```

提交真实基线时，请把文件放在本目录并命名成能追溯的版本号，例如
`rangecheck_<版本>_<设备>_<日期>.csv`，并在 PR 描述里写明采集场地、天气、车辆高度档位。
**不要覆盖 `synthetic_rangecheck.csv`**，它是工具的样例输入，不是基线。

## 分桶与判定规则（`tools/regression_check.py`）

1. 输入表头必须逐字段等于 `t_ms,true_m,median_m,p10_m,p90_m,sigma_m,samples`（比较时忽略大小写和首尾空格），
   否则退出码 2。
2. 按 `true_m` 分桶，桶宽 **5 m**，桶名是 `[起始值, 起始值+5)`，例如 `10-15`。
3. 每桶报告：检查次数（行数）、读数（`samples` 列之和）、平均绝对误差 MAE（`|median_m − true_m|` 的均值）、
   最大误差、`p10`/`p90` 离散度（`median_m − p10_m` 与 `p90_m − median_m` 的均值）。
4. 桶内读数（`samples` 之和）< 3 → 记「样本不足」，**不参与判定**，只在报告里提示。
5. 与基线逐桶比较，判定阈值取**较宽**的那个：

```
threshold = max( --tolerance-pct % × 基线该桶 MAE ,  --tolerance-m )
           默认 25%                              默认 1.0 m
```

   即：`delta = 本次 MAE − 基线 MAE > threshold` 才判 REGRESSION。`--tolerance-m 1.0` 是一条绝对值地板，
   所以校准良好的设备（桶 MAE 通常 < 0.5 m）几乎总是被 1.0 m 兜底，需要更严的门禁时显式收紧它，例如
`--tolerance-pct 15 --tolerance-m 0.5`。
6. 基线有、本次没有的桶，或本次新增、基线没有的桶，只提示、不判回归（数据覆盖变化不等于精度回归）。

## 退出码与 CI

| 退出码 | 含义 |
| --- | --- |
| 0 | 未发现回归，报告最后一行 `PASS` |
| 1 | 发现回归，报告最后一行 `REGRESSION`，并逐桶打印差值 |
| 2 | 输入格式错误（表头不符、字段数不对、非数字、文件为空等） |

CI 里最省事的自检（不需要任何外部文件，纯合成数据）：

```bash
python tools/regression_check.py --selftest     # 期望输出含 SELFTEST PASS，退出码 0
```

它验证三件事：相同输入判 PASS、`median_m` 整体拉偏 30% 判 REGRESSION、缺表头退出码 2。

## manifest.json 字段

```json
{
  "version": 1,
  "tool": "tools/dataset_ingest.py",
  "updated": "2026-01-12T10:15:30+08:00",
  "entries": [
    {
      "archived": "rangecheck/20260112-101530-rangecheck.csv",
      "source_name": "rangecheck.csv",
      "kind": "rangecheck",
      "sha256": "<64 位十六进制>",
      "rows": 6,
      "header_ok": true,
      "header": ["t_ms", "true_m", "median_m", "p10_m", "p90_m", "sigma_m", "samples"],
      "device": "测试车 A / Pixel 7",
      "provenance": "field",
      "ingested_at": "2026-01-12T10:15:30+08:00"
    }
  ],
  "rejected": [
    {
      "source_name": "random.csv",
      "sha256": "<64 位十六进制>",
      "header_ok": false,
      "found_header": ["a", "b"],
      "reason": "header mismatch (found 2 columns) -- ..."
    }
  ]
}
```

- 归档只按**表头**分类，不看文件名：表头等于 Range check 的 7 列就进 `rangecheck/`，
  等于逐帧日志的 12 列（`t_ms,speed_kph,lead_id,distance_m,sigma_m,closing_mps,ttc_s,headway_s,fcw,conf,horizon_y,height_scale`，见 `AccuracyLogger.kt:31`）
  就进 `accuracy/`。App 实际写出的逐帧文件名是 `lead_<yyyyMMdd_HHmmss>.csv`，同样会落到 `accuracy/`。
- 表头不匹配的文件不会抛异常，只会进 `rejected` 并写明缺了哪些列、多了哪些列。
- 文件按字节原样复制，因此 LF 行尾和内容不会在归档过程中被改写。
- `--device` 可留空（记为空字符串）；`--provenance` 默认 `field`，合成数据请显式传 `synthetic`。
