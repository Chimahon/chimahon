#include <jni.h>

#include <android/log.h>

#include <algorithm>
#include <cctype>
#include <cstring>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <limits>
#include <map>
#include <memory>
#include <set>
#include <sstream>
#include <string>
#include <tuple>
#include <unordered_map>
#include <utility>
#include <vector>

#include "epub.hpp"
#include "font_engine.hpp"
#include "image.hpp"
#include "layout.hpp"
#include "render.hpp"
#include "style.hpp"
#include "xhtml.hpp"
#include "android_dictionary_fonts.h"
#include "portable_color_glyph.hpp"
#include <hb.h>
#include <hb-ot.h>

namespace {

using native_epub::Book;
using native_epub::SpineItem;

std::string read_file(const std::filesystem::path& path) {
  std::ifstream in(path, std::ios::binary);
  if (!in) throw std::runtime_error("cannot open input: " + path.string());
  return {std::istreambuf_iterator<char>(in), {}};
}

std::string path_utf8(const std::filesystem::path& path) {
  const auto text = path.u8string();
  return {reinterpret_cast<const char*>(text.data()), text.size()};
}

std::string json_string(const std::string& text) {
  std::ostringstream out;
  out << '"';
  for (unsigned char c : text) {
    switch (c) {
      case '"': out << "\\\""; break;
      case '\\': out << "\\\\"; break;
      case '\n': out << "\\n"; break;
      case '\r': out << "\\r"; break;
      case '\t': out << "\\t"; break;
      default:
        if (c < 32) out << ' ';
        else out << char(c);
    }
  }
  out << '"';
  return out.str();
}

const epub::Node* find_tag(const epub::Node& node, const std::string& tag) {
  if (node.kind == epub::Node::Kind::element && node.tag == tag) return &node;
  for (const auto& child : node.children) {
    if (const auto* found = find_tag(*child, tag)) return found;
  }
  return nullptr;
}

void append_text(const epub::Node& node, std::string& out) {
  if (node.kind == epub::Node::Kind::element && (node.tag == "rt" || node.tag == "rp"))
    return;
  if (node.kind == epub::Node::Kind::text) out += node.text;
  for (const auto& child : node.children) append_text(*child, out);
}

std::string collapse_space(std::string text) {
  std::string out;
  bool space = false;
  for (unsigned char c : text) {
    if (std::isspace(c)) {
      space = !out.empty();
    } else {
      if (space) out.push_back(' ');
      out.push_back(char(c));
      space = false;
    }
  }
  return out;
}

void collect_inline(const epub::Node& node, std::vector<std::string>& sheets) {
  if (node.kind == epub::Node::Kind::element && node.tag == "style") {
    std::string css;
    for (const auto& child : node.children)
      if (child->kind == epub::Node::Kind::text) css += child->text;
    sheets.push_back(css);
  }
  for (const auto& child : node.children) collect_inline(*child, sheets);
}

void collect_html_links(const epub::Node& node, const std::filesystem::path& base,
                        std::vector<std::string>& sheets) {
  if (node.kind == epub::Node::Kind::element && node.tag == "link" &&
      node.attr("rel").find("stylesheet") != std::string::npos && !node.attr("href").empty()) {
    const auto href = node.attr("href");
    if (href.find(':') == std::string::npos && href.find('#') == std::string::npos)
      sheets.push_back(read_file(base / std::filesystem::u8path(href)));
  }
  for (const auto& child : node.children) collect_html_links(*child, base, sheets);
}

void load_epub_sheet(const std::string& path, const Book& book,
                     std::vector<std::string>& sheets, std::set<std::string>& active,
                     unsigned depth = 0) {
  if (depth > 16) throw std::runtime_error("stylesheet import depth exceeded");
  if (!active.insert(path).second) throw std::runtime_error("cyclic stylesheet import: " + path);
  const auto bytes = book.read_resource(path);
  std::string css(bytes.begin(), bytes.end());
  // Manual comment strip + @import scan: std::regex over publisher-sized
  // stylesheets was a measurable part of chapter-open time.
  {
    std::string stripped;
    stripped.reserve(css.size());
    for (std::size_t i = 0; i < css.size();) {
      if (i + 1 < css.size() && css[i] == '/' && css[i + 1] == '*') {
        const auto e = css.find("*/", i + 2);
        std::fill_n(std::back_inserter(stripped), (e == std::string::npos ? css.size() : e + 2) - i, ' ');
        i = e == std::string::npos ? css.size() : e + 2;
      } else {
        stripped.push_back(css[i++]);
      }
    }
    css = std::move(stripped);
  }
  auto is_space = [](char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n'; };
  auto iequals_at = [&](std::size_t at, const char* word) {
    const std::size_t n = std::strlen(word);
    if (at + n > css.size()) return false;
    for (std::size_t k = 0; k < n; ++k)
      if (std::tolower(static_cast<unsigned char>(css[at + k])) != word[k]) return false;
    return true;
  };
  std::string own;
  std::size_t end = 0;
  for (std::size_t pos = 0;;) {
    std::size_t at = std::string::npos;
    for (std::size_t i = pos; i + 6 < css.size(); ++i) {
      if (css[i] == '@' && iequals_at(i, "@import")) { at = i; break; }
    }
    if (at == std::string::npos) break;
    std::size_t p = at + 7;
    while (p < css.size() && is_space(css[p])) ++p;
    std::string href;
    std::size_t after = p;
    if (iequals_at(p, "url(")) {
      const auto close = css.find(')', p + 4);
      if (close == std::string::npos) break;
      std::size_t a = p + 4, b = close;
      while (a < b && is_space(css[a])) ++a;
      while (b > a && is_space(css[b - 1])) --b;
      if (b - a >= 2 && (css[a] == '"' || css[a] == '\'') && css[b - 1] == css[a]) { ++a; --b; }
      href = css.substr(a, b - a);
      after = close + 1;
    } else if (p < css.size() && (css[p] == '"' || css[p] == '\'')) {
      const auto close = css.find(css[p], p + 1);
      if (close == std::string::npos) break;
      href = css.substr(p + 1, close - p - 1);
      after = close + 1;
    } else {
      pos = at + 7;
      continue;
    }
    const auto semi = css.find(';', after);
    if (semi == std::string::npos) break;
    own += css.substr(end, at - end);
    end = semi + 1;
    pos = end;
    if (css.substr(after, semi - after).find_first_not_of(" \t\r\n") != std::string::npos) {
      // Skip media/supports-qualified @import rules without dropping the rest of the sheet.
      continue;
    }
    try {
      load_epub_sheet(Book::resolve_href(path, href), book, sheets, active, depth + 1);
    } catch (const std::exception&) {
      // A missing or broken @import must not lose the importing sheet;
      // browsers simply skip the failed import.
    }
  }
  own += css.substr(end);
  sheets.push_back(own);
  active.erase(path);
}

void collect_epub(const epub::Node& node, const std::string& chapter, const Book& book,
                  std::vector<std::string>& sheets) {
  if (node.kind == epub::Node::Kind::element && node.tag == "link" &&
      node.attr("rel").find("stylesheet") != std::string::npos && !node.attr("href").empty()) {
    const auto href = node.attr("href");
    if (href.find(':') == std::string::npos && href.find('#') == std::string::npos) {
      try {
        const auto path = Book::resolve_href(chapter, href);
        std::set<std::string> active;
        load_epub_sheet(path, book, sheets, active);
      } catch (const std::exception&) {
        // Linked stylesheets that are absent from the archive (seen in
        // Calibre exports) are skipped by browsers; failing the whole
        // chapter here made such books unreadable.
      }
    }
  }
  if (node.kind == epub::Node::Kind::element && node.tag == "style") {
    std::string css;
    for (const auto& child : node.children)
      if (child->kind == epub::Node::Kind::text) css += child->text;
    sheets.push_back(css);
  }
  for (const auto& child : node.children) collect_epub(*child, chapter, book, sheets);
}

// --- Publisher fonts -------------------------------------------------------

// Collects @font-face declarations with their urls resolved to package paths.
void collect_font_faces(const epub::Node& node, const std::string& chapter, const Book& book,
                        std::vector<epub::FontFaceSource>& out) {
  if (node.kind == epub::Node::Kind::element && node.tag == "link" &&
      node.attr("rel").find("stylesheet") != std::string::npos && !node.attr("href").empty()) {
    const auto href = node.attr("href");
    if (href.find(':') == std::string::npos && href.find('#') == std::string::npos) {
      try {
        const auto path = Book::resolve_href(chapter, href);
        const auto bytes = book.read_resource(path);
        const std::string css(bytes.begin(), bytes.end());
        for (const auto& rule : epub::parse_font_faces(css)) {
          try {
            out.push_back({rule.family, Book::resolve_href(path, rule.url)});
          } catch (const std::exception&) {
          }
        }
      } catch (const std::exception&) {
      }
    }
  }
  if (node.kind == epub::Node::Kind::element && node.tag == "style") {
    std::string css;
    for (const auto& child : node.children)
      if (child->kind == epub::Node::Kind::text) css += child->text;
    for (const auto& rule : epub::parse_font_faces(css)) {
      try {
        out.push_back({rule.family, Book::resolve_href(chapter, rule.url)});
      } catch (const std::exception&) {
      }
    }
  }
  for (const auto& child : node.children) collect_font_faces(*child, chapter, book, out);
}

bool hidden_text_tag(const std::string& tag) {
  return tag == "head" || tag == "style" || tag == "script" || tag == "title" ||
         tag == "rt" || tag == "rp" || tag == "rtc";
}

void collect_text_sample(const epub::Node& node, std::string& out, std::size_t limit) {
  if (out.size() >= limit) return;
  if (node.kind == epub::Node::Kind::text) {
    for (unsigned char ch : node.text) {
      if (out.size() >= limit) break;
      if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n' || ch == '\f') continue;
      out.push_back(char(ch));
    }
    return;
  }
  if (node.kind == epub::Node::Kind::element && hidden_text_tag(node.tag)) return;
  for (const auto& child : node.children) collect_text_sample(*child, out, limit);
}

int page_for(const epub::Rect& rect, bool vertical, double total, double page_w, double page_h) {
  if (vertical) {
    const double distance = total - (rect.x + rect.width);
    return std::max(0, int(std::floor(distance / page_w)));
  }
  return std::max(0, int(std::floor((rect.y + rect.height * 0.999) / page_h)));
}

int page_count(const epub::LayoutResult& layout, bool vertical, double total,
               double page_w, double page_h) {
  int count = 1;
  for (const auto& fragment : layout.fragments)
    count = std::max(count, page_for(fragment.bounds, vertical, total, page_w, page_h) + 1);
  for (const auto& image : layout.images)
    count = std::max(count, page_for(image.bounds, vertical, total, page_w, page_h) + 1);
  return count;
}

epub::LayoutResult page_slice(const epub::LayoutResult& layout, int page, bool vertical,
                              double total, double page_w, double page_h) {
  epub::LayoutResult out;
  out.diagnostics = layout.diagnostics;
  const double offset = vertical ? total - double(page + 1) * page_w : double(page) * page_h;
  auto shift = [&](epub::Rect& rect) {
    if (vertical) rect.x -= offset;
    else rect.y -= offset;
  };
  for (const auto& fragment : layout.fragments) {
    if (page_for(fragment.bounds, vertical, total, page_w, page_h) != page) continue;
    epub::Fragment copy = fragment;
    shift(copy.bounds);
    for (auto& glyph : copy.glyphs) {
      if (vertical) glyph.pen_x -= offset;
      else glyph.baseline_y -= offset;
    }
    out.fragments.push_back(std::move(copy));
  }
  for (const auto& box : layout.boxes) {
    if (page_for(box.rect, vertical, total, page_w, page_h) != page) continue;
    epub::Box copy = box;
    shift(copy.rect);
    out.boxes.push_back(copy);
  }
  for (const auto& image : layout.images) {
    const bool full = image.bounds.width > page_w * 1.5 || image.bounds.height > page_h * 1.5;
    if (page_for(image.bounds, vertical, total, page_w, page_h) != page) continue;
    epub::ImagePlacement copy = image;
    if (full) copy.bounds = {0, 0, page_w, page_h};
    else shift(copy.bounds);
    out.images.push_back(std::move(copy));
  }
  return out;
}

struct FontCache {
  // Font faces own the rasterized glyph masks, so keeping them at book scope
  // makes chapter changes reuse the same masks instead of rasterizing again.
  // Keyed by (font_path, face_index, quantized_px_64, style_bits) so switching
  // font family or CJK regional TTC subface takes effect without stale cache hits.
  std::map<std::tuple<std::string, std::uint32_t, int, int>, std::unique_ptr<epub::text::FontFace>> faces;
  // Publisher font declared with @font-face. Resolved once per book; the faces
  // keyed by size/style are kept apart from the system font's.
  bool font_resolved = false;
  std::set<std::string> scanned_hrefs;
  std::string family;
  std::vector<std::uint8_t> bytes;
  std::map<std::pair<int, int>, std::unique_ptr<epub::text::FontFace>> embedded_faces;
  std::map<std::string, std::vector<std::uint8_t>> family_bytes;
  std::map<std::tuple<std::string, int, int>, std::unique_ptr<epub::text::FontFace>> family_faces;
  // Lazy cross-platform fallback catalog (reusing dictionary_system_fonts).
  // Slot index is 1-based index into `fallback_catalog` (0 = primary face).
  std::vector<dc_font_file> fallback_catalog;
  bool fallback_catalog_loaded = false;
  std::map<std::uint32_t, std::uint16_t> fallback_slot_cache;
  std::map<std::tuple<std::uint16_t, int, int>, std::unique_ptr<epub::text::FontFace>> fallback_faces;
  std::map<std::uint16_t, std::unique_ptr<epub::text::FontFace>> fallback_probe_faces;

  std::size_t maskCount() const {
    std::size_t count = 0;
    for (const auto& [key, face] : faces) count += face->mask_count();
    for (const auto& [key, face] : embedded_faces) count += face->mask_count();
    for (const auto& [key, face] : family_faces) count += face->mask_count();
    for (const auto& [key, face] : fallback_faces) count += face->mask_count();
    return count;
  }

  epub::text::FontFace* fallbackFace(std::uint16_t slot, double px, bool bold, bool italic) {
    if (slot == 0 || slot > fallback_catalog.size()) return nullptr;
    const int qpx = int(std::lround(px * 64.0));
    const int style_bits = int(bold) | (int(italic) << 1);
    const auto key = std::make_tuple(slot, qpx, style_bits);
    auto it = fallback_faces.find(key);
    if (it != fallback_faces.end()) return it->second.get();
    if (fallback_faces.size() > 96) fallback_faces.clear();
    const auto& entry = fallback_catalog[slot - 1];
    try {
      auto created = std::make_unique<epub::text::FontFace>(entry.path, float(px), entry.collection_index, bold, italic);
      return fallback_faces.emplace(key, std::move(created)).first->second.get();
    } catch (const std::exception&) {
      return nullptr;
    }
  }
};

struct BookHandle {
  std::shared_ptr<Book> book;
  std::shared_ptr<FontCache> fonts = std::make_shared<FontCache>();
  // Display density (px per CSS px), decoupled from font_scale so intrinsic
  // image sizes do not inflate when the user changes font size.
  double display_density = 0.0;
  // Cached probed image dimensions across chapters/relayouts (avoids repeated ZIP inflate).
  std::unordered_map<std::string, std::pair<int, int>> image_dims;
  // Cached compiled stylesheets keyed by (FNV-1a hash, total_bytes).
  std::map<std::pair<std::uint64_t, std::size_t>, epub::CompiledStylesheet> css_cache;
};

struct Document {
  std::shared_ptr<Book> book;
  std::string href;
  int width = 0, height = 0;
  int pages = 1;
  bool vertical = false;
  bool vertical_rtl = false;
  bool horizontal_rtl = false;
  bool continuous = false;
  double continuous_extent = 0.0;
  std::uint32_t background{0xffffffffu};
  epub::LayoutResult layout;
  std::vector<epub::LayoutResult> page_layouts;
  // Unbroken chapter-wide strip geometry for true continuous mode (shifted by
  // tile_delta(0), with tight glyph bounds precomputed and glyph arrays cleared).
  std::vector<epub::Fragment> continuous_fragments;
  std::vector<epub::ImagePlacement> continuous_images;
  // Precomputed per-page source bounds for O(1) pageAnchor, O(P) page_for_source,
  // and O(1) highlight rejection on non-overlapping pages.
  std::vector<int> page_first_anchor;
  std::vector<int> page_min_source;
  std::vector<int> page_max_source;
  std::shared_ptr<FontCache> fonts;
  std::map<std::string, epub::Image> images;
  std::vector<std::string> image_lru;
  std::size_t image_bytes = 0;
  // Element ids and legacy <a name> anchors, mapped to source byte offsets
  // (tag start, and first visible text inside when no leading <img>) plus
  // layout-assigned pages for empty/image anchors.
  std::map<std::string, std::pair<int, int>> anchor_sources;
  std::map<std::string, int> anchor_pages;
  std::unique_ptr<epub::Canvas> canvas;
  epub::FontLookup lookup;
  epub::FamilyFontLookup family_lookup;
  epub::FallbackFontLookup fallback_lookup;
  epub::ResourceResolver resolve;
  epub::ImageSizeLookup image_size;
};

void resolve_embedded_font(const std::shared_ptr<FontCache>& fonts, const epub::Node& root,
                           const std::string& href, const Book& book) {
  if (fonts->font_resolved) return;
  if (!fonts->scanned_hrefs.insert(href).second) return;
  std::vector<epub::FontFaceSource> declared;
  try {
    collect_font_faces(root, href, book, declared);
  } catch (const std::exception&) {
    return;
  }
  if (declared.empty()) return;
  fonts->font_resolved = true;
  for (const auto& rule : declared) {
    try {
      auto bytes = book.read_resource(rule.url);
      if (bytes.empty()) continue;
      if (fonts->bytes.empty()) {
        fonts->family = rule.family;
        fonts->bytes = bytes;
      }
      if (!fonts->family_bytes.count(rule.family)) {
        fonts->family_bytes.emplace(rule.family, std::move(bytes));
      }
      __android_log_print(ANDROID_LOG_DEBUG, "NativeEpub", "embedded font '%s' from %s",
                          rule.family.c_str(), rule.url.c_str());
    } catch (const std::exception&) {
    }
  }
}

// Shaping the document's own text is the cheapest honest way to know whether a
// publisher font is usable: a Latin-only face must not blank a Japanese book.
bool embedded_covers(FontCache& fonts, const std::string& text, float pixel_size) {
  if (text.empty() || fonts.bytes.empty()) return false;
  try {
    const float px = std::max(8.0f, pixel_size);
    const auto key = std::make_pair(int(std::lround(double(px) * 64.0)), 0);
    auto it = fonts.embedded_faces.find(key);
    if (it == fonts.embedded_faces.end()) {
      if (fonts.embedded_faces.size() > 48) fonts.embedded_faces.clear();
      it = fonts.embedded_faces.emplace(
          key, std::make_unique<epub::text::FontFace>(fonts.bytes.data(), fonts.bytes.size(), px)).first;
    }
    const auto glyphs = it->second->shape(text);
    if (glyphs.empty()) return false;
    std::size_t missing = 0;
    for (const auto& glyph : glyphs)
      if (glyph.missing) ++missing;
    const double ratio = double(missing) / double(glyphs.size());
    __android_log_print(ANDROID_LOG_DEBUG, "NativeEpub",
                        "embedded font coverage %.3f (%zu/%zu glyphs missing)", 1.0 - ratio,
                        missing, glyphs.size());
    return ratio <= 0.02;
  } catch (const std::exception&) {
    return false;
  }
}

void draw_decorations(epub::Canvas& canvas, const epub::Fragment& f) {
  if (f.text_decoration == 0 && f.emphasis_style == 0) return;
  const double size = f.font_size > 0 ? f.font_size : 16.0;
  const double thickness = std::max(1.0, size / 16.0);
  const bool vertical = f.writing == epub::Writing::vertical;
  const double baseline = f.glyphs.empty() ? f.bounds.y + f.bounds.height * 0.8
                                           : f.glyphs.front().baseline_y;
  if (!vertical) {
    if (f.text_decoration & 1)
      canvas.fill_rect({f.bounds.x, baseline + size * 0.08, f.bounds.width, thickness}, f.color);
    if (f.text_decoration & 2)
      canvas.fill_rect({f.bounds.x, baseline - size * 0.82, f.bounds.width, thickness}, f.color);
    if (f.text_decoration & 4)
      canvas.fill_rect({f.bounds.x, baseline - size * 0.32, f.bounds.width, thickness}, f.color);
    if (f.emphasis_style) {
      const double radius = f.emphasis_style == 2 ? size * 0.07 : size * 0.055;
      canvas.fill_circle(f.bounds.x + f.bounds.width * 0.5, f.bounds.y + size * 0.10,
                         radius, f.emphasis_color);
    }
  } else {
    if (f.text_decoration & 1)
      canvas.fill_rect({f.bounds.x - size * 0.05, f.bounds.y, thickness, f.bounds.height}, f.color);
    if (f.text_decoration & 2)
      canvas.fill_rect({f.bounds.x + f.bounds.width + size * 0.05, f.bounds.y,
                        thickness, f.bounds.height}, f.color);
    if (f.emphasis_style) {
      const double radius = f.emphasis_style == 2 ? size * 0.07 : size * 0.055;
      canvas.fill_circle(f.bounds.x + f.bounds.width + size * 0.25,
                         f.bounds.y + f.bounds.height * 0.5, radius, f.emphasis_color);
    }
  }
}

std::string jni_safe_utf8(std::string_view s) {
  // NewStringUTF aborts the process on invalid Modified UTF-8 under
  // CheckJNI; sanitize anything bound for Java (publisher metadata, hrefs,
  // search snippets) to valid UTF-8 with U+FFFD replacements.
  static constexpr char kReplacement[] = "\xEF\xBF\xBD";
  const auto* bytes = reinterpret_cast<const unsigned char*>(s.data());
  std::string out;
  out.reserve(s.size());
  std::size_t i = 0;
  while (i < s.size()) {
    const unsigned char lead = bytes[i];
    std::size_t count = 0;
    if (lead <= 0x7f) count = 1;
    else if (lead >= 0xc2 && lead <= 0xdf) count = 2;
    else if (lead >= 0xe0 && lead <= 0xef) count = 3;
    else if (lead >= 0xf0 && lead <= 0xf4) count = 4;
    bool ok = count > 0 && i + count <= s.size();
    std::uint32_t cp = count ? (lead & (count == 1 ? 0x7f : count == 2 ? 0x1f : count == 3 ? 0x0f : 0x07)) : 0;
    for (std::size_t j = 1; ok && j < count; ++j) {
      if ((bytes[i + j] & 0xc0) != 0x80) ok = false;
      else cp = (cp << 6) | (bytes[i + j] & 0x3f);
    }
    if (ok && ((count == 3 && cp < 0x800) || (count == 4 && cp < 0x10000) ||
               (cp >= 0xd800 && cp <= 0xdfff) || cp > 0x10ffff))
      ok = false;
    if (ok && count == 1 && lead == 0) ok = false; // NUL must be modified-UTF8 encoded
    if (ok) {
      if (count == 4) {
        // JNI NewStringUTF expects Modified UTF-8 (CESU-8 surrogate pairs for
        // supplementary code points like CJK Extension B kanji and emoji).
        const std::uint32_t u = cp - 0x10000u;
        const std::uint32_t hi = 0xd800u | (u >> 10);
        const std::uint32_t lo = 0xdc00u | (u & 0x3ffu);
        const char pair[6] = {
            char(0xe0u | ((hi >> 12) & 0x0fu)),
            char(0x80u | ((hi >> 6) & 0x3fu)),
            char(0x80u | (hi & 0x3fu)),
            char(0xe0u | ((lo >> 12) & 0x0fu)),
            char(0x80u | ((lo >> 6) & 0x3fu)),
            char(0x80u | (lo & 0x3fu)),
        };
        out.append(pair, 6);
      } else {
        out.append(s.substr(i, count));
      }
      i += count;
    } else {
      out += kReplacement;
      ++i;
    }
  }
  return out;
}
std::string jstring_to_string(JNIEnv* env, jstring value) {
  if (!value) return {};
  // GetStringUTFChars returns Modified UTF-8 (CESU-8), which encodes every
  // supplementary code point (emojis, CJK Ext-B) as two invalid 3-byte
  // surrogates that XHTML/FreeType turn into 6 replacement boxes. Decode from
  // UTF-16 directly to standard RFC 3629 UTF-8.
  const jsize len = env->GetStringLength(value);
  if (len <= 0) return {};
  const jchar* chars = env->GetStringChars(value, nullptr);
  if (!chars) return {};
  std::string result;
  result.reserve(static_cast<std::size_t>(len) * 2);
  auto emit = [&](std::uint32_t cp) {
    if (cp <= 0x7fu) {
      result.push_back(static_cast<char>(cp));
    } else if (cp <= 0x7ffu) {
      result.push_back(static_cast<char>(0xc0u | (cp >> 6)));
      result.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
    } else if (cp <= 0xffffu) {
      result.push_back(static_cast<char>(0xe0u | (cp >> 12)));
      result.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3fu)));
      result.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
    } else {
      result.push_back(static_cast<char>(0xf0u | (cp >> 18)));
      result.push_back(static_cast<char>(0x80u | ((cp >> 12) & 0x3fu)));
      result.push_back(static_cast<char>(0x80u | ((cp >> 6) & 0x3fu)));
      result.push_back(static_cast<char>(0x80u | (cp & 0x3fu)));
    }
  };
  for (jsize i = 0; i < len; ++i) {
    const std::uint32_t u = chars[i];
    if (u >= 0xd800u && u <= 0xdbffu && i + 1 < len) {
      const std::uint32_t lo = chars[i + 1];
      if (lo >= 0xdc00u && lo <= 0xdfffu) {
        emit(0x10000u + (((u - 0xd800u) << 10) | (lo - 0xdc00u)));
        ++i;
        continue;
      }
      emit(0xfffdu);
    } else if (u >= 0xdc00u && u <= 0xdfffu) {
      emit(0xfffdu);
    } else {
      emit(u);
    }
  }
  env->ReleaseStringChars(value, chars);
  return result;
}

