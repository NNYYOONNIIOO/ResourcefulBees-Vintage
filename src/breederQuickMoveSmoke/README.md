# R60 · 育种机机器屏 native QUICK_MOVE

**侧车已冻结；未运行 Minecraft。** 只验证录入到生产育种机菜单的四次 Shift 点击语义，不复放已签的 `c1a2397c` 离线红绿、R58 工作台、机器罐或 JEI。复用 R58 已实证的 stock Forge 2859 缓存启动、私有 Windows 桌面、共享槽、原子回执及子 JVM 退出见证；不改已有文件、生产或共享 Gradle。

侧车在 fresh 超平地生存整合世界给一位玩家布置真实育种机和屋顶，调用普通右击路径打开 `GuiBreeder`。每案等到同一实际 GUI 出现 Forge `DrawScreenEvent.Post`，且服务端准备的 65 槽与客户端同步；通过 `PlayerControllerMP.windowClick` 发一次 `QUICK_MOVE`。被动旁听本地 PLAY `CPacketClickWindow` 和同窗、同事务号、`accepted=true` 的 `SPacketConfirmTransaction`；不造包、不消费或修改包、不直接调用 `slotClick`／`transferStackInSlot`。随后读实际整合服较晚 tick 和客户端的完整 65 槽及双端空光标。只在点击**前**置入夹具，不填写点击结果。

| 案例 | 源槽／输入前 | 预期实际结果（双端一致，其余槽不变） |
| --- | --- | --- |
| `blocked-main` | 背包 29：7 钻石；十个通用输入位各 64 砖 | 7 留 29，不改到快捷栏 |
| `blocked-hotbar` | 快捷栏 56：7 钻石；十个通用输入位各 64 砖 | 7 留 56，不改到背包 |
| `partial-main` | 背包 29：7 钻石；输入 10：62 钻石，其它通用输入满 | 10 变 64；余 5 留 29 |
| `fits-main` | 背包 29：7 钻石；输入 10 空，其它通用输入满 | 7 进 10，29 变空 |

没有截图、空槽 hover、其它点击类型、输出取出、配方/自然产出、真人鼠键、Anvil 冷重开或远程服务器证据。关注真实 GUI 发出的 stock 点击与服务端结果，不是重新做育种玩法或界面像素签收。

## 冷复核与侧包

```powershell
$repo = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$smoke = "$repo/src/breederQuickMoveSmoke"
$jdk = 'C:/Program Files/Java/jdk1.8.0_202'
$gh = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { "$env:USERPROFILE/.gradle" }
$probe = "$v/inputs/rb-breeder-quick-move-r60-srg.jar"
$probeSha = 'e3d1cb831bf349b43505386830134f5245b39454555635f95d541796c8d8dbae'
python -B "$smoke/test_contract.py" -v
if ($LASTEXITCODE -ne 0) { throw 'Breeder quick-move contract failed' }
if ((Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash.ToLowerInvariant() -ne $probeSha) { throw 'Wrong breeder sidecar' }
```

已有以上冻结 SRG 侧包，无需进共享 Gradle。必要时离线重编到新包名（缓存 JDK 8u202、Forge mapped API、SpecialSource 1.8.3、归档 R59 **仅作 Java 签名**，不拿 R59 当游戏成品）。编译临时输出在 `$v/tmp`，命令完成后回收。若 mapping 路径已替换，需用同 SHA `a5bafa003ef412676b1fab23fb068cec6cd36bd27fe3251e69e7f995bd361bf3` 的缓存文件；不会触发 Gradle 恢复：

```powershell
python -B "$smoke/run.py" build --java-home $jdk --gradle-home $gh `
  --mapping "$v/port-build/build/createMcpToSrg/output.tsrg" --artifact rb-breeder-quick-move-r60-rebuild-srg.jar
