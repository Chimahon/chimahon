#include "live_shapes.h"
#include "live_plane.h"
#include "live_db.h"
#include <cassert>

int main() {
    live::Shape map{3, 384, 736, 1, 1, 4};
    assert(map.detection(384, 736));
    assert(!map.detection(736, 384));
    map.c = 2;
    assert(!map.detection(384, 736));
    live::Shape line{2, 19055, 64, 1, 1, 4};
    assert(line.recognition(19055));
    assert(!line.recognition(19054));
    line.h = 0;
    assert(!line.recognition(19055));

    uint8_t bytes[7 + 80*300]{};
    live::Plane src{bytes+7, 48, 80, 300, 6};
    assert(src.valid(sizeof(bytes)-7));
    assert(!src.valid(79*300+47*6+3));
    live::Sampler sampler;
    assert(uint32_t(sampler.update(src,true)) == UINT32_MAX);
    bytes[0] = 255; // Offset and row padding must be invisible.
    bytes[301] = 255;
    bytes[7] = 255;
    assert(uint32_t(sampler.update(src,false)) == 0);
    for (int i=0; i<5; ++i) bytes[7+79*300+(43+i)*6] = 255;
    assert(uint32_t(sampler.update(src,false)) == 0x80000001u);
    assert(uint32_t(sampler.update(src,false)) == 0);
    uint8_t copy[48*80*4]{};
    src.copy(copy);
    assert(copy[0] == 255 && copy[sizeof(copy)-4] == 255 && copy[4] == 0);

    live::Outputs out;
    {
        float native[] = {.1f,.7f,.2f,.9f,.1f,.0f};
        assert(out.peaks(native,3,2));
        std::fill(native,native+6,0);
    }
    assert(out.result == std::vector<float>({1,.7f,0,.9f}));
    for (int width : {1,3,4,7,8,9,16,19055}) {
        std::vector<float> logits(3*width, -1.0f);
        logits[width-1] = 1;
        logits[width+width/2] = .7f;
        logits[2*width-1] = .7f;
        assert(out.peaks(logits.data(),width,3));
        assert(out.result[0] == width-1 && out.result[2] == width/2 && out.result[4] == 0);
        logits[2*width] = -INFINITY;
        assert(!out.peaks(logits.data(),width,3));
        logits[2*width] = NAN;
        assert(!out.peaks(logits.data(),width,3));
    }
    float bad[] = {NAN,INFINITY};
    assert(!out.peaks(bad,2,1));
    float scores[32*32]{};
    for (int y=0;y<10;++y) for (int x=0;x<10;++x) {
        scores[y*32+x]=.7f;
        scores[(y+10)*32+x+10]=.9f; // Diagonals are separate components.
        scores[(y+21)*32+x+21]=.20f;
    }
    assert(out.boxes(scores,32,32,60,10,92,42));
    assert(out.result.size()==10 && out.result[0]==60 && out.result[1]==10);
    live::Moments tilted, vertical, steep, small;
    for (int i=0;i<100;++i) {
        tilted.add(i,.25*i);
        vertical.add(.25*i,i);
        steep.add(i,.9*i);
        small.add(i,.01*i);
    }
    assert(std::abs(tilted.skew()-14.036f)<.01f);
    assert(std::abs(vertical.skew()+14.036f)<.01f);
    assert(steep.skew()==0 && small.skew()==0);
}
