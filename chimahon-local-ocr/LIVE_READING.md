# Live Reading verification

Use a physical arm64 phone with the local OCR build. The test uses Chimahon's installed Paddle OCR files in place. It draws its own Japanese reading fixture in memory. It never requests screen sharing or downloads weights. It skips regular instrumentation runs unless explicitly selected.

## Run

Build and install the debug app and test APK. Keep the existing app data. In Settings → OCR, verify that Paddle OCR shows as installed in this build's profile.

    ./gradlew :app:installDebug :app:installDebugAndroidTest

Record a reference with the unconverted NCNN FP16 graphs. Record once per phone and font configuration. This writes numbers, text and boxes to the debug app's private live-reading-reference.json. Recording again replaces that reference.

    adb shell am instrument -w -e class eu.kanade.tachiyomi.ui.dictionary.LiveReadingBenchmark \
        -e liveBench record -e detail 736 -e iterations 30 \
        app.chimahon.dev.test/androidx.test.runner.AndroidJUnitRunner

Run a comparison in a fresh process. To compare a different locally built implementation, add the instrumentation argument -e engine followed by the qualified name of its LiveOcr implementation. It must accept Context, report actual delegate coverage through executionCoverage, and reject non-finite tensor values before decoding. Use the same model files, detail and input geometry. Only NCNN is bundled. No converted graphs are required.

    adb shell am instrument -w -e class eu.kanade.tachiyomi.ui.dictionary.LiveReadingBenchmark \
        -e liveBench compare -e detail 736 -e iterations 30 \
        app.chimahon.dev.test/androidx.test.runner.AndroidJUnitRunner
    adb logcat -d -s LiveBench

## Interpret the results

* The warm-up, fixture construction, memory probes and reference file I/O are excluded from inference timings. The detector includes normalization and native DB processing. Recognition uses known line rectangles to isolate it from detector variability and includes preprocessing and CTC decoding.
* Each run logs median and p95 milliseconds, sampled peak process PSS and process RSS high-water mark, backend coverage, detection count, output finiteness and code-point CER against the fixture. The fixture includes vertical text, supplementary kanji, katakana, 々 and a long line. A missing font can raise fixture CER.
* Compare mode also reports CER against the reference, one-to-one box IoU and maximum CTC shift in reference timestep units. It fails on unmatched boxes, IoU below 0.7, changed text or a shift over approximately one step. A change of scan detail can legitimately change boxes. Record a separate reference for 960 px.
* Run several trials at a similar battery level and device temperature. Include phone, Android version, build, detail, coverage and thermal state with the results. Follow up in a real reader and browser with rotating, scrolling, pinching, locking, dismissing popups, changing apps during recognition, and tapping neighboring lines. The synthetic fixture cannot establish interaction latency or OEM touch behavior.

## Host regression checks

    ./gradlew :chimahon:testDebugUnitTest --tests 'chimahon.ocr.*' :chimahon-local-ocr:testDebugUnitTest \
        :app:testDebugUnitTest --tests '*Live*' --tests '*FrameChanges*' --tests '*ModelBundleInstaller*' --tests '*ScreenLookup*'
    cd chimahon-local-ocr
    c++ -std=c++17 -Isrc/main/cpp src/test/cpp/live_native_test.cpp -o /tmp/live_native_test
    /tmp/live_native_test

For the optional crop test, set NCNN to the root of a matching host NCNN 20260526 SDK.

    c++ -std=c++17 -Isrc/main/cpp -I"$NCNN/include/ncnn" src/test/cpp/live_crop_test.cpp \
        -L"$NCNN/lib" -Wl,-rpath,"$NCNN/lib" -lncnn -o /tmp/live_crop_test
    /tmp/live_crop_test
