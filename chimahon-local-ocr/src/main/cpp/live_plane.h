#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace live {
struct Plane {
    const uint8_t* src;
    int w, h, stride, step;
    bool valid(int64_t bytes) const {
        return src && w > 0 && h > 0 && step >= 4 &&
               int64_t(w - 1) * step + 4 <= stride &&
               int64_t(h - 1) * stride + int64_t(w - 1) * step + 4 <= bytes;
    }
    const uint8_t* at(int x, int y) const { return src + int64_t(y) * stride + x * step; }
    void copy(uint8_t* dst) const {
        if (step == 4 && stride == w*4) {
            memcpy(dst, src, size_t(stride)*h);
            return;
        }
        for (int y = 0; y < h; ++y) {
            if (step == 4) memcpy(dst, at(0, y), w*4);
            else for (int x = 0; x < w; ++x) memcpy(dst + 4*x, at(x, y), 4);
            dst += w*4;
        }
    }
};

// Fixed grid in screen order. The baseline advances only on a significant
// change, so slow transitions accumulate. The upper word guards miss taps.
struct Sampler {
    uint8_t baseline[48*80]{};
    uint8_t values[48*80]{};
    uint64_t update(const Plane& plane, bool reset) {
        uint32_t hash = 2166136261u, mask = 0;
        int differences = 0;
        for (int j = 0; j < 80; ++j) {
            const int y = (2*j+1) * plane.h / 160;
            for (int i = 0; i < 48; ++i) {
                const auto* p = plane.at((2*i+1)*plane.w/96, y);
                const int v = (p[0] + 2*p[1] + p[2])/4;
                const int index = j*48+i;
                values[index] = v;
                hash = (hash ^ v) * 16777619u;
                if (std::abs(v - baseline[index]) > 18) {
                    mask |= 1u << (4 * (j/10) + i/12);
                    ++differences;
                }
            }
        }
        if (reset || differences >= 4) memcpy(baseline, values, sizeof(values));
        return (uint64_t(hash) << 32) | (reset ? UINT32_MAX : differences >= 4 ? mask : 0u);
    }
};
}
