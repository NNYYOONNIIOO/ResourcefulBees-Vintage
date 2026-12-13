# 双面蜡木悬挂牌：stock 望远镜描边侧车

**交付状态：侧车已用缓存冷编并通过 15 项离线测试，R61 实机由主窗复验。** 不重复 R59 的调用级红绿或已有 GPU 场次；不涉及栅栏、活板门、编辑器或现代客户端。

## 一块标牌，六个状态

1. 原版整合服在北向 `resourcefulbees:waxed_wall_hanging_sign` 写入正面的红色发光 `FRONT`、背面的青色发光 `BACK`，发正常方块/Tile 更新；主手发放的确切物品必须是已注册的官版 FFD `farmers_future_delight:spyglass`。夹具搬移服务端玩家，不替客户端改标牌、库存或使用状态。每侧到各自法线外 24 格，客户端、服务端都等到实际位姿和库存匹配；相机实体到方块中心的距离平方预期 578.25（大于 256）。
2. 每侧录 **手持未使用 → 实际使用 → 已松开且仍持有**。夹具保持/松开 stock 右键键位状态，并调用 `PlayerControllerMP.processRightClick` / `onStoppedUsingItem`；分别走 `CPacketPlayerTryUseItem`、真实 FFD `ItemSpyglass` 和 `RELEASE_USE_ITEM`。在使用帧，客户端与整合服均须观测到真正的 active MAIN_HAND、同一个 FFD 实例身份、已流逝使用 tick；松开帧等待后续独立服务端 tick。采样时 Minecraft 真实相机仍是第一人称玩家。不直接设置 active hand、伪造物品、修改 FOV 或声称注入了物理鼠标事件。
3. 每帧在真实客户端 GL 上调用由 dispatcher 注册的原始 `RenderWaxedHangingSign`。固定大小 RGBA8 FBO 只读文字，使用同一正交投影，沿当前面法线以深度裁剪隔离另一面；不自行提交文字顶点。FBO 不含板面、HUD、scope overlay、世界远近投影或灯光背景，因而镜头缩放本身不会产生假描边。原始 256×256 底朝上 RGB 每帧 196,608 B；不把它冒称为实际窗口截图或 26.3 像素比对。

| 每面 | 未用与松开 | 正式候选使用时 | 可选 R59 使用时 |
|---|---|---|---|
| 正面 | 红色主体 `#FF0000`，无描边 | 主体像素不变，新增邻接 `#660000` 描边 | 无新增描边 |
| 背面 | 青色主体 `#00FFFF`，无描边 | 主体像素不变，新增邻接 `#006666` 描边 | 无新增描边 |

两面均须有清晰主体；普通与松开逐字节相同；候选只允许对应颜色的邻接描边增加，不能靠一面通过、颜色替换、整帧亮度变化或孤立颜色点。已知软件 GL 拒收。若驱动/FBO 不能给有效 RGB，脚本不填写替代像素、不签 GPU、不签对等；可用 `actions.tsv` 和正常关闭见证复核已完成的原生使用/松开，具体错误查看保留的 `client.log`。若实际窗口所见还需签收，最省事是在同一主窗授权的 stock 渲染批里，手工分别从北、南 24 格录持镜/右键保持/松开；放大的文字本身不能证明 RGB 描边。无须为此另开实例。

