#pragma once
#include "live_plane.h"
#include <mat.h>

namespace live {
// Coordinates in the top-to-bottom reading axis become left-to-right after
// a 90 degree CCW rotation. Fuse deskew, padding, bilinear resize and RGB
// normalization to avoid constructing intermediate crops.
inline void crop(const Plane& frame, int l, int t, int r, int b, int width, int bucket,
                 float start, float end, float skew, ncnn::Mat& input, ncnn::Allocator* pool) {
    input.create(bucket, 48, 3, 4u, pool);
    const bool vertical = b-t > (r-l)*1.3f;
    const float theta = skew * 0.01745329252f;
    const float cs = std::cos(theta), sn = std::sin(theta);
    const float cx = (l+r-1)*.5f, cy = (t+b-1)*.5f;
    const int length = vertical ? b-t : r-l;
    const int thickness = vertical ? r-l : b-t;
    const float u0 = length*start, u1 = length*end;
    const int x0 = std::max(0,l-5), x1 = std::min(frame.w-1,r+4);
    const int y0 = std::max(0,t-5), y1 = std::min(frame.h-1,b+4);
    int sum = 0;
    for (int i=0; i<16; i++) {
        const int x = x0+(x1-x0)*i/15, y = y0+(y1-y0)*i/15;
        for (auto p : {frame.at(x,y0),frame.at(x,y1),frame.at(x0,y),frame.at(x1,y)}) {
            sum += p[0]+2*p[1]+p[2];
        }
    }
    const float bg = sum/(64.f*4*127.5f)-1.f;
    float* channels[] = {input.channel(0),input.channel(1),input.channel(2)};
    for (int j=0; j<48; ++j) {
        const float across = (j+.5f)*(thickness+10)/48.f - 5.5f;
        for (int i=0; i<width; ++i) {
            const float along = u0+(i+.5f)*(u1-u0+10)/width - 5.5f;
            float x = vertical ? r-1-across : l+along;
            float y = vertical ? t+along : t+across;
            if (skew != 0.f) {
                const float dx = x-cx, dy = y-cy;
                x = cx+dx*cs-dy*sn;
                y = cy+dy*cs+dx*sn;
            }
            x = std::clamp(x, float(l), float(r-1));
            y = std::clamp(y, float(t), float(b-1));
            const int a = int(x), d = int(y);
            const int ax = std::min(a+1,r-1), dy = std::min(d+1,b-1);
            const float fx = x-a, fy = y-d;
            const auto *p = frame.at(a,d), *q = frame.at(ax,d);
            const auto *s = frame.at(a,dy), *v = frame.at(ax,dy);
            for (int c=0; c<3; ++c) {
                const float top = p[c]+fx*(q[c]-p[c]);
                const float bottom = s[c]+fx*(v[c]-s[c]);
                channels[c][j*bucket+i] = (top+fy*(bottom-top))*(1.f/127.5f)-1.f;
            }
        }
        for (auto* ch : channels) std::fill(ch+j*bucket+width,ch+(j+1)*bucket,bg);
    }
}
}
