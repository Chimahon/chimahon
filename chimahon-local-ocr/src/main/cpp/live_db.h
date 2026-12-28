#pragma once
#include <algorithm>
#include <cmath>
#include <vector>
#if defined(__aarch64__)
#include <arm_neon.h>
#endif

namespace live {
struct Moments {
    double x = 0, y = 0, xx = 0, yy = 0, xy = 0;
    int count = 0;
    void add(double u, double v) {
        ++count;
        x += u; y += v;
        xx += u*u; yy += v*v; xy += u*v;
    }
    float skew() const {
        const double a = count*xx - x*x, b = count*yy - y*y, c = count*xy - x*y;
        double angle = .5 * std::atan2(2*c, a-b) * 57.29577951308232;
        if (angle > 45) angle -= 90;
        if (angle < -45) angle += 90;
        return std::abs(angle) >= 3 && std::abs(angle) <= 35 ? float(angle) : 0.f;
    }
};

// One per worker. Operate on the extractor-owned map before its lifetime ends.
// Only the compact boxes / argmax pairs cross JNI. Scratch grows to high water.
struct Outputs {
    std::vector<int> queue;
    std::vector<float> result;

    bool peaks(const float* rows, int vocab, int steps) {
        result.resize(steps*2);
        for (int i=0; i<steps; ++i, rows+=vocab) {
            int best = 0, j = 0;
#if defined(__aarch64__)
            // Keep the first maximum (including blank) across four lanes.
            // Test magnitudes as integers so a NaN cannot disappear in a max.
            if (vocab >= 4) {
                uint32x4_t index = {0, 1, 2, 3};
                uint32x4_t winner = index;
                float32x4_t scores = vld1q_f32(rows);
                uint32x4_t magnitude = vreinterpretq_u32_f32(vabsq_f32(scores));
                for (j=4; j+4<=vocab; j+=4) {
                    const auto v = vld1q_f32(rows+j);
                    index = vaddq_u32(index,vdupq_n_u32(4));
                    winner = vbslq_u32(vcgtq_f32(v,scores),index,winner);
                    scores = vmaxq_f32(v,scores);
                    magnitude = vmaxq_u32(magnitude,vreinterpretq_u32_f32(vabsq_f32(v)));
                }
                if (vmaxvq_u32(magnitude) >= 0x7f800000u) return false;
                const auto top = vceqq_f32(scores,vdupq_n_f32(vmaxvq_f32(scores)));
                best = int(vminvq_u32(vbslq_u32(top,winner,vdupq_n_u32(UINT32_MAX))));
            }
#endif
            for (; j<vocab; ++j) {
                if (!std::isfinite(rows[j])) return false;
                if (rows[j] > rows[best]) best = j;
            }
            result[2*i] = float(best);
            result[2*i+1] = rows[best];
        }
        return true;
    }

    bool boxes(float* map, int w, int h, int l, int t, int r, int b) {
        constexpr float threshold = .15f, boxThreshold = .25f, unclip = 1.4f;
        const double sx = double(r-l)/w, sy = double(b-t)/h;
        queue.resize(w*h);
        result.clear();
        for (int start=0; start<w*h; ++start) {
            if (!std::isfinite(map[start])) return false;
            if (map[start] <= threshold) continue;
            int x0=w, y0=h, x1=0, y1=0, tail=0;
            double sum=0;
            Moments m;
            auto add = [&](int i) {
                if (!(map[i] > threshold) || !std::isfinite(map[i])) return;
                sum += map[i];
                map[i] = 0;
                queue[tail++] = i;
            };
            add(start);
            for (int head=0; head<tail; ++head) {
                const int i=queue[head], x=i%w, y=i/w;
                x0=std::min(x,x0); y0=std::min(y,y0);
                x1=std::max(x+1,x1); y1=std::max(y+1,y1);
                m.add(x*sx, y*sy);
                if (x) add(i-1);
                if (x+1<w) add(i+1);
                if (y) add(i-w);
                if (y+1<h) add(i+w);
            }
            if (tail < 9 || sum < tail*boxThreshold || std::min(x1-x0,y1-y0)<2) continue;
            const double pad = unclip*tail/(2*(x1-x0+y1-y0));
            const int left = l+std::max(0,int(std::round((x0-pad)*sx)));
            const int top = t+std::max(0,int(std::round((y0-pad)*sy)));
            const int right = std::min(r,l+int(std::round((x1+pad)*sx)));
            const int bottom = std::min(b,t+int(std::round((y1+pad)*sy)));
            if (std::min(right-left,bottom-top)<6) continue;
            result.insert(result.end(), {float(left),float(top),float(right),float(bottom),m.skew()});
        }
        return true;
    }
};
}
