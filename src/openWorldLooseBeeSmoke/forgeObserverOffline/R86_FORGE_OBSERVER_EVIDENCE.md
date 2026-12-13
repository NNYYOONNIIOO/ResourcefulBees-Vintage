# R86：Forge 真人野蜂 observer ABI（仅离线）

**状态：`OFFLINE_SRG_VERIFIED_NOT_OBSERVED`。** 从 `2b761a43` 接手，仅更新 Forge Java 侧车；未启动 Minecraft 客户端/专服、未运行 Gradle、未占用或检查旧槽。下述夹具与字节码检查不是真人到达证据、宿主回执或地形配对验收。

## 给主窗的 ABI

- `rb-forge-open-world-loose-bee-plan/v2` 仅在 v1 的 `schema`、`run_id`、`world`、`anchor`、`survey`、`port_sha256`、`probe_sha256` 上加 `world_seed`、`terrain_pair_sha256`。`world_seed` 是 JSON **字符串**，值是 `Long.toString` 原样往返的有符号 64 位十进制；例如 `"-2960452266623484036"`、`"6312290769307609575"`。`terrain_pair_sha256` 是 64 位小写十六进制字符串。`survey` 只有 `cells` 和 `focal_cells` 两个 JSON 整数；v2 为 `52` 和 `39..52`。合法 v1 仍固定 `1313166164`，使用旧的调查范围、至少 75% Plains、原开窗及设置失败流程。
- v2 在目标存档目录名和真实 `WorldServer.getSeed()` 都相符前不开始窗口；开窗时及每个采样阶段仍要求世界 seed、正常 Overworld 设置、单个真实本地生存玩家及原有区块/位置约束。旧种子或不同目录名不会出 v2 witness。**同名且同种子的非新存档并不能单靠 observer 识别**，主窗仍须核对 fresh save、宿主来源和完整退出。未改变 1,200 tick 预热、6,000 tick 观察、128 格半径、原生 spawn 栈或原版蝙蝠正控。
- 仍用 `rb.openWorldLooseBee.plan` / `rb.openWorldLooseBee.witness`，无新增开窗命令。日志绑定 `PLAN_FROZEN` 的 run ID、计划哈希、PID 和 `WINDOW_COMPLETE` 的原始 witness 哈希不变；仍输出 `rb-forge-open-world-loose-bee-witness/v1`，其中 `runtime.seed` 是 JSON **数字**（Java `long`）。`plan_sha256` 是原始 v2 文件**全部字节**的哈希，包含两项新字段。observer 只验 pair 哈希的字段/形状，不解析地形回执，也不在 witness 自报已配对；主窗须离线核验所用配对证据并冻结其哈希。若旧 witness 未绑定该 v2 的原始哈希，不能复用。

## 实际验证和产物

Java `1.8.0_202-b08`，缓存 Forge `14.23.5.2859` MCP `snapshot_20171003-1.12` 和对应 SRG；官方 FFD `1.7.1 / 9983436` 已实测 SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`，javac 读该文件对应的已缓存 MCP 映射副本。RB 编译/离线字节码检查输入使用已封存的 R85 SRG 成品 `5f7de7671626edcda6f020fc0eca574223acb26e1f3fb11acfe541ef3be5e41a`；配套计划仍须钉住所用发布 JAR 的实物哈希，不由本证据文档代填。

- **编译与 Java 用例通过（MCP、SRG 各一遍）。** 正负种子、`Long.MIN_VALUE`、`Long.MAX_VALUE`、`0`；拒绝 JSON number/其他类型、空格、`+`、`-0`、前导零、双向溢出、无效 pair、重复/额外字段、不合格调查。v1 继续使用旧 seed；对 v2 检查旧 seed、相邻的错误 `long`、同 seed 错存档。这部分运行的是 production 门控，不模拟真人。缺任一绑定及缺两项的用例进入 production `Window` 构造器，拒绝并检查磁盘无 witness。
- **真实 SRG 重映射通过。** 用缓存 SpecialSource `1.8.3 --live` 和现有 `output.tsrg`，未重建缓存。Java 8 `javap` 校验 `WorldServer.func_72905_C:()J`、错世界分支在窗口采集和写证前直接返回、开窗/采样两处设置检查、原始输入同一字节数组进入 SHA-256 和解析、`runtime.seed` 经 `Long.valueOf` 写 `Number`、witness 不输出 pair。沿用原静态测试验证官方 FFD 与 R85 对 native tick/spawn 调用链和 loaded-only API 的影响；另以现有 `probe_shape` 只读检查此 SRG 归档通过（Java 8、原 PID / witness 日志标记、无 bootstrap/agent）。

| 本地证据 | SHA-256 |
| --- | --- |
| [R86 Forge observer SRG JAR](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r86-observer-forge/verify-1ykx4y91/rb-open-world-loose-bee-probe.jar)（20,257 bytes；仅侧车类，未投放） | `bacf810cfa910f35fca6dcea4fab273a64ffc92790396a28d7dfc4ab30b2b6ee` |
| [离线命令及验证输出](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r86-observer-forge/r86-offline-02.log)（退出 0） | `e6c3729aa0d64009af43ab0db8d4390a1c22c74bd1182315f150ae8efbe784c3` |
| [现有归档检查输出](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r86-observer-forge/r86-archive-shape.log)（退出 0） | `501e199d07f62be57c2186ed4458d88656aedd9f416e20ac192c4939dea7c7bb` |

复跑（从共享仓执行；每次只在专属验证根下新建子目录，不写旧槽、不落系统临时目录）：

```powershell
$s = 'D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r86-observer-forge'
$env:TEMP = $env:TMP = $env:TMPDIR = $s
python -B 'src/openWorldLooseBeeSmoke/forgeObserverOffline/check_r86_observer.py'
```
