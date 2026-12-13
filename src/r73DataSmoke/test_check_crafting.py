"""Offline regression cases for the R73 crafting two-process receipt contract."""
import base64
import hashlib
import json
import unittest
from copy import deepcopy
from pathlib import Path
from unittest.mock import call, mock_open, patch

from src.r73DataSmoke import check_crafting as craft


def fingerprint(raw):
    return {"size": len(raw), "sha256": hashlib.sha256(raw).hexdigest(),
            "bytes_b64": base64.b64encode(raw).decode("ascii")}


def sample_file(payload):
    return fingerprint((json.dumps(payload) + "\n").encode("utf-8"))


def sample_pair():
    meta = {"run": "ab" * 16, "world": "rb112-r73-data", "player": "68388cbe-008b-4a11-9810-77ddd8488750"}
    write_meta = dict(meta, phase="write", world_tick=318)
    read_meta = dict(meta, phase="read", world_tick=432)
    fixtures = {path: sample_file(value) for path, value in craft.DEFINITIONS.items()}
    exports = {craft._export_path(name): sample_file(value) for name, value in craft.EXPORTS.items()}
    absent = {craft._recipe_id(name): False for name in craft.EXPORTS}
    present = dict.fromkeys(absent, True)
    bench = {"block": "minecraft:crafting_table", "container": "net.minecraft.inventory.ContainerWorkbench",
             "result_slot": "net.minecraft.inventory.SlotCrafting", "window_id": 1,
             "on_open": craft._state(), "before_close": craft._state(), "closed_and_restored": True}
    common = {"schema": "rb-r73-native-crafting/v1", "world": meta["world"], "player": meta["player"],
              "fixtures": fixtures, "files": exports}
    before = {}
    cases = {}
    for name, (incoming, remaining) in craft.GRIDS.items():
        stock = name.startswith("bundled_")
        recipe, output = craft._expected_results(name, loaded=True)
        before[name] = craft._state(incoming, recipe, output) if stock else craft._state(incoming)
        cases[name] = {"filled": craft._state(incoming, recipe, output), "clicked": output,
                       "inventory_unchanged": True, "craft_events": [output] if recipe else [],
                       "after": craft._state(remaining if recipe else incoming, cursor=output)}
    cases["honeycomb"]["after"] = craft._state({6: craft._stack(craft.COMB_BLOCK)},
        "resourcefulbees:crafting/r73_amber_honeycomb", craft._stack(craft.COMB, 4), cursor=craft._stack(craft.COMB, 4))
    write = dict(common, phase="write", world_tick=318, registry=absent, registry_before=deepcopy(absent),
                 files_before={}, workbench=dict(bench, before_commands=craft._state(), after_commands=craft._state()),
                 before=before, after=deepcopy(before), commands=[
                     {"command": "/resourcefulbees generate recipe honey", "sender": "minecraft_server",
                      "success_count": 1, "new_files": sorted(craft._export_path(name) for name in craft.HONEY_EXPORTS)},
                     {"command": "/resourcefulbees generate recipe honeycomb", "sender": "minecraft_server",
                      "success_count": 1, "new_files": sorted(craft._export_path(name) for name in craft.COMB_EXPORTS)},
                 ])
    read = dict(common, phase="read", world_tick=432, registry=present, workbench=bench, cases=cases)
    # Receipts are separate JSON documents, never aliases even within a document.
    return tuple(json.loads(json.dumps(value)) for value in (write, read, write_meta, read_meta))


