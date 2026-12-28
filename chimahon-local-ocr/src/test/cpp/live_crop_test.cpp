#include "live_crop.h"
#include <cassert>
#include <cmath>

int main() {
    // Red top half, blue bottom half. The vertical reading axis becomes x.
    uint8_t bytes[64*16*4]{};
    for (int i=0; i<64*16; ++i) bytes[4*i+(i < 32*16 ? 0 : 2)] = 255;
    live::Plane src{bytes,16,64,16*4,4};
    ncnn::Mat input;
    live::crop(src,0,0,16,64,140,256,0,1,0,input,nullptr);
    auto red = input.channel(0), blue = input.channel(2);
    assert(red[0] == 1 && blue[0] == -1);
    assert(red[139] == -1 && blue[139] == 1);
    assert(std::abs(red[255]+.5f) < .001f);
    assert(red[255] == blue[255]);
    live::crop(src,0,0,16,64,100,128,.5f,1,0,input,nullptr);
    assert(input.channel(2)[90] == 1 && input.channel(0)[90] == -1);
    live::crop(src,0,0,16,64,100,128,0,1,20,input,nullptr);
    for (int c=0;c<3;c++) for (int i=0;i<48*128;i++) {
        float v = input.channel(c)[i];
        assert(std::isfinite(v) && v>=-1.001f && v<=1.001f);
    }
}
