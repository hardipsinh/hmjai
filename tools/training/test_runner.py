"""Standard-library-only validation tests; no models, network or Python ML packages."""
import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from types import SimpleNamespace
import uuid
import zipfile

SPEC = importlib.util.spec_from_file_location("training_runner", Path(__file__).with_name("runner.py"))
runner = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runner)


class DatasetValidationTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.directory = Path(self.temporary.name)

    def tearDown(self):
        self.temporary.cleanup()

    def dataset(self, corrupt=None):
        files, members, counts, checksums = {}, [], {}, {}
        for split in runner.SPLITS:
            group = next("synthetic-scenario-" + str(i) for i in range(10000) if runner.split_for("synthetic-scenario-" + str(i)) == split)
            example = {"messages": [{"role": "user", "content": "Synthetic " + group}, {"role": "assistant", "content": "Synthetic reviewed answer"}]}
            line = json.dumps(example, separators=(",", ":"))
            raw = (line + "\n").encode()
            files[split + ".jsonl"] = raw; counts[split] = 1
            checksums[split + ".jsonl"] = hashlib.sha256(raw).hexdigest()
            members.append({"reviewId": str(uuid.uuid4()), "revision": 2, "scenarioGroup": group, "split": split, "sha256": hashlib.sha256(line.encode()).hexdigest()})
        manifest = {"version": 1, "datasetId": str(uuid.uuid4()), "format": "chat-messages-jsonl", "counts": counts, "checksums": checksums, "members": members}
        if corrupt:
            corrupt(files, manifest)
        files["manifest.json"] = json.dumps(manifest).encode()
        archive = self.directory / "dataset.zip"
        with zipfile.ZipFile(archive, "w") as zipped:
            for name, raw in files.items():
                zipped.writestr(name, raw)
        return archive

    def test_valid_grouped_dataset_passes_without_optional_dependencies(self):
        archive = self.dataset()
        manifest, examples = runner.validate_dataset(archive, runner.sha(archive))
        self.assertEqual(manifest["counts"], {"train": 1, "validation": 1, "test": 1})
        self.assertEqual(len(examples["test"]), 1)

    def test_modified_archive_hash_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "archive checksum"):
            runner.validate_dataset(self.dataset(), "0" * 64)

    def test_modified_jsonl_is_rejected(self):
        archive = self.dataset(lambda files, manifest: files.__setitem__("train.jsonl", b"{}\n"))
        with self.assertRaisesRegex(ValueError, "JSONL checksum"):
            runner.validate_dataset(archive)

    def test_scenario_leakage_is_rejected(self):
        archive = self.dataset(lambda files, manifest: manifest["members"][0].__setitem__("split", "test"))
        with self.assertRaisesRegex(ValueError, "Scenario-group"):
            runner.validate_dataset(archive)

    def test_extra_zip_paths_are_rejected(self):
        archive = self.dataset(lambda files, manifest: files.__setitem__("../private.json", b"{}"))
        with self.assertRaisesRegex(ValueError, "exactly"):
            runner.validate_dataset(archive)

    def test_changed_reviewed_output_fails_membership_check_even_with_new_file_checksum(self):
        def tamper(files, manifest):
            raw = files["train.jsonl"].replace(b"Synthetic reviewed answer", b"Unreviewed output")
            files["train.jsonl"] = raw
            manifest["checksums"]["train.jsonl"] = hashlib.sha256(raw).hexdigest()
        with self.assertRaisesRegex(ValueError, "immutable reviewed membership"):
            runner.validate_dataset(self.dataset(tamper))

    def test_parent_artifact_outside_job_is_rejected(self):
        parent = self.directory / "parent"; parent.mkdir()
        outside = self.directory / "outside.bin"; outside.write_bytes(b"not approved")
        result = parent / "result.json"
        result.write_text(json.dumps({"type": "TRAIN", "status": "COMPLETE", "artifact": "../outside.bin", "sha256": runner.sha(outside)}))
        with self.assertRaisesRegex(ValueError, "outside"):
            runner.parent_result({"parent_result": str(result)}, "TRAIN")

    def test_environment_is_optional_and_reports_missing_setup(self):
        state = runner.environment_ready({"version": 1})
        self.assertFalse(state["ready"])
        self.assertTrue(state["reasons"])

    def test_json_comparison_ignores_object_key_order_but_not_answer_values(self):
        self.assertEqual(runner.canonical('{"a":1,"b":2}'), runner.canonical('{"b":2,"a":1}'))
        self.assertNotEqual(runner.canonical('{"a":1}'), runner.canonical('{"a":2}'))

    def locked_config(self):
        base = self.directory / "base"; base.mkdir(); (base / "config.json").write_text('{"model_type":"synthetic"}'); (base / "model.safetensors").write_bytes(b"synthetic weights")
        checkout = self.directory / "llama.cpp"; checkout.mkdir(); (checkout / "convert_hf_to_gguf.py").write_text("# synthetic converter")
        config = {"version": 1, "base_model": str(base), "llama_cpp": str(checkout), "environment_lock": str(self.directory / "environment.lock.json")}
        for key in ("base_gguf", "quantize", "llama_server"):
            artifact = self.directory / key; artifact.write_bytes(b"synthetic tool " + key.encode()); config[key] = str(artifact)
        return config

    def metadata(self):
        return [SimpleNamespace(metadata={"Name": name}, version=version) for name, version in runner.PINS.items()]

    def test_environment_lock_validates_exact_packages_and_model_tool_hashes(self):
        config = self.locked_config()
        with patch.object(runner.importlib.metadata, "version", side_effect=lambda name: runner.PINS[name]), patch.object(runner.importlib.metadata, "distributions", side_effect=self.metadata):
            lock = runner.environment_fingerprint(config); Path(config["environment_lock"]).write_text(json.dumps(lock))
            self.assertTrue(runner.environment_ready(config)["ready"])
            (Path(config["base_model"]) / "model.safetensors").write_bytes(b"changed synthetic weights")
            state = runner.environment_ready(config); self.assertFalse(state["ready"])
            self.assertTrue(any("differ" in reason for reason in state["reasons"]))

    def test_changed_transitive_package_is_rejected_by_environment_lock(self):
        config = self.locked_config(); installed = self.metadata()
        with patch.object(runner.importlib.metadata, "version", side_effect=lambda name: runner.PINS[name]), patch.object(runner.importlib.metadata, "distributions", side_effect=lambda: installed):
            Path(config["environment_lock"]).write_text(json.dumps(runner.environment_fingerprint(config)))
            installed.append(SimpleNamespace(metadata={"Name": "synthetic-transitive-package"}, version="1.0.0"))
            self.assertFalse(runner.environment_ready(config)["ready"])

    def test_matching_environment_lock_is_required_even_when_top_level_pins_are_present(self):
        config = self.locked_config()
        with patch.object(runner.importlib.metadata, "version", side_effect=lambda name: runner.PINS[name]), patch.object(runner.importlib.metadata, "distributions", side_effect=self.metadata):
            state = runner.environment_ready(config); self.assertFalse(state["ready"])
            self.assertTrue(any("environment_lock" in reason for reason in state["reasons"]))


if __name__ == "__main__":
    unittest.main()
