# 主世界野蜂：原版玩家到位与独立外环

本目录只做**离线输入、计划和接线**，不启动游戏、不预约槽、不派发输入、不采集地形或野蜂。所有实机操作由主窗在现有 `work\forge-validation\run\rb-active-instance` 串行完成。旧 scout、recorder、生产制品和回执格式不变。

## 先跑可独立成立的原框 Forge 窗口

| 原框回执 | 已复核结论 |
| --- | --- |
| Forge `open-world-forge-plains-loose-terrain-01.json` | 第 **80** 个候选 `[-256,64,256]`，**42/52** Plains，地形 SHA-256 `a4d49bb2703a0f5d584ae2467849dcdfc9aa4731c0a580adfd4e7e71dbcb7074`。只证明原生脚部及周围列满足盲选规则，不证明走得到。 |
| 26.3 `rb26-loose-terrain-plains-01/receipt.json` | 原结果 **UNAVAILABLE**；**81 个候选、4,212 列**完整耗尽，地形 SHA-256 `9d5f0e812fc97988016f4e78cfcb40da3915164c56ced05b53b2da120318c00a`。不制 plan，不记刷蜂零。 |

Forge 是**单端原框**窗口，不依赖现代找到锚点。该地形绑定的是 Port `fe8a512d06b834b6c95497a1dd5c6876508a8f24dbd5e356ddac67120edb9bbf`；共享 `build\libs` 的滚动 JAR 已不同，不能换 SHA 或改旧回执。找到原制品方可沿用；若要测新 Port，另留一次相同原框、同规则且绑定新制品的真实 terrain 回执，不承诺仍命中同一点。Forge 只用 2859、官方 FFD 1.7.1 Curse `9983436`、已选 Port 及 SRG 窗口探针。现代按既有固定 26.3 `source-rebuild-26.3` 审计。两端不能用 terrain/census 探针顶替窗口 observer。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$root = "$repo\src\openWorldLooseBeeSmoke"
$nav = "$root\windowNavigation"
$fReceipt = "$v\receipts\open-world-forge-plains-loose-terrain-01.json"
$rReceipt = "$v\receipts\rb26-loose-terrain-plains-01\receipt.json"
python -B "$nav\window_plan.py" waypoint --side forge --terrain-receipt $fReceipt
if ($LASTEXITCODE) { throw 'Forge base receipt rejected' }
python -B "$nav\window_plan.py" waypoint --side reference --terrain-receipt $rReceipt
if ($LASTEXITCODE) { throw 'Reference base receipt rejected' }
```

`waypoint` 从归档验证器重算选点而不是信 spot JSON；返回 `WAYPOINT_READY_NOT_STARTED` 或 `UNAVAILABLE`。只有前者可以继续。Forge 探针位于 `$v\port-build\build\open-world-loose-bee-probe\srg\rb-open-world-loose-bee-probe.jar`；按[单槽手册](../INTERACTIVE_SLOT.md#收槽与归档冷验)重编带 PID/witness 哈希的 SRG JAR 并记录新 SHA。以下 `$pinnedPort` 必须是已核对的原 R50 制品（手册有路径）；原件缺失或哈希不合时停在 `waypoint`。新 UUID/短存档名由主窗选择，不复用。

```powershell
$fProbe = "$v\port-build\build\open-world-loose-bee-probe\srg\rb-open-world-loose-bee-probe.jar"
$fProbeSha = (Get-FileHash -LiteralPath $fProbe -Algorithm SHA256).Hash.ToLowerInvariant()
$runId = [guid]::NewGuid().Guid
$world = 'rb12loose-' + $runId.Substring(0,8)
$mode = 'human-visible' # 只声明拟使用的输入方式；主窗冷验不接受 native-keys-visible
python -B "$nav\window_plan.py" prepare --side forge --terrain-receipt $fReceipt `
    --run-id $runId --world $world --port-jar $pinnedPort --probe-jar $fProbe --probe-sha256 $fProbeSha --input-mode $mode
if ($LASTEXITCODE) { throw 'Do not launch: window preflight rejected' }
```

