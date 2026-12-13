# Bee scale and Icy transparency on a stock Forge framebuffer

The 26.3 [root-scale probe](../reference/README.md) runs the actual renderer
through default submission. Its fixed Icy root transforms are 0.75 (adult)
and 0.28125 (baby) on each axis; the baby/adult size ratio is 0.375. Coal's
unit-size control has a ratio of 0.5. The baby factor is `0.5 * size * size`,
not `0.5 * size`.

The pinned `CustomBeeRenderer#getRenderType` uses `RenderTypes.entityTranslucent`
for the visible base mesh. The fixed client JAR's `RenderPipelines.ENTITY_TRANSLUCENT`
uses an alpha cutout of 0.1 and `BlendFunction.TRANSLUCENT`: `SRC_ALPHA` /
`ONE_MINUS_SRC_ALPHA` for color, `ONE` / `ONE_MINUS_SRC_ALPHA` for alpha.
The 64×64 Icy texture has 375 texels at alpha 190 and other partial alpha
values; Coal's alpha is binary. The package check compares both textures to
the archived copies byte-for-byte. No replacement PNG or newly registered content
is involved.

## Reproduce on Windows

Use the [maintained single-slot commands below](#主窗实机仅在单槽空闲且正式-r80-包已固定时) from the port repository: Java 8u202, Forge `14.23.5.2859`, and the original official Farmer’s Future Delight **1.7.1 / 9983436**. For only the base renderer comparison, omit `--colored-layer --layer-data`; keep the same frozen release input, single game slot and private-desktop launcher. The historical receipts below retain their own release inputs.

The release client starts a fresh integrated flat world. Fixtures are real
registered bees attached to the client world for rendering only, never spawned
or added to the save. It calls the registered `RenderResourcefulBee.doRender`
with the actual model and texture manager. Each of the four age/species pairs
renders into a 512×512 OpenGL framebuffer against both dark and light gray,
at the same pose, angle and orthographic projection. Lighting is held out of the
comparison. Width and height use the union silhouette of both images rather than
one background color. A clear pixel transmits 100% of the background change;
an opaque texel transmits none. Intermediate RGB changes detect real blending,
and the expected ~51/200 background difference detects alpha-190 texels. A
second check holds the incoming GL state to either enabled or disabled blending,
with a known blend function, and tests that drawing the isolated base mesh gives
it back unchanged. It does not validate other entities or Resourceful Bees overlays.

`verified-results.json` stores SHA-256s, eight PNG paths, width/height ratios,
transmission counts, and failing assertions if capture succeeded but verification
failed. Compare the same probe with the previous mod-only JAR by changing only
`--port-jar` and `--scratch`. The input save, source dependency, libraries and
real desktop are not changed. No normal dedicated server or EULA is involved.

This does not claim identical 26.3 frame pixels: the modern proof is the root
matrix and blend pipeline contract; the legacy proof is a rendered Forge frame.
The modern OIT/sorting path, world lighting, custom packs, overlay compositing,
and the complete visual behavior of other bee types remain separate checks.

## Confirmed comparison

| Probe case | Previous mod-only JAR (`2163dba6`) | Corrected Forge release |
| --- | --- | --- |
| Icy adult silhouette | 165×136 | 165×136 |
| Icy baby silhouette | 82×67 | 62×51 (ratios 0.37576 / 0.37500) |
| Icy transmitted pixels (adult / baby) | 0 / 0 | 4,677 / 632 |
| Icy pixels consistent with alpha 190 (adult / baby) | 0 / 0 | 3,094 / 410 |
| Coal (opaque control) | 204×229 adult, 102×114 baby | The same dimensions and four byte-identical frame PNGs |

The baseline client exited normally but failed all three Icy assertions; the
corrected client passed with the same separately remapped probe and FFD JAR.
See the [baseline receipt](D:/codex/2026-12-01/qi-wa/work/bee-render-forge-mod-only-01/baseline-lightmap-fixed/verified-results.json)
and [corrected receipt](D:/codex/2026-12-01/qi-wa/work/bee-render-forge-mod-only-01/candidate-lightmap-fixed/verified-results.json).

## Opt in to the Dragon Bee glow regression

For existing release JARs the build above only needs the `beeRenderSrgProbeJar`
and `verifyFfdMapping` tasks. Add `--dragon-glow` to the same `run-release.py`
command. Use the same probe, stock Forge and FFD inputs for both runs, and change
only `--port-jar` and the fresh external `--scratch` directory. The known failing
`fcde629` mod-only release has SHA-256
`5ef46ac3c3109eed5073d2aa93ae8016865468838f0c9f3d0848e910054d2216`.

The original eight Icy/Coal captures and their checks still run. The extra
check compares the release's Dragon glow mask byte-for-byte with the archived
PNG, then draws **only** the GLOW layer from the registered adult Dragon
renderer (no base mesh or nectar). All three frames use the same pose, gray
background and FBO. The caller enables the actual lightmap texture unit and
binds an opaque white or black test texel; the third control also enables
stock fixed-function item lighting, with the white texel. The layer must produce the same visible
purple mask in all three controls. The probe also verifies no writes to the
cleared depth buffer, and probes caller lighting, lightmap (enable, binding and
brightness coordinates), alpha-test, depth and blend state immediately before/after
the real layer call.

With `--dragon-glow`, `verified-results.json` adds a `dragon_glow` section with
three additional PNGs and per-control metrics. A regression returns nonzero but
still produces the receipt (`status: FAIL`, `jvm_exit: 0`) and all three PNGs.
A setup/client failure does not produce that completed receipt. This is an
isolated fixed-function draw test, not a comparison of 26.3 world/composite
frame pixels.

In the stock Forge 2859 run, `fcde629` rendered all three frames but changed
2,786 pixels in each lighting comparison and leaked blend state. The candidate
`bd2d49d9` produced three byte-identical PNGs (2,786 purple pixels per frame),
no depth writes and no observed state changes. The eight existing Icy/Coal PNGs
were byte-identical across both runs and the prior corrected render receipt.

## Opt in to the ordinary color layer regression

Add `--colored-layer` to `run-release.py`, with `--dragon-glow` to repeat the
older glow tests in the same client. The separate probe exercises the real
registered Coal nectar layer and isolated codec fixtures. It never replaces the
Coal data on disk or adds an item, block or texture to the release. It uses the
same stock Forge, official FFD, framebuffer and reobfuscated probe JAR for the
baseline and candidate. The 26.3 reference and its exact shader/vertex inputs are
recorded in the [ordinary layer reference](../reference/README.md#ordinary-color-layer-reference).

- With and without nectar, measure actual color and depth coverage. The same
  wet mask must react to a dark lightmap and to Forge's real hurt overlay path.
- With the original Icy normal and angry images both present, the selected
  ordinary overlay must give the same pixels in calm and angry states. This
  does **not** change the base renderer's separate angry texture selection.
- Feed deliberately incompatible caller alpha/depth/blend/cull state. The
  resulting frame must match the ordinary wet frame and all sampled incoming
  settings must be restored. Unrelated renders still get their own textures.
- Supply isolated texture samples with alpha 25 and 26 out of 255. The first
  writes neither color nor depth, the second writes both. These textures are
  transient GPU fixtures, not Resourceful Bees assets. The legacy alpha test
  needs a strict comparison at 25/255; a naive `GEQUAL 0.1` allowed alpha 25 on
  the tested fixed-function driver.

An off-screen comparison cannot establish identical whole frames across two
generations of lighting and translucent sorting. This checks the classic
ordinary pass; device compatibility, optional modern OIT, full scene lighting,
outline/invisibility and the enchanted bone pass need separate validation.

The previous `6d2591e` release exits normally but fails the raster contract:
no ordinary depth writes, no hurt tint, different calm/angry overlay images,
and leaked caller blend state. The candidate has **5,644 color/depth samples**
on the stock wet fixture and none on the dry fixture. All 5,644 are darkened by
the black lightmap and red-shifted by the hurt path in the corresponding tests.
The paired calm/angry PNGs are identical; alpha 25 writes nothing and alpha 26
writes 36,824 color/depth samples in the test fixture. No probed GL state leaks.
All eight prior Icy/Coal frame PNGs and three Dragon glow PNGs are unchanged.

[Failing baseline](D:/codex/2026-12-01/qi-wa/work/bee-colored-forge-main-01/baseline-01/verified-results.json)
· [Passing candidate](D:/codex/2026-12-01/qi-wa/work/bee-colored-forge-main-01/candidate-02/verified-results.json).


## ENCHANTED crystal replacement

Add `--enchanted` to the same release runner command. Build
`beeRenderSrgProbeJar` once and use **the same probe JAR** (same SHA-256 in the
receipts) for baseline `2c0f9bd` and the candidate. Use different `--scratch`
directories and change `--port-jar` for the candidate. This option works
alone or with `--colored-layer` and `--dragon-glow`.

- The registered Diamond, Emerald, Lapis and Redstone renderers must draw
  visible crystals and write depth when their base atlases are transparent
  and the bees are dry. Registered Coal is a negative control with the same
  treatment. The runner verifies the four shipped glint substrates against
  their archived bytes. An `EQUAL` overlay relying on prior base depth is
  expected to fail this gate even if the normal whole bee looks plausible.
- On the same registered Diamond renderer, swapping the authored atlas
  changes the crystal color but not depth. Black and white fills of the
  existing 1.12.2 glint sampler remove time from the paired color comparisons
  and require a real glint contribution. Matched pixels check the RGB
  transfer for a 64/255 lightmap, the hurt overlay, and the exact squared
  added term with both bright and dark lightmaps. With opaque base or nectar
  restored, the crystal pixels at matching depth must retain their own material.
- Compare adult and baby crystal coverage. Then use a temporary patterned
  `DynamicTexture` on the real texture manager: halving the material atlas
  width and height in separate cases must preserve sampled texels. The two
  cases catch UV corrections that ignore either axis. The probes do not
  edit an on-disk resource pack or add fixtures to the production JAR.
- An alpha-zero substrate is tested against two clear colors with caller
  blending enabled and a high fixed-function alpha reference. A second,
  opaque draw of the real crystal model translated directly behind it must
  be occluded. The rear-alone control proves it covers those same pixels.
- Custom decoded Diamond descriptors exercise an existing `_angry` texture
  pair and compare white/no-pollen against black/pollen/pulsed variants both
  dry and wet. The comparisons require visible, matching color and depth,
  not just two blank frames. The actual Coal renderer, drawn immediately
  after Diamond without resetting raster/sampler/program state, must still
  match the Coal-only control.

The 28 PNGs, pixel/depth measurements, and caller GL-state deltas are recorded
under `enchanted` in `verified-results.json`. A completed raster with a contract
mismatch produces a `FAIL` receipt and nonzero runner exit. The probe only
changes test-process texture state, restores the original images, and carries
no assets. It does not assert a particular pass count, private renderer
structure, exact glint-clock phase, 26.3 GPU pixels, arbitrary bone hierarchies
or world/outline ordering.

## R79 / R80：同槽补验非法层回退与实际绘制顺序

使用现有 `run-release.py`，额外加 `--colored-layer --layer-data`。只在这个模式下，宿主从 Coal 的归档定义生成五份测试 JSON，启动前放进单槽的 `client/config/resourcefulbees/bees`。它们走正常的自定义蜂注册；测量使用各自**已注册**的实体和 `RenderResourcefulBee.doRender`，不反射构造替代 renderer、不改正式包或原 Coal 定义。叠层唯一新增输入是探针运行时注册的 128/255 alpha 白色掩模，不打包 PNG。

| 控制 | 必须观察到 |
| --- | --- |
| `r79-stock-dry` / `r79-invalid` | 原 Coal 无蜜时底纹可见；合法层夹住非法 `isPollen: "true"` 的自定义蜂仍能注册、解码和 renderer 都没有叠层，底纹 PNG 与原 Coal 完全一致。 |
| `r80-prededup` / `r80-duplicate` | 手工预去重的 `[红, 绿]` 与 `[红, 绿, 等价的数字红]` 都实际提交红、绿两个 renderer pass，PNG 完全一致；预去重图与无叠层底纹至少相差 100 像素。 |
| `r80-reversed` / `r80-alpha-distinct` | `[绿, 红]` 和 `[红, 绿, 同 RGB 但不同 alpha 的红]` 分别实际提交 2 和 3 个 pass，与正向预去重图各至少相差 100 像素。验证真实绘制对顺序和额外 pass 敏感，不声称颜色 alpha 会改变运行时着色。 |

### 离线编译（不启动游戏）

```powershell
$r = 'D:/codex/2026-12-01/qi-wa/outputs/ResourcefulBees-1.12.2'
$v = 'D:/codex/2026-12-01/qi-wa/work/forge-validation'
& "$r/src/beeRenderSmoke/forge/build-layer-data.ps1" -ValidationRoot $v
```

JDK 8u202、只读的 Forge 2859 MCP 映射、冻结 R77 renderer ABI、SpecialSource 和官方 FFD **1.7.1 / 9983436**。输出只写到 `"$v/tmp/r80-layer-live/build"`，要求该目录中没有旧 `classes`。下方用的是 **`build/` 内最终侧车**，不是它上一级的初编文件。`javac`、SRG 重混淆及 `javap` 的实体查找、renderer 查找、`doRender` 和纹理调用标记均已通过；[离线输入及回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/tmp/r80-layer-live)还包括 Python 宿主判定回归，以及五个确切配置用 `BundledDefaults.loadStartup` 的解码对照（R79 的重复样本 3 层，R80 2 层，alpha 差异样本均为 3 层）。这些都不是 Forge 注册或 GPU 通过的回执。

### 主窗实机（仅在单槽空闲且正式 R80 包已固定时）

```powershell
$probe = "$v/tmp/r80-layer-live/build/bee-render-probe-r80-srg.jar"
$expected = '1170a86cac9c7ae63f8a4ee768bba84d303897bad7a2c99733377a7cc956cba1'
if ((Get-FileHash -LiteralPath $probe -Algorithm SHA256).Hash -ine $expected) { throw 'R80 sidecar hash mismatch' }
# $candidate 必须指向主窗已经核对 SHA 的正式 R80 SRG 包，不是离线编译使用的 R77。
python -B "$r/src/beeRenderSmoke/forge/run-release.py" `
  --java 'C:/Program Files/Java/jdk1.8.0_202/bin/java.exe' --gradle-home 'C:/Users/wubid/.gradle' `
  --installer "$v/inputs/forge-installer.jar" --port-jar $candidate `
  --ffd-jar "$v/inputs/maven/curse/maven/farmers-future-delight-1637097/9983436/farmers-future-delight-1637097-9983436.jar" `
  --probe-jar $probe --private-launcher "$r/src/smoke/tools/win_private_desktop.py" `
  --scratch "$v/run/rb-active-instance" --colored-layer --layer-data
```

同一次运行保留原来的普通彩色层检查。完成后归档 `verified-results.json`（`layer_data` 节）、`input-sha256.json`、`client/layer-data-observations.tsv`、`client/layer-data-frames`、五份测试 JSON 和日志，再在确认 JVM 已退出后回收单槽。未完成捕获不能用离线回执补签；不涉及专服、JEI 或其余图层效果。

### 2026-12-09：已签收 Forge 客户端

以冻结的 R80 正式 SRG、Java 8u202、Forge 2859、官方 FFD **1.7.1 / 9983436** 执行上述命令。五只自定义蜂经正常同步注册，真实固定功能 GPU 的六个控制通过，原有彩层和底模控制也通过；独立冷复核全部 23 帧与输入 SHA：[PASS 回执](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r80-bee-layer-data-ffd171-01/verified-results.json) SHA-256 `aea6ddaf908b698c837ca9001ca62d4b4bd9b5c14d3e78059fe0aa6d1b1ac6a0`，[PASS_REPLAY 清单](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r80-bee-layer-data-ffd171-01/archive-replay.json) SHA-256 `5a16b6036e8af158ad51168079490ad671e0c10f7bd8f1e56df7a01ca4dbc9a1`。

- [坏层后的底纹](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r80-bee-layer-data-ffd171-01/client/layer-data-frames/r79-invalid.png)仍可画出 29,763 个覆盖像素：0 个实际图层，与无蜜煤蜂底纹 PNG 字节一致。
- [重复写法](D:/codex/2026-12-01/qi-wa/work/forge-validation/receipts/r80-bee-layer-data-ffd171-01/client/layer-data-frames/r80-duplicate.png)只画红、绿两遍，与手工去重样本 PNG 字节一致；反序或同 RGB 但 alpha 值不同的第三层，各与预去重图有 36,824 个实测不同像素。这验证首现顺序影响输出、不误合并不同层，不代表 RGBA 的 alpha 被 1.12 渲染器用于着色。

退出码 `0`；确认私有桌面 child PID `36404` 已结束，37 份证据逐字节归档。运行槽下没有残留进程，但目录递归删除被当前工具策略拒绝，未绕过；保留的只有这一个约 60 MiB 的现有 `D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance`，可安全手动删除。并非专服、JEI、世界自然行为或两代引擎全景像素验证。
