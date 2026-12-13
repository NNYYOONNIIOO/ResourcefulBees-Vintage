# R75：修复启动后的独立野蜂地形框

2026-12-09 预登记。旧 [next 框](NEXT_FRAME_RUNTIME.md)的首格在进入原生侦察前失败；旧登记、请求、侧车及回执仍属于旧框，不能重试或纳入本框。新框使用 `05ae7491` 的 Forge 存档名修复；不读取旧框结果、地形或任何出生记录来挑选 seed 或坐标。

## 事先固定的设计

`next_frame.py frame --frame bootstrap-followup` 输出的 canonical JSON SHA-256 为 **`00bf338f0ce06e120e0f6f2a1a7593a284b263983a8be8b7ab92001b3176a711`**。沿用原 wire schema、四格先后顺序和只读原生边界。只改变 seed 和候选排序的哈希盐为 `rb-r75-natural-next-frame/v1/bootstrap-followup`，仍取固定环带与每象限前六；无预选、补抽、重排或先侦察一侧来安排另一侧。

| seed index | seed（有符号十进制文本） | Forge 访问的唯一原生区块上限 |
| --- | --- | --- |
| 1 | `8726176195244733575` | 869 |
| 2 | `4034332639544219306` | 1,113 |

四格仍按 `s01-forge → s01-reference → s02-reference → s02-forge` 串行，1 个槽，每格至多一次／300 秒。每格至多 24 个中心、每中心读取全部 52 列。候选须干燥净空、中心 exact `minecraft:plains` 且至少 39 个同群系列。固定 Forge `14.23.5.2859` / Java 8u202 / 官方 FFD **`1.7.1 / 9983436`**；26.3 使用相同的固定 NeoForge / Olympus / RB 本地类与资源。专服 TCP 与 EULA 不属于此只读取地形的探针。

