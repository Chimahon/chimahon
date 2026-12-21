#include "live_shapes.h"
#include "live_plane.h"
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
}
