#include "live_shapes.h"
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
}
