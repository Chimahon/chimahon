#include "font_engine.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <utility>

#include <ft2build.h>
#include FT_FREETYPE_H
#include FT_GLYPH_H
#include FT_SYNTHESIS_H
#include <hb.h>

namespace epub::text {
namespace {

// Browsers replace invalid UTF-8 with U+FFFD and keep going; a single bad
// byte in a publisher text node must not fail the whole chapter.
bool utf8_valid(std::string_view text) {
  const auto* bytes = reinterpret_cast<const unsigned char*>(text.data());
  std::size_t i = 0;
  while (i < text.size()) {
    const unsigned char lead = bytes[i];
    std::size_t count = 0;
    std::uint32_t cp = 0;
    if (lead <= 0x7f) {
      ++i;
      continue;
    } else if (lead >= 0xc2 && lead <= 0xdf) {
      count = 2;
      cp = lead & 0x1f;
    } else if (lead >= 0xe0 && lead <= 0xef) {
      count = 3;
      cp = lead & 0x0f;
    } else if (lead >= 0xf0 && lead <= 0xf4) {
      count = 4;
      cp = lead & 0x07;
    } else {
      return false;
    }
    if (i + count > text.size()) return false;
    for (std::size_t j = 1; j < count; ++j) {
      if ((bytes[i + j] & 0xc0) != 0x80) return false;
      cp = (cp << 6) | (bytes[i + j] & 0x3f);
    }
    if ((count == 3 && cp < 0x800) || (count == 4 && cp < 0x10000) ||
        (cp >= 0xd800 && cp <= 0xdfff) || cp > 0x10ffff)
      return false;
    i += count;
  }
  return true;
}

std::string utf8_sanitize(std::string_view text) {
  static constexpr char kReplacement[] = "\xEF\xBF\xBD";
  const auto* bytes = reinterpret_cast<const unsigned char*>(text.data());
  std::string out;
  out.reserve(text.size());
  std::size_t i = 0;
  while (i < text.size()) {
    const unsigned char lead = bytes[i];
    std::size_t count = 0;
    if (lead <= 0x7f) count = 1;
    else if (lead >= 0xc2 && lead <= 0xdf) count = 2;
    else if (lead >= 0xe0 && lead <= 0xef) count = 3;
    else if (lead >= 0xf0 && lead <= 0xf4) count = 4;
    bool ok = count > 0 && i + count <= text.size();
    std::uint32_t cp = count ? (lead & (count == 1 ? 0x7f : count == 2 ? 0x1f : count == 3 ? 0x0f : 0x07)) : 0;
    for (std::size_t j = 1; ok && j < count; ++j) {
      if ((bytes[i + j] & 0xc0) != 0x80) ok = false;
      else cp = (cp << 6) | (bytes[i + j] & 0x3f);
    }
    if (ok && ((count == 3 && cp < 0x800) || (count == 4 && cp < 0x10000) ||
               (cp >= 0xd800 && cp <= 0xdfff) || cp > 0x10ffff))
      ok = false;
    if (ok) {
      out.append(text.substr(i, count));
      i += count;
    } else {
      out += kReplacement;
      ++i;
    }
  }
  return out;
}

float from_26_6(FT_Pos value) { return static_cast<float>(value) / 64.0f; }
// HarfBuzz positions from a plain hb_font are in 16.16 fixed point, unlike
// hb-ft's 26.6. Convert here (dividing by 65536).
float from_hb_fixed(int value) { return static_cast<float>(value) / 65536.0f; }

}  // namespace

struct FontFace::Impl {
  FT_Library library = nullptr;
  FT_Face face = nullptr;
  hb_face_t* hb_face = nullptr;
  hb_blob_t* blob = nullptr;
  hb_font_t* font = nullptr;
  std::vector<std::uint8_t> data; // keeps a memory face alive
  mutable std::mutex mutex;
  mutable std::unordered_map<std::uint32_t, GlyphMask> masks;
  // Direct-mapped front cache: most pages reuse a few thousand glyphs, so a
  // hash lookup per glyph per draw was measurable (idea from Mihon's
  // dictionary-renderer-core portable_renderer).
  static constexpr std::size_t kFrontCacheSize = 2048;
  mutable std::array<const GlyphMask*, kFrontCacheSize> front_masks{};
  mutable std::array<std::uint32_t, kFrontCacheSize> front_ids{};
  mutable bool metrics_cached = false;
  mutable FontMetrics cached_metrics;
  mutable double cached_space_h = -1;
  mutable double cached_space_v = -1;
  float pixels = 0;
  std::vector<std::string> paths;
  std::vector<std::unique_ptr<FontFace>> fallbacks;
  bool bold = false;
  bool italic = false;

