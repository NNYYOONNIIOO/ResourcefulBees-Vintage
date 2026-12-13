# R75 下一框：自然刷蜂的盲选预登记和冷门禁

运行入口、冻结制品及首格失败原件另见 [双端宿主与验收](NEXT_FRAME_RUNTIME.md)。本页仍是预登记合同。

**当前为纸面冻结，未侦察、未观察，不占单槽。** 本页只交付预登记、请求 ABI 和冷重放。不提供启动命令，不写存档或回执，不把代码夹具当作证据。旧 [单槽清单](SINGLE_SLOT.md) 及其原框回执不动：24 格历史多 seed 批次也是完整 `FRAME_COMPLETE_NO_PAIR`。三批材料（81 点、ring320、历史多 seed）不进入新框分母。原框固定 26.3 的 `receipt.json` SHA-256 `3ec30217698eed2c62961a09e7c58399df73091b3219ab30c08db09466759fde`，81/81、4,212 列耗尽，无锚点；这不是零只蜂。R50 只解释原 Forge 地形档，不用它的包、锚点或存档作本框输入。

## 1. 已冻结的设计

`next_frame.py frame` 是原字节：ASCII JSON，递归按键排序、缩进两格、末尾一个 LF。SHA-256 **`24d87f3ffa64453b2412c0a4b34222d0af8622e8e876419868f6bf72de6d806e`**；脚本每次自行重算并比较。设计不读取地形、出生点、历史地点、实体、巢、生成名单或结果账本。第三方在没看过两端地形的机器上可以重算同一张表：

- 命名空间 `rb-r75-natural-next-frame/v1`。用 `SHA256(ASCII(命名空间 + "/world-seed/" + i))` 的前 8 字节按 big-endian signed `long` 解码。`i=1` 是 `-1151017447876414305`，`i=2` 是 `-491713486115090787`。从头到尾用**十进制字符串**传 seed，不用 JS `Number` 或浮点。不同于旧 seed，低 48 位也不与已登记旧 seed 重合。
- 用原点格距 64 的 X/Z 格，`384 ≤ max(|x|, |z|) ≤ 768`（不是离实际出生点距离）。候选按 `(SHA256(ASCII(命名空间 + "/center/" + i + "/" + x + "/" + z)), z, x)` 排序。按 `(x≥0,z≥0)` 的四象限各取前六，再按同一顺序合并。原框 `[-256,256]` 内的 R50 点不可能出现。双方得到同一候选顺序，却各读各世界；不以一端结果重新生成、平移或剪裁另一端的列表。
- 每个中心读原生干燥净空脚块及 52 列：`dx,dz ∈ {-112,-80,-48,-16,16,48,80,112}` 且 `dx²+dz² ≤ 128²`，先 `dz` 再 `dx`。即使中心不合格也必须读全 52 列。中心须 `dry_clear`（实心支撑、脚和头干燥且净空）且生境是 exact `minecraft:plains`，同义、变种不并入；52 列中至少 39 列也是 exact Plains。各侧首个合格即停，不读到第二个；只有 24 个全读无合格才是 `UNAVAILABLE`。生成器无法读出可信列不是一个非 Plains 的实测值。高度与候选号可不同，XYZ 恰好相同也不是要求或捷径。
- 串行序固定 `s01-forge → s01-reference → s02-reference → s02-forge`，每格一个独立 fresh Normal Overworld（结构开、奖励箱关），至多一次。一槽、最多 4 次侦察；每次从拉起到正常退出 ≤300 秒，合计活跃时长 ≤1,200 秒；不含等槽间隙。每格 ≤24 中心、1,248 列，整框 ≤96 中心、4,992 列（另计中心）。Forge 唯一被请求区块上限分别为 **1,009 / 1,033**，按候选与其列所在区块去重；现代采样期间仍为零 holder。四格全通过才按最小 seed index 提名**至多一对**，双端之后最多各一个真人窗；不因首对命中跳过剩余格，也不补抽。
- Forge 固定 `14.23.5.2859`，FFD **官方 `1.7.1 / 9983436`** SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。现代仍是本地 `source-rebuild-26.3`，原版 26.3、NeoForge `26.3.0.46-beta`、RB `2.0.1-alpha.1`、Olympus `1.9.5`，四个制品 SHA 固定于 `frame`；不联网换输入。当前 Forge 正式 SRG Port 与两侧新 scout 制品在侦察前另钉；不使用 R50 Port、共享目录同名滚动包或 MCP 开发件。

