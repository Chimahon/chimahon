"""Create deterministic local JSONL samples from Yomitan archives. Requires pysimdjson."""
import argparse
import json
import sys
from collections import Counter
from pathlib import Path
import re
import zipfile

import simdjson


def collect(root, destination):
    destination.mkdir(parents=True, exist_ok=True)
    totals = Counter()
    parser = simdjson.Parser()
    for index, path in enumerate(sorted(root.rglob("*.zip"))):
        with zipfile.ZipFile(path) as archive:
            totals["archives"] += 1
            banks = [n for n in archive.namelist() if re.search(r"(^|/)term_bank_\d+\.json$", n)]
            column = 5
            if not banks:
                banks = [n for n in archive.namelist() if re.search(r"(^|/)kanji_bank_\d+\.json$", n)]
                column = 4
            if not banks:
                continue
            prefix = banks[0].removesuffix(banks[0].split("/")[-1])
            name = simdjson.loads(archive.read(prefix + "index.json"))["title"]
            css = prefix + "styles.css"
            styles = archive.read(css) if css in archive.namelist() else b""
            optional = path.with_name("optional.css")
            base = destination / str(index)
            base.with_suffix(".css").write_bytes(styles)
            base.with_suffix(".name").write_text(name, encoding="utf-8")
            if optional.exists():
                base.with_suffix(".optional").write_bytes(optional.read_bytes())
            else:
                base.with_suffix(".optional").unlink(missing_ok=True)
            # Spread samples across the whole bank, including both ends. Give
            # smaller dictionaries and dictionaries with styles extra coverage.
            count = max(2, (96 if styles else 24) // len(banks))
            rows = samples = 0
            with base.with_suffix(".jsonl").open("wb") as out:
                for bank in banks:
                    raw = archive.read(bank)
                    try:
                        entries = parser.parse(raw)
                    except ValueError:
                        # Some kanji archives have lone UTF-16 surrogates.
                        # Replace only those invalid scalars in the local sample.
                        print(f"Normalizing Unicode in {path.name}/{bank}", file=sys.stderr)
                        text = json.dumps(json.loads(raw), ensure_ascii=False)
                        entries = parser.parse(text.encode("utf-16", "surrogatepass")
                                               .decode("utf-16", "replace"))
                    del raw
                    rows += len(entries)
                    for i in sorted({k * (len(entries) - 1) // (count - 1) for k in range(count)}):
                        if entries:
                            out.write(entries[i][column].mini + b"\n")
                            samples += 1
                    del entries
            totals.update(dictionaries=1, banks=len(banks), entries=rows, samples=samples)
            print(index, column, len(banks), rows, samples, path.relative_to(root), flush=True)
    print(totals)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    collect(args.root, args.destination)