void throw_java(JNIEnv* env, const std::exception& error) {
  jclass type = env->FindClass("java/lang/RuntimeException");
  if (type) env->ThrowNew(type, error.what());
}

BookHandle* from_handle(jlong handle) {
  return reinterpret_cast<BookHandle*>(handle);
}

Document* from_doc(jlong handle) {
  return reinterpret_cast<Document*>(handle);
}

const std::vector<epub::Fragment>* fragments_for_page(const Document* doc, jint page) {
  if (!doc) return nullptr;
  if (page < 0) return doc->continuous ? &doc->continuous_fragments : nullptr;
  if (page >= doc->pages) return nullptr;
  return &doc->page_layouts[std::size_t(page)].fragments;
}

double fragment_read_offset(const Document* doc, const epub::Rect& bounds) {
  if (!doc->vertical) return bounds.y;
  if (doc->vertical_rtl) return double(doc->width) - (bounds.x + bounds.width);
  return bounds.x;
}

double continuous_offset_for_source_impl(const Document* doc, int source) {
  if (!doc || !doc->continuous || doc->continuous_fragments.empty() || source < 0) return -1.0;
  double best_offset = -1.0;
  int best_distance = std::numeric_limits<int>::max();
  for (const auto& f : doc->continuous_fragments) {
    if (f.ruby || f.source_end <= f.source_begin) continue;
    const int sb = int(f.source_begin);
    const int se = int(f.source_end);
    const double off = std::max(0.0, fragment_read_offset(doc, f.bounds));
    if (sb <= source && source < se) return off;
    if (sb >= source) {
      const int dist = sb - source;
      if (dist < best_distance) {
        best_distance = dist;
        best_offset = off;
      }
    } else if (best_offset < 0.0) {
      const int dist = source - sb;
      if (dist < best_distance) {
        best_distance = dist;
        best_offset = off;
      }
    }
  }
  return best_offset;
}

