# R60 蜂群控制器：Mouse 4、槽位焦点、选取方块优先级

**当前证据：离线单编／SRG 重映射、反汇编和脚本预检已完成；R60 实机尚未运行。** 生产修复已在 `b6689200`，本侧车不改生产、不重建 R60，不占用其他见证的源码或 Gradle 任务。

## 一次启动，三个动作

使用真实 Forge 2859（Minecraft 1.12.2）客户端和同进程整合服务端、Java 8u202、原版生存超平坦。侧车在空白世界放一个生产控制器，空手走 `processRightClickBlock` 打开真实菜单，点第四页签，并等待生产页签包使服务端切到「升级」。只在动作前初始化三枚可区分的物品栈；菜单槽由原生容器初始化同步，副手初值通过一次独立的原生 `SPacketSetSlot` 送达。之后不填写任何交换结果，也不在动作之间重置物品。

| 动作 | 输入与必须看到的原生交易 | 双端槽位结果（热栏窗口槽 30 / 31、副手库存索引 40） |
|---|---|---|
| 起始 | 装有砖块、绿宝石、钻石 | 砖块×3 / 绿宝石×11 / 钻石×7 |
| Mouse 4 | 把交换副手绑定到 `-97`（鼠标按钮 `3`）。最近一次**真实绘制**悬停槽 `31`，直接给真实 GUI 传本次点击槽 `30` 的坐标；必须只见 `CPacketClickWindow(30, SWAP, 40)` | 钻石×7 / 绿宝石×11 / 砖块×3 |
| 同键选取方块 | 把 stock 选取方块也绑定 `-97`，确认该绑定在 GUI 中匹配；前置绘制仍悬停 `31`、点击 `30`。只见 `CPacketClickWindow(30, CLONE, 3)`，不能暗中发 `SWAP` | 不变；生存态不会克隆物品，光标仍空 |
| 键盘 F | 恢复选取方块 `-98`，交换副手重绑 `F`；真实绘制悬停 `30`，交给生产 `keyTyped`；只见 `CPacketClickWindow(30, SWAP, 40)` | 砖块×3 / 绿宝石×11 / 钻石×7 |

`DrawScreenEvent.Post` 内用生产 GUI 绘制建立真实悬停，再经 R60 `mouseClicked`／`mouseReleased` 或 `keyTyped`。反射只用于访问这三个 protected SRG 入口，不设置 hover 字段、不直接调用 `windowClick`／`slotClick`、不造点击包。被动 Netty tap 在真正的本地 PLAY `packet_handler` 前取证：每步只有一次点击及一次同窗、同 transaction 的接受确认；两步 SWAP 各有生产发出的原生 `SPacketSetSlot(-2, 0)` 与 `(-2, 40)`，CLONE 无这两项交换同步。后续服务端 tick 读取真实窗口，客户端也读取收到同步后的状态；前后严格比较双方 39 个菜单槽、4 个盔甲槽、副手和光标。读取时把栈冻结成值，不持有修改中的 `ItemStack`/NBT 引用。

**不覆盖**：操作系统／物理侧键、创造模式克隆产物、独立专服连接、GUI 像素、其它页签和拖拽的整套输入矩阵、已测过的升级锁／溢出。Mouse 4 原版 Forge 1.12.2 的「选取方块」设定在该 GUI 内对应 `CLONE` 包；这里并非对着世界方块做中键拾取。

## 主窗操作（只需一次 stock 启动）

从 PowerShell 执行，`python` 需 3.11+（用现有 Forge 启动器的标准库 API）；缓存已在本机。无需触碰 `src/colonyGuiSmoke` 或调用 Gradle。

```powershell
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2/src/colonyControllerOffhandMouseSmoke/run.py'
$sha = '196e0a8992eea651a3a7d598cb08fb041b266b903049d9816a6765cf16fbb0eb'

# 已有同一归档时可略过 build；需重建时只读已有缓存，用 SHA 核对产物。
python -B $s build
python -B $s selftest
python -B $s run --preflight-only --probe-sha256 $sha

# 以下仅由主窗在唯一槽空闲时运行。选一个尚不存在的回执名，不需桌面输入。
$receipt = 'controller-offhand-mouse-ffd171-r60.json'
python -B $s run --probe-sha256 $sha --receipt-name $receipt
if ($LASTEXITCODE -ne 0 -or (Test-Path -LiteralPath "$v/run/rb-active-instance")) { throw '查私有 JVM 退出与回执后再释放槽' }
python -B $s verify --probe-sha256 $sha --receipt "$v/receipts/$receipt"
Get-FileHash -Algorithm SHA256 -LiteralPath "$v/receipts/$receipt", "$v/receipts/controller-offhand-mouse-ffd171-r60-actions.tsv"
```

