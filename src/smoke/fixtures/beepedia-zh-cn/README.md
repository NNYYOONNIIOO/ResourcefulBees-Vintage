# R15 蜜蜂百科：简中动态文本复验

复用 `BeepediaBookChecks` 和 Coal smoke 的整合世界、真实创造版图鉴物品右键、搜索和点击。默认模式跑以下五个随附详情页。探针读客户端**实际加载**的 `zh_cn`，按注册 ID 找行并核对画面中的 ID；标题和能力行比较生产画面的字形与独立的简中文字面值，不调用被测翻译键来生成期望，也不接受仅前缀匹配。

| 详情 ID（`resourcefulbees:`） | 标题 | 能力行 |
| --- | --- | --- |
| `courier` | 信使 | 信使 |
| `sculk` | 幽匿 | 幽匿 |
| `rainbow` | 彩虹 | — |
| `catnip` | 猫薄荷 | — |
| `starry` | 星光 | — |

## 主窗：编译探针，不重建 R15 发布包

在原 checkout 根目录沿用主窗的 Java 8u202、已缓存 Forge 依赖和外部构建目录。给现有离线构建加 `-PbeepediaSmoke`、下列 init 和 `beepediaLocalSrgProbeJar` 任务；**不要加 `runClient`**（那是开发映射运行），也不需要 `jar`/`reobfJar`。

```powershell
$repo = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$b = "$v\port-build\build"
$r15 = "$v\tmp\rb-r15-advancement-baseline.jar" # 已核对的 R15 归档；不要改用滚动 build/libs
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$probe = "$b\beepedia-smoke-probe\srg\beepedia-smoke.jar"
.\gradlew.bat --offline --no-daemon --console=plain --max-workers=3 '-Dorg.gradle.jvmargs=' `
  '-Dnet.minecraftforge.gradle.test_certs=false' --project-cache-dir "$v\project-cache" `
  "-Drb.pinnedMaven=$v\inputs\maven" "-PportWorkDir=$v\port-build" -I "$v\use-verified-ffd.init.gradle" `
  -I "$repo\src\smoke\fixtures\beepedia-zh-cn\release.init.gradle" -PbeepediaSmoke verifyFfdMapping beepediaLocalSrgProbeJar
```

仅加载三个 mod JAR：`$r15`、原始 FFD `$ffd`、SRG `$probe`。验收前以 `Get-FileHash -Algorithm SHA256` 核对 R15 为 `4e99c05f626c23d150d7857f84a9a1360f14313ebc604fcf0cbbaabfd4038715`，FFD 1.7.1 / 9983436 为 `6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76`，并记录 probe SHA-256。若滚动目录的生产包已被替换，用原 R15 归档；不同 SHA 不记作 R15。

## 主窗：沿用唯一槽与私有桌面启动器

用专用 runner 复用现有 `run/rb-active-instance`；它调用 stock Forge 的 `organize`、共享槽管理和私有桌面启动器，固定 R15（默认）和官方 FFD 1.7.1。不要安装 JEI、额外资源包或替换宿主缓存。

```powershell
python -B "$repo\src\smoke\fixtures\beepedia-zh-cn\run-release.py" `
    --java 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --installer "$v\inputs\forge-installer.jar" --port-jar $r15 --ffd-jar $ffd --probe-jar $probe `
    --scratch "$v\run" --receipt-name beepedia-zh-cn-ffd171-recheck-1.json
```

通过须同时具备空白槽启动的私有桌面见证、JVM 退出 `0`、`coal-smoke-result.txt` 为 `PASS`、五条精确观察和五张 `1024×768` 截图。槽在退出确认且回执发布后才回收。复跑用未占用的回执名；若验证不同成品，给 `--expected-port-sha256` 指定真实散列，证据不会记成 R15。

## R20 真实客户端结果

[回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beepedia-zh-cn-ffd171-r20.json) SHA-256 `e94375b06c78f6786cabd347d27076ce1a1c7de743d2b682e24131bc31172b28`。R20 的 SRG 探针 SHA-256 `14e015193d7cda52583c3f11bcf5a8d7fed5a547994d4b2a15d6b0a0980b8b1c`。两项特质标题、两项能力名称和三种蜂蜜详情标题全部实拍通过，五张 PNG 和三份诊断的散列已复核，子 JVM 退出 0 并回收槽。此回执只覆盖这五页指定字段；同一截图可见页签和排序控件仍用英文，列为下一个本地化分片。

## 合并候选包的简中页签与排序验收

随主窗合批构建本轮候选发布 JAR 和 `beepediaLocalSrgProbeJar`。沿用上面的 `$repo`、`$v`、`$ffd` 和 `$probe`，将 `$candidate` 设为归档后的候选发布 JAR 的绝对路径，再用同一个私有槽运行。

```powershell
$candidateSha = (Get-FileHash -Algorithm SHA256 -LiteralPath $candidate).Hash.ToLowerInvariant()
python -B "$repo\src\smoke\fixtures\beepedia-zh-cn\run-release.py" `
    --java 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --installer "$v\inputs\forge-installer.jar" --port-jar $candidate --ffd-jar $ffd --probe-jar $probe `
    --scratch "$v\run" --expected-port-sha256 $candidateSha `
    --localized-shell --receipt-name beepedia-shell-ffd171-r1.json
```