// Source byte offset -> page. Text offsets survive relayout; page numbers do not.
int page_for_source(const Document* doc, int source) {
  if (source < 0 || doc->pages <= 0) return 0;
  int last_at_or_before = 0;
  int closest = 0;
  int closest_distance = std::numeric_limits<int>::max();
  for (int page = 0; page < doc->pages; ++page) {
    const std::size_t idx = std::size_t(page);
    const int anchor = doc->page_first_anchor[idx];
    if (anchor < 0) continue;
    if (source >= doc->page_min_source[idx] && source < doc->page_max_source[idx]) {
      for (const auto& fragment : doc->page_layouts[idx].fragments) {
        if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
        if (int(fragment.source_begin) <= source && source < int(fragment.source_end))
          return page;
      }
    }
    if (anchor <= source) last_at_or_before = page;
    const int distance = std::abs(anchor - source);
    if (distance < closest_distance) {
      closest_distance = distance;
      closest = page;
    }
  }
  return last_at_or_before > 0 ? last_at_or_before : closest;
}

int first_anchor_text_source(const epub::Node& node) {
  if (node.kind == epub::Node::Kind::text) {
    for (char ch : node.text) {
      if (!std::isspace(static_cast<unsigned char>(ch))) return int(node.source_begin);
    }
    return -1;
  }
  if (node.tag == "rt" || node.tag == "rp") return -1;
  for (const auto& child : node.children) {
    if (child->kind == epub::Node::Kind::element && child->tag == "img") return -2;
    const int found = first_anchor_text_source(*child);
    if (found != -1) return found;
  }
  return -1;
}