  ~Impl() {
    if (font) hb_font_destroy(font);
    if (hb_face) hb_face_destroy(hb_face);
    if (blob) hb_blob_destroy(blob);
    if (face) FT_Done_Face(face);
    if (library) FT_Done_FreeType(library);
  }
};

FontFace::FontFace(const char* path, float pixel_size, std::uint32_t face_index,
                   bool bold, bool italic)
    : FontFace(path ? std::string_view(path) : std::string_view{}, pixel_size,
               face_index, bold, italic) {}

FontFace::FontFace(std::string_view path, float pixel_size,
                   std::uint32_t face_index, bool bold, bool italic)
    : impl_(std::make_unique<Impl>()) {
  if (path.empty()) throw std::invalid_argument("font path is empty");
  if (!std::isfinite(pixel_size) || pixel_size < 0.25f || pixel_size > 4096.0f)
    throw std::invalid_argument("font pixel size must be between 0.25 and 4096");
  impl_->pixels = pixel_size;
  impl_->bold = bold;
  impl_->italic = italic;

  const std::string owned_path(path);
  FT_Error error = FT_Init_FreeType(&impl_->library);
  if (error) throw std::runtime_error("FreeType initialization failed");
  error = FT_New_Face(impl_->library, owned_path.c_str(),
                      static_cast<FT_Long>(face_index), &impl_->face);
  if (error) throw std::runtime_error("cannot open font face: " + owned_path);
  const auto char_size = static_cast<FT_F26Dot6>(std::lround(pixel_size * 64.0f));
  error = FT_Set_Char_Size(impl_->face, 0, char_size, 72, 72);
  if (error) throw std::runtime_error("cannot set font pixel size");
  impl_->blob = hb_blob_create_from_file_or_fail(owned_path.c_str());
  if (!impl_->blob) throw std::runtime_error("cannot map font face: " + owned_path);
  impl_->hb_face = hb_face_create(impl_->blob, static_cast<unsigned int>(face_index));
  if (!impl_->hb_face) throw std::runtime_error("HarfBuzz face creation failed");
  impl_->font = hb_font_create(impl_->hb_face);
  if (!impl_->font) throw std::runtime_error("HarfBuzz font creation failed");
  // hb-ft auto-scaled the font to the FreeType face size; with a plain
  // hb_face we must declare the scale ourselves. hb_font_set_scale wants
  // scale in 16.16 fixed point of *font units*: to reproduce hb-ft's
  // behaviour (advances in 26.6 pixels for a pixel_size face), the scale
  // is pixel_size * 64 * 1024 (26.6 px converted to 16.16). Positions are
  // then read back with from_hb_fixed (÷65536), giving pixels. Verified
  // on device: char_size (26.6) alone made advances 1024x too small
  // (every glyph stacked at the origin); pixel_size*65536 alone made
  // them 65536x too large.
  const int scale = static_cast<int>(char_size) * 1024;
  hb_font_set_scale(impl_->font, scale, scale);
}

std::size_t FontFace::mask_count() const {
  if (!impl_) return 0;
  std::lock_guard<std::mutex> lock(impl_->mutex);
  return impl_->masks.size();
}

FontFace::FontFace(const std::uint8_t* data, std::size_t size, float pixel_size,
                   std::uint32_t face_index, bool bold, bool italic)
    : impl_(std::make_unique<Impl>()) {
  if (!data || size == 0) throw std::invalid_argument("font data is empty");
  if (!std::isfinite(pixel_size) || pixel_size < 0.25f || pixel_size > 4096.0f)
    throw std::invalid_argument("font pixel size must be between 0.25 and 4096");
  impl_->pixels = pixel_size;
  impl_->bold = bold;
  impl_->italic = italic;
  impl_->data.assign(data, data + size);

  FT_Error error = FT_Init_FreeType(&impl_->library);
  if (error) throw std::runtime_error("FreeType initialization failed");
  error = FT_New_Memory_Face(impl_->library, impl_->data.data(),
                             static_cast<FT_Long>(impl_->data.size()),
                             static_cast<FT_Long>(face_index), &impl_->face);
  if (error) throw std::runtime_error("cannot open embedded font face");
  const auto char_size = static_cast<FT_F26Dot6>(std::lround(pixel_size * 64.0f));
  error = FT_Set_Char_Size(impl_->face, 0, char_size, 72, 72);
  if (error) throw std::runtime_error("cannot set font pixel size");
  impl_->blob = hb_blob_create(reinterpret_cast<const char*>(impl_->data.data()),
                                           static_cast<unsigned int>(impl_->data.size()),
                                           HB_MEMORY_MODE_READONLY, nullptr, nullptr);
  if (!impl_->blob) throw std::runtime_error("HarfBuzz blob creation failed");
  impl_->hb_face = hb_face_create(impl_->blob, static_cast<unsigned int>(face_index));
  if (!impl_->hb_face) throw std::runtime_error("HarfBuzz face creation failed");
  impl_->font = hb_font_create(impl_->hb_face);
  if (!impl_->font) throw std::runtime_error("HarfBuzz font creation failed");
  const int scale = static_cast<int>(char_size) * 1024;
  hb_font_set_scale(impl_->font, scale, scale);
}

FontFace::~FontFace() = default;
FontFace::FontFace(FontFace&&) noexcept = default;
FontFace& FontFace::operator=(FontFace&&) noexcept = default;

FontMetrics FontFace::metrics() const {
  if (!impl_) throw std::logic_error("font face has been moved from");
  std::lock_guard<std::mutex> lock(impl_->mutex);
  if (impl_->metrics_cached) return impl_->cached_metrics;
  const auto& m = impl_->face->size->metrics;
  FontMetrics out;
  out.ascent = from_26_6(m.ascender);
  out.descent = -from_26_6(m.descender);
  out.line_height = from_26_6(m.height);
  out.line_gap = std::max(0.0f, out.line_height - out.ascent - out.descent);
  impl_->cached_metrics = out;
  impl_->metrics_cached = true;
  return out;
}

double FontFace::space_advance(Direction direction) const {
  if (!impl_) throw std::logic_error("font face has been moved from");
  double& slot = direction == Direction::Vertical ? impl_->cached_space_v
                                                   : impl_->cached_space_h;
  {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    if (slot >= 0) return slot;
  }
  double advance = 0;
  for (const auto& g : shape(" ", direction))
    advance += std::abs(direction == Direction::Vertical ? g.y_advance : g.x_advance);
  std::lock_guard<std::mutex> lock(impl_->mutex);
  slot = advance;
  return slot;
}

// Paths stay fixed for the lifetime of the document. Open each font only on a miss.
void FontFace::set_fallbacks(const std::vector<std::string>& paths) {
  if (paths.empty() || !impl_->paths.empty()) return;
  impl_->paths.assign(paths.begin(), paths.begin() + std::min<std::size_t>(paths.size(), 255));
  impl_->fallbacks.resize(impl_->paths.size());
}

std::vector<Glyph> FontFace::shape(std::string_view input, Direction direction) const {
  auto primary = shape_primary(input, direction);
  if (impl_->paths.empty() || std::none_of(primary.begin(), primary.end(),
      [](const Glyph& g) { return g.missing; })) return primary;
  std::lock_guard<std::mutex> lock(impl_->mutex);
  std::vector<Glyph> result;
  result.reserve(primary.size());
  for (std::size_t i = 0; i < primary.size();) {
    const auto& g = primary[i];
    std::size_t end = i + 1;
    bool missing = g.missing;
    while (end < primary.size() && primary[end].cluster_begin == g.cluster_begin)
      missing |= primary[end++].missing;
    bool replaced = false;
    if (missing && g.cluster_end <= input.size()) {
      // Shape the complete grapheme, preserving variation selectors and UTF-8 byte ranges.
      for (std::size_t j = 0; j < impl_->paths.size(); ++j) {
        auto& face = impl_->fallbacks[j];
        auto& path = impl_->paths[j];
        if (path.empty()) continue;
        if (!face) {
          try {
            face = std::make_unique<FontFace>(path, impl_->pixels, 0, impl_->bold, impl_->italic);
          } catch (const std::runtime_error&) {
            path.clear();
            continue;
          }
        }
        auto candidate = face->shape_primary(input.substr(g.cluster_begin, g.cluster_end - g.cluster_begin), direction);
        if (candidate.empty() || std::any_of(candidate.begin(), candidate.end(),
            [](const Glyph& v) { return v.missing; })) continue;
        for (auto& v : candidate) {
          // OpenType glyph IDs fit in 16 bits. Keep the face in the high byte for painting.
          v.id |= std::uint32_t(j + 1) << 24;
          v.cluster_begin += g.cluster_begin;
          v.cluster_end += g.cluster_begin;
          result.push_back(v);
        }
        replaced = true;
        break;
      }
    }
    if (!replaced) result.insert(result.end(), primary.begin() + i, primary.begin() + end);
    i = end;
  }
  return result;
}

std::vector<Glyph> FontFace::shape_primary(std::string_view utf8,
                                  Direction direction) const {
  if (!impl_) throw std::logic_error("font face has been moved from");
  // Invalid UTF-8 (publisher bug, or a non-text spine item parsed as XHTML)
  // is replaced with U+FFFD, as browsers do, instead of failing the chapter.
  std::string cleaned;
  std::string_view input = utf8;
  if (!utf8_valid(utf8)) {
    cleaned = utf8_sanitize(utf8);
    input = cleaned;
  }
  if (input.empty()) return {};
  if (input.size() > static_cast<std::size_t>(INT_MAX))
    throw std::length_error("text run is too long to shape");

  std::lock_guard<std::mutex> lock(impl_->mutex);
  // Reused per thread: shaping runs per text node, and buffer creation was
  // pure overhead in chapter layouts.
  thread_local hb_buffer_t* buffer = hb_buffer_create();
  if (!buffer) throw std::runtime_error("HarfBuzz buffer allocation failed");
  hb_buffer_reset(buffer);
  hb_buffer_set_cluster_level(buffer, HB_BUFFER_CLUSTER_LEVEL_MONOTONE_GRAPHEMES);
  hb_buffer_add_utf8(buffer, input.data(), static_cast<int>(input.size()), 0,
                     static_cast<int>(input.size()));
  hb_buffer_guess_segment_properties(buffer);
  if (direction == Direction::Vertical)
    hb_buffer_set_direction(buffer, HB_DIRECTION_TTB);
  else if (direction == Direction::HorizontalRTL)
    hb_buffer_set_direction(buffer, HB_DIRECTION_RTL);
  hb_shape(impl_->font, buffer, nullptr, 0);

  unsigned int count = 0;
  const hb_glyph_info_t* infos = hb_buffer_get_glyph_infos(buffer, &count);
  const hb_glyph_position_t* positions = hb_buffer_get_glyph_positions(buffer, &count);
  if (hb_buffer_get_content_type(buffer) != HB_BUFFER_CONTENT_TYPE_GLYPHS ||
      (count && (!infos || !positions))) {
    throw std::runtime_error("HarfBuzz shaping failed");
  }

  std::vector<Glyph> result;
  result.reserve(count);
  if (count == 0) return result;
  // HB_BUFFER_CLUSTER_LEVEL_MONOTONE_GRAPHEMES produces monotonic clusters:
  // non-decreasing for LTR/TTB (99.9% of text) and non-increasing for RTL.
  // Verify monotonicity in O(N) to skip allocating/sorting/binary-searching
  // `boundaries` on every text run.
  bool non_decreasing = true;
  bool non_increasing = true;
  for (unsigned int i = 1; i < count; ++i) {
    if (infos[i].cluster < infos[i - 1].cluster) non_decreasing = false;
    if (infos[i].cluster > infos[i - 1].cluster) non_increasing = false;
  }
  if (non_decreasing) {
    for (unsigned int i = 0; i < count;) {
      const std::size_t begin = std::min<std::size_t>(infos[i].cluster, input.size());
      unsigned int j = i + 1;
      while (j < count && std::min<std::size_t>(infos[j].cluster, input.size()) == begin) ++j;
      const std::size_t end = j < count ? std::min<std::size_t>(infos[j].cluster, input.size()) : input.size();
      for (unsigned int k = i; k < j; ++k) {
        Glyph glyph;
        glyph.id = infos[k].codepoint;
        glyph.cluster_begin = begin;
        glyph.cluster_end = end;
        glyph.x_advance = from_hb_fixed(positions[k].x_advance);
        glyph.y_advance = from_hb_fixed(positions[k].y_advance);
        glyph.x_offset = from_hb_fixed(positions[k].x_offset);
        glyph.y_offset = from_hb_fixed(positions[k].y_offset);
        glyph.missing = glyph.id == 0;
        result.push_back(glyph);
      }
      i = j;
    }
    return result;
  }
  if (non_increasing) {
    // RTL visual order: infos[0].cluster is the largest offset (ends at input.size()),
    // decreasing monotonically toward 0 at infos[count - 1].
    std::size_t next_boundary = input.size();
    for (unsigned int i = 0; i < count;) {
      const std::size_t begin = std::min<std::size_t>(infos[i].cluster, input.size());
      unsigned int j = i + 1;
      while (j < count && std::min<std::size_t>(infos[j].cluster, input.size()) == begin) ++j;
      for (unsigned int k = i; k < j; ++k) {
        Glyph glyph;
        glyph.id = infos[k].codepoint;
        glyph.cluster_begin = begin;
        glyph.cluster_end = next_boundary;
        glyph.x_advance = from_hb_fixed(positions[k].x_advance);
        glyph.y_advance = from_hb_fixed(positions[k].y_advance);
        glyph.x_offset = from_hb_fixed(positions[k].x_offset);
        glyph.y_offset = from_hb_fixed(positions[k].y_offset);
        glyph.missing = glyph.id == 0;
        result.push_back(glyph);
      }
      next_boundary = begin;
      i = j;
    }
    return result;
  }
  std::vector<std::size_t> boundaries;
  boundaries.reserve(count + 1);
  for (unsigned int i = 0; i < count; ++i)
    boundaries.push_back(std::min<std::size_t>(infos[i].cluster, input.size()));
  boundaries.push_back(input.size());
  std::sort(boundaries.begin(), boundaries.end());
  boundaries.erase(std::unique(boundaries.begin(), boundaries.end()),
                   boundaries.end());

  for (unsigned int i = 0; i < count; ++i) {
    const std::size_t begin = std::min<std::size_t>(infos[i].cluster, input.size());
    auto next = std::upper_bound(boundaries.begin(), boundaries.end(), begin);
    Glyph glyph;
    glyph.id = infos[i].codepoint;
    glyph.cluster_begin = begin;
    glyph.cluster_end = next == boundaries.end() ? input.size() : *next;
    glyph.x_advance = from_hb_fixed(positions[i].x_advance);
    glyph.y_advance = from_hb_fixed(positions[i].y_advance);
    glyph.x_offset = from_hb_fixed(positions[i].x_offset);
    glyph.y_offset = from_hb_fixed(positions[i].y_offset);
    glyph.missing = glyph.id == 0;
    result.push_back(glyph);
  }
  return result;
}

const GlyphMask& FontFace::rasterize(std::uint32_t glyph_id) const {
  if (!impl_) throw std::logic_error("font face has been moved from");
  std::lock_guard<std::mutex> lock(impl_->mutex);
  if (const auto slot = glyph_id >> 24) {
    auto& face = impl_->fallbacks.at(slot - 1);
    if (!face) {
      // A face can be recreated between layout and paint when the small font cache evicts it.
      face = std::make_unique<FontFace>(impl_->paths.at(slot - 1), impl_->pixels, 0, impl_->bold, impl_->italic);
    }
    return face->rasterize(glyph_id & 0x00ffffffu);
  }
  if (glyph_id >= static_cast<std::uint32_t>(impl_->face->num_glyphs))
    throw std::out_of_range("glyph id is outside this font face");
  const std::size_t front_slot = glyph_id & (Impl::kFrontCacheSize - 1);
  if (impl_->front_masks[front_slot] &&
      impl_->front_ids[front_slot] == glyph_id)
    return *impl_->front_masks[front_slot];
  auto cached = impl_->masks.find(glyph_id);
  if (cached != impl_->masks.end()) {
    impl_->front_masks[front_slot] = &cached->second;
    impl_->front_ids[front_slot] = glyph_id;
    return cached->second;
  }
  FT_Error error;
  if (!impl_->italic && !impl_->bold) {
    // The common case: FreeType can load and render in one call.
    error = FT_Load_Glyph(impl_->face, glyph_id, FT_LOAD_DEFAULT | FT_LOAD_RENDER);
    if (error) throw std::runtime_error("FreeType could not rasterize glyph");
  } else {
    if (impl_->italic) {
      FT_Matrix matrix;
      matrix.xx = 1 << 16;
      matrix.xy = int(0.2 * (1 << 16));
      matrix.yx = 0;
      matrix.yy = 1 << 16;
      FT_Set_Transform(impl_->face, &matrix, nullptr);
    } else {
      FT_Set_Transform(impl_->face, nullptr, nullptr);
    }
    error = FT_Load_Glyph(impl_->face, glyph_id, FT_LOAD_DEFAULT);
    if (error) throw std::runtime_error("FreeType could not load glyph");
    if (impl_->bold) FT_GlyphSlot_Embolden(impl_->face->glyph);
    error = FT_Render_Glyph(impl_->face->glyph, FT_RENDER_MODE_NORMAL);
    if (error) throw std::runtime_error("FreeType could not rasterize glyph");
  }

  const FT_Bitmap& bitmap = impl_->face->glyph->bitmap;
  GlyphMask result;
  result.width = bitmap.width;
  result.height = bitmap.rows;
  result.left = impl_->face->glyph->bitmap_left;
  result.top = impl_->face->glyph->bitmap_top;
  result.stride = bitmap.width;
  // The copy loops below fill every pixel in the formats FreeType returns
  // for text (gray/mono); zero-filling first was pure overhead.
  result.pixels.resize(result.stride * result.height);

  const int pitch = bitmap.pitch;
  const std::size_t source_pitch = static_cast<std::size_t>(std::abs(pitch));
  for (std::uint32_t y = 0; y < result.height; ++y) {
    const auto source_y = pitch >= 0 ? y : result.height - 1 - y;
    const unsigned char* source = bitmap.buffer + source_y * source_pitch;
    auto* destination = result.pixels.data() + y * result.stride;
    if (bitmap.pixel_mode == FT_PIXEL_MODE_GRAY) {
      if (bitmap.num_grays == 256) {
        std::memcpy(destination, source, result.width);
      } else {
        for (std::uint32_t x = 0; x < result.width; ++x)
          destination[x] = static_cast<std::uint8_t>(
              (static_cast<unsigned int>(source[x]) * 255u) /
              std::max<unsigned int>(1, bitmap.num_grays - 1));
      }
    } else if (bitmap.pixel_mode == FT_PIXEL_MODE_MONO) {
      for (std::uint32_t x = 0; x < result.width; ++x)
        destination[x] = (source[x >> 3] & (0x80u >> (x & 7))) ? 255 : 0;
    } else if (result.width && result.height) {
      throw std::runtime_error("unsupported FreeType bitmap pixel mode");
    }
  }
  auto inserted = impl_->masks.emplace(glyph_id, std::move(result)).first;
  impl_->front_masks[front_slot] = &inserted->second;
  impl_->front_ids[front_slot] = glyph_id;
  return inserted->second;
}

}  // namespace epub::text
