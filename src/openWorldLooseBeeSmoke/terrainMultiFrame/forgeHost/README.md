# Forge 多框地形宿主（离线验证）

只接已冻结的 Forge exact lane 和 SRG sidecar；不改 frame、探针、旧 ring 或生产。不带参数只显示帮助；`plan`、`check` 不启动 JVM、不占槽、不写回执。当前仅做合成宿主测试与真实输入文件预检，**没有实机或地形结果**，无需额外 Gradle 任务或重编 sidecar。

## 离线复核

```powershell
$r = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$m = "$r\src\openWorldLooseBeeSmoke\terrainMultiFrame"
$h = "$m\forgeHost"
$java = 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe'
$inputs = @(
  '--java', $java, '--gradle-home', "$env:USERPROFILE\.gradle",
  '--port-jar', "$v\inputs\resourcefulbees-1.12.2-r54-6d7e8c9e.jar",
  '--ffd-jar', "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar",
  '--probe-jar', "$v\tools\rb-open-world-loose-bee-multiframe-forge.jar"
)
python -B -m unittest discover -s $h -v
python -B "$h\run.py" plan --lane-id s02-n-forge
python -B "$h\run.py" check --lane-id s01-n-forge @inputs `
  --pinset "$m\pinset.offline.json" --pinset-sha256 3d640fb084ac3111b5169143e73863be16dc024c66f09c3fa4dc6adb86b193f0
```

首格预检返回 `INPUTS_CHECKED_NOT_LAUNCHED`，读取 25 项 classpath，固定 R54、官方 FFD 1.7.1（9983436）、Forge、原版 server 及 Forge sidecar（SHA-256 `bbc8cb25901a4a45423d62ed30a57724c4709e543eac5f9b1d01b660cb5e3449`）。`plan` 示例是 24 格中的第 8 格：前为 `s02-n-reference`，后为 `s02-m-reference`。14 项宿主测试用假进程句柄和合成目录/原件覆盖排序、退出/超时、阶段写审计和归档/回收顺序。临时夹具只用既有验证根 `tmp`；不会生成正式 `receipt.json` 或调用全局槽。

## 主控交接（仅获准实机后）

主控从共同 `schedule` 逐格推进；一个命令只接一个精确 Forge lane ID，不收任意 seed、选框或 slot 参数。用主控事先批准的两端 pinset 文件及其确切 SHA（上面的 fixture 不构成授权）。`$campaignRoot` 必须是已存在、未重定向的 `$v\receipts\<campaign>`，且所有前格都已归档在同一目录。首格示意；后续只传主控的下一个 Forge lane：

```powershell
$lane = 's01-n-forge'
# $campaignRoot, $pinset, $pinsetSha 由主控提供。
python -B "$h\run.py" check --lane-id $lane --receipts-root $campaignRoot @inputs --pinset $pinset --pinset-sha256 $pinsetSha
python -B "$h\run.py" run --execute --lane-id $lane --receipts-root $campaignRoot @inputs --pinset $pinset --pinset-sha256 $pinsetSha
python -B "$m\forge\run.py" verify --receipt "$campaignRoot\$lane\receipt.json" --pinset $pinset --pinset-sha256 $pinsetSha
```

- 复用 `runtime_slot` 的 `run/rb-active-instance` 和旧 staging 函数。持槽后再查共同协议的严格前缀：缺前格、重复 UUID、已知未确认退出或当前/后格有领取目录均拒绝；已结算的 `FAILED` 可以在前缀中。主控仍须分别核验两侧平台证据；前缀检查只验证共同回执，不替代对端核验。成功和完整耗尽退出码为 0，`FAILED` 或拒绝为 2；`FAILED` 不是 `UNAVAILABLE`。
- 从同一 `Popen` 句柄记录 PID、正常 wait/poll 退出码和合流日志。固定运行上限 900 秒；超时尝试 kill/reap（再等最多 30 秒），即使随后退出 0 也不算成功。成功还要求原始 terrain/source/markers 一致且输入原件和暂存字节复查通过。
- 确认退出后，先将 runtime 树审计限在 2,048 项、深度不超过 12，拒绝重解析点和替代存档；再用旧 ring 的 audit 核实 UUID 世界只有 8 字节 `session.lock` 与**已扫描前缀**允许的空 Anvil lookup headers。成功按原 `receipt.json` / Forge platform schema 归档，持久化原始日志/JSON、launch、父协议与锁；不保留 Anvil/header、世界或运行树副本。
- 证据排他写入并刷盘后才链接最终 `receipt.json`；发布后用既有 verifier 重放，通过后才回收已确认退出的槽（确定没启动的失败也可回收）。若启动状态/退出不明或证据未落盘重放，保留槽与已领取目录，不自动重跑或删除。尝试启动但未得到有效 PID 时不发布会被误读为“未启动”的回执。主控须独立确认进程结束并检查留下的证据后再处置；不要删 receipt 或改顺序绕过门槛。
