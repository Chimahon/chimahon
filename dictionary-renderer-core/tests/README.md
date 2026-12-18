# Native CSS regression tests and corpus replay

Run from the repository root. The tests use small synthetic definitions. The corpus replay uses local Yomitan ZIPs and a local font. Keep generated samples and logs outside the repository as they can contain dictionary text.

```sh
bash scripts/fetch-native-dictionary-deps.sh
cmake -S dictionary-renderer-core -B /tmp/dc-build -DCMAKE_BUILD_TYPE=Release \
    -DDC_BUILD_TESTS=ON -DDC_PORTABLE_RENDERER=ON
cmake --build /tmp/dc-build --parallel 2
ctest --test-dir /tmp/dc-build --output-on-failure
```

For the CSS tests alone, omit `-DDC_PORTABLE_RENDERER=ON`. The test targets are off by default.

## Sample and replay

Use a fresh output directory for each collection. Install `pysimdjson` in your Python environment. Run the sampler once and reuse the same output for every build.

```sh
python -m pip install pysimdjson
samples=$(mktemp -d)
python dictionary-renderer-core/tests/corpus.py "/content/Yomitan Dictionaries" "$samples" > "$samples/scan.log"
base=chimahon/src/main/assets/dictionary/base.css
font=/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc
/tmp/dc-build/dictionary_corpus_bench "$base" "$samples" "$font" 8 > "$samples/light.csv"
/tmp/dc-build/dictionary_corpus_bench "$base" "$samples" "$font" 8 dark > "$samples/dark.csv"
```

The sampler counts every row and takes evenly spaced definitions including both ends of each nonempty bank. It uses the term glossary column or the kanji meanings column for kanji-only dictionaries. Archives without either kind of definition are skipped. A dictionary with bundled CSS gets a larger sample. Each source uses the title from its index for dictionary selectors. The dark replay includes only dictionaries with an adjacent `optional.css` and appends that sheet after `styles.css`.

The replay uses a 16 CSS pixel font, 360 × 480 viewport and 1× scale. The font file uses face index 0. Each CSV row records one batch. Times in microseconds cover preparation, styling, drawing plan creation, measurement, layout and rasterization. They use thread CPU time where available and a monotonic clock elsewhere. Input I/O, stylesheet creation, teardown and checksums are outside the measured phases. Host-supplied image bytes are outside the portable raster backend. Its drawing commands still include the image placements.

## Check a change

Use identical samples, font, batch size, build flags and host for each run. Repeat the measurements and compare like modes. For a performance change, use a reference build with the same CSS behavior and optimizations disabled.

```sh
python dictionary-renderer-core/tests/compare.py /tmp/reference.csv "$samples/light.csv" --strict
```

The comparison reports changes to native document digests, drawing command hashes, premultiplied RGBA hashes and diagnostics. With `--strict` any difference fails the comparison. CSS fixes can intentionally change these outputs. Compare across builds on the same architecture because the command hash covers the native binary representation. The reported p50 and p95 describe the distribution of per-entry averages within batches.
