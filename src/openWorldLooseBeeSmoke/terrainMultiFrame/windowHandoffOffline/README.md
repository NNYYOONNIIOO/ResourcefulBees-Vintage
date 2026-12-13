# Plains multiframe：terrain → 真人窗口的离线交接

**仅离线门禁与源码审计。未批准、未实现多框真人 observer 入口、未跑窗口。** 写集只有本目录 `handoff.py`、`test_handoff.py`、`README.md`。门禁只读冻结 frame、共同协议和 `pairingOffline` 的输出，不改两侧 adapter、旧 recorder/回执、生产或总录；没有 launcher、存档操作、输入模拟或观察回执生成。下面的窗口绑定格式是**供下一阶段接线的契约**，不是旧 v1/JAR 已支持的 ABI。

## 源码查实：哪些可复用，哪些不能作为证据

| 审计点 | 既有 recorder 能证明/校验的部分 | 多框窗口仍必须补齐 |
|---|---|---|
| 会话 seed / band / 脚位 | [Forge `LooseBeeRecorder`](../../java/com/teamresourceful/resourcefulbees/smoke/openworldloosebee/LooseBeeRecorder.java) 以实际 `WorldServer.getSeed()` 检查旧常量、匹配存档文件夹、玩家脚块；[现代 `LooseBeeObserver`](../../reference/java/rb26/openworldloose/LooseBeeObserver.java) 同时检查 `ServerLevel.getSeed()` 与 `WorldOptions.seed()`，也只收旧 seed，且 X/Z 限 ±256。两端旧 runtime 元数据写的是常量，不是新 seed 的直接读回。 | 不换用旧 v1 `check-plan` / `verify_lane`，也不把新锚塞进旧包。未来端以新计划原字节 SHA 绑定 session，从真实加载的正常主世界读回**有符号 64 位** seed，现代再核 options；证据中用十进制**字符串**。`band` 是冻结计划身份，不是游戏字段；支持已批准的该层、该侧原 feet XYZ，不重选，不要求跨版本坐标相等。Forge 缓存 SRG 的 `GuiCreateWorld` 确认接受合法非零 `Long.parseLong`、无效文本会退化成字符串 hash；只核对输入框不足。 |
| 真人和持续暴露 | 两端检查同一个活的、非 FakePlayer 的 Survival 玩家，且仅一人、锚块已追踪、保持初始的精确 XYZ，两段连续服务端逻辑 tick。现代额外查 memory connection、未发布、视距/模拟距离 10、tick manager 未 freeze 且 20；Forge 旧窗有 integrated + channel open + 视距 10，**不等于**证明本地频道、未开 LAN、关闭作弊/极限/奖励箱。 | 未来 Forge 可以用缓存 SRG 已核对的 `NetworkManager.func_150731_c()`（Netty local channel）和 `IntegratedServer.func_71344_c()`（share-to-LAN 设置的公开标志）补连接门，仍不是人类证明。必须由主窗/真人另证 fresh、普通创建设置、可见本地前台、原版鼠键自然抵达和未暂停。连续逻辑 tick 不排除无 tick 的壁钟暂停。 |
| 晴早与生境 | 两端 arm 时查 `onGround`、原生日钟 `% 24000` 的 `[0,1000)`、世界与保存天气的无雨/雷暴以及已加载的 exact `minecraft:plains`（Forge 已初始化列；现代脚部 Y 的 zoom，经已可见 FULL chunk）。之后查设置/玩家/同一精确位置与 tick 链；旧源码天气、`onGround`、Plains 是 **arm 检查**，不能宣称逐 tick 天气或四周全 Plains。 | 保留此 arm 门；原版 Normal 真实世界人口/装饰后的实际脚位可能与地形 scout 的可站预测不符。到不了或站不住就记不可用；不垫块、改时、睡觉、换点或重开。 |
| native spawner 与插入存活 | [Forge `NativeJoinPath`](../../java/com/teamresourceful/resourcefulbees/smoke/openworldloosebee/NativeJoinPath.java) 从最近的 `EventBus.post` 检查连续 SRG `World`→`WorldServer`→`WorldEntitySpawner.func_77192_a`→世界/集成服 tick；[现代 `NativeJoinPath`](../../reference/java/rb26/openworldloose/NativeJoinPath.java) 从最近 dispatch（只归并相邻重载）核 section manager / `addFreshEntity` / 固定 Java stream / `NaturalSpawner.spawnCategoryForPosition`→`spawnForChunk`→`ServerChunkCache.tickSpawningChunk`→集成服 tick。只收该世界、观察段、水平圆半径 128 内的 RB 与 exact vanilla bat 类；现代拒 `loadedFromDisk()`，Forge 拒 forced/先已存在。末 tick 重查最终未取消、同 UUID/对象/世界且仍存于世界并活着。 | 把原生栈和 END/Post 查找接入新身份，不靠 `NATURAL` label、简单栈子串、`CheckSpawn` 或单独 `Join` 代替；不把 chunk-gen、巢出蜂、磁盘、指令、繁殖或预热居民算作新到达。不调用生成、不造正控、不清实体、不加 chunk ticket。命中证明的是**一次插入并存活到 tick 末**，不是尝试数、pack、长期留存、cap 或全世界出现率。 |

