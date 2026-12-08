#!/usr/bin/env python3
"""
Lyne ADAS accuracy regression gate.

Compares two parked range check exports (in-app: Calibrate -> Range check) bucket by
bucket and fails when the newer one is measurably worse than the baseline.
Python 3.8+, standard library only.

  check     python tools/regression_check.py --baseline rangecheck_old.csv --check rangecheck_new.csv
  selftest  python tools/regression_check.py --selftest

A bucket is 5 m of true gap. Per bucket the gate compares the mean absolute error of
median_m against true_m, and calls it a regression when the check is worse than the
baseline by more than max(--tolerance-pct % of the baseline MAE, --tolerance-m metres)
-- the wider of the two, so a noisy baseline does not trip on rounding. The sample
count of a bucket is the sum of its samples column; under 3 readings it is skipped.

Exit codes: 0 = PASS, 1 = REGRESSION, 2 = bad input.
"""
from __future__ import annotations

import argparse
import csv
import math
import os
import random
import sys
import tempfile
from dataclasses import dataclass
from typing import Dict, List, Optional, Tuple

HEADER = ("t_ms", "true_m", "median_m", "p10_m", "p90_m", "sigma_m", "samples")
BIN_M = 5.0
MIN_BUCKET_SAMPLES = 3
EXIT_OK, EXIT_REGRESSION, EXIT_FORMAT = 0, 1, 2


# ----------------------------------------------------------------------------- input

class InputError(Exception):
    """Malformed input CSV; reported as exit code 2."""


@dataclass
class Row:
    t_ms: float
    true_m: float
    median_m: float
    p10_m: float
    p90_m: float
    sigma_m: float
    samples: int


@dataclass
class Bucket:
    lo: float
    rows: int
    samples: int
    mae: float
    max_err: float
    p10_spread: float
    p90_spread: float


def fnum(where: str, cell: str) -> float:
    try:
        v = float(cell.strip())
    except ValueError:
        raise InputError(f"{where}: {cell!r} is not a number")
    if not math.isfinite(v):
        raise InputError(f"{where}: {cell!r} is not a finite number")
    return v


def read_rangecheck(path: str) -> List[Row]:
    try:
        with open(path, newline="", encoding="utf-8-sig") as f:
            records = [r for r in csv.reader(f) if any((c or "").strip() for c in r)]
    except OSError as exc:
        raise InputError(f"{path}: cannot read ({exc.strerror or exc})")
    except UnicodeDecodeError:
        raise InputError(f"{path}: not UTF-8 text")
    if not records:
        raise InputError(f"{path}: file is empty")

    found = tuple((c or "").strip().lower() for c in records[0])
    if found != HEADER:
        raise InputError(f"{path}: wrong header\n"
                         f"  expected: {','.join(HEADER)}\n"
                         f"  found:    {','.join(found) or '(no header)'}\n"
                         f"  a Range check export starts with exactly that header (RangeCheck.kt:84)")

    rows: List[Row] = []
    for i, rec in enumerate(records[1:], start=1):
        if len(rec) != len(HEADER):
            raise InputError(f"{path}: data row {i} has {len(rec)} fields, expected {len(HEADER)}")
        nums = [fnum(f"{path}: data row {i}, column {name}", cell) for name, cell in zip(HEADER, rec)]
        if nums[1] <= 0:
            raise InputError(f"{path}: data row {i}: true_m must be > 0, got {nums[1]!r}")
        if nums[6] < 0 or nums[6] != int(nums[6]):
            raise InputError(f"{path}: data row {i}: samples must be a whole number >= 0, got {nums[6]!r}")
        rows.append(Row(*nums[:6], int(nums[6])))
    if not rows:
        raise InputError(f"{path}: header only, no measurements")
    return rows


# ----------------------------------------------------------------------------- analysis