- 共用工具以 `--frame bootstrap-followup` 选此框，默认 `next` 的旧登记和冷回放仍逐字节可重算。新登记只在 `work/forge-validation/receipts/r75-natural-bootstrap-followup/registration.json`，没有自定义档名来重新领取格。侦察仍用 `work/forge-validation/run/rb-active-instance`；确认退出、归档、复核后才释放。失败不续跑、不当作地形耗尽。
- 启动前另行记录两端专制侧车、冻结 R79 Forge 成品与登记的独立散列；双侧各格先执行 `check`，确保真实类路径和框 pin，再逐格 `run --execute`。护栏见[原合同](NEXT_FRAME.md#3-归档结构与两端原生边界)和[原宿主手册](NEXT_FRAME_RUNTIME.md#主窗运行方法)；使用新框时其四种 CLI 命令均追加 `--frame bootstrap-followup`，归档/冻结件路径必须换成本框。
- 只有四格完成、主窗复核原件和原生边界，且同一个 seed 同时出现双锚点，才可另行适配真人观察。这个地形框不执行真人观察、计数蜂或签收世界自然出生；没有配对并不表示没有蜂。

纸面回归：43 项共用 Python 测试通过；旧 `FAILED` 框冷重放退出 `2`，JSON 原字节 SHA-256 **`1769e34e91aa437894a92391e43b73fe75c6b11326cad618d07fa4e3fce6f11c`** 与原归档一致。新旧 seed 的低 48 位、文件、登记和运行请求均隔离，旧证据不能串框。此预登记不等于已取得样本。

## 2026-12-09：启动前的制品与实际类路径冻结

以下制品均为独立文件，不指向下一次 Gradle 会覆盖的路径。先核对 [Forge 侧车](nextForge/README.md)（`f9f9d027`）和 [26.3 侧车](nextReference/README.md)（`08c2e307`）的离线构建记录，再由主窗读实际文件验证。官方 FFD 固定 SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。

| 角色 | 制品 SHA-256 |
| --- | --- |
| [Forge R79 正式 SRG](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/r75-bootstrap-followup/resourcefulbees-1.12.2-r79-c23e90d3.jar) | `0b3a232404b814520fcc49bef02287e21b8c83195211b0ad6aa56fbf3d480244` |
| [Forge 侦察](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/r75-bootstrap-followup/rb-r75-next-forge.jar) | `e777fa52b768547bb53c68e6978a7cc34592a89d349ff3833b68cf1694081467` |
| [26.3 侦察](D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/r75-bootstrap-followup/rb-r75-next-reference.jar) | `bb828c5f163cf680f90d91c4df25fda19530d00da3259b5499af8a5a8421717c` |

[登记](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-bootstrap-followup/registration.json)（559 字节）SHA-256：**`b10858ca697e9bcab77a0569a2299e02b068edbb362e2b370ad349d37561f503`**。预检前后均无运行槽，未启动游戏。主窗逐格用两条独立 CLI 生成请求和作宿主检查；记录哈希均吻合。两格 Forge 均核对 24 个真实 classpath JAR、Java 8u202／Forge 2859／原包 FFD 1.7.1；两格 26.3 均复核固定类与资源散列，实际缓存审计 SHA-256 `ad897fe9d4db3a6f58440b5e8aef5c3a6780176cff5f449290aceacecae62cf8`。复跑 43 个共用、15 个 Forge 宿主、16 个现代宿主离线测试。

| 格 | 原始请求 SHA-256 | 主窗 preflight JSON SHA-256 |
| --- | --- | --- |
| `s01-forge` | `86405d6b57401068879e274b2144e7664d9d15ef0e1c1513518cb871bd150b9f` | `62c335108c7b7b1c3fff219c9c11d833f877c613a96e9d02d617ce71612af4b9` |
| `s01-reference` | `19d1009fd2cfcbd150277b5de174abe5e7ab0cbf81b879030cff3ffb10923408` | `db86c5500a900add9a57fbdc7e9b5d482cf38816d11301b24de4eaee00f2e573` |
| `s02-reference` | `f4fbd8771c7ba2e87b4bcbbf6e8d7c9b2944e0b622452d9be719c1969655ca6d` | `9022890281c1d9296403eae710ed093ff3963c02e8d994eb8ddaed97b63a16a5` |
| `s02-forge` | `419a0f20c1fd996816eb8eca58b812aa70d13a64519caa96077b297131d12dcd` | `e9a5029e3a4b29bc09a8cb6b1444477a16747aa6498dad387148dbab3f3ad128` |

## 2026-12-09：实际四格闭环与冷复核

主窗用此前登记的原件按序完成四次启动，各 JVM 正常退出 `0`；全部原始请求、合流日志、原生输出和宿主 SHA 独立复核。使用同一个测试槽，逐格归档后回收；四格合计活跃时间 **75,881 ms**，复核后无游戏进程、无槽目录。两格 Forge 原生读取前后均无玩家、无已填充区块、无时间推进；后置区块数严格为本格坐标去重上限。两格 26.3 读列时仍未初始化、无区块 holder／世界 tick；正常关档工作在侦察完成后，没有共享侦察档。

| 格 | JVM PID／用时 | 实际中心／列 | 干燥 Plains 中心／该类中心最高 Plains 列 | 回执 SHA-256 |
| --- | --- | --- | --- | --- |
| [s01-forge](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-bootstrap-followup/s01-forge/receipt.json) | `22568`／13,689 ms | 24／1,248 | 4／32 | `1c61d23e59b31d19fe3d5bcdfa180e72aa3158a1a10b569e5d827e19cf013065` |
| [s01-reference](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-bootstrap-followup/s01-reference/receipt.json) | `42112`／24,117 ms | 24／1,248 | 0／无 | `2b780d7869fd29f96cbc0a58bd1c138a2b855344c698d0ce3fb5a38e068e438f` |
| [s02-reference](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-bootstrap-followup/s02-reference/receipt.json) | `41888`／23,879 ms | 24／1,248 | 1／15 | `13b117fdb53165026d868b29296babeaa9700846785a59488c1b142c60218c35` |
| [s02-forge](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-bootstrap-followup/s02-forge/receipt.json) | `43148`／14,196 ms | 24／1,248 | 2／32 | `668356ce0d387a92f4ddbce27f7206f9099e11068a1576d91bf76830a6736358` |

[独立冷回放](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r75-natural-bootstrap-followup/cold-replay.json)退出 `4`：`FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED`，SHA-256 **`aa65101eff99286a0568bd8b0b2d0c7274ff80886273ec19a10ed8225cf47ace`**。四格各自 `UNAVAILABLE`，不是之前的启动失败：**96 个中心、4,992 个实测列**都有效，但没有达到 39 列的干燥平原锚。旧 `next` 框仍是 `FAILED`，旧样本未混入。未开启真人观察窗，未观察并比较自然生成率，不能把地形耗尽记为零野蜂。不得因已知列数回头放宽阈值或挑点补抽。标准 TCP 专服仍是另一个验收项。