旧 [Forge `contract.py`](../../contract.py) / [现代 `verify.py`](../../reference/verify.py) 的 tick/逐行规则可复用，旧计划和整个 `verify` 路由不可直接复用。旧 [真人运行说明](../../INTERACTIVE_SLOT.md) 的可见前台/受管退出原则仍适用；本 frame **不采用** `windowNavigation` 的按键辅助，也不使用 scout 私有桌面。无需采集私有账号或键盘日志。上述 Forge 两个 API 与 GUI seed 分支已用本地 Forge 2859 SRG 缓存 `javap -c -p` 核对；没有用游戏验证新路径。

## 门禁 A：第一个窗口之前锁定全批（仍不授权）

1. 主窗在另行批准的地形阶段结束后，用原 [pairing replay](../pairingOffline/README.md) 对 24 格原件做共同 + 两侧平台回放；保存 `audit.py replay` 的**原 stdout bytes**、退出码与独立审阅固定的 SHA（不是 `plan` 输出、共同 `matrix` 或手抄 JSON）。保留原始归档与 pinset；Windows 上不要让会改编码的 PowerShell 重定向转码 stdout。门禁不重跑平台校验器。若不是完整的 24 格已验收地形、不存在同 seed 同层双锚、归档不可信或没有候选新 observer，**停**。此处的 SHAs 是一致性/防串档，不是签名；把伪造文件的 SHA 从同一份文件送回 CLI 不会认证来源。
2. 仅接 `C.aggregate` 已选的每层最低配对 `seed_index`；实际晋级表按 `N→M→F`，每对仍为奇数 Forge→现代、偶数反向。一份清单锁**全部且仅**晋级窗口（最多 3 对 / 6 档），每侧自己的锚。即使计划侧后来无法启动，也保留该 lane 状态，不插入替代 seed、锚或重试，不补无双侧锚的单边。冻结 `frame` 与共同协议、主窗已有 terrain pinset/replay 原字节、四份窗口工具（两侧 observer、对应 verifier）、计划原字节；同时审查 verifier 实际依赖及缓存/类路径，脚本 SHA 不隐含其导入或运行环境的 SHA。
3. 每个计划给独立 canonical UUID 和真实文件夹名 `rb-loose-window-<run_id>`，拒绝复用任一 **24** 格 scout UUID（包括未晋级的）或其他计划 UUID。只换文件夹名不保证 fresh；除下述宿主清单，绝不复制 scout 或既有存档。JVM 侧须实际比较加载源、frame/plan 和存档。这份门禁只核计划、原件哈希和独立工具 bytes，不做 JAR 字节码/entrypoint 判定，**旧 JAR 即使刻意重新 pin 也不会变得支持新计划**。

`handoff.py` 的输入格式（统一 JSON；重复键拒绝、读有界、输入为绝对普通文件）。可从 `plan_binding()` 检视派生固定字段，无生成/改写命令。

