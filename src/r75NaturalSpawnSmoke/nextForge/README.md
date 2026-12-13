# R75 下一框 · Forge 2859 原生侦察负载

**冻结旧框为 `FAILED`，不得重试或换件。** 修正版只供独立的 `bootstrap-followup` 框。本目录没有宿主 `run` 命令，不产生真实 `receipt.json`，不测自然刷蜂。输入、顺序、归档、时限和退出语义仍按 [冻结合同](../NEXT_FRAME.md)。

## 交接：旧框失败与诊断修补

- 唯一的 `s01-forge` 实机档案在 `D:\codex\2026-12-01\qi-wa\work\forge-validation\receipts\r75-natural-next-frame\s01-forge`。PID `18120` 自行退出 `1`（不是 kill），六个 mod 已初始化，FFD 确为 **1.7.1 / 9983436**。没有 Anvil 存档、原始地形／来源输出或两条侦察标记；旧探针 `771f31e2a8079418eb1861303d417f6b16f97bb0c478ee54c39514b47c7d585e` 保留原样。回收槽不重新开放该框。
- 对固定 Forge 2859 universal 和旧 SRG 探针做了 `javap -c -l -p`。旧 `collect` 的异常区从 `verifyMods` 开始；`Loader.serverAboutToStart` **先派发事件，再推进状态**。实际 `LoadController.transition` 报从 `AVAILABLE` 试图到 `SERVER_STOPPING`，只推进到 `SERVER_ABOUT_TO_START`，随后 `serverStopped` 走了强制状态路径。由此确定清理覆盖了第一异常，且 `ABOUT_TO_START` 尚未成功推进；现有原件不能区分 `verifyMods` 的具体失败与该阶段推进前的事件派发异常。没有放宽来源或版本 guard。
- 修补后，只有 `handleServerStarted` 成功返回且 Loader 实际处于 `SERVER_STARTED` 才启用停止流程；只有 `handleServerStopping` 返回且 Loader 进入 `SERVER_STOPPING` 才发 `handleServerStopped`。未启动完全的 JVM 不发这两条事件。世界清理与 FML 清理按作用域执行，二次异常保留为 suppressed；日志报告失败阶段，并将 mod 未索引、非活动、无实例、版本、类来源、容器来源和 FFD 配置类来源分开记录。
- 如获独立授权，可做单独的 **seedless 来源诊断**：以新诊断入口和独立核定的制品启动受管 JVM，仅初始化 FML 到 `AVAILABLE`，执行同一 `verifyMods(Loader, profile, rbSha, inputs)`，逐项记录来源后退出。不接收冻结请求、原探针 SHA、lane 或 seed，不调用 `AboutToStart`、不开 Anvil、不写 terrain/source/侦察标记。它只隔离来源校验，不能恢复旧框丢失的异常，也不代替地形侦察。此入口未实现、未运行。

## 主窗：暂存及启动 ABI

以下仅记录 ABI，不授权启动已关闭的框。仅复用既有 `D:\codex\2026-12-01\qi-wa\work\forge-validation\run\rb-active-instance`，每个 lane 用该槽内的 fresh `profile`。先独立核对并登记实际制品与 SHA，完成 `next_frame.py freeze`。Forge lane 只接受 `s01-forge` 或 `s02-forge`；不得自行更换世界种子、配置、维度或候选。

| 位置 | 文件 |
| --- | --- |
| `<profile>/request.json` | `next_frame.py request` 的完整 stdout 原字节，以独占新文件暂存；不能经 PowerShell 管道重编码、加 BOM 或 CRLF。 |
| `<profile>/rb-r75-next-forge.jar` | 本目录产生的独立 SRG sidecar，放 classpath **第一项**，不放 `mods/`。 |
| `<profile>/mods/resourcefulbees-port.jar` | 本框独立冻结的正式 RB SRG Port（不是开发件或 R50）。 |
| `<profile>/mods/farmers-future-delight-9983436.jar` | 官方 FFD **1.7.1 / 9983436**，SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。不载入 1.7.0。 |

