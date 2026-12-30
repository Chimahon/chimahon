#pragma once
#include <cstddef>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace epub {
enum class WritingMode { horizontal_tb, vertical_rl, vertical_lr };
struct ComputedStyle {
  WritingMode writing{WritingMode::horizontal_tb};
  double font_size{16};
  double margin_top{0}, margin_right{0}, margin_bottom{0}, margin_left{0};
  bool margin_left_percent{false}, margin_right_percent{false};
  double padding_top{0}, padding_right{0}, padding_bottom{0}, padding_left{0};
  double line_height{0};
  double text_indent{0};
  // Specified border widths; walk() zeroes a side whose style is none/hidden,
  // which is the used width CSS requires.
  double border_left{0}, border_right{0}, border_top{0}, border_bottom{0};
  int border_left_style{0}, border_right_style{0}, border_top_style{0}, border_bottom_style{0}; // 0 none/hidden, 1 visible
  std::uint32_t border_left_color{0x000000ffu}, border_right_color{0x000000ffu},
                border_top_color{0x000000ffu}, border_bottom_color{0x000000ffu};
  bool border_left_color_current{}, border_right_color_current{},
       border_top_color_current{}, border_bottom_color_current{};
  int white_space{0}; // 0 normal, 1 pre, 2 pre-wrap, 3 nowrap, 4 pre-line
  bool max_content{false};
  bool ruby_overhang_spaces{false};
  int ruby_align{0}; // 0 center, 1 start, 2 end, 3 space-between, 4 space-around
  std::uint32_t color{0x000000ffu};
  bool color_set{false};
  int font_weight{400};
  bool italic{false};
  double width{-1}, height{-1};
  bool width_percent{false}, height_percent{false};
  double max_width{-1}, max_height{-1};
  bool max_width_percent{false}, max_height_percent{false};
  double letter_spacing{0}, word_spacing{0};
  int text_align{0}; // physical: 0 left, 1 center, 2 right, 3 justify (start/end resolved at used time)
  bool text_align_set{false}; // false => CSS initial `start` (left in LTR, right in RTL)
  int direction{0}; // 0 ltr, 1 rtl (inherited; from CSS direction or the dir attribute)
  int text_decoration{0}; // 1 underline, 2 overline, 4 line-through
  int text_transform{0}; // 0 none, 1 uppercase, 2 lowercase, 3 capitalize
  int vertical_align{0}; // 0 baseline, 1 super, 2 sub, 3 top, 4 middle, 5 text-bottom, 6 bottom
  int emphasis_style{0}; // 0 none, 1 dot, 2 circle, 3 sesame
  std::uint32_t emphasis_color{0x000000ffu};
  bool emphasis_color_set{false};
  int display_mode{0}; // 0 auto, 1 none, 2 block, 3 inline, 4 inline-block
  bool display{true};
  int break_before{0}; // 0 auto, 1 avoid, 2 page/always, 3 column
  int break_after{0};
  int break_inside{0}; // 0 auto, 1 avoid
  int orphans{2};
  int widows{2};
  int line_break{0}; // 0 normal/auto, 1 strict, 2 loose, 3 anywhere
  int text_combine_upright{0}; // 0 none, 1 all/digits
  int word_break{0}; // 0 normal, 1 break-all, 2 keep-all
  int overflow_wrap{0}; // 0 normal, 1 break-word/anywhere
  int hyphens{0}; // 0 normal/manual, 1 none, 2 auto
  std::uint32_t background_color{0}; // 0 = unset/transparent
  std::uint32_t background_gradient_color{0};
  double background_gradient_stop{0}; // bottom fraction [0..1] for to-top linear-gradient highlights
  double border_radius{0};
  int float_mode{0}; // 0 none, 1 left, 2 right
  int clear_mode{0}; // 0 none, 1 left, 2 right, 3 both
  std::string font_family;
};

struct Node {
  enum class Kind { element, text } kind{Kind::element};
  std::string tag, text;
  std::map<std::string, std::string, std::less<>> attrs;
  std::size_t source_begin{}, source_end{}; // original UTF-8 byte offsets
  std::vector<std::size_t> text_source_map; // empty when identity (source_begin + i)
  ComputedStyle computed_style{};
  bool has_computed_style{false};
  Node* parent{};
  std::vector<std::unique_ptr<Node>> children;
  std::string attr(std::string_view key) const;
  std::string_view attr_view(std::string_view key) const;
};
struct Document { std::unique_ptr<Node> root; std::vector<std::string> diagnostics; };
Document parse_xhtml(std::string_view source);
}
