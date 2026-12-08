#!/usr/bin/env python3
"""
Lyne ADAS dataset ingest.

Files real exports from the phone into one archive directory with a manifest, so the
accuracy regression gate always has something honest to compare against.
Python 3.8+, standard library only.

  rangecheck.csv   Calibrate -> Range check      -> <out>/rangecheck/YYYYMMDD-HHMMSS-<name>
  accuracy*.csv    Settings -> accuracy log      -> <out>/accuracy/YYYYMMDD-HHMMSS-<name>

Files are classified by their header (RangeCheck.kt:84, AccuracyLogger.kt:31), not by
name, so lead_*.csv from the app lands in accuracy/ too. Anything else is listed under
"rejected" in the manifest with the reason; nothing throws.

manifest.json is appended to, never rewritten: a sha256 that is already recorded is
skipped, so rerunning on the same folder changes nothing.

Examples
  python tools/dataset_ingest.py --in phone_export/ --out data/ --device "test car"
  python tools/dataset_ingest.py --in rangecheck.csv accuracy_20260112_101530.csv --out data/
  python tools/dataset_ingest.py --in tools/baselines --out /tmp/archive --provenance synthetic
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
import sys
from datetime import datetime
from typing import Any, Dict, List, Optional, Tuple

RANGECHECK_HEADER = ("t_ms", "true_m", "median_m", "p10_m", "p90_m", "sigma_m", "samples")
ACCURACY_HEADER = ("t_ms", "speed_kph", "lead_id", "distance_m", "sigma_m", "closing_mps",
                   "ttc_s", "headway_s", "fcw", "conf", "horizon_y", "height_scale")
KINDS = {"rangecheck": RANGECHECK_HEADER, "accuracy": ACCURACY_HEADER}
MANIFEST = "manifest.json"


def fail(message: str) -> None:
    """Usage or manifest problem: exit code 2, like the regression gate."""
    print(f"error: {message}", file=sys.stderr)
    raise SystemExit(2)


# ----------------------------------------------------------------------------- reading

def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_header(path: str) -> Tuple[Tuple[str, ...], int]:
    """Normalized header tuple plus the number of non-empty data rows."""
    with open(path, "rb") as f:
        text = f.read().decode("utf-8-sig", errors="replace")
    records = [r for r in csv.reader(text.splitlines()) if any((c or "").strip() for c in r)]
    if not records:
        raise ValueError("file is empty")
    return tuple((c or "").strip().lower() for c in records[0]), len(records) - 1


def classify(header: Tuple[str, ...]) -> Optional[str]:
    for kind, want in KINDS.items():
        if header == want:
            return kind
    return None


def mismatch_reason(header: Tuple[str, ...]) -> str:
    parts = []
    for kind, want in KINDS.items():
        missing = [c for c in want if c not in header]
        extra = [c for c in header if c not in want]
        if not missing and not extra:
            parts.append(f"{kind}: same {len(want)} columns in a different order")
            continue
        detail = f"{kind}: {len(want)} columns"
        if missing:
            detail += f", missing {missing}"
        if extra:
            detail += f", unexpected {extra}"
        parts.append(detail)
    return f"header mismatch (found {len(header)} columns) -- " + "; ".join(parts)


# ----------------------------------------------------------------------------- manifest

def load_manifest(path: str) -> Dict[str, Any]:
    if not os.path.exists(path):
        return {"version": 1, "tool": "tools/dataset_ingest.py", "entries": [], "rejected": []}
    try:
        with open(path, encoding="utf-8") as f:
            manifest = json.load(f)
    except (OSError, ValueError) as exc:
        fail(f"{path} is not valid manifest JSON ({exc}); move it aside and rerun")
    if not isinstance(manifest, dict):
        fail(f"{path} does not hold a manifest object")
    manifest.setdefault("version", 1)
    manifest.setdefault("tool", "tools/dataset_ingest.py")
    manifest.setdefault("entries", [])
    manifest.setdefault("rejected", [])
    return manifest


def save_manifest(path: str, manifest: Dict[str, Any]) -> None:
    manifest["version"] = 1
    manifest["tool"] = "tools/dataset_ingest.py"
    manifest["updated"] = datetime.now().astimezone().isoformat(timespec="seconds")
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
        f.write("\n")
    os.replace(tmp, path)


def unique_path(path: str) -> str:
    if not os.path.exists(path):
        return path
    root, ext = os.path.splitext(path)
    i = 2
    while os.path.exists(f"{root}-{i}{ext}"):
        i += 1
    return f"{root}-{i}{ext}"


# ----------------------------------------------------------------------------- ingest

def ingest_file(src: str, out: str, stamp: str, device: str, provenance: str,
                manifest: Dict[str, Any]) -> Tuple[str, str]:
    """Archive one file, or record why it was refused. Returns (action, message)."""
    name = os.path.basename(src)
    try:
        digest = sha256_of(src)
    except OSError as exc:
        return "rejected", f"{name}: cannot read ({exc.strerror or exc})"

    if any(e.get("sha256") == digest for e in manifest["entries"]):
        return "duplicate", f"{name}: sha256 {digest[:12]} is already archived"
    if any(r.get("sha256") == digest for r in manifest["rejected"]):
        return "duplicate", f"{name}: sha256 {digest[:12]} was already rejected"

    try:
        header, rows = read_header(src)
    except (OSError, ValueError) as exc:
        manifest["rejected"].append({"source_name": name, "sha256": digest, "header_ok": False,
                                     "reason": f"unreadable: {exc}"})
        return "rejected", f"{name}: unreadable ({exc})"

    kind = classify(header)
    if kind is None:
        reason = mismatch_reason(header)
        manifest["rejected"].append({"source_name": name, "sha256": digest, "header_ok": False,
                                     "found_header": list(header), "reason": reason})
        return "rejected", f"{name}: {reason}"

    dest_dir = os.path.join(out, kind)
    os.makedirs(dest_dir, exist_ok=True)
    dest = unique_path(os.path.join(dest_dir, f"{stamp}-{name}"))
    with open(src, "rb") as fi, open(dest, "wb") as fo:      # byte copy: keeps LF, never adds a BOM
        for chunk in iter(lambda: fi.read(1 << 20), b""):
            fo.write(chunk)

    archived = os.path.relpath(dest, out).replace(os.sep, "/")
    manifest["entries"].append({
        "archived": archived,
        "source_name": name,
        "kind": kind,
        "sha256": digest,
        "rows": rows,
        "header_ok": True,
        "header": list(header),
        "device": device,
        "provenance": provenance,
        "ingested_at": datetime.now().astimezone().isoformat(timespec="seconds"),
    })
    return "archived", f"{archived} ({rows} rows, sha256 {digest[:12]})"


def collect(paths: List[str], out: str) -> List[str]:
    """Expand directories into their CSVs; explicit files are taken as given."""
    out_abs = os.path.abspath(out)
    files: List[str] = []
    for path in paths:
        if os.path.isdir(path):
            for root, dirs, names in os.walk(path):
                dirs[:] = sorted(d for d in dirs
                                 if os.path.abspath(os.path.join(root, d)) != out_abs)
                for n in sorted(names):
                    if n.lower().endswith(".csv"):
                        files.append(os.path.join(root, n))
        elif os.path.isfile(path):
            files.append(path)
        else:
            fail(f"--in {path}: no such file or directory")
    return files


# ----------------------------------------------------------------------------- cli

def main(argv: Optional[List[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--in", dest="sources", nargs="+", required=True, metavar="PATH",
                    help="directory to scan (all *.csv, recursive) and/or individual CSV files")
    ap.add_argument("--out", required=True, help="archive directory (created if missing)")
    ap.add_argument("--device", default="", help="device or vehicle label recorded for every file")
    ap.add_argument("--provenance", default="field", choices=("field", "synthetic"),
                    help="where the data came from (default: field)")
    args = ap.parse_args(argv)

    files = collect(args.sources, args.out)
    if not files:
        print(f"error: no CSV found in {args.sources}", file=sys.stderr)
        return 2

    os.makedirs(args.out, exist_ok=True)
    manifest_path = os.path.join(args.out, MANIFEST)
    manifest = load_manifest(manifest_path)
    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    counts = {"archived": 0, "duplicate": 0, "rejected": 0}

    for src in files:
        action, message = ingest_file(src, args.out, stamp, args.device, args.provenance, manifest)
        counts[action] += 1
        print(f"{action:9s} {message}")

    save_manifest(manifest_path, manifest)
    print(f"manifest: {manifest_path}  entries={len(manifest['entries'])} "
          f"rejected={len(manifest['rejected'])}  this run: archived={counts['archived']} "
          f"duplicate={counts['duplicate']} rejected={counts['rejected']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
