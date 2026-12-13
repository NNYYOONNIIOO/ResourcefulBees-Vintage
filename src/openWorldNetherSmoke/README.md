# Nether Wastes：自然巢普查预登记（仅离线就绪）

本目录是独立采集协议，不是新实例。已有 [Forge 只勘察探针](FORGE_SCOUT.md)，**主窗 R40b 已实测零区块勘察并复放；没有实测 Nether 目标块、自然巢计数或跨端对照。** 不沿用或重命名 Plains 的采集器、协议和回执。将来实机仍由主窗授权、串行使用现有 `work/forge-validation/run/rb-active-instance`。

## 公共协议

双方都用 [`protocol.json`](protocol.json) **UTF-8/LF 原始字节**，不重序列化。SHA-256：`7315b28fa858e844797118ba56e24e10780c04a2aa44ebaba627dc0d291e5922`。只做 `nests / nether / nether_wastes`；新 Normal 世界、相同世界 seed `0x4e455354`（`1313166164`）、Normal 难度、生存、结构和自然巢开启、无奖励箱、初始巢内蜂上限 2、开发及支持者蜂开启、原生 `doMobSpawning=true`。在零玩家、零世界 tick 内完成。不同引擎各自保留地形、RNG、生成顺序和原生可用物种；不补齐缺失物种、不取名单交集，不把未支持或未观测的内容当实测零。

- 每侧独立勘察 `cx,cz ∈ [-48,47]` 的 9,216 个 chunk。外层 `cz → cx → Y → dz → dx`；`Y=[32,64,96]`，`dx,dz=[2,6,10,14]`，格点是 `16*chunk+offset`，包括负坐标。全窗口 442,368 次 block-XYZ 生境查询。保留每块每层 16 个原始生境值及一个 16 位 Wastes mask（`bit=4*dzIndex+dxIndex`）。三层合计至少 36/48 格才入框，不另设单层下限。勘察只问生境，不读块、巢、居民、结构或地面可站立性；36/48 是勘察阈值，不是可生成地形比例。
- 用固定 draw seed `0x52424652414d45`（`23153817885429061`），按 `SHA-256(ASCII("rb-world-distribution/v1/census/{draw_seed}/{cx}/{cz}"))` 升序，同值按 `(cx,cz)`，取前 128。各侧独占写并刷盘原始格点、候选框、排序目标、请求并集，记录计划的原始字节哈希，**早于首个 provider 请求**。不足 128 则 `unavailable`，无部分分母、不扩大或重抽。
- 已选目标加最小一圈 Chebyshev halo，按 `cz → cx` 的去重并集请求，直接请求最多 1,152；引擎自己完成阶段和依赖，依赖块不入分母。只走原生 provider，禁止手调 generator、populator、feature、结构放置或编辑方块/NBT。各目标走完首轮原生生成、halo 到达规定阶段后，从完成区块只读普查，不在读数时补载。全高 `Y∈[0,256)`，巢的 ceiling 搜索窗口是 `[10,245)`，不要按 128 截断落点普查。
- 每个选中**落点** chunk 保留一行，包括空行。只数最终仍在且有原生自然巢归属的 tier-one：`pos`（含实际 Y）、原始 `material`（块注册 ID）、`biome`、`occupants`（首次活动前的原生 RB 蜂种）。Forge 另带 `ffd_biome`。有证据的结构巢另列、排除；未归属同 ID 块、未完成依赖、预加载、已 tick 或其他不可观测性为 `unavailable`（输入错误另报失败），不是零。落在非 Wastes 的自然巢仍在总数和原始分布；只在焦点分子排除，焦点分母仍是 128。无坐标逐项配对，也不提供全世界频率或 parity 判定。

以后真实清单仍用 `rb-world-distribution/v1`（`platform` 为 `forge-2859-ffd171` / `rb-26.3`，`dimension=nether`、`habitat=nether_wastes`）；同协议 SHA、世界 seed，运行时回执另绑定产物、配置、原始计划/证词、日志和清单的字节哈希。现有 `tools/world_distribution.py` 只在两边完整真实 `observed` 时给出 `descriptive_pair`；单侧或不可观测不产生率差。不拿 R15/R16、Plains 或单元测试填分母。野蜂、End、其他 biomes 的对照均不在此批。

