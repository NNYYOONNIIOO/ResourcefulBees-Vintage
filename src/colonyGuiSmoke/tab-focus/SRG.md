# Colony Controller：发布 SRG 键盘焦点小探针

`--tab-focus` 是现有 `colonyGuiSmoke` 的独立模式。它在同一私有桌面、同一运行槽创建全新平坦世界，放置并实际右击控制器。按键直接进入生产 `GuiColonyController.keyTyped`；只读焦点字段，不设置焦点、页签或服务端菜单。核对集成服务端同一窗口的选中页和关窗结果。不注入物理键盘，不取截图，也不跑滚轮、弹窗、升级或副手回归。

## 主窗构建与运行（R54）

1. 在主窗已有的 Forge 离线构建中加入 `-I "$repo\src\colonyGuiSmoke\build.init.gradle"` 和任务 `colonyGuiSrgProbeJar`。只需更新独立探针 JAR，不需要为此重打 R54 生产包。上一版探针 JAR 会在预检时被拒绝。
2. 确认 `$v\run\rb-active-instance` 已回收；沿用同一个 `$v\run` 和现有的 Gradle 缓存。以下默认使用 rolling 路径；如已轮换，把 `$r54` 指到主窗保留的 R54 文件。哈希取自现有 `hive-break-nested-ffd171-r54.json` 的 `sha256.port`。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$java = 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe'
$gradleHome = 'C:\Users\wubid\.gradle'
$r54 = "$b\libs\resourcefulbees-1.12.2-0.1.0-dev.jar"
if ((Get-FileHash -LiteralPath $r54 -Algorithm SHA256 -ErrorAction Stop).Hash -ne
    '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149') { throw 'Point $r54 at the retained R54 release JAR' }
$inputs = @('--java', $java, '--gradle-home', $gradleHome,
    '--installer', "$v\inputs\forge-installer.jar", '--port-jar', $r54,
    '--ffd-jar', "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar",
    '--probe-jar', "$b\colony-gui-probe\srg\rb-colony-gui-probe.jar",
    '--olympus-jar', "$v\inputs\olympus-neoforge-26.3-1.9.5.jar",
    '--private-launcher', "$repo\src\smoke\tools\win_private_desktop.py", '--scratch', "$v\run")
python -B "$repo\src\colonyGuiSmoke\run-release.py" @inputs --language en_us --tab-focus --receipt-name colony-tab-focus-ffd171-r54.json
```

按 `1024×768` 单轮运行；不加其他 scope。任一同名证据已存在时换新的回执名，不覆盖历史记录。不另开备用槽。

## 验收与人工备选

- `receipts\colony-tab-focus-ffd171-r54.json`：`capture_scope: tab_focus`、`passed: true`、`world_saved: true`；启动器和私有 JVM 同时见证退出 `0`，无 PNG。先发布回执和追踪，再回收槽。若无法确认 JVM 退出，按原 runner 策略保留槽，不绕过退出检查。
- `receipts\colony-tab-focus-ffd171-r54-actions.tsv`：表头 `rb-colony-controller-tab-focus-v1`，恰好三条数据行；runner 校验下表的逐项观测并记录文件 SHA-256。

| 步骤 | 动作 | 应见结果 |
| --- | --- | --- |
| 3 | `tab_focus_navigation` | `Tab, →, →, →` 的焦点依次为 `0,1,2,3`；客户端每步仍在总览，发送 Enter 前服务端仍在总览。 |
| 4 | `tab_focus_enter` | `Enter` 后焦点为 `3`；同一控制器窗口在客户端和服务端都选中升级页（`3`）。 |
| 5 | `tab_focus_inventory_close` | 同窗再按 Tab 使焦点回到 `0`，将 Inventory 从 `E` 重绑 `→` 后按 `→`；焦点实际移动 `0→1`，原生客户端关窗，客户端与服务端菜单都回到玩家物品栏。探针在 `finally` 中恢复 `E`。 |

完整游戏内哨兵：`PASS: Forge 14.23.5.2859; FFD 1.7.1; 1024x768; lang=en_us; tab focus only; arrows kept the page; Enter switched; rebound inventory closed both menus`。

已有客户端的最短人工步骤：默认绑定下打开新控制器，鼠标移离页签，再按 `Tab, →, →, →, Enter`，三次 `→` 只移动焦点，Enter 才选中升级。另将 Inventory 重绑为 `→`，重新打开控制器，按 `Tab, →`，应直接关窗；手工恢复绑定。人工步骤不替代服务端菜单追踪。

## R54 实测结果

2026-12-08，Forge `14.23.5.2859` + 官方 FFD `1.7.1 / 9983436` 的 stock SRG 客户端已验证上述三步。焦点按 `0→1→2→3` 移动，客户端／服务端先保持总览，Enter 在同一个窗口把两端切至升级；重绑 `→` 后焦点仍 `0→1`，客户端原生关窗且双端菜单均回到玩家物品栏。正常写盘，启动器与 JVM 退出码均为 `0`，收回唯一槽，无截图。

- [回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/colony-tab-focus-ffd171-r54.json)：SHA-256 `9b4ae48a6d92941b7674b674842290cc616d6c7eb6f240e7fbf1f75558082389`。
- [动作表](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/colony-tab-focus-ffd171-r54-actions.tsv)：3 行，复算 SHA-256 `673836391884951ae3d496bb36618302792f78c95a7ff1a4008e1a4ca1c32204` 与回执一致。
- `colonyGuiSrgProbeJar` SHA-256 `febfc38bd2319fa3d72b8e218eeb98218fd30f4d89b68ff2393ba5c7f6b20e56`；用验证根 `tmp` 执行 `test_run_release.py --test-root`，24 项全过，0 跳过。

这是 Forge 控制器键盘行为的实测，不是重做固定 26.3 四种起点，也不对其它场景补签画面对等。
