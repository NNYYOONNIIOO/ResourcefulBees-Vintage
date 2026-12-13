# R76 蜂群控制器：短窗路线页键盘边界侧车

验收目标是 [0bce761c 的路线页边界修复](D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/docs/COLONY_CONTROLLER_ROUTE_KEYBOARD_BOUNDARY.md)。正式 B 来自 `3e7b895b041ce0013e33ff0aaa24d09b1ae25f9b`（含该修复）。此目录不改生产类、构建或共享启动器；此前的 R61 总览回执仍可只读复核，**不是** R76 路线证据。

## 输入与位置

- Windows、Python 3（实测 3.15）、现有 x64 Java/JDK 8u202 `C:/Program Files/Java/jdk1.8.0_202`；`--java-home` 可换位置，`java.exe` 的 SHA 仍需匹配。Forge **14.23.5.2859**：验证根的 `inputs/forge-installer.jar` 和已有缓存中的原版 1.12.2 client、Forge universal、LWJGL 等库、Windows natives 与 assets。不下载、不运行 Gradle。缓存默认取 `GRADLE_USER_HOME` 或 `C:/Users/wubid/.gradle`，可用 `--gradle-home` 指定现有缓存。
- 只用官方 FFD **1.7.1 / Curse 9983436**：`D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar`，SHA-256 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。
- 冻结的 R76 正式 B（也是 runner 默认 `--port-jar`）：`D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r75-beekeeper-control/r76-a/resourcefulbees-r76-production-b-srg.jar`，SHA-256 `aa5c1e38d32ee5524351a8293b77587ac9056395e5e7d642e5ec721e36edc46f`。可显式传相同字节的路径，不采用滚动 `build/libs` 下的包，不重建正式 B。
- 侧车 SHA-256 `239e1ebfa7e678eb590a696d3a10ec9076a495896eadfa7fc4fd64eb0fad6d11`；已置于 `D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/colony-controller-route-keys-r76/239e1ebfa7e678eb590a696d3a10ec9076a495896eadfa7fc4fd64eb0fad6d11/rb-controller-route-keys-r76-srg.jar`。只有探针和共用按键序列的 Java 8 SRG 类；离线壳不在此 JAR 中。
- `build` 单独用缓存的 Forge MCP `snapshot_20171003-1.12`、既有 `D:/codex/2026-12-01/qi-wa/work/forge-validation/port-build/build/createMcpToSrg/output.tsrg`、SpecialSource 1.8.3、JDK `javac`/`javap`。`offline` 另读缓存的 Forge joined SRG 和历史 R60 对照 `D:/codex/2026-12-01/qi-wa/work/forge-validation/inputs/resourcefulbees-1.12.2-r60-48e333dd.jar`。离线 scratch、子 JVM temp/home 和侧车产物只放上述 `tmp/colony-controller-route-keys-r76`，不使用系统临时目录或游戏槽。

## 不占槽：离线运行和预检

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$side = "$repo/src/colonyControllerVerticalFocusSmoke"
$port = "$v/tmp/r75-beekeeper-control/r76-a/resourcefulbees-r76-production-b-srg.jar"
$probe = '239e1ebfa7e678eb590a696d3a10ec9076a495896eadfa7fc4fd64eb0fad6d11'

