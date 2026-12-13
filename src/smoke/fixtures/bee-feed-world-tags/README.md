# Forge 发布客户端：世界喂养 item tag 烟测

只在 `-Dresourcefulbees.smoke.beeFeedWorldTags=true` 时运行。`-PbeepediaSmoke`
用于编译现有 `src/smoke` 源集；它本身不会开启本场景。夹具不进入发布 JAR，
不替换普通 Beepedia Breeding（含默认花卉 20-tick 轮播）测试。运行器只接受全新的
Git 外目录，使用私有 Windows 桌面、隔离的 gameDir/home/tmp，不读写用户存档或 EULA。

## 验收内容

| 阶段 | 整合服务器 | 同一已打开的真实 Beepedia 屏幕 |
| --- | --- | --- |
| 登录带包平坦世界 | 登录前放入 `10-feed-lower.zip`。新蜂的 `#rbfeed_smoke:food` 通过嵌套 tag 接受兰花 `red_flower@1`、苹果；跳过可选的未注册物品和缺失 tag，拒绝同 ID 的其它被测 metadata。 | 用真实创意图鉴开页，渲染 Food 槽并从 Forge `RenderTooltipEvent.PostText` 采集两种物品。 |
| 加入上层包并执行 `/reload` | 复用已生成的蜂实体。上层 `replace:true` 只接受橙色郁金香 `red_flower@5`、金粒；下层仍在磁盘但不再匹配。Skeleton 通过内置 `#minecraft:flowers` 接受 `#minecraft:small_flowers` 替换引入的黏土球，拒绝先前的小花并仍接受向日葵。夹具不提供 `flowers.json`，也不改 block tag。 | 重载后不离开 Breeding，Food 仍显示**旧**列表。点击 Overview → Breeding，不重开图鉴，Food 才显示替换列表。选择 Skeleton，轮询实际 tooltip，看到黏土球和向日葵，观察周期内不见被测的旧小花。 |
| 撤除两包再 `/reload` | 自定义 tag 不接受任何被测物品，Skeleton 恢复默认花卉。 | 重新进入相应的 Breeding 页，Skeleton 恢复蒲公英和虞美人，自定义页没有 Food tooltip。 |
| 带包退出，再登录空白世界 | 只重新加入上层包并验证仍匹配，然后退出、卸载并移除夹具包。在同一客户端 JVM 登录另一份无包的临时存档，自定义 tag 为空，Skeleton 恢复默认。 | 退出前重新进入 Breeding 可见替换列表，第二世界再验证两个 Food 槽。两次都等待实际断线并返回主菜单。 |

首轮还通过 Forge 物品注册表取得原始 FFD 的 `crimson_fungus` 和 `warped_fungus`，
两种对应的 Resourceful Bees 蜂实体各自用 `isBreedingItem` 接受自己的菌、拒绝另一个。所有服务器断言都调用
真实世界实体的 `isBreedingItem`；客户端断言只观察显示的物品，不调用客户端标签回退表或查阅
Food 列表字段。这里不验证实际消耗、远程专服或 26.3 实机。

## 构建和运行

### 当前 Forge 发布包验收

从仓库根目录按 [stock Forge / FFD 1.7.1 操作说明](../FFD171_STOCK_CLIENT.md)
选择 `bee-feed-world-tags`。使用官方原包 **1.7.1 / 9983436**、目标 reobf 发布包
和本仓的 Beepedia SRG 侧车；不要沿用下面旧基线的启动器或镜像路径。

### 历史构建和运行命令（FFD 1.7.0，不作当前指引）

在包含本测试提交的独立 checkout 根目录执行。使用 Java 8、Forge `14.23.5.2859`、
原版 FFD 文件 `9963505` 和本机已缓存的 Forge 依赖。沿用现有 Beepedia SRG init、
私有桌面启动器和已验证的依赖镜像（可调整这些路径）。用目标生产提交构建；也可将
`--port-jar` 指向该提交已构建的 reobf 发布包。`$scratch` 是 checkout 外的工作目录。

```powershell
$work = 'D:\codex\2026-12-01\qi-wa\work'
$scratch = Join-Path $work 'rb12-bee-feed-world-tags-smoke-20261205'
$mirror = Join-Path $work 'rb12-breeder-zero-jei-20261205'
$harness = Join-Path $work 'ffd17-beepedia-overview-forge-20261204'
$env:JAVA_HOME = 'C:\Program Files\Java\jdk1.8.0_202'
$env:GRADLE_USER_HOME = Join-Path $work 'forge-gradle-home'
$buildHome = Join-Path $scratch 'build-home'
$buildTmp = Join-Path $scratch 'build-tmp'
New-Item -ItemType Directory -Path $buildHome,$buildTmp -Force | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8 -Duser.home=$buildHome -Djava.io.tmpdir=$buildTmp -Djava.net.useSystemProxies=false -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1 -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1"

# baseline-build 用于基线；验收生产包时换一个构建目录，避免覆盖基线产物。
$out = Join-Path $scratch 'baseline-build'
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=2 `
  '-Dorg.gradle.jvmargs=' '-Dnet.minecraftforge.gradle.test_certs=false' "-Drb.mirror=$mirror\maven-mirror" `
  -I "$mirror\verified-dependencies.init.gradle" -I "$harness\beepedia-release.init.gradle" `
  --project-cache-dir "$out-cache" "-PportWorkDir=$out" -PbeepediaSmoke `
  verifyFfdMapping jar reobfJar beepediaLocalSrgProbeJar
if ($LASTEXITCODE -ne 0) { throw 'Forge release/probe build failed' }

python -B src/smoke/fixtures/bee-feed-world-tags/run-client-release.py `
  --java "$env:JAVA_HOME\bin\java.exe" --gradle-home "$env:GRADLE_USER_HOME" `
  --installer "$work\forge-1.12.2-14.23.5.2859-installer.jar" `
  --port-jar "$out\build\libs\resourcefulbees-1.12.2-0.1.0-dev.jar" `
  --ffd-jar "$work\ffd-9963505-input\official-9963505.jar" `
  --probe-jar "$out\build\beepedia-smoke-probe\srg\beepedia-smoke.jar" `
  --private-launcher "$harness\private-desktop.py" --scratch "$scratch\baseline-run2"
```

通过：启动器退出 `0`、`client/coal-smoke-result.txt` 为 `PASS`，且
`verified-results.json` 中 `passed: true`、无 `MISMATCH`、无残留夹具包。
`client.log` 和 `client/world-feed-*.png` 保留各阶段证据，结果 JSON 含发布 JAR、
探针 JAR 和截图 SHA-256，测试存档仅保留在该私有目录中。

基线 `e911cfd`：编译及 SRG 打包成功，真实客户端完成三次 `/reload`、两次断线和撤包，
但启动器退出 `1`（JVM 正常退出 `0`）。共 10 项语义不符：自定义 tag 在服务器不匹配、
在客户端无 tooltip；Skeleton 仍列出原小花，不接受黏土球。无包的恢复对照、两个 FFD 菌的
正向及交叉反向断言、断线清理均成功。基线原始记录在 `$scratch\baseline-run1\verified-results.json`。
