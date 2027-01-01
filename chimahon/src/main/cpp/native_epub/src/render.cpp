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
  const unsigned a = bg & 0xffu;
  // Canvas pixels are premultiplied RGBA (like Android ARGB_8888).
  const std::uint8_t c[4]{
      std::uint8_t((std::uint32_t(std::uint8_t(bg >> 24)) * a + 127u) / 255u),
      std::uint8_t((std::uint32_t(std::uint8_t(bg >> 16)) * a + 127u) / 255u),
      std::uint8_t((std::uint32_t(std::uint8_t(bg >> 8)) * a + 127u) / 255u),
      std::uint8_t(a),
  };
  std::uint32_t packed;
  std::memcpy(&packed, c, 4);
  auto* p = reinterpret_cast<std::uint32_t*>(rgba.data());
  const std::size_t count = rgba.size() / 4;
  std::fill(p, p + count, packed);
}

namespace {
inline unsigned div255(unsigned x) {
  return ((x + 128u) * 0x8081u) >> 23;
}

// Source-over blend of a straight-alpha foreground onto a premultiplied RGBA
// destination, keeping the destination premultiplied.
inline void blend_pixel(std::uint8_t* dst, unsigned r, unsigned g, unsigned b, unsigned a) {
  if (a == 0u) return;
  if (a >= 255u) {
    dst[0] = std::uint8_t(r);
    dst[1] = std::uint8_t(g);
    dst[2] = std::uint8_t(b);
    dst[3] = 255;
    return;
  }
  const unsigned inv = 255u - a;
  dst[0] = std::uint8_t(div255(r * a + dst[0] * inv));
  dst[1] = std::uint8_t(div255(g * a + dst[1] * inv));
  dst[2] = std::uint8_t(div255(b * a + dst[2] * inv));
  dst[3] = std::uint8_t(a + div255(dst[3] * inv));
}

void paint_box(std::vector<std::uint8_t>& rgba, unsigned width, unsigned height,
               const Rect& rect, double radius, std::uint32_t color) {
  const std::uint8_t src_a = std::uint8_t(color & 0xffu);
  if (src_a == 0 || rect.width <= 0 || rect.height <= 0) return;
  const int left = std::max(0, int(std::floor(rect.x)));
  const int top = std::max(0, int(std::floor(rect.y)));
  const int right = std::min(int(width), int(std::ceil(rect.x + rect.width)));
  const int bottom = std::min(int(height), int(std::ceil(rect.y + rect.height)));
  if (left >= right || top >= bottom) return;
  const std::uint8_t r0 = std::uint8_t(color >> 24);
  const std::uint8_t g0 = std::uint8_t(color >> 16);
  const std::uint8_t b0 = std::uint8_t(color >> 8);
  const double r = std::clamp(radius, 0.0, std::min(rect.width, rect.height) * 0.5);
  const double inner_l = rect.x + r;
  const double inner_r = rect.x + rect.width - r;
  const double inner_t = rect.y + r;
  const double inner_b = rect.y + rect.height - r;

  auto blend_px = [&](std::size_t at, unsigned a) {
    blend_pixel(rgba.data() + at, r0, g0, b0, a);
  };

  for (int y = top; y < bottom; ++y) {
    const double py = y + 0.5;
    const bool in_corner_y = (r > 0.5) && (py < inner_t || py > inner_b);
    const double cy = py < inner_t ? inner_t : inner_b;
    for (int x = left; x < right; ++x) {
      unsigned eff_a = src_a;
      if (in_corner_y) {
        const double px = x + 0.5;
        if (px < inner_l || px > inner_r) {
          const double cx = px < inner_l ? inner_l : inner_r;
          const double dist = std::hypot(px - cx, py - cy);
          const double cov = std::clamp(r + 0.5 - dist, 0.0, 1.0);
          if (cov <= 0.0) continue;
          eff_a = static_cast<unsigned>(std::lround(cov * src_a));
        }
      }
      const auto at = (std::size_t(y) * width + unsigned(x)) * 4;
      blend_px(at, eff_a);
    }
  }
}
} // namespace