- manifest 精确字段：`schema=rb-open-world-loose-bee-multiframe-window-manifest/v1`；`frame_sha256, base_protocol_sha256, terrain_replay_sha256, terrain_pinset_sha256`；`tools_sha256={forge:{observer,verifier},reference:{observer,verifier}}`（值都是小写 SHA）；`plans=[{lane_id,plan_sha256}, …]` 按晋级顺序。独立记录 manifest 原字节 SHA；两个 observer JAR 必须不同，也不能是任何 terrain probe。
- 同目录 `<lane_id>.plan.json` 精确字段：`schema=rb-open-world-loose-bee-multiframe-window-plan/v1`；同四个 campaign 哈希；`lane_id,side,seed_index,seed,band`（`seed` 为原 frame 字符串；`seed_index` 是 JSON 整数）；`anchor`、`survey`（原 XYZ 与 52 列覆盖）；`scout={run_id,probe_sha256,receipt_sha256,terrain_sha256,source_sha256,platform_audit_sha256}` 原晋级侧；`inputs_sha256` 原 frame 该侧引擎/制品 pin；`tools_sha256` 对应侧 `{observer,verifier}`；新 `run_id,world`。原 terrain receipt SHA 又绑定其日志/原字节 ledger。两侧计划都不能指向对方的 terrain。

```powershell
$h = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldLooseBeeSmoke\terrainMultiFrame\windowHandoffOffline'
python -B -m unittest discover -s $h -p test_handoff.py -v
python -B "$h\handoff.py" --help

# 未来只读核已有的主窗归档；下列变量须为实际绝对路径 / 外部预先固定的摘要。
# 目前不能用旧 v1 JAR、旧回执或合成单测填这些参数。
python -B "$h\handoff.py" --terrain-replay $replay --terrain-replay-sha256 $replaySha `
  --terrain-pinset $pinset --terrain-pinset-sha256 $pinsetSha `
  --manifest $manifest --manifest-sha256 $manifestSha `
  --forge-observer $forgeObserver --forge-verifier $forgeVerifier `
  --reference-observer $refObserver --reference-verifier $refVerifier
```

退出 `0` 仅 `HANDOFF_MATCHED_NOT_OBSERVED`（`run_authorized=false`）；`2` 是拒绝（含完整地形无成对锚），没有观察输出。14 个定向单测在内存用合成晋级/计划与行对照查缺格/无配、只取预注册顺序、错误 seed（含浮点舍入/JSON 数字）、错层/侧/脚位、stale SHA、旧 schema、重用档及正控分支。测试没有读取真人玩家/terrain 回执或写窗口证据；测试中的 `REPLAYED` / native stack 字样不是实际现场。

## 门禁 B：宿主交接与验收（将来另行授权；本分片不签发）