`PLAN_READY_NOT_STARTED` 只代表原框归档、探针形状和指定 JAR SHA 对得上。它只输出 JSON bundle；不要把整个 bundle 当成装载计划。保留 bundle 原件，并用冻结 `reference/verify.py` 的 `encode` 原字节编码输出中的 `plan` 与 `forge_binding`，独占写入主窗自己的新归档工作文件，检查 `plan_sha256` 再复制到获授权的 slot。也可对**同一**原始勘察、UUID、存档名及探针 SHA 用旧 `plan` / `bind-forge` CLI 写原字节。不要用 PowerShell `ConvertTo-Json` 重排已哈希的计划。这个脚本不替宿主审核完整 classpath、实际投放内容或证明 fresh save。

适用于今后有合格**原框**现代回执的接口是相同 `prepare --side reference`（不用 `--port-jar`）。本次现代实际回执不会产出 plan。现代只读启动布局与已存在的离线编译入口仍是：

```powershell
$java = 'D:\java25'
$client = 'D:\curseforge\minecraft\Install\versions\26.3\26.3.jar'
python -B "$root\reference\check_offline.py" --java-home $java --client-jar $client --preflight-only
```

实机启动由主窗用 [Forge stock client/SRG 接线](../INTERACTIVE_SLOT.md) 或 [固定 26.3 ModDev 可见客户端](../reference/README.md#规划中的真人阶段本次未授权未执行)。Forge 复用 `stage-release.py` 的 `organize`/`stage`，不是 fixture CLI；现代复用布局给出的 `argvfile`、`spec`、`observer` 和独立验证的 JAR。真正启动前才按 `runtime_slot.py` 预约和布置。两端的 `win_private_desktop.py`（非输入桌面）、controller/census fixture、后台启动均不能代替可见原版客户端。

## Forge 与 26.3 共用到位流程

1. **进档。** 在可交互前台运行普通 `Singleplayer`，同种子 `1313166164`，双方各自 fresh Normal Overworld、结构开、奖励箱关、Survival / Normal、作弊关、无 LAN。正常创建计划中的唯一存档；从出生、到位、观测到退出都用该存档，不把 scout 存档带过来，不先试走再重开。Forge 视距 10，现代视距与模拟距离均 10，入档前固定。其余按共用协议，不从旧启动器继承非标准设置。确认同一实际 JVM 发出 `PLAN_FROZEN`（Forge 此行新增 PID，见单槽手册）；这不是已到达。
2. **照脚部 XYZ 走，不按目标生物选路。** 用正常视角和原版 F3 `Block`（负数取 floor，不用相机所看的方块、不把显示四舍五入的 `XYZ` 当精确坐标）。朝使 X/Z 差缩小的安全地表走；绕开障碍、水和落差；按实际地形选择可走路径，不要求两侧路径一致。临近锚点改步行，脚部 Y 必须匹配，不能靠挖、建、垫块、飞、骑、睡、传送、刷新块或改时间/天气到位。只看玩家位置/脚下和路线安全，不用蜂、巢、spawn/debug counts 或生物去引路。若定位或安全无把握，停止，不改锚点。
3. **两种输入方式。** `human-visible` 全程真人普通鼠键。`native-keys-visible` 只在到场前复用主窗已有走路 recorder，前提是能确认其版本/入口和同一前台 JVM，能记录实际键输出、失焦或异常立即放键停止；允许当前原版绑键的步行、hold-to-sprint、跳跃和正常相对鼠标转向，F3 可由操作人开/关；不注入 `KeyMapping`/游戏状态、不代发封包、不开第二客户端、不控制服务器。启动与新档仍按普通 UI，操作人监督安全。当前未找到一个可审核的走路 recorder CLI，**没有替代输入器或假命令**；若主窗不能核实原工具，改用 `human-visible`，若也不可用则不开窗。现有私有桌面与 fixture GUI 自动化不合格。见证并不识别是谁按键；宿主另记录真实输入模式，不能把键驱动签成全真人，也不默认与真人导航样本同组。
4. **到位后输入完全停用。** 先自然把角色带到稳定落脚位置并释放所有键；不得把 `WINDOW_START` 当作晚到的停止信号。观察器在首个同时满足真实连接、跟踪锚点、玩家着地、晴天和早晨 `[0,1000)` 的服务端 tick 可直接开窗；没有手工 arm 或额外延迟。若自动走路器不能安全保证最后几步减速/放键，应在锚点外停止，由真人作最后几步并记录接手；若先开窗后滑动或落到别处，按真实失败保留，不重启/补采。到位后保持前台、不打开暂停菜单、不在客户端轮询；宿主以日志被动观察。保留实际精确位置不动，单在同一脚部方块内挪动也会 abort。
5. **证据、预算与退出。** 宿主从实际受管 JVM 用单调时钟记进程启动、进入世界、到达后放键、`WINDOW_START`、`WINDOW_COMPLETE`、退出。冻结顺序上限为 **300 / 600 / 1500 / 600 / 120 秒**（启动→进世界→到位→开窗→完成→正常退出）。`WINDOW_START` 后为 **1,200 连续真实世界 tick 预热 + 6,000 连续观测 tick**，20 TPS 约六分钟，不超预算等天气、不加快 tick。保留到位脚部、来路/普通输入时段、若自动则 recorder 版本与输出或日志哈希、人工接手/放键和任何失焦/异常，并和实际 PID、制品 SHA、协议、source terrain 归档、plan/binding、原 witness、stdout/stderr 一起签收；不要记私人凭证。正常保存退出全客户端，确认同一 JVM exit 0 与证据一致后只回收自己的单槽，不复用存档。退出不明不清槽；强停、`DISABLED`、`WINDOW_ABORTED`、缺输入/缺到位或超时都没有分布数据。

静态核对依据是缓存 Forge 2859 mapped 字节码 (`Minecraft` LWJGL 键事件 → `KeyBinding.setKeyBindState` → `MovementInputFromOptions.updatePlayerMoveState`、`EntityPlayerSP` jump/sprint 与 `onUpdateWalkingPlayer` → `CPacketPlayer`)，及固定 patched 26.3 (`KeyboardHandler` → `KeyMapping.set` → `KeyboardInput.tick` → `LocalPlayer.sendPosition` / `ServerboundMovePlayerPacket`)。两端都有 feet `Block` 字段（Forge `GuiOverlayDebug`、现代 `DebugEntryPosition`），现代可在原版 F3 调试设置显示 position 条目，不能靠另一 observer 查位置。这只确认真实客户端输入路径，未证明操作器可在本机驱动窗口、路线安全、加载后的 mixin 栈吻合或已产生样本。行走本身按原版生成/跟踪沿途区块，可能改变到场前的居民、时间和生物 cap；必须记录，不冒称无影响或两个版本 exposure 完全相同。

Forge 原框真人场归档用[`check_forge_window.py`](../INTERACTIVE_SLOT.md#收槽与归档冷验)；`reference/verify.py verify --side forge` 仍只校验 recorder 数据，不校验可见客户端和退出。现代原框仍用 `--side reference` 且无 `--binding`。退出码 `0` 也可能是 `UNAVAILABLE`，不是一次零；完成且没有确认 RB 时，至少一只同窗原生蝙蝠通过栈和 tick 末同实体存在校验才可记零。每窗分母是单人、单锚、水平 128 格、6,000 逻辑 tick；不是尝试、pack、每块或整个生境的暴露。不要把 R25 受控测试、自然巢 census、盲地形或未运行阶段填进该分母。

## 追加盲框：同种子、外一圈、另立回执

[outer-ring.json](outer-ring.json) 是在原框结束后、任何外环地形读取前冻结的**请求表**，不是原框预注册的一部分，也不是观察。原字节 SHA-256 `0db0327e3b5af1fdf43c44e53d292e2df0953a5f26ac26855f4cc94cef24c6c8`。继续用同一 seed、同一默认世界和设置；只加 `[−320,320]` 每 64 格格网上 `max(|x|,|z|)=320` 的边缘，排除原方框内的全部中心。**40 个中心**按 `(x²+z²,z,x)`；第一处 `(0,−320)`、末处 `(320,320)`。每处同原顺序采 **52 列**，全跑完 **2,080 列**（另有 40 个中心脚部检查）；只在所有 52 列已采且 `dry_clear`、脚部 Plains、`≥39/52` 后停止，否则整圈都要采，即使开局就看不到 Plains。只调用原生只读地形，现代的生境用实际 zoom，保留各侧相同严格支撑/净空，不采巢或蜂。形状合约不证明足部实际状态或世界 provenance。

```powershell
python -B -m unittest discover -s "$nav" -v
python -B "$nav\outer_ring.py" frame  # 返回已固定原字节
python -B "$nav\outer_ring.py" grid   # 返回两个版本相同的请求；不是地形
# 等各自新的原生 scout 产出后，只检查原始 terrain 和选择：
python -B "$nav\outer_ring.py" check-terrain --side forge --terrain $forgeRingTerrain
python -B "$nav\outer_ring.py" check-terrain --side reference --terrain $referenceRingTerrain
```

**不把追加写回原回执。** 原框现代 81 处耗尽仍保留，Forge 原框仍可先单开。外环不是从原框扫描进度继续，也不是给现代单挑一个地点来配 Forge 老点。将两端都按这一外环独立勘察，分别留新回执，如 `$v\receipts\open-world-forge-plains-loose-terrain-ring320-01.json` 与 `$v\receipts\rb26-loose-terrain-plains-ring320-01\receipt.json`。若有两端外环锚点，可另做条件于各自命中/安全到场的窗口对照，不能把新旧混为同一抽样框；若只一端命中也只报告其自身结果。中心不重叠不等于列、生成种子或玩家暴露独立；重叠列与同 seed 都不能当独立重复，也不要求跨版本逐坐标一致。不再临时扩大环、换 seed、换点或降低阈值。

**下一次合批需要的 adapter（本目录未实现和未运行）：**

- 两套已冻结 `BlindTerrain` 硬编码旧 81 点。应另立 scout 入口，复用各自的 `NativeSurface` / `NativeTerrain` 地形读取与原生引导，嵌入或校验本 frame 原字节；在独立 fresh 勘察世界依序读列。新 terrain 使用 `rb-open-world-loose-bee-ring-terrain/v1`，字段是在原 terrain 字段上加 `frame_sha256`（`protocol_sha256` 仍是设置/时间预算的父协议 pin）；宿主和 JVM 的 BEGIN/COMPLETE、原字节哈希、实际来源/退出/世界边界均另外绑定 frame 与新 schema。复用旧 launcher 的缓存与单槽生命周期，不用旧 `run.py verify` 直接签新 schema；外环 `check-terrain` 只查 shape、pin 和选点，不做 runtime 审计。
- Forge recorder 的 v1 实际接受 ±320 坐标，现有窗口 JAR/见证 validator 可原样复用。需加**独立** ring binding/host 验证器，绑定 frame、已实测 ring receipt、原 terrain、保留旧形状的 plan 与 Port pin，再用冻结 `contract.py verify` 验证窗口本体。原 `bind-forge` 只认原框，禁止转换成貌似 v1 的地形。
- 26.3 observer 和 `validate_plan26` 都检查原框 ±256/协议 pin。需要新**仅探针**版本：plan/witness schema 和身份绑定新增 `frame_sha256`，显式查 `max(|x|,|z|)=320` 且 X/Z 均为 64 的倍数；宿主先绑定已签新 terrain 再核对 witness 对应相同的 plan/terrain/frame。可复用原生栈、玩家控制与 tick 分母，不放宽旧 JAR 边界或伪装原框命中。配对时再核对两侧共用 frame、不同 run ID 和两份各自正常签收的窗。

本目录无 Java/Gradle 变动。离线测试全用内存夹具，不写 TEMP、slot、探针 JAR 或回执，不验证实机行为。