class CraftingPairTest(unittest.TestCase):
    def setUp(self):
        self.write, self.read, self.write_meta, self.read_meta = sample_pair()

    def verify(self):
        return craft.validate_pair(self.write, self.read, self.write_meta, self.read_meta)

    def fails(self, error):
        with self.assertRaisesRegex(ValueError, error):
            self.verify()

    def test_accepts_eight_conversions_two_defaults_two_rejections(self):
        self.assertTrue(self.verify())
        self.assertEqual(len(self.write["files"]), 8)
        self.assertEqual(len(self.read["cases"]), 12)

    def test_rejects_different_run_or_player(self):
        for field, value in (("run", "34" * 16), ("player", "9d012141-0a62-4675-afe3-bc58fe2b3d17")):
            with self.subTest(field=field):
                self.setUp()
                self.read_meta[field] = value
                if field != "run":
                    self.read[field] = value
                self.fails("resume the writer")

    def test_rejects_read_at_same_tick_or_mismatched_evidence_tick(self):
        self.read["world_tick"] -= 1
        self.fails("world_tick")
        self.read["world_tick"] = self.read_meta["world_tick"] = self.write["world_tick"]
        self.fails("resume the writer")

    def test_rejects_stale_custom_file_before_generation(self):
        self.write["files_before"] = deepcopy(self.write["files"])
        self.fails("before export")

    def test_rejects_wrong_command_or_server_sender(self):
        self.write["commands"][0]["sender"] = "player"
        self.fails(r"commands\[0\].sender")

    def test_rejects_writing_the_comb_files_under_the_honey_command(self):
        self.write["commands"][0]["new_files"].extend(self.write["commands"][1]["new_files"])
        self.fails("new_files")

    def test_rejects_boolean_command_successes(self):
        self.write["commands"][0]["success_count"] = True
        self.fails("success_count: wrong value type")

    def test_rejects_already_active_or_hot_registered_custom_recipe(self):
        for key in ("registry_before", "registry"):
            with self.subTest(key=key):
                self.setUp()
                self.write[key][craft._recipe_id("honey_bottle")] = True
                self.fails(r"write\.registry")

    def test_rejects_change_in_current_table_after_commands(self):
        self.write["after"]["honeycomb"]["result"] = craft._stack(craft.COMB, 4)
        self.fails("post-command native previews")

    def test_rejects_nonempty_or_non_native_workbench(self):
        self.write["workbench"]["on_open"]["grid"][0] = craft._stack(craft.BOTTLE)
        self.fails(r"workbench\.on_open")
        self.setUp()
        self.read["workbench"]["result_slot"] = "fake.SlotCrafting"
        self.fails(r"workbench\.result_slot")

    def test_rejects_missing_custom_path(self):
        del self.write["files"][craft._export_path("honeycomb_block")]
        self.fails("wrong file set")

    def test_rejects_incorrect_digest(self):
        self.write["files"][craft._export_path("honeycomb_block")]["sha256"] = "a" * 64
        self.fails("do not match their fingerprint")

    def test_rejects_wrong_return_count_even_with_consistent_digests(self):
        path = craft._export_path("honeycomb")
        changed = deepcopy(craft.EXPORTS["honeycomb"])
        changed["result"]["count"] = 2
        self.write["files"][path] = self.read["files"][path] = sample_file(changed)
        self.fails(r"honeycomb.json.result.count")

    def test_rejects_duplicate_json_key_even_with_consistent_digest(self):
        name = "bucket_to_block"
        path = craft._export_path(name)
        raw = json.dumps(craft.EXPORTS[name]).replace('"category": "misc"', '"category": "misc", "category": "misc"')
        self.write["files"][path] = self.read["files"][path] = fingerprint(raw.encode("ascii"))
        self.fails("duplicate JSON key")

    def test_rejects_bytes_changed_between_processes_even_without_json_change(self):
        for field, key in (("fixtures", "reader definitions"), ("files", "reader recipe")):
            with self.subTest(field=field):
                self.setUp()
                path, row = next(iter(self.read[field].items()))
                self.read[field][path] = fingerprint(base64.b64decode(row["bytes_b64"]) + b"\n")
                self.fails(f"{key} byte identity")

    def test_rejects_missing_real_default_recipe(self):
        del self.read["cases"]["bundled_coal_comb"]
        self.fails("native pickup/accounting: wrong fields")
        self.setUp()
        self.read["cases"]["bundled_honey_bucket"]["filled"]["recipe"] = craft._recipe_id("bottle_to_bucket")
        self.fails(r"bundled_honey_bucket\.filled\.recipe")

    def test_rejects_preview_without_native_output_pick(self):
        self.read["cases"]["honey_bottle"]["craft_events"] = []
        self.fails("craft_events: wrong length")
        self.setUp()
        self.read["cases"]["honey_bottle"]["after"]["cursor"] = {}
        self.fails(r"honey_bottle\.after\.cursor")

    def test_rejects_wrong_consumption_or_boolean_item_count(self):
        self.read["cases"]["honeycomb_block"]["after"]["grid"][4]["count"] = 2
        self.fails(r"honeycomb_block\.after\.grid\[4\].count")
        self.setUp()
        self.read["cases"]["bucket_to_block"]["clicked"]["count"] = True
        self.fails("count: wrong value type")

    def test_rejects_missing_bottle_or_bucket_remainder(self):
        self.read["cases"]["bottle_to_bucket"]["after"]["grid"][8] = {}
        self.fails(r"bottle_to_bucket\.after\.grid\[8\]")
        self.setUp()
        self.read["cases"]["bucket_to_bottle"]["after"]["grid"][4] = craft._stack(craft.BOTTLE)
        self.fails(r"bucket_to_bottle\.after\.grid\[4\].id")

    def test_rejects_any_consumption_from_a_failed_click(self):
        self.read["cases"]["reject_comb_shape"]["after"]["grid"][3] = {}
        self.fails(r"reject_comb_shape\.after\.grid\[3\]")

    def test_requires_next_preview_without_extra_crafting_from_stacked_comb_blocks(self):
        case = self.read["cases"]["honeycomb"]
        self.assertEqual(case["after"]["result"], {"id": craft.COMB, "count": 4, "meta": 0, "tagged": False})
        self.assertEqual(len(case["craft_events"]), 1)
        case["after"].update(recipe="", result={})
        self.fails(r"honeycomb\.after\.recipe")

    def test_rejects_inventory_side_effect(self):
        self.read["cases"]["honeycomb"]["inventory_unchanged"] = False
        self.fails("inventory_unchanged")