- **场前**：主窗独占同一 `run/rb-active-instance`，记录受管 JVM 句柄/PID、工作目录/真实启动 argv 与二进制 pin；检查目标路径/存档不存在。由真人在可见桌面用原版菜单以计划中的 save 名和准确 seed 创建全新 Normal 单人 Survival。冻结 [共同协议的设置](../../reference/protocol.json)：难度 Normal，结构、自然巢（cap 2）、可选开发者/支持者蜂、自然刷怪、昼夜/天气启用；关闭奖励箱、命令、极限和 LAN，视距 10、现代模拟距离 10、Forge 现代村庄设置。26.3 用同固定源重建并核实 exploded classpath；Forge 固定 R54、Forge 2859 和仅官方 FFD 1.7.1 Curse 9983436。未来端与宿主覆盖全套设置，不能把 legacy 未检查的项默认为已验证。
- **现场**：同一操作者（主窗若最终不能满足则如实记明，不补假证）用真实鼠键从该档出生点正常走、跑、跳到本侧原脚位，自然落地站定，不传送/自动输入/挖建/与实体互动/另加玩家/按实体择点；进入、沿正常路线、到达和保持前台由操作者与宿主管理记录交叉核对，不凭 `human:true`、连接或 marker 推断。不要以账号凭证、自动截图抓键或私有桌面代替。维持单人同档同精确位置，不暂停、不离开/重新 arm。无法安全自然抵达、现场不具备、正控缺失等都不能给出零。
- **原始时间线**：用单调宿主时间记录进程起始→初次真实世界进入 ≤300 s，入世界→落地到锚 ≤600 s，到锚→自然晴早 arm ≤1500 s，arm→完成 ≤600 s，完成→正常退出 ≤120 s；并记录输入/焦点/暂停异常。旧 `PLAN_FROZEN <run> <sha>` / `WINDOW_START <run> <tick>` / `WINDOW_COMPLETE <run>` 不是入口、首次到锚或进程收尾证据。保留同 JVM 唯一有序标记，START 的游戏 tick 与 witness 首对一致；需要确定入世界/到锚的信号（宿主确认或未来只读事件）及正常采证。主窗从外部看日志，不夺焦点、不触发游戏动作。服务端是 **1,200 预热 + 6,000 连续世界逻辑 tick**，每对为 `[t,t+1]`，观察 `[ticks[1200][0], ticks[-1][1])`；壁钟上限不替代 tick 分母。保持原位，到 COMPLETE 再正常退档、退出游戏；仅在确认同一进程正常退出 0 与原件封存后回收槽。异常、不明身份/退场、重复标记、缺事件、回执/日志不符等不收作观察。真实客户端写入 region/player/level 本来就正常，不能照搬 scout 的只读世界目录白名单。
- **原始证据**：保存计划/manifest、真实运行 seed/世界/操作者本地连接与生境/设置证据，同一 run 的原始 witness、原始日志、实际工具/源 hash、宿主上述顺序与受管进程退出记录；新目录归档，不重写旧回执，不移动存档来证明 fresh。预先绑定的 verifier 必须回放平台原始 witness 与 host ledger；手抄汇总、任何 synthetic witness 或借来的蝙蝠无效。后续配对只用同 frame/manifest 两侧均验收的同 seed 同层窗口。另一计划侧若可按原序安全执行可留其单侧状态，但不能把缺侧补零或换下一 seed。

`inspect_native_sample(bound, sample)` 只是未来验收器可复用的**内存子检查**，没有对 witness CLI、无宿主回执 schema、也不接触输入设备。`bound` 为门禁 A 的一个 `windows` 元素；`sample` 须由未来已 pin 的 verifier 从**同一原 witness**投影 `plan_sha256,run_id,world,side,seed_index,seed,band,anchor,status,dimension,player_uuid,ticks,joins`。`seed` / `anchor` 应取实际已验证的世界 seed / 玩家脚位，不用计划值填补缺失；`dimension` 保留 Forge `0` / 现代 `minecraft:overworld`。子检查核完整 tick 链、区间/半径、平台栈、UUID、最终取消/存在证明字段；**它不能证明 JSON 真来自 JVM 或一次真实鼠键会话**。不从其他会话合并行，也不能拿孤立 `bats` 计数来通过。仅返回 `ROW_REPLAY_ONLY` / `observation_accepted=false`：

| 已通过未来原始/宿主完整验收之后 | 可发布的结论 |
|---|---|
| 窗内 ≥1 个同 tick 插入并完成确认的 RB（`NATIVE_RB`） | 确认 RB 到达；不要求另见蝙蝠。 |
| RB 确认数 0，且**该观察段同窗**≥1 个通过同样检查的 vanilla bat（`SAME_WINDOW_BAT`） | 仅此完整窗口可发布“观察到 0 个确认 RB 到达”。不是没有蜂/没有尝试，也不保证将来正控。 |
| 无 RB/蝙蝠确认（包括只见预热、已取消/未加入的蝙蝠），或未建立真实合规窗口 | 完整但无正控为 `UNAVAILABLE`，无值；未跑/不能接触为 `NOT_RUN` 或窗口不可用；证据破损为失败/拒绝。不开 `arrivals: []` 缺省值，不给未配 cohort 补零。 |

下一步只在真实双侧晋级、主窗另行批准后：用独立 observer 入口接 A 的新计划身份与原 recorder 内核，冷编译并验 spawn/tick ABI、原始 marker/host 账本和 fail-closed 的覆盖；再由主窗持槽人工验证。**当前没有用此分片执行新的地形或玩家窗口，也没有可用的启动命令。**
