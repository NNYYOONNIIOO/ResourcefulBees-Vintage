# R85：拉开盲选地形窗，真人验收仍未开始

后续见 [R86 交接](R86_PAIRED_WINDOW.md)：已登记并通过四格前检，未侦察、未观测。以下是 R85 冻结时的状态和操作约束。

**状态：`PAPER_ONLY_NOT_SCOUTED`。** 2026-12-10，从共享 `main` 基线 `40135d79` 开始的独立工具片。只更改下一框的几何取样与其侧车/宿主绑定；不生成真人 plan，不启动游戏、不碰运行槽或 EULA。不修改 [R80 四格](BOOTSTRAP_FOLLOWUP.md)、[原框合同](NEXT_FRAME.md)或[原生宿主合同](NEXT_FRAME_RUNTIME.md)。[移植总表](../../docs/PORTING_PLAN.md)的 R80、R84仍是未签真人野蜂。

## 阻塞：没有同一个 seed 的双锚，不是没有蜂

从 `work/forge-validation/receipts/r75-natural-bootstrap-followup` 用 R80 的独立 registration SHA `b10858ca697e9bcab77a0569a2299e02b068edbb362e2b370ad349d37561f503` 复算四格。校对每格的 `request.json`／`receipt.json`／`terrain.json`／`source.json`／完整 `jvm.log` 及 `host.json` 绑定的侧审计散列。冷回放与归档 `cold-replay.json` 逐字节相同：SHA-256 `aa65101eff99286a0568bd8b0b2d0c7274ff80886273ec19a10ed8225cf47ace`，退出 **4**，`FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED`。四格均正常退出、全读 24 × 52，共 96 个中心、4,992 次列读取；不是早退、超时或之前 `next` 首格失败。旧 `next` 冷回放也仍逐字节为 `1769e34e91aa437894a92391e43b73fe75c6b11326cad618d07fa4e3fce6f11c`，退出 **2**。

| R80 格 | 干燥且 exact Plains 的中心数／其中最大列数 | 所有中心的最大列数（门槛 39） | 本格不同列／重复读列 | 原 `terrain.json` SHA-256 |
| --- | ---: | ---: | ---: | --- |
| `s01-forge` | 4／32 | 32 | 845／403 | `10123cdb24e24c653300a38507e658eb97c3a28d5e7fd422a61ba6e1c81d4c67` |
| `s01-reference` | 0／— | 8 | 845／403 | `9ccc418d2282dfb2f445a31b7e8f4c9a8c8d81395c5e55a5355365bba4a612c5` |
| `s02-reference` | 1／15 | 15 | 1,089／159 | `6fd5048d636fd863baa750b5c09f0c52777d444abfaeade46e779b86b47162f3` |
| `s02-forge` | 2／32 | 35 | 1,089／159 | `0e163629e05987b4121e1ae3bd2303c91b93423ac34bfd01147207755385c092` |

不同列按**各格内**的 `(pos[0], pos[2])` 去重；最大列数取每候选 `biome == minecraft:plains` 的列数。最大具体阻塞是这两组 seed **没有任何一端**满足本框的 Plains 覆盖，26.3 的落差更大；仅改变站立检查或启动入口不能从这四份原件产生锚点。可避免的取样重叠是四格合计 **1,124** 次重复读列，不证明它造成 Plains 缺失，也不推断其他 seed 的双锚概率。过去的 81 点、外环、多 seed、巢普查和合成记录都不进入新框分母。

## 新框：`r85-spread`（独立散列，未看新地形）

