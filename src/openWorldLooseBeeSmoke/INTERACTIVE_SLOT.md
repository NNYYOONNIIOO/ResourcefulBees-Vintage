# Forge 野蜂窗口：主窗与真人的单槽接线

**接线说明，不是启动器，也不是实跑回执。** 本页补充 [recorder 与构建说明](README.md)。正式冷验需包含下文 PID 和 witness 哈希标记的新 SRG observer。未验证真人进场、锚点可达或窗口完成。若主窗没有可操作的可见客户端、还没有盲勘察确定的锚点，或未获单槽授权，就先停在准备阶段；无样本，不记零。

## 能复用什么

- 复用现有 stock release 客户端的 **Java 8、Launcher classpath、assets、natives 与单槽保管**。[`stage-release.py`](../smoke/fixtures/honey-boating/stage-release.py) 的 `organize(gradle_home, installer, profile)` / `stage(...)` 可以复用；**不直接执行**那个脚本的 honey fixture CLI。[私有桌面 wrapper](../smoke/tools/win_private_desktop.py) 新建非输入 desktop、拒绝输入 desktop，也不切进去；现有 colony runner 还等自己的 fixture verdict。两者都不是可交互入口，不能只换 probe 或取消窗口隐藏参数来复用。
- 主窗须从**有现场真人的 Windows 可见输入桌面**启动同一 stock client JVM，普通 `Singleplayer` 即可，无需 LAN、外部服务器或连接脚本。缓存 Forge 2859 SRG 字节码中，`Minecraft.func_71371_a` 创建 `IntegratedServer`，经 `NetworkSystem.func_151270_a` / `NetworkManager.func_150722_a` 建本地 channel，由 `NetHandlerLoginClient` 走 `C00Handshake` / `CPacketLoginStart`；服务器 `NetHandlerLoginServer.func_147326_c` 经 `PlayerList.func_148545_a` 取得真实 `EntityPlayerMP` 并调用 `FMLNetworkHandler.fmlServerHandshake`。这是静态路径依据，不是本机构建或实际连接成功的证明。`GameSettings` 干净默认难度是 Normal；`IntegratedServer.func_71217_p` 将普通客户端渲染距离同步给服务器 `PlayerList`，recorder 核对的是同步后的有效距离，不仅是客户端滑块。
- 真人正常行走必然按原生逻辑生成/发送沿途块，站定也会留下正常玩家票；这正是要采的暴露，不是零干预地形的保证。除普通客户端外，不加观察玩家、预生成器、区块读取/加载指令、探针导航、按键脚本或 teleport。只用原版 F3 确认脚部坐标；不根据巢/蜂出现与否选路、换点或延长预算。

## 主窗可以自动做的事

### 1. 只读预检（不占槽）

1. 选定并冻结发布态 SRG Port JAR 与 `openWorldLooseBeeSrgProbeJar` 产物。探针预期在 `$v\port-build\build\open-world-loose-bee-probe\srg\rb-open-world-loose-bee-probe.jar`；缺产物就等合批，不拿 mapped JAR 或 R34 探针代替。用 `Get-FileHash -LiteralPath <实际文件> -Algorithm SHA256` 记录两包和下列输入；若 `organize` 从另一缓存路径解析到库，检查**实际 classpath 文件**相同的 pin。资产索引与 classpath 只用现有缓存，缺失即停止，不开下载。

   `$v = D:\codex\2026-12-01\qi-wa\work\forge-validation`；`$fg = $env:USERPROFILE\.gradle\caches\forge_gradle` 是默认缓存位置（可用主窗同一已核对的缓存）。

   | 输入 | 现有位置 | SHA-256 |
   | --- | --- | --- |
   | Forge universal | `$fg\maven_downloader\net\minecraftforge\forge\1.12.2-14.23.5.2859\forge-1.12.2-14.23.5.2859-universal.jar` | `bd8314729d787e35164476d75afb337afb9783917e4f6fa1f77f049adba22f2d` |
   | Vanilla **client** | `$fg\minecraft_repo\versions\1.12.2\client.jar` | `8ada07da5ee77dad3527bd7278fbd05ee1fc8a597813b216a871a2d7d64cc64f` |
   | 官方 FFD 1.7.1，Curse `9983436` | `$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar` | `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76` |
   | Forge installer（供 `organize` 读版本清单，不投放） | `$v\inputs\forge-installer.jar` | `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76` |

