# 蜂蜜桶拾取 → 配方书（Forge 2859 / FFD 1.7.1）

此侧车只验 `resourcefulbees:honey_bucket_to_bottles`，不改生产、已有探针或 Gradle。R54 与 R55 用同一份侧车；Java 不接收“红／绿”开关，只有 runner 依据发行包分别审核回执。

1. 私有桌面的 stock 1.12.2 Forge SRG 客户端启动全新超平坦单人世界，真实 `EntityPlayerMP` 为生存、库存为空；服务端与客户端都先确认该精确配方存在、非动态、未解锁。
2. 服务端在玩家脚边 `spawnEntity` 一只装普通蜂蜜桶的 `EntityItem`。**不调用碰撞方法、不写玩家库存、不授予进度或配方。** 自然拾取必须触发 Forge 实际 `ItemPickupEvent`（同一玩家、掉落实体 UUID、一个普通桶）；随后确认实体消失且背包确有这一个桶。等候至少 60 个服务端世界刻，R55 还须真实完成隐藏进度的 `has_honey_bucket`。
3. 客户端在其本地 Netty `packet_handler` 前只读统计原生 `SPacketRecipeBook.State.ADD` 中的精确配方 ID（1.12.2 对应现代配方书变化通知），然后交给原 `NetworkManager`。R54 两端仍锁定、目标 ADD = 0；R55 两端 `RecipeBook.isUnlocked` 同为真、目标 ADD 恰一次。不能把其他配方的包当证据。
4. *在采集服务端解锁状态之后*，为真实玩家打开原版工作台；取其已拾取的桶，配四个玻璃瓶，把材料放进原生 `ContainerWorkbench`。该窗口的 `craftResult.getRecipeUsed()` 必须是同一精确配方，服务端和客户端 slot 0 都必须显示 4 瓶 `farmers_future_delight:honey_bottle`。收到后发的原生窗口／结果同步，作为前序配方包已经过客户端处理的界限。R54 在 stock 非限制合成设置下也能手动得到同一结果，区别是**没有**被配方书解锁。`farmers_future_delight:honey_bottles`（蜜块制瓶）不能通过。不会拿走产物触发二次解锁。

真实客户端经整合服本地通道收包，不涵盖 TCP 编解码、配方书渲染、手动鼠标输入、现有玩家存档迁移或完整制作动画。无截图，也不重复蜂蜡或已验蜜玻璃。`PASS (control)` 意味已复现**未解锁**，不是 R54 功能通过。

## 离线导出及预检

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$cache = "$env:USERPROFILE/.gradle"
$smoke = "$r/src/recipeBookSmoke"
$probe = "$v/tmp/rb-recipebook-pickup-srg/rb-recipe-book-probe.jar"
$probeSha = '7a137b7a1a315ba923f659561a5f089398f0d8f8b16aa4fac0459566688ac666'
# 已导出以上 JAR；如需重编，用新的专属 out-dir，不用 Gradle：
python -B "$smoke/build-probe.py" --java-home $jdk --gradle-home $cache `
  --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --out-dir "$v/tmp/rb-recipebook-pickup-srg-rebuild"
python -B "$smoke/test_run.py"
```

本轮 Java 8u202 / SpecialSource 1.8.3 `--live` 编译并导出成功；`javap` 核对两端 `func_193830_f`、原生 `SPacketRecipeBook` getter、真实实体生成、工作台及实际配方选择均为目标 SRG 调用。6 项回执合约通过；下方 R54 `--preflight-only` 已通过。此预检核对 JAR 与已知哈希，不预留槽、不解包运行目录、不启动 JVM。R55 发布包预检和两次运行均由主窗完成，结果见下。

## 主窗：顺序占用同一槽

```powershell
$common = @('--java', "$jdk/bin/java.exe", '--gradle-home', $cache, '--scratch', "$v/run",
  '--installer', "$v/inputs/forge-installer.jar",
  '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
  '--probe-jar', $probe, '--expected-probe-sha256', $probeSha)
$r54 = @('--mode', 'control', '--port-jar', "$v/inputs/resourcefulbees-1.12.2-r54-6d7e8c9e.jar",
  '--expected-port-sha256', '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149')
python -B "$smoke/run-release.py" @common @r54 --preflight-only
python -B "$smoke/run-release.py" @common @r54 --receipt-name recipe-book-r54-control.json

# 上一场退出、回执写出并释放槽后，用已验收的 R55 发布 JAR 及其独立构建哈希：
$r55Port = "$v/inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar"
$r55Sha = 'eebd8ae036b1cc6e74c6d44e708f93f5e306f94cdf4f4d818f6e976b524aba8c'
$r55 = @('--mode', 'fixed', '--port-jar', $r55Port, '--expected-port-sha256', $r55Sha)
python -B "$smoke/run-release.py" @common @r55 --preflight-only
python -B "$smoke/run-release.py" @common @r55 --receipt-name recipe-book-r55-fixed.json
```

runner 只用 `work/forge-validation/run/rb-active-instance`，复用 stock 客户端缓存、`runtime_slot.py`、`win_private_desktop.py`；JVM `tmp` 和 `home` 都在槽内。`recipe-book-*.json` 在验证根的 `receipts` 内，包含三个输入 JAR 的哈希、原始 TSV（及其 SHA-256）、私有 JVM 退出证据和解析结果。R54 应为 `passed: true, expected: locked, target_add_packets: 0`；R55 应为 `passed: true, expected: unlocked, target_add_packets: 1`，两份 `sha256.probe_jar` 必须相同。日志缺失或未确认退出不算通过。已发布回执且私有 JVM 确认退出才回收槽；超时无法确认退出则保留诊断。不要为重试删除未退出的共享槽。

## 主窗 R54／R55 实测

两场玩家都经原生实体拾取普通蜜桶，60 个自然 tick 后再验结果，使用相同 sidecar SHA `7a137b7a1a315ba923f659561a5f089398f0d8f8b16aa4fac0459566688ac666` 和官方 FFD 1.7.1。R54 的隐藏节点未加载、两端锁定且 ADD 为 0；R55 节点由库存条件完成、两端解锁且 ADD 恰 1。原生工作台在两场均选择 `resourcefulbees:honey_bucket_to_bottles` 并给双端同步 4 瓶 FFD 蜂蜜；修复的是解锁，不是新加配方。两场私有 JVM 各退出 `0` 并回收唯一槽。

- [R54 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/recipe-book-r54-control.json) SHA-256 `5df73756105346e6da57a176c50c04b4e8ea26d84d17d81b44d2014c0980f6a9`；目标未解锁是旧缺陷阳性对照。
- [R55 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/recipe-book-r55-fixed.json) SHA-256 `2746f4f9986fabca5f8a45be39f49e89bb1c9a38a792aedd12d989d50223d7fe`；冷读 TSV 验证点击工作台前即已解锁。两条蜂蜡配方由专项离线测试覆盖，未在这场客户端实跑。