- `next_frame.py frame --frame r85-spread` 的 canonical JSON SHA-256 为 **`d3ae06284645960624e440fe5130eadd464243cda9140ff552c10444b312eb66`**。用固定命名空间 `rb-r75-natural-next-frame/v1/r85-spread` 作 SHA-256 前缀；`world-seed/{i}` 的头 8 字节按 big-endian signed long 解码，两个 seed 文本依次是 `-4643745385026951088`、`1496651921087552050`。没有读取这两个世界、出生点、结构、蜂、巢或一端结果来挑选另一端。
- 原点 64 格格网上，中心范围为 `384 ≤ max(|x|,|z|) ≤ 1536`。按 `(SHA256(命名空间 + '/center/{i}/{x}/{z}'), z, x)` 排序；逐个扫表，每象限仍六个，且和**所有**已经入选中心的 Chebyshev 距离至少 256（含跨象限）。只做这一次固定抽样，不补抽或现场换点。每格 24 处中心仍各读完整 52 列，但不再共享列或 Forge 区块：耗尽时每格 **1,248** 个不同列，Forge 精确访问 **1,272** 个不同区块（含中心，保留原无正交相邻区块的棋盘约束）。区块去重上限比 R80 的 869／1,113 高；**四格、每格一次／300 秒、总活跃 1,200 秒、一个槽**不变。也不承诺新站点步行可达，或实际运行能在时限内结束。
- 原生 Normal Overworld、结构开、奖励箱关；不改 Forge 装饰前的实测脚部/原生列或 26.3 pre-init/零 holder 的原生列。双方持同 seed、同顺序，但各自只到本侧首个 `dry_clear` + 中心 exact `minecraft:plains` + **≥39/52** 为止；中心不合格也必须读齐 52 列。只在四格全部有效后给同 seed 的首个双锚，坐标可不同；跨 seed、有缺格、坏证据或重试都不得晋级。`TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED` 只表示地形合格，仍返回 `NOT_OBSERVED_NO_LAUNCH_PLAN`。
- 版本沿用 Forge `14.23.5.2859` / Java `8u202` / 官方 FFD **`1.7.1 / 9983436`**（SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）。现代固定 `source-rebuild-26.3`（Minecraft 26.3、NeoForge `26.3.0.46-beta`、RB `2.0.1-alpha.1`、Olympus `1.9.5`）；`frame` 继续钉死各固定输入的 SHA。归档 R80 侦察使用的 R79 发布包／适配器只作旧证据，不借用其登记或侧车。

## 已完成的离线验证

- 79 项 Python 回归：31 项冻结框／共享宿主、15 项 Forge 宿主、17 项 26.3 宿主、16 项旧真人契约／交接对照。合成 38/52 与 39/52、缺格、跨 seed 只各命中一侧、串用旧登记与旧回执、错归档路径均覆盖。
- Forge 离线 `javac`、SRG 重映射、原生调用与生命周期字节码核对通过。只读现有 JAR（R80 的 24 个引擎 JAR 依原侧审计 SHA 核对；另外四个编译输入仅复制到 `work/forge-validation/tmp/r85-naturals` 中的私有目录），不运行 Gradle、不写共享缓存。Java 合成夹具两格分别覆盖 53／212／1,272 区块前缀，拒绝旧框请求，10 项生命周期夹具通过。未发布侧车；离线包字节 SHA-256 `e8dd25766092b87cf2c5867d3b8110c7881930581c7220019e74172b138f7cd3`。
- 26.3 固定缓存编译与隔离 wire fixture 通过；不启动游戏。未发布侧车；离线包字节 SHA-256 `aa0fc273aa9e8ab4e50b51778eb6330ed0c697b6d0b153a7e7d85c553848d7d9`。基线 R84 SRG 发布件实际 SHA-256 `f959859400a6cf54cde5dd0f954a8ffe660d82af89d827ea1cf40a10aba94913` 与 `systems-ffd171-r84-final.json` 相同，仅识别输入候选，不声称完成 R85 登记或实机配对。

## 主窗后续：先核对输入，拿到槽才侦察

