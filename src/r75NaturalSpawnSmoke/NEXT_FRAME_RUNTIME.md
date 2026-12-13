# R75 新侦察框：双端宿主与验收

本页补充[已冻结合同](NEXT_FRAME.md)的可运行入口。不改种子、顺序、坐标、阈值和退出语义。探针只用于地形侦察，不打入发布包，不观测蜂、巢或出生率。Forge 用官方 Farmer’s Future Delight **1.7.1 / 9983436**（原包 SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）；不拿 1.7.0 或源码重建依赖代替。26.3 只用已冻结的 `source-rebuild-26.3` 本地缓存。

## 主窗运行方法

- 先独立核对[Forge SRG 侦察侧车](nextForge/README.md)、[26.3 侦察侧车](nextReference/README.md)的构建校验、当前 Forge 发布件及两端真实类路径，再按[冻结合同第 2 节](NEXT_FRAME.md#2-不占槽的命令下一阶段先钉制品再给两边独立请求)生成原始 `registration.json`。正式宿主只认 `work/forge-validation/receipts/r75-natural-next-frame/registration.json`；该固定目录防止以换名方式重新领取同一格。主窗将其 SHA-256 独立记录，并传给每次调用。普通 `check` 不占槽、不创建目录、不启动 Java。不可只凭 `freeze` 的散列检查启动。
- `run --execute` 仅限已获准的下一格。严格次序 `s01-forge → s01-reference → s02-reference → s02-forge`；每格由同一宿主时钟计时、含 JVM 启停，最多 300 秒。允许现代端在 **侦察 COMPLETE 之后**做正常的临时世界关档工作；必须仍是预登记的唯一新存档，不把收尾误当侦察阶段的零 holder。Forge 不是正常对外监听的专服；这份验收与标准 TCP 专服、EULA 无关。
- 只有在原始 packet（request、terrain、source、完整合流 JVM 日志）、真实退出状态和平台审计独占归档且冷重放通过后，才删除自己持有的槽。进程失败、超时、证据不全或不确定退出：已领取目录及槽保留，不续下一格、不重试、不作为 `UNAVAILABLE`。不要把本框任一档用于玩家窗口。

在宿主脚本和制品均可用、固定的登记原件已存在后，从仓库根目录运行：

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke'
$archive = "$v\receipts\r75-natural-next-frame"
# $regSha 是冻结时独立记录的值。$port 指向同一冻结、不会被 Gradle 覆盖的发布件。
$forgeArgs = @('--java', 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe',
  '--gradle-home', "$env:USERPROFILE\.gradle", '--port-jar', $port,
  '--ffd-jar', "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar",
  '--probe-jar', "$v\tools\rb-r75-next-forge.jar")
python -B "$s\next_host.py" check --lane s01-forge --registration-sha256 $regSha @forgeArgs
python -B "$s\next_host.py" check --lane s01-reference --registration-sha256 $regSha
# Only for the next approved lane; reference lanes omit @forgeArgs.
python -B "$s\next_host.py" run --execute --lane s01-forge --registration-sha256 $regSha @forgeArgs
python -B "$s\next_frame.py" replay --archive $archive --registration "$archive\registration.json" --registration-sha256 $regSha
```

冷重放报告候选号、附件 SHA、`ANCHOR_READY`／`UNAVAILABLE` 等状态。只有四格全合格且同 seed 双侧命中，才会给出 `TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED`；仍不创建真人观察 plan。配对失败也不是零野蜂。运行产物及失败资料不进 Git；源码、预登记和结果索引进 Git。

## 2026-12-09 实机前的制品冻结

适配与宿主基线 `be6f5a38`，frame SHA-256 `24d87f3ffa64453b2412c0a4b34222d0af8622e8e876419868f6bf72de6d806e`。主窗在任何侦察之前完成实际四格的原生类路径预检（未启动）。[登记原件](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-next-frame/registration.json) 为 559 字节，独立 SHA-256 **`3a99dcad318f9817ae1ccda3b998b08d30ef765a1eaf68287a14d4fc5ee799a4`**。此框只能使用这一登记。签收后才启动第一格。

| 制品 | 存放位置 | SHA-256 |
| --- | --- | --- |
| Forge 正式 SRG R78（`f6e86e36`） | `inputs/resourcefulbees-1.12.2-r78-f6e86e36.jar` | `9a7abd95122b4695b939ee78288c99869a3c7d20fa15a6542996b33829064fa4` |
| Forge 侦察侧车（`f1750b60`） | `tools/rb-r75-next-forge.jar` | `771f31e2a8079418eb1861303d417f6b16f97bb0c478ee54c39514b47c7d585e` |
| 26.3 侦察侧车（`50ccc076`） | `tools/rb-r75-next-reference.jar` | `e0c55d5c40dc5743d03fbfa93e97f4d170ab835a2c312b0c5466e11a7a7b31b6` |

| 格 | 原始请求 SHA-256 |
| --- | --- |
| `s01-forge` | `2299fda12dd3f3a1a67bc21b565e6ce683a2c04a219874ef1da438e932687032` |
| `s01-reference` | `5ecc545390220e3250a12a6879b3138944fbb68739af81ef9b31325b2c610169` |
| `s02-reference` | `a87145e6b2c5b1a21f4f527bcd1a988af42b3e505ef32009b117e1133ad5cef8` |
| `s02-forge` | `273e4e302868cccb9e2d2e8250d948fd476c32b222ea42af4f9bba35f94ee071` |

Forge 预检含 24 个原生引擎 JAR、固定 Java 8u202、已签 FFD 1.7.1 幽匿内容与发布包；26.3 两格独立预检比对 exploded 的 767 个类输出和 1,852 个资源条目。40 项共同 R75 Python 回归、两端宿主 13＋14 项离线回归均通过；私有桌面用非游戏子进程另外核验。它们不能证明任何真实侦察结果。

## 2026-12-09 实机结果：首格在侦察前失败

只领取过 `s01-forge` 一次。Java PID `18120`，从启动到确认自行退出 `1` 为 **9,731 ms**，未杀进程。日志确认 Forge 加载 6 个模组，`Resourceful Bees: Vintage` 使用 **Farmer’s Future Delight 1.7.1** 完成初始化。随后探针在任何 `BEGIN`、存档创建和采样之前退出。日志只留下清理时 `AVAILABLE → SERVER_STOPPING` 的 `LoaderException`，说明侦察尚未走到 `SERVER_ABOUT_TO_START`；清理异常遮住了首个抛出点，不能从它断定原始异常的细节，也不能据此判定发行模组存档或 FFD 兼容失败。

| 原件 | SHA-256 |
| --- | --- |
| [首格失败回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-next-frame/s01-forge/receipt.json) | `17b4ddb4d3b756724296b37d8a65502ac2265cb255887176cc9e5e01248e6350` |
| [完整 JVM 合流日志](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-next-frame/s01-forge/jvm.log) | `553babedae0b302a4f16b4de6fc07be240c231425d21402cf2fc706aeb4022fc` |
| [失败退出后的单槽审计](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-next-frame/s01-forge/failed-slot-audit.json) | `28c936a40df1ad7728987b9ffc2528277ba462565f6753c09f1ab63661147404` |
| [封框冷重放](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-next-frame/cold-replay.json) | `1769e34e91aa437894a92391e43b73fe75c6b11326cad618d07fa4e3fce6f11c` |

冷重放退出 `2`（`SCOUT_REJECTED_OR_FAILED`）：第一格 `FAILED`，后三格 `NOT_RUN`，无锚点、无人类窗口、无自然出生计数；不是地形耗尽。主窗独立核实 JVM 已退出、没有同 PID／启动 UUID 的进程、没有 `scout_save` 或任何地形输出，存档日志与现场原件完全一致；保存诊断后只回收了本次临时槽。此冻结框作废留证，不重试首格、不替换针脚、不补跑后格。修复宿主或探针不能把该记录变成通过。

### 首个异常已定位并修复（不重跑已关闭的框）

在同一槽、同一个正式 R78、Forge 2859、官方 FFD **1.7.1** 上，主窗用两个不读 seed、不进入任何世界/网络循环的真实 JVM 运行了同一 `ABOUT_TO_START` 入口。两份源只差一行 `server.setFolderName(...)`；加载到的 RB、FFD 来源与哈希都一致：

| 启动对照 | 真实结果 | 宿主审计 SHA-256 |
| --- | --- | --- |
| [未设存档名](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-forge-bootstrap-only-r78-direct/audit.json) | PID `26376`，退出 `1`。`getFolderName()` 返回 `null`，本体预读世界包时在原生 `SaveFormatOld` 抛出 `NullPointerException`。 | `99daaba8a709b442555fb3737ccf31368e48ddc62bd2b3ce95d3f23a971b488b` |
| [在事件前设名](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-forge-bootstrap-only-r78-direct-named/audit.json) | PID `18384`，`ABOUT_TO_START_OK`，退出 `0`。 | `e4f26d1be72310bce01f96af660acd400b73a4a22d69a67f6dfe0f0300c736ea` |

修复的是侦察侧车：像原版专服那样，在向 Forge 派发启动事件前把请求中实际的 `scout_save` 填进 `server.setFolderName`；不放宽 FFD 依赖、真实来源、世界包或地形校验。此前已修正提前失败的清理顺序，首因不会再被 `SERVER_STOPPING` 覆盖。两组诊断都确认退出并复用、回收同一测试槽，没有世界、地形文件或侦察 marker；前置 helper 类加载错误的诊断日志也保留，不算上述 A/B 或旧框侦察。修复源码通过 SRG 构建、`func_71261_m` 在事件前的字节码检查、10 项生命周期用例及双格的六个前缀夹具。新探针没有覆盖任何冻结件；当前帧仍是 `FAILED`，不是无蜂，也没有真人窗口。
