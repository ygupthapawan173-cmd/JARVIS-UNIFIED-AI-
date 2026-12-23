"""Pick a closed, pre-close archived forecast despite delayed scheduled runs."""
import datetime
import io
import json
import os
import pathlib
import subprocess
import time
import zipfile

from prospective_score import STEP, SYMBOLS

HISTORY = "quant-real-market-history.yml"
ARTIFACT = "quant-real-history-evaluation"


def api(path, binary=False):
    endpoint = f"repos/{os.environ['GITHUB_REPOSITORY']}/actions/{path}"
    data = subprocess.check_output(["gh", "api", endpoint])
    return data if binary else json.loads(data)


def archived_ms(item):
    stamp = datetime.datetime.fromisoformat(item["created_at"].replace("Z", "+00:00"))
    return int(stamp.timestamp() * 1000)


def read_evaluation(item):
    raw = api(f"artifacts/{int(item['id'])}/zip", binary=True)
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        info = z.getinfo("evaluation.json")
        if info.file_size > 2_000_000:
            raise ValueError("oversized evaluation")
        return z.read(info)


def eligible(data, archived, now):
    if data["status"] != "retrospective_public_market_validation" or data["interval"] != "1h":
        raise ValueError("unexpected evaluation format")
    records = data["reports"]
    if sorted(r["symbol"] for r in records) != sorted(SYMBOLS):
        raise ValueError("unexpected report set")
    for r in records:
        last = int(r["last_closed_at_ms"])
        target = int(r["target_close_at_ms"])
        if target != last + STEP:
            raise ValueError("unexpected horizon")
        if not last < int(r["capture_at_ms"]) <= int(r["issued_at_ms"]) <= archived < target < now:
            return False
    return True


def select(repo, now, requested=None):
    if requested is not None:
        ids = [int(requested)]
    else:
        runs = api(f"workflows/{HISTORY}/runs?branch=main&event=schedule&status=success&per_page=20")
        ids = [int(r["id"]) for r in runs["workflow_runs"]]
    for run_id in ids:
        run = api(f"runs/{run_id}")
        if not (run["id"] == run_id and run["name"] == "Quant public market history validation"
                and run["path"] == f".github/workflows/{HISTORY}"
                and run["head_branch"] == "main" and run["conclusion"] == "success"
                and run["head_repository"]["full_name"] == repo
                and (requested is not None or run["event"] == "schedule")):
            raise ValueError("untrusted capture run")
        items = api(f"runs/{run_id}/artifacts?per_page=100")["artifacts"]
        matches = [a for a in items if a["name"] == ARTIFACT and not a["expired"]]
        if not matches:
            continue
        if len(matches) != 1:
            raise ValueError("ambiguous capture artifact")
        item = matches[0]
        archived = archived_ms(item)
        if requested is None and not 0 <= now - archived <= 48 * STEP:
            continue
        raw = read_evaluation(item)
        if eligible(json.loads(raw), archived, now):
            return run_id, archived, raw
        print(f"Skipping capture {run_id}: archive or target timing is ineligible")
    raise ValueError("No eligible archived forecast for a closed target")


if __name__ == "__main__":
    requested = os.environ["RUN_ID"] if os.environ["EVENT_NAME"] == "workflow_dispatch" else None
    selected, stamp, payload = select(os.environ["GITHUB_REPOSITORY"], int(time.time()*1000), requested)
    print(f"Selected capture {selected}, archive timestamp {stamp}")
    pathlib.Path("capture").mkdir(exist_ok=True)
    pathlib.Path("capture/evaluation.json").write_bytes(payload)
    with open(os.environ["GITHUB_OUTPUT"], "a") as out:
        out.write(f"run_id={selected}\ncreated_ms={stamp}\n")
