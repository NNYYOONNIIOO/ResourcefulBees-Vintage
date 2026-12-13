# R75 新野蜂框：26.3 参考端宿主适配

本模块只供共享 `next_host.py` 使用：它不领槽、不调度、不写回执、不回收世界，也没有独立运行游戏的 CLI。离线检查只读固定本地缓存。正常的生地侦察和退出审计仍待共享宿主执行；不把离线夹具算作现场证据。

## 共享宿主接缝

- 模块：`nextReferenceHost.platform_reference`。`--reference-java-home` 固定 `D:\java25`，`--reference-client-jar` 固定 `D:\curseforge\minecraft\Install\versions\26.3\26.3.jar`。`--reference-probe-jar` 省略时由 `req.frame_sha256` 选路径：`next` 仍默认验证目录的 `tools\rb-r75-next-reference.jar`，也接受 `inputs` 下同 basename 的已固定副本；`bootstrap-followup` **只**接受 `inputs\r75-bootstrap-followup\rb-r75-next-reference.jar` 的 canonical 路径。两框都逐字节核验嵌入的冻结原件，并匹配 registration/request 的整包 SHA；绝不互相回退。无下载或重新生成现代构建。
- `prepare(args, req)` 按请求的 frame SHA 确定固定设计，重建整份请求并核验 probe，随后按原始 ModDev preflight 检查固定 Java、官方 26.3 客户端和缓存闭包。再独立测量 `rb/olympus/patched/neoforge` 的真实制品 SHA，并把 **767 类目录条目 / 1,852 资源目录条目** 逐字节对照 canonical RB JAR；仅允许其已登记的三个封装专用条目不展开。该 JAR **不**上运行 classpath；`fml.modFolders` 中的两个目录才是运行输入，运行时分别要求原生 `rb_classes` / `rb_resources` 指向它们。`summary(prepared)` 仅供检查模式显示，不代表运行授权。
- `stage(slot, prepared, req, request_raw, request_sha, run_id)` 只接受已由共享宿主持有的 canonical 空槽 `D:\codex\2026-12-01\qi-wa\work\forge-validation\run\rb-active-instance`。以排他创建写入 `java.args`、`spec.json`、`game/options.txt`、`game/request.json`、`game/mods/rb-r75-next-reference.jar`，只建 `game/mods`、`home`、`tmp`。不建 `saves`、世界、旧 sidecar guard 或预置日志。原生 ABI 是 `game/request.json` 原字节及 Java main 之前的 `-Drb.r75.next.requestSha=…`、`-Drb.r75.next.run=…`，没有第三个探针属性，不传 `--quickPlay`。返回 `argv`（真实 `java.exe @java.args`）、`cwd=raw_dir=slot/game`、`env` 和尚不存在的 `log=slot/jvm.log`。`TEMP/TMP/TMPDIR`、用户配置与 LWJGL 提取路径都归槽；不继承宿主 Java/网络选项或用户 `PATH`。
- 参考端是 **客户端**，探针要等真实 `TitleScreen` 且无 overlay；需要可用的 Windows OpenGL/GLFW 窗口，不能用 headless 替代。沿用旧 compact `854×480` 与私有桌面机制。共享宿主必须调用 `spawn(staged, log_stream)`，而不是对 `argv` 直接 `Popen`：它复用已固定 launcher 的 Win32 原语，以 `CreateProcessW` 在另一个不切换输入的桌面创建 **真实 Java 直系子进程**。只继承原始合流 stdout/stderr 的句柄及 NUL stdin；私有桌面不是观察者窗口。返回 `.pid`、`.wait(timeout=...)`、`.poll()`、`.kill()`，不读日志推算退出、不启第二层 Python 进程；正常关闭由真实进程句柄确认，超时由共享宿主控制。`spawn` 异常后真实 Java 退出不明时按共享规则留槽，不能据 Python 命令退出、进程名或日志末行当作已退出。

## 退出后审计

`verify(prepared, staged, req, run_id, pid, raw, replay)` 仅接已确认正常退出 0 的 Java 句柄与成功的共同重放。重新核对独立固定缓存、探针、暂存字节及文件身份；`options.txt` 可能被原版重写，归档的是启动前核验过的原字节。`runtime.json` 的 PID、活动模组、两个实际 seed、调用计数、两个 raw SHA、6 个真实来源路径都须吻合；同时检查两条共同日志标记来自该 PID。若产生 fatal 或崩溃报告，拒绝接受。

启动前 `saves` 不存在；退出后必须只有 `request.scout_save` 精确命名的目录和正常存档的非空 `level.dat`。目录必须普通、文件不能是硬链接或重解析点。只在共享槽读有限元数据（2048 项 / 深度 12 / 单文件 64 MiB / 总量 256 MiB），不读取或复制存档内容。现代零 holder 只覆盖采样，不覆盖 `Minecraft.stop()` 前后的原生初始化或写档；事后清单不证明写档时序。旧档与旧回执不打开。

共享宿主归档 7 件额外原字节：`reference-audit.json`、`reference-preflight.json`、`reference-runtime.json`、`reference-save-inventory.json`、`reference-java.args`、`reference-launch.json`、`reference-options.txt`。首件绑定同一请求、真实 PID/退出、私有桌面、暂存输入/共同原件/其余平台附件的 SHA-256。审计不是宿主签名，不能代替现场持槽、同一进程、fresh save 和正常退出的确认，也不证明自然出生或真人到达。

## 仅离线验证

```powershell
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke\nextReferenceHost'
python -B "$s\platform_reference.py" check-cache                    # 默认 next
python -B "$s\platform_reference.py" check-cache --frame bootstrap-followup
python -B -m unittest discover -s $s -p test_platform_reference.py -v
python -B "$s\check_private_desktop.py"
```

`check-cache` 不需要 probe 或 registration；它只审计固定缓存。另用两框真实 JAR、合成 registration SHA 离线调用了同一 `prepare()`，比较得出 26.3 启动计划、来源路径和 preflight 原字节完全一致；两框 preflight SHA-256 均为 `ad897fe9d4db3a6f58440b5e8aef5c3a6780176cff5f449290aceacecae62cf8`。16 项离线 Python 合同通过。主窗有正式登记后，使用以下只读检查（不启动或领槽）：

```powershell
$s = 'D:\codex\2026-12-01\qi-wa\outputs\ResourcefulBees-1.12.2\src\r75NaturalSpawnSmoke'
$v = 'D:\codex\2026-12-01\qi-wa\work\forge-validation'
$jar = "$v\inputs\r75-bootstrap-followup\rb-r75-next-reference.jar"
python -B "$s\next_host.py" check --frame bootstrap-followup --lane s01-reference --registration-sha256 $regSha --reference-probe-jar $jar
```

`check_private_desktop.py` 是额外的、显式运行的 Windows 真机冒烟：用生产 Win32 入口启动 `python -I -B -c`，核对从子进程本身读取的线程桌面、输入桌面、PID、两条合流记录、NUL stdin 和故意设置的退出码 `37`。它在验证目录已有的 `tmp` 中排他创建一份短日志；确认子进程退出后核验路径和文件身份并删除，退出不明则保留。实测通过，日志 484 字节并已删除。不启动 JVM、不占槽、不创建世界、不用系统临时目录。现代游戏 OpenGL 渲染、采样及退出仍未验证。
