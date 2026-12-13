# R91 JEI 4：工作台真人回归（可选阶段）

**仅离线构建，未开游戏、未操作桌面。** 只测生产配方 `resourcefulbees:waxed_hanging_sign`：`C C / WWW / WWW`，产出 6，`C` 由 `#c:chains` 决定。A 是 FFD 铁链，B 是原版铁栏杆，W 是涂蜡木板。不注册替代配方，不测五条蜂蜜转换、离心机、曲柄或旧版 FFD。

## 本地离线产物

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
python -I -S -B "$repo/src/r91WorkbenchJeiSmoke/build.py" --out-dir "$v/tmp/r91-jei-build-next"
```

使用只读的 Java 8u202、Forge **14.23.5.2859**（`snapshot_20171003-1.12`）、官方 **FFD 1.7.1 / 9983436**、**JEI 4.16.1.1013** 及各自固定的映射缓存。`build.json` 记输入和独立侧车 `rb-r91-workbench-jei-srg.jar` 的 SHA-256。生产 R91 固定为 `ae549860befd53572424e9413a40a3b977ada475e6d4c6f1caaa79dfef85c088`；运行放原始 SRG 发布包和原版依赖 JAR，不放 mapped 件。构建不调用 Gradle、不访问运行槽。

## 主窗获准之后：复用同一个 stock 客户端和私有存档

- 只使用[原单槽约定](../../docs/R87_SINGLE_SLOT_PREFLIGHT.md)。槽仍占用时不做该阶段。用已分配的 `run/rb-active-instance/client` 和其中**指定的可丢弃** `rb112-*` 单人存档；无需新建实例，不进个人存档，不开放 LAN。只能复用已有可真人操作的 stock 界面；如果常规私有桌面不接收操作者的输入，记 `NOT_RUN`，不改用回调、自动键鼠或第二次启动。
- `stock.py` 只给既有宿主提供 `STAGED`、`configure(profile, paths, receipt)` 和 `switches(profile, receipt)`。主窗在其正常 staging 里把 `port/ffd/jei/probe` 四个 JAR 及各自 SHA 纳入原输入检查（不要带其他探针或注入器）。在同一租约内、载入存档前，用新的 32 位小写 hex `receipt['run']` 及实际目录名 `receipt['world']` 调用 `configure`，写专属标记和 A 包，然后将 `switches` 结果加进同一 stock JVM 参数。用 [R67 宿主签名](../r67DataClient/run-release.py) 时，JVM hook 适配为 `lambda profile, nonce: hooks['switches'](profile, receipt)`；这不是调用其私有启动入口的指令。复用现有已布置 profile 时，不重复 staging 或重复写标记。不要预放 B 包或另外覆盖 `#c:chains`。
- 开世界后保持生存，清空背包、护甲、副手和游标；在已允许命令的测试存档中执行下列命令，或手动备齐。**不要通过开放 LAN 启用作弊。**四周勿掉落其它物品，`doLimitedCrafting` 为 `false`。真人右键打开原版工作台，确认 `[R91_WORKBENCH_JEI] <run> SERVER_A`。此后不要改背包、拖槽、开别的工作台或拿结果。

  ```mcfunction
  /clear @p
  /give @p farmers_future_delight:iron_chain 2
  /give @p minecraft:iron_bars 2
  /give @p resourcefulbees:waxed_planks 6
  /setblock ~1 ~ ~ minecraft:crafting_table
  ```

| 顺序 | 操作者在游戏窗口动手 | 需要留下的标记 |
| --- | --- | --- |
| 1 | 原工作台悬停背包铁链，按 JEI **U**；若有多页，选 `Crafting` 并翻到涂蜡悬挂告示牌。 | `KEY A_USE` → `RENDERED A_USE`，两格 A。 |
| 2 | Esc 回**同一**工作台，在 JEI 侧栏搜索 `Waxed Hanging Sign`，点出搜索焦点后悬停物品，按 **R**。留在该配方不翻页、不点击 `+`；服务端会追加 B 包并在游戏线程调用原生 `/reload`。 | `KEY A_RECIPE` → `RENDERED A_RECIPE` → `SERVER_B` → `HELD_STALE_A`。客户端已读到 B，屏上仍是**同一布局引用**和两格 A；这不是新查询。 |
| 3 | 等 `HELD_STALE_A` 后才 Esc。再从同一工作台悬停真实铁链按 **U**；等记录后若另开了用途页则 Esc。 | `KEY A_REMOVED` → `RETIRED_A`；可没有用途页。此行把实际按键、是否打开页及额外的只读注册表负对照分别记录。 |
| 4 | 悬停背包铁栏杆按 **U**，必要时选 `Crafting`、翻到该配方；等记录后 Esc。再对 JEI 侧栏的同一产物按 **R**，留在新页。 | `RENDERED B_USE`、`RENDERED B_RECIPE` 各与自己的 `KEY` 对应、新页两格 B → `LOOKUPS_OK`。 |
| 5 | 仅在 `TRANSFER_READY` 后，对这张告示牌配方真正的 **`+` 左键一次**（不按 Shift/Ctrl/Alt）。保留返回的工作台，不取件；等 `COMPLETE`。 | `SERVER_PRE_TRANSFER` → `NATIVE_PLUS_PRE` → `JEI_SERVER_PACKET` → `SERVER_TRANSFER` → `COMPLETE`。若 `TRANSFER_UNAVAILABLE`，只签查询，不强制转移。 |

## 取证边界

- 留存当次完整原始 client/集成服务端日志、主窗原有的输入哈希与退出/存档凭据，以及真人操作见证。同一 nonce、原生 window ID 和玩家 UUID 的 `SERVER_*` JSON 给出服务器 tick、背包槽、护甲、副手、游标、9 格、结果和实际配方 ID。转移前空网格；转移后铁链仍 2，背包栏杆和木板各少 2、6，网格为 `B 空 B / W W W / W W W`，原生结果是 **6 个告示牌**，游标仍空。这证明摆料并生成结果，**不证明取件**。
- `KEY` 来自具焦 LWJGL 键盘事件，正对照还要求实际 JEI 页完成原生绘制。`NATIVE_PLUS_PRE` 把同一 LWJGL 左键事件与真实按钮动作关联；只读监听原 JEI 通道的服务端转移包，随后读实际 `EntityPlayerMP` 容器。侧车不合成输入、不调用 JEI `show`、GUI 回调、转移处理器或 `slotClick`，也不写背包/网格。Forge/LWJGL 记录本身**不能证明输入由真人而非 OS 注入**；须由现场操作者单独见证。只有 `/reload` 和 B 包布置是侧车动作，不记作真人命令。
- 无上述全链、遇到 `INVALID` 或只有离线产物，不签全链；`LOOKUPS_OK` 不等于转移成功。未检验 GPU 像素、跨 TCP、配方书、其它标签、空标签或重新进档后的状态。退出、归档和单槽回收仍由主窗负责。