## 2. 不占槽的命令；下一阶段先钉制品，再给两边独立请求

下面两条现在即可执行，仅读源码并在内存运行规则：

```powershell
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke'
python -B "$s\next_frame.py" frame
python -B -m unittest discover -s $s -p test_next_frame.py -v
```

下一阶段由主窗在**任何侦察前**记录本提交、frame SHA、固定新档/槽/超时约束及下面 registration SHA。没有槽、没有对应 adapter 或没有独立预期制品 SHA 时，停在纸面。`freeze` 仅核实实际文件 SHA，**不是**本地运行 classpath/adapter ABI 预检；主窗须核对发布件身份和真实类路径。下面 `$port`、`$forgeScout`、`$referenceScout` 是此框真实制品的绝对路径；对应 `$*Sha` 来自独立构建记录，不从本次输入临时自报。`$archive` 是主窗指定的全新纸面回执目录（不在 `run/`），不是旧档根，也不是游戏实例。

```powershell
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"

# 工具只写 stdout。主窗现有回执根下分配好 $archive 后，独占保存原 registration；勿在 PS 5 以 > 转码。
$lines = & python -B "$s\next_frame.py" freeze --ffd-jar $ffd `
  --forge-port-jar $port --forge-port-sha256 $portSha `
  --forge-probe-jar $forgeScout --forge-probe-sha256 $forgeScoutSha `
  --reference-probe-jar $referenceScout --reference-probe-sha256 $referenceScoutSha
if ($LASTEXITCODE -ne 0) { throw 'Registration rejected; do not scout' }
$registration = "$archive\registration.json"
$raw = [Text.Encoding]::ASCII.GetBytes(($lines -join "`n") + "`n")
$stream = [IO.File]::Open($registration, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write)
try { $stream.Write($raw, 0, $raw.Length) } finally { $stream.Dispose() }
$registrationSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $registration).Hash.ToLowerInvariant()
# 将该 SHA 登在独立的主窗记录，不在冷重放时用手上文件重新当预期值。
$pin = @('--registration', $registration, '--registration-sha256', $registrationSha)

# 对任何一格只交这一份 canonical 请求，不给 adapter 对端结果。这里只打印，不执行请求。
python -B "$s\next_frame.py" request @pin --lane s01-forge
python -B "$s\next_frame.py" request @pin --lane s01-reference
# 同法取 s02-reference、s02-forge；侦察仍需按顺序、在受管单槽获得另行许可。