```

## 主窗：先预检，再单槽实机一次

以下路径和 SHA-256 取自主窗 `systems-ffd171-r60-build.log` 的 `R60_SHA256` 归档记录，并已核对实际文件。使用归档的 R60 SRG 生产 JAR，**不使用**共享构建目录里的可变产物。需要 Python ≥3.11、Windows OpenGL、Java 8u202、已有原版/Forge 客户端资源，以及固定 Forge 安装器和官方未 remap 的 FFD `1.7.1` Curse `9983436`。固定安装器/FFD 默认路径沿用验证根。预检不占槽；它读取 JAR、运行缓存 `javap`，并拒绝仍有玩家栏后备转移的旧生产包。

```powershell
$r60Port = "$v/inputs/resourcefulbees-1.12.2-r60-48e333dd.jar"
$r60Sha = '48e333dd07d3a5f61f3c214443a3a54f5b5f9af342f234da953270e52657d82c'
$pins = @('--expected-port-sha256', $r60Sha, '--expected-probe-sha256', $probeSha)
$common = @('--java-home', $jdk, '--gradle-home', $gh, '--port-jar', $r60Port, '--probe-jar', $probe) + $pins
python -B "$smoke/run.py" run @common --preflight-only
if ($LASTEXITCODE -ne 0) { throw 'R60 breeder preflight failed' }
```

只有主窗批准且前一场释放槽后才执行以下实机命令。失败不自动重试；未确认子退出时保留槽；确认退出且回执已发布后回收。重试需改回执名。

```powershell
$slot = "$v/run/rb-active-instance"
$receipt = 'breeder-quick-move-r60-01.json'
if (Test-Path -LiteralPath $slot) { throw "Shared slot occupied: $slot" }
python -B "$smoke/run.py" run @common --receipt-name $receipt
if (($LASTEXITCODE -ne 0) -or (Test-Path -LiteralPath $slot)) { throw "Inspect $v/receipts/$receipt and the shared slot" }
python -B "$smoke/run.py" verify --receipt "$v/receipts/$receipt" @pins
if ($LASTEXITCODE -ne 0) { throw 'R60 breeder cold replay failed' }
```

对账：`$v/receipts/breeder-quick-move-r60-01.json` + 同级 `breeder-quick-move-r60-01-actions.tsv`。预期 `passed=true`、`child_exit_confirmed=true`、`exit_code=0`，单一 window ID、4 组 before/after、四个严格递增且配对的接受事务、原始 trace SHA-256 一致。`COMPLETE` 只标记客户端录制结束，不等同 PASS。9 项离线合约已通过；缓存 SRG 侧包导出成功；R59 实包冷前检按预期退出 `1`；上述归档 R60 与侧包的冷前检实际退出 `0`（`PINNED_INPUTS_OK_NOT_LAUNCHED`）。这些都不是游戏观测；主窗实机签收见下。

## 主窗实测结果

R60 成品、冻版侧车及官方 FFD 1.7.1 的预检通过；同一桌面整合服窗口的四笔 `QUICK_MOVE` 均得到匹配的原生服务端确认（window `1`，事务 `1–4`），整合服晚两个 tick 及客户端全槽一致，光标空。JVM 确认退出 `0`，单槽回收，冷回放从归档 TSV 验过四笔并核对散列。没有用客户端预测或直接调用容器替代网络交互。

- 背包与快捷栏分别在机器满时保持各自 7 颗钻石，不串栏；空余只有 2 时从 62 合到 64，原槽留 5；空位接受全部 7，原槽清空。
- [主窗 JSON](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-quick-move-r60-01.json) SHA-256 `175de79ee85b8f83a63307a7d0e2b42995a7bcd38ff05fccd1eadeae61f9017a`，[动作原始 TSV](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/breeder-quick-move-r60-01-actions.tsv) SHA-256 `916c83cce039767321caf65150e821d3fb2b22d02fb8b437fac3795294cdadc7`。9 项合同冷测亦通过；夹具不签育种配方、输出暂存或独立专服。