2. 与现代对侧先冻结**共同协议**：seed、地形预设、设置、盲勘察/安全到场规则、启动/到场/等自然早晨与窗口结束的壁钟上限及各自起算点。Forge 单独只收一个 `anchor:[X,Y,Z]`（脚部方块，向下取整）和 `survey:{cells,focal_cells}`，记住勘察原始列数据和采用理由；不能从 R34 巢名单或运行中的刷蜂结果反推它。坐标不与 26.3 配对，也不写进两边共用的协议。没有可信的独立地形输入或没有可安全步行到达的地点，则不开始本窗；不要在测量存档里试点，再拿它开窗。本说明不填假坐标或假 `survey`。
3. 选一组新回执文件名（`$v\receipts`，统一唯一 basename），检查没有旧文件，顺手检查 `$v\run\rb-active-instance` 是否存在即可；**空槽查询不是预约**，不读另一任务的存档。已有计划草案可用 `python -B "$repo\src\openWorldLooseBeeSmoke\contract.py" check-plan --plan $plan`（`$repo` 是现有 checkout；`$plan` 是绝对路径）。它查 schema/形状，主窗仍需核对实际 JAR 哈希、盲勘察来源与协议。

### 2. 有授权才可写入：预备同一个槽

1. 用 [`runtime_slot.py`](../smoke/tools/runtime_slot.py) 的 `reserve_runtime($v\run)` 原子取 `$v\run\rb-active-instance`，保留返回的 `identity`。槽存在/有遗留锁定时停止；不另开、不删除别人的槽。使用 `<slot>\client` 为 `--gameDir` 和 `cwd`。建 `<slot>\home` / `<slot>\tmp`，将子进程 user-home / `HOME`, `USERPROFILE`, `APPDATA`, `LOCALAPPDATA` 指向前者，`TMP`, `TEMP`, `TMPDIR`, `java.io.tmpdir` 指向后者，不用系统 TEMP；去掉继承的 `_JAVA_OPTIONS`、`JAVA_TOOL_OPTIONS`、`JDK_JAVA_OPTIONS`、`CLASSPATH`，只重加主窗已审核的离线设置。无旧 `saves`、`playerdata`、`config`、`options.txt` 拷贝，不从游戏账户的现有 profile 启动。
2. 在槽内调用 `organize(gradle_home, installer, profile)`（第一个参数是 Gradle 用户目录，不是 `caches/forge_gradle`）；它会**写** `<slot>\natives`，不是只读预检。`stage` 默认复制到 `profile/mods`，只放选定 RB、官方 FFD、本 SRG observer，各复核投放哈希；不放 R34、fixture、额外 coremods 或 agent。在槽里写入已冻结协议的工作副本和本次全新计划。`world` 取一个没有重名、可原样成为 save-folder 的短 ASCII 名，如 `rbloose01`；按 [冻结计划字段](README.md#交给主窗的正常客户端接线尚未接线或获槽启动) 保存 UTF-8 无 BOM `plan.json`，再次 `check-plan` 并保存原字节和哈希。`witness.json` 必须还不存在，且父目录在槽内。
3. 主窗把 `organize` 返回的 `cp, natives, assets, index, forge` 放入**参数数组**，`-D...` 都在 `-cp`/main 之前。下列是交给主窗现有进程控制的参数形状（不是游戏动作脚本）：

   ```python
   argv = [str(java8), '-Xmx2G', '-XX:-UsePerfData',
           f'-Duser.home={home}', f'-Djava.io.tmpdir={tmp}',
           f'-Djava.library.path={natives}', f'-Dorg.lwjgl.librarypath={natives}',
           f'-Dnet.java.games.input.librarypath={natives}', '-Dforge.logging.console.level=info',
           f'-Drb.openWorldLooseBee.plan={plan}', f'-Drb.openWorldLooseBee.witness={witness}',
           '-cp', ';'.join(map(str, cp)), 'net.minecraft.launchwrapper.Launch',
           '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
           '--version', forge['id'], '--versionType', 'Forge', '--gameDir', str(profile),
           '--assetsDir', str(assets), '--assetIndex', str(index),
           '--username', 'RBLooseBeePilot', '--uuid', 'd1a75b0b7f844c01ae7ae19ff13b4115',
           '--accessToken', '0', '--userType', 'legacy']
   ```

   上例是测试专用的普通**本地** client session，不是公网账号或绕过在线认证。由已登录的可见桌面会话直接启动（例如同会话内 `Popen(argv, cwd=profile, env=env, stdout=log, stderr=STDOUT)`）；不使用私有桌面、后台服务、Session 0 或不可交互会话。主窗保留实际 JVM 的进程句柄、PID 及合并 stdout/stderr 的文件（如 `<slot>\forge.log`），从桌面外读取标记，不夺游戏焦点，不等待旧 fixture verdict，不让 recorder 自动退出。如果只有无窗工具，或者可见窗口不能接收真人鼠键，就停止，不替代真玩家。

## 必须由现场真人完成

1. 在主菜单用 `Options → Video Settings` 设渲染距离 **10**，建存档后不再调。保持干净 profile 的 Normal 难度；不用旧 `options.txt` 或 mod config。通过 `Singleplayer → Create New World` 以 plan 中短名新建**一个**存档：`1313166164`、Default/Normal 世界类型、生存、结构开、作弊关、奖励箱关，不复制种子世界模板或 reopen。名字若被存档列表改成不同目录，终止本次而不是改计划。保持原生刷怪/昼夜/天气规则及冻结的 FFD 现代村庄、自然巢开启/占用上限 2、开发者/赞助者蜂开启；不调游戏规则来救失败的设置。
2. 真人用鼠标键盘正常从出生点走到那个脚部 XYZ，F3 的 `Block` 可读坐标（负数取 floor），自然落地后放开移动键，在原地保持**同一实际位置**，不是只留在同一块。不开作弊、不挖建/垫块、不飞/骑/睡、不用传送或 `/time`/`/weather`，不与实体互动，不让第二人加入。记录到场耗时与正常来路；不能安全到达或原地受到扰动，不用别的点或清除居民补救。达到锚点后保持游戏在前台、不打开会暂停的菜单、不切屏；主窗在另一界面读日志，不用客户端动作轮询。
3. `PLAN_FROZEN <run_id> <plan_sha> <pid>` 只是装载；PID 必须是宿主保留句柄的 JVM。满足单真实连接、锚点已发送/真实晴朗早晨 `[0,1000)` 等条件才会自然看到 `WINDOW_START`。不要用睡觉或改变时间追赶预算。`WINDOW_START` 后是 1,200 世界 tick 预热与连续 6,000 世界 tick 观察（20 TPS 下约 **6 分钟**，不含启动/到场/等天气；壁钟不能代替世界 tick）。保持站定至主窗从日志确认 `WINDOW_COMPLETE` 或通知预算失败；整个过程中不根据刷蜂结果做选择，也不在同一 JVM 重装录制。

## 收槽与归档冷验

**只收 Forge 原框单侧真人窗；这不是双端签收。** 现有 [Forge 原框地形回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/open-world-forge-plains-loose-terrain-01.json) 已重新冷验为 `ANCHOR_READY`（第 80 个候选 `[-256,64,256]`，42/52 Plains，回执 SHA-256 `281d057e07c1bf6f34e8ab623570310d9f64eb3443c42a5db7b2e401f1144a3e`）。已复核原件 `$v\tmp\honey-contact-static\forge-r50-control.jar` 的 SHA-256 为 `fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf`，与该地形绑定相同；缺原件即停，不用 R64/R65 顶替。现代原框无锚点；外环和多种子 24 格未晋级双侧窗口，本入口不接受它们。装饰后的实际路线、到场和窗口均没有实测。

1. 主窗在原固定 Forge/FFD build 参数追加 `-I src/openWorldLooseBeeSmoke/build.init.gradle openWorldLooseBeeSrgProbeJar`，再用[原框 `window_plan.py prepare`](windowNavigation/README.md#主窗可直接冷读与渲染冻结计划) 核对地形、Port、实际 SRG observer 哈希及 `human-visible` 意图。旧 observer 缺日志标记，预检会拒绝；不换计划或 witness schema。仍用上文 normal client 生命周期和 stock Forge 控制台日志，不换 headless/fixture main、私有桌面、自动走路、辅助玩家或脚本正控。recorder 每个采样边界只认未开放 LAN 的集成服和同一原生 Netty 本地连接；检测不出人是否亲自按键。
2. `WINDOW_COMPLETE <run_id> <witness_sha>` 只代表写出了原始字节。仍由真人用 `Save and Quit to Title`、`Quit Game` 正常退出，确保实际 JVM 已退出 `0`；不归档成成功的情况包括缺真人/不可安全到场、未完成、超时、`DISABLED`/`WINDOW_ABORTED`、强制终止。不要改站点或时间来挽救结果。先确认进程退出，再由主窗独占归档以下同 basename 的**未转码**文件到已有 `receipts`。普通存档会合法写 `level`、region、玩家数据；不沿用 R34 空世界文件白名单，不搬存档、不复用。保存到场方式/路线、单调钟标记、受管真实 JVM 句柄和启动/JAR 复核证据；不记个人账号凭证。

   | 文件 | 内容 |
   | --- | --- |
   | `.plan.json`、`.binding.json` | `prepare` 的两份计划原字节；binding 绑定 plan、terrain 与已冻结共同协议 `reference/protocol.json`。 |
   | `.witness.json` | recorder `CREATE_NEW` 发布的原始字节。 |
   | `.forge.log` | 同一受管 JVM 的完整 stock console stdout/stderr，32 MiB 上限；不代替成 `latest.log` 或拼接重采的片段。 |
   | `.json` | 主窗在真实、正常零退出后记录的 `rb-forge-open-world-loose-bee-window-receipt/v1`，字段见下。另行记录该回执 SHA-256 供冷读。 |

   主窗回执顶层恰为 `schema,run_id,world,runtime,wall_ms,inputs_sha256,files_sha256`。`run_id` 和 `world` 原样取 plan。`runtime` 恰为 `path`（全局 `run\rb-active-instance` 绝对路径）、`host:"stock_forge_integrated"`、`input_mode:"human-visible"`、`fresh_save:true`、`normal_ui_exit:true`、`child_exit_confirmed:true`、`pid`（真实子 JVM 整数 PID）、`jvm_exit`（整数 `0`）。这些布尔是**主窗核实后的记录**，不可预填当成事实。`wall_ms` 以实际宿主单调钟逐段记录整数毫秒：`process_start_to_world_entry`、`world_entry_to_anchor`、`anchor_to_window_start`、`window_start_to_complete`、`normal_shutdown`，各上限为 300／600／1500／600／120 秒，不从日志壁钟或 tick 数推造。`inputs_sha256` 恰含 `forge,vanilla_client,ffd,rb,probe,protocol,terrain_receipt`，按实际投放 JAR 和原始协议/terrain 回执字节核对；`files_sha256` 恰含 `plan,binding,witness,log`，各取**归档原字节** SHA-256。
3. 无启动冷验：

   ```powershell
   $s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldLooseBeeSmoke'
   $v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
   # $windowReceipt: 主窗该次实际归档 .json 的绝对路径；$recordedSha: 签收时独立记录的 SHA-256
   python -B "$s\windowNavigation\check_forge_window.py" --receipt $windowReceipt --receipt-sha256 $recordedSha `
     --terrain-receipt "$v\receipts\open-world-forge-plains-loose-terrain-01.json"
   ```

   只读重验已签 base-frame terrain 与原始绑定，再要求同份 stock 日志有唯一且顺序正确的 client main、客户端 `PLAN_FROZEN`（run、plan SHA、PID）、集成服启动、服务端 `WINDOW_START`（首个 START 的 **total tick**）、`WINDOW_COMPLETE`（run、原 witness SHA）和之后两条正常 client/server 停止日志。旧的 `reference/verify.py verify --side forge` 继续校验 witness 的原生栈、tick 末同 UUID/对象存活、边界及窗口；它自己不认证宿主进程。冷验拒绝（退出 2）、`UNAVAILABLE` 和没开窗都**没有分布数据**。确认 RB 到达是正证；若无 RB，只有同窗同半径至少一只确认的原版蝙蝠才允许记观察零。有效分母仍是单一真人、单锚点、水平 128 格、6,000 世界逻辑 tick；1,200 预热不计。不按每次尝试、每块或 pack 算率。结果标 `paired:false`，不输出向总录晋级的 manifest。
4. 此工具只验证归档之间的一致性，不能从 JSON/日志证明人类输入、fresh save 或进程身份已被真实宿主核实；没有真人在场或可信的现场记录时**不可签收**。确认同一 JVM 已退出、证据写入并复验后，主窗才用 `discard_runtime(scratch, runtime, identity)` 回收**自己的**唯一槽；退出不明则留槽并报告。

离线回归：`python -B -m unittest discover -s "$s\windowNavigation" -p 'test*.py' -v`。测试用合成内存日志与 witness 证明拒绝旧探针、错 PID/哈希、错序/缺退出、非原生加入、缺 tick 及未确认正控；它们不是实机样本。Java 8 验证复用 [offline/check_java.py](offline/check_java.py)，从既有映射缓存编译和 SRG 重映射，核对实际归档标记、只读本地连接与原生栈；不启动客户端或服务端。
