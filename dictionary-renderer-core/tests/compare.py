"""Compare corpus benchmark CSV files from the same samples, widths and fonts."""
import argparse
import csv
import statistics
from pathlib import Path

PHASES = ("prep", "style", "plan", "measure", "layout", "raster", "total")
CHECKS = ("elements", "runs", "unresolved", "unsupported", "prepared", "commands", "pixels")


def read(path):
    result = {}
    with path.open(newline="", encoding="utf-8") as stream:
        for row in csv.DictReader(stream):
            key = (row["id"], row["start"], row["count"])
            if key in result or not row["pixels"]:
                raise ValueError(f"Duplicate or incomplete batch {key} in {path}")
            result[key] = row
    if not result:
        raise ValueError(f"No batches in {path}")
    return result


def compare(reference, candidate, strict):
    before, after = read(reference), read(candidate)
    if before.keys() != after.keys():
        raise ValueError("Batch IDs, offsets or counts differ")
    count = sum(int(key[2]) for key in before)
    print(f"{count} definitions across {len(before)} batches")
    print("phase        before ms     after ms     change")
    for name in PHASES:
        times = [sum(float(r[name + "_us"]) for r in rows.values()) / 1000 for rows in (before, after)]
        delta = f"{(times[1] / times[0] - 1):+.1%}" if times[0] else "n/a"
        print(f"{name:10} {times[0]:11.2f} {times[1]:12.2f} {delta:>10}")
    for rows in (before, after):
        averages = sorted(float(row["total_us"]) / int(row["count"]) for row in rows.values())
        print(f"Batch averages per entry in µs   p50 {statistics.median(averages):.1f}  "
              f"p95 {averages[int(.95 * len(averages))]:.1f}")
    failed = False
    for name in CHECKS:
        diff = [key for key in before if before[key][name] != after[key][name]]
        example = f"  first batch {diff[0]}" if diff else ""
        print(f"{name:12} {len(diff)} changed batches{example}")
        failed |= bool(diff)
    return 1 if strict and failed else 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--strict", action="store_true", help="Fail on any digest or diagnostic change")
    args = parser.parse_args()
    raise SystemExit(compare(args.reference, args.candidate, args.strict))
