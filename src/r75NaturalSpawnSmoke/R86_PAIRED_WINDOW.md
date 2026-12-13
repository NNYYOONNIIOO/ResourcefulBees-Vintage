# R86：`r85-spread` 野蜂双侧观察交接

**四格地形侦察已完成，没有同 seed 双锚；没有野蜂观测，也不是零只。** 见[实测和冷复核](#2026-12-10实测四格闭环)。 本文承接 [R85 冻结框](R85_SPREAD.md)，不修改 `next` 或 `bootstrap-followup`。原始记录分三层：地形候选、记录器观测、真人与双侧验收。前一层通过不代签后一层。

## 四格地形输入（启动前登记）

唯一登记是 [registration.json](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/registration.json)，559 字节。独立 SHA-256 **`07923b3b329ed601afeee63c6d2a51a1583dac53de35b8874e684128ed4e9ab0`**。冻结输入为 R85 Forge 发布包 `5f7de7671626edcda6f020fc0eca574223acb26e1f3fb11acfe541ef3be5e41a`，以及 `inputs/r85-natural-spread` 下 [R85 侦察侧车](R85_SPREAD.md) 两份。Forge 仍为 `14.23.5.2859`／Java `8u202`／官方 **Farmer’s Future Delight `1.7.1 / 9983436`**；不会改用 1.7.0。已复核原生 classpath，没有启动任何一端。

| 预定顺序 | 前检状态 | 独立请求 SHA-256 |
| --- | --- | --- |
| `s01-forge` | `INPUTS_CHECKED_NOT_LAUNCHED` | `bddc9cc2768a24ef429047d63d81d33ba4eee4699139318ce97e245e75483412` |
| `s01-reference` | `INPUTS_CHECKED_NOT_LAUNCHED` | `c174cad4bbeb5c4d0c84e0616a8add67e26aa45db8b73dd19ca73b194cbbd1bf` |
| `s02-reference` | `INPUTS_CHECKED_NOT_LAUNCHED` | `4b890a178e44f4333c6931846c7e0395cce14d14fe89759ee49be1b1b498cc11` |
| `s02-forge` | `INPUTS_CHECKED_NOT_LAUNCHED` | `e98a8aa5b69c80d76ed4307d801c0447ff8d74a566ec756ee2d2ee707f62aa55` |

[启动前空框冷回放](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/pre-observation-empty-replay.json)退出 **3**，`FRAME_INCOMPLETE_NOT_OBSERVED`，四格 `NOT_RUN`；SHA-256 `6179d3bc68134e59db0b2cd45d2a2cc8399cfa2ebb2dccffcfe82abade522f56`。旧两框冷回放仍和各自原件逐字节相同，退出 **2／4**，不能借用旧结果补格。待操作者回收唯一槽并获准后，才按 [R85 操作顺序](R85_SPREAD.md#主窗后续先核对输入拿到槽才侦察)串行执行；不要另开游戏实例。

## 同 seed 双锚后才可冻结观察

`next_window.py` 重放全部四格，将合法同 seed 的**首个**双锚以及四份原始 request、receipt、terrain、source、日志与 host 审计 SHA 绑定到 `terrain-pair`。各侧可有不同坐标。不接受跨 seed 拼接、缺一格、改名复用旧框或散列／身份不一致的归档；任何一格缺失或失败都不输出计划。冷检查不替代可信采证。Forge 计划仍绑定**本次侦察固定的 R85**，不可悄悄换成 R86 发布包；26.3 的 `scout_sha256` 是所选该侧 `terrain.json` 的原字节散列，不是新观察 JAR 的散列。

| 观察侧车（与侦察侧车不同，不进发行） | SHA-256 |
| --- | --- |
| [Forge v2 SRG](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/r85-natural-spread/rb-r86-window-forge.jar)（20,257 字节） | `bacf810cfa910f35fca6dcea4fab273a64ffc92790396a28d7dfc4ab30b2b6ee` |
| [固定 26.3 v2](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/r85-natural-spread/rb-r86-window-reference.jar)（22,552 字节） | `5a8952dda63f19cc1149aee56d25bf9d94b5958ceabd9f232462b21bc9727428` |

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$o = 'D:/codex/2026-12-01/qi-wa/outputs'
$script = "$o/ResourcefulBees-1.12.2/src/r75NaturalSpawnSmoke/next_window.py"
$reg = @('--registration-sha256', '07923b3b329ed601afeee63c6d2a51a1583dac53de35b8874e684128ed4e9ab0')
$inputs = @('--forge-port-jar', "$o/ResourcefulBees-Vintage-Forge-1.12.2-r85.jar",
  '--forge-observer-jar', "$v/inputs/r85-natural-spread/rb-r86-window-forge.jar",
  '--forge-observer-sha256', 'bacf810cfa910f35fca6dcea4fab273a64ffc92790396a28d7dfc4ab30b2b6ee',
  '--reference-observer-jar', "$v/inputs/r85-natural-spread/rb-r86-window-reference.jar",
  '--reference-observer-sha256', '5a8952dda63f19cc1149aee56d25bf9d94b5958ceabd9f232462b21bc9727428')
python -B $script check @reg
# 仅在 check = TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED 后可读取四份输出。
python -B $script emit @reg @inputs --part queue
```

`emit --part` 有 `queue`、`terrain-pair`、`forge-plan`、`reference-plan`；单次向 stdout 写一份带 LF 的原字节，用 binary stdout → `xb` 独占保存并另记散列。不要由 shell 文本重定向转码或用手编计划。两个 `*/v2` 计划在 v1 上增 `world_seed`（规范有号 long 字符串）和 `terrain_pair_sha256`。`check-witness @reg @inputs --side … --plan … --witness …` 只把所给**原字节**交给对应 Python 验证器；计划必须逐字节等于本次投影，原始 `/v1` witness 保持数字 `runtime.seed`。可同时附 `--console-log`（原始合流日志）和 `--jvm-pid`（宿主保留的实际 JVM PID），再[核对日志与同一原始计划／见证的绑定](R86_WINDOW_LOG.md)。无论是否核对日志，这个命令都不启动、不操作游戏、不证明观测来自人在场的合格宿主，也不把两个 recorder 输出宣告为验收配对。

- Forge observer 的 [参数和实际 PID／字节标记](../openWorldLooseBeeSmoke/forgeObserverOffline/R86_FORGE_OBSERVER_EVIDENCE.md) 继续沿用 stock 侧车；固定 26.3 的 [v1/v2 标记区分](../openWorldLooseBeeSmoke/reference/R86_OBSERVER_ABI.md) 只在 v2 增加 PID 和 raw witness SHA。两个窗口须各自使用全新存档，真正真人步行到本侧锚点，在 Survival/Normal 晴晨开窗，完整预热 1,200 tick 再连续观测 6,000 tick。沿用 [SINGLE_SLOT](SINGLE_SLOT.md) 的真人现场要求；该旧文档里的 R75 / v1 探针、seed、计划和现代旧日志格式不得套用到 v2。未取得配对，不 staging、不启动、不压测。没有确认的自然蝙蝠同窗正控时，不把无蜂记为有效零。
- [主窗离线回归](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r86-natural-window-offline-tests.log) **169/169**（R75 主目录 54 + 两端宿主 15/17 + 旧 Forge 21 + 26.3/Python v2 33 + windowNavigation 29）。新断言用合成归档覆盖双 seed、四格完整、首个双锚、篡改、错发布包／侧车、原始计划字节及 recorder 不等于真人；主窗另外独立校验实际两份观察侧车的 SHA/ZIP/类文件标记。合成窗口不是实际出生证据。


## 2026-12-10：实测四格闭环

主窗按原登记串行运行四格；每次 JVM 均自行退出 `0`、原始包归档后才回收唯一槽。两格 Forge 加载 R85 和官方 **FFD `1.7.1 / 9983436`**，两格参考端使用固定的 26.3 源码构建；没有替换或重领任何输入。全框活跃 **74,551 ms**，共 **96 个中心、4,992 次列读取**，每格内 1,248 列均不重复。运行目录已释放。

| 格（原始回执） | 耗时（ms） | 实测中心／列 | 干燥 Plains 中心数／其中最高覆盖 | 所有中心最高 Plains 列数（门槛 39） | 原始回执 SHA-256 |
| --- | ---: | ---: | ---: | ---: | --- |
| [s01-forge](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/s01-forge/receipt.json) | 13,492 | 24／1,248 | 0／— | 7 | `b94d0f23fc0ea9f541fa71a72ff95c11be4145d1e89873afe68257e8d17da316` |
| [s01-reference](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/s01-reference/receipt.json) | 23,907 | 24／1,248 | 2／25 | 25 | `bed8e1aa7bcd7230603408b713e840b2dc59ceaaa2758358d407a937a9d4c8e4` |
| [s02-reference](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/s02-reference/receipt.json) | 23,404 | 24／1,248 | 1／24 | 24 | `46cdaf1f05ae21ff09185fb4d9cc0aea45d9e67256943d7ab64d1b63df9444f0` |
| [s02-forge](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/s02-forge/receipt.json) | 13,748 | 24／1,248 | 3／30 | 32 | `aac4906dcc0cbef38f5162ea4bf0051d57dae39a10813497196e32bda3822609` |

`next_frame.py replay --frame r85-spread` 与 `next_window.py check` 各自退出 `4`，独立保存的[全框冷回放](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/cold-replay.json)和[配对门禁](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r85-natural-spread/paired-window-check.json)逐字节一致，SHA-256 **`a5ab330565c071c36a71aeb4a8c17037b79647f7fa1dd626c907375ec7d71128`**。四格均为地形 `UNAVAILABLE`，全框 `FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED`，观察 `NOT_OBSERVED_NO_LAUNCH_PLAN`。前检和启动前空框仍原样保留。未生成计划、未观看自然蜂或蝙蝠、无出生率或有效零样本；不得通过同框补抽、跨 seed 拼接或改门槛补此结果。
