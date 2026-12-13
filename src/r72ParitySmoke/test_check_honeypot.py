"""Adversarial raw-evidence and runner contract tests for R72 Honey Pot."""
import importlib.util
import json
import sys
import unittest
from copy import deepcopy
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import check_honeypot

RUNNER_SPEC = importlib.util.spec_from_file_location("rb_r72_runner_honeypot", HERE / "run-release.py")
RUNNER = importlib.util.module_from_spec(RUNNER_SPEC)
RUNNER_SPEC.loader.exec_module(RUNNER)


SIDES = ("down", "up", "north", "south", "west", "east", "unsided")


def evidence_row():
    positive_sides = []
    negative_sides = []
    for index, side in enumerate(SIDES):
        before = index * check_honeypot.SAMPLE_MB
        positive_sides.append({
            "side": side,
            "water_simulated_mb": check_honeypot.SAMPLE_MB,
            "water_accepted_mb": check_honeypot.SAMPLE_MB,
            "tank_before_mb": before,
            "tank_after_mb": before + check_honeypot.SAMPLE_MB,
        })
        negative_sides.append({
            "side": side,
            "lava_simulated_mb": 0,
            "lava_accepted_mb": 0,
            "tank_before_mb": 0,
            "tank_after_mb": 0,
        })
    return {
        "schema": "r72-honeypot-lane/v1",
        "policy_tag": "c:honey",
        "capacity_mb": check_honeypot.CAPACITY_MB,
        "external_fluid": "minecraft:water",
        "external_fluid_name": "water",
        "actor": "isolated_fake_player",
        "start_world_tick": 1000,
        "placed_block": check_honeypot.POT_ITEM,
        "stock_honey_bucket": check_honeypot.HONEY_BUCKET,
        "stock_honey_bottle": check_honeypot.HONEY_BOTTLE,
        "proof_offset": 4,
        "proof_world_tick": 1004,
        "tagged_positive": {
            "fluid": "minecraft:water",
            "tag_member": True,
            "simulated_mb_per_side": check_honeypot.SAMPLE_MB,
            "committed_mb_per_side": check_honeypot.SAMPLE_MB,
            "tank_before_mb": 0,
            "total_committed_mb": check_honeypot.SAMPLE_MB * len(SIDES),
            "tank_after_drain_mb": 0,
            "sides": positive_sides,
        },
        "untagged_negative": {
            "fluid": "minecraft:lava",
            "tag_member": False,
            "tank_before_mb": 0,
            "tank_after_mb": 0,
            "sides": negative_sides,
        },
        "update_tag_sync_contains_water": True,
        "update_tag_sync_excludes_lava": True,
        "container_stacks": {
            "water_bucket_input_item": "minecraft:water_bucket",
            "water_bucket_fill_item": "minecraft:bucket",
            "water_bucket_fill_amount_mb": 1000,
            "water_bucket_drain_item": "minecraft:water_bucket",
            "water_bucket_drained_mb": 1000,
            "water_bucket_remaining_mb": 0,
            "honey_bucket_input_item": check_honeypot.HONEY_BUCKET,
            "honey_bucket_fill_item": "minecraft:bucket",
            "honey_bucket_fill_amount_mb": 1000,
            "bottle_input_item": "minecraft:glass_bottle",
            "bottle_input_count": 3,
            "bottle_filled_item": check_honeypot.HONEY_BOTTLE,
            "bottles_filled": 3,
            "honey_remaining_after_fill_mb": 250,
            "bottles_emptied": 3,
            "empty_bottle_return_item": "minecraft:glass_bottle",
            "empty_bottles_returned": 3,
            "honey_after_empty_mb": 1000,
            "fluid": check_honeypot.HONEY_FLUID,
        },
        "lid_menu_comparator": {
            "opened_lid_meta": 1,
            "closed_lid_meta": 0,
            "fluid_preserved_mb": 1000,
            "tile_preserved": True,
            "comparator_override": False,
            "comparator_signal": 0,
            "menu_id": 2,
            "menu_container_class": "com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot",
            "menu_slots": 36,
            "menu_valid": True,
        },
        "drop_state": {
            "saved_fluid_amount_mb": 1000,
            "drop_item": check_honeypot.POT_ITEM,
            "drop_fluid_amount_mb": 1000,
            "drop_fluid": check_honeypot.HONEY_FLUID,
            "drop_capacity_mb": check_honeypot.CAPACITY_MB,
            "placement_result": "SUCCESS",
            "placed_live_fluid_amount_mb": 0,
            "empty_comparator_signal": 0,
        },
    }


