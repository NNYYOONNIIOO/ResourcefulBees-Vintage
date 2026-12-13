# Plains multi-frame：冻结输入、离线回放与双侧晋级

**最初阶段仅编写地形采集接口；实际批次见下文。** 本目录不含游戏入口、不写/签发回执、不创建或接管实例，不实现真人观察器。旧 81 点 / ring320 的协议、选择、制品与结果均原样保留。设计来自 [已提出的四 seed 方案](../../../docs/WILD_BEE_NEXT_FRAME.md)；README 只交付新 frame 的准备工作。

## 冻结输入与复核

- `frame.json` 原字节（UTF-8/ASCII，LF）：schema `rb-open-world-loose-bee-multiframe/v1`，SHA-256 `2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89`（亦见 `frame.sha256`）。144 条 canonical 坐标的 SHA 是 `4bf6441b760c12b4391afbed3217654d7c301486df69422d3b395775700364f0`，与提案相同；不把 `frame` 命令的包装 JSON 当原字节打包。
- 固定 4 个 signed `long` seed、三层 `N/M/F`、每层 12 候选。两侧共 24 格；每格必须按序读完一候选全 52 列之后，才检查 `dry_clear`、中心 `minecraft:plains`、覆盖 ≥39/52。首合格即止；只有 12 个全读且无合格才是地形 `UNAVAILABLE`。Forge 一格的请求 chunk 精确上限为 558–636 之一（包含中心）；现代需保持 pre-init 零 holder。两侧可选不同 XYZ，不是坐标同一性实验。
- 按 seed 序号再按 `N→M→F` 编排；奇数 seed 在层内 Forge→现代，偶数相反。每格一个独立 fresh 世界，一格最多一次。**现契约不把三层合并到同一个 JVM**：同一侧把三层一口气读完会越过冻结的层内侧序；停而保留 JVM 轮到另一侧又违反唯一槽和退出确认。也还没有同 JVM 内逐次重复原生 fresh 世界/精确 pre-population 的证据。不因优化改变 side order、复用存档、合并 Forge provider 或重置边界；目前最多 24 个串行 scout JVM，仅一个槽。未来若另外批准顺序与 native 生命周期设计，再评估种子级合并。

```powershell
$m = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\openWorldLooseBeeSmoke\terrainMultiFrame'
Get-FileHash -Algorithm SHA256 -LiteralPath "$m\frame.json"
python -B "$m\contract.py" frame
python -B "$m\contract.py" schedule
python -B "$m\contract.py" request --side forge --seed-index 1 --band N
python -B "$m\contract.py" request --side reference --seed-index 4 --band F
python -B -m unittest discover -s $m -v
python -B "$m\offline\check_java.py"
```

`frame/schedule/request` 只输出配置/几何，不读游戏、不产生样本。冷端 Python 合约验错前缀、跨层/seed、严格整数与原文件哈希、源边界、PID/markers、完成矩阵和确定性晋级。缓存 Java 8 + Gson 2.8.0、Java 25 + Gson 2.14.0 双编译，实测 Java 发出的内存夹具原字节被 Python 各侧回读，覆盖 long/白名单/完整列/首选点/耗尽、marker 与坏 resource 拒绝。冷 JVM 只有纯 Java test class，不加载游戏；只用现有验证根 `tmp` 的专属 scratch，结束删除，无系统 TEMP 或留存制品。Gson/Java 缓存如有不同，`check_java.py --help` 显示显式路径入口；不下载。

## 给两侧 adapter 与主窗

见 [ADAPTERS.md](ADAPTERS.md) 的 Java 源 API、嵌入资源、raw terrain/source、完整 marker、pinset 和归档规范。`forge/` 和 `reference/` 各代理独立；共用源不用复制旧树。JVM 采样器只消费注册的原生 Reader，host 仍独立确认真实平台 JAR/类资源来源、确切 fresh 世界与退出、采集边界和世界写入审计。两代理的 platform `verify` 要先通过，下面是另一层只读交叉回放；SHA 与日志关系不等于宿主签名。正式 pinset 谈的是确切两侧探针包，**此处不创建**，也没有可填的真实新回执。

只有在后续主窗另外批准运行并归档后，回放已有文件（下方 `$pinset`/`$pinsetSha` 为独立冻结的真实 pinset 原件，当前没有）：