# 归档后冷重放。已登记但四格都没跑时，也可用空的 $archive 冷检查，退出 3。
python -B "$s\next_frame.py" replay @pin --archive $archive
$gateExit = $LASTEXITCODE
```

旧 81 点、ring320 和多 seed scout 都嵌入了自己的框/坐标、不是可直接消费此请求的制品。**下一阶段的前置工作**是让两侧 native adapter 在真实进程中消费并绑定 `request` 的原字节；可以复用既有 native reader、启动前 classpath 核验与单槽宿主，不得改历史回执的字段、用旧日志拼装新证据，或把表格导入为已完成运行。没有适配器时不要假造 `$*ScoutSha` 以通过 `freeze`。

## 3. 给适配器的归档合同

每格固定目录 `$archive/<lane>/`，不扫描可替换文件夹。`request_sha256 = SHA256(request CLI 的原始 canonical JSON)`。以下 schemas 统一以 `rb-r75-natural-next-frame/<kind>/v1` 命名（`kind` 分别是 `receipt`、`terrain`、`source`）。禁止重复 JSON 键、大小写不精确的 hashes、seed 数字替代文本、非文件/重解析点、超大小或同名覆写。主窗保留原字节、实际命令和平台启动/退出审计；回放核对其中的承诺，不会推断宿主事实。

| 原件 | 严格字段与相互绑定 |
| --- | --- |
| `receipt.json` | `schema,request_sha256,run_id,save,status,error,pid,jvm_exit,normal_exit,start_ms,stop_ms,fresh_save,files_sha256`。`run_id` 是各格独有的 canonical UUID；`save` 精确等于请求的 `scout_save`。`start_ms,stop_ms` 都是同一套主窗单调时基上整数毫秒；含终止确认，不以两个机器的墙钟拼接。完成必须为 `COMPLETE`、`error:null`、`fresh_save:true`、正常退出且退出码 0、真实 child PID，并以 `files_sha256` 绑定下三件全部原字节。失败为 `FAILED` 加非空原因；退出未确定应留 `jvm_exit:null`，不要臆造 PID。可保留已有部分件，不贡献样本。 |
| `terrain.json` | `schema,request_sha256,run_id,candidates`；`candidates` 是连续前缀。每行 `feet:[x,y,z],biome,standing,cells`，`standing` 是 `dry_clear` 或 `unsafe`；每 cell 仅 `pos:[x,y,z],biome`。`pos` 的 Y 为原生被查表面列，所有坐标严格整数且在侧内高度限。禁止附加实体/巢/筛选结果字段；门禁自己从原始前缀重算首选点或真实耗尽。 |
| `source.json` | `schema,request_sha256,run_id,world,save,seed,phase,inputs_sha256,before,after,terrain_sha256`。`world`、`save`、实际 seed（十进制文本）、phase、实载 SHA 须与请求逐项一致。Forge `before/after` 形如 `game_time,day_time,players,loaded_chunks,populated_chunks`，均整数 0，仅 `after.loaded_chunks` 为所读前缀区块去重数。只读原生 pre-population 列，不可先去现场生成再回填。现代 `before/after` 都为 `game_time:0,server_tick:0,chunk_holders:0,initialized:false`，读原生 `getBaseColumn` 与 zoomed biome，不在装饰或登录后倒推。现代运行类目录/资源与固定 RB JAR 的关系须由平台宿主独立复核。 |
| `jvm.log` | 同一真实进程的完整合并 stdout/stderr 原字节，恰两标记且按顺序：`RB_R75_NEXT_SCOUT BEGIN <lane> <run_id> <pid> <request_sha256>`；`RB_R75_NEXT_SCOUT COMPLETE <lane> <run_id> <pid> <terrain_sha256> <source_sha256>`（允许日志前缀）。不得用 `latest.log`、截断段落或 Python 假标记替代。杀进程得到的退出不写 `normal_exit:true`。 |

冷门禁只验证可重算的规则与原件关系，不是宿主签名，不能凭自报字段证明原生读取、只启动一次或真人在场；仍需受管宿主当场复查 fresh、真实 loaded code sources、采集边界、PID、退出和只一次，不满足即停。已有失败或不明退出之后不可因冷验返回而抢槽、续下一格或重试。

## 4. 退出语义和真人窗口还欠什么

| 退出码 | 含义 |
| --- | --- |
| `0` | `frame`/`freeze`/`request` 为纯纸面成功。对 `replay`，仅 `TERRAIN_PAIR_ELIGIBLE_NOT_OBSERVED` 可提名：四格均完整验收且有同 seed 双合格，按固定优先级取一对，留各自原锚和原件 SHA，**不生成 plan**。 |
| `2` | 参数/注册/固定 SHA 错，或归档为 `FAILED`、`REJECTED`、重放顺序不符、进程时段重叠、重复 UUID、超时、缺实物/原生边界不符等。目录已存在但缺回执不是 `NOT_RUN`；缺失前格却出现后格不是正常待测。无晋级、无默认零；保留原失败，不追加替代地点。 |
| `3` | `FRAME_INCOMPLETE_NOT_OBSERVED`，只缺还没运行的尾格；即使前两格同 seed 已有锚也不提前晋级。等槽、保留纸面即可。 |
| `4` | `FRAME_EXHAUSTED_NO_PAIR_NOT_OBSERVED`，四格完整但无同 seed 合格配对；单侧可有合格点。不是零到达，不能跨 seed 拼接或从旧 R50 补点。 |

`replay` 始终返回 `window_state=NOT_OBSERVED_NO_LAUNCH_PLAN`（坏注册在解析前失败时无结果 JSON）。现有 R75 和 26.3 真人 observer **都硬编码 `1313166164`**，且旧 `handoff.py` 只认旧框的协议，不能挪用。只有冷回放列出配对、主窗独立检视真实两侧原件、并另行适配/验证两侧观察 ABI 后，才能冻结各自不同的真人新存档和测量计划。将来仍按 [现有真人协议](SINGLE_SLOT.md#必须由真人操作两侧分别完成) 的 Survival、Normal、真人步行、驻点、晴晨、1,200 预热 + 6,000 观察 tick、水平 128 格与原生加入核验；两端不复用 scout 档。无法到达、未 arm、退出/样本不全都不能计零。观察期零只蜂须有完整真人窗和同窗原生蝙蝠正控；`CheckSpawn`、刷怪蛋、假人、强载区块或合成记录都不是自然出生证据。
