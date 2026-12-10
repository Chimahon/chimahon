#include "render.hpp"
#include "image.hpp"
#include "font_engine.hpp"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <fstream>
#include <limits>
#include <stdexcept>

namespace epub {
namespace {
void put_u32(std::vector<std::uint8_t>& out, std::uint32_t v) {
  out.push_back(std::uint8_t(v >> 24)); out.push_back(std::uint8_t(v >> 16));
  out.push_back(std::uint8_t(v >> 8)); out.push_back(std::uint8_t(v));
}
std::uint32_t crc32(const std::uint8_t* p, std::size_t n) {
  std::uint32_t c = 0xffffffffu;
  for (std::size_t i=0;i<n;++i) { c ^= p[i]; for(int k=0;k<8;++k)c=(c>>1)^(0xedb88320u & (0u-(c&1u))); }
  return ~c;
}
std::uint32_t adler32(const std::vector<std::uint8_t>& d) {
  std::uint32_t a=1,b=0;
  for (auto x:d) { a=(a+x)%65521u; b=(b+a)%65521u; }
  return (b<<16)|a;
}
void chunk(std::vector<std::uint8_t>& png, const char type[4], const std::vector<std::uint8_t>& data) {
  if(data.size()>std::numeric_limits<std::uint32_t>::max())throw std::runtime_error("PNG chunk too large");
  put_u32(png,std::uint32_t(data.size())); const auto start=png.size();
  png.insert(png.end(),type,type+4); png.insert(png.end(),data.begin(),data.end());
  put_u32(png,crc32(png.data()+start,png.size()-start));
}
}

Canvas::Canvas(unsigned w,unsigned h,std::uint32_t bg):width(w),height(h) {
  if(!w||!h||std::uint64_t(w)*h>std::numeric_limits<std::size_t>::max()/4)throw std::invalid_argument("invalid canvas dimensions");
  rgba.resize(std::size_t(w)*h*4);
  clear(bg);
}

void Canvas::clear(std::uint32_t bg) {
  const std::array<std::uint8_t,4> c{std::uint8_t(bg>>24),std::uint8_t(bg>>16),std::uint8_t(bg>>8),std::uint8_t(bg)};
  for(std::size_t i=0;i<rgba.size();i+=4)std::copy(c.begin(),c.end(),rgba.begin()+std::ptrdiff_t(i));
}

void Canvas::fill_rect(const Rect& rect,std::uint32_t color) {
  const int left=std::max(0,int(std::floor(rect.x)));
  const int top=std::max(0,int(std::floor(rect.y)));
  const int right=std::min(int(width),int(std::ceil(rect.x+rect.width)));
  const int bottom=std::min(int(height),int(std::ceil(rect.y+rect.height)));
  const std::array<std::uint8_t,4> c{std::uint8_t(color>>24),std::uint8_t(color>>16),std::uint8_t(color>>8),std::uint8_t(color)};
  for(int y=top;y<bottom;++y)for(int x=left;x<right;++x){
    const auto at=(std::size_t(y)*width+unsigned(x))*4;
    rgba[at]=c[0];rgba[at+1]=c[1];rgba[at+2]=c[2];rgba[at+3]=c[3];
  }
}

void Canvas::fill_circle(double cx,double cy,double radius,std::uint32_t color) {
  if(radius<=0)return;
  const int left=std::max(0,int(std::floor(cx-radius)));
  const int top=std::max(0,int(std::floor(cy-radius)));
  const int right=std::min(int(width),int(std::ceil(cx+radius)));
  const int bottom=std::min(int(height),int(std::ceil(cy+radius)));
  const std::array<std::uint8_t,4> c{std::uint8_t(color>>24),std::uint8_t(color>>16),std::uint8_t(color>>8),std::uint8_t(color)};
  const double r2=radius*radius;
  for(int y=top;y<bottom;++y)for(int x=left;x<right;++x){
    const double dx=x+0.5-cx,dy=y+0.5-cy;
    if(dx*dx+dy*dy>r2)continue;
    const auto at=(std::size_t(y)*width+unsigned(x))*4;
    rgba[at]=c[0];rgba[at+1]=c[1];rgba[at+2]=c[2];rgba[at+3]=c[3];
  }
}

void Canvas::draw_image(const Image& image,const Rect& rect) {
  if(image.width<=0||image.height<=0||rect.width<=0||rect.height<=0)return;
  if(image.rgba.size()<std::size_t(image.width)*image.height*4)throw std::invalid_argument("image buffer is too short");
  const int left=std::max(0,int(std::floor(rect.x)));
  const int top=std::max(0,int(std::floor(rect.y)));
  const int right=std::min(int(width),int(std::ceil(rect.x+rect.width)));
  const int bottom=std::min(int(height),int(std::ceil(rect.y+rect.height)));
  const int output_width=right-left;
  if(output_width<=0||bottom<=top)return;
  // Full-page artwork usually maps one source pixel to one destination pixel.
  // Skip bilinear sampling in that case; decoding already produced the rows.
  if(std::abs(rect.x-left)<=0.01&&std::abs(rect.y-top)<=0.01&&
     std::abs(rect.width-double(image.width))<=0.01&&
     std::abs(rect.height-double(image.height))<=0.01){
    const int copy_width=std::min(output_width,int(image.width));
    for(int y=top;y<bottom;++y){
      const auto* source=image.rgba.data()+
          (std::size_t(y-top)*image.width)*4;
      auto* destination=rgba.data()+(std::size_t(y)*width+unsigned(left))*4;
      for(int x=0;x<copy_width;++x){
        const std::uint8_t alpha=source[x*4+3];
        if(alpha==0)continue;
        if(alpha==255){
          std::memcpy(destination+x*4,source+x*4,4);
        }else{
          for(int c=0;c<3;++c)
            destination[x*4+c]=std::uint8_t(
                (source[x*4+c]*alpha+destination[x*4+c]*(255-alpha)+127)/255);
          destination[x*4+3]=255;
        }
      }
    }
    return;
  }
  // Interpolation coordinates only change per column/row. Precompute them so a
  // full-page image does not repeat the same divisions for every pixel.
  std::vector<int> x0s(static_cast<std::size_t>(output_width));
  std::vector<int> x1s(static_cast<std::size_t>(output_width));
  std::vector<double> fxs(static_cast<std::size_t>(output_width));
  for(int px=0;px<output_width;++px){
    const double sx=(left+px+0.5-rect.x)/rect.width*image.width-0.5;
    const int x0=int(std::floor(sx));
    x0s[std::size_t(px)]=std::clamp(x0,0,image.width-1);
    x1s[std::size_t(px)]=std::clamp(x0+1,0,image.width-1);
    fxs[std::size_t(px)]=sx-x0;
  }
  for(int y=top;y<bottom;++y){
    const double sy=(y+0.5-rect.y)/rect.height*image.height-0.5;
    const int y0=int(std::floor(sy));
    const double fy=sy-y0;
    const int row0=std::clamp(y0,0,image.height-1);
    const int row1=std::clamp(y0+1,0,image.height-1);
    const std::uint8_t* pixels0=image.rgba.data()+std::size_t(row0)*image.width*4;
    const std::uint8_t* pixels1=image.rgba.data()+std::size_t(row1)*image.width*4;
    for(int px=0;px<output_width;++px){
      const int x0=x0s[std::size_t(px)],x1=x1s[std::size_t(px)];
      const double fx=fxs[std::size_t(px)];
      const auto* p00=pixels0+std::size_t(x0)*4;
      const auto* p10=pixels0+std::size_t(x1)*4;
      const auto* p01=pixels1+std::size_t(x0)*4;
      const auto* p11=pixels1+std::size_t(x1)*4;
      const double top_left=1.0-fx,top_right=fx;
      const double p0=(p00[0]*top_left+p10[0]*top_right)*(1.0-fy)+(p01[0]*top_left+p11[0]*top_right)*fy;
      const double p1=(p00[1]*top_left+p10[1]*top_right)*(1.0-fy)+(p01[1]*top_left+p11[1]*top_right)*fy;
      const double p2=(p00[2]*top_left+p10[2]*top_right)*(1.0-fy)+(p01[2]*top_left+p11[2]*top_right)*fy;
      const double p3=(p00[3]*top_left+p10[3]*top_right)*(1.0-fy)+(p01[3]*top_left+p11[3]*top_right)*fy;
      const int alpha=int(std::clamp(p3,0.0,255.0));
      if(alpha<=0)continue;
      const auto at=(std::size_t(y)*width+unsigned(left+px))*4;
      for(int c=0;c<3;++c){
        const double value=c==0?p0:c==1?p1:p2;
        rgba[at+c]=std::uint8_t(
            (int(std::clamp(value,0.0,255.0))*alpha+rgba[at+c]*(255-alpha)+127)/255);
      }
      rgba[at+3]=255;
    }
  }
}

namespace {
template <typename Mask>
void blend_mask(std::vector<std::uint8_t>& rgba,unsigned width,unsigned height,
                const Mask& b,double pen_x,double baseline_y,std::uint32_t color){
  if(b.pixels.size()<std::size_t(b.width)*b.height)throw std::invalid_argument("short glyph mask");
  const double left=pen_x+b.left, top=baseline_y-b.top;
  const std::array<unsigned,3> fg{color>>24,(color>>16)&255,(color>>8)&255};
  // Division by 255 via multiply-shift ((v+128)*0x8081)>>23 == v/255
  // rounded); the per-pixel loop itself is unchanged from the proven path.
  for(unsigned gy=0;gy<b.height;++gy)for(unsigned gx=0;gx<b.width;++gx){
    const int x=int(left+gx),y=int(top+gy);if(x<0||y<0||x>=int(width)||y>=int(height))continue;
    const unsigned alpha=b.pixels[std::size_t(gy)*b.width+gx];if(!alpha)continue;
    const auto at=(std::size_t(y)*width+unsigned(x))*4;
    const unsigned inv=255-alpha;
    for(int c=0;c<3;++c)rgba[at+c]=std::uint8_t(((fg[c]*alpha+rgba[at+c]*inv+128)*0x8081u)>>23);
    rgba[at+3]=255;
  }
}
} // namespace

void Canvas::blend(const GrayBitmap& b,double pen_x,double baseline_y,std::uint32_t color) {
  blend_mask(rgba,width,height,b,pen_x,baseline_y,color);
}

void Canvas::blend(const text::GlyphMask& b,double pen_x,double baseline_y,std::uint32_t color) {
  blend_mask(rgba,width,height,b,pen_x,baseline_y,color);
}

void write_png(const std::filesystem::path& path,const Canvas& canvas) {
  if(!canvas.width||!canvas.height||canvas.rgba.size()!=std::size_t(canvas.width)*canvas.height*4)throw std::invalid_argument("invalid RGBA canvas");
  std::vector<std::uint8_t> raw;raw.reserve((std::size_t(canvas.width)*4+1)*canvas.height);
  for(unsigned y=0;y<canvas.height;++y){raw.push_back(0);auto begin=canvas.rgba.begin()+std::ptrdiff_t(std::size_t(y)*canvas.width*4);raw.insert(raw.end(),begin,begin+std::ptrdiff_t(std::size_t(canvas.width)*4));}
  std::vector<std::uint8_t> deflate{0x78,0x01};
  for(std::size_t pos=0;pos<raw.size();){const auto n=std::min<std::size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();deflate.push_back(last?1:0);deflate.push_back(std::uint8_t(n));deflate.push_back(std::uint8_t(n>>8));const auto inv=std::uint16_t(~std::uint16_t(n));deflate.push_back(std::uint8_t(inv));deflate.push_back(std::uint8_t(inv>>8));deflate.insert(deflate.end(),raw.begin()+std::ptrdiff_t(pos),raw.begin()+std::ptrdiff_t(pos+n));pos+=n;}
  put_u32(deflate,adler32(raw));
  std::vector<std::uint8_t> png{137,80,78,71,13,10,26,10};std::vector<std::uint8_t> ihdr;put_u32(ihdr,canvas.width);put_u32(ihdr,canvas.height);ihdr.insert(ihdr.end(),{8,6,0,0,0});
  chunk(png,"IHDR",ihdr);chunk(png,"IDAT",deflate);chunk(png,"IEND",{});
  std::ofstream out(path,std::ios::binary);if(!out)throw std::runtime_error("cannot open PNG output: "+path.string());out.write(reinterpret_cast<const char*>(png.data()),std::streamsize(png.size()));if(!out)throw std::runtime_error("failed writing PNG output: "+path.string());
}
} // namespace epub