只读复核 R80 或输出 R85 纸面表（现在即可执行）：

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke'
$old = "$v\receipts\r75-natural-bootstrap-followup"
python -B "$s\next_frame.py" replay --frame bootstrap-followup --archive $old `
  --registration "$old\registration.json" `
  --registration-sha256 b10858ca697e9bcab77a0569a229e02b068edbb362e2b370ad349d37561f503
# 预期退出 4，不是观测结果。
python -B "$s\next_frame.py" frame --frame r85-spread
```

1. 主窗独立核对输入，离线构建两端；`$forgeInputs` 是已复核的本地离线 JAR 镜像绝对路径，`--gradle-home` 只用来定位这里的文件，不调用 Gradle。只有主窗负责固定正式 Port 和新适配器。下面两条发布命令只在获准建立新框制品时用；去掉 `--publish` 或 `--jar-out ...` 只校验不发布。正式制品均不得覆盖。

   ```powershell
   $inputs = "$v\inputs\r85-natural-spread"
   $forgeScout = "$inputs\rb-r75-next-forge.jar"
   $referenceScout = "$inputs\rb-r75-next-reference.jar"
   python -B "$s\nextForge\build.py" --frame r85-spread --gradle-home $forgeInputs --publish
   python -B "$s\nextReference\build.py" --frame r85-spread --wire-fixture --jar-out $referenceScout
   ```

2. 用 [冻结合同第 2 节](NEXT_FRAME.md#2-不占槽的命令下一阶段先钉制品再给两边独立请求)的 `freeze` 和 `CreateNew` 写法，**每条命令加 `--frame r85-spread`**，设 `$archive = "$v\receipts\r85-natural-spread"`，这是唯一正式归档。`$port`、两个侧车须与独立记录的制品 SHA 相符；不要用未审生产件、R80 的原回执或合成夹具 SHA 充数。将新 `registration.json` SHA 独立登记为 `$regSha`。循[原生宿主参数](NEXT_FRAME_RUNTIME.md#主窗运行方法)传 `@forgeArgs`，改成新 `$forgeScout` 与选定的 `$port`；逐格 `check --frame r85-spread --lane <lane> --registration-sha256 $regSha`。`check` 不启动，真实类路径不齐则停止。两种前检入口如下，第二个 seed 同法换格号。

   ```powershell
   python -B "$s\next_host.py" check --frame r85-spread --lane s01-forge --registration-sha256 $regSha @forgeArgs
   python -B "$s\next_host.py" check --frame r85-spread --lane s01-reference --registration-sha256 $regSha
   ```

3. **只在操作者回收原唯一槽 `rb-active-instance`、且主窗确认安全与获准之后**：按 `s01-forge → s01-reference → s02-reference → s02-forge`，每次仅将已通过前检且获准的下一格换成 `run --execute`。两格 reference 不传 `@forgeArgs`。任一失败保全归档、停止整框，不重试、不擅自回收、不另开游戏。四格后 `next_frame.py replay --frame r85-spread` 用新归档与独立 pin。没有同 seed 双锚则到此为止，不启动真人窗。
4. 即使得到地形双锚，也须再做两端 observer/plan ABI 的独立适配与离线回归：现用两端 observer 仍硬编码 `1313166164`，旧 `handoff.py` 只认旧框。不得套用旧 plan、改 seed 字段绕过、复用 scout 存档或把失败当作零。后续在两侧各自的全新档按 [真人合同](SINGLE_SLOT.md#必须由真人操作两侧分别完成)执行：Survival/Normal、视距 10（现代模拟距离 10）、真人步行并核对冻结脚块、原地等待自然晴晨 `[0,1000)`、1,200 预热 + **完整 6,000** 观察 tick、水平 128 格；原生加入在同刻末确认同 UUID 同实体存活。任一侧的零值只在该侧完整观察窗中有已确认的原生蝙蝠正控时可作描述性零；不能用预热、命令、假人、巢、强载、探针夹具或别窗正控替代。标准 TCP 专服/EULA 不在本片，不代签。