`cwd=<profile>`，`--gameDir` 传同一个绝对目录。使用 `C:\Program Files\Java\jdk1.8.0_202\bin\java.exe`；运行 classpath 是「staged probe → 缓存 Forge `1.12.2-14.23.5.2859` universal → 原版 1.12.2 `server.jar` → Forge manifest 解折出的原有库」。可复用旧 `terrainForge/run.py` 的 `HEADLESS.server_classpath` 定位器（不是调用旧 scout 的 `preflight` / `run`）。Forge SHA-256 `bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d`，原版 server SHA-256 `fe1f9274e6dad9191bf6e6e8e36ee6ebc737f373603df0946aafcded0d53167e`。不要把 mapped Forge、额外 mods、旧探针或旧 protocol 加进 classpath。

在现有 `terrainForge` 宿主的 headless/JVM 隔离参数之后拼接以下 argv（这里只描述形状，不启动）：

```powershell
$scoutArgs = @(
    "-Drb.r75.next.requestSha=$requestSha",  # full lowercase SHA-256 of request.json raw bytes
    "-Drb.r75.next.run=$runId",               # one new canonical lowercase UUID for this lane
    '-cp', ($classPath -join [IO.Path]::PathSeparator),
    'net.minecraft.launchwrapper.Launch',
    '--tweakClass', 'com.teamresourceful.resourcefulbees.smoke.nextforge.launch.NextForgeTweaker',
    '--gameDir', $profile
)
```

Tweaker 的目标是 `com.teamresourceful.resourcefulbees.smoke.nextforge.NextForgeScout`，**不要直接以它为 JVM 主类**。无额外 probe 属性、坐标属性、父协议 sidecar 或 registration sidecar。保留旧隔离方式（`-XX:-UsePerfData`、单槽 `tmp` / `home`、清除注入型 Java 环境变量、headless 和不联网换输入）。合流捕获真实 stdout/stderr 原字节到新 `jvm.log`，不要用 `latest.log`。每格从拉起到退出确认最多 `300000` ms，由宿主计时；杀进程或状态不明不得记为正常退出。

## 负载行为、输出及校验边界

- 在创建世界前核对 `request.json` 字节 SHA、UUID、冻结 frame、注册摘要的形状、两条 Forge lane 的原生 signed long 种子、世界参数、候选顺序、完整圆窗与实载 pin。Java 独立重算冻结格点并按 CLI 的 canonical JSON 格式与原字节全量对照，拒绝重复键、种子数值替代文本、改行尾、换序、越界和同侧跨 seed。真正的 registration 及一次性串行规则由主窗独立保证。
- 在实际 JVM 内比较 `CodeSource`、活动 mod 容器和 staged 路径，核算已加载 Forge、FFD、RB 与 probe 的 SHA。也对原生 server / world / chunk / generator 的 JAR 来源做检查，但按合同不把额外的 vanilla 哈希混进 `source.json`。FFD 版本必须是 `1.7.1` 且现代村庄配置有效。
- 按请求的 `scout_save` 创建一个独立 Normal Overworld：原版 Normal 生成器、结构开、无奖励箱。在 `WorldInfo` 与 World 分别复核种子；实际服务器和世界玩家都必须为零、game/day time 为零，provider 初始区块为零。复用 `terrainForge` 的 FML 生命周期，不运行正常 dedicated server loop、不监听、不准备出生区、不 tick、不写 `level.dat`。启动可能生成探针私有的 `r75-next-bootstrap.properties` 和 `r75-next-usercache.json`，不是 ABI 输入。正常 `server.properties`、`saves/`、`eula.txt` 都不应出现。
- 只读 `ChunkProviderServer.provideChunk` 的原生区块，检查 provider 内区块身份和 `isTerrainPopulated`。在调用 provider **前**拒绝错误角色、未登记列或乱序；同一块里的错坐标也不放行。中心 chunk 两轴索引都为 `0 mod 4`，调查列所在 chunk 两轴皆奇，因此没有任何请求到的正交邻居，不满足原生 2×2 装饰条件。采样后对完整前缀重算唯一 footprint 并重读每块实际身份和未 population 状态。前置读数变化或不可确认原生地形都会失败，不会当作非 Plains。
- 地表 Y 取原生柱最高非空气方块；biome 取原生数组 registry ID，不走默认 Plains 的 fallback。脚位取中心 Y+1，`dry_clear` 要求干燥净空且有非岩浆整块实心支撑，碰撞查询不出已测柱。每候选不论中心状态都读齐 52 列；只在中心为 exact Plains、`dry_clear` 且至少 39 列 exact Plains 时停止。首个合格停止，真实耗尽必须有 24 项；不会读取实体、蜂巢或刷怪名单。
- 开始采样前向进程真实 stdout 写 `RB_R75_NEXT_SCOUT BEGIN <lane> <run_id> <pid> <request_sha256>`。在世界卸载及 FML 清理成功后，将 `terrain.json` 与 `source.json` 以 `CREATE_NEW` 写到 profile 根；分别写完并刷盘才向真实 stdout 写 `RB_R75_NEXT_SCOUT COMPLETE <lane> <run_id> <pid> <terrain_sha256> <source_sha256>`。最后走 Forge 正常退出 API。PID 来自 Java 8u202 HotSpot，宿主必须同真正 child PID、状态和时间核对。错误或文件碰撞可能留部分文件；不得清除后重试或补造 marker。
- 主窗归档实际 argv、真实合流日志、原始 request 以及输出、前后输入 SHA 和进程状态，并独立检查 fresh/world 树。沿用旧 `terrainForge` 的 world audit 思路，以 `scout_save` 替换旧世界名，允许新 `session.lock` 和**仅** prefix 涉及 region 的空 Anvil lookup headers。真正的失败、观察或授权决策不由离线门禁替代。