## 冷编与只读前检（无需可运行的实例）

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$s = "$r/src/waxHangingSignScopeSmoke"
$probeJar = "$v/wax-hanging-sign-scope/stock-srg-r2/rb-wax-sign-scope-probe.jar"
$probeSha = '2ee7442fa144ea1c757f000b4f05eefa7e31b7adbd78e6f76b1a880feae22d8b'
python -B "$s/test_contract.py" -v
if ($LASTEXITCODE -ne 0) { throw 'Offline contract tests failed' }
# 如果没有上面的 JAR，或需要冷复跑，从提交源码得到同一份；输出路径必须尚不存在。
# $out = "$v/wax-hanging-sign-scope/stock-srg-cold-r61"
# python -B "$s/build-probe.py" --out-dir $out
# if ($LASTEXITCODE -ne 0) { throw 'Offline SRG build failed' }
# $probeJar = "$out/rb-wax-sign-scope-probe.jar"
if ((Get-FileHash -LiteralPath $probeJar -Algorithm SHA256 -ErrorAction Stop).Hash -ne $probeSha) {
    throw 'Sidecar SHA-256 does not match'
}
$probe = @('--probe-jar', $probeJar, '--probe-sha256', $probeSha)
# 无 R61 时可选：只读校验已知 R59 与侧车，不启动 R59。
python -B "$s/run-release.py" --mode baseline @probe --preflight-only
```

冷编使用本机 Java 8u202、`~/.gradle` 已有 Forge 2859 mapped JAR/SpecialSource 1.8.3，和 `D:/codex/2026-12-01/qi-wa/work/forge-validation/port-build/build/createMcpToSrg/output.tsrg`；只读输入，不运行 Gradle。冷编两次同为 19,907 B、上述 SHA-256。仅用 Forge 2859 和官版 FFD 1.7.1/9983436（`6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`）。前检成功输出 `PINNED_NOT_LAUNCHED`，只验输入 SHA、SRG 和渲染器身份，不拿运行槽、不验 GL。R59 固定整包 `965dcd5c12b017286be8396ee59f84f3c1a082106c7ebba212a63a49e0d687b2`，其 TESR 为 `eac09dcd748d4a9400e155c8ac314cc15e7db225ecf6bb6126397443062245fe`；R60 封存包使用同一个旧 TESR，作为候选前检会拒绝。

## R61：仅跑一次候选，再冷读回执

由主窗提供已封存的 R61 发布 JAR 绝对路径 `$r61Jar` 与完整 `$r61Sha256`。不要向未冻结的开发 JAR 现算哈希再当作发布 pin。R61 需包含 `7b0e8eb6` 的 scoped 修复（渲染器源码 blob `dd8a868be5415d16af095c7a451735ea1b63413f`），前检检查指定整包 SHA 和 SRG 字节码特征，回执另记实际 TESR class SHA。

```powershell
# 沿用上块的 $s、$v、$probe；先由主窗设置 $r61Jar、$r61Sha256。
$r61 = @('--mode', 'candidate', '--port-jar', $r61Jar, '--port-sha256', $r61Sha256)
python -B "$s/run-release.py" @r61 @probe --preflight-only
if ($LASTEXITCODE -ne 0) { throw 'R61 inputs did not pass preflight' }
```

```powershell
# 仅主窗确认单槽空闲后执行；与其他场景串行。
$label = 'wax-sign-scope-r61'
python -B "$s/run-release.py" @r61 @probe --receipt-name $label
if ($LASTEXITCODE -ne 0) { throw 'Review the retained diagnostics and receipt; no automatic rerun' }
# 以下只读已归档文件，不再启动游戏；应输出 ARCHIVE_REVERIFIED。
python -B "$s/run-release.py" @r61 @probe --verify-receipt "$v/receipts/$label/receipt.json"
```

- 默认回执：`D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/wax-sign-scope-r61/receipt.json`。期待私有 JVM 确认退出 0、`passed=true`、`world_saved=true`，记录输入、生产 TESR、原始证据与 `level.dat`/一个 Anvil 分区的哈希。
- 原始证据为 `actions.tsv`（六个状态、四次原生控制器调用和关闭）、`result.txt`，以及 `front-{idle,use,release}.rgb` / `back-{idle,use,release}.rgb` 共六帧。离线冷读重新校验文件 SHA 和 nonce、动作顺序、使用状态、各面颜色、主体与恢复像素；仅核对已签存档的指纹记录，不重新打开已清理的世界（`save_files_reopened=false`）。
- 沿用 `D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance`，限定 420 秒 JVM（外层 470 秒）。回执落盘才回收成功实例；已启动后失败保留原日志和运行槽，诊断后需重试时用新 `$label`（如 `wax-sign-scope-r61-r2`），不覆盖旧回执。没有 Gradle、额外实例或系统 TEMP。

## 主窗 R61 实测与冷读

[R61 正式回执与原始 RGB](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/wax-sign-scope-r61/receipt.json)通过。真客户端用原生动作使用 FFD 望远镜，正面服务端使用 1 tick、背面 2 tick 时采样；两侧距离平方均为 `578.25`。正面多出 5,130 个 `#660000` 描边像素、背面 4,568 个 `#006666`，正文各 2,335 个红像素和 2,024 个青像素且使用前后不变，两侧松开与闲置画面逐字节相同。GPU 为 RTX 4060 Laptop，客户端退出 0 并完成保存。冷读六帧、动作及 SHA 为 `ARCHIVE_REVERIFIED`。未重新打开世界核磁盘内容，不把固定投影读回当成整窗像素对照。