class HoneyPotEvidenceContractTest(unittest.TestCase):
    def setUp(self):
        self.world = {
            "world": RUNNER.WORLD,
            "seed": 9983436,
            "start_tick": 1000,
            "end_tick": 1400,
            "native_reload_tick": 1000,
            "vanilla_loot_refreshed": True,
        }
        self.evidence = evidence_row()

    def test_accepts_complete_honeypot_lane_evidence(self):
        self.assertIsNone(check_honeypot.validate(self.evidence, self.world))

    def test_rejects_missing_evidence_field(self):
        evidence = deepcopy(self.evidence)
        del evidence["container_stacks"]
        with self.assertRaises(AssertionError):
            check_honeypot.validate(evidence, self.world)

    def test_rejects_false_reloadable_tag_membership(self):
        evidence = deepcopy(self.evidence)
        evidence["tagged_positive"]["tag_member"] = False
        with self.assertRaises(AssertionError):
            check_honeypot.validate(evidence, self.world)

    def test_rejects_bad_side_amounts_and_duplicates(self):
        evidence = deepcopy(self.evidence)
        evidence["tagged_positive"]["sides"][2]["water_accepted_mb"] = 0
        with self.assertRaises(AssertionError):
            check_honeypot.validate(evidence, self.world)
        evidence = deepcopy(self.evidence)
        evidence["tagged_positive"]["sides"][1]["side"] = "down"
        with self.assertRaises(AssertionError):
            check_honeypot.validate(evidence, self.world)

    def test_malformed_non_string_side_is_rejected_as_contract_failure(self):
        evidence = deepcopy(self.evidence)
        evidence["tagged_positive"]["sides"][0]["side"] = []
        with self.assertRaises(AssertionError):
            check_honeypot.validate(evidence, self.world)

    def test_rejects_wrong_world_window_and_container_id(self):
        world = dict(self.world, end_tick=1401)
        with self.assertRaises(AssertionError):
            check_honeypot.validate(self.evidence, world)
        evidence = deepcopy(self.evidence)
        evidence["container_stacks"]["bottle_filled_item"] = "minecraft:honey_bottle"
        with self.assertRaises(AssertionError):
            check_honeypot.validate(evidence, self.world)

    def test_rejects_air_instead_of_the_observed_drop_item(self):
        self.evidence["drop_state"]["drop_item"] = "minecraft:air"
        with self.assertRaisesRegex(AssertionError, r"drop_state\.drop_item"):
            check_honeypot.validate(self.evidence, self.world)

    def test_runner_loads_and_accepts_the_real_honeypot_checker(self):
        nonce = "cd" * 16
        trace = {
            "schema": RUNNER.SCHEMA,
            "run": nonce,
            "status": "COMPLETE",
            "server": {
                **self.world,
                "transport": "integrated_local_channel",
                "terrain": "prepared_stone_platforms",
                "player": "12345678-1234-1234-1234-123456789abc",
                "lanes": {"honeypot": {"status": "PASS", "evidence": self.evidence}},
            },
            "client": {},
        }
        _, failures = RUNNER.validate_trace(json.dumps(trace).encode(), nonce, ["honeypot"])
        self.assertEqual(failures, {})
        self.evidence["tagged_positive"]["sides"][0]["side"] = []
        _, failures = RUNNER.validate_trace(json.dumps(trace).encode(), nonce, ["honeypot"])
        self.assertEqual(set(failures), {"honeypot/server"})
        self.assertIn("AssertionError:", failures["honeypot/server"])


if __name__ == "__main__":
    unittest.main()
