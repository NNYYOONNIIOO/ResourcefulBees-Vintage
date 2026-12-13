# Resourceful Bees 26.3: reference root scale

This is a CPU-side rendering probe, not a game, GPU, hitbox, animation or alpha test. It uses the pinned Resourceful Bees 2.0.1-alpha.1 / Minecraft 26.3 / NeoForge 26.3.0.46-beta / GeckoLib 5.5.7 build and reuses the wing probe runner's SHA-256 pins and argument-file helper read-only.

The probe decodes the rendering sections for Coal, Dragon and Icy from the pinned mod JAR with `RenderData.SERIALIZER`, loads baked assets from that JAR, and constructs an actual `CustomBeeRenderer` for each. A minimal client-side `ResourcefulBee` fixture supplies the real synced adult/baby value and vanilla scale attribute. GeckoLib's own living-entity extractor populates `LivingEntityRenderState.scale` and `ageScale`; the stock renderer and model populate their data tickets. In the absence of a full world, the probe does not run the camera/shadow/light extraction; it supplies full-bright light and uses a real CPU `SubmitNodeStorage` without draining it to draw anything.

A read-only test Mixin captures the call arguments and the real `PoseStack` matrix immediately before and after `CustomBeeRenderer.scaleModelForRender`. It checks that GeckoLib's default render pass actually called the exact stock renderer instance through `submit`, not a direct invocation with chosen float arguments. It then checks that the model matrix captured for submission has the same X/Y/Z axis magnitudes. The caller passes width and height `1.0` for all 10 cases. The vanilla `scale` field is `1.0` for both ages; `ageScale` is `1.0` for adult and `0.5` for baby and is not another multiplier on this root path.

`scale-observations.tsv` is the raster runner fixture: `bee`, `adult`, and `baby` are the bee registry ID and the uniform factors on **each** of X/Y/Z for the two ages. For shipped defaults the adult factor is `s` and the baby factor is `0.5 × s × s`, consistent with the renderer calling its parent twice for babies. E.g. for Icy, `0.28125 / 0.75 = 0.375`, not `0.5`. The probe also decodes test-only Coal inputs `s=0.5` and `s=2.0` in memory; they are excluded from the shipped fixture, not registered as new bees, and not written to any game data.

## Reproduce

From this directory, with an unused path for `--scratch`:

```powershell
python .\run-reference.py `
  --baseline 'D:/codex/2026-12-01/qi-wa/work/agent-rb26-baseline' `
  --jdk 'D:/java25' `
  --scratch 'D:/codex/2026-12-01/qi-wa/work/rb26-render-scale-recheck'
```

`verified-results.json`, `scale-details.tsv`, and `java.log` in scratch preserve the measured inputs, both sets of axes, and the runtime version list. The run compares its measured `scale-observations.tsv` to the committed fixture. `--record` skips only this comparison and writes a candidate in scratch, never to the checkout. No Minecraft window, server, saves or EULA are started or created.

## Glow overlay contrast

The same run inspects the actual `CustomFeatureRenderer` geometry submissions of the stock renderer for the Dragon Bee and Coal Bee with zero and full packed light. Dragon submits one `geckolib:pipeline/emissive` pass at both levels; Coal has no such pass. That pipeline selects `core/entity` with `EMISSIVE`, `NO_CARDINAL_LIGHTING`, and `NO_OVERLAY`, no alpha cutout, translucent blending and no depth writes. The runner also verifies the lightmap and cardinal-light branches of those actual shader sources in the pinned Minecraft JAR. In this pipeline the packed light (including the glow layer's `pulseFrequency` value) does not modulate the texture color. `glow-details.tsv` and the shader hashes are in the [reference receipt](D:/codex/2026-12-01/qi-wa/work/rb26-bee-glow-reference-01/verified-results.json). This measures the stock submission and shader contract, not a modern GPU capture, invisibility/outline handling or whole-frame pixel equality.

## Ordinary color layer reference

The same pinned run submits the stock Coal Bee and an in-memory version of its
codec input with only the layer path changed to `icy/icy_bee`. Both normal and
`_angry` versions of that texture are present in the fixed JAR. The ordinary
layer uses the **authored** texture even when the state is angry; the vanilla
base-tint reset is sampled separately. A dry bee submits only the white base.
With nectar the overlay submits the same 312 vertices as the base, each tinted
with opaque `#494B3F`, and retains the supplied packed world light and the real
packed damage overlay computed from `hurtTime`.

The probe reads the actual classic `minecraft:pipeline/entity_translucent`
submission: no emissive override, `ALPHA_CUTOUT=0.1`, per-face lighting,
translucent blending, inclusive depth test and depth writes. The runner checks
that the pinned shader samples the color overlay and lightmap and uses front
versus back lighting. The normal graphics option leaves improved transparency
(OIT) disabled; this probe does not exercise that optional pipeline or perform
GPU drawing. The matching [Forge GPU probe](../forge/README.md) is separate.

Results: [receipt](D:/codex/2026-12-01/qi-wa/work/bee-colored-forge-main-01/neo-final/verified-results.json)
and [eight input permutations](D:/codex/2026-12-01/qi-wa/work/bee-colored-forge-main-01/neo-final/colored-details.tsv).
The modified codec input is never stored in a game profile or loaded as a
replacement for the actual Coal definition.

## Enchanted crystal material reference

The fixed build uses `ENCHANTED` for Diamond, Emerald, Lapis and Redstone,
each targeting the `crystals` bone. The separate pinned CPU probe measures 168
replacement vertices for each of the 16 calm/angry and dry/nectar combinations.
This is not the old Forge pass that draws normal crystals then adds a tinted
copy. The fixed renderer omits only the named bone's own cubes from the base
and full-model layers, leaves child visibility intact, and submits the selected
cubes separately under their animated parent transforms. Missing or empty
bones never fall back to a full-model overlay.

The explicit layer texture is the solid, lit substrate. It is not a mask and
never switches to its `_angry` file. The pass ignores the layer's color,
nectar gate and pulse. Base and layer mip-zero dimensions determine the UV
ratio per axis (all four stock ratios are 1). The ordinary texture keeps its
unscrolled UVs; only the additive highlight sampler scrolls. The fixed pass
culls back faces, writes depth, and does not cut out substrate alpha. Forge may
use the glint resource already in 1.12.2, not copy a newer vanilla texture.

[Pinned CPU and shader contract](D:/codex/2026-12-01/qi-wa/work/rb26-enchanted-layer-sidecar-01/CONTRACT.md)
· [hash-pinned inputs and results](D:/codex/2026-12-01/qi-wa/work/rb26-enchanted-layer-sidecar-01/verified-results.json).
The external fixture does not launch a GPU. The separate
[Forge replacement and occlusion regression](../forge/README.md#enchanted-crystal-replacement)
compares two stock Forge client runs and uses the existing 1.12.2 glint tile.