探针先比对首页「蜜蜂」「蜂蜜」「特质」三个按钮及当前排序「按名称」的字形，再用 Tab、Enter 打开排序菜单，逐项比对「按名称」「按标识符」「按发现时间」。方向键和 Enter 选中「按标识符」后菜单保持打开，Esc 关菜单并留在图鉴中。随后执行原五页验收。runner 为此模式传入 `-Dresourcefulbees.smoke.beepediaZhCn=true` 和 `-Dresourcefulbees.smoke.beepediaZhCnShell=true`。

通过的回执包含 `localized_shell: true`、JVM 退出 `0` 和现有五张详情截图。页签与菜单的帧缓冲字形比较对应 `observations` 第一条记录，后接五页的观察和版本摘要。

```text
Shell PASS: tabs=蜜蜂/蜂蜜/特质 sort=按名称/按标识符/按发现时间 keyboard=PASS
```

复查英文布局、首页或简中概览及其发现时间提示时，沿用[侧栏与概览探针](../../../../docs/BEEPEDIA_1_12_2.md)。概览的日期计算可独立运行 `com.teamresourceful.resourcefulbees.client.BeeOverviewTimeTest`，缺失或越界时间在计算层保留 `N/A`，简中页面与对应提示框显示「暂无记录」。

## R24 简中客户端结果

Forge `14.23.5.2859` 与官方 FFD `1.7.1` 在 `1024×768` 通过三个页签、三种排序的真实字形和键盘切换。探针随后复验五个详情页。主窗核对五张截图、三份诊断和两次退出记录，在信使详情实拍确认页签、排序与能力行已显示简中。子 JVM 退出 `0`，同一运行槽已回收。[R24 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beepedia-zh-cn-ffd171-r24.json) · [信使画面](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beepedia-zh-cn-ffd171-r24-evidence/beepedia-zh-cn-courier.png)

R24 回执 SHA-256 `59ac03146a9bde64c2461121c04f047cf7aaccd2414a24c6d3120c354d634050`。生产 JAR SHA-256 `238eddce670deb7d66265383f41dc33ef7da6f942c3c7171ade8c2def78a991f`，SRG 探针 SHA-256 `f9b7a25ce2a60be2ad8d18e5446b36b86ac8a8f9c1f6a7bedb10052b4096ce33`。合批 582 项 JUnit 通过，并核对成品内的 5 份语言和 472 个视觉资源。

### R39：只验四种可选蜂的原始说明和署名

沿用 `beepediaLocalSrgProbeJar` 与唯一私有运行槽；给 runner 显式传入本次候选 `--expected-port-sha256` 和 `--lore`，使用新回执名，其余参数照上文。该模式打开真实创造图鉴，按注册 ID 搜索并点击四个概览，不重跑 R20/R24。每页比较完整简中说明的实际字形和原色，并复核金色作者名与灰色前缀；四页必须各有不同的 1024×768 原图。

| ID | 简中说明 | 保留署名 |
| --- | --- | --- |
| `abbee_bee` | 蹦蹦小兔。 | `absent-` |
| `kitten_bee` | 小小的猫咪蜜蜂，真可爱。 | `Dawn_Felstar` |
| `oreo_bee` | 一只美味的蜜蜂。 | `Epic_Oreo` |
| `starry_bee` | 去摘星星吧！ | `Lady Lexxie` |

[R39 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beepedia-lore-ffd171-r39.json) SHA-256 `cacac4f101bfebfc6f4b4c5001c604e4db0cfb0e634e04d5c8f2c1bf5bc67f29`。实际 JAR `0de4a884c31f3aac745228dca10fbcdd0d00f7cd3e4b4d50be9421aafb564838`，探针 `0d7c47116d852350a2a6c44677a81f60c6a0e2f8121bbae79adb6b893c609f12`；官方 FFD 1.7.1 `9983436`。主窗复核四图、三份诊断的哈希，JVM 退出 `0` 后槽已回收。[小猫蜂原图](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/beepedia-lore-ffd171-r39-evidence/beepedia-zh-cn-kitten_bee.png)。英语保留、自定义条目不改、结构化文本不替换由离线测试验证；本次只有简中客户端画面。


## R53 特质页的 13 个动态名称

同一单槽 runner 以 `--trait-labels` 替换其他模式，`--expected-port-sha256` 指向当次 SRG 候选包。真实创造版图鉴中按 ID 搜索七张特质页，并滚动到星光蜂光环；探针以硬编码预期和原版字形掩模识别主帧缓冲，而不是比对生产词条字符串。修补 `zh_cn` 的 14 个词条并保留英文和无词条自定义键的原有显示。资源包可覆写同一翻译键。

[主窗 R53 回执](../../../../../work/forge-validation/receipts/beepedia-trait-labels-ffd171-r53-01.json) SHA-256 `7065ee45d806b9612c85797b1fb2ecab5d2ab3f44eb41afa28d58ecb31286f87`。R53 发布包 `c46c324e3f75567a2bb817e17ffcca85d9d2f04f70378521b857ca22134fd982` 的八张 `1024 × 768` 帧通过点燃／爆炸／虚空伤害、七个伤害免疫、两个粒子和通用伤害光环共 13 个名称，私有子 JVM 退出 `0`。固定 26.3 的 Starry 数据以大写 `MAGIC` 声明源，原版 `ResourceKey` codec 拒绝并回退为 generic，强度仍为 V；使用合法 `minecraft:magic` 的自定义词条只做了 JUnit 静态验收。英文按原显示，未在此次实机重拍。