void collect_anchors(const epub::Node& node, std::map<std::string, std::pair<int, int>>& out) {
  if (node.kind == epub::Node::Kind::element) {
    const auto id = node.attr("id");
    const auto name = node.tag == "a" ? node.attr("name") : std::string{};
    if (!id.empty() || !name.empty()) {
      const int text_src = first_anchor_text_source(node);
      const std::pair<int, int> entry{int(node.source_begin), text_src >= 0 ? text_src : -1};
      if (!id.empty()) out.emplace(id, entry);
      if (!name.empty()) out.emplace(name, entry);
    }
  }
  for (const auto& child : node.children) collect_anchors(*child, out);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_openBook(JNIEnv* env, jclass, jstring path) {
  try {
    auto handle = std::make_unique<BookHandle>();
    handle->book = std::make_shared<Book>(Book::open(std::filesystem::u8path(jstring_to_string(env, path))));
    return reinterpret_cast<jlong>(handle.release());
  } catch (const std::exception& error) {
    throw_java(env, error);
    return 0;
  }
}

JNIEXPORT void JNICALL
Java_chimahon_nativeepub_NativeEpub_closeBook(JNIEnv*, jclass, jlong handle) {
  delete from_handle(handle);
}

JNIEXPORT jbyteArray JNICALL
Java_chimahon_nativeepub_NativeEpub_readResource(JNIEnv* env, jclass, jlong handle,
                                                 jstring resource) {
  try {
    if (!handle || !resource) return nullptr;
    auto* book_handle = from_handle(handle);
    const std::string res = jstring_to_string(env, resource);
    if (res.empty() || !book_handle->book) return nullptr;
    const auto bytes = book_handle->book->read_resource(res);
    if (bytes.empty()) return nullptr;
    jbyteArray out = env->NewByteArray(jsize(bytes.size()));
    if (!out) return nullptr;
    env->SetByteArrayRegion(out, 0, jsize(bytes.size()),
                            reinterpret_cast<const jbyte*>(bytes.data()));
    return out;
  } catch (const std::exception&) {
    return nullptr;
  }
}

// Chimahon virtual/extracted book: spine order and package directory come
// from Chimahon's EpubBook; resources read from base_dir on disk.
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_openExternal(JNIEnv* env, jclass, jstring base_dir,
                                                 jstring title, jstring author,
                                                 jstring content_directory,
                                                 jobjectArray spine_hrefs) {
  try {
    std::vector<std::string> spine;
    if (spine_hrefs) {
      const jsize count = env->GetArrayLength(spine_hrefs);
      spine.reserve(std::size_t(count));
      for (jsize i = 0; i < count; ++i) {
        auto href = static_cast<jstring>(env->GetObjectArrayElement(spine_hrefs, i));
        spine.push_back(jstring_to_string(env, href));
      }
    }
    auto handle = std::make_unique<BookHandle>();
    handle->book = Book::open_external(
        std::filesystem::u8path(jstring_to_string(env, base_dir)),
        jstring_to_string(env, title), jstring_to_string(env, author),
        jstring_to_string(env, content_directory), std::move(spine));
    return reinterpret_cast<jlong>(handle.release());
  } catch (const std::exception& error) {
    throw_java(env, error);
    return 0;
  }
}

// Per-chapter XHTML override for virtual (web-source) books.
JNIEXPORT void JNICALL
Java_chimahon_nativeepub_NativeEpub_setChapterOverride(JNIEnv* env, jclass, jlong handle,
                                                       jint spine, jstring xhtml) {
  try {
    auto* book = dynamic_cast<native_epub::ExternalBook*>(from_handle(handle)->book.get());
    if (!book) throw std::runtime_error("chapter override on a ZIP-backed book");
    book->set_chapter_override(int(spine), jstring_to_string(env, xhtml));
  } catch (const std::exception& error) {
    throw_java(env, error);
  }
}

JNIEXPORT void JNICALL
Java_chimahon_nativeepub_NativeEpub_setDisplayDensity(JNIEnv*, jclass, jlong handle,
                                                      jfloat density) {
  if (!handle || density <= 0.0f) return;
  from_handle(handle)->display_density = double(density);
}

JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_openDocument(JNIEnv* env, jclass, jlong handle, jint spine,
                                            jint width, jint height, jstring font_path,
                                            jfloat font_scale, jfloat line_height,
                                            jint text_color, jint background_color,
                                            jstring vertical_override, jboolean hide_furigana,
                                            jstring sanitized_sheets, jstring base_css,
                                            jboolean continuous) {
  try {
    auto* book_handle = from_handle(handle);
    const auto& spine_items = book_handle->book->spine();
    if (spine < 0 || spine >= jint(spine_items.size()))
      throw std::runtime_error("spine index out of range");
    auto doc = std::make_unique<Document>();
    doc->book = book_handle->book;
    const auto& spine_item = spine_items[std::size_t(spine)];
    doc->href = spine_item.href;
    doc->width = std::max(1, int(width));
    doc->height = std::max(1, int(height));
    const std::string font = font_path ? jstring_to_string(env, font_path)
                                       : "/system/fonts/NotoSerifCJK-Regular.ttc";
    if (font.empty()) throw std::runtime_error("font path is empty");

    // W3C EPUB 3.3 §3.4.12: Core Media Type bitmap spine items (image/*)
    // render as full-viewport image documents instead of parsing binary bytes.
    std::string synthetic_xhtml;
    std::vector<std::uint8_t> bytes;
    std::string_view xhtml;
    if (spine_item.media_type.rfind("image/", 0) == 0) {
      const auto slash = doc->href.rfind('/');
      const std::string base_name = slash == std::string::npos ? doc->href : doc->href.substr(slash + 1);
      synthetic_xhtml =
          "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body style=\"margin:0;padding:0\">"
          "<img src=\"" + base_name + "\" style=\"width:100%;height:100%\"/></body></html>";
      xhtml = synthetic_xhtml;
    } else {
      bytes = doc->book->read_resource(doc->href);
      xhtml = std::string_view(reinterpret_cast<const char*>(bytes.data()), bytes.size());
    }
    auto parsed = epub::parse_xhtml(xhtml);
    std::vector<std::string> sheets;
    // Reader parity: when Chimahon passes sanitized sheets (its own
    // sanitizeReaderCss output, the same text the WebView receives), skip
    // re-reading linked sheets via collect_epub and only append inline <style>
    // blocks so publisher inline rules are preserved without redundant I/O.
    std::string sanitized;
    if (sanitized_sheets) sanitized = jstring_to_string(env, sanitized_sheets);
    if (!sanitized.empty()) {
      std::size_t start = 0;
      while (start < sanitized.size()) {
        const auto sep = sanitized.find('\0', start);
        const auto end = sep == std::string::npos ? sanitized.size() : sep;
        sheets.push_back(sanitized.substr(start, end - start));
        if (sep == std::string::npos) break;
        start = sep + 1;
      }
      collect_inline(*parsed.root, sheets);
    } else {
      // collect_epub already collects both linked stylesheets and inline <style>.
      collect_epub(*parsed.root, doc->href, *doc->book, sheets);
    }
    if (base_css) {
      const std::string base = jstring_to_string(env, base_css);
      if (!base.empty()) sheets.push_back(base);
    }
    // User-agent default: browsers underline links, and so does the reader
    // Chimahon wraps. Author stylesheets override it like anywhere else.
    sheets.insert(sheets.begin(), "a { text-decoration: underline; }");
    collect_anchors(*parsed.root, doc->anchor_sources);
    if (line_height > 0.1f) {
      std::ostringstream rule;
      rule << "html, body, p, div, li, blockquote, h1, h2, h3, h4, h5, h6, pre, span "
              "{ line-height: "
           << std::clamp(line_height, 1.0f, 3.0f) << " !important; }";
      sheets.push_back(rule.str());
    }
    const std::string forced_mode = vertical_override ? jstring_to_string(env, vertical_override) : std::string{};
    const bool forced_hrtl = forced_mode == "horizontal-rtl";
    std::string mode = forced_hrtl ? std::string("horizontal-tb") : forced_mode;
    if (mode.empty()) mode = doc->book->primary_writing_mode();
    if (mode == "vertical-rl" || mode == "vertical-lr" || mode == "horizontal-tb")
      sheets.insert(sheets.begin(), "html { writing-mode: " + mode + "; }");
    if (forced_hrtl) {
      sheets.push_back("html, body { writing-mode: horizontal-tb !important; direction: rtl !important; }");
    } else if (forced_mode == "vertical-rl" || forced_mode == "vertical-lr" || forced_mode == "horizontal-tb") {
      sheets.push_back("html, body { writing-mode: " + forced_mode + " !important; }");
    }
    if (hide_furigana) sheets.push_back("rt, rp { display: none !important; }");

    // Cache compiled CSS rules on BookHandle across chapters & relayouts.
    std::uint64_t css_hash = 14695981039346656037ull;
    std::size_t css_bytes = 0;
    for (const auto& sh : sheets) {
      css_bytes += sh.size();
      for (unsigned char ch : sh) {
        css_hash ^= ch;
        css_hash *= 1099511628211ull;
      }
      css_hash ^= 0xffu;
      css_hash *= 1099511628211ull;
    }
    const auto css_key = std::make_pair(css_hash, css_bytes);
    auto cit = book_handle->css_cache.find(css_key);
    if (cit == book_handle->css_cache.end()) {
      if (book_handle->css_cache.size() >= 8) book_handle->css_cache.clear();
      cit = book_handle->css_cache.emplace(css_key, epub::compile_css(sheets, /*collect_diagnostics=*/false)).first;
    }
    epub::apply_compiled_css(*parsed.root, cit->second);
    const auto principal = epub::principal_writing_mode(*parsed.root);
    // Respect chapter-level writing-mode (e.g. <html class="hltr"> colophons
    // inside vertical-rl books) unless the caller passed an explicit override.
    doc->vertical = (forced_mode == "vertical-rl" || forced_mode == "vertical-lr") ||
                    (!forced_hrtl && forced_mode != "horizontal-tb" && principal != epub::WritingMode::horizontal_tb);
    doc->vertical_rtl = doc->vertical && forced_mode != "vertical-lr" &&
                        principal != epub::WritingMode::vertical_lr;
    const epub::Node* principal_body = epub::find_principal_body(*parsed.root);
    const bool body_rtl = principal_body && epub::style_of(*principal_body).direction == 1;
    doc->horizontal_rtl = !doc->vertical &&
                          (forced_hrtl || body_rtl || doc->book->page_progression_direction() == "rtl");

    doc->fonts = book_handle->fonts;
    // Respect explicit user custom fonts (anything outside /system/fonts/);
    // only consider book-bundled @font-face and script-aware system font/TTC
    // subface selection when using a system fallback face.
    const bool user_custom_font = font.rfind("/system/fonts/", 0) != 0;
    bool use_embedded = false;
    std::string effective_font = font;
    std::uint32_t effective_face_index = 0;
    if (!user_custom_font) {
      std::string font_sample;
      collect_text_sample(*parsed.root, font_sample, 3000);
      resolve_embedded_font(doc->fonts, *parsed.root, doc->href, *doc->book);
      if (!doc->fonts->bytes.empty()) {
        use_embedded = embedded_covers(*doc->fonts, font_sample, 16.0f * font_scale);
      }
      if (!use_embedded) {
        // Inspect BCP-47 xml:lang/lang on <html>/<body> and text script counts
        // to select the matching AOSP fonts.xml font & NotoCJK TTC subface:
        // 0=JP, 1=KR, 2=SC, 3=TC.
        auto find_doc_lang = [](const epub::Node& root) -> std::string {
          auto find_tag = [&](auto& self, const epub::Node& node, const char* tag) -> const epub::Node* {
            if (node.kind == epub::Node::Kind::element && node.tag == tag) return &node;
            for (const auto& ch : node.children)
              if (const auto* f = self(self, *ch, tag)) return f;
            return nullptr;
          };
          for (const char* tag : {"body", "html"}) {
            if (const auto* el = find_tag(find_tag, root, tag)) {
              std::string v = el->attr("xml:lang");
              if (v.empty()) v = el->attr("lang");
              if (!v.empty()) {
                for (char& ch : v) ch = char(std::tolower(static_cast<unsigned char>(ch)));
                return v;
              }
            }
          }
          return {};
        };
        const std::string doc_lang = find_doc_lang(*parsed.root);
        std::size_t n_arabic = 0, n_hebrew = 0, n_thai = 0, n_devanagari = 0;
        std::size_t n_cyrillic = 0, n_hangul = 0, n_kana = 0, n_han = 0;
        for (std::size_t i = 0; i < font_sample.size();) {
          const unsigned char c0 = static_cast<unsigned char>(font_sample[i]);
          std::uint32_t cp = 0;
          std::size_t len = 1;
          if (c0 < 0x80) cp = c0;
          else if ((c0 & 0xe0) == 0xc0 && i + 1 < font_sample.size()) {
            cp = ((c0 & 0x1f) << 6) | (static_cast<unsigned char>(font_sample[i + 1]) & 0x3f);
            len = 2;
          } else if ((c0 & 0xf0) == 0xe0 && i + 2 < font_sample.size()) {
            cp = ((c0 & 0x0f) << 12) |
                 ((static_cast<unsigned char>(font_sample[i + 1]) & 0x3f) << 6) |
                 (static_cast<unsigned char>(font_sample[i + 2]) & 0x3f);
            len = 3;
          } else if ((c0 & 0xf8) == 0xf0 && i + 3 < font_sample.size()) {
            cp = ((c0 & 0x07) << 18) |
                 ((static_cast<unsigned char>(font_sample[i + 1]) & 0x3f) << 12) |
                 ((static_cast<unsigned char>(font_sample[i + 2]) & 0x3f) << 6) |
                 (static_cast<unsigned char>(font_sample[i + 3]) & 0x3f);
            len = 4;
          }
          i += len;
          if ((cp >= 0x0600 && cp <= 0x06ff) || (cp >= 0x0750 && cp <= 0x077f) || (cp >= 0x08a0 && cp <= 0x08ff)) ++n_arabic;
          else if (cp >= 0x0590 && cp <= 0x05ff) ++n_hebrew;
          else if (cp >= 0x0e00 && cp <= 0x0e7f) ++n_thai;
          else if (cp >= 0x0900 && cp <= 0x097f) ++n_devanagari;
          else if (cp >= 0x0400 && cp <= 0x04ff) ++n_cyrillic;
          else if (cp >= 0xac00 && cp <= 0xd7a3) ++n_hangul;
          else if (cp >= 0x3040 && cp <= 0x30ff) ++n_kana;
          else if (cp >= 0x4e00 && cp <= 0x9fff) ++n_han;
        }
        const bool prefer_sans = font.find("Sans") != std::string::npos || font.find("Roboto") != std::string::npos;
        auto pick_first_file = [](std::initializer_list<const char*> paths) -> std::string {
          for (const char* p : paths) {
            std::error_code ec;
            if (std::filesystem::is_regular_file(p, ec)) return p;
          }
          return {};
        };
        const bool has_cjk = (n_hangul + n_kana + n_han) > 0;
        const bool is_arabic_lang = doc_lang.rfind("ar", 0) == 0 || doc_lang.rfind("fa", 0) == 0 || doc_lang.rfind("ur", 0) == 0;
        const bool is_hebrew_lang = doc_lang.rfind("he", 0) == 0 || doc_lang.rfind("iw", 0) == 0 || doc_lang.rfind("yi", 0) == 0;
        const bool is_thai_lang = doc_lang.rfind("th", 0) == 0;
        const bool is_deva_lang = doc_lang.rfind("hi", 0) == 0 || doc_lang.rfind("mr", 0) == 0 || doc_lang.rfind("ne", 0) == 0 || doc_lang.rfind("sa", 0) == 0;
        if (n_arabic >= 4 || (is_arabic_lang && !has_cjk)) {
          auto p = prefer_sans
              ? pick_first_file({"/system/fonts/NotoSansArabic-Regular.ttf", "/system/fonts/NotoNaskhArabic-Regular.ttf"})
              : pick_first_file({"/system/fonts/NotoNaskhArabic-Regular.ttf", "/system/fonts/NotoSansArabic-Regular.ttf"});
          if (!p.empty()) effective_font = std::move(p);
        } else if (n_hebrew >= 4 || (is_hebrew_lang && !has_cjk)) {
          auto p = prefer_sans
              ? pick_first_file({"/system/fonts/NotoSansHebrew-Regular.ttf", "/system/fonts/NotoSerifHebrew-Regular.ttf"})
              : pick_first_file({"/system/fonts/NotoSerifHebrew-Regular.ttf", "/system/fonts/NotoSansHebrew-Regular.ttf"});
          if (!p.empty()) effective_font = std::move(p);
        } else if (n_thai >= 4 || (is_thai_lang && !has_cjk)) {
          auto p = prefer_sans
              ? pick_first_file({"/system/fonts/NotoSansThai-Regular.ttf", "/system/fonts/NotoSerifThai-Regular.ttf"})
              : pick_first_file({"/system/fonts/NotoSerifThai-Regular.ttf", "/system/fonts/NotoSansThai-Regular.ttf"});
          if (!p.empty()) effective_font = std::move(p);
        } else if (n_devanagari >= 4 || (is_deva_lang && !has_cjk)) {
          auto p = prefer_sans
              ? pick_first_file({"/system/fonts/NotoSansDevanagari-Regular.ttf", "/system/fonts/NotoSerifDevanagari-Regular.ttf"})
              : pick_first_file({"/system/fonts/NotoSerifDevanagari-Regular.ttf", "/system/fonts/NotoSansDevanagari-Regular.ttf"});
          if (!p.empty()) effective_font = std::move(p);
        } else if (n_cyrillic >= 8 && !has_cjk) {
          auto p = prefer_sans
              ? pick_first_file({"/system/fonts/Roboto-Regular.ttf", "/system/fonts/NotoSans-Regular.ttf"})
              : pick_first_file({"/system/fonts/NotoSerif-Regular.ttf", "/system/fonts/Roboto-Regular.ttf"});
          if (!p.empty()) effective_font = std::move(p);
        } else if (effective_font.find("CJK") != std::string::npos &&
                   effective_font.size() >= 4 &&
                   effective_font.compare(effective_font.size() - 4, 4, ".ttc") == 0) {
          // AOSP fonts.xml NotoCJK TTC face index mapping: 0=JP, 1=KR, 2=SC, 3=TC.
          if (doc_lang.rfind("ko", 0) == 0 || (n_hangul > 0 && n_kana == 0)) {
            effective_face_index = 1;
          } else if (doc_lang.find("hant") != std::string::npos ||
                     doc_lang.find("-tw") != std::string::npos ||
                     doc_lang.find("_tw") != std::string::npos ||
                     doc_lang.find("-hk") != std::string::npos ||
                     doc_lang.find("_hk") != std::string::npos ||
                     doc_lang.find("-mo") != std::string::npos) {
            effective_face_index = 3;
          } else if (doc_lang.rfind("zh", 0) == 0 || (n_han > 8 && n_kana == 0 && n_hangul == 0)) {
            effective_face_index = 2;
          }
        }
      }
    }
    Document* raw = doc.get();
    doc->family_lookup = [fonts = doc->fonts, font = effective_font, face_index = effective_face_index, use_embedded](
                             const std::string& family_list, double px, bool bold,
                             bool italic) -> epub::text::FontFace& {
      const int qpx = int(std::lround(px * 64.0));
      const int style_bits = int(bold) | (int(italic) << 1);
      if (use_embedded) {
        std::string matched;
        std::size_t pos = 0;
        while (pos < family_list.size()) {
          auto comma = family_list.find(',', pos);
          if (comma == std::string::npos) comma = family_list.size();
          const std::string fam = family_list.substr(pos, comma - pos);
          if (fonts->family_bytes.count(fam)) {
            matched = fam;
            break;
          }
          pos = comma + 1;
        }
        if (!matched.empty()) {
          try {
            const auto fkey = std::make_tuple(matched, qpx, style_bits);
            auto& ff = fonts->family_faces;
            auto it = ff.find(fkey);
            if (it == ff.end()) {
              if (ff.size() > 64) ff.clear();
              const auto& bytes = fonts->family_bytes.at(matched);
              it = ff.emplace(fkey, std::make_unique<epub::text::FontFace>(
                                        bytes.data(), bytes.size(), float(px), 0, bold, italic))
                       .first;
            }
            return *it->second;
          } catch (const std::exception&) {
          }
        }
        try {
          const auto ekey = std::make_pair(qpx, style_bits);
          auto& embedded = fonts->embedded_faces;
          auto it = embedded.find(ekey);
          if (it == embedded.end()) {
            if (embedded.size() > 48) embedded.clear();
            it = embedded.emplace(
                             ekey, std::make_unique<epub::text::FontFace>(
                                       fonts->bytes.data(), fonts->bytes.size(), float(px), 0,
                                       bold, italic))
                     .first;
          }
          return *it->second;
        } catch (const std::exception&) {
          // Fall through to the system font if the book font cannot load.
        }
      }
      const auto fkey = std::make_tuple(font, face_index, qpx, style_bits);
      auto& faces = fonts->faces;
      auto it = faces.find(fkey);
      if (it == faces.end()) {
        if (faces.size() > 48) faces.clear();
        std::unique_ptr<epub::text::FontFace> created;
        try {
          created = std::make_unique<epub::text::FontFace>(font, float(px), face_index, bold, italic);
        } catch (const std::exception&) {
          if (face_index != 0) {
            created = std::make_unique<epub::text::FontFace>(font, float(px), 0, bold, italic);
          } else {
            throw;
          }
        }
        it = faces.emplace(fkey, std::move(created)).first;
      }
      return *it->second;
    };
    doc->lookup = [fl = doc->family_lookup](
                      double px, bool bold, bool italic) -> epub::text::FontFace& {
      return fl(std::string{}, px, bold, italic);
    };
    doc->fallback_lookup = [fonts = doc->fonts, effective_font](
                               std::string_view cluster_utf8, double px, bool bold,
                               bool italic) -> std::pair<epub::text::FontFace*, std::uint16_t> {
      // Decode first non-selector codepoint and presentation flags (U+FE0F/U+FE0E).
      std::uint32_t target_cp = 0;
      bool want_emoji = false, want_mono = false;
      const auto* bytes = reinterpret_cast<const unsigned char*>(cluster_utf8.data());
      for (std::size_t i = 0; i < cluster_utf8.size();) {
        std::uint32_t cp = 0;
        std::size_t n = 1;
        const unsigned char c0 = bytes[i];
        if (c0 < 0x80) cp = c0;
        else if ((c0 & 0xe0) == 0xc0 && i + 1 < cluster_utf8.size()) {
          cp = ((c0 & 0x1f) << 6) | (bytes[i + 1] & 0x3f); n = 2;
        } else if ((c0 & 0xf0) == 0xe0 && i + 2 < cluster_utf8.size()) {
          cp = ((c0 & 0x0f) << 12) | ((bytes[i + 1] & 0x3f) << 6) | (bytes[i + 2] & 0x3f); n = 3;
        } else if ((c0 & 0xf8) == 0xf0 && i + 3 < cluster_utf8.size()) {
          cp = ((c0 & 0x07) << 18) | ((bytes[i + 1] & 0x3f) << 12) | ((bytes[i + 2] & 0x3f) << 6) | (bytes[i + 3] & 0x3f); n = 4;
        }
        i += n;
        if (cp == 0xfe0fu) { want_emoji = true; continue; }
        if (cp == 0xfe0eu) { want_mono = true; continue; }
        if (target_cp == 0 && cp != 0) target_cp = cp;
      }
      if (target_cp == 0) return {nullptr, 0};
      // Heuristic: prefer monochrome vector symbol glyphs for dingbats/arrows/
      // box-drawing unless U+FE0F requests color; prefer color for emoji planes.
      if (!want_emoji && !want_mono && target_cp >= 0x1f000u) want_emoji = true;
      const std::uint32_t cache_key = target_cp | (want_emoji ? 0x80000000u : 0u) | (want_mono ? 0x40000000u : 0u);
      auto cached = fonts->fallback_slot_cache.find(cache_key);
      if (cached != fonts->fallback_slot_cache.end()) {
        if (cached->second == 0) return {nullptr, 0};
        return {fonts->fallbackFace(cached->second, px, bold, italic), cached->second};
      }
      if (!fonts->fallback_catalog_loaded) {
        fonts->fallback_catalog_loaded = true;
        try {
          const char* gen = (effective_font.find("Sans") != std::string::npos || effective_font.find("Roboto") != std::string::npos) ? "sans-serif" : "serif";
          fonts->fallback_catalog = dictionary_system_fonts(nullptr, gen);
        } catch (const std::exception&) {
          fonts->fallback_catalog.clear();
        }
      }
      std::uint16_t found_slot = 0;
      const std::size_t max_scan = std::min<std::size_t>(fonts->fallback_catalog.size(), 256);
      for (int pass = 0; pass < 2 && found_slot == 0; ++pass) {
        for (std::size_t idx = 0; idx < max_scan; ++idx) {
          const std::uint16_t slot = static_cast<std::uint16_t>(idx + 1);
          auto pit = fonts->fallback_probe_faces.find(slot);
          epub::text::FontFace* probe = nullptr;
          if (pit == fonts->fallback_probe_faces.end()) {
            try {
              const auto& entry = fonts->fallback_catalog[idx];
              auto pf = std::make_unique<epub::text::FontFace>(entry.path, 16.0f, entry.collection_index, false, false);
              probe = fonts->fallback_probe_faces.emplace(slot, std::move(pf)).first->second.get();
            } catch (const std::exception&) {
              fonts->fallback_probe_faces.emplace(slot, nullptr);
              continue;
            }
          } else {
            probe = pit->second.get();
          }
          if (!probe) continue;
          const bool is_color = probe->is_color_font();
          if (pass == 0 && ((want_emoji && !is_color) || (want_mono && is_color))) continue;
          if (probe->has_glyph(target_cp)) {
            found_slot = slot;
            break;
          }
        }
      }
      fonts->fallback_slot_cache.emplace(cache_key, found_slot);
      if (found_slot == 0) return {nullptr, 0};
      return {fonts->fallbackFace(found_slot, px, bold, italic), found_slot};
    };
    doc->resolve = [raw](const std::string& href) {
      return Book::resolve_href(raw->href, href);
    };
    doc->image_size = [raw, book_handle](const std::string& resource, int& iw, int& ih) {
      auto dit = book_handle->image_dims.find(resource);
      if (dit != book_handle->image_dims.end()) {
        iw = dit->second.first;
        ih = dit->second.second;
        return iw > 0 && ih > 0;
      }
      auto it = raw->images.find(resource);
      if (it == raw->images.end()) {
        try {
          const auto bytes = raw->book->read_resource(resource);
          if (epub::probe_image_size(bytes, iw, ih)) {
            book_handle->image_dims.emplace(resource, std::make_pair(iw, ih));
            return true;
          }
          auto decoded = epub::decode_image(bytes);
          iw = decoded.width;
          ih = decoded.height;
          if (iw > 0 && ih > 0) {
            book_handle->image_dims.emplace(resource, std::make_pair(iw, ih));
            raw->image_bytes += decoded.rgba.size();
            raw->image_lru.push_back(resource);
            raw->images.emplace(resource, std::move(decoded));
          }
          return iw > 0 && ih > 0;
        } catch (...) {
          return false;
        }
      }
      iw = it->second.width;
      ih = it->second.height;
      return iw > 0 && ih > 0;
    };

    const int extent = std::clamp(std::max(400, int(xhtml.size() / 400) + 400), 400, 2000);
    const unsigned layout_w = doc->vertical ? unsigned(doc->width) * unsigned(extent)
                                            : unsigned(doc->width);
    const unsigned layout_h = doc->vertical ? unsigned(doc->height)
                                            : unsigned(doc->height) * unsigned(extent);
    const auto to_rgba = [](jint argb) -> std::uint32_t {
      return (std::uint32_t(argb & 0x00ffffff) << 8) | (std::uint32_t(argb) >> 24 & 0xffu);
    };
    doc->background = to_rgba(background_color);
    doc->layout = epub::layout_shaped_document(*parsed.root, layout_w, layout_h, doc->lookup,
                                              doc->resolve, doc->image_size,
                                              doc->width, doc->height,
                                              font_scale, to_rgba(text_color), false,
                                              doc->family_lookup,
                                              book_handle->display_density,
                                              doc->fallback_lookup);
    doc->continuous = (continuous == JNI_TRUE);
    if (doc->continuous) {
      double origin_min = std::numeric_limits<double>::max();
      double origin_max = std::numeric_limits<double>::lowest();
      auto include_span = [&](double s, double e) {
        if (!std::isfinite(s) || !std::isfinite(e) || e <= s) return;
        if (s < origin_min) origin_min = s;
        if (e > origin_max) origin_max = e;
      };
      for (const auto& f : doc->layout.fragments) {
        const double s = doc->vertical ? f.bounds.x : f.bounds.y;
        const double e = s + (doc->vertical ? f.bounds.width : f.bounds.height);
        include_span(s, e);
      }
      for (const auto& im : doc->layout.images) {
        const double s = doc->vertical ? im.bounds.x : im.bounds.y;
        const double e = s + (doc->vertical ? im.bounds.width : im.bounds.height);
        include_span(s, e);
      }
      for (const auto& bx : doc->layout.boxes) {
        const double s = doc->vertical ? bx.rect.x : bx.rect.y;
        const double e = s + (doc->vertical ? bx.rect.width : bx.rect.height);
        include_span(s, e);
      }
      if (origin_min < origin_max) {
        doc->continuous_extent = std::max(0.0, origin_max - origin_min);
        const double delta0 = (doc->vertical && doc->vertical_rtl)
            ? (double(doc->width) - origin_max)
            : -origin_min;
        doc->continuous_fragments.reserve(doc->layout.fragments.size());
        for (const auto& f : doc->layout.fragments) {
          epub::Fragment copy = f;
          epub::Rect tight = epub::tight_fragment_rect(f, doc->vertical);
          if (doc->vertical) {
            copy.bounds.x += delta0;
            tight.x += delta0;
          } else {
            copy.bounds.y += delta0;
            tight.y += delta0;
          }
          copy.cached_tight_bounds = tight;
          copy.glyphs.clear();
          copy.glyphs.shrink_to_fit();
          doc->continuous_fragments.push_back(std::move(copy));
        }
        doc->continuous_images.reserve(doc->layout.images.size());
        for (const auto& im : doc->layout.images) {
          epub::ImagePlacement copy = im;
          if (doc->vertical) copy.bounds.x += delta0;
          else copy.bounds.y += delta0;
          doc->continuous_images.push_back(std::move(copy));
        }
      }
    }
    doc->page_layouts = doc->continuous
        ? epub::tile_continuous(std::move(doc->layout), doc->vertical, doc->vertical_rtl,
                                doc->width, doc->height)
        : epub::fragment_pages(std::move(doc->layout), doc->vertical, doc->vertical_rtl,
                               doc->width, doc->height);
    doc->pages = int(doc->page_layouts.size());
    doc->page_first_anchor.assign(std::size_t(doc->pages), -1);
    doc->page_min_source.assign(std::size_t(doc->pages), std::numeric_limits<int>::max());
    doc->page_max_source.assign(std::size_t(doc->pages), -1);
    doc->anchor_pages.clear();
    for (int p = 0; p < doc->pages; ++p) {
      const std::size_t pi = std::size_t(p);
      for (const auto& a : doc->page_layouts[pi].anchors) {
        if (!a.id.empty()) doc->anchor_pages.emplace(a.id, p);
      }
      int first = -1;
      int lo = std::numeric_limits<int>::max();
      int hi = -1;
      for (const auto& f : doc->page_layouts[pi].fragments) {
        if (f.ruby || f.source_end <= f.source_begin) continue;
        const int sb = int(f.source_begin);
        const int se = int(f.source_end);
        if (first < 0) first = sb;
        if (sb < lo) lo = sb;
        if (se > hi) hi = se;
      }
      doc->page_first_anchor[pi] = first;
      doc->page_min_source[pi] = lo;
      doc->page_max_source[pi] = hi;
    }
    return reinterpret_cast<jlong>(doc.release());
  } catch (const std::exception& error) {
    throw_java(env, error);
    return 0;
  }
}

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_pageCount(JNIEnv*, jclass, jlong handle) {
  return jint(from_doc(handle)->pages);
}

// The first source byte that belongs to a page. Text offsets survive a
// relayout with a different font size or margin, unlike a page-number fraction.
JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_pageAnchor(JNIEnv*, jclass, jlong handle, jint page) {
  auto* doc = from_doc(handle);
  if (page < 0 || page >= doc->pages) return -1;
  return jint(doc->page_first_anchor[std::size_t(page)]);
}

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_pageForSource(JNIEnv*, jclass, jlong handle, jint source) {
  return page_for_source(from_doc(handle), source);
}

// Navigation entries as a flat, leveled list. Empty when the EPUB has no TOC.

// Resolves a document reference to {"path":..,"fragment":..}. Empty when the
// target is external or malformed, so the reader can ignore it.

// Page holding an element id (or legacy <a name>) in the open document.
JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_pageForId(JNIEnv* env, jclass, jlong handle, jstring id) {
  try {
    auto* doc = from_doc(handle);
    const auto key = jstring_to_string(env, id);
    auto it = doc->anchor_sources.find(key);
    if (it != doc->anchor_sources.end() && it->second.second >= 0) {
      return page_for_source(doc, it->second.second);
    }
    auto pit = doc->anchor_pages.find(key);
    if (pit != doc->anchor_pages.end()) return pit->second;
    if (it == doc->anchor_sources.end()) return -1;
    // Empty/unplaced anchor (e.g. <a id="p5"/> before a page break): land on
    // the earliest fragment at or after the tag instead of the previous page.
    const int source = it->second.first;
    int first_page = -1;
    int first_source = std::numeric_limits<int>::max();
    for (int page = 0; page < doc->pages; ++page) {
      const std::size_t idx = std::size_t(page);
      if (doc->page_max_source[idx] < source) continue;
      for (const auto& fragment : doc->page_layouts[idx].fragments) {
        if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
        const int sb = int(fragment.source_begin);
        const int se = int(fragment.source_end);
        if (sb <= source && source < se) return page;
        if (sb >= source && sb < first_source) {
          first_source = sb;
          first_page = page;
        }
      }
    }
    return first_page >= 0 ? first_page : page_for_source(doc, source);
  } catch (const std::exception&) {
    return -1;
  }
}

// Link target under a content-space point, or an empty string. Only strict
// hits count; the caller keeps tap-zone handling for everything else.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_linkAt(JNIEnv* env, jclass, jlong handle, jint page, jfloat x,
                                      jfloat y) {
  try {
    auto* doc = from_doc(handle);
    const auto* frags = fragments_for_page(doc, page);
    if (!frags) return env->NewStringUTF("");
    auto hit = epub::hit_test(*frags, {x, y}, epub::ViewTransform{}, false);
    if (!hit || hit->href.empty()) return env->NewStringUTF("");
    return env->NewStringUTF(jni_safe_utf8(hit->href.c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("");
  }
}

// Full-book search. Hits carry a source offset so the reader can jump to the
// page the same way it restores a saved position.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_search(JNIEnv* env, jclass, jlong handle, jstring query,
                                      jint limit) {
  try {
    const auto text = jstring_to_string(env, query);
    const auto capped = std::size_t(std::max(1, std::min(2000, int(limit))));
    const auto hits = from_handle(handle)->book->search(text, capped);
    std::ostringstream out;
    out << '[';
    bool first = true;
    for (const auto& hit : hits) {
      if (!first) out << ',';
      first = false;
      out << "{\"spine\":" << hit.spine << ",\"offset\":" << hit.offset
          << ",\"snippet\":" << json_string(hit.snippet) << '}';
    }
    out << ']';
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("[]");
  }
}

// Readable text around a source offset, for the reader's long-press action.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_textAround(JNIEnv* env, jclass, jlong handle, jint spine,
                                          jint offset, jint limit) {
  try {
    const auto text = from_handle(handle)->book->text_around(
        spine, std::size_t(std::max(0, int(offset))),
        std::size_t(std::max(1, std::min(2000, int(limit)))));
    return env->NewStringUTF(jni_safe_utf8(text.c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("");
  }
}

// Packed Unicode scalar, source start, source end and block for each rendered base character.
// Use the layout used by selection and search; ruby annotations have no separate spoken line.
JNIEXPORT jintArray JNICALL
Java_chimahon_nativeepub_NativeEpub_listeningText(JNIEnv* env, jclass, jlong handle) {
  try {
    const auto* doc = from_doc(handle);
    const auto bytes = doc->book->read_resource(doc->href);
    std::string text;
    std::vector<std::size_t> sources;
    native_epub::stream_search_text({reinterpret_cast<const char*>(bytes.data()), bytes.size()}, text, &sources);

    // The layout omits spaces and may reorder glyphs for presentation. Join search text to
    // rendered fragments by source offset to keep inline word boundaries, ruby bases and entities.
    std::vector<const epub::Fragment*> fragments;
    for (const auto& slice : doc->page_layouts) {
      for (const auto& f : slice.fragments)
        if (!f.ruby && f.source_end > f.source_begin) fragments.push_back(&f);
    }
    std::sort(fragments.begin(), fragments.end(), [](const auto* a, const auto* b) {
      return a->source_begin < b->source_begin;
    });
    std::vector<jint> chars;
    std::size_t fragment = 0;
    for (std::size_t p = 0, len = 0; p < text.size(); p += len) {
      const auto cp = epub::decode_utf8_at(text, p, len);
      const auto start = sources[p];
      while (fragment < fragments.size() && fragments[fragment]->source_end <= start) ++fragment;
      if (fragment == fragments.size()) break;
      const auto& f = *fragments[fragment];
      if (cp != ' ' && start < f.source_begin) continue;
      // A match ending inside a ligature paints its rendered cluster.
      chars.insert(chars.end(), {jint(cp), jint(start), jint(f.source_end), jint(f.block)});
    }
    auto out = env->NewIntArray(jsize(chars.size()));
    if (out && !chars.empty()) env->SetIntArrayRegion(out, 0, jsize(chars.size()), chars.data());
    return out;
  } catch (const std::exception&) {
    return env->NewIntArray(0);
  }
}

JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_visibleTextBounds(JNIEnv*, jclass, jlong handle, jint page,
                                                     jint x, jint y, jint width, jint height) {
  auto* doc = from_doc(handle);
  const auto* fragments = fragments_for_page(doc, page);
  if (!fragments) return -1;
  int begin = INT32_MAX, end = -1;
  for (const auto& f : *fragments) {
    const auto& r = f.bounds;
    if (f.ruby || f.source_begin >= f.source_end || r.x >= x + width || r.y >= y + height ||
        r.x + r.width <= x || r.y + r.height <= y) continue;
    begin = std::min(begin, int(f.source_begin));
    end = std::max(end, int(f.source_end));
  }
  return end < 0 ? -1 : (jlong(begin) << 32) | std::uint32_t(end);
}

// Caret (source offset) at a content-space point, for drag selection.
JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_caretAt(JNIEnv*, jclass, jlong handle, jint page, jfloat x,
                                       jfloat y) {
  try {
    auto* doc = from_doc(handle);
    const auto* frags = fragments_for_page(doc, page);
    if (!frags) return -1;
    auto caret = epub::caret_test(*frags, {x, y}, doc->vertical);
    if (!caret) return -1;
    return jint(caret->source);
  } catch (const std::exception&) {
    return -1;
  }
}

// Next/previous character start on a page for keyboard cursor movement.
// Fragments are in reading order, so this follows the writing mode without
// the caller knowing it. Returns -1 at the page ends.

// Highlight/selection boxes for a source range on one page (or strip when page == -1): x, y, w, h floats.
JNIEXPORT jfloatArray JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionRects(JNIEnv* env, jclass, jlong handle, jint page,
                                              jint begin, jint end) {
  try {
    auto* doc = from_doc(handle);
    if (end <= begin) return env->NewFloatArray(0);
    const auto* frags = fragments_for_page(doc, page);
    if (!frags) return env->NewFloatArray(0);
    if (page >= 0) {
      const std::size_t pi = std::size_t(page);
      if (doc->page_max_source[pi] < 0 || int(end) <= doc->page_min_source[pi] ||
          int(begin) >= doc->page_max_source[pi]) {
        return env->NewFloatArray(0);
      }
    }
    const auto rects = epub::selection_rects(*frags, std::size_t(std::max(0, int(begin))),
                                             std::size_t(std::max(0, int(end))), doc->vertical);
    auto result = env->NewFloatArray(jsize(rects.size() * 4));
    if (!result) return nullptr;
    std::vector<jfloat> values;
    values.reserve(rects.size() * 4);
    for (const auto& rect : rects) {
      values.push_back(jfloat(rect.x));
      values.push_back(jfloat(rect.y));
      values.push_back(jfloat(rect.width));
      values.push_back(jfloat(rect.height));
    }
    if (!values.empty()) env->SetFloatArrayRegion(result, 0, jsize(values.size()), values.data());
    return result;
  } catch (const std::exception&) {
    return env->NewFloatArray(0);
  }
}

// Character range at a content-space point packed as (begin << 32) | end.


// Word or punctuation-delimited phrase around an offset, packed as begin/end.

// Word around a point, using the laid-out fragments themselves so the range
// always matches what is drawn. Returns (begin << 32) | end or -1.
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_wordAt(JNIEnv*, jclass, jlong handle, jint page, jfloat x,
                                       jfloat y, jint mode) {
  try {
    auto* doc = from_doc(handle);
    const auto* frags_ptr = fragments_for_page(doc, page);
    if (!frags_ptr) return -1;
    const auto& fragments = *frags_ptr;
    // Mode 1 (single-tap lookup): strict glyph hit so margin/whitespace taps
    // keep opening HUD / turning pages. Mode 0 (long-press selection): try
    // strict hit first, then allow a small finger-radius snap to the nearest
    // base fragment so long-pressing near text works like TextView/WebView.
    auto hit = epub::hit_test(fragments, {x, y}, {}, false);
    if (!hit && mode == 0) {
      std::size_t best = fragments.size();
      double best_d2 = 0.0;
      for (std::size_t i = 0; i < fragments.size(); ++i) {
        const auto& f = fragments[i];
        if (f.ruby || f.source_end <= f.source_begin) continue;
        const double max_r = std::max(24.0, f.font_size * 1.25);
        const double d2 = f.bounds.distance_squared({x, y});
        if (d2 <= max_r * max_r && (best == fragments.size() || d2 < best_d2)) {
          best = i;
          best_d2 = d2;
        }
      }
      if (best < fragments.size()) {
        const auto& f = fragments[best];
        hit = epub::Hit{best, f.source_begin, f.source_end, f.href};
      }
    }
    if (!hit) return -1;
    const auto usable = [&fragments](std::size_t index) {
      if (index >= fragments.size()) return false;
      const auto& fragment = fragments[index];
      if (fragment.ruby || fragment.source_end <= fragment.source_begin) return false;
      // Space/punct fragments break words.
      if (fragment.text.empty()) return false;
      const unsigned char c = static_cast<unsigned char>(fragment.text.front());
      if (c < 0x80) {
        if (std::isspace(c)) return false;
        if (std::strchr(".,!?;:\"'()[]", char(c))) return false;
        return true;
      }
      static const char* marks[] = {"\xE3\x80\x82", "\xE3\x80\x81", "\xEF\xBC\x81", "\xEF\xBC\x9F", "\xE3\x80\x8C", "\xE3\x80\x8D", "\xE3\x80\x8E", "\xE3\x80\x8F",
                                    "\xE2\x80\xA6", "\xE2\x80\x95", "\xEF\xBC\x88", "\xEF\xBC\x89", "\xE3\x80\x80", "\xEF\xBC\x9A", "\xEF\xBC\x9B"};
      for (const char* mark : marks) {
        if (fragment.text.compare(0, std::strlen(mark), mark) == 0) return false;
      }
      return true;
    };
    const std::size_t first = hit->fragment_index;
    const auto frag_class = [&fragments](std::size_t index) {
      const auto& fragment = fragments[index];
      if (fragment.text.empty()) return epub::CharClass::Other;
      std::size_t len = 1;
      return epub::classify_char(epub::decode_utf8_at(fragment.text, 0, len));
    };
    if (mode == 1 || mode == 2) {
      // PHRASE: forward to the next sentence delimiter, ignoring ruby.
      // Mode 2 snaps the starting fragment back to the beginning of its word
      // (space-delimited / word scan resolution).
      if (!usable(first)) return -1;
      const int block = fragments[first].block;
      std::size_t start_idx = first;
      if (mode == 2) {
        const epub::CharClass cls = frag_class(first);
        if (cls != epub::CharClass::Other) {
          std::size_t rightBegin = fragments[first].source_begin;
          bool crossedRuby = false;
          for (std::size_t i = first; i > 0;) {
            --i;
            if (fragments[i].block != block) break;
            if (fragments[i].ruby) { crossedRuby = true; continue; }
            if (!usable(i) || frag_class(i) != cls) break;
            if (!crossedRuby && fragments[i].source_end != rightBegin) break;
            start_idx = i;
            rightBegin = fragments[i].source_begin;
            crossedRuby = false;
          }
        }
      }
      const std::size_t begin = fragments[start_idx].source_begin;
      std::size_t end = fragments[start_idx].source_end;
      for (std::size_t i = start_idx + 1; i < fragments.size(); ++i) {
        const auto& fragment = fragments[i];
        if (fragment.block != block) break;
        if (fragment.ruby || fragment.source_end <= fragment.source_begin ||
            fragment.text.empty()) continue;
        bool stop = false;
        std::size_t p = 0;
        while (p < fragment.text.size()) {
          std::size_t len = 1;
          const char32_t cp = epub::decode_utf8_at(fragment.text, p, len);
          if (epub::is_sentence_delimiter(cp)) {
            end = fragment.source_begin + p;
            stop = true;
            break;
          }
          p += len;
        }
        if (stop) break;
        end = fragment.source_end;
      }
      if (end <= begin) return -1;
      return (jlong(begin) << 32) | jlong(end);
    }
    // WORD: same script class both ways, ignoring ruby. If the user long-pressed
    // directly on punctuation/quotes/symbols, select that single fragment so
    // handles still appear and can be dragged (matching normal Android selection).
    if (!usable(first)) {
      if (fragments[first].source_end > fragments[first].source_begin) {
        return (jlong(fragments[first].source_begin) << 32) | jlong(fragments[first].source_end);
      }
      return -1;
    }
    const epub::CharClass cls = frag_class(first);
    if (cls == epub::CharClass::Other) {
      return (jlong(fragments[first].source_begin) << 32) | jlong(fragments[first].source_end);
    }
    std::size_t lo = first, hi = first;
    {
      std::size_t rightBegin = fragments[first].source_begin;
      bool crossedRuby = false;
      for (std::size_t i = first; i > 0;) {
        --i;
        if (fragments[i].ruby) { crossedRuby = true; continue; }
        if (!usable(i) || frag_class(i) != cls) break;
        if (!crossedRuby && fragments[i].source_end != rightBegin) break;
        lo = i;
        rightBegin = fragments[i].source_begin;
        crossedRuby = false;
      }
    }
    {
      std::size_t leftEnd = fragments[first].source_end;
      bool crossedRuby = false;
      for (std::size_t i = first + 1; i < fragments.size(); ++i) {
        if (fragments[i].ruby) { crossedRuby = true; continue; }
        if (!usable(i) || frag_class(i) != cls) break;
        if (!crossedRuby && fragments[i].source_begin != leftEnd) break;
        hi = i;
        leftEnd = fragments[i].source_end;
        crossedRuby = false;
      }
    }
    return (jlong(fragments[lo].source_begin) << 32) | jlong(fragments[hi].source_end);
  } catch (const std::exception&) {
    return -1;
  }
}

// Text of the fragments covering a source range on one page.

// Map a matched subrange (UTF-16 offset, code-point count) to source bytes.
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionTrim(JNIEnv*, jclass, jlong handle, jint page,
                                                  jint begin, jint end, jint startOffset,
                                                  jint charCount) {
  try {
    auto* doc = from_doc(handle);
    const auto* frags_ptr = fragments_for_page(doc, page);
    if (!frags_ptr || end <= begin || charCount <= 0 || startOffset < 0)
      return -1;
    struct Entry { std::size_t src_begin; std::size_t src_end; int utf16_units; };
    std::vector<Entry> entries;
    const auto& fragments = *frags_ptr;
    std::size_t last_end = 0;
    bool first_fragment = true;
    bool crossedRuby = false;
    for (std::size_t idx = 0; idx < fragments.size(); ++idx) {
      const auto& fragment = fragments[idx];
      if (fragment.ruby) { crossedRuby = true; continue; }
      if (fragment.source_end <= fragment.source_begin) continue;
      if (fragment.source_end <= std::size_t(begin) || fragment.source_begin >= std::size_t(end))
        continue;
      const bool nextIsRuby = idx + 1 < fragments.size() && fragments[idx + 1].ruby;
      if (!first_fragment && fragment.source_begin > last_end && !crossedRuby && !nextIsRuby) {
        entries.push_back({std::max<std::size_t>(fragment.source_begin, std::size_t(begin)),
                           std::max<std::size_t>(fragment.source_begin, std::size_t(begin)), 1});
      }
      std::size_t p = 0;
      while (p < fragment.text.size()) {
        std::size_t len = 1;
        const char32_t cp = epub::decode_utf8_at(fragment.text, p, len);
        const std::size_t src_b = fragment.source_begin + p;
        const std::size_t src_e = std::min(fragment.source_end, fragment.source_begin + p + len);
        if (src_e > std::size_t(begin) && src_b < std::size_t(end)) {
          entries.push_back({std::max(src_b, std::size_t(begin)),
                             std::min(src_e, std::size_t(end)), cp > 0xFFFF ? 2 : 1});
        }
        p += len;
      }
      last_end = fragment.source_end;
      first_fragment = false;
      crossedRuby = false;
    }
    if (entries.empty()) return -1;
    std::size_t units = 0;
    std::size_t start_index = entries.size();
    for (std::size_t i = 0; i < entries.size(); ++i) {
      if (units == std::size_t(startOffset)) { start_index = i; break; }
      units += std::size_t(entries[i].utf16_units);
    }
    if (units == std::size_t(startOffset) && start_index == entries.size())
      start_index = entries.size() - 1;
    if (start_index >= entries.size()) return -1;
    const std::size_t end_index =
        std::min(entries.size() - 1, start_index + std::size_t(charCount) - 1);
    const std::size_t new_begin = entries[start_index].src_begin;
    const std::size_t new_end = entries[end_index].src_end;
    if (new_end <= new_begin) return -1;
    return (jlong(new_begin) << 32) | jlong(new_end);
  } catch (const std::exception&) {
    return -1;
  }
}

// Rects and text for a source range, read from the same fragment pass so the
// boxes and the string can never disagree about which page they came from.

// First/last selected fragment bounds as x0,y0,w0,h0,x1,y1,w1,h1 floats
// (pre-merge fragments, reading order). Handle anchors must come from
// these, not from merged selection bands: in vertical text a merged band
// spans the whole column height, so first.left/bottom and last.right/
// bottom sit far from the actual selected characters.
JNIEXPORT jfloatArray JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionEndpoints(JNIEnv* env, jclass, jlong handle, jint page,
                                                       jint begin, jint end) {
  try {
    auto* doc = from_doc(handle);
    const auto* frags_ptr = fragments_for_page(doc, page);
    if (!frags_ptr || end <= begin)
      return env->NewFloatArray(0);
    const auto& fragments = *frags_ptr;
    const epub::Fragment* first = nullptr;
    const epub::Fragment* last = nullptr;
    for (const auto& f : fragments) {
      if (f.ruby || f.source_end <= f.source_begin) continue;
      if (f.source_end <= std::size_t(begin) || f.source_begin >= std::size_t(end)) continue;
      if (!first) first = &f;
      last = &f;
    }
    if (!first || !last) return env->NewFloatArray(0);
    const epub::Rect first_rect = epub::tight_fragment_rect(*first, doc->vertical);
    const epub::Rect last_rect = epub::tight_fragment_rect(*last, doc->vertical);
    auto result = env->NewFloatArray(8);
    if (!result) return nullptr;
    const jfloat values[8] = {
        jfloat(first_rect.x), jfloat(first_rect.y),
        jfloat(first_rect.width), jfloat(first_rect.height),
        jfloat(last_rect.x), jfloat(last_rect.y),
        jfloat(last_rect.width), jfloat(last_rect.height),
    };
    env->SetFloatArrayRegion(result, 0, 8, values);
    return result;
  } catch (const std::exception&) {
    return env->NewFloatArray(0);
  }
}

// One-pass lookup payload for a source range: JSON {word, sentence, rects}.
// The word is the selected text from the laid-out fragments on this page
// (no chapter re-parse); the sentence is the fragment text expanded to
// sentence bounds within the page's fragments. This replaces the old
// textRange + 2x textAround calls, each of which re-read and re-parsed the
// entire chapter XHTML on the caller's thread.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionLookup(JNIEnv* env, jclass, jlong handle, jint page,
                                                    jint begin, jint end) {
  try {
    auto* doc = from_doc(handle);
    const auto* frags_ptr = fragments_for_page(doc, page);
    if (!frags_ptr || end <= begin)
      return env->NewStringUTF(jni_safe_utf8(std::string("{\"word\":\"\",\"sentence\":\"\",\"rects\":[]}").c_str()).c_str());
    const auto& fragments = *frags_ptr;

    // For continuous full-chapter scans (page < 0), restrict the sentence
    // join window to +-160 fragments around the selection so long chapters
    // stay O(selection + 320) instead of joining tens of thousands of glyphs.
    std::size_t scan_lo = 0;
    std::size_t scan_hi = fragments.size();
    if (page < 0 && !fragments.empty()) {
      std::size_t first_sel = fragments.size();
      std::size_t last_sel = 0;
      for (std::size_t idx = 0; idx < fragments.size(); ++idx) {
        const auto& f = fragments[idx];
        if (f.ruby || f.source_end <= f.source_begin) continue;
        if (f.source_end <= std::size_t(begin) || f.source_begin >= std::size_t(end)) continue;
        if (first_sel == fragments.size()) first_sel = idx;
        last_sel = idx;
      }
      if (first_sel == fragments.size()) {
        return env->NewStringUTF(jni_safe_utf8(std::string("{\"word\":\"\",\"sentence\":\"\",\"rects\":[]}").c_str()).c_str());
      }
      constexpr std::size_t kContextWindow = 160;
      scan_lo = first_sel > kContextWindow ? first_sel - kContextWindow : 0;
      scan_hi = std::min(fragments.size(), last_sel + kContextWindow + 1);
    }

    // Visible fragments in the scan window, in reading order, with joined text.
    std::string joined;
    std::vector<std::size_t> starts;  // joined offset of each fragment
    std::vector<std::size_t> ends;
    std::vector<const epub::Fragment*> vis;
    bool crossedRuby = false;
    for (std::size_t idx = scan_lo; idx < scan_hi; ++idx) {
      const auto& f = fragments[idx];
      if (f.ruby) { crossedRuby = true; continue; }
      if (f.source_end <= f.source_begin) continue;
      const bool nextIsRuby = idx + 1 < scan_hi && fragments[idx + 1].ruby;
      if (!vis.empty() && f.source_begin > vis.back()->source_end && !crossedRuby && !nextIsRuby) {
        joined.push_back(' ');
      }
      starts.push_back(joined.size());
      joined += f.text;
      ends.push_back(joined.size());
      vis.push_back(&f);
      crossedRuby = false;
    }
    if (vis.empty())
      return env->NewStringUTF(jni_safe_utf8(std::string("{\"word\":\"\",\"sentence\":\"\",\"rects\":[]}").c_str()).c_str());

    // Sentence bounds around begin..end in joined-text space.
    const auto boundary = [](const std::string& v, std::size_t idx) {
      static const char* marks[] = {"\xE3\x80\x82", "\xE3\x80\x81", "\xEF\xBC\x81", "\xEF\xBC\x9F", "!", "?", "\n", "."};
      for (const char* m : marks) {
        const std::size_t n = std::strlen(m);
        if (idx + n <= v.size() && v.compare(idx, n, m) == 0) return true;
      }
      return false;
    };
    std::size_t s_begin = 0, s_end = 0;
    bool have_begin = false;
    for (std::size_t i = 0; i < vis.size(); ++i) {
      if (vis[i]->source_end > std::size_t(begin)) { s_begin = starts[i]; have_begin = true; break; }
    }
    if (!have_begin) s_begin = starts.front();
    const auto selection_start = s_begin;
    s_end = s_begin;
    for (std::size_t i = 0; i < vis.size(); ++i) {
      if (vis[i]->source_begin < std::size_t(end)) s_end = ends[i];
    }
    // Expand to sentence delimiters (bounded, matching the old 240 limit).
    const std::size_t limit = 240;
    while (s_begin > 0 && s_end - s_begin < limit) {
      auto prev = s_begin - 1;
      while (prev > 0 && (static_cast<unsigned char>(joined[prev]) & 0xc0) == 0x80) --prev;
      if (boundary(joined, prev)) break;
      s_begin = prev;
    }
    while (s_end < joined.size() && s_end - s_begin < limit) {
      const bool stop = boundary(joined, s_end);
      std::size_t length;
      epub::decode_utf8_at(joined, s_end, length);
      s_end += length;
      if (stop) break;
    }
    while (s_begin < s_end && joined[s_begin] == ' ') ++s_begin;
    while (s_end > s_begin && joined[s_end - 1] == ' ') --s_end;

    std::string word;
    {
      std::size_t last_end = 0;
      bool first_frag = true;
      bool crossedRuby = false;
      for (std::size_t idx = scan_lo; idx < scan_hi; ++idx) {
        const auto& f = fragments[idx];
        if (f.ruby) { crossedRuby = true; continue; }
        if (f.source_end <= f.source_begin) continue;
        if (f.source_end <= std::size_t(begin) || f.source_begin >= std::size_t(end)) continue;
        const bool nextIsRuby = idx + 1 < scan_hi && fragments[idx + 1].ruby;
        if (!first_frag && f.source_begin > last_end && !crossedRuby && !nextIsRuby)
          word.push_back(' ');
        word += f.text;
        last_end = f.source_end;
        first_frag = false;
        crossedRuby = false;
      }
    }
    const std::string sentence = joined.substr(s_begin, s_end - s_begin);
    int sentence_offset = 0;
    for (auto p = s_begin; p < selection_start;) {
      std::size_t len = 0;
      const auto cp = epub::decode_utf8_at(joined, p, len);
      sentence_offset += cp > 0xffff ? 2 : 1;
      p += len;
    }

    const auto rects = epub::selection_rects(fragments, std::size_t(std::max(0, int(begin))),
                                             std::size_t(std::max(0, int(end))), doc->vertical);
    std::ostringstream out;
    out << "{\"word\":" << json_string(word)
        << ",\"sentence\":" << json_string(sentence) << ",\"offset\":" << sentence_offset << ",\"rects\":[";
    bool first = true;
    for (const auto& rect : rects) {
      if (!first) out << ',';
      first = false;
      out << '[' << rect.x << ',' << rect.y << ',' << rect.width << ',' << rect.height << ']';
    }
    out << "]}";
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF(jni_safe_utf8(std::string("{\"word\":\"\",\"sentence\":\"\",\"rects\":[]}").c_str()).c_str());
  }
}

// Debug: first fragments of a page as JSON, for comparing the app's layout with
// the command-line renderer.

JNIEXPORT jboolean JNICALL
Java_chimahon_nativeepub_NativeEpub_isVertical(JNIEnv*, jclass, jlong handle) {
  return from_doc(handle)->vertical ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_chimahon_nativeepub_NativeEpub_isVerticalRtl(JNIEnv*, jclass, jlong handle) {
  return from_doc(handle)->vertical_rtl ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_chimahon_nativeepub_NativeEpub_isHorizontalRtl(JNIEnv*, jclass, jlong handle) {
  return from_doc(handle)->horizontal_rtl ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloat JNICALL
Java_chimahon_nativeepub_NativeEpub_continuousExtent(JNIEnv*, jclass, jlong handle) {
  auto* doc = from_doc(handle);
  return doc && doc->continuous ? jfloat(doc->continuous_extent) : 0.0f;
}

JNIEXPORT jfloat JNICALL
Java_chimahon_nativeepub_NativeEpub_continuousOffsetForSource(JNIEnv*, jclass, jlong handle,
                                                              jint source) {
  try {
    auto* doc = from_doc(handle);
    return jfloat(continuous_offset_for_source_impl(doc, int(source)));
  } catch (const std::exception&) {
    return -1.0f;
  }
}

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_continuousSourceAtOffset(JNIEnv*, jclass, jlong handle,
                                                             jfloat readOffset) {
  try {
    auto* doc = from_doc(handle);
    if (!doc || !doc->continuous || doc->continuous_fragments.empty()) return -1;
    const double target = double(readOffset);
    int best_at_or_after = -1;
    double best_after_off = std::numeric_limits<double>::max();
    int closest = -1;
    double closest_dist = std::numeric_limits<double>::max();
    for (const auto& f : doc->continuous_fragments) {
      if (f.ruby || f.source_end <= f.source_begin) continue;
      const double off = std::max(0.0, fragment_read_offset(doc, f.bounds));
      const double dist = std::abs(off - target);
      if (dist < closest_dist) {
        closest_dist = dist;
        closest = int(f.source_begin);
      }
      if (off >= target - 1.0 && off < best_after_off) {
        best_after_off = off;
        best_at_or_after = int(f.source_begin);
      }
    }
    return jint(best_at_or_after >= 0 ? best_at_or_after : closest);
  } catch (const std::exception&) {
    return -1;
  }
}

JNIEXPORT jfloat JNICALL
Java_chimahon_nativeepub_NativeEpub_continuousOffsetForId(JNIEnv* env, jclass, jlong handle,
                                                          jstring id) {
  try {
    auto* doc = from_doc(handle);
    if (!doc || !doc->continuous) return -1.0f;
    const auto key = jstring_to_string(env, id);
    auto it = doc->anchor_sources.find(key);
    if (it != doc->anchor_sources.end()) {
      const int src = it->second.second >= 0 ? it->second.second : it->second.first;
      const double off = continuous_offset_for_source_impl(doc, src);
      if (off >= 0.0) return jfloat(off);
    }
    auto pit = doc->anchor_pages.find(key);
    if (pit != doc->anchor_pages.end()) {
      const double page_size = doc->vertical ? double(doc->width) : double(doc->height);
      return jfloat(double(pit->second) * page_size);
    }
    return -1.0f;
  } catch (const std::exception&) {
    return -1.0f;
  }
}

namespace {
epub::Image decode_image_android_fallback(JNIEnv* env, const std::vector<std::uint8_t>& bytes,
                                          const std::string& resource) {
  epub::Image out;
  if (!env || bytes.empty()) return out;
  jbyteArray data = env->NewByteArray(static_cast<jsize>(bytes.size()));
  if (!data) {
    env->ExceptionClear();
    return out;
  }
  env->SetByteArrayRegion(data, 0, static_cast<jsize>(bytes.size()),
                          reinterpret_cast<const jbyte*>(bytes.data()));
  jclass bf_cls = env->FindClass("android/graphics/BitmapFactory");
  jclass bmp_cls = env->FindClass("android/graphics/Bitmap");
  if (!bf_cls || !bmp_cls) {
    env->ExceptionClear();
    if (bf_cls) env->DeleteLocalRef(bf_cls);
    if (bmp_cls) env->DeleteLocalRef(bmp_cls);
    env->DeleteLocalRef(data);
    return out;
  }
  jmethodID decode_mid = env->GetStaticMethodID(
      bf_cls, "decodeByteArray", "([BII)Landroid/graphics/Bitmap;");
  jobject bmp = decode_mid
      ? env->CallStaticObjectMethod(bf_cls, decode_mid, data, 0, static_cast<jint>(bytes.size()))
      : nullptr;
  if (env->ExceptionCheck() || !bmp) {
    env->ExceptionClear();
    __android_log_print(ANDROID_LOG_WARN, "NativeEpub",
                        "Android BitmapFactory fallback failed for %s", resource.c_str());
    env->DeleteLocalRef(bf_cls);
    env->DeleteLocalRef(bmp_cls);
    env->DeleteLocalRef(data);
    return out;
  }
  jmethodID get_w = env->GetMethodID(bmp_cls, "getWidth", "()I");
  jmethodID get_h = env->GetMethodID(bmp_cls, "getHeight", "()I");
  jmethodID get_pixels = env->GetMethodID(bmp_cls, "getPixels", "([IIIIIII)V");
  jmethodID recycle = env->GetMethodID(bmp_cls, "recycle", "()V");
  const jint w = env->CallIntMethod(bmp, get_w);
  const jint h = env->CallIntMethod(bmp, get_h);
  if (w > 0 && h > 0 && std::size_t(w) * std::size_t(h) <= (1u << 28) && get_pixels) {
    const jsize count = w * h;
    jintArray pixels = env->NewIntArray(count);
    if (pixels) {
      env->CallVoidMethod(bmp, get_pixels, pixels, 0, w, 0, 0, w, h);
      if (!env->ExceptionCheck()) {
        std::vector<jint> argb(static_cast<std::size_t>(count));
        env->GetIntArrayRegion(pixels, 0, count, argb.data());
        out.width = w;
        out.height = h;
        out.rgba.resize(static_cast<std::size_t>(count) * 4);
        for (std::size_t i = 0; i < static_cast<std::size_t>(count); ++i) {
          const std::uint32_t c = static_cast<std::uint32_t>(argb[i]);
          out.rgba[i * 4 + 0] = static_cast<std::uint8_t>((c >> 16) & 0xffu);
          out.rgba[i * 4 + 1] = static_cast<std::uint8_t>((c >> 8) & 0xffu);
          out.rgba[i * 4 + 2] = static_cast<std::uint8_t>(c & 0xffu);
          out.rgba[i * 4 + 3] = static_cast<std::uint8_t>((c >> 24) & 0xffu);
        }
      } else {
        env->ExceptionClear();
      }
      env->DeleteLocalRef(pixels);
    } else {
      env->ExceptionClear();
    }
  }
  if (recycle) env->CallVoidMethod(bmp, recycle);
  if (env->ExceptionCheck()) env->ExceptionClear();
  env->DeleteLocalRef(bmp);
  env->DeleteLocalRef(bf_cls);
  env->DeleteLocalRef(bmp_cls);
  env->DeleteLocalRef(data);
  return out;
}
}  // namespace

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_renderPageInto(JNIEnv* env, jclass, jlong handle, jint page,
                                                   jobject out_buffer) {
  try {
    const auto started = std::chrono::steady_clock::now();
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) throw std::runtime_error("page index out of range");
    const auto& slice = doc->page_layouts[std::size_t(page)];
    if (!doc->canvas) {
      doc->canvas = std::make_unique<epub::Canvas>(doc->width, doc->height, doc->background);
    } else {
      doc->canvas->clear(doc->background);
    }
    epub::Canvas& canvas = *doc->canvas;
    for (const auto& box : slice.boxes) canvas.fill_rounded_rect(box.rect, box.radius, box.color);
    for (const auto& image : slice.images) {
      auto it = doc->images.find(image.resource);
      if (it == doc->images.end()) {
        try {
          const auto bytes = doc->book->read_resource(image.resource);
          epub::Image decoded;
          try {
            decoded = epub::decode_image(bytes);
          } catch (const std::exception& err) {
            __android_log_print(ANDROID_LOG_WARN, "NativeEpub",
                                "stb decode failed for %s: %s (trying BitmapFactory)",
                                image.resource.c_str(), err.what());
            decoded = decode_image_android_fallback(env, bytes, image.resource);
          }
          if (decoded.width <= 0 || decoded.height <= 0 || decoded.rgba.empty()) {
            continue;
          }
          // Cap decoded image RAM per document at 64 MB so illustration-heavy
          // books never OOM.
          constexpr std::size_t kMaxImageBytes = 64u * 1024u * 1024u;
          while (!doc->image_lru.empty() && doc->image_bytes + decoded.rgba.size() > kMaxImageBytes) {
            auto old = doc->images.find(doc->image_lru.front());
            if (old != doc->images.end()) {
              doc->image_bytes -= old->second.rgba.size();
              doc->images.erase(old);
            }
            doc->image_lru.erase(doc->image_lru.begin());
          }
          doc->image_bytes += decoded.rgba.size();
          doc->image_lru.push_back(image.resource);
          it = doc->images.emplace(image.resource, std::move(decoded)).first;
        } catch (const std::exception& err) {
          __android_log_print(ANDROID_LOG_WARN, "NativeEpub",
                              "failed to load image %s: %s",
                              image.resource.c_str(), err.what());
          continue;
        } catch (...) {
          __android_log_print(ANDROID_LOG_WARN, "NativeEpub",
                              "failed to load image %s: unknown error",
                              image.resource.c_str());
          continue;
        }
      }
      canvas.draw_image(it->second, image.bounds);
    }
    std::size_t glyph_count = 0;
    double last_size = -1.0;
    bool last_bold = false, last_italic = false;
    std::string last_family;
    epub::text::FontFace* last_face = nullptr;
    for (const auto& fragment : slice.fragments) {
      if (!last_face || fragment.font_size != last_size ||
          fragment.bold != last_bold || fragment.italic != last_italic ||
          fragment.font_family != last_family) {
        last_face = &doc->family_lookup(fragment.font_family, fragment.font_size, fragment.bold, fragment.italic);
        last_size = fragment.font_size;
        last_bold = fragment.bold;
        last_italic = fragment.italic;
        last_family = fragment.font_family;
      }
      auto& face = *last_face;
      for (const auto& glyph : fragment.glyphs) {
        epub::text::FontFace* use_face = last_face;
        if (glyph.fallback_slot > 0 && doc->fonts) {
          if (auto* fb = doc->fonts->fallbackFace(glyph.fallback_slot, fragment.font_size, fragment.bold, fragment.italic))
            use_face = fb;
        }
        auto& face = *use_face;
        bool drew_color = false;
        if (face.is_color_font()) {
          auto* hb = static_cast<hb_font_t*>(face.hb_font_handle());
          if (hb) {
            unsigned layers = 0;
            if (hb_ot_color_glyph_has_paint(hb_font_get_face(hb), glyph.glyph_id) ||
                hb_ot_color_glyph_get_layers(hb_font_get_face(hb), glyph.glyph_id, 0, &layers, nullptr)) {
              try {
                // portable_color_glyph expects ARGB foreground; fragment.color is RGBA.
                const std::uint32_t fg_argb = ((fragment.color & 0xffu) << 24) | (fragment.color >> 8);
                const auto cg = portable_color_glyph(hb, glyph.glyph_id, float(fragment.font_size), fg_argb);
                if (cg.width > 0 && cg.height > 0 && !cg.bgra.empty()) {
                  canvas.blend_bgra(cg.bgra.data(), cg.width, cg.height, cg.left, -cg.top, glyph.pen_x, glyph.baseline_y, 1.0f);
                  drew_color = true;
                  ++glyph_count;
                }
              } catch (const std::exception&) {
              }
            }
          }
        }
        if (drew_color) continue;
        const auto& mask = face.rasterize(glyph.glyph_id);
        ++glyph_count;
        if (mask.stride < mask.width || mask.pixels.size() < mask.stride * mask.height) continue;
        canvas.blend(mask, glyph.pen_x, glyph.baseline_y, fragment.color);
      }
      draw_decorations(canvas, fragment);
    }
    const auto drawn = std::chrono::steady_clock::now();
    // Zero-copy hand-off: write straight into the caller's direct buffer.
    // The old path allocated a fresh ~10 MB ByteArray and copied into it
    // on every render (visible in the copy= timings and GC churn).
    void* addr = env->GetDirectBufferAddress(out_buffer);
    if (!addr) throw std::runtime_error("renderPageInto requires a direct ByteBuffer");
    const auto capacity = env->GetDirectBufferCapacity(out_buffer);
    if (capacity < jlong(canvas.rgba.size()))
      throw std::runtime_error("render buffer too small");
    std::memcpy(addr, canvas.rgba.data(), canvas.rgba.size());
    const auto finished = std::chrono::steady_clock::now();
    const auto draw_ms = std::chrono::duration_cast<std::chrono::milliseconds>(drawn - started).count();
    const auto copy_ms = std::chrono::duration_cast<std::chrono::milliseconds>(finished - drawn).count();
    __android_log_print(
        ANDROID_LOG_DEBUG, "NativeEpub",
        "native page %d: %zu fragments, %zu images, %zu glyphs, %zu masks, draw=%lldms copy=%lldms",
        int(page), slice.fragments.size(), slice.images.size(), glyph_count,
        doc->fonts ? doc->fonts->maskCount() : 0,
        static_cast<long long>(draw_ms), static_cast<long long>(copy_ms));
    return jint(canvas.rgba.size());
  } catch (const std::exception& error) {
    throw_java(env, error);
    return -1;
  }
}


// Illustration under a content-space point: {"resource":..,"href":..,"x":..,
// "y":..,"width":..,"height":..} or {}. The reader view forwards resource
// rects to Chimahon's image viewer / OCR tap pipeline.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_imageAt(JNIEnv* env, jclass, jlong handle, jint page,
                                            jfloat x, jfloat y) {
  try {
    auto* doc = from_doc(handle);
    const std::vector<epub::ImagePlacement>* imgs = nullptr;
    if (page < 0) {
      if (doc->continuous) imgs = &doc->continuous_images;
    } else if (page < doc->pages) {
      imgs = &doc->page_layouts[std::size_t(page)].images;
    }
    if (!imgs) return env->NewStringUTF("{}");
    for (const auto& image : *imgs) {
      if (image.bounds.contains({x, y})) {
        std::ostringstream out;
        out << "{\"resource\":" << json_string(image.resource)
            << ",\"href\":" << json_string(image.href)
            << ",\"x\":" << image.bounds.x << ",\"y\":" << image.bounds.y
            << ",\"width\":" << image.bounds.width << ",\"height\":" << image.bounds.height << '}';
        return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
      }
    }
    return env->NewStringUTF("{}");
  } catch (const std::exception&) {
    return env->NewStringUTF("{}");
  }
}

JNIEXPORT void JNICALL
Java_chimahon_nativeepub_NativeEpub_closeDocument(JNIEnv*, jclass, jlong handle) {
  delete from_doc(handle);
}

}
