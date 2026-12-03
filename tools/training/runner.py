"""Fixed offline training contract. Run --help; validation uses Python's standard library only."""
from __future__ import annotations

import argparse
import hashlib
import importlib.metadata
import json
import os
import platform
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile

PINS = {"torch": "2.6.0", "transformers": "4.51.3", "peft": "0.15.2", "datasets": "3.5.0",
        "accelerate": "1.6.0", "safetensors": "0.5.3", "sentencepiece": "0.2.0"}
SPLITS = ("train", "validation", "test")
MAX_ARCHIVE = 64 * 1024 * 1024


def sha(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def read_json(path: Path, maximum: int = 64000):
    if not path.is_file() or path.stat().st_size > maximum:
        raise ValueError("Missing or oversized JSON document")
    return json.loads(path.read_text(encoding="utf-8"))


def split_for(group: str) -> str:
    bucket = int(hashlib.sha256(group.encode()).hexdigest()[:6], 16) % 100
    return "train" if bucket < 80 else "validation" if bucket < 90 else "test"


def validate_dataset(archive: Path, expected_sha: str | None = None):
    """Check exact ZIP members, checksums, grouped splits, deduplication and chat shape."""
    if not archive.is_file() or archive.stat().st_size > MAX_ARCHIVE:
        raise ValueError("Missing or oversized dataset archive")
    if expected_sha is not None and sha(archive) != expected_sha:
        raise ValueError("Dataset archive checksum mismatch")
    with zipfile.ZipFile(archive) as zipped:
        names = zipped.namelist()
        if len(names) != 4 or set(names) != {"manifest.json", *(s + ".jsonl" for s in SPLITS)}:
            raise ValueError("Dataset ZIP must contain exactly three JSONL splits and manifest.json")
        if sum(entry.file_size for entry in zipped.infolist()) > MAX_ARCHIVE:
            raise ValueError("Expanded dataset exceeds size limit")
        manifest = json.loads(zipped.read("manifest.json"))
        if manifest.get("version") != 1 or manifest.get("format") != "chat-messages-jsonl":
            raise ValueError("Unsupported dataset manifest")
        members = manifest.get("members", [])
        if not isinstance(members, list) or not 1 <= len(members) <= 1000:
            raise ValueError("Dataset membership must contain 1 to 1000 reviewed examples")
        identities, revisions, expected = set(), set(), {s: {} for s in SPLITS}
        for member in members:
            group, split, digest = member.get("scenarioGroup"), member.get("split"), member.get("sha256")
            if not isinstance(group, str) or not group or split not in SPLITS or split_for(group) != split:
                raise ValueError("Scenario-group split mismatch")
            if digest in identities or (member.get("reviewId"), member.get("revision")) in revisions:
                raise ValueError("Duplicate reviewed example or content hash")
            if not isinstance(member.get("revision"), int) or member["revision"] < 1:
                raise ValueError("Invalid reviewed revision")
            identities.add(digest); revisions.add((member.get("reviewId"), member.get("revision")))
            expected[split][digest] = member
        examples = {}
        for split in SPLITS:
            raw = zipped.read(split + ".jsonl")
            if hashlib.sha256(raw).hexdigest() != manifest.get("checksums", {}).get(split + ".jsonl"):
                raise ValueError("JSONL checksum mismatch")
            lines = raw.decode("utf-8").splitlines()
            if len(lines) != manifest.get("counts", {}).get(split) or len(lines) != len(expected[split]):
                raise ValueError("Split count mismatch")
            parsed, seen = [], set()
            for line in lines:
                digest = hashlib.sha256(line.encode()).hexdigest()
                if digest not in expected[split] or digest in seen:
                    raise ValueError("JSONL content differs from immutable reviewed membership")
                seen.add(digest)
                example = json.loads(line); messages = example.get("messages")
                if not isinstance(messages, list) or len(messages) < 2 or messages[-1].get("role") != "assistant":
                    raise ValueError("Supervised example must end in a reviewed assistant answer")
                for message in messages:
                    if set(message) != {"role", "content"} or message["role"] not in {"system", "user", "assistant"} or not isinstance(message["content"], str):
                        raise ValueError("Invalid chat message")
                if messages[-2]["role"] != "user":
                    raise ValueError("Supervised answer must follow a user message")
                parsed.append(example)
            examples[split] = parsed
        return manifest, examples


def absolute_file(config: dict, key: str, directory: bool = False) -> Path:
    value = config.get(key)
    if not isinstance(value, str) or not Path(value).is_absolute():
        raise ValueError(f"Configure an absolute {key} path")
    path = Path(value).resolve(strict=True)
    if not (path.is_dir() if directory else path.is_file()):
        raise ValueError(f"Configured {key} has the wrong file type")
    return path


def environment_fingerprint(config: dict):
    """Exact optional environment lock; weights and tools are hashed, never downloaded."""
    base = absolute_file(config, "base_model", True)
    checkout = absolute_file(config, "llama_cpp", True)
    packages = {}
    for distribution in importlib.metadata.distributions():
        name = distribution.metadata.get("Name")
        if not name:
            raise ValueError("An installed distribution has no lockable package identity")
        canonical_name = name.lower().replace("_", "-")
        if canonical_name in packages and packages[canonical_name] != distribution.version:
            raise ValueError("Conflicting installed package versions cannot form a verified environment lock")
        packages[canonical_name] = distribution.version
    def tree_files(directory: Path):
        files = {}
        for path in sorted(directory.rglob("*")):
            if any(part in {".git", ".cache", "__pycache__"} for part in path.relative_to(directory).parts):
                continue
            if path.is_file():
                resolved = path.resolve(strict=True)
                if not resolved.is_relative_to(directory):
                    raise ValueError("Locked model/tool files may not link outside their configured root")
                files[path.relative_to(directory).as_posix()] = sha(resolved)
                if len(files) > 10000:
                    raise ValueError("Environment model/tool tree exceeds the lock file count limit")
        return files
    converter = checkout / "convert_hf_to_gguf.py"
    tool_hashes = {key: sha(absolute_file(config, key)) for key in ("base_gguf", "quantize", "llama_server")}
    tool_hashes["convert_hf_to_gguf.py"] = sha(converter)
    gguf_python = checkout / "gguf-py"
    if gguf_python.is_dir():
        tool_hashes["gguf-py"] = tree_files(gguf_python)
    configuration = {key: value for key, value in config.items() if key != "environment_lock"}
    return {"version": 1, "python": sys.version, "executable": str(Path(sys.executable).resolve()),
            "platform": {"system": platform.system(), "machine": platform.machine()},
            "packages": dict(sorted(packages.items())),
            "configuration_sha256": hashlib.sha256(json.dumps(configuration, sort_keys=True, separators=(",", ":")).encode()).hexdigest(),
            "base_model_files": tree_files(base), "tool_sha256": tool_hashes}


def environment_ready(config: dict, verify_lock: bool = True):
    reasons, versions = [], {}
    if config.get("version") != 1:
        reasons.append("Environment version must be 1")
    for package, expected in PINS.items():
        try:
            actual = importlib.metadata.version(package); versions[package] = actual
            # torch build tags identify the operator-selected CPU/CUDA wheel.
            if actual.split("+")[0] != expected:
                reasons.append(f"{package} must be exactly {expected}")
        except importlib.metadata.PackageNotFoundError:
            reasons.append(f"Missing optional dependency {package}=={expected}")
    for key, directory in (("base_model", True), ("base_gguf", False), ("llama_cpp", True), ("quantize", False), ("llama_server", False)):
        try:
            path = absolute_file(config, key, directory)
            if key == "base_model" and not (path / "config.json").is_file():
                reasons.append("Local Hugging Face base model needs config.json")
            if key == "llama_cpp" and not (path / "convert_hf_to_gguf.py").is_file():
                reasons.append("llama.cpp checkout needs convert_hf_to_gguf.py")
        except (ValueError, OSError) as invalid:
            reasons.append(str(invalid))
    for key, minimum, maximum, default in (("epochs", 1, 10, 1), ("max_seq_length", 128, 8192, 2048), ("lora_rank", 1, 64, 8), ("minimum_test_cases", 1, 1000, 20), ("server_threads", 1, 64, 4), ("max_new_tokens", 1, 4096, 512)):
        value = config.get(key, default)
        if not isinstance(value, int) or isinstance(value, bool) or not minimum <= value <= maximum:
            reasons.append(f"{key} must be an integer in [{minimum},{maximum}]")
    if not 0.000001 <= config.get("learning_rate", 0.0002) <= 0.001:
        reasons.append("learning_rate is outside the allowed range")
    if not 0 <= config.get("minimum_accuracy", 0.8) <= 1 or not 0 <= config.get("maximum_regression", 0.0) <= 0.1:
        reasons.append("Invalid evaluation acceptance policy")
    if verify_lock:
        try:
            locked_path = absolute_file(config, "environment_lock")
            if not reasons and read_json(locked_path, 4 * 1024 * 1024) != environment_fingerprint(config):
                reasons.append("Installed versions, Python/platform, base model, tools or configuration differ from the reviewed environment lock")
        except (ValueError, OSError, KeyError) as invalid:
            reasons.append("A matching environment_lock is required; run --lock-environment after reviewing the isolated environment")
    return {"ready": not reasons, "reasons": reasons, "versions": versions}


def contained(base: Path, relative: str) -> Path:
    path = (base / relative).resolve(strict=True)
    if not path.is_relative_to(base.resolve()) or not path.is_file():
        raise ValueError("Artifact is outside its verified job directory")
    return path


def parent_result(request: dict, expected_type: str):
    path = Path(request["parent_result"]).resolve(strict=True)
    result = read_json(path)
    if result.get("type") != expected_type or result.get("status") != "COMPLETE":
        raise ValueError("Wrong or incomplete parent result")
    artifact = contained(path.parent, result["artifact"])
    if sha(artifact) != result.get("sha256"):
        raise ValueError("Parent artifact checksum mismatch")
    return path.parent, result


def train(config: dict, request: dict, output: Path, examples: dict):
    # Heavy dependencies are imported only for an explicitly enqueued TRAIN operation.
    import torch
    from datasets import Dataset
    from peft import LoraConfig, get_peft_model
    from transformers import AutoModelForCausalLM, AutoTokenizer, DataCollatorForLanguageModeling, Trainer, TrainingArguments
    if any(not examples[s] for s in SPLITS):
        raise ValueError("Training requires nonempty train, validation and independent test scenario groups")
    base = absolute_file(config, "base_model", True)
    tokenizer = AutoTokenizer.from_pretrained(base, local_files_only=True, trust_remote_code=False)
    if not tokenizer.chat_template:
        raise ValueError("Base model must provide its supported chat template")
    tokenizer.pad_token = tokenizer.pad_token or tokenizer.eos_token
    model = AutoModelForCausalLM.from_pretrained(base, local_files_only=True, trust_remote_code=False, torch_dtype=torch.float32)
    model = get_peft_model(model, LoraConfig(r=config.get("lora_rank", 8), lora_alpha=16, lora_dropout=0.05, target_modules="all-linear", task_type="CAUSAL_LM"))
    maximum = config.get("max_seq_length", 2048)
    def tokenize(example):
        # Never silently truncate a reviewed example into a different supervision target.
        rendered = tokenizer.apply_chat_template(example["messages"], tokenize=False, add_generation_prompt=False)
        tokens = tokenizer(rendered, truncation=False)
        if len(tokens["input_ids"]) > maximum:
            raise ValueError("A reviewed example exceeds max_seq_length; choose a supported context before training")
        return tokens
    data = {split: Dataset.from_list(examples[split]).map(tokenize, remove_columns=["messages"]) for split in ("train", "validation")}
    args = TrainingArguments(output_dir=str(output / "checkpoints"), num_train_epochs=config.get("epochs", 1), learning_rate=config.get("learning_rate", 0.0002), per_device_train_batch_size=1, per_device_eval_batch_size=1, gradient_accumulation_steps=4, eval_strategy="epoch", save_strategy="no", logging_strategy="no", report_to=[], seed=42, data_seed=42, dataloader_num_workers=0, use_cpu=not torch.cuda.is_available())
    trainer = Trainer(model=model, args=args, train_dataset=data["train"], eval_dataset=data["validation"], data_collator=DataCollatorForLanguageModeling(tokenizer, mlm=False))
    trainer.train(); validation = trainer.evaluate()
    model.save_pretrained(output / "adapter", safe_serialization=True); tokenizer.save_pretrained(output / "adapter")
    merged = model.merge_and_unload(); merged.save_pretrained(output / "merged", safe_serialization=True); tokenizer.save_pretrained(output / "merged")
    model_files = {str(path.relative_to(output)): sha(path) for path in sorted((output / "merged").rglob("*")) if path.is_file()}
    locked = read_json(absolute_file(config, "environment_lock"), 4 * 1024 * 1024)
    identity = {"name": base.name, "config_sha256": sha(base / "config.json"), "files_manifest_sha256": hashlib.sha256(json.dumps(locked["base_model_files"], sort_keys=True, separators=(",", ":")).encode()).hexdigest(), "environment_lock_sha256": sha(absolute_file(config, "environment_lock"))}
    return {"artifact": "adapter/adapter_model.safetensors", "merged_directory": "merged", "merged_files": model_files, "base_model_identity": identity, "base_config_sha256": identity["config_sha256"], "validation_loss": float(validation["eval_loss"]), "usable_in_runtime": False}


def run_checked(command: list[str], timeout: int):
    # Argument arrays only. No shell or browser-supplied command strings.
    subprocess.run(command, check=True, shell=False, timeout=timeout, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def convert(config: dict, request: dict, output: Path):
    previous, result = parent_result(request, "TRAIN")
    if not isinstance(result.get("base_model_identity"), dict):
        raise ValueError("Parent training result has no verified base model identity")
    merged = (previous / result["merged_directory"]).resolve(strict=True)
    if not merged.is_relative_to(previous) or not merged.is_dir():
        raise ValueError("Merged model directory escapes its verified job")
    files = result.get("merged_files", {})
    if not files:
        raise ValueError("Parent training run has no merged model checksums")
    for relative, expected in files.items():
        if sha(contained(previous, relative)) != expected:
            raise ValueError("Merged base/adapter artifact was modified")
    converter = absolute_file(config, "llama_cpp", True) / "convert_hf_to_gguf.py"
    intermediate, candidate = output / "candidate-f16.gguf", output / "candidate-Q4_K_M.gguf"
    run_checked([sys.executable, str(converter), str(merged), "--outfile", str(intermediate), "--outtype", "f16"], 3600)
    run_checked([str(absolute_file(config, "quantize")), str(intermediate), str(candidate), "Q4_K_M"], 3600)
    with candidate.open("rb") as stream:
        magic = stream.read(4)
    if magic != b"GGUF":
        raise ValueError("Quantizer did not produce GGUF")
    locked = read_json(absolute_file(config, "environment_lock"), 4 * 1024 * 1024)
    return {"artifact": candidate.name, "quantization": "Q4_K_M", "usable_in_runtime": False, "evaluation_required": True,
            "base_model_identity": result["base_model_identity"], "base_config_sha256": result["base_config_sha256"],
            "baseline_gguf_sha256": locked["tool_sha256"]["base_gguf"],
            "parent_train_result_sha256": sha(Path(request["parent_result"])), "source_adapter_sha256": result["sha256"]}


def canonical(value: str):
    try:
        return json.dumps(json.loads(value), sort_keys=True, separators=(",", ":"))
    except (ValueError, TypeError):
        return value.strip()


def score_model(config: dict, model: Path, cases: list[dict], deadline: float):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0)); port = sock.getsockname()[1]
    command = [str(absolute_file(config, "llama_server")), "--model", str(model), "--host", "127.0.0.1", "--port", str(port), "--ctx-size", str(config.get("max_seq_length", 2048)), "--threads", str(config.get("server_threads", 4)), "--parallel", "1", "--no-webui", "--log-disable"]
    server = subprocess.Popen(command, shell=False, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    endpoint = f"http://127.0.0.1:{port}"
    try:
        while time.monotonic() < deadline:
            if server.poll() is not None:
                raise ValueError("Evaluation llama-server exited before readiness")
            try:
                with urllib.request.urlopen(endpoint + "/health", timeout=1) as response:
                    if response.status == 200:
                        break
            except (OSError, urllib.error.URLError):
                time.sleep(0.2)
        else:
            raise TimeoutError("Evaluation model readiness timeout")
        matches, records = 0, []
        for ordinal, case in enumerate(cases):
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise TimeoutError("Evaluation deadline reached")
            body = json.dumps({"messages": case["messages"][:-1], "temperature": 0, "seed": 42, "max_tokens": config.get("max_new_tokens", 512), "stream": False}).encode()
            request = urllib.request.Request(endpoint + "/v1/chat/completions", data=body, headers={"Content-Type": "application/json"})
            with urllib.request.urlopen(request, timeout=min(120, remaining)) as response:
                raw = response.read(1024 * 1024 + 1)
            if len(raw) > 1024 * 1024:
                raise ValueError("Evaluation response exceeds size limit")
            answer = json.loads(raw)["choices"][0]["message"]["content"]
            matched = canonical(answer) == canonical(case["messages"][-1]["content"])
            matches += int(matched); records.append({"ordinal": ordinal, "exact_match": matched})
        return {"cases": len(cases), "exact_matches": matches, "accuracy": matches / len(cases), "records": records}
    finally:
        server.kill(); server.wait(timeout=10)


def evaluate(config: dict, request: dict, output: Path, examples: dict):
    previous, result = parent_result(request, "CONVERT"); candidate = contained(previous, result["artifact"])
    cases = examples["test"]
    if len(cases) < config.get("minimum_test_cases", 20):
        raise ValueError("Not enough independent held-out test examples for configured acceptance policy")
    baseline = absolute_file(config, "base_gguf")
    timeout = min(7200, max(60, int(config.get("evaluation_timeout_seconds", 900))))
    baseline_score = score_model(config, baseline, cases, time.monotonic() + timeout)
    candidate_score = score_model(config, candidate, cases, time.monotonic() + timeout)
    accepted = candidate_score["accuracy"] >= config.get("minimum_accuracy", 0.8) and candidate_score["accuracy"] >= baseline_score["accuracy"] - config.get("maximum_regression", 0.0)
    report = {"baseline_sha256": sha(baseline), "candidate_sha256": sha(candidate), "baseline": baseline_score, "candidate": candidate_score, "accepted": accepted, "metric": "exact answer match after JSON canonicalization or text trim", "activation": "manual administrator review required; no automatic activation"}
    (output / "evaluation.json").write_text(json.dumps(report, sort_keys=True), encoding="utf-8")
    return {"artifact": "evaluation.json", "accepted": accepted, "baseline_accuracy": baseline_score["accuracy"], "candidate_accuracy": candidate_score["accuracy"], "usable_in_runtime": False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true"); parser.add_argument("--validate", type=Path)
    parser.add_argument("--lock-environment", type=Path)
    parser.add_argument("--environment", type=Path); parser.add_argument("--request", type=Path); parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.validate:
        manifest, _ = validate_dataset(args.validate); print(json.dumps({"valid": True, "counts": manifest["counts"]})); return
    if not args.environment:
        raise ValueError("A trusted environment JSON is required")
    config = read_json(args.environment)
    if args.lock_environment:
        if not args.lock_environment.is_absolute():
            raise ValueError("Environment lock output must be an absolute path")
        if Path(config.get("environment_lock", "")).resolve() != args.lock_environment.resolve():
            raise ValueError("Lock output must match the trusted environment_lock setting")
        if any(args.lock_environment.resolve().is_relative_to(absolute_file(config, key, True)) for key in ("base_model", "llama_cpp")):
            raise ValueError("Environment lock must be outside the model and tool trees it hashes")
        check = environment_ready(config, verify_lock=False)
        if not check["ready"]:
            print(json.dumps(check)); raise ValueError("Cannot lock an incomplete optional environment")
        lock = environment_fingerprint(config)
        temporary = args.lock_environment.with_suffix(".tmp"); temporary.write_text(json.dumps(lock, sort_keys=True, indent=2), encoding="utf-8"); temporary.replace(args.lock_environment)
        print(json.dumps({"locked": True, "packages": len(lock["packages"]), "base_files": len(lock["base_model_files"])})); return
    check = environment_ready(config)
    if args.check:
        print(json.dumps(check)); return
    if not check["ready"]:
        raise ValueError("Optional environment readiness failed")
    environment_hash = sha(args.environment)
    lock_hash = sha(absolute_file(config, "environment_lock"))
    if not args.request or not args.output:
        raise ValueError("Job request and output directory are required")
    request = read_json(args.request); output = args.output.resolve(strict=True)
    if request.get("version") != 1 or request.get("type") not in {"TRAIN", "CONVERT", "EVALUATE"}:
        raise ValueError("Invalid operation request")
    archive = Path(request["dataset_zip"]).resolve(strict=True)
    manifest, examples = validate_dataset(archive, request["dataset_sha256"])
    if manifest.get("datasetId") != request.get("dataset_id"):
        raise ValueError("Dataset identity mismatch")
    operation = request["type"]
    # A reclaimed lease starts clean and never mixes partial model shards with a prior attempt.
    attempt = Path(tempfile.mkdtemp(prefix="attempt-", dir=output))
    result = train(config, request, attempt, examples) if operation == "TRAIN" else convert(config, request, attempt) if operation == "CONVERT" else evaluate(config, request, attempt, examples)
    result["artifact"] = str(Path(attempt.name) / result["artifact"])
    if "merged_directory" in result:
        result["merged_directory"] = str(Path(attempt.name) / result["merged_directory"])
        result["merged_files"] = {str(Path(attempt.name) / relative): digest for relative, digest in result["merged_files"].items()}
    if environment_hash != sha(args.environment) or lock_hash != sha(absolute_file(config, "environment_lock")):
        raise ValueError("Trusted environment or reviewed lock changed during the operation")
    result.update({"type": operation, "status": "COMPLETE", "sha256": sha(contained(output, result["artifact"])), "dataset_sha256": request["dataset_sha256"], "environment_sha256": environment_hash, "environment_lock_sha256": lock_hash, "dependencies": check["versions"]})
    temporary = output / ".result.tmp"; temporary.write_text(json.dumps(result, sort_keys=True), encoding="utf-8"); temporary.replace(output / "result.json")


if __name__ == "__main__":
    try:
        main()
    except Exception as failure:
        # Do not print prompts, generated answers, credentials or private environment paths.
        print(json.dumps({"error": type(failure).__name__, "message": "Optional operation failed; validate dataset and fixed local environment"}), file=sys.stderr)
        raise SystemExit(1)
