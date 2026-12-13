# 世界实体地面阴影：Forge 2859 单槽 GPU 对照

只装本体、官方 FFD 1.7.1 / `9983436` 和本 sidecar。不装矩阵、Beeper 动画探针或 JEI；不需要桌面输入。固定 26.3 的差异与离线红／绿见[专项文档](../../../../docs/BEE_WORLD_SHADOW_PARITY.md)。

## 构建或复用

主窗在原有 R55 离线批次（保持外置 `-PportWorkDir` 和官方 FFD pin）上追加：

```text
-I src/beeRenderSmoke/forge/worldShadow/build.init.gradle beeWorldShadowSrgProbeJar
```

该任务只编译独立探针并做 MCP→SRG，不把任何 sidecar 类装进生产包。默认当前共享构建输出是 `port-build/build/bee-world-shadow-probe/srg/rb-bee-world-shadow-probe.jar`。也可直接用下面指定 SHA 的 Java 8 离线映射件，不必再构建 sidecar。

## Java 8u202 / 唯一槽：先固定旧包，再候选

用同一个 sidecar、stock Forge `14.23.5.2859` 和同一份 FFD，**串行**运行。`$candidate` 指向刚构建并确认 SHA 的正式 R55 SRG 包，而不是开发 MCP 包；若共享输出已被覆盖，改用主窗保存的原件。两组 `--check-only` 只读校验输入，不启动 JVM、不占槽，可在任意时刻做。最后两次真正运行仅由主窗在 `rb-active-instance` 空闲时执行；重跑要换回执名。

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
$t = "$v/tmp/bee-world-shadow"
$runner = "$r/src/beeRenderSmoke/forge/worldShadow/run.py"
$probe = "$t/rb-bee-world-shadow-probe-srg.jar"
$probeSha = 'e87b8fa9abadda1afc7b2c67c96b3bc3d8623a239a3bf0fdf256753e81b5ac1b'
# 若合批重建 sidecar，上面两值换成合批的探针路径和 SHA。
$baseline = "$v/inputs/resourcefulbees-1.12.2-r54-6d7e8c9e.jar"
$candidate = "$v/inputs/resourcefulbees-1.12.2-r55-eebd8ae0.jar"
$candidateSha = (Get-FileHash -LiteralPath $candidate -Algorithm SHA256).Hash.ToLowerInvariant()
# 先核对 $candidateSha 与主窗 R55 构建记录相同。
$shared = @(
    '--java', 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe',
    '--gradle-home', 'C:/Users/wubid/.gradle',
    '--installer', "$v/inputs/forge-installer.jar",
    '--ffd-jar', "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar",
    '--probe-jar', $probe, '--expect-probe-sha256', $probeSha,
    '--scratch', "$v/run"
)
$old = @(
    '--mode', 'r54-baseline', '--evidence-name', 'bee-world-shadow-ffd171-r54-01',
    '--port-jar', $baseline, '--expect-port-sha256', '6d7e8c9e157c0d610761be89f4a96ae102152898b433f5fa8ecf6ed5c53c7149'
)
$new = @(
    '--mode', 'candidate', '--evidence-name', 'bee-world-shadow-ffd171-r55-01',
    '--port-jar', $candidate, '--expect-port-sha256', $candidateSha
)
python -B -X utf8 $runner @shared @old --check-only
if ($LASTEXITCODE -ne 0) { throw 'R54 input preflight failed' }
python -B -X utf8 $runner @shared @new --check-only
if ($LASTEXITCODE -ne 0) { throw 'R55 input preflight failed' }
# 只有下两条会启动实际游戏；不要并行。
python -B -X utf8 $runner @shared @old
if ($LASTEXITCODE -ne 0) { throw 'Read R54 session.json and client.log' }
python -B -X utf8 $runner @shared @new
if ($LASTEXITCODE -ne 0) { throw 'Read R55 session.json and client.log' }
```

## 怎样判定

- 整合服线程在新超平坦世界生成成年 Courier、FFD 原生蜂，在光照充足的石英块上方固定高度 `.75`。各自的 ID 和 UUID 必须与正常收到的远程客户端实体相同；不能用客户端复制品。正常世界帧先初始化实际相机、选项与世界缓存。对每只蜂在同一个渲染 tick 用注册的 `RenderManager.renderEntity` 做关闭／开启／再关闭三次 FBO 读回。条件只切 `GameSettings.entityShadows`，不覆盖 `RenderManager` 阴影开关或任何半径，采完恢复原选项。调用的末参只禁止调试碰撞箱；正式世界渲染及 `doRenderShadowAndFire` 照常。石英位置／光照来自世界，画片为离屏无地形贴图的中性底色，不是整屏风景截图。
- 两次关闭帧必须逐字节相同且模型可见。所有开启造成的差异必须位于投到地面的区域且只变暗。旧包 `CONTROL_PASS`（退出 0）要求 Courier **和** FFD 各新增至少 16 个可见阴影像素；候选 `PASS`（退出 0）要求 Courier 开／关完全相同，FFD 仍新增至少 16 个。两只都无影不能签。
- `receipts/bee-world-shadow-ffd171-*/`：`session.json` 记录模式、JAR SHA、nonce、私有子进程退出、四类像素计数和证据 SHA；`result.json` 为实机实体和选项见证；`contact.png` 为 **上 Courier、下 FFD，列为关／开／关**；`frames.rgb` 是对应的六张 192×192 上下翻正 RGB；另有启动和客户端日志。只签这两个世界实体的地面阴影及开关阳性对照，不签 Courier 物流、其他 GPU／驱动、GUI、整矩阵或现代端实拍等同。浏览上游定版反汇编与这个 GPU 结果是两种证据。

主窗两份实测结果见[专项记录](../../../../docs/BEE_WORLD_SHADOW_PARITY.md#r54r55-主窗-gpu-实测)。
