# R86 observer console transaction (offline)

```python
from next_window_log import verify_log

binding = verify_log(log_raw, plan_raw, witness_raw, side=side,
                     expected_run_id=frozen_run_id, expected_pid=retained_jvm_pid)
```

Pass the original bytes from one JVM's console capture and the frozen v2 plan and raw `/v1` witness. `side` is `forge` or `reference`. Take the canonical `expected_run_id` from the frozen queue and the positive integer `expected_pid` from the host's retained **actual JVM** process handle, never from the log or a wrapper process. With bounded byte inputs, this returns `OBSERVER_LOG_MATCHED_ONLY` plus the side, run ID, PID, arm tick and the three raw SHA-256 hashes, or raises `ValueError`. No files are read or written by the helper.

| Observer source | Console logger | Freeze thread | Start / complete thread |
| --- | --- | --- | --- |
| Forge `45f26de3` | `rb_open_world_loose_bee_smoke` (stock Forge console) | `Client thread` | `Server thread` |
| Fixed 26.3 `9c7e81b0` | `rb.op.LooseBeeObserver/` (ModDev console `%c{2.}/%markerSimpleName`, empty marker) | `modloading-worker-N` | `Server thread` |

Each source must emit exactly one `INFO` `PLAN_FROZEN <run_id> <plan_sha256> <pid>`, then `WINDOW_START <run_id> <arm_tick>`, then `WINDOW_COMPLETE <run_id> <witness_sha256>`, with the side's `RB_LOOSE_WINDOW` or `RB26_LOOSE_WINDOW` prefix. The arm tick is `witness.ticks[0][0]`, not the first post-warmup tick. The witness must name the same run and raw plan hash and report `COMPLETE` without error. A v1 plan, missing PID or hash, another observer transaction, or an abort/disabled/write-failure line from the observer fails. Non-observer chatter cannot supply markers. Supply the plain, unedited `HH:mm:ss` console stream (LF or CRLF, no `latest.log`/debug layouts or extracted lines).

The existing [Forge base-frame verifier](../openWorldLooseBeeSmoke/windowNavigation/check_forge_window.py) is unchanged: it checks the same observer marker identities **and** its own stock startup, integrated-server and shutdown markers, receipt and input pins. This helper is not a substitute. The coordinator still owns original archive and same-process provenance, input/artifact checks, human controls, actual normal exit, full witness validation and terrain pair admission. Log matching alone does not authorize an observation or a receipt.

Offline runs from the repo root (Python 3.15.0, both exits 0):

| Command | Result |
| --- | --- |
| `python -B -m unittest discover -s src/r75NaturalSpawnSmoke -p test_next_window_log.py -v` | 10/10 passed, both sides covered |
| `python -B -m unittest discover -s src/openWorldLooseBeeSmoke/windowNavigation -p test_forge_window.py -v` | 8/8 passed, existing Forge regression |

The tests use synthetic bytes only; no game, Gradle, slot or process qualification was exercised.
