# Terrain multiframe adapter contract: phase 1 only

**Frozen request bytes; implementation only. No live authorization.** Use both new platform folders, not the 81-tile or ring320 runners/receipts. The shared code cannot launch, stage or delete a slot. No observer or human plan is part of this phase.

## Inputs and separate write sets

- Shared owner: this file, `README.md`, `frame.json` + `frame.sha256`, `contract.py`, `java/rb/openworldloose/multiframe/FrameRequest.java`, and shared offline checks. Forge adapter owns only `terrainMultiFrame/forge/`; 26.3 adapter owns only `terrainMultiFrame/reference/`. Existing `reference/`, `terrainForge{,Ring}/`, `terrainReference{,Ring}/`, `windowNavigation/`, release, build and receipt files are **read-only** for reuse.
- The embedded resource is **`META-INF/rb-loose-bee-multiframe.json`**: copy **exactly** `terrainMultiFrame/frame.json`, SHA-256 `2eecb8dcbe725fae3374546b052364b08062f4b968b19b2b347b1499b9f1bb89`. Only the diagnostic payload on each platform may contain this code/resource. `frame_id=rb-wild-bee-next-frame/v1`; `schema=rb-open-world-loose-bee-multiframe/v1`. The request-table digest (`4bf6441b760c12b4391afbed3217654d7c301486df69422d3b395775700364f0`) is separate. The frame pins the **non-sidecar** input hashes and parent protocol, not its own JAR; no digest cycle.
- `seed_index` is an integer 1–4, `band` is uppercase `N`, `M` or `F`, and `seed` is the exact decimal **string** in all JSON records. At runtime use native Java `long`, not `int`, `double`, seed-hash fallback or floating JS. Read back the world seed (also `WorldOptions.seed()` on 26.3) and require exact equality to the request before calling the reader. Both sides use the exact fixed Normal engine/inputs in the frame, not whatever is in today's shared build folder.
- One attempt per `(side, seed_index, band)`, one fresh world at each lane, same sole `run/rb-active-instance` managed by main. Day/time/loaded bounds are per lane, no preload from another band. A `seed` convenience wrapper may **describe** three lanes; running multiple worlds within one JVM is deferred unless both the native lifecycle and independent headroom can be proved: Forge must start each lane with a new zero-loaded provider and exact source/world audit, and modern must actually reach `LevelEvent.Load` pre-initialization anew. Never pool the three chunk sets or expand a lane allowance. No scheduler, residual save, second slot or retry required.

### JVM API

Compile the shared `FrameRequest.java` with Gson (Java 8 language/ABI) in the two diagnostic JARs. No MC imports in it.

```java
FrameRequest request = FrameRequest.load(side, seedIndex, band); // exact resource SHA check
long expectedSeed = request.seed;
String worldName = FrameRequest.worldName(runId);               // rb-loose-multi-<canonical UUID>
// Do platform frame/pin/fresh/runtime assertions, including actual world seed, first.
log(request.beginMarker(runId, actualLoadedProbeSha256));
FrameRequest.Capture capture = request.scan(runId, reader);     // reader implements the interface below
// Recheck native boundary and publish raw terrain.json plus terrain-source.json with CREATE_NEW.
log(request.completeMarker(runId, capture, sourceBytes));      // only after both raw writes and boundary check
```

`Reader` methods: `FrameRequest.Center center(int x,int z)` and `FrameRequest.Column column(int x,int z)`. Constructors `Center(int feetY,String biome,boolean dryClear)` and `Column(int surfaceY,String biome)`. `FrameRequest` drives the exact center then all 52 columns (outer dz, inner dx); callback failure aborts instead of emitting an exhausted prefix. `Capture` exposes `status`, `candidateCount`, `columnCount`, `terrainSha256`, `terrainBytes()` (copy). `request.identity(runId)` is a new Gson object containing `{frame_sha256,side,run_id,seed_index,seed,band}`; supplement it with the native source fields. `allows(x,z,boolean center)` is the native read whitelist by role for that lane, `forgeChunkLimit()` its exact full request chunk footprint; also report **actual** prefix `loaded_chunks` and confirm each loaded chunk exists, is precisely the requested chunk and unpopulated. A fixture using the interface is not runtime evidence.

Raw `terrain.json`: identity fields plus `schema: rb-open-world-loose-bee-multiframe-terrain/v1`, `source: forge_native_surface_and_column_biome` or `reference_native_surface_and_zoomed_biome`, `candidates` exactly the ordered nonempty prefix. A row is `{center:{pos:[x,y,z],biome,standing:"dry_clear"|"unsafe"}, cells:[{pos:[x,y,z],biome}, ...]}`. The raw file has no status/target/entity fields. Read Y at feet for center and actual surface block for column; Forge feet `0..254` and surface `0..255`; modern feet `-64..318`, surface `-64..319`. No synthetic heights, status override or omitted columns on failed centers.

Raw `terrain-source.json`: identity fields plus these **exact keys**:

| Keys | Forge | 26.3 reference |
|---|---|---|
| `schema`, `world`, `dimension`, `preset` | Both: `rb-open-world-loose-bee-multiframe-source/v1`, `FrameRequest.worldName(runId)`, `minecraft:overworld`, `normal` | same |
| `phase` | `pre_population_native_chunks` | `pre_initialization_noise_column` |
| `terrain_sha256` | SHA-256 of the raw published terrain bytes | same |
| `loaded_sha256` | actual JAR hashes: `rb, forge, ffd, probe` | actual JAR hashes: `patched, neoforge, olympus, probe` |
| `before`, `after` | `{game_time:0,day_time:0,players:0,loaded_chunks:N,populated_chunks:0}`; `N=0` before, exact requested prefix chunk cardinality after | `{game_time:0,server_tick:0,chunk_holders:0,initialized:false}` both |
| `rb_code_source` | not present (RB JAR above) | actual absolute Windows directory ending `classes/java/main` (or file URI of that directory); platform host compares audited exploded tree independently |

Before/after refer to the native collection phase, not after normal client shutdown. Forge keeps existing FML load checks, isolated native Normal provider and `FMLCommonHandler.exitJava`; host still pins the vanilla server JAR and audits all world writes. 26.3 keeps existing audited `source-rebuild-26.3` classpath/asset preflight, effective activity mod versions, fresh integrated client and orderly shutdown from the terrain entry; host checks exact RB exploded classes/resources against the reference JAR, not just directory suffix. Preserve these platform-specific provenance checks and their evidence in the platform receipt; common code does not replace them. No registered production changes, entity/census/biome sampler mutation, generation of a populated chunk or `System.exit` on the Forge SRG path.

Canonical log messages (one of each, same run, in order; plain message or normal logger prefix plus a space; do not include a second prefix/wrapped copy):

```text
RB_LOOSE_MULTI_TERRAIN BEGIN <side> <run_id> <frame_sha256> <probe_sha256> <seed_index> <seed> <band>
RB_LOOSE_MULTI_TERRAIN COMPLETE <side> <run_id> <frame_sha256> <terrain_sha256> <source_sha256> <status> <candidate_count> <column_count>
```

`status` is `ANCHOR_READY` or fully exhausted `UNAVAILABLE`; `column_count` is `candidate_count*52`. `source_sha256` binds the original source JSON **bytes**. A marker alone is never a receipt; require the actual child PID, exit 0 and complete platform audit before success. No success marker on errors. Capture stdout/stderr in one ordered archived `jvm.log`.

### Host command/archival interface (reserved; build/check only until approved otherwise)

From the staged JVM argv/environment, pass a canonical run UUID, the exact CLI seed index and band, and the externally pinned probe SHA; platform-specific property names may reuse the old launch shape but must not fall back to old defaults. Each adapter sets its own fixed side and emits the two raw JSON files once in its own staged working directory.

The shared [`contract.py`](contract.py) `schedule` emits canonical lane IDs: `s01-n-forge`, `s01-n-reference`, etc. (`N/M/F` on input, lower-case in directory). Adapter entries: `forge/run.py` and `reference/run.py`. Reserve `build` (offline output `--jar-out` into the validation `tools`, no Gradle), `check --seed-index <i> --band <band> --pinset <file> --pinset-sha256 <sha> --probe-jar <jar>` (cache/preflight only; no slot) and `verify --receipt <path> --pinset <file> --pinset-sha256 <sha>` (offline platform provenance replay in addition to the shared verifier). Platform extras (`--port-jar`, `--ffd-jar`, `--gradle-home`, `--java` vs `--java-home`, `--client-jar`, cache paths) belong to each adapter. A future `run` would take the same inputs as `check` plus `--receipts-root <main-owned directory>`; documenting the CLI does not approve implementation of any live execution here. Use main's sole slot and capture actual PID/exit if ever separately authorized.

The external **pinset** is chosen by main after offline artifacts are verified; exact bytes hashed and passed separately as `--pinset-sha256`. Object exactly `{schema:"rb-open-world-loose-bee-multiframe-pinset/v1", frame_sha256, base_protocol_sha256, probes_sha256:{forge:<sha>,reference:<sha>}}`. It is not created or presumed trusted by the common verifier. It records JAR inputs only, not launch authorization; platform tooling/spec pin and preflight stay in its platform archive. Both probes must be separately pinned rather than self-pinned from a run result.

Each lane archives under a new caller-specified existing receipts root (production path convention: `.../forge-validation/receipts/rb-loose-bee-terrain-multiframe-01/<lane_id>/`). Canonical `receipt.json` has exactly the six identity fields plus:

- `schema: rb-open-world-loose-bee-multiframe-receipt/v1`; `status: ANCHOR_READY|UNAVAILABLE|FAILED`; `inputs_sha256` equals the frame's side map plus `probe` from the pinset. `child_pid` positive integer or `null`, `child_exit_confirmed` boolean, `jvm_exit` signed integer or `null`, `error` null on success else a bounded nonempty string. On success all exit fields must prove `child_pid>0`, `child_exit_confirmed=true`, `jvm_exit=0`. Before confirmed shut-down, don't clean the slot or archive a success.
- `files` maps canonical names to lowercase SHA-256 of the respective original bytes next to `receipt.json`: all of `terrain.json`, `terrain-source.json`, `jvm.log`, `platform-receipt.json` on success; any subset of those on `FAILED` with whatever actually exists. `platform-receipt.json` is the adapter's own original nonempty JSON audit object; its deeper provenance is replayed by that adapter. Extra platform evidence (e.g. Java args, preflight, world-write index) may be retained separately and hashed in the platform receipt. The common replay neither invents nor signs runtime provenance. Missing canonical lane files never get a fabricated receipt. The common matrix consumes this format only; do not sign off a live matrix without the platform-side audits.