- `build` 用 cached mapped Forge/JDK 与归档 R60 作签名，`javac` 和 SpecialSource `1.8.3 --live`，不会运行任何 Gradle 任务。缓存映射 `output.tsrg` 固定 SHA-256 `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3`。构建日志和 `javap` 留在 `tmp/colony-controller-offhand-r60-smoke/build-*`；正式侧车只在该专项 tmp 的 `rb-controller-offhand-mouse-r60-srg.jar`。Java 环境临时目录和用户目录都在专项，不使用系统 TEMP。
- `run --preflight-only` 只验输入、侧包和固定归档，不借槽。固定输入：`inputs/resourcefulbees-1.12.2-r60-48e333dd.jar` `48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c`；Forge 2859 installer `dbba1cd1bf34a4b82148bac50a6150f63ffcb2d5dc7d88a0508c27fdcff15b76`；官方未映射 FFD 1.7.1 文件 `9983436` `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`。
- 真正 `run` 复用 stock 打包、私有桌面和 `run/rb-active-instance` 现有独占 lease，只加载 R60、FFD 和侧车。预期产物是一份 JSON 和独立原始 TSV，JSON 绑定输入哈希、随机 nonce、私有 JVM 退出、TSV SHA-256 和三条动作摘要；无截图。`verify` 不启动 JVM，使用原始 TSV 重算并和 JSON 交叉核对。失败会保留诊断／可取得的部分轨迹，不会假报通过；不能确认 JVM 已退出时保留运行槽。

## 已有证据（非本侧车实测）

- 主窗 R60 离线红绿：`controller-offhand-mouse-r60-main-offline.log` SHA-256 `4ec794af4a646352f0da9c1e19e8a3139836554e7b422b6e8401cabf3164a422`；固定旧版本唯有 Mouse 4 正例红（0 次 `windowClick`，其余 4 过），修复 5/5。其余页签、持栈、左右键等保护可沿用该离线证据，不作为 R60 真实网络证据。
- 历史 [R38 键盘实机](../../docs/COLONY_CONTROLLER_OFFHAND_SWAP.md) `colony-offhand-swap-ffd171-r38.json` SHA-256 `6bd4a96e74cedd0995b7ef5dfa826172adef138e162bf5f746c76c4b8113c7eb`；历史 [R47 溢出实机](../../docs/COLONY_CONTROLLER_OFFHAND_OVERFLOW.md#r47-正式包超栈替换实测) `colony-offhand-overflow-ffd171-r47.json` SHA-256 `1fb5be9ac0ede26787a72a7cdb369cfecceb8a033012b94be16c19203149e8a1`。不重跑、不借这两份回执为 R60 Mouse 4 签收。
- 本轮实际离线：缓存单编和重映射成功；对照 R60 发布 GUI 的三个 SRG 方法签名及侧车成员调用，vanilla 映射项没有残留 MCP 名；`selftest` 接受 1 个合成轨迹、拒绝 11 个篡改（错误 hover、键码、按钮路径、目标窗槽、确认号、重复包、同步或库存）；`PINNED_INPUTS_OK_NOT_LAUNCHED`。这些检查不证明 Forge 已加载侧车，也不证明实际交换成功。

## 主窗 R60 正式实测

官方 FFD 1.7.1 的 stock 私有整合客户端内，一个控制器真实窗口完成三笔原生事务。Mouse 4 点击当前位置槽 30，而不是上帧 hover 槽 31；实际 `SWAP` button 40 由服务端确认，并用原生 `SPacketSetSlot(-2, 0/40)` 同步。相同按键绑定选取方块时原生 `CLONE` 优先，副手库存不动且无两条交换报文；重新使用键盘 F，交换恢复初始库存。窗口 `1`，原生事务 `1/2/3`，两端确认栈一致；无物理鼠标事件或创造模式克隆产物的声明。

[正式回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/controller-offhand-mouse-ffd171-r60.json) SHA-256 `adc2f3214444e20ec1e77affd120bb54007e34247514e7b56296b7478572f9e7`；[原始动作 TSV](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/controller-offhand-mouse-ffd171-r60-actions.tsv) SHA-256 `02314c86ad9d9efcad8e5a5790ba4b2a59b171978cd06cf83bce90203389167b`。JVM 按私有桌面退出回执确认退出 `0`；归档后冷回放重算三案通过，唯一槽回收。主窗独立复跑侧车合同（1 正／11 负）。