void Canvas::fill_rect(const Rect& rect, std::uint32_t color) {
  paint_box(rgba, width, height, rect, 0.0, color);
}

void Canvas::fill_rounded_rect(const Rect& rect, double radius, std::uint32_t color) {
  paint_box(rgba, width, height, rect, radius, color);
}

void Canvas::fill_circle(double cx,double cy,double radius,std::uint32_t color) {
  if(radius<=0)return;
  const unsigned src_a=color & 0xffu;
  if(src_a==0u)return;
  const int left=std::max(0,int(std::floor(cx-radius)));
  const int top=std::max(0,int(std::floor(cy-radius)));
  const int right=std::min(int(width),int(std::ceil(cx+radius)));
  const int bottom=std::min(int(height),int(std::ceil(cy+radius)));
  const unsigned r0=color>>24,g0=(color>>16)&255u,b0=(color>>8)&255u;
  const double r2=radius*radius;
  for(int y=top;y<bottom;++y)for(int x=left;x<right;++x){
    const double dx=x+0.5-cx,dy=y+0.5-cy;
    if(dx*dx+dy*dy>r2)continue;
    const auto at=(std::size_t(y)*width+unsigned(x))*4;
    blend_pixel(rgba.data()+at,r0,g0,b0,src_a);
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
          blend_pixel(destination+x*4,source[x*4],source[x*4+1],source[x*4+2],alpha);
        }
      }
    }
    return;
  }
  // Pre-compute horizontal interpolation coordinates in 16-bit fixed point (0..256).
  std::vector<int> x0s(static_cast<std::size_t>(output_width));
  std::vector<int> x1s(static_cast<std::size_t>(output_width));
  std::vector<int> fxs(static_cast<std::size_t>(output_width));
  for(int px=0;px<output_width;++px){
    const double sx=(left+px+0.5-rect.x)/rect.width*image.width-0.5;
    const int x0=int(std::floor(sx));
    x0s[std::size_t(px)]=std::clamp(x0,0,image.width-1);
    x1s[std::size_t(px)]=std::clamp(x0+1,0,image.width-1);
    fxs[std::size_t(px)]=std::clamp(int((sx-x0)*256.0+0.5),0,256);
  }
  const std::size_t img_stride=std::size_t(image.width)*4;
  const std::size_t dst_stride=std::size_t(width)*4;
  for(int y=top;y<bottom;++y){
    const double sy=(y+0.5-rect.y)/rect.height*image.height-0.5;
    const int y0=int(std::floor(sy));
    const int wy1=std::clamp(int((sy-y0)*256.0+0.5),0,256);
    const int wy0=256-wy1;
    const int row0=std::clamp(y0,0,image.height-1);
    const int row1=std::clamp(y0+1,0,image.height-1);
    const std::uint8_t* pixels0=image.rgba.data()+std::size_t(row0)*img_stride;
    const std::uint8_t* pixels1=image.rgba.data()+std::size_t(row1)*img_stride;
    std::uint8_t* dst=rgba.data()+std::size_t(y)*dst_stride+std::size_t(left)*4;
    for(int px=0;px<output_width;++px,dst+=4){
      const int wx1=fxs[std::size_t(px)];
      const int wx0=256-wx1;
      const auto* p00=pixels0+std::size_t(x0s[std::size_t(px)])*4;
      const auto* p10=pixels0+std::size_t(x1s[std::size_t(px)])*4;
      const auto* p01=pixels1+std::size_t(x0s[std::size_t(px)])*4;
      const auto* p11=pixels1+std::size_t(x1s[std::size_t(px)])*4;
      const int w00=wx0*wy0, w10=wx1*wy0, w01=wx0*wy1, w11=wx1*wy1;
      const int alpha=(p00[3]*w00+p10[3]*w10+p01[3]*w01+p11[3]*w11+32768)>>16;
      if(alpha<=0)continue;
      const int r=(p00[0]*w00+p10[0]*w10+p01[0]*w01+p11[0]*w11+32768)>>16;
      const int g=(p00[1]*w00+p10[1]*w10+p01[1]*w01+p11[1]*w11+32768)>>16;
      const int b=(p00[2]*w00+p10[2]*w10+p01[2]*w01+p11[2]*w11+32768)>>16;
      if(alpha>=255){
        dst[0]=std::uint8_t(r);
        dst[1]=std::uint8_t(g);
        dst[2]=std::uint8_t(b);
        dst[3]=255;
      }else{
        blend_pixel(dst,unsigned(r),unsigned(g),unsigned(b),unsigned(alpha));
      }
    }
  }
}