def bucketize(rows: List[Row]) -> Dict[float, Bucket]:
    """Group measurements into 5 m bins of true distance, keyed by the bin start."""
    groups: Dict[float, List[Row]] = {}
    for r in rows:
        groups.setdefault(math.floor(r.true_m / BIN_M) * BIN_M, []).append(r)
    out: Dict[float, Bucket] = {}
    for lo, rs in groups.items():
        n = len(rs)
        abs_err = [abs(r.median_m - r.true_m) for r in rs]
        out[lo] = Bucket(
            lo=lo,
            rows=n,
            samples=sum(r.samples for r in rs),
            mae=sum(abs_err) / n,
            max_err=max(abs_err),
            p10_spread=sum(r.median_m - r.p10_m for r in rs) / n,
            p90_spread=sum(r.p90_m - r.median_m for r in rs) / n,
        )
    return out


def table(headers: List[str], rows: List[List[str]]) -> str:
    widths = [max(len(h), *(len(r[i]) for r in rows)) if rows else len(h) for i, h in enumerate(headers)]
    line = lambda cells: "| " + " | ".join(c.ljust(w) for c, w in zip(cells, widths)) + " |"
    sep = "|" + "|".join("-" * (w + 2) for w in widths) + "|"
    return "\n".join([line(headers), sep] + [line(r) for r in rows])


def evaluate(baseline_path: str, check_path: str, tol_pct: float, tol_m: float) -> Tuple[int, List[str], Optional[str]]:
    """Compare two exports. Returns (exit code, stdout lines, error text)."""
    try:
        base_rows = read_rangecheck(baseline_path)
        check_rows = read_rangecheck(check_path)
    except InputError as exc:
        return EXIT_FORMAT, [], str(exc)

    base, check = bucketize(base_rows), bucketize(check_rows)
    lines = [
        "== Lyne ADAS accuracy regression gate ==",
        f"baseline:  {baseline_path} ({len(base_rows)} checks, {len(base)} buckets)",
        f"check:     {check_path} ({len(check_rows)} checks, {len(check)} buckets)",
        f"tolerance: {tol_pct:g}% of the baseline bucket MAE or {tol_m:g} m, wider of the two wins",
        "",
    ]

    table_rows: List[List[str]] = []
    details: List[str] = []
    compared = regressions = skipped = 0
    for lo in sorted(set(base) | set(check)):
        b, c = base.get(lo), check.get(lo)
        label = f"{lo:.0f}-{lo + BIN_M:.0f}"
        b_mae = f"{b.mae:.2f}" if b else "-"
        if c is None:
            skipped += 1
            details.append(f"note: bin {label} m is in the baseline but not in the check; no verdict")
            table_rows.append([label, "0", "0", "-", "-", "-", b_mae, "-", "-", "not in check"])
            continue
        row = [label, str(c.rows), str(c.samples), f"{c.mae:.2f}", f"{c.max_err:.2f}",
               f"{c.p10_spread:.2f}/{c.p90_spread:.2f}"]
        if c.samples < MIN_BUCKET_SAMPLES:
            skipped += 1
            details.append(f"note: bin {label} m has {c.samples} readings in the check "
                           f"(need {MIN_BUCKET_SAMPLES}); accuracy not judged")
            table_rows.append(row + [b_mae, "-", "-", "insufficient"])
            continue
        if b is None:
            skipped += 1
            details.append(f"note: bin {label} m is not in the baseline yet; nothing to compare")
            table_rows.append(row + ["-", "-", "-", "no baseline"])
            continue

        threshold = max(tol_pct / 100.0 * b.mae, tol_m)
        delta = c.mae - b.mae
        compared += 1
        if delta > threshold:
            regressions += 1
            rel = f"{100.0 * delta / b.mae:+.0f}%" if b.mae > 0 else "n/a"
            details.append(f"REGRESSION bin {label} m: MAE {c.mae:.2f} m vs baseline {b.mae:.2f} m "
                           f"({delta:+.2f} m, {rel}) over the {threshold:.2f} m threshold")
            table_rows.append(row + [f"{b.mae:.2f}", f"{delta:+.2f}", f"{threshold:.2f}", "REGRESSION"])
        else:
            table_rows.append(row + [f"{b.mae:.2f}", f"{delta:+.2f}", f"{threshold:.2f}", "ok"])

    lines.append(table(["bin (m)", "checks", "readings", "MAE m", "max err m", "p10/p90 spread m",
                        "baseline MAE m", "delta m", "threshold m", "verdict"], table_rows))
    lines.append("")
    if details:
        lines.extend(details)
        lines.append("")
    lines.append(f"summary: {compared} buckets compared, {skipped} skipped, {regressions} regressions")
    lines.append("")
    lines.append("REGRESSION" if regressions else "PASS")
    return (EXIT_REGRESSION if regressions else EXIT_OK), lines, None


