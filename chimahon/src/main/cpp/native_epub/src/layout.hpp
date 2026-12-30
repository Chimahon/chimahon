#pragma once
#include "geometry.hpp"
#include "style.hpp"
#include "xhtml.hpp"
#include <functional>
#include <string>
namespace epub::text { class FontFace; }
namespace epub {
struct Box {
  Rect rect;
  int block{};
  std::uint32_t color{0x000000ffu};
  double radius{0};
  std::size_t frag_begin{0};
  std::size_t frag_end{0};
};
struct ImagePlacement {
  Rect bounds;
  std::string resource;
  std::string href;
  int block{};
  bool is_inline{false};
};
struct Anchor { std::string id; Point point; };
struct BlockInfo {
  int id{};
  int break_before{}; // 0 auto, 1 avoid, 2 page, 3 column
  int break_after{};
  int break_inside{}; // 0 auto, 1 avoid
  int orphans{2};
  int widows{2};
  int text_align{}; // 0 start, 1 center, 2 right, 3 justify
  double limit{-1}; // absolute inline-axis end for width/max-width blocks, -1 = page
  double origin{};  // absolute inline-axis start (before first-line indent)
  int direction{};  // 0 ltr, 1 rtl
};
struct LayoutResult {
  std::vector<Fragment> fragments;
  std::vector<Box> boxes;
  std::vector<ImagePlacement> images;
  std::vector<Anchor> anchors;
  std::vector<std::string> diagnostics;
  std::vector<BlockInfo> blocks;
};
LayoutResult layout_document(const Node& root, double viewport_width, double viewport_height);

// Writing mode of the principal block (body when present). CSS may set
// writing-mode on body rather than html, so the root style alone is not enough
// to decide the pagination axis.
const Node* find_principal_body(const Node& node);
WritingMode principal_writing_mode(const Node& root);
using FontLookup = std::function<text::FontFace&(double pixel_size, bool bold, bool italic)>;
using FamilyFontLookup = std::function<text::FontFace&(const std::string& family, double pixel_size, bool bold, bool italic)>;
// Resolves a missing glyph cluster (primary font returned glyph id 0) to a
// platform fallback face and its 1-based slot id. Returning {nullptr, 0} keeps
// the primary face's missing glyph.
using FallbackFontLookup = std::function<std::pair<text::FontFace*, std::uint16_t>(
    std::string_view cluster_utf8, double pixel_size, bool bold, bool italic)>;
using ResourceResolver = std::function<std::string(const std::string& href)>;
using ImageSizeLookup = std::function<bool(const std::string& resource, int& width, int& height)>;
// Shapes all visible text with the supplied real font faces and returns cluster geometry
// that is also consumed by raster drawing and hit testing.
LayoutResult layout_shaped_document(const Node& root, double viewport_width,
                                    double viewport_height, const FontLookup& font_for_size,
                                    const ResourceResolver& resolve_resource = {},
                                    const ImageSizeLookup& image_size = {},
                                    double page_width = 0, double page_height = 0,
                                    double font_scale = 1.0, std::uint32_t text_color = 0,
                                    bool snap_pages = false,
                                    const FamilyFontLookup& font_for_family = {},
                                    double css_px_scale = 0.0,
                                    const FallbackFontLookup& fallback_font = {},
                                    bool has_text_color = false);

// Splits a continuous shaped flow into page/column fragmentainers without
// cutting a line box (horizontal) or a column (vertical). The returned pages
// hold page-local coordinates and are ordered in reading order.
std::vector<LayoutResult> fragment_pages(LayoutResult flow, bool vertical, bool rtl,
                                         double page_width, double page_height);

// Slices an unbroken shaped flow into fixed-size viewport tiles for continuous
// scrolling without inserting page breaks before blocks or illustrations.
std::vector<LayoutResult> tile_continuous(LayoutResult flow, bool vertical, bool rtl,
                                          double page_width, double page_height);
}