## 离线构建和验证

```powershell
$t = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke\nextForge'
python -B "$t\build.py"  # 默认 next，离线复核旧设计，不写 JAR
python -B "$t\build.py" --frame bootstrap-followup  # 复核独立框，不写 JAR
# 仅当独立框目标尚不存在时，--frame bootstrap-followup --publish 才会写出固定制品。
```

`build.py` 只读取已有 ForgeGradle 缓存与固定 MCP→SRG 映射，使用 JDK 8u202 和缓存 SpecialSource，不启动 Gradle、Minecraft 或占游戏槽，不访问系统临时目录。编译与夹具仅写 `D:\codex\2026-12-01\qi-wa\work\forge-validation\tmp\r75-bootstrap-forge` 下的专用临时子目录，结束回收。每次编译只从可重现的冻结框生成一对 Java 常量：`FRAME_SHA` 和 `DESIGN_NAMESPACE`。请求仍须逐字节匹配 Java 从该设计独立推导的 seed、候选、唯一块预算及固定 ABI；没有运行时选框或任意几何参数。

| 独立框冻结项 | 值 |
| --- | --- |
| 框 SHA-256 | `00bf338f0ce06e120e0f6f2a1a7593a284b263983a8be8b7ab92001b3176a711` |
| 设计命名空间 | `rb-r75-natural-next-frame/v1/bootstrap-followup` |
| Forge SRG JAR | `D:\codex\2026-12-01\qi-wa\work\forge-validation\inputs\r75-bootstrap-followup\rb-r75-next-forge.jar` |
| Forge SRG SHA-256 | `e777fa52b768547bb53c68e6978a7cc34592a89d349ff3833b68cf1694081467` |

`--publish` 独占新建对应框的固定路径，绝不覆盖；旧 `tools\rb-r75-next-forge.jar` 原封不动。两个输入同名而位于不同目录是有意的：宿主用绝对输入路径与登记摘要预检，暂存后仍叫 `<profile>/rb-r75-next-forge.jar`，满足 Java 对 staged CodeSource 路径的校验。

独立框已离线核验两条 lane 的真实 CLI 请求、两个交叉框请求拒绝、变异请求拒绝、SRG/FML 反汇编和 10 项启动/清理夹具。每条 lane `1 / 4 / 24` 组的六个**合成**前缀通过 Python 的 terrain、source、marker 校验；唯一块数分别为 `53 / 212 / 869` 和 `53 / 212 / 1113`。真实 Java 8u202、Forge 2859、FFD 1.7.1 与 R79 SRG Port 的两条 Forge 侧预检均通过，交叉送入另一框的侧车均拒绝。**没有用此冻结品启动 Minecraft、生成世界或产生侦察原件。**
