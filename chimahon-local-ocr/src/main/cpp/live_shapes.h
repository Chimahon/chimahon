#pragma once
#include <stddef.h>
namespace live {
// NCNN drops the batch dimension on import. Extractors return unpacked
// float32 results, even with packed FP16 storage and arithmetic internally.
struct Shape {
    int dims, w, h, c, pack;
    size_t bytes;
    bool scalar() const { return pack == 1 && bytes == sizeof(float) && c == 1; }
    bool detection(int width, int height) const {
        return scalar() && (dims == 2 || dims == 3) && w == width && h == height;
    }
    bool recognition(int vocabulary) const {
        return scalar() && dims == 2 && h > 0 && w == vocabulary;
    }
};
}
