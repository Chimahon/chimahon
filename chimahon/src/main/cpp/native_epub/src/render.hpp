#pragma once

#include "geometry.hpp"
#include <cstdint>
#include <filesystem>
#include <vector>

namespace epub {

struct Image;
namespace text { struct GlyphMask; }
struct GrayBitmap {
  unsigned width{}, height{};
  int left{}, top{}; // offset from glyph pen origin; top is positive above baseline
  std::vector<std::uint8_t> pixels;
};

struct Canvas {
  unsigned width{}, height{};
  std::vector<std::uint8_t> rgba;
  Canvas(unsigned w, unsigned h, std::uint32_t background = 0xffffffffu);
  void clear(std::uint32_t background = 0xffffffffu);
  void blend(const GrayBitmap& bitmap, double pen_x, double baseline_y,
             std::uint32_t color = 0x000000ffu);
  void blend(const text::GlyphMask& bitmap, double pen_x, double baseline_y,
             std::uint32_t color = 0x000000ffu);
  void blend_bgra(const std::uint8_t* bgra, int width, int height,
                  int left, int top, double pen_x, double baseline_y,
                  float scale = 1.0f);
  void fill_rect(const Rect& rect, std::uint32_t color = 0x000000ffu);
  void fill_rounded_rect(const Rect& rect, double radius, std::uint32_t color = 0x000000ffu);
  void draw_image(const Image& image, const Rect& rect);
  void fill_circle(double cx, double cy, double radius, std::uint32_t color = 0x000000ffu);
};

// Writes a standards-compliant RGBA PNG using uncompressed DEFLATE blocks.
void write_png(const std::filesystem::path& path, const Canvas& canvas);

} // namespace epub
