# R86：固定 26.3 真人野蜂 observer 的 Java ABI

**`COMPILED_AND_CHECKED_NOT_LAUNCHED`，真人窗口 `NOT_RUN`。** 本片从共享 `main` 的 `2b761a43` 起，只提交 `java/rb26/openworldloose/LooseBeeObserver.java`、`offline/R86ObserverAbi.java`、`offline/check-r86-observer.ps1` 与本文。参考 `D:/GitHub/ResourcefulBees-26.3` 只读；未改 Forge recorder、Python verifier、共用文档、`NativeJoinPath.java`、协议字节或未跟踪的 `forgeWindowInput`。

## Plan、witness 与宿主绑定

- **v1** `rb26-open-world-loose-bee-plan/v1` 仍只接受原八个键：`schema`, `protocol_sha256`, `scout_sha256`, `run_id`, `world`, `anchor`, `survey`, `probe_sha256`。固定 seed `1313166164`，原锚点 X/Z `[-256,256]`、64 格间隔；旧日志格式不变。
- **v2** `rb26-open-world-loose-bee-plan/v2` 恰为相同八键再加 `world_seed`、`terrain_pair_sha256`。`world_seed` 是 JSON **字符串**，解码后只允许 `0` 或 `-?[1-9][0-9]{0,18}` 形式且须落在 signed 64-bit 范围。拒绝 JSON number、非字符串、空格、加号、前导零、`-0` 和溢出。`terrain_pair_sha256` 是 `[0-9a-f]{64}` JSON 字符串。v2 严格 UTF-8 / JSON，拒绝重复计划键和重复 `survey` 键。
- `protocol_sha256` 一直绑定本目录 `protocol.json` 原件（`f590a8f3740a2e653f78ca7bdfa51ea746a48b67d63ebeb1b9a37587023083b6`）。v2 的 `scout_sha256` 必须取晋级 seed 的 **26.3 侧原生 `terrain.json` 原字节**，不是另一侧、日志、回执或重新序列化的 JSON。Java 检查散列的格式与协议 pin，`plan_sha256` 照旧散列完整计划原字节（含 `world_seed` 和全部散列字段）；Java 不打开地形原件或认证配对。宿主必须独立复核真实地形配对、选中侧、seed、首个合格锚与各原件 SHA，不能从计划自证。
- v2 的 observer X/Z 数值包络为 `[-1536,1536]`，仍须落在 64 格格网，以覆盖 R85 spread 锚点；它不代替宿主的冻结候选表（R85 的外环 `384 ≤ max(|x|,|z|) ≤ 1536`）或站立条件。两版皆保留脚位 Y `[-64,318]`、52 列、至少 39 列 Plains，且到场后从已加载 FULL 块读取脚部生境。
- 实际 `ServerLevel.getSeed()` 和 `WorldOptions.seed()` 必须**分别**等于本版计划的 `long worldSeed`，开始采样与每个 PRE/POST 时都检查。原 `rb26-open-world-loose-bee-witness/v1` 不增字段；`runtime.seed` 经 Gson 以 `Long` 输出精确 JSON **整数**，不是 plan 的字符串。`COMPLETE` 时两处实际 seed 与该值相同；`ABORTED` 无采样效力。活动 mod / 代码来源 pins、真人本地连接、Normal 生存世界、自然晴晨、距离 10、半径 128、1,200 预热 + 6,000 连续采样 tick、原生 join 与 POST 存活判定均未放宽。

| `RB26_LOOSE_WINDOW` 后的标记 | v1 | v2 |
| --- | --- | --- |
| 冻结 | `PLAN_FROZEN <run_id> <plan_sha256>` | `PLAN_FROZEN <run_id> <plan_sha256> <pid>` |
| 启动窗口 | `WINDOW_START <run_id> <tick>` | 相同 |
| 完成 | `WINDOW_COMPLETE <run_id>` | `WINDOW_COMPLETE <run_id> <witness_sha256>` |

v2 的 PID 来自实际 `ProcessHandle.current().pid()`。`WINDOW_COMPLETE` 只在新版或旧版 witness 的 UTF-8 字节（含末尾 LF）已用 `CREATE_NEW` 成功写出后发出；v2 散列的就是传给 `Files.write` 的同一字节数组。`DISABLED`、`WINDOW_ABORTED`、写失败都不是成功完成标记。冻结只证明 JVM 已装载计划；完成只证明写出文件。正式验收仍需由宿主以同一 JVM 句柄核对 PID、日志顺序、原文件哈希、真人证据和正常退出；本片只供主窗 preflight/handoff 和原 witness 分类，不签发观察或配对验收，也没有采样零。

## 离线红绿和构建证据

用封存的 `receipts/rb26-loose-terrain-plains-01/preflight.json`（`93be16836b74cda60557e962513708a26f482cb654e26f08ece644ea26dab228`）及其 123 项类路径。runner 预先核对 `clientRunClasspath.txt`（`e01b6f14b6267e97a21d98361cea65c2d9727a394e5cf1edf125b7587897e8c6`）、`D:/java25` 的 Java `25.0.3+9-LTS`、固定 patched Minecraft 26.3 / NeoForge `26.3.0.46-beta`、RB `2.0.1-alpha.1`、Olympus `1.9.5`、Gson、bus、ASM 和协议 pins；不运行 Gradle、启动器或任何游戏，不接触槽。环境与 JVM 临时目录和 `user.home` 均指向独占 `work/forge-validation/tmp/r86-observer-26` 下的新运行目录；输入原件不写入，测试不生成 witness。使用 `javac --release 25 -proc:none -encoding UTF-8` 和固定时间戳 `jar`，将 Java 单测另编译，不打入 observer JAR。

```powershell
$ref = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldLooseBeeSmoke\reference'
& "$ref\offline\check-r86-observer.ps1" -Baseline  # 读取 Git 固定基线到 scratch，不 checkout
& "$ref\offline\check-r86-observer.ps1"           # 当前源码、Java fixture 与固定 native 字节码检查
```

| 2026-12-10 离线证据 | 结果 |
| --- | --- |
| `red-9d98c9142b514cb4a3ed37c0d376f617/abi.log` | `2b761a43` observer 编包成功，第一枚合法 v2 seed 被旧 ABI 拒绝，子 JVM 退出 `1`：`Wrong plan schema or protocol`；runner 按预期识别红灯。 |
| `green-1745c33adff74bf5b96d2408df576772/abi.log` | 退出 `0`，6 个正例 / 51 个反例。正例覆盖 R85 两枚冻结 seed `-4643745385026951088`、`1496651921087552050`，还覆盖 `0`、long 两端点及 v1 固定 seed；检查 level/options 任一错配、原计划字节绑定和 witness 数字 Long。夹具坐标、地形散列和运行 ID 均不作真实证据。 |
| 同一 green 目录 `native.log` / `bytecode.log` | 固定 26.3 原生栈、join/POST 插入顺序、已加载查询与 Java 25 根对象 stream 通过；`javap` 核对两个真实取 seed 调用、Long 装箱、v2 PID 及 `CREATE_NEW` 写后才进入 v2 成功散列分支，v1/ABORT 各自使用原标记。未在客户端里实测运行标记。 |

**主窗 handoff JAR（仅离线构建件）**：`D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r86-observer-26/green-1745c33adff74bf5b96d2408df576772/rb26-open-world-loose-bee-probe.jar`，SHA-256 `5a8952dda63f19cc1149aee56d25bf9d94b5958ceabd9f232462b21bc9727428`。独立 green 目录复编所得 SHA 相同。未复制到 `tools`、`inputs` 或游戏槽，未产出新地形或真人回执。
