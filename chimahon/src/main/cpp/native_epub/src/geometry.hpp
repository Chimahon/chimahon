#pragma once

#include <cmath>
#include <algorithm>
#include <cstddef>
#include <cstdint>
#include <optional>
#include <string>
#include <vector>

namespace epub {
struct Point { double x{}, y{}; };
struct Rect {
  double x{}, y{}, width{}, height{};
  bool contains(Point p) const {
    return p.x >= x && p.y >= y && p.x < x + width && p.y < y + height;
  }
  double distance_squared(Point p) const {
    const double dx = std::max({x - p.x, 0.0, p.x - (x + width)});
    const double dy = std::max({y - p.y, 0.0, p.y - (y + height)});
    return dx * dx + dy * dy;
  }
};

// Maps content coordinates to screen coordinates: screen = content * scale + offset.
struct ViewTransform {
  double scale{1.0};
  Point offset{};
  Point to_screen(Point p) const { return {p.x * scale + offset.x, p.y * scale + offset.y}; }
  Point to_content(Point p) const { return scale > 0 ? Point{(p.x - offset.x) / scale, (p.y - offset.y) / scale} : Point{NAN, NAN}; }
};

// Script classes for word-boundary detection (tap/long-press initial
// selection). A "word" is a maximal run of one class: in unspaced CJK text
// this keeps 冬至 (Han) apart from とは (hiragana), where punctuation-only
// boundaries would swallow the whole clause.
enum class CharClass { Han, Hira, Kata, Alnum, Other };

inline char32_t decode_utf8_at(const std::string& s, std::size_t pos, std::size_t& len) {
  len = 1;
  if (pos >= s.size()) return 0xFFFD;
  const unsigned char c = static_cast<unsigned char>(s[pos]);
  if (c < 0x80) return c;
  int need = 0;
  char32_t cp = 0;
  if ((c & 0xE0) == 0xC0) { need = 1; cp = c & 0x1F; }
  else if ((c & 0xF0) == 0xE0) { need = 2; cp = c & 0x0F; }
  else if ((c & 0xF8) == 0xF0) { need = 3; cp = c & 0x07; }
  else return 0xFFFD;
  if (pos + static_cast<std::size_t>(need) >= s.size()) return 0xFFFD;
  for (int i = 1; i <= need; ++i) {
    const unsigned char cc = static_cast<unsigned char>(s[pos + static_cast<std::size_t>(i)]);
    if ((cc & 0xC0) != 0x80) return 0xFFFD;
    cp = (cp << 6) | (cc & 0x3F);
  }
  len = static_cast<std::size_t>(need) + 1;
  return cp;
}

inline CharClass classify_char(char32_t cp) {
  if ((cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0x3400 && cp <= 0x4DBF) ||
      (cp >= 0xF900 && cp <= 0xFAFF) || (cp >= 0x20000 && cp <= 0x2A6DF) ||
      (cp >= 0x2A700 && cp <= 0x2EBEF) || (cp >= 0x30000 && cp <= 0x3134F) ||
      cp == 0x3005 || cp == 0x3007) return CharClass::Han;
  if ((cp >= 0x3040 && cp <= 0x309F) || (cp >= 0x1B001 && cp <= 0x1B11F)) return CharClass::Hira;
  if ((cp >= 0x30A0 && cp <= 0x30FF) || (cp >= 0x31F0 && cp <= 0x31FF) ||
      (cp >= 0xFF66 && cp <= 0xFF9D)) return CharClass::Kata;
  if ((cp >= '0' && cp <= '9') || (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') ||
      (cp >= 0x00C0 && cp <= 0x024F && cp != 0x00D7 && cp != 0x00F7) ||
      (cp >= 0x0370 && cp <= 0x03FF) || (cp >= 0x0400 && cp <= 0x04FF) ||
      (cp >= 0x0590 && cp <= 0x05FF) || (cp >= 0x0600 && cp <= 0x06FF) ||
      (cp >= 0x0900 && cp <= 0x097F) || (cp >= 0xAC00 && cp <= 0xD7AF) ||
      (cp >= 0x1100 && cp <= 0x11FF) || (cp >= 0xA960 && cp <= 0xA97F) ||
      (cp >= 0xD7B0 && cp <= 0xD7FB)) return CharClass::Alnum;
  return CharClass::Other;
}

// WebView reader.js sentenceDelimiters, for tap phrase expansion.
inline bool is_sentence_delimiter(char32_t cp) {
  return cp == 0x3002 || cp == 0xFF01 || cp == 0xFF1F || cp == '.' || cp == '!' ||
         cp == '?' || cp == '\n' || cp == '\r';
}

enum class Writing { horizontal, vertical };
struct GlyphPlacement {
  std::uint32_t glyph_id{};
  double pen_x{}, baseline_y{};
  bool missing{};
};
struct Fragment {
  Rect bounds;
  std::size_t source_begin{}; // UTF-8 byte offset, inclusive
  std::size_t source_end{};   // UTF-8 byte offset, exclusive
  Writing writing{Writing::horizontal};
  bool ruby{};
  std::optional<std::size_t> base_fragment;
  // All shaped glyphs painted for this source cluster. Empty in legacy estimated geometry.
  std::vector<GlyphPlacement> glyphs;
  std::string text; // decoded source cluster text when provided by shaped layout
  double font_size{};
  std::uint32_t color{0x000000ffu};
  bool bold{};
  bool italic{};
  int text_decoration{};
  int emphasis_style{};
  std::uint32_t emphasis_color{0x000000ffu};
  std::string href; // link target when the fragment is inside <a href>
  int block{};      // block grouping used by the page fragmenter
};
struct Hit { std::size_t fragment_index; std::size_t source_begin; std::size_t source_end; std::string href; };

inline std::optional<Hit> hit_test(const std::vector<Fragment>& fragments, Point screen,
                                  const ViewTransform& transform, bool nearest = false,
                                  bool resolve_ruby_to_base = true) {
  if (transform.scale <= 0) return std::nullopt;
  const Point p = transform.to_content(screen);
  for (std::size_t i = 0; i < fragments.size(); ++i) {
    const auto& f = fragments[i];
    if (f.bounds.contains(p)) {
      std::size_t chosen = i;
      if (resolve_ruby_to_base && f.ruby && f.base_fragment && *f.base_fragment < fragments.size())
        chosen = *f.base_fragment;
      const auto& target = fragments[chosen];
      return Hit{chosen, target.source_begin, target.source_end, target.href};
    }
  }
  if (!nearest || fragments.empty()) return std::nullopt;
  std::size_t best = 0;
  double best_distance = fragments[0].bounds.distance_squared(p);
  for (std::size_t i = 1; i < fragments.size(); ++i) {
    const double d = fragments[i].bounds.distance_squared(p);
    if (d < best_distance) { best = i; best_distance = d; }
  }
  const auto& f = fragments[best];
  return Hit{best, f.source_begin, f.source_end, f.href};
}

// Caret position at a point: the source offset of the character boundary the
// point is closest to, plus the line box it belongs to. Used for drag selection.
struct Caret {
  std::size_t source{};
  Rect line;      // bounds of the character the caret sits on
  bool after{};   // caret is on the trailing edge of `source`
  std::size_t fragment_index{};
};

inline std::optional<Caret> caret_test(const std::vector<Fragment>& fragments, Point p,
                                       bool vertical, const ViewTransform& transform = {}) {
  if (transform.scale <= 0 || fragments.empty()) return std::nullopt;
  const Point point = transform.to_content(p);
  std::size_t best = fragments.size();
  double best_distance = 0;
  // Prefer a fragment on the line the point is closest to, so dragging above or
  // below a line still selects the nearest character instead of jumping away.
  // Distance is measured to the character box, not its centre: a wide glyph
  // next to the finger must win over a small distant one.
  for (std::size_t i = 0; i < fragments.size(); ++i) {
    const auto& f = fragments[i];
    if (f.ruby || f.source_end <= f.source_begin) continue;
    const double dx =
        std::max({f.bounds.x - point.x, 0.0, point.x - (f.bounds.x + f.bounds.width)});
    const double dy =
        std::max({f.bounds.y - point.y, 0.0, point.y - (f.bounds.y + f.bounds.height)});
    const double along = vertical ? dy : dx;
    const double across = vertical ? dx : dy;
    const double distance = across * 1000.0 + along;
    if (best == fragments.size() || distance < best_distance) {
      best = i;
      best_distance = distance;
    }
  }
  if (best == fragments.size()) return std::nullopt;
  const auto& f = fragments[best];
  const bool after = vertical ? point.y >= f.bounds.y + f.bounds.height * 0.5
                              : point.x >= f.bounds.x + f.bounds.width * 0.5;
  return Caret{after ? f.source_end : f.source_begin, f.bounds, after, best};
}

// Rectangles covering the fragments whose source range intersects [begin, end).
// Adjacent boxes on the same line are merged so a selection draws as lines.
inline std::vector<Rect> selection_rects(const std::vector<Fragment>& fragments,
                                         std::size_t begin, std::size_t end,
                                         bool vertical = false) {
  std::vector<Rect> rects;
  if (end <= begin) return rects;
  for (const auto& f : fragments) {
    if (f.ruby || f.source_end <= f.source_begin) continue;
    if (f.source_end <= begin || f.source_begin >= end) continue;
    rects.push_back(f.bounds);
  }
  if (rects.size() < 2) return rects;
  const auto band = [vertical](const Rect& r) { return vertical ? r.x : r.y; };
  const auto start = [vertical](const Rect& r) { return vertical ? r.y : r.x; };
  const auto length = [vertical](const Rect& r) { return vertical ? r.height : r.width; };
  std::sort(rects.begin(), rects.end(), [&](const Rect& a, const Rect& b) {
    const double ba = band(a), bb = band(b);
    if (std::abs(ba - bb) > 0.5) return ba < bb;
    return start(a) < start(b);
  });
  // One band per line: a selection is continuous, so the gaps between words
  // must be filled too. Per-word boxes looked striped.
  std::vector<Rect> merged;
  for (const auto& rect : rects) {
    if (merged.empty() || std::abs(band(rect) - band(merged.back())) > 0.5) {
      merged.push_back(rect);
      continue;
    }
    Rect& last = merged.back();
    const double tail = std::max(start(last) + length(last), start(rect) + length(rect));
    if (vertical) last.height = tail - last.y;
    else last.width = tail - last.x;
  }
  return merged;
}
} // namespace epub