# ----------------------------------------------------------------------------- selftest

def write_synthetic(path: str, scale: float, header: bool = True, seed: int = 11) -> None:
    """4 checks at each of 6 gaps, so every 5 m bucket clears the sample floor."""
    rnd = random.Random(seed)
    out = [",".join(HEADER)] if header else []
    t = 1735689600000
    for gap in (5.0, 10.0, 15.0, 20.0, 30.0, 40.0):
        for _ in range(4):
            median = gap * (1.0 + rnd.uniform(-0.01, 0.01)) * scale
            half = 0.03 * gap + 0.10
            out.append(f"{t},{gap:.2f},{median:.3f},{median - half:.3f},{median + half:.3f},{0.05 * gap:.3f},50")
            t += 300000
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(out) + "\n")


def cmd_selftest() -> int:
    tmp = tempfile.mkdtemp(prefix="lyne_regression_")
    good, worse, headerless = (os.path.join(tmp, n) for n in ("baseline.csv", "degraded.csv", "headerless.csv"))
    ok = True

    def check(name: str, cond: bool, detail: str) -> None:
        nonlocal ok
        ok &= bool(cond)
        print(f"[{'ok' if cond else 'FAIL'}] {name}: {detail}")

    try:
        write_synthetic(good, 1.0)
        write_synthetic(worse, 1.3)
        write_synthetic(headerless, 1.0, header=False)

        code, lines, err = evaluate(good, good, 25.0, 1.0)
        check("same input as baseline", code == EXIT_OK and bool(lines) and lines[-1] == "PASS",
              f"exit {code}, last line {lines[-1] if lines else err!r}")

        code, lines, err = evaluate(good, worse, 25.0, 1.0)
        flagged = sum(1 for s in lines if s.startswith("REGRESSION bin"))
        check("median_m shifted +30%", code == EXIT_REGRESSION and bool(lines) and lines[-1] == "REGRESSION" and flagged > 0,
              f"exit {code}, {flagged} buckets flagged, last line {lines[-1] if lines else err!r}")

        code, lines, err = evaluate(headerless, headerless, 25.0, 1.0)
        check("missing header", code == EXIT_FORMAT and bool(err) and "wrong header" in str(err),
              f"exit {code}, {str(err).splitlines()[0] if err else 'no message'}")
    finally:
        for path in (good, worse, headerless):
            if os.path.exists(path):
                os.remove(path)
        os.rmdir(tmp)

    print("SELFTEST " + ("PASS" if ok else "FAIL"))
    return EXIT_OK if ok else EXIT_REGRESSION


# ----------------------------------------------------------------------------- cli

def main(argv: Optional[List[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--baseline", help="known-good range check export (CSV)")
    ap.add_argument("--check", help="range check export to gate")
    ap.add_argument("--tolerance-pct", type=float, default=25.0,
                    help="allowed MAE growth per bucket, percent of the baseline (default 25)")
    ap.add_argument("--tolerance-m", type=float, default=1.0,
                    help="allowed MAE growth per bucket, in metres (default 1.0)")
    ap.add_argument("--selftest", action="store_true", help="verify the gate on built-in synthetic data")
    args = ap.parse_args(argv)

    if args.selftest:
        return cmd_selftest()
    if not args.baseline or not args.check:
        ap.print_usage(sys.stderr)
        print("error: pass --baseline and --check, or --selftest", file=sys.stderr)
        return EXIT_FORMAT

    code, lines, err = evaluate(args.baseline, args.check, args.tolerance_pct, args.tolerance_m)
    for s in lines:
        print(s)
    if err:
        print(f"error: {err}", file=sys.stderr)
    return code


if __name__ == "__main__":
    sys.exit(main())
