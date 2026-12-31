"""Select one existing phone status in a user-exported JSON document."""
import argparse
import json
from pathlib import Path

def select(path, choice=None):
    if path.stat().st_size > 8192:
        raise ValueError("Oversized file")
    record = json.loads(path.read_text(encoding="utf-8"))
    options = record["statuses"]
    if record["schema"] != 1 or not isinstance(options, list) or not all(isinstance(s,str) for s in options):
        raise ValueError("Invalid export")
    if choice is not None:
        if choice and choice not in options:
            raise ValueError("Choose an existing phone status")
        record["selected"] = choice
        encoded = json.dumps(record,ensure_ascii=False,separators=(",",":")).encode("utf-8")
        if len(encoded) > 8192:
            raise ValueError("Too many options")
        path.write_bytes(encoded)
    return record

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("document",type=Path)
    parser.add_argument("--select")
    args = parser.parse_args()
    print(select(args.document,args.select))