namespace {
template <typename Mask>
void blend_mask(std::vector<std::uint8_t>& rgba,unsigned width,unsigned height,
                const Mask& b,double pen_x,double baseline_y,std::uint32_t color){
  if(b.pixels.size()<std::size_t(b.width)*b.height)throw std::invalid_argument("short glyph mask");
  if(b.width==0||b.height==0)return;
  if((color&255u)==0u)return;
  const int ix=int(pen_x+b.left);
  const int iy=int(baseline_y-b.top);
  const int gx0=ix<0?-ix:0;
  const int gy0=iy<0?-iy:0;
  const int gx1=std::min(int(b.width),int(width)-ix);
  const int gy1=std::min(int(b.height),int(height)-iy);
  if(gx0>=gx1||gy0>=gy1)return;
  const unsigned fg0=color>>24, fg1=(color>>16)&255u, fg2=(color>>8)&255u;
  const std::size_t dst_stride=std::size_t(width)*4;
  for(int gy=gy0;gy<gy1;++gy){
    const std::uint8_t* src=b.pixels.data()+std::size_t(gy)*b.width+std::size_t(gx0);
    std::uint8_t* dst=rgba.data()+std::size_t(iy+gy)*dst_stride+std::size_t(ix+gx0)*4;
    for(int gx=gx0;gx<gx1;++gx,++src,dst+=4){
      const unsigned alpha=div255(*src*(color & 255u));
      if(!alpha)continue;
      blend_pixel(dst,fg0,fg1,fg2,alpha);
    }
  }
}
} // namespace

void Canvas::blend(const GrayBitmap& b,double pen_x,double baseline_y,std::uint32_t color) {
  blend_mask(rgba,width,height,b,pen_x,baseline_y,color);
}

void Canvas::blend(const text::GlyphMask& b,double pen_x,double baseline_y,std::uint32_t color) {
  if(b.is_color&&!b.pixels.empty()){
    blend_bgra(b.pixels.data(),int(b.width),int(b.height),b.left,b.top,pen_x,baseline_y,b.color_scale);
    return;
  }
  blend_mask(rgba,width,height,b,pen_x,baseline_y,color);
}

