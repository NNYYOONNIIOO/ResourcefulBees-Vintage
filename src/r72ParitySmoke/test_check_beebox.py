"""Adversarial checks for the R72 Bee Box raw-evidence validator."""
import importlib.util
import json
import sys
import unittest
from copy import deepcopy
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_beebox


class BeeBoxEvidenceContractTest(unittest.TestCase):
    def setUp(self):
        self.world = {
            "start_tick": 1000,
            "end_tick": 1400,
            "native_reload_tick": 1000,
            "vanilla_loot_refreshed": True,
        }
        self.evidence = {
            "lane_end_tick": 1400,
            "temporary_control": {"mode": "temporary", "capture_accepted": False, "source_alive": True,
                                  "occupant_count": 0, "entity_type": check_beebox.BEE},
            "capture": {"method": "ItemBeeBox.itemInteractionForEntity", "accepted": True,
                        "source_dead": True, "source_uuid": "00000000-0000-0000-0000-000000007272",
                        "occupant_count": 1, "entity_type": check_beebox.BEE,
                        "tagged_uuid": "00000000-0000-0000-0000-000000007272",
                        "insertion_time": 1000, "capture_tick": 1000},
            "initial_placement": {"method": "ItemBlock.onItemUse", "result": "SUCCESS",
                                  "block": check_beebox.BOX, "tile_bee_count": 1,
                                  "entity_type": check_beebox.BEE,
                                  "tagged_uuid": "00000000-0000-0000-0000-000000007272",
                                  "insertion_time": 1000},
            "portable_drop": {"method": "BlockBeeBox.harvestBlock", "sneaking": True,
                              "drop_entity_count": 1, "drop_entity_alive_when_observed": True,
                              "item": check_beebox.BOX, "stack_count": 1, "occupant_count": 1,
                              "entity_type": check_beebox.BEE,
                              "tagged_uuid": "00000000-0000-0000-0000-000000007272",
                              "insertion_time": 1000, "source_block_removed": True},
            "portable_placement": {"method": "ItemBlock.onItemUse", "result": "SUCCESS",
                                   "block": check_beebox.BOX, "tile_bee_count": 1,
                                   "entity_type": check_beebox.BEE,
                                   "tagged_uuid": "00000000-0000-0000-0000-000000007272",
                                   "insertion_time": 1000},
            "release": {"mode": "standing", "method": "BlockBeeBox.harvestBlock", "offset": 20,
                        "tick": 1020, "source_uuid_registered_before": False,
                        "block_removed": True,
                        "source_uuid": "00000000-0000-0000-0000-000000007272",
                        "released_found": True, "released_alive": True,
                        "released_is_new_entity": True,
                        "released_uuid": "00000000-0000-0000-0000-000000007272",
                        "released_type": check_beebox.BEE, "no_gravity": True,
                        "occupant_count_after_summon": 0, "ordinary_drop_count": 1,
                        "ordinary_drop_occupant_count": 0},
        }

    def test_accepts_complete_native_capture_portability_and_release_row(self):
        self.assertTrue(check_beebox.validate(self.evidence, self.world))

    def test_rejects_missing_raw_stage(self):
        evidence = deepcopy(self.evidence)
        del evidence["portable_drop"]
        with self.assertRaises(AssertionError):
            check_beebox.validate(evidence, self.world)

    def test_rejects_uuid_loss_at_portable_placement(self):
        evidence = deepcopy(self.evidence)
        evidence["portable_placement"]["tagged_uuid"] = "00000000-0000-0000-0000-00000000beef"
        with self.assertRaises(AssertionError):
            check_beebox.validate(evidence, self.world)

    def test_rejects_capture_without_native_source_death(self):
        evidence = deepcopy(self.evidence)
        evidence["capture"]["source_dead"] = False
        with self.assertRaises(AssertionError):
            check_beebox.validate(evidence, self.world)

    def test_rejects_wrong_native_window(self):
        world = dict(self.world, end_tick=1401)
        with self.assertRaises(AssertionError):
            check_beebox.validate(self.evidence, world)

    def test_rejects_capture_timestamp_after_the_reported_release(self):
        evidence = deepcopy(self.evidence)
        impossible_tick = evidence["release"]["tick"] + 1
        evidence["capture"]["capture_tick"] = impossible_tick
        for stage in ("capture", "initial_placement", "portable_drop", "portable_placement"):
            evidence[stage]["insertion_time"] = impossible_tick
        with self.assertRaises(AssertionError):
            check_beebox.validate(evidence, self.world)

    def test_rejects_lane_evidence_captured_before_window_end(self):
        evidence = dict(self.evidence, lane_end_tick=1399)
        with self.assertRaises(AssertionError):
            check_beebox.validate(evidence, self.world)

    def test_rejects_temporary_capture_control_failure(self):
        evidence = deepcopy(self.evidence)
        evidence["temporary_control"]["capture_accepted"] = True
        with self.assertRaises(AssertionError):
            check_beebox.validate(evidence, self.world)

    def test_rejects_boolean_values_for_portable_numeric_counts(self):
        for field in ("stack_count", "occupant_count"):
            with self.subTest(field=field):
                evidence = deepcopy(self.evidence)
                evidence["portable_drop"][field] = True
                with self.assertRaises(AssertionError):
                    check_beebox.validate(evidence, self.world)

    def test_runner_loads_and_accepts_the_real_beebox_checker(self):
        runner_spec = importlib.util.spec_from_file_location(
            "rb_r72_runner_beebox", Path(__file__).resolve().with_name("run-release.py"))
        runner = importlib.util.module_from_spec(runner_spec)
        runner_spec.loader.exec_module(runner)
        nonce = "ab" * 16
        trace = {
            "schema": runner.SCHEMA,
            "run": nonce,
            "status": "COMPLETE",
            "server": {
                "world": runner.WORLD,
                "seed": 9983436,
                "transport": "integrated_local_channel",
                "terrain": "prepared_stone_platforms",
                "player": "12345678-1234-1234-1234-123456789abc",
                **self.world,
                "lanes": {"beebox": {"status": "PASS", "evidence": self.evidence}},
            },
            "client": {},
        }
        _, failures = runner.validate_trace(json.dumps(trace).encode(), nonce, ["beebox"])
        self.assertEqual(failures, {})
        self.evidence["portable_drop"]["stack_count"] = True
        _, failures = runner.validate_trace(json.dumps(trace).encode(), nonce, ["beebox"])
        self.assertEqual(set(failures), {"beebox/server"})
        self.assertIn("AssertionError:", failures["beebox/server"])


if __name__ == "__main__":
    unittest.main()
