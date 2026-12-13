# Fixed 26.3 Bee Locator reference

Run from the isolated Forge checkout. This uses the baseline Resourceful Bees
2.0.1-alpha.1 JAR (SHA-256 `c644833733af27fe872ef9f7162b2c4730229103f8a1923d05b1322ed313faa7`),
Minecraft 26.3, NeoForge 26.3.0.46-beta, and JDK 25. The runner reads a
specific Git object from the existing cane harness, verifies the engine and
mod hashes, and compares the staged RB class/resource files against the JAR.
It starts an unpublished `GameTestServer` with an embedded mock player. It does
not start a dedicated server/client or write an EULA.

```powershell
$work = 'D:/codex/2026-12-01/qi-wa/work'
$args26 = @('--baseline', "$work/agent-rb26-baseline", '--harness', "$work/rb26-can-hydrate-cane-reference",
            '--java-home', 'D:/java25', '--work-root', $work)
python src/beeLocatorSmoke/reference/run.py @args26
python src/beeLocatorSmoke/reference/run.py @args26 --ocean-negative
```

The positive vector installs actual registry biomes into three GameTest
chunks: plains at the request origin, and windswept hills at offsets `(-1,-1)`
and `(-1,+1)`. No biome lookup or spawn settings are stubbed. Before the
first sample the player is moved to the south-west chunk and from Y=81 to
Y=100. The Emerald Bee search binds the **north-west** chunk center at Y=100:
the origin X/Z are fixed, the Y is live, and this tie follows the north edge
first. The fixture invokes the item server entry point in place of a real
network connection; the worker advances on the normal level post-ticks.

The test checks rejected bad/empty slots, duplicate suppression, prior data
while pending, persistence vs network codecs, success/cooldown and refusal
while cooling down, offhand/creative bypass, removal/cancellation/slot reuse,
and both loaded recipes. No fixture bee is spawned for a lookup. The creative
Zombee lookup succeeds at brightness 15 despite its natural spawn light
predicate. To test exhaustion without waiting 39,602 world ticks, the probe
explicitly advances the production worker twice with a range of 1. A miss
clears the old binding and applies the same 3,000-tick survival cooldown
(duration from `BeeLocatorWorker.applyCooldown`). Source range 100 includes
radius 99: 39,601 samples plus the exhaustion tick.

Two fixed-version defects are reproducible here:

- Replacing only the origin biome with the real ocean biome crashes the
  locator worker (`null` category followed by `.unwrap()`). The negative run
  succeeds as a *probe* only if that exact path crashes. A missing spawn
  category is treated as no matches in the Forge port, not as a server crash.
- Invoking the same request with the fixed screen's offhand formula
  (`containerSize - 1`, 42 here) does not start the offhand search. Explicitly
  using the modern inventory's real offhand slot (40) works. The Forge port
  uses the real legacy offhand slot. Moving a locator out of the indexed slot
  also leaves a transient marker on the detached stack in the fixed version;
  it does not survive a save.

Both `resourcefulbees:bee_locator` and `resourcefulbees:crafting/bee_locator`
exist in the pinned JAR and in the live recipe manager. The latter requires
four *captured* jars (an empty jar fails), wax and a compass. The other uses an
end rod, iron, a compass and a comparator. This fixture does not exercise a
rendered screen, real player connection, or a full-radius miss.

## Candidate domains

The positive probe now snapshots [the biome and bee domains](locator-domains.tsv)
from the live built-in preset registry. It reads six presets (Normal, Large
Biomes, Amplified, Single Biome Surface, Flat, and Debug) across the three
dimensions, then verifies the same projection against the actual pinned
`DimensionalBeeHolder` updater in the three loaded GameTest dimensions. The
probe invokes that updater directly because the embedded mock is not a login.
IDs are sorted as in the locator screen; the runner requires an exact LF TSV
match (21 rows).

Normal/Large Biomes/Amplified Overworld: 56 possible biomes and 18 bees. The
other three Overworld presets in this test select Plains: one biome and ten
bees. Standard Nether/End: five possible biomes each, with five and one bees,
respectively; the GameTest flat-all-dimensions Nether/End instead report one
biome each and three/one bees. This is the generator's declared population
set, not a seed scan or a direct check that the search radius reaches a
particular biome. No custom data pack, extra mod or changed rare-bee settings
were staged in this measurement.

Main integration receipt: `D:/codex/2026-12-01/qi-wa/work/locator-domains-main-01/rb26-bee-locator-ardj4at2/verified-results.json`.