void Canvas::blend_bgra(const std::uint8_t* bgra,int bw,int bh,int left,int top,double pen_x,double baseline_y,float scale) {
  if(!bgra||bw<=0||bh<=0||scale<=0.f)return;
  const double vx=pen_x+left*scale;
  const double vy=baseline_y-top*scale;
  const double dw=bw*scale,dh=bh*scale;
  const int x0=std::max(0,int(std::floor(vx)));
  const int y0=std::max(0,int(std::floor(vy)));
  const int x1=std::min(int(width),int(std::ceil(vx+dw)));
  const int y1=std::min(int(height),int(std::ceil(vy+dh)));
  if(x1<=x0||y1<=y0)return;
  const std::size_t dst_stride=std::size_t(width)*4;
  for(int y=y0;y<y1;++y){
    const int sy=std::clamp(int((y+0.5-vy)/dh*bh),0,bh-1);
    const std::uint8_t* srow=bgra+std::size_t(sy)*std::size_t(bw)*4;
    std::uint8_t* drow=rgba.data()+std::size_t(y)*dst_stride;
    for(int x=x0;x<x1;++x){
      const int sx=std::clamp(int((x+0.5-vx)/dw*bw),0,bw-1);
      const std::uint8_t* s=srow+std::size_t(sx)*4;
      const unsigned a=s[3];
      if(!a)continue;
      std::uint8_t* d=drow+std::size_t(x)*4;
      // Premultiplied BGRA -> premultiplied RGBA canvas
      if(a>=255u){
        d[0]=s[2];
        d[1]=s[1];
        d[2]=s[0];
        d[3]=255;
      }else{
        const unsigned inv=255u-a;
        d[0]=std::uint8_t(std::min<unsigned>(255u,s[2]+div255(unsigned(d[0])*inv)));
        d[1]=std::uint8_t(std::min<unsigned>(255u,s[1]+div255(unsigned(d[1])*inv)));
        d[2]=std::uint8_t(std::min<unsigned>(255u,s[0]+div255(unsigned(d[2])*inv)));
        d[3]=std::uint8_t(a+div255(unsigned(d[3])*inv));
      }
    }
  }
}

void write_png(const std::filesystem::path& path,const Canvas& canvas) {
  if(!canvas.width||!canvas.height||canvas.rgba.size()!=std::size_t(canvas.width)*canvas.height*4)throw std::invalid_argument("invalid RGBA canvas");
  // PNG stores straight (unassociated) alpha, while Canvas is premultiplied.
  std::vector<std::uint8_t> raw;raw.reserve((std::size_t(canvas.width)*4+1)*canvas.height);
  for(unsigned y=0;y<canvas.height;++y){
    raw.push_back(0);
    for(unsigned x=0;x<canvas.width;++x){
      const auto* px=canvas.rgba.data()+(std::size_t(y)*canvas.width+x)*4;
      const unsigned a=px[3];
      if(a==0||a==255){
        raw.insert(raw.end(),px,px+4);
      }else{
        raw.push_back(std::uint8_t(std::min(255u,(unsigned(px[0])*255u+a/2u)/a)));
        raw.push_back(std::uint8_t(std::min(255u,(unsigned(px[1])*255u+a/2u)/a)));
        raw.push_back(std::uint8_t(std::min(255u,(unsigned(px[2])*255u+a/2u)/a)));
        raw.push_back(std::uint8_t(a));
      }
    }
  }
  std::vector<std::uint8_t> deflate{0x78,0x01};
  for(std::size_t pos=0;pos<raw.size();){const auto n=std::min<std::size_t>(65535,raw.size()-pos);const bool last=pos+n==raw.size();deflate.push_back(last?1:0);deflate.push_back(std::uint8_t(n));deflate.push_back(std::uint8_t(n>>8));const auto inv=std::uint16_t(~std::uint16_t(n));deflate.push_back(std::uint8_t(inv));deflate.push_back(std::uint8_t(inv>>8));deflate.insert(deflate.end(),raw.begin()+std::ptrdiff_t(pos),raw.begin()+std::ptrdiff_t(pos+n));pos+=n;}
  put_u32(deflate,adler32(raw));
  std::vector<std::uint8_t> png{137,80,78,71,13,10,26,10};std::vector<std::uint8_t> ihdr;put_u32(ihdr,canvas.width);put_u32(ihdr,canvas.height);ihdr.insert(ihdr.end(),{8,6,0,0,0});
  chunk(png,"IHDR",ihdr);chunk(png,"IDAT",deflate);chunk(png,"IEND",{});
  std::ofstream out(path,std::ios::binary);if(!out)throw std::runtime_error("cannot open PNG output: "+path.string());out.write(reinterpret_cast<const char*>(png.data()),std::streamsize(png.size()));if(!out)throw std::runtime_error("failed writing PNG output: "+path.string());
}
} // namespace epub
