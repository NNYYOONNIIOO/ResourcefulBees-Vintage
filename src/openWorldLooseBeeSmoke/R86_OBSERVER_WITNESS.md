# R86：配对计划的 Python witness 校验

## 主窗接口

Forge 使用 `contract.py`，26.3 使用 `reference/verify.py`。两侧签名相同，均为纯 Python API，不新增 CLI 模式：

```python
check_paired_plan(plan_raw, expected_seed, expected_pair_sha256)
verify_paired(plan_raw, witness_raw, expected_seed, expected_pair_sha256)
```

传入**归档的原始 UTF-8 JSON 字节**，不要重编 plan 或 witness。`check_paired_plan` 返回已校验的 plan 字典（`world_seed` 仍为字符串）；`verify_paired` 自行执行同样的 plan 校验，再返回与各自 v1 低层 verifier 相同形状的分类字典。输入非法时抛出异常，不返回 `UNAVAILABLE` 代替拒绝。

| 侧 | v2 plan schema | 保留的 v1 plan 专有字段 | 原始 witness schema（不变） |
| --- | --- | --- | --- |
| Forge | `rb-forge-open-world-loose-bee-plan/v2` | `port_sha256` | `rb-forge-open-world-loose-bee-witness/v1` |
| 26.3 | `rb26-open-world-loose-bee-plan/v2` | `protocol_sha256`、`scout_sha256` | `rb26-open-world-loose-bee-witness/v1` |

两侧均保留 `schema`、`run_id`、`world`、`anchor`、`survey`、`probe_sha256`，且只新增两个字段：

- `world_seed` 与 `expected_seed` 均为规范的十进制字符串：ASCII `0` 或非零整数（可有负号；无 `+`、前导零、`-0` 或空白），有符号 64 位范围 `-9223372036854775808` 至 `9223372036854775807`，两者必须完全相等。原始 witness 的 `runtime.seed` 仍是 **JSON 整数**，须与该种子数值精确相等；不接受布尔、浮点或字符串。
- `terrain_pair_sha256` 与 `expected_pair_sha256` 均为 64 位小写十六进制 SHA-256 字符串，且必须完全相等。`survey` 仍只有 `cells` 和 `focal_cells`；v2 要求 `cells == 52`、`39 <= focal_cells <= 52`，均为整数。

v2 的锚点可在旧盲格之外，X/Z 仍为 `[-29999872, 29999872]`。Forge 锚点 Y 为 `[0, 255]`；26.3 脚部锚点 Y 仍为 `[-64, 318]`（加入实体的 Y 上界仍为 319）。26.3 仍匹配既有 `protocol_sha256` pin，witness 中的 `scout_sha256` 仍须等于 plan 字段。两侧 witness 都必须绑定**实际收到的 plan 字节**的 SHA-256、同一 run ID 和存档；冻结给 v1 plan 的 witness 不能拿来验 v2 plan。

## 兼容性与边界

- `check_plan` / `verify`、`validate_plan26` / `verify26`、旧绑定与 `verify_lane`、旧 CLI 均走原有 v1 路径；不会降级或自动接收 v2。旧单锚种子、Forge 旧覆盖率规则与 26.3 旧盲格规则不变。
- 窗口仍要求完整、连续的 1,200 预热 tick + 6,000 观察 tick，以及原有运行时指纹、玩家、观测半径、原生栈和加入后状态检查。已确认原生 RB 或蝙蝠才给出 `OBSERVED.data`；无确认 RB 而有确认蝙蝠才是该窗口的 RB 零；无正控则为 `UNAVAILABLE`（无 `data`）。
- **这是字节与窗口证据的低层检查，不认证真人或配对地形。** 主窗负责独立提供已验证的预期 seed/pair、两侧配对与归档绑定（含 plan 原字节）、26.3 实际 scout pin、真人可见启动及进程资格。不能从待验 plan 回填 expected 参数充当独立校验，不能仅凭低层 `OBSERVED` 签发回执或计入共享观测。

## 离线测试结果

在仓库根目录用 Python 3.15.0 运行，三条命令均为退出码 **0**（无跳过）：

| 命令 | 测试结果 |
| --- | --- |
| `python -B -m unittest discover -s src/openWorldLooseBeeSmoke -p test_contract.py -v` | Forge v1：21/21 通过（改动前基线 21/21） |
| `python -B -m unittest discover -s src/openWorldLooseBeeSmoke/reference -p test_reference.py -v` | 26.3 v1：19/19 通过（改动前基线 19/19） |
| `python -B -m unittest discover -s src/openWorldLooseBeeSmoke/reference -p test_r86_observer_witness.py -v` | R86：14/14 通过，含双侧子用例 |

R86 夹具覆盖两端 signed-long 极值、错误及非规范 seed/pair、类型与越界、盲格外锚点、v1 witness 形状与原字节绑定、v1 API/CLI 拒绝 v2、正控/零和窗口不完整等拒绝路径。全部是内存测试；日志只落在 workspace 的 `work/forge-validation/tmp/r86-observer-witness`。没有启动游戏、运行 Gradle 或生成任何真人观测、地形证据或回执。
