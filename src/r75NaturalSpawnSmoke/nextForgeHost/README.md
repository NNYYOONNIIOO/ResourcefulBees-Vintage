# R75 下一框 · Forge 宿主适配

本目录是 [`next_host.py`](../next_host.py) 的 Forge 平台模块，不是独立 launcher。它**不占槽、不启动 JVM、不杀进程、不清理现场、不发布回执**。主窗按[冻结合同](../NEXT_FRAME.md)核定整框注册、顺序、一次性 claim、真实子进程和 300 秒时限；只有主窗可以复用 `D:\codex\2026-12-01\qi-wa\work\forge-validation\run\rb-active-instance`。

## 接缝与离线预检

- `add_arguments(parser)` 提供必需的 `--java`、`--gradle-home`、`--port-jar`、`--ffd-jar`、`--probe-jar`。主窗先从完整注册生成 `req`；`prepare(args, req)` 按 `req.frame_sha256` 只选已冻结的框，复算严格 Forge 请求、核对登记的 RB/probe SHA，并核对 Java `NextRequest.class` 实际声明的固定 SHA 与设计命名空间，不信任文件名或常量池里未使用的 SHA 文本。不自报 pin，不启动 `java -version`、Gradle 或网络解析。`summary(prepared)` 是可归档的输入身份清单。
- 固定 **Forge 14.23.5.2859 / Windows x64 Java 8u202 / 官方 FFD 1.7.1（Curse `9983436`）**，不支持 FFD 1.7.0。检查同一 JDK 的 executable、release、JVM DLL、Java DLL、JVM 配置。FFD 除固定原包 SHA 外核对版本、mcmod 和幽匿催化体资源；Port 查生产 core plugin、mod 元数据和 SRG 实体调用；probe 查 `nextforge` 独立 Java 8 SRG sidecar，不接受旧包、MCP 或外来 agent。
- 使用 [`run-release.py`](../../sculkSmoke/run-release.py) 相同的 stock cache 布局及定位器：探针第一项，后接 Forge universal、原版 `server.jar` 和 Forge 原 manifest 的 **22 个库，原顺序**。Forge/原版用固定 SHA-256，库用原 Forge 安装清单 SHA-1，并把所读实际 SHA-256 冻结在 `Prepared`；拒绝 Forge manifest 可能自动加载的额外旁置 `libraries/` 或 server JAR。`mods/` 不在 JVM 显式 classpath。所有输入都须是槽外普通本机文件，不能是重解析点。

主窗冻结实际 Port 和两侧新 probe 后，下面是独立框**不占槽**的预检例子（`$registrationSha`、`$port` 必须取主窗刚核定的资料）：

```powershell
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$ffd = "$v\inputs\maven\curse\maven\farmers-future-delight-1637097\9983436\farmers-future-delight-1637097-9983436.jar"
$probe = "$v\inputs\r75-bootstrap-followup\rb-r75-next-forge.jar"
python -B "$s\next_host.py" check --frame bootstrap-followup --lane s01-forge --registration-sha256 $registrationSha `
    --java 'C:\Program Files\Java\jdk1.8.0_202\bin\java.exe' --gradle-home "$env:USERPROFILE\.gradle" `
    --port-jar $port --ffd-jar $ffd --probe-jar $probe
```

`s02-forge` 使用同一组绝对路径和注册 SHA，替换 `--lane` 即可。`--probe-jar` 接受不同目录的同名冻结 JAR；只有宿主暂存的文件名是 ABI 的固定项。预检不重试、不重开旧 `FAILED` 框。

## 暂存和退出后审计

`stage(slot, prepared, req, request_raw, request_sha, run_id)` 要求主窗已持**唯一、空**的槽。重新验源文件，独占复制阶段 JAR、原始 `request.json` 与 console-only Log4j 配置。无硬链接到源；JAR 路径和 Java ABI 遵循[新 Forge 负载](../nextForge/README.md)。`cwd` 和 `raw_dir` 都是槽内 `profile/`；`log` 是尚不存在的槽根 `jvm.log`。可执行项直接是 Java；`--gameDir` 使用同一个 profile，传 `-Drb.r75.next.requestSha=` 和 `-Drb.r75.next.run=`。`env` 从最小白名单重建，临时目录、home 和 appdata 只指向该槽，不继承 JVM 注入环境或外部 PATH。`fresh_save: true` 是 **Popen 前** `req['scout_save']` 不存在的报告，并非完成态；暂存不预建存档、日志或 raw artifact。任何失败留原槽，不自行清理。

`verify(prepared, staged, req, run_id, pid, raw, replay)` 只在真实 JVM 已正常退出 0、主窗跑过 `next_frame.replay_lane()` 后调用。再次核对 argv、环境、目录身份、原输入与暂存内容的前后指纹、原始 `terrain.json` / `source.json` / 合流 `jvm.log`，并把 PID 与两个原生标记绑定。取公共 replay 的 **`candidate_count`**，只从实际读完的前缀重算区块与 Anvil region，不按整框预算放行。

存档树只允许精确 `req['scout_save']` 中的 stock scaffolding（`data/`、`data/functions/`、`data/advancements/`、`region/`、`playerdata/`、`structures/`）、新的正值 8 字节大端 `session.lock`，以及已读区块所在 region 的 **8192 字节全零** lookup header。拒绝任何 `level.dat`、非空 region 内容、未读 region、维度、玩家资料、重解析项和槽内其他存档或标准服务端启动痕迹。`session.lock` 缺失或不符，不能以预检时的空槽代签。返回一个可交给公共宿主归档的 `forge-audit.json`：canonical JSON，含前后绑定的摘要、原件哈希和可无损还原的 8 字节 lock 十六进制，不归档或复用世界目录。

## 离线测试

```powershell
python -B -m unittest discover -s "$s\nextForgeHost" -p test_platform_forge.py -v
```

15 项夹具用非游戏的合成 ZIP、类字段、存档头和 raw 数据校验边界。仅在 `D:\codex\2026-12-01\qi-wa\work\forge-validation\tmp\r75-bootstrap-forge` 写小型合成文件并回收；不触真实槽或系统临时目录。另用实际 Forge 2859 缓存（24 项）、Java 8u202、FFD 1.7.1、R79 SRG Port 与冻结的修正版检查了 `s01-forge`、`s02-forge`。旧探针仍可通过旧框结构预检；给任一框传入另一框的真实 JAR，即使登记该 JAR 的真实 SHA，也会因固定 Java 框 SHA 不符拒绝。这里未写注册、启动游戏、取得真实地形或归档任何 lane。
