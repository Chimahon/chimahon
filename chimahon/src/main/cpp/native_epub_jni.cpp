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
#include <utility>
#include <vector>

#include "epub.hpp"
#include "font_engine.hpp"
#include "image.hpp"
#include "layout.hpp"
#include "render.hpp"
#include "style.hpp"
#include "xhtml.hpp"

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
    if (css.substr(after, semi - after).find_first_not_of(" \t\r\n") != std::string::npos)
      throw std::runtime_error("conditional CSS @import is not implemented");
    end = semi + 1;
    pos = end;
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
    if (out.size() + node.text.size() <= limit) out += node.text;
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
  std::map<std::pair<double, int>, std::unique_ptr<epub::text::FontFace>> faces;
  // Publisher font declared with @font-face. Resolved once per book; the faces
  // keyed by size/style are kept apart from the system font's.
  bool font_resolved = false;
  std::string family;
  std::vector<std::uint8_t> bytes;
  std::map<std::pair<double, int>, std::unique_ptr<epub::text::FontFace>> embedded_faces;

  std::size_t maskCount() const {
    std::size_t count = 0;
    for (const auto& [key, face] : faces) count += face->mask_count();
    for (const auto& [key, face] : embedded_faces) count += face->mask_count();
    return count;
  }
};

struct BookHandle {
  std::shared_ptr<Book> book;
  std::shared_ptr<FontCache> fonts = std::make_shared<FontCache>();
};

struct Document {
  std::shared_ptr<Book> book;
  std::string href;
  int width = 0, height = 0;
  int pages = 1;
  bool vertical = false;
  bool vertical_rtl = false;
  std::uint32_t background{0xffffffffu};
  epub::LayoutResult layout;
  std::vector<epub::LayoutResult> page_layouts;
  std::shared_ptr<FontCache> fonts;
  std::map<std::string, epub::Image> images;
  // Element ids and legacy <a name> anchors, mapped to source byte offsets so
  // a TOC or footnote target can be resolved to a page after any relayout.
  std::map<std::string, int> anchor_sources;
  std::unique_ptr<epub::Canvas> canvas;
  epub::FontLookup lookup;
  epub::ResourceResolver resolve;
  epub::ImageSizeLookup image_size;
};

void resolve_embedded_font(const std::shared_ptr<FontCache>& fonts, const epub::Node& root,
                           const std::string& href, const Book& book) {
  if (fonts->font_resolved) return;
  std::vector<epub::FontFaceSource> declared;
  try {
    collect_font_faces(root, href, book, declared);
  } catch (const std::exception&) {
    return;
  }
  // No declarations in this document: leave the cache open so a later chapter
  // whose stylesheet does declare a font can still be found.
  if (declared.empty()) return;
  fonts->font_resolved = true;
  for (const auto& rule : declared) {
    try {
      auto bytes = book.read_resource(rule.url);
      if (bytes.empty()) continue;
      fonts->family = rule.family;
      fonts->bytes = std::move(bytes);
      __android_log_print(ANDROID_LOG_DEBUG, "NativeEpub", "embedded font '%s' %zu bytes from %s",
                          rule.family.c_str(), fonts->bytes.size(), rule.url.c_str());
      return;
    } catch (const std::exception&) {
    }
  }
}