## Forge 可验证点与预加载边界

1. **离线已确认输入。** Forge `14.23.5.2859` 这条路线只接受官方 FFD `1.7.1`、Curse `9983436`、SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。`verify.py pins` 直接验既有 JAR 并报 `ChunkGeneratorNether`、`NetherGeneration`、`GenerationData`、`NetherBiomeSource` 的类字节指纹；它**不**验证运行中的 Forge/RB JAR、配置、类来源、实际生成器选择或探针构建。实际候选由主窗冻结。现代输入必须是 `source-rebuild-26.3`，不是历史 patched JAR；验证对应 ready 回执和 patched JAR，并检查内置 Normal 的 `minecraft:the_nether`、`minecraft:noise` / `minecraft:nether`、`multi_noise` / `minecraft:nether`，`min_y=0`、build height 256、logical/noise height 128。内置 JSON 不是实际世界已载入的证词。
2. **初始化不是文件系统纯读。** 固定 FFD 的 `NetherGeneration.create` 在缺少引擎标记时查看 `DIM-1/region/*.mca`；已有任一 `.mca`（包括空头）会记 `legacy`，`AUTO` 下回落。`DISABLED`、非精确原生 `WorldProviderHell`、`AUTO` 加载 Nether API 也可回落。应从未初始化的路径走现有原生 Forge/FML Normal `WorldServerMulti`，保留 `AUTO`，不强开 `ENABLED`，不提前查 Anvil 或预写标记。成功初始化由 `MapStorage` 立即写**根** `data/ffd_nether_generation.dat`，Anvil 自身写 `session.lock`。因此可以争取**勘察不加载区块**，不能声称初始化不写文件。
3. **运行时必须证明是已挂接的 XYZ 源。** 在生成准备之前、逻辑服务端线程，记录 dimension `-1`、实际 provider 和 `getChunkProvider().chunkGenerator` 为 FFD `ChunkGeneratorNether`、`NetherGeneration.source(world)` 与该生成器实际使用的 `NetherBiomeSource` 是同一对象、原生注册状态无 Nether API/额外 biome 提供者、前后均为零加载且勘察期间没有加载/请求、也没有 tick。只有此时用该源的 `get(blockX,blockY,blockZ)`，不是 new 一个源、不是 quart 近似、不是 `world.getBiome` 的列值。Forge 存 `ffd_biome` 的五种原始枚举语义（`nether_wastes`、`soul_sand_valley`、`crimson_forest`、`warped_forest`、`basalt_deltas`）及 `NetherBiomeSource.legacy(...)` 的真实注册投影；Wastes 投影为 `minecraft:hell`，**反推不成立**，其它投影可受注册影响。现代端应在真实 Nether holder 尚为零时核验实际 `NoiseBasedChunkGenerator` 和 Nether multi-noise preset，用同一世界的 native zoom + `getUncachedNoiseBiome`（不是 provider 回退）。勘察前已有 holder/chunk 或没有能卡在该窗口的入口，须报 `unavailable`；不卸载/清空重做，不冒充离线 frame。Forge 入口的 [R40b](FORGE_SCOUT.md#r40b-正式包的原生-scout) 已实跑，现代入口仍未交付；没有用离线脚本构造生境。
4. **首次 population 和归属另需现场证词。** Forge 目标要证明 FFD 的 `PopulateChunkEvent.Pre/Post` 与后续原生 `GameRegistry` 中的 RB generator 已经过，同一新 chunk `isTerrainPopulated` 且尚未 tick；单独 `Post` 不证明 RB 跑完。现代目标要有 fresh `FULL/LevelChunk` 及原生装饰下成功写入的证据。两侧都须将被动记录的成功放置关联到最终块和初始 BE，不以结构模板同 ID、静态预测、预置 tile 或造居民替代。Forge 软件包的类指纹、marker 和空头均不能证明这一步。

现有证据只作先验界标：`work/forge-validation/receipts/loose-bee-spawn-ffd171-r15.json`（`f7c7ac6ff617c6d00ec0b02668f99b7b8ea1ccde4c29b21a4884630045ad9aea`）实跑已挂接 XYZ 边界，报告加载数不变及文件名 `session.lock`、`data/ffd_nether_generation.dat`，但该夹具关结构，文件原字节未随回执保存。`natural-nest-ffd171-r16.json`（`bb55d83284507e68d68e65e3c4ca57f99921cacdc6ece75544d59aa90bc481ae`）见证已加载的原生 FFD generator、128/256 高度区别和受控放置/冷读，不是 Normal 自然样本。两份回执均未修改、未用于本批 footprint 自测。

## 只读核验：不启动、不占用槽

Python 3.11+，只用标准库。以下两条已通过：真实已缓存输入返回 `offline_pins_match`；14 项合约全绿。测试字节只在内存中构造，**不是引擎生成的 marker 或区块证据**；未创建世界、产物、临时目录或新回执。

```powershell
$root = 'D:\codex\2026-12-01\qi-wa'
$repo = "$root\outputs\ResourcefulBees-1.12.2"
$v = "$root\work\forge-validation"
python -B "$repo\src\openWorldNetherSmoke\verify.py" pins --validation-root $v
python -B -m unittest discover -s "$repo\src\openWorldNetherSmoke" -p 'test_*.py' -v
```

未来如果有**已停且尚保留**的 Forge 世界目录，可在主窗受控回收前只读核验。`scout` 只用于未做 provider 请求的快照；普查结束用 `census`。两者都不租槽、不准备存档；不要对活动世界运行。`$retainedStoppedForgeWorld` 必须是实际世界根目录，不是实例根目录：

```powershell
python -B "$repo\src\openWorldNetherSmoke\verify.py" footprint --world $retainedStoppedForgeWorld --phase census
# 仅勘察保留的目录用相同调用，但 --phase scout
```

| 路径 | 严格接受条件 |
| --- | --- |
| `session.lock` | 必须有，正的 8 字节大端 Java long；这不认证生成时间或新鲜度。 |
| `data/ffd_nether_generation.dat` | 必须有。最大 256 字节，单一 gzip member、CRC 正确、没有 extra/name/comment/尾随数据。解压必须是原生 unnamed root compound，只含 `data` compound 的唯一 `TAG_String Engine=modern_nether_v1`，恰好两个结束标签。拒绝 `legacy`、附加/重复字段和错误位置。依据固定 FFD `GenerationData` 与 Forge `MapStorage`/`CompressedStreamTools` 封装，不写回或解压到磁盘。 |
| `DIM-1/region/r.<rx>.<rz>.mca` | **只有 `census` 允许**，坐标须为规范十进制 region 坐标；严格 8,192 字节全零（`RegionFileCache` lookup 初始化的两个扇区）。任何 location/timestamp 字节、第三扇区或其它维度头均拒绝。允许零个头，不藉此推断是否请求过 chunk。 |

目录只允许 `data`、`DIM-1/region` 及它的父目录、Forge 查 `idcounts` 时创建的空 `DIM-1/data`、原生空 `data/functions`、`data/advancements`、`playerdata`、`structures`；其它路径（`level.dat`、`*.dat_old`、玩家/结构/函数/进度文件、其它 region 或 `data` 内容、链接/reparse point）均拒绝。检查针对可信、静止目录的普通文件和未命名数据流，并不是并发写入防护或文件来源认证。stdout 成功为 JSON（`allowed_footprint_only`、文件 SHA-256、空头数和 `runtime_observed:false`）；失败只写 stderr，退出 2。即便将来实物 footprint 通过，也仅表示符合这份无持久化区块白名单，不能证明无内存区块、无存档前史、生成器身份或自然巢数量。R40b 启动器在退出确认后对实际世界根应用 `scout` 足迹检查；未对任何实机 Nether 目录跑 `census` 足迹检查。