# 仅在缺少上述侧车 JAR 时需要；只编译侧车，不重建 R76 B：
python -B "$side/run.py" build --port-jar $port
python -B "$side/run.py" offline --port-jar $port --probe-sha256 $probe
python -B -m unittest discover -s $side -p test_contract.py -v
python -B "$side/run.py" run --preflight-only --port-jar $port --probe-sha256 $probe
```

`PINNED_R76_INPUTS_OK_NOT_LAUNCHED` 只表示路径、固定哈希和侧车形状吻合、缓存根存在；不写租约，不启动 JVM。`offline` 不加载 LaunchWrapper、不启动客户端。它在 scratch 副本上用 Forge 自带的 `AccessTransformer` 应用原 `forge_at.cfg`，再从不改字节的 R60/R76 生产包载入实际 SRG `GuiColonyController` 和 `ContainerColonyController`。离线仅替代 Minecraft 外壳、服务端快照、声音和关闭终点；无窗口、渲染或网络证明。`R76_ROUTE_KEYS_OFFLINE PASS` 要求旧 R60 在第一个顶栏 Up 真正跳到焦点 9 / 滚动 67 后失败（加载错误不算红），以及 R76 通过同一序列的 39 次面板按键及再一次重绑 Down。Python 回归只用内存中的合成合同数据，不生成实机回执。

## 占槽：仅主窗授权后串行运行

等待 R77 及其他任务释放主窗的唯一验证槽。下面使用现有 `D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance` 租约和既有 `win_private_desktop.py`；不新开平行实例，不沿用失败残留槽，不接触用户存档。用尚未用过的回执名，不覆盖历史证据。以上变量须先设好，预检应为绿。

```powershell
$name = 'controller-route-keys-r76-ffd171-01.json'
python -B "$side/run.py" run --port-jar $port --probe-sha256 $probe --receipt-name $name
# 等上一条命令退出；不要在失败/未确认退出时抢槽或开启下一项。
if ($LASTEXITCODE -eq 0) {
    python -B "$side/run.py" verify --receipt "$v/receipts/$name" --probe-sha256 $probe
}
```

无需人按键。探针只在带本次 nonce 的受管 SRG 客户端中武装：建一次性超平坦本地生存测试世界，经真实服务端 `TileColonyController` 放入一条物品路线，调用生产方块交互打开控制器并等待渲染事件、客户端同步路线和服务端页签确认。窗口固定 **854×480 / GUI scale 2 / 逻辑 427×240**。按键从代码调用该真实屏幕的生产 `GuiColonyController.func_73869_a`（`keyTyped`）；没有物理键盘、OS/LWJGL 事件注入，不测窗口系统焦点、快捷键冲突矩阵、Shift-Tab 或长按重复。

| 观察 | 必须看到的结果 |
| --- | --- |
| `Tab`、`Tab`、`Enter` | 焦点依次到总览、路线而不切页；确认后同一窗口进入路线，双端页签是 1，只有原路线。 |
| 顶部四个页签各按 `↑`；底部「删除路线」按 `↓` | 顶部不跳项不滚；底部保持焦点 9、偏移 67，不关窗口、不激活或删除路线。 |
| 中间 `↓` 逐项 | 路线详情容器实测视口 136、内容 203；焦点跨过被裁切的行时，四次把偏移从 0 提到 2、23、44、67，将对应行底部带进视口。详情内 `↑` 仍可回上一项。 |
| 从末项 `Tab`；路线选择器 `Enter` → `Esc` | `Tab` 正常从末项绕回总览焦点；开关真实选择器后焦点为 `-1`。这个状态下 `↑`/`↓` 不抢焦、不滚，`Tab` 重新获得总览焦点。这是控件内部失焦，不是 OS 窗口失焦。 |
| 仍在末项，把「物品栏」临时从 `E` 绑到 `↓` | 同一控件保持边界焦点/偏移，生产容器快捷键发送一个对应 window id 的原生 `CPacketCloseWindow`，本地双端返回各自的物品栏容器，恢复 `E`，路线未改。侧车只在 Netty 出站读取和转发此包，不自行发包或替代关闭。 |

结果归档于 `D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts`：JSON、原始 `-actions.tsv`、`-result.txt`、`-client.log`、`-spec.json` 和 `-desktop.txt`。只有探针的 `COMPLETE`、TSV 合同、同一 nonce/窗口、输入哈希和私有子进程 exit 0 都吻合才通过并清理本次租约。运行后证据缺失、失败或无法证明退出时保留槽与日志供主窗检查；不得为重试强行清除。冷复核只读档案、不启动客户端、不读取或占用当前实例，成功标记 `PASS_R76_ROUTE_KEYS_REPLAY`。档案哈希用于检测内容混淆和改动，不是外部签名。**主窗已于 2026-12-09 通过 R76 实机与冷复核。** Git 留存[正式回执](evidence/controller-route-keys-r76-ffd171-20261209-01.json)和[原始按键轨迹](evidence/controller-route-keys-r76-ffd171-20261209-01-actions.tsv)；完整 `verify` 在既有 `work/forge-validation/receipts/controller-route-keys-r76-ffd171-20261209-01.json` 及该目录的同名前缀宿主文件上运行。真实看到一个 CloseWindow 包，但不将其称为物理输入。