class PreparationTest(unittest.TestCase):
    def test_prepare_only_writes_the_two_local_definitions_exclusively(self):
        profile = Path.cwd() / "unused-profile"
        open_file = mock_open()
        with patch.object(Path, "is_dir", return_value=True), patch.object(Path, "is_symlink", return_value=False), \
                patch.object(Path, "exists", return_value=False), patch.object(Path, "resolve", return_value=profile), \
                patch.object(Path, "rglob", return_value=iter(())), patch.object(Path, "open", open_file), \
                patch.object(craft, "_check_real_path", return_value=profile):
            craft.prepare(profile)
        self.assertEqual(open_file.call_args_list, [call("xb"), call("xb")])
        content = [json.loads(entry.args[0]) for entry in open_file().write.call_args_list]
        self.assertEqual(content, list(craft.DEFINITIONS.values()))

    def test_prepare_refuses_stale_generated_files_before_opening_fixtures(self):
        profile = Path.cwd() / "unused-profile"
        with patch.object(Path, "is_dir", return_value=True), patch.object(Path, "is_symlink", return_value=False), \
                patch.object(Path, "resolve", return_value=profile), patch.object(Path, "open") as open_file, \
                patch.object(craft, "_check_real_path", return_value=profile), \
                patch.object(Path, "rglob", return_value=iter((profile / "r73_amber_honeycomb.json",))):
            with self.assertRaisesRegex(ValueError, "stale generated recipes"):
                craft.prepare(profile)
            open_file.assert_not_called()


if __name__ == "__main__":
    unittest.main()
