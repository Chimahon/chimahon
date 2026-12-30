#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string_view>
#include <vector>

namespace epub::text {

enum class Direction { Horizontal, HorizontalRTL, Vertical };

struct FontMetrics {
  float ascent = 0;
  float descent = 0;
  float line_gap = 0;
  float line_height = 0;
};

struct Glyph {
  std::uint32_t id = 0;
  // UTF-8 byte range in the input, [cluster_begin, cluster_end).
  std::size_t cluster_begin = 0;
  std::size_t cluster_end = 0;
  float x_advance = 0;
  float y_advance = 0;
  float x_offset = 0;
  float y_offset = 0;
  bool missing = false;
  std::uint16_t fallback_slot = 0;
};

struct GlyphMask {
  std::uint32_t width = 0;
  std::uint32_t height = 0;
  // Offset from the pen origin to the bitmap's left edge and top edge.
  int left = 0;
  int top = 0;
  std::size_t stride = 0;
  // 8-bit grayscale, or premultiplied BGRA when is_color is true.
  std::vector<std::uint8_t> pixels;
  bool is_color = false;
  float color_scale = 1.0f;
};

class FontFace {
 public:
  // face_index selects a face in a collection such as a TTC file.
  // bold/italic request synthetic effects when no style face is available.
  FontFace(const char* path, float pixel_size, std::uint32_t face_index = 0,
           bool bold = false, bool italic = false);
  FontFace(const std::string_view path, float pixel_size,
           std::uint32_t face_index = 0, bool bold = false, bool italic = false);
  // Loads a face from memory (an embedded book font). The bytes are copied and
  // stay owned by the face.
  FontFace(const std::uint8_t* data, std::size_t size, float pixel_size,
           std::uint32_t face_index = 0, bool bold = false, bool italic = false);
  ~FontFace();

  FontFace(const FontFace&) = delete;
  FontFace& operator=(const FontFace&) = delete;
  FontFace(FontFace&&) noexcept;
  FontFace& operator=(FontFace&&) noexcept;

  FontMetrics metrics() const;
  // Advance of the space glyph in this direction, cached after first use
  // (layout asks for it per text node).
  double space_advance(Direction direction) const;
  std::vector<Glyph> shape(std::string_view utf8,
                           Direction direction = Direction::Horizontal) const;
  // Rasterized masks are cached per face; the reference stays valid for the
  // lifetime of the face.
  const GlyphMask& rasterize(std::uint32_t glyph_id) const;
  std::size_t mask_count() const;
  bool has_glyph(std::uint32_t codepoint) const;
  bool is_color_font() const;
  float bitmap_scale() const;
  float pixel_size() const;
  void* hb_font_handle() const;

 private:
  struct Impl;
  std::unique_ptr<Impl> impl_;
};

}  // namespace epub::text
