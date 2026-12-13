# R67：自定义数据包在 Forge 原生世界的合批验收

同一 `run/rb-active-instance` 串行两个 Java 8u202 JVM。两端只用 stock Forge 2859、官方 FFD 1.7.1（`9983436`）、固定 SRG 成品和 SRG 侧车。无窗口、不启动标准专服、不监听 TCP、不写 EULA；以前一 JVM 真正写入的原生 Anvil 存档给第二 JVM 冷开，不用模拟 NBT 文件代替存档。

| 核对点 | 已观察 |
| --- | --- |
| 目录/ZIP 与标签 | 在 `r67-hive-output` 目录包（损耗 2）之上，用 `z_r67-hive-output.zip` 同 ID 替换（损耗 7）。实体标签必需边及可选回边、通过另一个标签去掉煤蜂，在发布的产物行只余 `farmers_future_delight:bee`。发电机普通蜜通过同包私有流体标签加入；彩虹、猫薄荷走嵌套集合。 |
| 取消和回滚 | 合格 `/reload` 发布；加入 `minecraft:custom_data:false` 后再执行真实命令。Forge 2859 在取消时返回值仍为 1，因此侧车实际观察 `CommandEvent.isCanceled()`，加查蜂巢、发电两快照的对象恒等。原始异常栈定位到 `r67_hive_invalid.json`；夹具撤坏文件后才存档。 |
| 第一个生产刻 | 预置花蜜、调用原生入巢路径的三只蜂（1 FFD 蜂、2 煤蜂）按原 UUID 活体释放并清掉花蜜。只改夹具的占用计时，不伪造产物或标记自然授粉。蜂巢 T2 储存铁镐，`Damage=7`、`RepairCost=3`、`Unbreakable=true`，独立自定义字段保留 `serial=9007199254740993L`；蜂场 T3 两次带标蜜脾各 2，在槽 2 合为 4，槽 1 仍是无标原 FFD 蜜脾 1。 |
| 四台发电机 | 第 0 刻均为 25 mB / 0 RF；推进到 1，普通、彩虹、猫薄荷每台 18 mB / 340 RF；未命中的星空蜜仍按默认产 1,500 RF、余 5 mB。 |
| 关档重开 | 写端保存 `level.dat` 与 `region/r.0.0.mca`，runner 在第二 JVM 开之前复核两者哈希。新 PID 从同路径加载真实区块，无推进、补写、重新灌装、替换 Tile 或再发命令；六个方块在 tick 1 逐字段与写端相同。 |

[原始合批回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/recipe-data-ffd171-r67-01.json) SHA-256 `36f33de463573f68f1497fdf09757f0e52f616497fe35546d54165e621522be3`，run ID `ca9fa4c1-1fa1-43db-a970-db0efb39d940`。两 JVM 都退出 0，确认退出后释放唯一槽；独立冷读复验输入 SHA、两份 proof、退出、异常日志与两次状态匹配 `PASS_REPLAY`。读端没有重新跑生产 tick。本证据不覆盖真实 JEI、玩家交互、标准专服或自然 AI。

## 复现

通常只复核现有回执，不运行。若需要重跑，仅在同一验证槽空闲时使用新回执名。编译用 [同一入口](README.md#主窗合批和启动) `generatorRuntimeSrgProbeJar`，不需新克隆、缓存或实例。保持 `-PportWorkDir`、`TEMP`／`TMP` 在旧验证根。用于下列命令的匹配侧车已归档，没必要重编。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$pin = Get-Content -Raw -LiteralPath "$v/receipts/systems-ffd171-r67-build-pin.json" | ConvertFrom-Json
$ffd = "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar"
$probe = "$v/inputs/rb-r67-stock-recipe-data-519bf935-srg.jar"
$env:TEMP = $env:TMP = $env:TMPDIR = "$v/tmp"
python -B -X utf8 "$repo/src/generatorRuntimeSmoke/run-release.py" --r67-recipe-data `
  --java 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe' --gradle-home "$env:USERPROFILE/.gradle" --scratch "$v/run" `
  --ffd-jar $ffd --port-jar $pin.jar --expected-port-sha256 $pin.sha256 --probe-jar $probe `
  --expected-probe-sha256 519bf9356eedbd9f9ef027c4b9250df95c14ff63aa4d438b5b81eed29a071448 `
  --receipt-name recipe-data-ffd171-r67-02.json
```

冷读只需 `runpy.run_path('src/generatorRuntimeSmoke/run-release.py')` 中的 `validate_proof` 与 `validate_pair`（它们不启动 Java），并对照 `anvil_before_read`、输入 SHA、子进程退出和归档原日志。不要通过编辑旧回执来修复失败。