// Shaping the document's own text is the cheapest honest way to know whether a
// publisher font is usable: a Latin-only face must not blank a Japanese book.
bool embedded_covers(const FontCache& fonts, const std::string& text, float pixel_size) {
  if (text.empty() || fonts.bytes.empty()) return false;
  try {
    epub::text::FontFace probe(fonts.bytes.data(), fonts.bytes.size(), pixel_size);
    const auto glyphs = probe.shape(text);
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
      if (count == 3 && cp >= 0x10000) { /* handled below */ }
      out.append(s.substr(i, count));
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
  const char* chars = env->GetStringUTFChars(value, nullptr);
  std::string result(chars);
  env->ReleaseStringUTFChars(value, chars);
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

// Source byte offset -> page. Text offsets survive relayout; page numbers do not.
int page_for_source(const Document* doc, int source) {
  if (source < 0 || doc->pages <= 0) return 0;
  int last_at_or_before = 0;
  int closest = 0;
  int closest_distance = std::numeric_limits<int>::max();
  for (int page = 0; page < doc->pages; ++page) {
    int anchor = -1;
    for (const auto& fragment : doc->page_layouts[std::size_t(page)].fragments) {
      if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
      if (int(fragment.source_begin) <= source && source < int(fragment.source_end))
        return page;
      if (anchor < 0) anchor = int(fragment.source_begin);
    }
    if (anchor < 0) continue;
    if (anchor <= source) last_at_or_before = page;
    const int distance = std::abs(anchor - source);
    if (distance < closest_distance) {
      closest_distance = distance;
      closest = page;
    }
  }
  return last_at_or_before > 0 ? last_at_or_before : closest;
}

void collect_anchors(const epub::Node& node, std::map<std::string, int>& out) {
  if (node.kind == epub::Node::Kind::element) {
    const auto id = node.attr("id");
    if (!id.empty()) out.emplace(id, int(node.source_begin));
    if (node.tag == "a") {
      const auto name = node.attr("name");
      if (!name.empty()) out.emplace(name, int(node.source_begin));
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

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_spineCount(JNIEnv*, jclass, jlong handle) {
  return jint(from_handle(handle)->book->spine().size());
}

JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_spineHref(JNIEnv* env, jclass, jlong handle, jint index) {
  const auto& spine = from_handle(handle)->book->spine();
  if (index < 0 || index >= jint(spine.size())) return env->NewStringUTF("");
  return env->NewStringUTF(jni_safe_utf8(spine[std::size_t(index)].href.c_str()).c_str());
}

JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_title(JNIEnv* env, jclass, jlong handle) {
  return env->NewStringUTF(jni_safe_utf8(from_handle(handle)->book->title()).c_str());
}

JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_author(JNIEnv* env, jclass, jlong handle) {
  return env->NewStringUTF(jni_safe_utf8(from_handle(handle)->book->author()).c_str());
}

JNIEXPORT jbyteArray JNICALL
Java_chimahon_nativeepub_NativeEpub_cover(JNIEnv* env, jclass, jlong handle) {
  try {
    const auto& cover = from_handle(handle)->book->cover_href();
    if (cover.empty()) return nullptr;
    const auto bytes = from_handle(handle)->book->read_resource(cover);
    auto result = env->NewByteArray(jsize(bytes.size()));
    if (!result) return nullptr;
    env->SetByteArrayRegion(result, 0, jsize(bytes.size()),
                            reinterpret_cast<const jbyte*>(bytes.data()));
    return result;
  } catch (const std::exception&) {
    return nullptr;
  }
}

JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_chapterTitle(JNIEnv* env, jclass, jlong handle, jint index) {
  try {
    const auto& spine = from_handle(handle)->book->spine();
    if (index < 0 || index >= jint(spine.size())) return env->NewStringUTF("");
    const auto bytes =
        from_handle(handle)->book->read_resource(spine[std::size_t(index)].href);
    std::string xhtml(bytes.begin(), bytes.end());
    auto parsed = epub::parse_xhtml(xhtml);
    for (const char* tag : {"title", "h1", "h2", "h3"}) {
      const auto* node = find_tag(*parsed.root, tag);
      if (!node) continue;
      std::string text;
      append_text(*node, text);
      text = collapse_space(text);
      if (!text.empty()) return env->NewStringUTF(jni_safe_utf8(text.c_str()).c_str());
    }
  } catch (...) {
  }
  return env->NewStringUTF("");
}

JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_openDocument(JNIEnv* env, jclass, jlong handle, jint spine,
                                            jint width, jint height, jstring font_path,
                                            jfloat font_scale, jfloat line_height,
                                            jint text_color, jint background_color,
                                            jstring vertical_override, jboolean hide_furigana,
                                            jstring sanitized_sheets, jstring base_css) {
  try {
    auto* book_handle = from_handle(handle);
    const auto& spine_items = book_handle->book->spine();
    if (spine < 0 || spine >= jint(spine_items.size()))
      throw std::runtime_error("spine index out of range");
    auto doc = std::make_unique<Document>();
    doc->book = book_handle->book;
    doc->href = spine_items[std::size_t(spine)].href;
    doc->width = std::max(1, int(width));
    doc->height = std::max(1, int(height));
    const std::string font = font_path ? jstring_to_string(env, font_path)
                                       : "/system/fonts/NotoSerifCJK-Regular.ttc";
    if (font.empty()) throw std::runtime_error("font path is empty");

    const auto bytes = doc->book->read_resource(doc->href);
    std::string xhtml(bytes.begin(), bytes.end());
    auto parsed = epub::parse_xhtml(xhtml);
    std::vector<std::string> sheets;
    collect_epub(*parsed.root, doc->href, *doc->book, sheets);
    collect_inline(*parsed.root, sheets);
    // Reader parity: when Chimahon passes sanitized sheets (its own
    // sanitizeReaderCss output, the same text the WebView receives), use
    // those instead of the raw publisher CSS. The base sheet carries the
    // WebView's forced rules (single font, Calibre line-height, etc.).
    std::string sanitized;
    if (sanitized_sheets) sanitized = jstring_to_string(env, sanitized_sheets);
    if (!sanitized.empty()) {
      // Sheets are NUL-framed by the caller (CSS never contains NUL).
      std::vector<std::string> clean;
      std::size_t start = 0;
      while (start < sanitized.size()) {
        const auto sep = sanitized.find('\0', start);
        const auto end = sep == std::string::npos ? sanitized.size() : sep;
        clean.push_back(sanitized.substr(start, end - start));
        if (sep == std::string::npos) break;
        start = sep + 1;
      }
      if (!clean.empty()) sheets = std::move(clean);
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
    // Chimahon writing-mode parity: the user setting is forced with
    // !important (mirrors buildBaseCSS in the WebView reader), so a book's
    // own rtl/ltr choice never overrides the reader preference. An empty
    // setting keeps the book's mode, as the standalone app does.
    const std::string forced_mode = vertical_override ? jstring_to_string(env, vertical_override) : std::string{};
    std::string mode = forced_mode;
    if (mode.empty()) mode = doc->book->primary_writing_mode();
    if (mode == "vertical-rl" || mode == "vertical-lr" || mode == "horizontal-tb")
      sheets.insert(sheets.begin(), "html { writing-mode: " + mode + "; }");
    if (forced_mode == "vertical-rl" || forced_mode == "vertical-lr" || forced_mode == "horizontal-tb") {
      sheets.push_back("html, body { writing-mode: " + forced_mode + " !important; }");
    }
    if (hide_furigana) sheets.push_back("rt, rp { display: none !important; }");
    auto css = epub::apply_css(*parsed.root, sheets);
    const auto principal = epub::principal_writing_mode(*parsed.root);
    doc->vertical = (mode == "vertical-rl" || mode == "vertical-lr") ||
                    principal != epub::WritingMode::horizontal_tb;
    doc->vertical_rtl = doc->vertical && mode != "vertical-lr" &&
                        principal != epub::WritingMode::vertical_lr;

    doc->fonts = book_handle->fonts;
    // A book may ship its own typeface. Use it only when it covers the text of
    // this document, so a Latin-only display font never blanks Japanese text.
    resolve_embedded_font(doc->fonts, *parsed.root, doc->href, *doc->book);
    std::string font_sample;
    collect_text_sample(*parsed.root, font_sample, 3000);
    const bool use_embedded =
        !doc->fonts->bytes.empty() && embedded_covers(*doc->fonts, font_sample, font_scale);
    Document* raw = doc.get();
    doc->lookup = [fonts = doc->fonts, font, use_embedded](
                      double px, bool bold, bool italic) -> epub::text::FontFace& {
      const auto key = std::make_pair(px, int(bold) | (int(italic) << 1));
      if (use_embedded) {
        try {
          auto& embedded = fonts->embedded_faces;
          auto it = embedded.find(key);
          if (it == embedded.end()) {
            if (embedded.size() > 16) embedded.clear();
            it = embedded.emplace(
                             key, std::make_unique<epub::text::FontFace>(
                                      fonts->bytes.data(), fonts->bytes.size(), float(px), 0,
                                      bold, italic))
                     .first;
          }
          return *it->second;
        } catch (const std::exception&) {
          // Fall through to the system font if the book font cannot load.
        }
      }
      auto& faces = fonts->faces;
      auto it = faces.find(key);
      if (it == faces.end()) {
        // Keep the cache bounded when the reader changes font size repeatedly.
        if (faces.size() > 16) faces.clear();
        it = faces.emplace(key, std::make_unique<epub::text::FontFace>(
                                    font, float(px), 0, bold, italic)).first;
      }
      return *it->second;
    };
    doc->resolve = [raw](const std::string& href) {
      return Book::resolve_href(raw->href, href);
    };
    doc->image_size = [raw](const std::string& resource, int& iw, int& ih) {
      auto it = raw->images.find(resource);
      if (it == raw->images.end()) {
        try {
          const auto bytes = raw->book->read_resource(resource);
          // Header-only probe: layout needs dimensions for every image in
          // the chapter, but decoding pixels here made illustration-heavy
          // chapters take seconds before the first page could show.
          if (epub::probe_image_size(bytes, iw, ih)) return true;
          it = raw->images.emplace(resource, epub::decode_image(bytes)).first;
        } catch (...) {
          return false;
        }
      }
      iw = it->second.width;
      ih = it->second.height;
      return iw > 0 && ih > 0;
    };

    const int extent = 400;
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
                                              font_scale, to_rgba(text_color), false);
    doc->layout.diagnostics.insert(doc->layout.diagnostics.begin(),
                                   css.diagnostics.begin(), css.diagnostics.end());
    doc->page_layouts = epub::fragment_pages(std::move(doc->layout), doc->vertical, doc->vertical_rtl,
                                             doc->width, doc->height);
    doc->pages = int(doc->page_layouts.size());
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
  for (const auto& fragment : doc->page_layouts[std::size_t(page)].fragments) {
    if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
    return jint(fragment.source_begin);
  }
  return -1;
}

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_pageForSource(JNIEnv*, jclass, jlong handle, jint source) {
  return page_for_source(from_doc(handle), source);
}

// Navigation entries as a flat, leveled list. Empty when the EPUB has no TOC.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_toc(JNIEnv* env, jclass, jlong handle) {
  try {
    const auto& entries = from_handle(handle)->book->toc();
    std::ostringstream out;
    out << '[';
    bool first = true;
    for (const auto& entry : entries) {
      if (!first) out << ',';
      first = false;
      out << "{\"label\":" << json_string(entry.label)
          << ",\"href\":" << json_string(entry.href)
          << ",\"fragment\":" << json_string(entry.fragment)
          << ",\"level\":" << entry.level << '}';
    }
    out << ']';
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("[]");
  }
}

// Resolves a document reference to {"path":..,"fragment":..}. Empty when the
// target is external or malformed, so the reader can ignore it.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_resolveLink(JNIEnv* env, jclass, jlong handle, jstring base,
                                           jstring href) {
  try {
    const std::string base_text = jstring_to_string(env, base);
    const std::string href_text = jstring_to_string(env, href);
    std::string path, fragment;
    if (!native_epub::split_reference(base_text, href_text, path, fragment)) return nullptr;
    std::ostringstream out;
    out << "{\"path\":" << json_string(path) << ",\"fragment\":" << json_string(fragment) << '}';
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception&) {
    return nullptr;
  }
}

// Page holding an element id (or legacy <a name>) in the open document.
JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_pageForId(JNIEnv* env, jclass, jlong handle, jstring id) {
  try {
    auto* doc = from_doc(handle);
    const auto key = jstring_to_string(env, id);
    auto it = doc->anchor_sources.find(key);
    if (it == doc->anchor_sources.end()) return -1;
    return page_for_source(doc, it->second);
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
    if (page < 0 || page >= doc->pages) return env->NewStringUTF("");
    const auto& slice = doc->page_layouts[std::size_t(page)];
    auto hit = epub::hit_test(slice.fragments, {x, y}, epub::ViewTransform{}, false);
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

// Caret (source offset) at a content-space point, for drag selection.
JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_caretAt(JNIEnv*, jclass, jlong handle, jint page, jfloat x,
                                       jfloat y) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return -1;
    const auto& slice = doc->page_layouts[std::size_t(page)];
    auto caret = epub::caret_test(slice.fragments, {x, y}, doc->vertical);
    if (!caret) return -1;
    return jint(caret->source);
  } catch (const std::exception&) {
    return -1;
  }
}

// Next/previous character start on a page for keyboard cursor movement.
// Fragments are in reading order, so this follows the writing mode without
// the caller knowing it. Returns -1 at the page ends.
JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_charStep(JNIEnv*, jclass, jlong handle, jint page, jint offset,
                                        jint delta) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return -1;
    const auto& fragments = doc->page_layouts[std::size_t(page)].fragments;
    jint result = -1;
    if (delta > 0) {
      for (const auto& f : fragments) {
        if (f.ruby || f.source_end <= f.source_begin) continue;
        if (jint(f.source_begin) > offset) { result = jint(f.source_begin); break; }
      }
    } else if (delta < 0) {
      for (const auto& f : fragments) {
        if (f.ruby || f.source_end <= f.source_begin) continue;
        if (jint(f.source_begin) < offset) result = jint(f.source_begin);
      }
    }
    return result;
  } catch (const std::exception&) {
    return -1;
  }
}

// Highlight/selection boxes for a source range on one page: x, y, w, h floats.
JNIEXPORT jfloatArray JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionRects(JNIEnv* env, jclass, jlong handle, jint page,
                                              jint begin, jint end) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return env->NewFloatArray(0);
    const auto& slice = doc->page_layouts[std::size_t(page)];
    const auto rects = epub::selection_rects(slice.fragments, std::size_t(std::max(0, int(begin))),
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
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_charRangeAt(JNIEnv*, jclass, jlong handle, jint page, jfloat x,
                                           jfloat y) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return -1;
    const auto& slice = doc->page_layouts[std::size_t(page)];
    auto caret = epub::caret_test(slice.fragments, {x, y}, doc->vertical);
    if (!caret) return -1;
    if (caret->fragment_index >= slice.fragments.size()) return -1;
    const auto& fragment = slice.fragments[caret->fragment_index];
    return (jlong(fragment.source_begin) << 32) | jlong(fragment.source_end);
  } catch (const std::exception&) {
    return -1;
  }
}

JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_textRange(JNIEnv* env, jclass, jlong handle, jint spine,
                                          jint begin, jint end) {
  try {
    const auto text = from_handle(handle)->book->text_range(
        spine, std::size_t(std::max(0, int(begin))), std::size_t(std::max(0, int(end))));
    return env->NewStringUTF(jni_safe_utf8(text.c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("");
  }
}

// Word or punctuation-delimited phrase around an offset, packed as begin/end.
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_wordRangeAt(JNIEnv*, jclass, jlong handle, jint spine,
                                            jint offset) {
  try {
    const auto range = from_handle(handle)->book->word_range(
        spine, std::size_t(std::max(0, int(offset))));
    if (range.second <= range.first) return -1;
    return (jlong(range.first) << 32) | jlong(range.second);
  } catch (const std::exception&) {
    return -1;
  }
}

// Word around a point, using the laid-out fragments themselves so the range
// always matches what is drawn. Returns (begin << 32) | end or -1.
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_wordAt(JNIEnv*, jclass, jlong handle, jint page, jfloat x,
                                       jfloat y, jint mode) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return -1;
    const auto& fragments = doc->page_layouts[std::size_t(page)].fragments;
    // Strict containment (WebView caretRangeFromPoint + rect check): taps in
    // empty space must not snap to the nearest character. Mode 0 = single
    // word (long-press start), mode 1 = forward phrase to the next sentence
    // delimiter (tap lookup, WebView reader.js parity).
    auto hit = epub::hit_test(fragments, {x, y}, {}, false);
    if (!hit) return -1;
    const auto usable = [&fragments](std::size_t index) {
      if (index >= fragments.size()) return false;
      const auto& fragment = fragments[index];
      if (fragment.ruby || fragment.source_end <= fragment.source_begin) return false;
      // Space clusters carry no text; treating them as breaks keeps a word from
      // swallowing the next one on the same line.
      if (fragment.text.empty()) return false;
      const unsigned char c = static_cast<unsigned char>(fragment.text.front());
      if (c < 0x80) {
        if (std::isspace(c)) return false;
        if (std::strchr(".,!?;:\"'()[]", char(c))) return false;
        return true;
      }
      static const char* marks[] = {"ã€‚", "ã€", "ï¼", "ï¼Ÿ", "ã€Œ", "ã€", "ã€Ž", "ã€",
                                    "â€¦", "â€•", "ï¼ˆ", "ï¼‰", "ã€€", "ï¼š", "ï¼›"};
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
    // Japanese word segmentation helpers: Han and Katakana form one group;
    // a hiragana run bridges two group runs (okurigana, e.g. 思い出す =
    // 思+い+出+す) unless the run is particle-only (はがをにのへともやでかよ
    // ね), in which case it separates words (猫が好き).
    const auto group_of = [](epub::CharClass c) {
      switch (c) {
        case epub::CharClass::Han:
        case epub::CharClass::Kata: return 1;
        case epub::CharClass::Hira: return 2;
        case epub::CharClass::Alnum: return 3;
        default: return 0;
      }
    };
    const auto contig = [&fragments](std::size_t a, std::size_t b) {
      return fragments[a].source_end == fragments[b].source_begin;
    };
    const auto run_is_particle = [&fragments](std::size_t a, std::size_t b) {
      static const char32_t kParticles[] = {0x306F, 0x304C, 0x3092, 0x306B, 0x306E,
                                            0x3078, 0x3068, 0x3082, 0x3084, 0x3067,
                                            0x304B, 0x3088, 0x306D};
      bool any = false;
      for (std::size_t i = a; i <= b; ++i) {
        const std::string& text = fragments[i].text;
        std::size_t p = 0;
        while (p < text.size()) {
          std::size_t len = 1;
          const char32_t cp = epub::decode_utf8_at(text, p, len);
          bool found = false;
          for (char32_t pc : kParticles) found = found || cp == pc;
          if (!found) return false;
          any = true;
          p += len;
        }
      }
      return any;
    };
    const auto run_cp_count = [&fragments](std::size_t a, std::size_t b) {
      std::size_t n = 0;
      for (std::size_t i = a; i <= b; ++i) {
        const std::string& text = fragments[i].text;
        std::size_t p = 0;
        while (p < text.size()) {
          std::size_t len = 1;
          epub::decode_utf8_at(text, p, len);
          ++n;
          p += len;
        }
      }
      return n;
    };
    const auto group_run_start = [&](std::size_t i) {
      const int g = group_of(frag_class(i));
      std::size_t s = i;
      while (s > 0 && usable(s - 1) && contig(s - 1, s) && group_of(frag_class(s - 1)) == g) --s;
      return s;
    };
    if (mode == 1) {
      // PHRASE: forward from the tapped character to the next sentence
      // delimiter within the same block (reader.js handleTap parity), with
      // the start expanded backward over okurigana bridges so a kanji+
      // hiragana+kanji word is looked up together wherever it is tapped.
      if (!usable(first)) return -1;
      std::size_t beginIdx = first;
      while (true) {
        std::size_t h = beginIdx;
        while (h > 0 && usable(h - 1) && contig(h - 1, h) &&
               frag_class(h - 1) == epub::CharClass::Hira) --h;
        if (h < beginIdx) {
          if (run_is_particle(h, beginIdx - 1)) break;
          if (h == 0 || group_of(frag_class(h - 1)) != 1) break;
          beginIdx = group_run_start(h - 1);
          continue;
        }
        if (frag_class(beginIdx) == epub::CharClass::Hira) {
          const std::size_t hs = group_run_start(beginIdx);
          std::size_t he = beginIdx;
          while (he + 1 < fragments.size() && usable(he + 1) && contig(he, he + 1) &&
                 frag_class(he + 1) == epub::CharClass::Hira) ++he;
          if (run_is_particle(hs, he)) break;
          if (hs == 0 || group_of(frag_class(hs - 1)) != 1) break;
          beginIdx = group_run_start(hs - 1);
          continue;
        }
        break;
      }
      const std::size_t begin = fragments[beginIdx].source_begin;
      std::size_t end = fragments[first].source_end;
      const int block = fragments[first].block;
      for (std::size_t i = first + 1; i < fragments.size(); ++i) {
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
    // WORD: expand over the tapped script group (Han/Kata together,
    // hiragana, or alphanumeric), bridging non-particle hiragana runs
    // between Han/Kata runs (okurigana) and including a short trailing
    // okurigana run. Particle-only hiragana separates words.
    if (!usable(first)) return -1;
    const epub::CharClass cls = frag_class(first);
    if (cls == epub::CharClass::Other) return -1;
    const int g0 = group_of(cls);
    if (g0 == 0) return -1;
    std::size_t lo = first, hi = first;
    while (lo > 0 && usable(lo - 1) && contig(lo - 1, lo) &&
           group_of(frag_class(lo - 1)) == g0) {
      --lo;
    }
    while (hi + 1 < fragments.size() && usable(hi + 1) && contig(hi, hi + 1) &&
           group_of(frag_class(hi + 1)) == g0) {
      ++hi;
    }
    if (g0 == 1 || g0 == 2) {
      // Forward bridges.
      while (true) {
        const std::size_t j = hi + 1;
        if (j >= fragments.size() || !usable(j) || !contig(hi, j) ||
            frag_class(j) != epub::CharClass::Hira) break;
        std::size_t k = j;
        while (k + 1 < fragments.size() && usable(k + 1) && contig(k, k + 1) &&
               frag_class(k + 1) == epub::CharClass::Hira) ++k;
        if (run_is_particle(j, k)) break;
        if (k + 1 < fragments.size() && usable(k + 1) && contig(k, k + 1) &&
            group_of(frag_class(k + 1)) == 1) {
          std::size_t m = k + 1;
          while (m + 1 < fragments.size() && usable(m + 1) && contig(m, m + 1) &&
                 group_of(frag_class(m + 1)) == 1) ++m;
          hi = m;
          continue;
        }
        if (run_cp_count(j, k) <= 4) hi = k;
        break;
      }
      // Backward bridges.
      while (true) {
        if (lo == 0) break;
        const std::size_t j = lo - 1;
        if (!usable(j) || !contig(j, lo) || frag_class(j) != epub::CharClass::Hira) break;
        std::size_t k = j;
        while (k > 0 && usable(k - 1) && contig(k - 1, k) &&
               frag_class(k - 1) == epub::CharClass::Hira) --k;
        if (run_is_particle(k, j)) break;
        if (k > 0 && usable(k - 1) && contig(k - 1, k) &&
            group_of(frag_class(k - 1)) == 1) {
          lo = group_run_start(k - 1);
          continue;
        }
        break;
      }
    }
    return (jlong(fragments[lo].source_begin) << 32) | jlong(fragments[hi].source_end);
  } catch (const std::exception&) {
    return -1;
  }
}

// Text of the fragments covering a source range on one page.
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionText(JNIEnv* env, jclass, jlong handle, jint page,
                                               jint begin, jint end) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return env->NewStringUTF("");
    std::string text;
    std::size_t last_end = 0;
    bool first_fragment = true;
    for (const auto& fragment : doc->page_layouts[std::size_t(page)].fragments) {
      if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
      if (fragment.source_end <= begin || fragment.source_begin >= end) continue;
      if (!first_fragment && fragment.source_begin > last_end) text.push_back(' ');
      text += fragment.text;
      last_end = fragment.source_end;
      first_fragment = false;
    }
    return env->NewStringUTF(jni_safe_utf8(text.c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("");
  }
}

// Maps a dictionary-matched subrange of a selection's text back to source
// byte offsets. startOffset is in UTF-16 units and charCount in code points
// (the units the lookup layer reports via String.indexOf/codePointCount);
// the selection text is rebuilt exactly as selectionText builds it
// (synthetic space at source gaps), one entry per code point.
JNIEXPORT jlong JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionTrim(JNIEnv*, jclass, jlong handle, jint page,
                                                  jint begin, jint end, jint startOffset,
                                                  jint charCount) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages || end <= begin || charCount <= 0 || startOffset < 0)
      return -1;
    struct Entry { std::size_t src_begin; std::size_t src_end; int utf16_units; };
    std::vector<Entry> entries;
    const auto& fragments = doc->page_layouts[std::size_t(page)].fragments;
    std::size_t last_end = 0;
    bool first_fragment = true;
    for (const auto& fragment : fragments) {
      if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
      if (fragment.source_end <= std::size_t(begin) || fragment.source_begin >= std::size_t(end))
        continue;
      if (!first_fragment && fragment.source_begin > last_end) {
        // Synthetic gap space in the selection text; zero-width in source.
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
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_selectionInfo(JNIEnv* env, jclass, jlong handle, jint page,
                                              jint begin, jint end) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return env->NewStringUTF("{\"text\":\"\",\"rects\":[]}");
    const auto& slice = doc->page_layouts[std::size_t(page)];
    const auto rects = epub::selection_rects(slice.fragments, std::size_t(std::max(0, int(begin))),
                                             std::size_t(std::max(0, int(end))), doc->vertical);
    // Read the text from the fragments the boxes actually cover. Source offsets
    // can name more than one cluster after a relayout; the boxes cannot.
    const auto covered = [&rects](const epub::Rect& bounds) {
      const epub::Point centre{bounds.x + bounds.width * 0.5, bounds.y + bounds.height * 0.5};
      for (const auto& rect : rects) {
        if (rect.contains(centre)) return true;
        const bool overlaps = bounds.x < rect.x + rect.width && bounds.x + bounds.width > rect.x &&
                              bounds.y < rect.y + rect.height && bounds.y + bounds.height > rect.y;
        if (overlaps) return true;
      }
      return false;
    };
    std::string text;
    std::size_t last_end = 0;
    bool first_fragment = true;
    for (const auto& fragment : slice.fragments) {
      if (fragment.ruby || fragment.source_end <= fragment.source_begin) continue;
      if (!covered(fragment.bounds)) continue;
      // Space clusters carry no text of their own; the gap in the source range
      // is what separates words.
      if (!first_fragment && fragment.source_begin > last_end) text.push_back(' ');
      text += fragment.text;
      last_end = fragment.source_end;
      first_fragment = false;
    }
    std::ostringstream out;
    out << "{\"text\":" << json_string(text) << ",\"rects\":[";
    bool first = true;
    for (const auto& rect : rects) {
      if (!first) out << ',';
      first = false;
      out << '[' << rect.x << ',' << rect.y << ',' << rect.width << ',' << rect.height << ']';
    }
    out << "]}";
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("{\"text\":\"\",\"rects\":[]}");
  }
}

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
    if (page < 0 || page >= doc->pages || end <= begin)
      return env->NewFloatArray(0);
    const auto& fragments = doc->page_layouts[std::size_t(page)].fragments;
    const epub::Fragment* first = nullptr;
    const epub::Fragment* last = nullptr;
    for (const auto& f : fragments) {
      if (f.ruby || f.source_end <= f.source_begin) continue;
      if (f.source_end <= std::size_t(begin) || f.source_begin >= std::size_t(end)) continue;
      if (!first) first = &f;
      last = &f;
    }
    if (!first || !last) return env->NewFloatArray(0);
    auto result = env->NewFloatArray(8);
    if (!result) return nullptr;
    const jfloat values[8] = {
        jfloat(first->bounds.x), jfloat(first->bounds.y),
        jfloat(first->bounds.width), jfloat(first->bounds.height),
        jfloat(last->bounds.x), jfloat(last->bounds.y),
        jfloat(last->bounds.width), jfloat(last->bounds.height),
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
    if (page < 0 || page >= doc->pages || end <= begin)
      return env->NewStringUTF(jni_safe_utf8(std::string("{\"word\":\"\",\"sentence\":\"\",\"rects\":[]}").c_str()).c_str());
    const auto& slice = doc->page_layouts[std::size_t(page)];
    const auto& fragments = slice.fragments;

    // Visible fragments on this page, in reading order, with joined text.
    std::string joined;
    std::vector<std::size_t> starts;  // joined offset of each fragment
    std::vector<std::size_t> ends;
    std::vector<const epub::Fragment*> vis;
    for (const auto& f : fragments) {
      if (f.ruby || f.source_end <= f.source_begin) continue;
      if (!vis.empty() && f.source_begin > vis.back()->source_end) {
        joined.push_back(' ');
      }
      starts.push_back(joined.size());
      joined += f.text;
      ends.push_back(joined.size());
      vis.push_back(&f);
    }
    if (vis.empty())
      return env->NewStringUTF(jni_safe_utf8(std::string("{\"word\":\"\",\"sentence\":\"\",\"rects\":[]}").c_str()).c_str());

    // Sentence bounds around begin..end in joined-text space.
    const auto boundary = [](const std::string& v, std::size_t idx) {
      static const char* marks[] = {"ã€‚", "ã€", "ï¼", "ï¼Ÿ", "!", "?", "\n", "."};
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
    s_end = s_begin;
    for (std::size_t i = 0; i < vis.size(); ++i) {
      if (vis[i]->source_begin < std::size_t(end)) s_end = ends[i];
    }
    // Expand to sentence delimiters (bounded, matching the old 240 limit).
    const std::size_t limit = 240;
    while (s_begin > 0 && s_end - s_begin < limit && !boundary(joined, s_begin - 1)) --s_begin;
    while (s_end < joined.size() && s_end - s_begin < limit && !boundary(joined, s_end)) ++s_end;
    if (s_end < joined.size()) ++s_end;  // keep the sentence mark (single byte marks only below)
    while (s_begin < s_end && joined[s_begin] == ' ') ++s_begin;
    while (s_end > s_begin && joined[s_end - 1] == ' ') --s_end;
    // Snap mid-character cuts (marks above are multi-byte for CJK).
    while (s_begin < s_end && (static_cast<unsigned char>(joined[s_begin]) & 0xc0) == 0x80) ++s_begin;
    while (s_end > s_begin && (static_cast<unsigned char>(joined[s_end - 1]) & 0xc0) == 0x80) --s_end;

    std::string word;
    {
      std::size_t last_end = 0;
      bool first_frag = true;
      for (const auto& f : fragments) {
        if (f.ruby || f.source_end <= f.source_begin) continue;
        if (f.source_end <= std::size_t(begin) || f.source_begin >= std::size_t(end)) continue;
        if (!first_frag && f.source_begin > last_end) word.push_back(' ');
        word += f.text;
        last_end = f.source_end;
        first_frag = false;
      }
    }
    const std::string sentence = joined.substr(s_begin, s_end - s_begin);

    const auto rects = epub::selection_rects(fragments, std::size_t(std::max(0, int(begin))),
                                             std::size_t(std::max(0, int(end))), doc->vertical);
    std::ostringstream out;
    out << "{\"word\":" << json_string(word)
        << ",\"sentence\":" << json_string(sentence) << ",\"rects\":[";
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
JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_dumpFragments(JNIEnv* env, jclass, jlong handle, jint page,
                                              jint limit) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) return env->NewStringUTF("[]");
    std::ostringstream out;
    out << '[';
    bool first = true;
    int count = 0;
    for (const auto& fragment : doc->page_layouts[std::size_t(page)].fragments) {
      if (fragment.ruby) continue;
      if (count++ >= limit) break;
      if (!first) out << ',';
      first = false;
      out << "{\"t\":" << json_string(fragment.text)
          << ",\"s\":" << fragment.source_begin << ",\"e\":" << fragment.source_end
          << ",\"y\":" << fragment.bounds.y << '}';
    }
    out << ']';
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception&) {
    return env->NewStringUTF("[]");
  }
}

JNIEXPORT jboolean JNICALL
Java_chimahon_nativeepub_NativeEpub_isVertical(JNIEnv*, jclass, jlong handle) {
  return from_doc(handle)->vertical ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_chimahon_nativeepub_NativeEpub_isVerticalRtl(JNIEnv*, jclass, jlong handle) {
  return from_doc(handle)->vertical_rtl ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_chimahon_nativeepub_NativeEpub_renderPageInto(JNIEnv* env, jclass, jlong handle, jint page,
                                                   jobject out_buffer) {
  try {
    const auto started = std::chrono::steady_clock::now();
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) throw std::runtime_error("page index out of range");
    const auto& slice = doc->page_layouts[std::size_t(page)];
    if (!doc->canvas)
      doc->canvas = std::make_unique<epub::Canvas>(doc->width, doc->height, doc->background);
    epub::Canvas& canvas = *doc->canvas;
    canvas.clear(doc->background);
    for (const auto& box : slice.boxes) canvas.fill_rect(box.rect, box.color);
    for (const auto& image : slice.images) {
      auto it = doc->images.find(image.resource);
      if (it == doc->images.end()) {
        try {
          it = doc->images.emplace(image.resource,
                                   epub::decode_image(doc->book->read_resource(image.resource))).first;
        } catch (...) {
          continue;
        }
      }
      canvas.draw_image(it->second, image.bounds);
    }
    std::size_t glyph_count = 0;
    for (const auto& fragment : slice.fragments) {
      auto& face = doc->lookup(fragment.font_size, fragment.bold, fragment.italic);
      for (const auto& glyph : fragment.glyphs) {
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
        "native page %d: %zu fragments, %zu glyphs, %zu masks, draw=%lldms copy=%lldms",
        int(page), slice.fragments.size(), glyph_count,
        doc->fonts ? doc->fonts->maskCount() : 0,
        static_cast<long long>(draw_ms), static_cast<long long>(copy_ms));
    return jint(canvas.rgba.size());
  } catch (const std::exception& error) {
    throw_java(env, error);
    return -1;
  }
}

JNIEXPORT jstring JNICALL
Java_chimahon_nativeepub_NativeEpub_hit(JNIEnv* env, jclass, jlong handle, jint page,
                                   jfloat x, jfloat y, jboolean nearest) {
  try {
    auto* doc = from_doc(handle);
    if (page < 0 || page >= doc->pages) throw std::runtime_error("page index out of range");
    const auto& slice = doc->page_layouts[std::size_t(page)];
    auto hit = epub::hit_test(slice.fragments, {x, y}, epub::ViewTransform{}, nearest);
    std::ostringstream out;
    out << "{\"hit\":" << (hit ? "true" : "false");
    if (hit) {
      const auto& fragment = slice.fragments[hit->fragment_index];
      out << ",\"source_begin\":" << hit->source_begin
          << ",\"source_end\":" << hit->source_end
          << ",\"text\":" << json_string(fragment.text)
          << ",\"href\":" << json_string(hit->href)
          << ",\"writing\":" << json_string(fragment.writing == epub::Writing::horizontal
                                                ? "horizontal" : "vertical");
    }
    out << "}";
    return env->NewStringUTF(jni_safe_utf8(out.str().c_str()).c_str());
  } catch (const std::exception& error) {
    throw_java(env, error);
    return nullptr;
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
    if (page < 0 || page >= doc->pages) return env->NewStringUTF("{}");
    for (const auto& image : doc->page_layouts[std::size_t(page)].images) {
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