```powershell
$archive = 'D:\codex\2026-12-01\qi-wa\work\forge-validation\receipts\rb-loose-bee-terrain-multiframe-01'
python -B "$m\contract.py" verify --pinset $pinset --pinset-sha256 $pinsetSha --receipt "$archive\s01-n-forge\receipt.json"
python -B "$m\contract.py" matrix --pinset $pinset --pinset-sha256 $pinsetSha --receipts-root $archive
```

矩阵只读取预先命名的 24 格，列出每侧实际候选/围窗列数和选择、12 对按层的联合状态与缺失原因。无格目录为 `NOT_RUN`，有真实失败回执为 `FAILED`，缺件/拼错摘要或重复 run ID 为 `REJECTED`；都不能是地形耗尽。`matrix` 仍给有界状态摘要，有 `REJECTED` 退出 2；合法的 `FRAME_INCOMPLETE_NO_PROMOTION` 或 `FRAME_COMPLETE_NO_PAIR` 可能退出 0，不能据此启动。只有 24 格全是合规 `ANCHOR_READY` 或 `UNAVAILABLE`，才按每层最小 seed index 选择首个同 seed 两侧均合格的**地形**配对，最多 3 对，保留各侧原锚和来源。输出 `terrain_promotion_only` 从不创建计划、证明真人可达/到达或授权实跑，更不等于野蜂观察或零到达。

## 主窗冻结：两端离线输入已签收

[独立制品 pinset](pinset.offline.json) 的原字节 SHA-256 为 `3d640fb084ac3111b5169143e73863be16dc024c66f09c3fa4dc6adb86b193f0`。这是主窗比对两端导出 JAR 后固定的**离线输入**，不是启动许可或回执。各复查 `s01-n-forge` 与 `s01-n-reference` 的实际缓存，分别为 `INPUTS_CHECKED_NOT_OBSERVED`、`REFERENCE_INPUTS_CHECKED_NOT_LAUNCHED`。共享契约 18、Forge 11、现代 17、[双端配对门禁](pairingOffline/README.md) 12 项，共 58 项离线测试通过。预注册的 24 格、12 对和原先侧序未变；派生清单 SHA-256 `7523d3c9c9f0d1e1e0ed8647f3c0279312ec3ab5fe4fdfdc0a8f75e216c5e819`。该离线阶段没有生成地形或玩家回执。

主窗另冷验 [Forge 单槽宿主](forgeHost/README.md) 和 [真人窗口晋级交接](windowHandoffOffline/README.md)，各 14 项。宿主只有显式允许后才执行对应格，不吐出伪地形回执；晋级验证只读取已经签收的 24 格及真人来源证据，不模拟输入或调用刷怪逻辑。固定阶段的宿主和交接契约能复用，不代表旧 observer 已能读这些新种子或远锚。

## 主窗实测：24 格与双侧冷回放

2026-12-08 完成固定 Forge R54（官方 FFD 1.7.1）／26.3 的 24 个地形侦察格。仍按原编排串行复用一槽；各格正常结束后归档。最后从磁盘用[配对门禁的 `replay`](pairingOffline/README.md#归档后的配对门禁)重验原始输入和两平台校验：**24/24 接受、22 格完整耗尽、2 格仅单侧合格、12 对均未晋级**。合计实际检查 275 个完整候选、14,300 列（Forge 138／7,176；26.3 137／7,124）。固定输入与计划哈希不变，离线合约的 58 项测试也通过。

| 单侧合格 | 该侧首个合格候选 | 脚位 XYZ、Plains 列 | 同 seed 同层对侧 |
| --- | ---: | --- | --- |
| `s01-f-forge`，`-2960452266623484036` | 第 6／12 | `(640, 64, 1344)`，43／52 | 26.3 耗尽 12／12 候选、624 列 |
| `s04-n-reference`，`6312290769307609575` | 第 5／12 | `(-448, 92, -320)`，45／52 | Forge 耗尽 12／12 候选、624 列 |

[配对冷回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/rb-loose-bee-terrain-multiframe-01/pairing-cold.json) SHA-256 `4969ffa348fc9caa0c470d0f1490ff93e80f7c380f42a42ffe6265239f107eaf`，`FRAME_COMPLETE_NO_PAIR`（退出 `0`）；`terrain_promotion_only=[]`、`observation_status=OUT_OF_SCOPE`。这是完整的**地形筛查**而非玩家采样：不能把两格跨 seed／跨层配成一对，未启动本批真人窗口，没有野蜂计数，不是观察到零，也不据此改自然生成率。旧框和 ring320 均未加入分母。
