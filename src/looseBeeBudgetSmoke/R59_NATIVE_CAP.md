# R59：Forge 原生 `CREATURE` cap 单槽听证

**已离线编译、SRG 改名和验契约；尚无 R59 实机回执。** 只增 R25 launcher 的 `--native-cap` 模式，不替换旧 `--production`、`production_contract.py` 或已签回执。一次已有 `run` 槽、一次 Java 8/FML、同一无 tick 的 fixture 世界，顺序跑两次 cap 比较。只用 Forge 14.23.5.2859、原版专服依赖和官方 FFD 1.7.1 `9983436`。

## 真实入口与判据

复用 R25 dedicated FML 初始化、生产/FFD 变换后的 `BudgetAgent` 比较挂点，以及现有槽、JAR 校验、退出和世界写审计。新模式真实调用 `WorldEntitySpawner.findChunksForSpawning(world, false, true, true)`（SRG `func_77192_a`）；第三个布尔值必须是 `true` 才能进入 `CREATURE.getAnimal()` 的定时分支。R25 原模式为 `false, true, false`，不是这道原生门槛的实机证据。

一名未登录非旁观者在 chunk `(4,8)`，须实测 `scan_count=289`。三个控制物种从实际 Forge 实体注册取，调用 `World.spawnEntity` 放入已加载、未 watched 的 `(8,9)`；不注册旧 pack 夹具事件、不标记任何 sent chunk，两个类别的 `eligible` 都必须为 0。Agent 记录实际比较的两个操作数和是否真正到达比较后的生产 `eligibleChunks` 调用；`iterator_reached` 不是按 `count <= limit` 推算。之后迭代为空，所以不运行群大小、采样或出生路径。

| 场景 | 实际常驻者 | `CREATURE` 比较与后继 | RB 比较与后继 | 不过滤计数 `(CREATURE,RB)` |
|---|---|---|---|---|
| `mixed-nine-native-two-rb` | 8 牛、1 `farmers_future_delight:bee`、2 `resourcefulbees:coal_bee` | `9 <= 10`，到达 | `2 <= 19`，到达 | `(11,2)` |
| `eleven-native-no-rb` | 10 牛、1 `farmers_future_delight:bee` | `11 > 10`，未到达 | `0 <= 19`，到达 | `(11,0)` |

RB 比较操作数 19 是已有生产的 `<20` 转成 Forge `<=19`，不是把上限改成 19。两场按注册 ID 记录真实实体 ID，并检查调用前后同一常驻名单。旧双计负反例是第一场得到 `11 > 10`，即便全部观察彼此一致也必须 FAIL；第二场防止误将原生 cap 绕过。只验全局门槛和隔离，不验本地 cap、成功出生、开放世界密度、种子随机轨迹或现代频率。

## 主窗合批、单槽命令

沿用原来的 pinned FFD 构建选项。给共享构建加这个 init/task（不改主构建；生产 R59 单独按主窗流程冻包）：

```powershell
-I "$repo\src\looseBeeBudgetSmoke\build.init.gradle" looseBeeBudgetSrgProbeJar
```

启动前，`$r59Port` 指向主窗冻结的 **R59 SRG 发布包**，`$r59Sha` 填该发布包已核对的 SHA-256；不要从待验证的任意 JAR 临时重算来冒充 pin。`--native-cap` 自带 production 变换观测开关，**不加 `--production`**。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$src = "$repo\src\looseBeeBudgetSmoke"
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$probe = "$v\port-build\build\loose-bee-budget-probe\srg\rb-loose-bee-budget-probe.jar"
py -3 -B "$src\run-release.py" --native-cap --expected-port-sha256 $r59Sha `
    --java 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --port-jar $r59Port --probe-jar $probe --ffd-jar $ffd --scratch "$v\run" `
    --receipt-name loose-bee-native-cap-ffd171-r59.json
if ($LASTEXITCODE -ne 0) { throw 'R59 native cap witness did not pass' }
```

现有 launcher 绑定输入/运行后 JAR SHA、确认 JVM 退出、审计 fixture 写入并发布回执后才回收；世界不保存区块或 `level.dat`。回执和 Forge log 另存于现有 `receipts`，新模式另记完整 log SHA。失败按原槽策略留下可确认的回执/日志或保留未确认进程的诊断，勿覆写旧回执。

## 冷核验

R59 回执到手后，不起 JVM 即可重验（沿用上面的 `$src`, `$v`, `$r59Sha`）：

```powershell
@'
import hashlib, json, sys
from pathlib import Path
sys.path.insert(0, sys.argv[1])
from contract import equal
from native_cap_contract import NATIVE_CAP_SCOPE, validate_native_cap_witness
p = Path(sys.argv[2])
r = json.loads(p.read_bytes())
equal([r['scope'], r['status'], r['jvm_exit'], r['child_exit_confirmed']],
      [NATIVE_CAP_SCOPE, 'PASS', 0, True], 'Runner result')
equal(r['inputs_sha256']['release'], sys.argv[3].lower(), 'Frozen R59')
log = p.with_suffix('.forge.log')
equal(r['log'], log.name, 'Forge log name')
equal(r['log_sha256'], hashlib.sha256(log.read_bytes()).hexdigest(), 'Forge log bytes')
validate_native_cap_witness(r['witness'], r['run_id'])
print('R59 persisted cap witness: both controls validated')
'@ | py -3 -B - $src "$v\receipts\loose-bee-native-cap-ffd171-r59.json" $r59Sha
```

- **R25 不迁移：** 原 `production_contract.validate_production_witness(witness, run_id)` 已冷复验 18/18，原回执和 Forge 日志 SHA-256 均未变。它有意保留旧双计数，不能用新 native 模式解释；也不必为了这道门槛重跑旧 pack。
- **离线证据：** [Java 8 编译](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r59-native-cap-probe/probe-offline-java.json)、[隔离 SRG 改名与 `func_77192_a(...,false,true,true)` 反汇编](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r59-native-cap-probe/probe-offline-srg.json)、[51 项 Python 契约和 R25 冷复验](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r59-native-cap-probe/offline-contract-proof.json)。私有改名产物仅用于离线检查；实机用共享任务生成的指定 probe JAR。这些不代替 R59 真实运行。

## 主窗 stock SRG 实测

以归档 R59 SHA-256 `965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2` 及公共构建导出的 SRG 侧车 `40e2086e7ee4bd0fc06e68868aee81dda5d89ac7f6715e76a70b5c47bc4e00b8` 实跑，51 项合约和归档冷验通过。

| 实体组合 | `CREATURE` 自然计数／门槛／进入循环 | RB 自然计数／运行门槛／进入循环 |
| --- | --- | --- |
| 8 牛＋1 原生 FFD 蜂＋2 煤蜂 | `9 / 10`，进入 | `2 / 19`，进入 |
| 10 牛＋1 原生 FFD 蜂 | `11 / 10`，不进入 | `0 / 19`，进入 |

RB 类别配置仍为 20；运行门槛按既有公式缩放。本夹具屏蔽合格生产区块，所以两案只证明循环入口的开关，未产生真实出生样本。JVM 退出 0，槽已回收；[回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/loose-bee-native-cap-ffd171-r59.json) SHA `6204a8e984c8a596b8a6a673d3ed0e5d1c2e271aa7b8ca97432cbb091ef1c4cf`，[原 Forge log](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/loose-bee-native-cap-ffd171-r59.forge.log) SHA `ddf1f78744128e03bbc343d9d816a5c0c9a69432aef0be9696773b74091b5b13`。
