#include "style.hpp"
#include <algorithm>
#include <array>
#include <cctype>
#include <charconv>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <string_view>
#include <tuple>
#include <unordered_map>

namespace epub {
namespace {

enum class PropId : std::uint8_t {
  WritingMode = 0,
  FontSize,
  Direction,
  MarginTop,
  MarginRight,
  MarginBottom,
  MarginLeft,
  MarginInlineStart,
  MarginInlineEnd,
  MarginBlockStart,
  MarginBlockEnd,
  PaddingTop,
  PaddingRight,
  PaddingBottom,
  PaddingLeft,
  PaddingInlineStart,
  PaddingInlineEnd,
  PaddingBlockStart,
  PaddingBlockEnd,
  WhiteSpace,
  LineHeight,
  TextIndent,
  RubyOverhang,
  RubyAlign,
  Width,
  Height,
  MaxWidth,
  MaxHeight,
  BorderLeftWidth,
  BorderRightWidth,
  BorderTopWidth,
  BorderBottomWidth,
  BorderLeftStyle,
  BorderRightStyle,
  BorderTopStyle,
  BorderBottomStyle,
  BorderLeftColor,
  BorderRightColor,
  BorderTopColor,
  BorderBottomColor,
  Color,
  LetterSpacing,
  WordSpacing,
  TextAlign,
  TextDecoration,
  TextTransform,
  VerticalAlign,
  EmphasisStyle,
  EmphasisColor,
  FontWeight,
  FontStyle,
  Display,
  BreakBefore,
  BreakAfter,
  BreakInside,
  Orphans,
  Widows,
  LineBreak,
  TextCombineUpright,
  WordBreak,
  OverflowWrap,
  Hyphens,
  BackgroundColor,
  Background,
  BorderRadius,
  Float,
  Clear,
  FontFamily,
  Position,
  Count,
  Unknown = 255
};

constexpr std::size_t kPropCount = static_cast<std::size_t>(PropId::Count);

struct ParsedDecl {
  PropId prop{PropId::Unknown};
  std::string value;
  bool important{};
};

struct Rule {
  std::vector<ParsedDecl> declarations;
  int ids{}, classes{}, tags{}, order{};
  std::vector<std::string> parts;
  std::vector<char> combs;
};

struct TransparentStringHash {
  using is_transparent = void;
  std::size_t operator()(std::string_view sv) const noexcept {
    return std::hash<std::string_view>{}(sv);
  }
  std::size_t operator()(const std::string& s) const noexcept {
    return std::hash<std::string_view>{}(s);
  }
};

struct TransparentStringEq {
  using is_transparent = void;
  bool operator()(std::string_view a, std::string_view b) const noexcept {
    return a == b;
  }
};

using BucketMap = std::unordered_map<std::string, std::vector<std::size_t>,
                                     TransparentStringHash, TransparentStringEq>;

struct RuleIndex {
  BucketMap by_tag, by_class, by_id;
  std::vector<std::size_t> universal;
  bool has_structural_pseudo{false};
};

struct SiblingCtx {
  const Node* node{};
  int pos{};
  int count{};
  int type_pos{};
  int type_count{};
};

inline bool is_ascii_space(char c) {
  return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f';
}

inline std::string_view trim_view(std::string_view v) {
  while (!v.empty() && is_ascii_space(v.front())) v.remove_prefix(1);
  while (!v.empty() && is_ascii_space(v.back())) v.remove_suffix(1);
  return v;
}

std::string trim(std::string_view s) { return std::string(trim_view(s)); }

std::string lower(std::string_view s) {
  std::string out(s);
  for (char& c : out) c = char(std::tolower(static_cast<unsigned char>(c)));
  return out;
}

inline bool iequals(std::string_view a, std::string_view b) {
  if (a.size() != b.size()) return false;
  for (std::size_t i = 0; i < a.size(); ++i) {
    if (std::tolower(static_cast<unsigned char>(a[i])) !=
        std::tolower(static_cast<unsigned char>(b[i]))) return false;
  }
  return true;
}

inline bool istarts_with(std::string_view s, std::string_view prefix) {
  if (s.size() < prefix.size()) return false;
  return iequals(s.substr(0, prefix.size()), prefix);
}

inline bool icontains(std::string_view haystack, std::string_view needle) {
  if (needle.empty()) return true;
  if (haystack.size() < needle.size()) return false;
  for (std::size_t i = 0; i + needle.size() <= haystack.size(); ++i) {
    if (iequals(haystack.substr(i, needle.size()), needle)) return true;
  }
  return false;
}

PropId map_longhand_prop(std::string_view k) {
  if (k == "writing-mode" || k == "-epub-writing-mode" || k == "-webkit-writing-mode") return PropId::WritingMode;
  if (k == "font-size") return PropId::FontSize;
  if (k == "direction") return PropId::Direction;
  if (k == "margin-top") return PropId::MarginTop;
  if (k == "margin-right") return PropId::MarginRight;
  if (k == "margin-bottom") return PropId::MarginBottom;
  if (k == "margin-left") return PropId::MarginLeft;
  if (k == "margin-inline-start") return PropId::MarginInlineStart;
  if (k == "margin-inline-end") return PropId::MarginInlineEnd;
  if (k == "margin-block-start") return PropId::MarginBlockStart;
  if (k == "margin-block-end") return PropId::MarginBlockEnd;
  if (k == "padding-top") return PropId::PaddingTop;
  if (k == "padding-right") return PropId::PaddingRight;
  if (k == "padding-bottom") return PropId::PaddingBottom;
  if (k == "padding-left") return PropId::PaddingLeft;
  if (k == "padding-inline-start") return PropId::PaddingInlineStart;
  if (k == "padding-inline-end") return PropId::PaddingInlineEnd;
  if (k == "padding-block-start") return PropId::PaddingBlockStart;
  if (k == "padding-block-end") return PropId::PaddingBlockEnd;
  if (k == "white-space" || k == "-epub-white-space") return PropId::WhiteSpace;
  if (k == "line-height") return PropId::LineHeight;
  if (k == "text-indent") return PropId::TextIndent;
  if (k == "ruby-overhang") return PropId::RubyOverhang;
  if (k == "ruby-align") return PropId::RubyAlign;
  if (k == "width") return PropId::Width;
  if (k == "height") return PropId::Height;
  if (k == "max-width") return PropId::MaxWidth;
  if (k == "max-height") return PropId::MaxHeight;
  if (k == "border-left-width") return PropId::BorderLeftWidth;
  if (k == "border-right-width") return PropId::BorderRightWidth;
  if (k == "border-top-width") return PropId::BorderTopWidth;
  if (k == "border-bottom-width") return PropId::BorderBottomWidth;
  if (k == "border-left-style") return PropId::BorderLeftStyle;
  if (k == "border-right-style") return PropId::BorderRightStyle;
  if (k == "border-top-style") return PropId::BorderTopStyle;
  if (k == "border-bottom-style") return PropId::BorderBottomStyle;
  if (k == "border-left-color") return PropId::BorderLeftColor;
  if (k == "border-right-color") return PropId::BorderRightColor;
  if (k == "border-top-color") return PropId::BorderTopColor;
  if (k == "border-bottom-color") return PropId::BorderBottomColor;
  if (k == "color") return PropId::Color;
  if (k == "letter-spacing") return PropId::LetterSpacing;
  if (k == "word-spacing") return PropId::WordSpacing;
  if (k == "text-align") return PropId::TextAlign;
  if (k == "text-decoration" || k == "text-decoration-line") return PropId::TextDecoration;
  if (k == "text-transform") return PropId::TextTransform;
  if (k == "vertical-align") return PropId::VerticalAlign;
  if (k == "text-emphasis-style" || k == "-webkit-text-emphasis-style" || k == "-epub-text-emphasis-style") return PropId::EmphasisStyle;
  if (k == "text-emphasis-color" || k == "-webkit-text-emphasis-color" || k == "-epub-text-emphasis-color") return PropId::EmphasisColor;
  if (k == "font-weight") return PropId::FontWeight;
  if (k == "font-style") return PropId::FontStyle;
  if (k == "display") return PropId::Display;
  if (k == "break-before" || k == "page-break-before") return PropId::BreakBefore;
  if (k == "break-after" || k == "page-break-after") return PropId::BreakAfter;
  if (k == "break-inside" || k == "page-break-inside" || k == "-webkit-column-break-inside") return PropId::BreakInside;
  if (k == "orphans") return PropId::Orphans;
  if (k == "widows") return PropId::Widows;
  if (k == "line-break" || k == "-epub-line-break" || k == "-webkit-line-break") return PropId::LineBreak;
  if (k == "text-combine-upright" || k == "-epub-text-combine" || k == "-epub-text-combine-upright" ||
      k == "-webkit-text-combine" || k == "-webkit-text-combine-upright") return PropId::TextCombineUpright;
  if (k == "word-break" || k == "-epub-word-break" || k == "-webkit-word-break") return PropId::WordBreak;
  if (k == "overflow-wrap" || k == "word-wrap") return PropId::OverflowWrap;
  if (k == "hyphens" || k == "-epub-hyphens" || k == "-webkit-hyphens" || k == "-moz-hyphens") return PropId::Hyphens;
  if (k == "background-color") return PropId::BackgroundColor;
  if (k == "background") return PropId::Background;
  if (k == "border-radius" || k == "-webkit-border-radius") return PropId::BorderRadius;
  if (k == "float") return PropId::Float;
  if (k == "clear") return PropId::Clear;
  if (k == "font-family") return PropId::FontFamily;
  if (k == "position") return PropId::Position;
  return PropId::Unknown;
}

bool is_known_css_property(std::string_view k) {
  if (map_longhand_prop(k) != PropId::Unknown) return true;
  if (k == "margin" || k == "padding" || k == "border" ||
      k == "border-left" || k == "border-right" || k == "border-top" || k == "border-bottom" ||
      k == "border-color" || k == "border-style" || k == "border-width" ||
      k == "overflow" || k == "tab-size" || k == "text-spacing-trim") return true;
  if (k.size() >= 7 && (k.compare(0, 7, "padding") == 0 || k.compare(0, 7, "border-") == 0 || k.compare(0, 7, "margin-") == 0)) return true;
  return false;
}

// Split a declaration value on top-level whitespace (parenthesised groups
// such as rgb(...) or calc(...) stay together).
std::vector<std::string_view> split_tokens_view(std::string_view v) {
  std::vector<std::string_view> out;
  std::size_t start = std::string_view::npos;
  int depth = 0;
  for (std::size_t i = 0; i < v.size(); ++i) {
    const char ch = v[i];
    if (ch == '(') ++depth;
    else if (ch == ')' && depth > 0) --depth;
    if (depth == 0 && is_ascii_space(ch)) {
      if (start != std::string_view::npos) {
        out.push_back(v.substr(start, i - start));
        start = std::string_view::npos;
      }
      continue;
    }
    if (start == std::string_view::npos) start = i;
  }
  if (start != std::string_view::npos) out.push_back(v.substr(start));
  return out;
}

std::array<std::string_view, 4> expand4_view(const std::vector<std::string_view>& t, int& count) {
  if (t.size() == 1) { count = 4; return {t[0], t[0], t[0], t[0]}; }
  if (t.size() == 2) { count = 4; return {t[0], t[1], t[0], t[1]}; }
  if (t.size() == 3) { count = 4; return {t[0], t[1], t[2], t[1]}; }
  if (t.size() == 4) { count = 4; return {t[0], t[1], t[2], t[3]}; }
  count = 0;
  return {};
}

bool is_border_style_token(std::string_view t) {
  return t == "none" || t == "hidden" || t == "dotted" || t == "dashed" || t == "solid" || t == "double" ||
         t == "groove" || t == "ridge" || t == "inset" || t == "outset";
}

bool is_border_width_token(std::string_view t) {
  if (t == "thin" || t == "medium" || t == "thick") return true;
  const unsigned char c = t.empty() ? 0 : static_cast<unsigned char>(t[0]);
  return (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '+';
}

void parse_border_shorthand(std::string_view v, std::string& width, std::string& style, std::string& color) {
  width = "medium";
  style = "none";
  color = "currentcolor";
  std::vector<std::string> rest;
  for (const auto raw : split_tokens_view(v)) {
    const std::string t = lower(trim_view(raw));
    if (is_border_style_token(t)) style = t;
    else if (is_border_width_token(t)) width = t;
    else rest.push_back(t);
  }
  if (!rest.empty()) {
    color = rest[0];
    for (std::size_t i = 1; i < rest.size(); ++i) {
      color.push_back(' ');
      color += rest[i];
    }
  }
}

template <typename Emit>
void expand_declaration(std::string_view key, std::string_view value, bool important, Emit&& emit) {
  if (key == "margin" || key == "padding") {
    const auto toks = split_tokens_view(value);
    int n = 0;
    const auto vals = expand4_view(toks, n);
    if (n == 4) {
      static constexpr PropId mprops[4] = {PropId::MarginTop, PropId::MarginRight, PropId::MarginBottom, PropId::MarginLeft};
      static constexpr PropId pprops[4] = {PropId::PaddingTop, PropId::PaddingRight, PropId::PaddingBottom, PropId::PaddingLeft};
      const auto* props = key[0] == 'm' ? mprops : pprops;
      for (int i = 0; i < 4; ++i) emit(props[i], vals[std::size_t(i)], important);
    }
    return;
  }
  if (key == "border-width" || key == "border-style" || key == "border-color") {
    const auto toks = split_tokens_view(value);
    int n = 0;
    const auto vals = expand4_view(toks, n);
    if (n == 4) {
      static constexpr PropId wprops[4] = {PropId::BorderTopWidth, PropId::BorderRightWidth, PropId::BorderBottomWidth, PropId::BorderLeftWidth};
      static constexpr PropId sprops[4] = {PropId::BorderTopStyle, PropId::BorderRightStyle, PropId::BorderBottomStyle, PropId::BorderLeftStyle};
      static constexpr PropId cprops[4] = {PropId::BorderTopColor, PropId::BorderRightColor, PropId::BorderBottomColor, PropId::BorderLeftColor};
      const auto* props = key[7] == 'w' ? wprops : key[7] == 's' ? sprops : cprops;
      for (int i = 0; i < 4; ++i) emit(props[i], vals[std::size_t(i)], important);
    }
    return;
  }
  if (key == "border" || key == "border-top" || key == "border-right" ||
      key == "border-bottom" || key == "border-left") {
    std::string w, st, col;
    parse_border_shorthand(value, w, st, col);
    auto emit_side = [&](int side) {
      static constexpr PropId wprops[4] = {PropId::BorderTopWidth, PropId::BorderRightWidth, PropId::BorderBottomWidth, PropId::BorderLeftWidth};
      static constexpr PropId sprops[4] = {PropId::BorderTopStyle, PropId::BorderRightStyle, PropId::BorderBottomStyle, PropId::BorderLeftStyle};
      static constexpr PropId cprops[4] = {PropId::BorderTopColor, PropId::BorderRightColor, PropId::BorderBottomColor, PropId::BorderLeftColor};
      emit(wprops[side], w, important);
      emit(sprops[side], st, important);
      emit(cprops[side], col, important);
    };
    if (key == "border") {
      for (int i = 0; i < 4; ++i) emit_side(i);
    } else if (key == "border-top") {
      emit_side(0);
    } else if (key == "border-right") {
      emit_side(1);
    } else if (key == "border-bottom") {
      emit_side(2);
    } else {
      emit_side(3);
    }
    return;
  }
  const PropId prop = map_longhand_prop(key);
  if (prop != PropId::Unknown) emit(prop, value, important);
}

RuleIndex build_rule_index(const std::vector<Rule>& rules) {
  RuleIndex idx;
  for (std::size_t i = 0; i < rules.size(); ++i) {
    const Rule& r = rules[i];
    if (!idx.has_structural_pseudo) {
      for (const auto& part : r.parts) {
        if (part.find("-child") != std::string::npos || part.find("-of-type") != std::string::npos) {
          idx.has_structural_pseudo = true;
          break;
        }
      }
    }
    if (r.parts.empty()) { idx.universal.push_back(i); continue; }
    const std::string& last = r.parts.back();
    auto p = last.find_first_of(".#[:");
    const std::string_view tag(last.data(), p == std::string::npos ? last.size() : p);
    std::string id, cls;
    while (p < last.size()) {
      const char k = last[p++];
      if (k == '[' || k == '(') {
        const char close = k == '[' ? ']' : ')';
        int depth = 1;
        char q = 0;
        while (p < last.size() && depth > 0) {
          const char c = last[p++];
          if (q) { if (c == q) q = 0; }
          else if (c == '"' || c == '\'') q = c;
          else if (c == k) ++depth;
          else if (c == close) --depth;
        }
        continue;
      }
      if (k == ':') {
        while (p < last.size() && (std::islower(static_cast<unsigned char>(last[p])) || last[p] == '-')) ++p;
        if (p < last.size() && last[p] == '(') {
          int depth = 1;
          char q = 0;
          ++p;
          while (p < last.size() && depth > 0) {
            const char c = last[p++];
            if (q) { if (c == q) q = 0; }
            else if (c == '"' || c == '\'') q = c;
            else if (c == '(') ++depth;
            else if (c == ')') --depth;
          }
        }
        continue;
      }
      auto e = last.find_first_of(".#[:", p);
      if (e == std::string::npos) e = last.size();
      const std::string_view v(last.data() + p, e - p);
      if (k == '#' && id.empty()) id = std::string(v);
      else if (k == '.' && cls.empty()) cls = std::string(v);
      p = e;
    }
    if (!id.empty()) idx.by_id[std::move(id)].push_back(i);
    else if (!cls.empty()) idx.by_class[std::move(cls)].push_back(i);
    else if (!tag.empty() && tag != "*") idx.by_tag[std::string(tag)].push_back(i);
    else idx.universal.push_back(i);
  }
  return idx;
}

bool supported(std::string_view s) {
  static const char* const kPseudos[] = {"first-child", "last-child", "only-child",
    "first-of-type", "last-of-type", "only-of-type", "nth-child", "nth-last-child",
    "nth-of-type", "nth-last-of-type", "empty", "root", "lang", "not",
    "link", "visited", "hover", "active", "focus"};
  int paren = 0, brack = 0;
  char quote = 0;
  for (std::size_t i = 0; i < s.size(); ++i) {
    const char c = s[i];
    if (quote) { if (c == quote) quote = 0; continue; }
    if (c == '"' || c == '\'') { quote = c; continue; }
    if (c == '(') { ++paren; continue; }
    if (c == ')') { if (--paren < 0) return false; continue; }
    if (c == '[') { ++brack; continue; }
    if (c == ']') { if (--brack < 0) return false; continue; }
    if (paren || brack) continue;
    if (c == '+' || c == '~') return false;
    if (c == ':') {
      if (i + 1 < s.size() && s[i + 1] == ':') return false;
      std::size_t j = i + 1;
      while (j < s.size() && (std::islower(static_cast<unsigned char>(s[j])) || s[j] == '-')) ++j;
      const std::string_view name(s.data() + i + 1, j - (i + 1));
      bool ok = false;
      for (const char* allowed : kPseudos) if (name == allowed) { ok = true; break; }
      if (!ok) return false;
      i = j - 1;
    }
  }
  return paren == 0 && brack == 0 && !quote;
}

std::pair<int, int> parse_nth(std::string_view a) {
  std::string t;
  t.reserve(a.size());
  for (char c : a) if (c != ' ' && c != '\t') t.push_back(char(std::tolower(static_cast<unsigned char>(c))));
  if (t == "odd") return {2, 1};
  if (t == "even") return {2, 0};
  const auto npos = t.find('n');
  if (npos == std::string::npos) {
    int v = 0;
    auto [ptr, ec] = std::from_chars(t.data(), t.data() + t.size(), v);
    return (ec == std::errc{} && ptr == t.data() + t.size()) ? std::pair<int, int>{0, v} : std::pair<int, int>{0, -1000000};
  }
  int coeff = 1;
  const std::string_view head(t.data(), npos);
  if (head == "-" || head == "-1") coeff = -1;
  else if (!head.empty() && head != "+") {
    std::string_view h = head[0] == '+' ? head.substr(1) : head;
    int v = 1;
    auto [ptr, ec] = std::from_chars(h.data(), h.data() + h.size(), v);
    coeff = (ec == std::errc{}) ? v : 1;
  }
  int b = 0;
  const std::string_view tail(t.data() + npos + 1, t.size() - npos - 1);
  if (!tail.empty()) {
    std::string_view tv = tail[0] == '+' ? tail.substr(1) : tail;
    int v = 0;
    auto [ptr, ec] = std::from_chars(tv.data(), tv.data() + tv.size(), v);
    b = (ec == std::errc{}) ? v : 0;
  }
  return {coeff, b};
}

inline bool nth_matches(int pos, std::pair<int, int> ab) {
  const int a = ab.first, b = ab.second;
  if (a == 0) return pos == b;
  const int d = pos - b;
  return d % a == 0 && d / a >= 0;
}

bool match_pseudo(const Node& n, std::string_view name, std::string_view arg, bool has_arg, const SiblingCtx* sib);

bool has_class(const Node& n, std::string_view c) {
  const std::string_view cls = n.attr_view("class");
  std::size_t i = 0;
  while (i < cls.size()) {
    while (i < cls.size() && is_ascii_space(cls[i])) ++i;
    std::size_t j = i;
    while (j < cls.size() && !is_ascii_space(cls[j])) ++j;
    if (cls.substr(i, j - i) == c) return true;
    i = j;
  }
  return false;
}

bool compound(const Node& n, std::string_view q, const SiblingCtx* sib) {
  if (q.empty()) return false;
  auto p = q.find_first_of(".#[:");
  const std::string_view tag(q.data(), p == std::string_view::npos ? q.size() : p);
  if (!tag.empty() && tag != "*" && tag != n.tag) return false;
  if (p == std::string_view::npos) return true;
  while (p < q.size()) {
    const char k = q[p++];
    if (k == '.' || k == '#') {
      auto e = p;
      while (e < q.size() && q[e] != '.' && q[e] != '#' && q[e] != '[' && q[e] != ':') ++e;
      const std::string_view v(q.data() + p, e - p);
      if (v.empty()) return false;
      if (k == '#' && n.attr_view("id") != v) return false;
      if (k == '.' && !has_class(n, v)) return false;
      p = e;
      continue;
    }
    if (k == '[') {
      std::size_t e = p;
      char quote = 0;
      while (e < q.size()) {
        const char c = q[e];
        if (quote) { if (c == quote) quote = 0; }
        else if (c == '"' || c == '\'') quote = c;
        else if (c == ']') break;
        ++e;
      }
      if (e >= q.size()) return false;
      std::string_view inner = trim_view(q.substr(p, e - p));
      std::size_t ni = 0;
      while (ni < inner.size() && inner[ni] != ' ' && inner[ni] != '\t' && inner[ni] != '~' && inner[ni] != '|' &&
             inner[ni] != '^' && inner[ni] != '$' && inner[ni] != '*' && inner[ni] != '=') ++ni;
      const std::string_view attr_name = inner.substr(0, ni);
      while (ni < inner.size() && (inner[ni] == ' ' || inner[ni] == '\t')) ++ni;
      std::string_view op, value;
      bool insensitive = false;
      if (ni < inner.size()) {
        if (inner[ni] == '=') { op = "="; ++ni; }
        else if (ni + 1 < inner.size() && inner[ni + 1] == '=') { op = inner.substr(ni, 2); ni += 2; }
        else return false;
        while (ni < inner.size() && (inner[ni] == ' ' || inner[ni] == '\t')) ++ni;
        value = trim_view(inner.substr(ni));
        if (value.size() >= 2 && (value.back() == 'i' || value.back() == 'I')) {
          const std::string_view core = trim_view(value.substr(0, value.size() - 1));
          if (!core.empty() && (core.back() == '"' || core.back() == '\'')) {
            insensitive = true;
            value = core;
          }
        }
        if (value.size() >= 2 && ((value.front() == '"' && value.back() == '"') || (value.front() == '\'' && value.back() == '\'')))
          value = value.substr(1, value.size() - 2);
      }
      const auto it = n.attrs.find(attr_name);
      if (it == n.attrs.end()) return false;
      if (!op.empty()) {
        std::string_view actual(it->second);
        std::string lowered_actual, lowered_value;
        if (insensitive) {
          lowered_actual = lower(actual);
          lowered_value = lower(value);
          actual = lowered_actual;
          value = lowered_value;
        }
        bool ok = false;
        if (op == "=") ok = actual == value;
        else if (op == "~=") {
          std::size_t i = 0;
          while (i < actual.size()) {
            while (i < actual.size() && is_ascii_space(actual[i])) ++i;
            std::size_t j = i;
            while (j < actual.size() && !is_ascii_space(actual[j])) ++j;
            if (actual.substr(i, j - i) == value) { ok = true; break; }
            i = j;
          }
        } else if (op == "|=") ok = actual == value || (actual.size() > value.size() && actual.substr(0, value.size()) == value && actual[value.size()] == '-');
        else if (op == "^=") ok = !value.empty() && actual.size() >= value.size() && actual.substr(0, value.size()) == value;
        else if (op == "$=") ok = !value.empty() && actual.size() >= value.size() && actual.substr(actual.size() - value.size()) == value;
        else if (op == "*=") ok = !value.empty() && actual.find(value) != std::string_view::npos;
        if (!ok) return false;
      }
      p = e + 1;
      continue;
    }
    if (k == ':') {
      auto e = p;
      while (e < q.size() && (std::islower(static_cast<unsigned char>(q[e])) || q[e] == '-')) ++e;
      const std::string_view name = q.substr(p, e - p);
      p = e;
      std::string_view arg;
      bool has_arg = false;
      if (p < q.size() && q[p] == '(') {
        int depth = 0;
        char quote2 = 0;
        std::size_t close = p;
        for (; close < q.size(); ++close) {
          const char c = q[close];
          if (quote2) { if (c == quote2) quote2 = 0; continue; }
          if (c == '"' || c == '\'') { quote2 = c; continue; }
          if (c == '(') ++depth;
          else if (c == ')' && --depth == 0) break;
        }
        if (close >= q.size()) return false;
        arg = q.substr(p + 1, close - p - 1);
        has_arg = true;
        p = close + 1;
      }
      if (!match_pseudo(n, name, arg, has_arg, sib)) return false;
      continue;
    }
    return false;
  }
  return true;
}

bool match_pseudo(const Node& n, std::string_view name, std::string_view arg, bool has_arg, const SiblingCtx* sib) {
  if (name == "root") return n.tag == "html";
  if (name == "hover" || name == "active" || name == "focus") return false;
  if (name == "link" || name == "visited")
    return (n.tag == "a" || n.tag == "area") && !n.attr_view("href").empty();
  if (name == "empty") {
    for (const auto& ch : n.children) {
      if (ch->kind == Node::Kind::element) return false;
      if (ch->kind == Node::Kind::text)
        for (char c : ch->text)
          if (c != ' ' && c != '\t' && c != '\r' && c != '\n') return false;
    }
    return true;
  }
  if (name == "lang") {
    if (!has_arg) return false;
    const std::string want = lower(trim_view(arg));
    for (const Node* a = &n; a; a = a->parent) {
      std::string_view v = a->attr_view("xml:lang");
      if (v.empty()) v = a->attr_view("lang");
      if (!v.empty()) {
        const std::string have = lower(v);
        return have == want || (have.size() > want.size() && have.compare(0, want.size(), want) == 0 && have[want.size()] == '-');
      }
    }
    return false;
  }
  if (name == "not") {
    if (!has_arg) return false;
    const std::string_view inner = trim_view(arg);
    if (inner.find_first_of(" >+~\t") != std::string_view::npos) return false;
    return !compound(n, inner, sib);
  }
  if (n.kind != Node::Kind::element || !n.parent) return false;
  int pos = 0, total = 0, tpos = 0, ttotal = 0;
  if (sib && sib->node == &n) {
    pos = sib->pos;
    total = sib->count;
    tpos = sib->type_pos;
    ttotal = sib->type_count;
  } else {
    for (const auto& ch : n.parent->children) {
      if (ch->kind != Node::Kind::element) continue;
      ++total;
      const bool same = ch->tag == n.tag;
      if (same) ++ttotal;
      if (ch.get() == &n) { pos = total; tpos = ttotal; }
    }
  }
  if (pos == 0) return false;
  if (name == "first-child") return pos == 1;
  if (name == "last-child") return pos == total;
  if (name == "only-child") return total == 1;
  if (name == "first-of-type") return tpos == 1;
  if (name == "last-of-type") return tpos == ttotal;
  if (name == "only-of-type") return ttotal == 1;
  if (!has_arg) return false;
  const auto ab = parse_nth(arg);
  if (name == "nth-child") return nth_matches(pos, ab);
  if (name == "nth-last-child") return nth_matches(total - pos + 1, ab);
  if (name == "nth-of-type") return nth_matches(tpos, ab);
  if (name == "nth-last-of-type") return nth_matches(ttotal - tpos + 1, ab);
  return false;
}

void split_selector(std::string_view sel, std::vector<std::string>& parts, std::vector<char>& combs) {
  std::size_t i = 0;
  char pending = ' ';
  while (i < sel.size()) {
    while (i < sel.size() && (sel[i] == ' ' || sel[i] == '\t')) ++i;
    if (i >= sel.size()) break;
    if (sel[i] == '>') { pending = '>'; ++i; continue; }
    std::size_t j = i;
    int paren = 0, brack = 0;
    char quote = 0;
    while (j < sel.size()) {
      const char c = sel[j];
      if (quote) { if (c == quote) quote = 0; }
      else if (c == '"' || c == '\'') quote = c;
      else if (c == '(') ++paren;
      else if (c == ')') { if (paren > 0) --paren; }
      else if (c == '[') ++brack;
      else if (c == ']') { if (brack > 0) --brack; }
      else if (paren == 0 && brack == 0 && (c == ' ' || c == '\t' || c == '>')) break;
      ++j;
    }
    if (!parts.empty()) combs.push_back(pending);
    parts.emplace_back(sel.substr(i, j - i));
    pending = ' ';
    i = j;
  }
}

bool matches_parts(const Node& n, const std::vector<std::string>& ps, const std::vector<char>& combs, const SiblingCtx* sib) {
  if (ps.empty() || combs.size() + 1 != ps.size() || !compound(n, ps.back(), sib)) return false;
  const Node* a = n.parent;
  for (int i = int(ps.size()) - 2; i >= 0; --i) {
    if (combs[std::size_t(i)] == '>') {
      if (!a || !compound(*a, ps[std::size_t(i)], nullptr)) return false;
      a = a->parent;
    } else {
      while (a && !compound(*a, ps[std::size_t(i)], nullptr)) a = a->parent;
      if (!a) return false;
      a = a->parent;
    }
  }
  return true;
}

std::tuple<int, int, int> specificity(std::string_view s, const std::vector<std::string>& ps) {
  int a = 0, b = 0, c = 0;
  int paren = 0, brack = 0;
  char quote = 0;
  for (std::size_t i = 0; i < s.size(); ++i) {
    const char ch = s[i];
    if (quote) { if (ch == quote) quote = 0; continue; }
    if (ch == '"' || ch == '\'') { quote = ch; continue; }
    if (ch == '(') { ++paren; continue; }
    if (ch == ')') { if (paren > 0) --paren; continue; }
    if (ch == '[') { if (paren == 0 && brack == 0) ++b; ++brack; continue; }
    if (ch == ']') { if (brack > 0) --brack; continue; }
    if (paren || brack) continue;
    if (ch == '#') ++a;
    else if (ch == '.') ++b;
    else if (ch == ':') {
      ++b;
      if (i + 1 < s.size() && s[i + 1] == ':') { ++c; ++i; }
    }
  }
  for (const auto& part : ps)
    if (!part.empty() && (std::isalpha(static_cast<unsigned char>(part[0])) || part[0] == '_')) ++c;
  return {a, b, c};
}

bool parse_double_prefix(std::string_view t, double& out, std::size_t& used) {
  if (t.empty()) return false;
  char buf[64];
  if (t.size() < sizeof(buf)) {
    std::memcpy(buf, t.data(), t.size());
    buf[t.size()] = '\0';
    char* end = nullptr;
    out = std::strtod(buf, &end);
    used = static_cast<std::size_t>(end - buf);
    return used > 0;
  }
  std::string tmp(t);
  char* end = nullptr;
  out = std::strtod(tmp.c_str(), &end);
  used = static_cast<std::size_t>(end - tmp.c_str());
  return used > 0;
}

double number(std::string_view s, double base) {
  const std::string_view t = trim_view(s);
  if (t.empty()) return base;
  double v = 0;
  std::size_t used = 0;
  if (!parse_double_prefix(t, v, used)) return base;
  const std::string_view unit = trim_view(t.substr(used));
  if (unit.empty()) return v;
  if (unit[0] == '%') return v * base / 100.0;
  if (istarts_with(unit, "rem")) return v * 16.0;
  if (istarts_with(unit, "em")) return v * base;
  if (istarts_with(unit, "pt")) return v * 96.0 / 72.0;
  if (istarts_with(unit, "pc")) return v * 16.0;
  if (istarts_with(unit, "in")) return v * 96.0;
  if (istarts_with(unit, "cm")) return v * 96.0 / 2.54;
  if (istarts_with(unit, "mm")) return v * 96.0 / 25.4;
  if (unit[0] == 'q' || unit[0] == 'Q') return v * 96.0 / 101.6;
  return v;
}

std::uint32_t color_value(std::string_view text, std::uint32_t fallback) {
  const std::string_view raw = trim_view(text);
  if (raw.empty()) return fallback;
  auto hexval = [](char c) -> int {
    return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
  };
  if (raw.size() > 1 && raw[0] == '#') {
    const std::string_view h = raw.substr(1);
    if (h.size() == 3 || h.size() == 4) {
      int r = hexval(h[0]), g = hexval(h[1]), b = hexval(h[2]), a = h.size() == 4 ? hexval(h[3]) : 15;
      if (r >= 0 && g >= 0 && b >= 0 && a >= 0)
        return (std::uint32_t(r * 17) << 24) | (std::uint32_t(g * 17) << 16) | (std::uint32_t(b * 17) << 8) | std::uint32_t(a * 17);
    } else if (h.size() == 6 || h.size() == 8) {
      std::uint32_t value = 0;
      bool ok = true;
      for (char c : h) {
        const int d = hexval(c);
        if (d < 0) { ok = false; break; }
        value = (value << 4) | std::uint32_t(d);
      }
      if (ok) return h.size() == 6 ? (value << 8) | 0xffu : value;
    }
    return fallback;
  }
  if (iequals(raw, "black")) return 0x000000ffu;
  if (iequals(raw, "white")) return 0xffffffffu;
  if (iequals(raw, "red")) return 0xff0000ffu;
  if (iequals(raw, "green")) return 0x008000ffu;
  if (iequals(raw, "blue")) return 0x0000ffffu;
  if (iequals(raw, "gray") || iequals(raw, "grey")) return 0x808080ffu;
  if (iequals(raw, "yellow")) return 0xffff00ffu;
  if (iequals(raw, "cyan") || iequals(raw, "aqua")) return 0x00ffffffu;
  if (iequals(raw, "magenta") || iequals(raw, "fuchsia")) return 0xff00ffffu;
  if (iequals(raw, "transparent")) return 0x00000000u;
  if (iequals(raw, "currentcolor") || iequals(raw, "inherit")) return fallback;
  if (istarts_with(raw, "rgb")) {
    const auto open = raw.find('('), close = raw.find(')');
    if (open != std::string_view::npos && close != std::string_view::npos && close > open) {
      double parts[4]{};
      int count = 0;
      const std::string_view body = raw.substr(open + 1, close - open - 1);
      std::size_t start = 0;
      while (start <= body.size() && count < 4) {
        const auto comma = body.find(',', start);
        const std::string_view piece = trim_view(body.substr(start, comma == std::string_view::npos ? body.size() - start : comma - start));
        if (!piece.empty()) {
          double v = 0;
          std::size_t used = 0;
          if (!parse_double_prefix(piece, v, used)) return fallback;
          parts[count++] = piece.find('%') != std::string_view::npos ? v * 2.55 : v;
        }
        if (comma == std::string_view::npos) break;
        start = comma + 1;
      }
      if (count >= 3) {
        auto clamp = [](double x) { return std::uint32_t(std::clamp(x, 0.0, 255.0) + 0.5); };
        const std::uint32_t a = count >= 4 ? clamp(parts[3] * 255.0) : 255u;
        return (clamp(parts[0]) << 24) | (clamp(parts[1]) << 16) | (clamp(parts[2]) << 8) | a;
      }
    }
  }
  return fallback;
}

bool parse_dimension(std::string_view text, double font_size, double& value, bool& percent) {
  const std::string_view t = trim_view(text);
  if (t.empty() || iequals(t, "auto") || iequals(t, "none") || iequals(t, "normal")) return false;
  percent = t.find('%') != std::string_view::npos;
  value = percent ? number(t, 100.0) : number(t, font_size);
  return true;
}

double border_width_value(std::string_view v, double font_size) {
  const std::string_view t = trim_view(v);
  if (iequals(t, "thin")) return 1.0;
  if (iequals(t, "medium")) return 3.0;
  if (iequals(t, "thick")) return 5.0;
  return std::max(0.0, number(t, font_size));
}

void apply_decl(ComputedStyle& c, PropId prop, std::string_view v, double parent_font_size) {
  const std::string_view tv = trim_view(v);
  if (tv == "inherit" || tv == "initial" || tv == "unset") return;
  switch (prop) {
    case PropId::WritingMode:
      if (tv == "vertical-rl") c.writing = WritingMode::vertical_rl;
      else if (tv == "vertical-lr") c.writing = WritingMode::vertical_lr;
      else if (tv == "horizontal-tb") c.writing = WritingMode::horizontal_tb;
      break;
    case PropId::FontSize:
      c.font_size = number(tv, parent_font_size);
      break;
    case PropId::Direction:
      if (iequals(tv, "rtl")) c.direction = 1;
      else if (iequals(tv, "ltr")) c.direction = 0;
      break;
    case PropId::MarginTop: c.margin_top = iequals(tv, "auto") ? 0.0 : number(tv, c.font_size); break;
    case PropId::MarginRight:
      if (iequals(tv, "auto")) { c.margin_right = 0.0; c.margin_right_percent = false; }
      else {
        double val = 0; bool pct = false;
        if (parse_dimension(tv, c.font_size, val, pct)) { c.margin_right = val; c.margin_right_percent = pct; }
      }
      break;
    case PropId::MarginBottom: c.margin_bottom = iequals(tv, "auto") ? 0.0 : number(tv, c.font_size); break;
    case PropId::MarginLeft:
      if (iequals(tv, "auto")) { c.margin_left = 0.0; c.margin_left_percent = false; }
      else {
        double val = 0; bool pct = false;
        if (parse_dimension(tv, c.font_size, val, pct)) { c.margin_left = val; c.margin_left_percent = pct; }
      }
      break;
    case PropId::MarginInlineStart: {
      const double x = iequals(tv, "auto") ? 0.0 : number(tv, c.font_size);
      if (c.writing == WritingMode::vertical_lr) c.margin_left = x;
      else if (c.writing == WritingMode::vertical_rl) c.margin_top = x;
      else if (c.direction) c.margin_right = x;
      else c.margin_left = x;
      break;
    }
    case PropId::MarginInlineEnd: {
      const double x = iequals(tv, "auto") ? 0.0 : number(tv, c.font_size);
      if (c.writing == WritingMode::vertical_lr) c.margin_right = x;
      else if (c.writing == WritingMode::vertical_rl) c.margin_bottom = x;
      else if (c.direction) c.margin_left = x;
      else c.margin_right = x;
      break;
    }
    case PropId::MarginBlockStart: {
      const double x = iequals(tv, "auto") ? 0.0 : number(tv, c.font_size);
      if (c.writing == WritingMode::vertical_rl) c.margin_right = x;
      else if (c.writing == WritingMode::vertical_lr) c.margin_left = x;
      else c.margin_top = x;
      break;
    }
    case PropId::MarginBlockEnd: {
      const double x = iequals(tv, "auto") ? 0.0 : number(tv, c.font_size);
      if (c.writing == WritingMode::vertical_rl) c.margin_left = x;
      else if (c.writing == WritingMode::vertical_lr) c.margin_right = x;
      else c.margin_bottom = x;
      break;
    }
    case PropId::PaddingTop: c.padding_top = std::max(0.0, number(tv, c.font_size)); break;
    case PropId::PaddingRight: c.padding_right = std::max(0.0, number(tv, c.font_size)); break;
    case PropId::PaddingBottom: c.padding_bottom = std::max(0.0, number(tv, c.font_size)); break;
    case PropId::PaddingLeft: c.padding_left = std::max(0.0, number(tv, c.font_size)); break;
    case PropId::PaddingInlineStart: {
      const double x = std::max(0.0, number(tv, c.font_size));
      if (c.writing == WritingMode::vertical_rl) c.padding_top = x;
      else if (c.direction && c.writing == WritingMode::horizontal_tb) c.padding_right = x;
      else c.padding_left = x;
      break;
    }
    case PropId::PaddingInlineEnd: {
      const double x = std::max(0.0, number(tv, c.font_size));
      if (c.writing == WritingMode::vertical_rl) c.padding_bottom = x;
      else if (c.direction && c.writing == WritingMode::horizontal_tb) c.padding_left = x;
      else c.padding_right = x;
      break;
    }
    case PropId::PaddingBlockStart: {
      const double x = std::max(0.0, number(tv, c.font_size));
      if (c.writing == WritingMode::vertical_rl) c.padding_right = x;
      else if (c.writing == WritingMode::vertical_lr) c.padding_left = x;
      else c.padding_top = x;
      break;
    }
    case PropId::PaddingBlockEnd: {
      const double x = std::max(0.0, number(tv, c.font_size));
      if (c.writing == WritingMode::vertical_rl) c.padding_left = x;
      else if (c.writing == WritingMode::vertical_lr) c.padding_right = x;
      else c.padding_bottom = x;
      break;
    }
    case PropId::WhiteSpace:
      c.white_space = iequals(tv, "pre") ? 1 : iequals(tv, "pre-wrap") ? 2 : iequals(tv, "nowrap") ? 3 : iequals(tv, "pre-line") ? 4 : 0;
      break;
    case PropId::LineHeight:
      if (tv == "normal") c.line_height = 0;
      else {
        double n = 0;
        std::size_t used = 0;
        if (parse_double_prefix(tv, n, used)) {
          if (used == tv.size()) c.line_height = std::max(0.0, n);
          else c.line_height = c.font_size > 0 ? std::max(0.0, number(tv, c.font_size) / c.font_size) : 0;
        } else {
          c.line_height = 0;
        }
      }
      break;
    case PropId::TextIndent: c.text_indent = number(tv, c.font_size); break;
    case PropId::RubyOverhang: c.ruby_overhang_spaces = iequals(tv, "spaces"); break;
    case PropId::RubyAlign:
      c.ruby_align = iequals(tv, "start") ? 1 : iequals(tv, "end") ? 2 : iequals(tv, "space-between") ? 3 : iequals(tv, "space-around") ? 4 : 0;
      break;
    case PropId::Width:
    case PropId::Height:
    case PropId::MaxWidth:
    case PropId::MaxHeight:
      if (icontains(tv, "max-content")) c.max_content = true;
      else {
        double value = 0;
        bool percent = false;
        if (parse_dimension(tv, c.font_size, value, percent)) {
          if (prop == PropId::Width) { c.width = value; c.width_percent = percent; }
          else if (prop == PropId::Height) { c.height = value; c.height_percent = percent; }
          else if (prop == PropId::MaxWidth) { c.max_width = value; c.max_width_percent = percent; }
          else { c.max_height = value; c.max_height_percent = percent; }
        }
      }
      break;
    case PropId::BorderLeftWidth: c.border_left = border_width_value(tv, c.font_size); break;
    case PropId::BorderRightWidth: c.border_right = border_width_value(tv, c.font_size); break;
    case PropId::BorderTopWidth: c.border_top = border_width_value(tv, c.font_size); break;
    case PropId::BorderBottomWidth: c.border_bottom = border_width_value(tv, c.font_size); break;
    case PropId::BorderLeftStyle: c.border_left_style = (iequals(tv, "none") || iequals(tv, "hidden")) ? 0 : 1; break;
    case PropId::BorderRightStyle: c.border_right_style = (iequals(tv, "none") || iequals(tv, "hidden")) ? 0 : 1; break;
    case PropId::BorderTopStyle: c.border_top_style = (iequals(tv, "none") || iequals(tv, "hidden")) ? 0 : 1; break;
    case PropId::BorderBottomStyle: c.border_bottom_style = (iequals(tv, "none") || iequals(tv, "hidden")) ? 0 : 1; break;
    case PropId::BorderLeftColor: c.border_left_color = color_value(tv, c.color); c.border_left_color_current = iequals(tv, "currentcolor"); break;
    case PropId::BorderRightColor: c.border_right_color = color_value(tv, c.color); c.border_right_color_current = iequals(tv, "currentcolor"); break;
    case PropId::BorderTopColor: c.border_top_color = color_value(tv, c.color); c.border_top_color_current = iequals(tv, "currentcolor"); break;
    case PropId::BorderBottomColor: c.border_bottom_color = color_value(tv, c.color); c.border_bottom_color_current = iequals(tv, "currentcolor"); break;
    case PropId::Color:
      c.color = color_value(tv, c.color);
      c.color_set = true;
      break;
    case PropId::LetterSpacing: c.letter_spacing = iequals(tv, "normal") ? 0.0 : number(tv, c.font_size); break;
    case PropId::WordSpacing: c.word_spacing = iequals(tv, "normal") ? 0.0 : number(tv, c.font_size); break;
    case PropId::TextAlign:
      c.text_align = iequals(tv, "center") ? 1 : iequals(tv, "justify") ? 3 :
                     iequals(tv, "right") ? 2 : iequals(tv, "left") ? 0 :
                     iequals(tv, "start") ? (c.direction ? 2 : 0) :
                     iequals(tv, "end") ? (c.direction ? 0 : 2) : 0;
      c.text_align_set = true;
      break;
    case PropId::TextDecoration:
      c.text_decoration = 0;
      if (icontains(tv, "underline")) c.text_decoration |= 1;
      if (icontains(tv, "overline")) c.text_decoration |= 2;
      if (icontains(tv, "line-through")) c.text_decoration |= 4;
      break;
    case PropId::TextTransform:
      c.text_transform = iequals(tv, "uppercase") ? 1
          : iequals(tv, "lowercase") ? 2
          : iequals(tv, "capitalize") ? 3
          : 0;
      break;
    case PropId::VerticalAlign:
      c.vertical_align = iequals(tv, "super") ? 1 : iequals(tv, "sub") ? 2 :
                         iequals(tv, "top") || iequals(tv, "text-top") ? 3 :
                         iequals(tv, "middle") ? 4 :
                         iequals(tv, "text-bottom") ? 5 :
                         iequals(tv, "bottom") ? 6 : 0;
      break;
    case PropId::EmphasisStyle:
      c.emphasis_style = icontains(tv, "sesame") ? 3 : icontains(tv, "circle") ? 2 : icontains(tv, "dot") ? 1 : 0;
      break;
    case PropId::EmphasisColor:
      c.emphasis_color = color_value(tv, c.color);
      c.emphasis_color_set = true;
      break;
    case PropId::FontWeight:
      if (iequals(tv, "bold") || iequals(tv, "bolder")) c.font_weight = 700;
      else if (iequals(tv, "normal") || iequals(tv, "lighter")) c.font_weight = 400;
      else {
        int w = 400;
        auto [ptr, ec] = std::from_chars(tv.data(), tv.data() + tv.size(), w);
        if (ec == std::errc{}) c.font_weight = w;
      }
      break;
    case PropId::FontStyle:
      c.italic = iequals(tv, "italic") || iequals(tv, "oblique");
      break;
    case PropId::Display:
      c.display = !iequals(tv, "none");
      c.display_mode = iequals(tv, "none") ? 1 : iequals(tv, "block") ? 2 : iequals(tv, "inline") ? 3 : iequals(tv, "inline-block") ? 4 : 0;
      break;
    case PropId::BreakBefore:
    case PropId::BreakAfter: {
      int value = 0;
      if (iequals(tv, "page") || iequals(tv, "always") || iequals(tv, "all") ||
          iequals(tv, "left") || iequals(tv, "right") || iequals(tv, "recto") || iequals(tv, "verso")) value = 2;
      else if (iequals(tv, "column")) value = 3;
      else if (iequals(tv, "avoid") || iequals(tv, "avoid-page") || iequals(tv, "avoid-column")) value = 1;
      if (prop == PropId::BreakAfter) c.break_after = value; else c.break_before = value;
      break;
    }
    case PropId::BreakInside:
      c.break_inside = (iequals(tv, "avoid") || iequals(tv, "avoid-page") || iequals(tv, "avoid-column")) ? 1 : 0;
      break;
    case PropId::Orphans:
    case PropId::Widows: {
      int n = 2;
      auto [ptr, ec] = std::from_chars(tv.data(), tv.data() + tv.size(), n);
      if (ec == std::errc{}) {
        n = std::max(1, n);
        if (prop == PropId::Orphans) c.orphans = n; else c.widows = n;
      }
      break;
    }
    case PropId::LineBreak:
      if (!iequals(tv, "inherit")) c.line_break = iequals(tv, "strict") ? 1 : iequals(tv, "loose") ? 2 : iequals(tv, "anywhere") ? 3 : 0;
      break;
    case PropId::TextCombineUpright:
      if (!iequals(tv, "inherit")) c.text_combine_upright = (iequals(tv, "none") || tv.empty()) ? 0 : 1;
      break;
    case PropId::WordBreak:
      if (!iequals(tv, "inherit")) c.word_break = iequals(tv, "break-all") ? 1 : iequals(tv, "keep-all") ? 2 : 0;
      break;
    case PropId::OverflowWrap:
      if (!iequals(tv, "inherit")) c.overflow_wrap = (iequals(tv, "break-word") || iequals(tv, "anywhere")) ? 1 : 0;
      break;
    case PropId::Hyphens:
      if (!iequals(tv, "inherit")) c.hyphens = iequals(tv, "none") ? 1 : iequals(tv, "auto") ? 2 : 0;
      break;
    case PropId::BackgroundColor:
      c.background_color = iequals(tv, "currentcolor") ? c.color : color_value(tv, 0u);
      c.background_gradient_color = 0;
      c.background_gradient_stop = 0;
      break;
    case PropId::Background: {
      if (iequals(tv, "none") || iequals(tv, "transparent")) {
        c.background_color = 0;
        c.background_gradient_color = 0;
        c.background_gradient_stop = 0;
        break;
      }
      if (icontains(tv, "linear-gradient")) {
        const auto open = tv.find('(');
        const auto close = tv.rfind(')');
        if (open != std::string_view::npos && close != std::string_view::npos && close > open) {
          const std::string_view body = tv.substr(open + 1, close - open - 1);
          std::vector<std::string_view> segs;
          std::size_t s = 0;
          int depth = 0;
          for (std::size_t i = 0; i <= body.size(); ++i) {
            if (i == body.size() || (body[i] == ',' && depth == 0)) {
              segs.push_back(trim_view(body.substr(s, i - s)));
              s = i + 1;
            } else if (body[i] == '(') ++depth;
            else if (body[i] == ')' && depth > 0) --depth;
          }
          if (segs.size() >= 2) {
            std::size_t idx = 0;
            bool to_top = true;
            if (icontains(segs[0], "to ")) {
              to_top = icontains(segs[0], "top");
              idx = 1;
            } else {
              // Skip leading angle tokens (e.g. `180deg`, `135deg`, `0.5turn`, `2rad`, `100grad`).
              const std::string_view s0 = trim_view(segs[0]);
              if (icontains(s0, "deg") || icontains(s0, "rad") || icontains(s0, "grad") || icontains(s0, "turn")) {
                to_top = false;
                idx = 1;
              }
            }
            if (idx + 1 < segs.size()) {
              const auto toks1 = split_tokens_view(segs[idx]);
              const auto toks2 = split_tokens_view(segs[idx + 1]);
              const std::uint32_t col1 = toks1.empty() ? 0u : color_value(toks1[0], 0u);
              const std::uint32_t col2 = toks2.empty() ? 0u : color_value(toks2[0], 0u);
              double stop = 0.4;
              if (toks1.size() >= 2) {
                double pct = 0; bool is_pct = false;
                if (parse_dimension(toks1[1], 100.0, pct, is_pct) && is_pct) stop = std::clamp(pct / 100.0, 0.0, 1.0);
              }
              if (to_top && (col1 & 0xffu) != 0 && (col2 & 0xffu) == 0) {
                c.background_gradient_color = col1;
                c.background_gradient_stop = stop;
              } else if ((col1 & 0xffu) != 0) {
                c.background_color = col1;
              }
            }
          }
        }
        break;
      }
      c.background_gradient_color = 0;
      c.background_gradient_stop = 0;
      for (const std::string_view tok : split_tokens_view(tv)) {
        if (iequals(tok, "currentcolor")) { c.background_color = c.color; break; }
        if (iequals(tok, "transparent") || iequals(tok, "none")) { c.background_color = 0; break; }
        constexpr std::uint32_t kMiss = 0x01020300u;
        const std::uint32_t col = color_value(tok, kMiss);
        if (col != kMiss) { c.background_color = col; break; }
      }
      break;
    }
    case PropId::BorderRadius: {
      const auto toks = split_tokens_view(tv);
      if (!toks.empty()) {
        double val = 0; bool pct = false;
        if (parse_dimension(toks[0], c.font_size, val, pct)) {
          c.border_radius = std::max(0.0, pct ? val * c.font_size / 100.0 : val);
        }
      }
      break;
    }
    case PropId::Float:
      c.float_mode = iequals(tv, "left") ? 1 : iequals(tv, "right") ? 2 : 0;
      break;
    case PropId::Clear:
      c.clear_mode = iequals(tv, "left") ? 1 : iequals(tv, "right") ? 2 : iequals(tv, "both") ? 3 : 0;
      break;
    case PropId::FontFamily: {
      c.font_family.clear();
      std::size_t pos = 0;
      while (pos < tv.size()) {
        auto comma = tv.find(',', pos);
        if (comma == std::string_view::npos) comma = tv.size();
        std::string_view part = trim_view(tv.substr(pos, comma - pos));
        if (part.size() >= 2 && ((part.front() == '\'' && part.back() == '\'') || (part.front() == '"' && part.back() == '"')))
          part = trim_view(part.substr(1, part.size() - 2));
        if (!part.empty()) {
          if (!c.font_family.empty()) c.font_family.push_back(',');
          c.font_family += lower(part);
        }
        pos = comma + 1;
      }
      break;
    }
    case PropId::Position:
      break;
    default:
      break;
  }
}

int first_strong_direction(const Node& n) {
  if (n.kind == Node::Kind::text) {
    const std::string& s = n.text;
    for (std::size_t i = 0; i < s.size();) {
      const unsigned char c0 = static_cast<unsigned char>(s[i]);
      std::uint32_t cp = c0;
      std::size_t len = 1;
      if ((c0 & 0xe0) == 0xc0 && i + 1 < s.size()) { cp = ((c0 & 0x1f) << 6) | (static_cast<unsigned char>(s[i + 1]) & 0x3f); len = 2; }
      else if ((c0 & 0xf0) == 0xe0 && i + 2 < s.size()) { cp = ((c0 & 0x0f) << 12) | ((static_cast<unsigned char>(s[i + 1]) & 0x3f) << 6) | (static_cast<unsigned char>(s[i + 2]) & 0x3f); len = 3; }
      else if ((c0 & 0xf8) == 0xf0 && i + 3 < s.size()) { cp = ((c0 & 0x07) << 18) | ((static_cast<unsigned char>(s[i + 1]) & 0x3f) << 12) | ((static_cast<unsigned char>(s[i + 2]) & 0x3f) << 6) | (static_cast<unsigned char>(s[i + 3]) & 0x3f); len = 4; }
      i += len;
      const bool rtl = (cp >= 0x0590 && cp <= 0x05ff) || (cp >= 0x0600 && cp <= 0x06ff) ||
                       (cp >= 0x0700 && cp <= 0x074f) || (cp >= 0x0750 && cp <= 0x077f) ||
                       (cp >= 0x0780 && cp <= 0x07bf) || (cp >= 0x08a0 && cp <= 0x08ff) ||
                       (cp >= 0xfb1d && cp <= 0xfdff) || (cp >= 0xfe70 && cp <= 0xfeff);
      if (rtl) return 1;
      const bool ltr = (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') ||
                       (cp >= 0x00c0 && cp <= 0x024f && cp != 0x00d7 && cp != 0x00f7) ||
                       (cp >= 0x0370 && cp <= 0x052f) || (cp >= 0x0530 && cp <= 0x058f) ||
                       (cp >= 0x0900 && cp <= 0x17ff) || (cp >= 0x1e00 && cp <= 0x1eff) ||
                       (cp >= 0x3040 && cp <= 0x30ff) || (cp >= 0x3400 && cp <= 0x9fff) ||
                       (cp >= 0xac00 && cp <= 0xd7ff) || (cp >= 0xf900 && cp <= 0xfaff);
      if (ltr) return 0;
    }
    return -1;
  }
  for (const auto& ch : n.children) {
    const int found = first_strong_direction(*ch);
    if (found >= 0) return found;
  }
  return -1;
}

inline ComputedStyle inherit_style(const ComputedStyle& parent) {
  ComputedStyle c;
  c.writing = parent.writing;
  c.font_size = parent.font_size;
  c.line_height = parent.line_height;
  c.text_indent = parent.text_indent;
  c.ruby_align = parent.ruby_align;
  c.color = parent.color;
  c.color_set = parent.color_set;
  c.font_weight = parent.font_weight;
  c.italic = parent.italic;
  c.letter_spacing = parent.letter_spacing;
  c.word_spacing = parent.word_spacing;
  c.text_align = parent.text_align;
  c.text_align_set = parent.text_align_set;
  c.text_combine_upright = parent.text_combine_upright;
  c.word_break = parent.word_break;
  c.overflow_wrap = parent.overflow_wrap;
  c.hyphens = parent.hyphens;
  c.white_space = parent.white_space;
  c.text_decoration = parent.text_decoration;
  c.text_transform = parent.text_transform;
  c.emphasis_style = parent.emphasis_style;
  c.emphasis_color = parent.emphasis_color_set ? parent.emphasis_color : parent.color;
  c.emphasis_color_set = parent.emphasis_color_set;
  c.border_left_color = parent.border_left_color;
  c.border_right_color = parent.border_right_color;
  c.border_top_color = parent.border_top_color;
  c.border_bottom_color = parent.border_bottom_color;
  c.orphans = parent.orphans;
  c.widows = parent.widows;
  c.direction = parent.direction;
  c.font_family = parent.font_family;
  return c;
}

struct ChosenSlot {
  bool set{};
  bool important{};
  int a{}, b{}, c{}, seq{};
  std::string_view value;
};

void walk(Node& n, const std::vector<Rule>& rules, const RuleIndex& index,
          const ComputedStyle& parent, std::vector<std::size_t>& candidates,
          const SiblingCtx* sib) {
  ComputedStyle c = inherit_style(parent);
  if (n.kind == Node::Kind::text) {
    n.computed_style = c;
    n.has_computed_style = true;
    return;
  }

  const std::string_view dir_raw = trim_view(n.attr_view("dir"));
  if (!dir_raw.empty()) {
    if (iequals(dir_raw, "rtl")) c.direction = 1;
    else if (iequals(dir_raw, "ltr")) c.direction = 0;
    else if (iequals(dir_raw, "auto")) {
      const int strong = first_strong_direction(n);
      if (strong >= 0) c.direction = strong;
    }
  } else {
    // BCP-47 RTL language fallback when `dir` is omitted (e.g. Arabic/Hebrew
    // EPUBs that declare xml:lang="ar" on <html> without dir="rtl").
    std::string_view lang_raw = trim_view(n.attr_view("xml:lang"));
    if (lang_raw.empty()) lang_raw = trim_view(n.attr_view("lang"));
    if (!lang_raw.empty()) {
      const auto dash = lang_raw.find_first_of("-_");
      const std::string_view primary = dash == std::string_view::npos ? lang_raw : lang_raw.substr(0, dash);
      if (iequals(primary, "ar") || iequals(primary, "he") || iequals(primary, "iw") ||
          iequals(primary, "fa") || iequals(primary, "ur") || iequals(primary, "yi") ||
          iequals(primary, "ji") || iequals(primary, "ps") || iequals(primary, "sd") ||
          iequals(primary, "dv")) {
        c.direction = 1;
      }
    }
  }

  // Minimal UA defaults before author rules.
  const std::string& tag = n.tag;
  if (!tag.empty()) {
    switch (tag[0]) {
      case 'b': if (tag == "b") c.font_weight = 700; break;
      case 'c': if (tag == "cite") c.italic = true; break;
      case 'd': if (tag == "dfn") c.italic = true; else if (tag == "del") c.text_decoration |= 4; break;
      case 'e': if (tag == "em") c.italic = true; break;
      case 'h':
        if (tag.size() == 2) {
          switch (tag[1]) {
            case '1': c.font_size = parent.font_size * 2.0; c.font_weight = 700; break;
            case '2': c.font_size = parent.font_size * 1.5; c.font_weight = 700; break;
            case '3': c.font_size = parent.font_size * 1.17; c.font_weight = 700; break;
            case '4': c.font_weight = 700; break;
            case '5': c.font_size = parent.font_size * 0.83; c.font_weight = 700; break;
            case '6': c.font_size = parent.font_size * 0.67; c.font_weight = 700; break;
          }
        }
        break;
      case 'i': if (tag == "i") c.italic = true; else if (tag == "ins") c.text_decoration |= 1; break;
      case 'p': if (tag == "pre") c.white_space = 1; break;
      case 's':
        if (tag == "strong") c.font_weight = 700;
        else if (tag == "small") c.font_size = parent.font_size * 0.83;
        else if (tag == "sub") { c.vertical_align = 2; c.font_size = parent.font_size * 0.83; }
        else if (tag == "sup") { c.vertical_align = 1; c.font_size = parent.font_size * 0.83; }
        else if (tag == "s" || tag == "strike") c.text_decoration |= 4;
        break;
      case 'u': if (tag == "u") c.text_decoration |= 1; break;
      case 'v': if (tag == "var") c.italic = true; break;
    }
  }

  ChosenSlot chosen[kPropCount]{};
  std::uint8_t touched[kPropCount];
  int touched_count = 0;
  std::deque<std::string> inline_owned;
  int seq = 0;

  auto put = [&](PropId prop, std::string_view value, bool important, int a, int b, int cc) {
    const std::size_t idx = static_cast<std::size_t>(prop);
    auto& slot = chosen[idx];
    if (!slot.set) {
      slot = {true, important, a, b, cc, seq, value};
      touched[touched_count++] = static_cast<std::uint8_t>(idx);
      return;
    }
    if (std::tuple{slot.important, slot.a, slot.b, slot.c, slot.seq} <
        std::tuple{important, a, b, cc, seq}) {
      slot.important = important;
      slot.a = a;
      slot.b = b;
      slot.c = cc;
      slot.seq = seq;
      slot.value = value;
    }
  };

  candidates.clear();
  if (!index.universal.empty())
    candidates.insert(candidates.end(), index.universal.begin(), index.universal.end());
  auto add_bucket = [&](const BucketMap& m, std::string_view key) {
    if (m.empty() || key.empty()) return;
    const auto it = m.find(key);
    if (it != m.end()) candidates.insert(candidates.end(), it->second.begin(), it->second.end());
  };
  add_bucket(index.by_tag, tag);
  if (!n.attrs.empty()) {
    add_bucket(index.by_id, n.attr_view("id"));
    const std::string_view cls = n.attr_view("class");
    std::size_t i = 0;
    while (i < cls.size()) {
      while (i < cls.size() && is_ascii_space(cls[i])) ++i;
      std::size_t j = i;
      while (j < cls.size() && !is_ascii_space(cls[j])) ++j;
      if (j > i) add_bucket(index.by_class, cls.substr(i, j - i));
      i = j;
    }
  }
  if (candidates.size() > 1) std::sort(candidates.begin(), candidates.end());
  std::size_t prev_ri = std::size_t(-1);
  for (const std::size_t ri : candidates) {
    if (ri == prev_ri) continue;
    prev_ri = ri;
    const auto& r = rules[ri];
    if (!matches_parts(n, r.parts, r.combs, sib)) continue;
    for (const auto& d : r.declarations) {
      ++seq;
      put(d.prop, d.value, d.important, r.ids, r.classes, r.tags);
    }
  }

  const std::string_view inline_style = n.attrs.empty() ? std::string_view{} : n.attr_view("style");
  if (!inline_style.empty()) {
    std::size_t pos = 0;
    while (pos < inline_style.size()) {
      auto semi = inline_style.find(';', pos);
      if (semi == std::string_view::npos) semi = inline_style.size();
      const std::string_view d = inline_style.substr(pos, semi - pos);
      pos = semi + 1;
      const auto colon = d.find(':');
      if (colon == std::string_view::npos) continue;
      const std::string k = lower(trim_view(d.substr(0, colon)));
      std::string_view v = trim_view(d.substr(colon + 1));
      bool imp = false;
      const auto bang = v.find("!important");
      if (bang != std::string_view::npos) { imp = true; v = trim_view(v.substr(0, bang)); }
      ++seq;
      expand_declaration(k, v, imp, [&](PropId prop, std::string_view val, bool important) {
        // Inline border shorthands build temporary std::strings; keep them alive until apply_decl.
        if (val.data() < inline_style.data() || val.data() >= inline_style.data() + inline_style.size()) {
          inline_owned.emplace_back(val);
          put(prop, inline_owned.back(), important, 1, 0, 0);
        } else {
          put(prop, val, important, 1, 0, 0);
        }
      });
    }
  }

  if (touched_count > 0) {
    if (chosen[static_cast<std::size_t>(PropId::FontSize)].set)
      apply_decl(c, PropId::FontSize, chosen[static_cast<std::size_t>(PropId::FontSize)].value, parent.font_size);
    if (chosen[static_cast<std::size_t>(PropId::WritingMode)].set)
      apply_decl(c, PropId::WritingMode, chosen[static_cast<std::size_t>(PropId::WritingMode)].value, parent.font_size);
    if (chosen[static_cast<std::size_t>(PropId::Direction)].set)
      apply_decl(c, PropId::Direction, chosen[static_cast<std::size_t>(PropId::Direction)].value, parent.font_size);
    if (chosen[static_cast<std::size_t>(PropId::Color)].set)
      apply_decl(c, PropId::Color, chosen[static_cast<std::size_t>(PropId::Color)].value, parent.font_size);

    // Resolve logical margin/padding properties into their physical slots
    // using CSS cascade priority (!important, specificity, source order) so
    // lower-priority physical declarations (e.g. inline style="margin:0" or
    // stylesheet margin-bottom:0) cannot overwrite higher-priority logical
    // rules (e.g. !important margin-block-end for paragraph spacing).
    auto merge_logical = [&](PropId logical_prop, PropId physical_prop) {
      const auto& lslot = chosen[static_cast<std::size_t>(logical_prop)];
      if (!lslot.set) return;
      const std::size_t pidx = static_cast<std::size_t>(physical_prop);
      auto& pslot = chosen[pidx];
      if (!pslot.set) {
        pslot = lslot;
        touched[touched_count++] = static_cast<std::uint8_t>(pidx);
      } else if (std::tuple{pslot.important, pslot.a, pslot.b, pslot.c, pslot.seq} <
                 std::tuple{lslot.important, lslot.a, lslot.b, lslot.c, lslot.seq}) {
        pslot = lslot;
      }
    };
    const bool v_rl = c.writing == WritingMode::vertical_rl;
    const bool v_lr = c.writing == WritingMode::vertical_lr;
    const bool rtl = c.direction != 0;
    merge_logical(PropId::MarginBlockStart, v_rl ? PropId::MarginRight : (v_lr ? PropId::MarginLeft : PropId::MarginTop));
    merge_logical(PropId::MarginBlockEnd, v_rl ? PropId::MarginLeft : (v_lr ? PropId::MarginRight : PropId::MarginBottom));
    merge_logical(PropId::MarginInlineStart, v_lr ? PropId::MarginLeft : (v_rl ? PropId::MarginTop : (rtl ? PropId::MarginRight : PropId::MarginLeft)));
    merge_logical(PropId::MarginInlineEnd, v_lr ? PropId::MarginRight : (v_rl ? PropId::MarginBottom : (rtl ? PropId::MarginLeft : PropId::MarginRight)));
    merge_logical(PropId::PaddingBlockStart, v_rl ? PropId::PaddingRight : (v_lr ? PropId::PaddingLeft : PropId::PaddingTop));
    merge_logical(PropId::PaddingBlockEnd, v_rl ? PropId::PaddingLeft : (v_lr ? PropId::PaddingRight : PropId::PaddingBottom));
    merge_logical(PropId::PaddingInlineStart, v_rl ? PropId::PaddingTop : (rtl && !v_lr ? PropId::PaddingRight : PropId::PaddingLeft));
    merge_logical(PropId::PaddingInlineEnd, v_rl ? PropId::PaddingBottom : (rtl && !v_lr ? PropId::PaddingLeft : PropId::PaddingRight));

    for (int ti = 0; ti < touched_count; ++ti) {
      const PropId prop = static_cast<PropId>(touched[ti]);
      if (prop == PropId::FontSize || prop == PropId::WritingMode || prop == PropId::Direction || prop == PropId::Color ||
          prop == PropId::MarginBlockStart || prop == PropId::MarginBlockEnd ||
          prop == PropId::MarginInlineStart || prop == PropId::MarginInlineEnd ||
          prop == PropId::PaddingBlockStart || prop == PropId::PaddingBlockEnd ||
          prop == PropId::PaddingInlineStart || prop == PropId::PaddingInlineEnd) continue;
      apply_decl(c, prop, chosen[touched[ti]].value, parent.font_size);
    }
  }
  // CSS Text Module Level 3 §7.1: initial `text-align` is `start`, which
  // resolves to physical right in `direction: rtl` and physical left in LTR.
  if (!c.text_align_set) c.text_align = c.direction ? 2 : 0;

  if (c.border_left_color_current) c.border_left_color = c.color;
  if (c.border_right_color_current) c.border_right_color = c.color;
  if (c.border_top_color_current) c.border_top_color = c.color;
  if (c.border_bottom_color_current) c.border_bottom_color = c.color;
  if (c.border_left_style == 0) c.border_left = 0;
  if (c.border_right_style == 0) c.border_right = 0;
  if (c.border_top_style == 0) c.border_top = 0;
  if (c.border_bottom_style == 0) c.border_bottom = 0;

  n.computed_style = c;
  n.has_computed_style = true;

  if (n.children.empty()) return;
  if (!index.has_structural_pseudo) {
    for (auto& ch : n.children) walk(*ch, rules, index, c, candidates, nullptr);
    return;
  }

  // One O(C) pass for structural pseudo-classes (:first-child, :nth-child, etc.).
  int elem_total = 0;
  std::unordered_map<std::string_view, int> type_totals;
  for (const auto& ch : n.children) {
    if (ch->kind == Node::Kind::element) {
      ++elem_total;
      ++type_totals[ch->tag];
    }
  }
  int elem_pos = 0;
  std::unordered_map<std::string_view, int> type_seen;
  for (auto& ch : n.children) {
    if (ch->kind == Node::Kind::element) {
      ++elem_pos;
      const int tp = ++type_seen[ch->tag];
      const SiblingCtx child_sib{ch.get(), elem_pos, elem_total, tp, type_totals[ch->tag]};
      walk(*ch, rules, index, c, candidates, &child_sib);
    } else {
      walk(*ch, rules, index, c, candidates, nullptr);
    }
  }
}

} // namespace

struct CompiledStylesheet::Impl {
  std::vector<Rule> rules;
  RuleIndex index;
};

void clear_style_cache() {}

ComputedStyle style_of(const Node& n) {
  return n.has_computed_style ? n.computed_style : ComputedStyle{};
}

CompiledStylesheet compile_css(const std::vector<std::string>& sheets, bool collect_diagnostics) {
  CompiledStylesheet out;
  auto impl = std::make_shared<CompiledStylesheet::Impl>();
  auto& rules = impl->rules;
  int order = 0;
  std::string css;
  for (const auto& raw : sheets) {
    css.clear();
    css.reserve(raw.size());
    for (std::size_t i = 0; i < raw.size();) {
      if (i + 1 < raw.size() && raw[i] == '/' && raw[i + 1] == '*') {
        const auto e = raw.find("*/", i + 2);
        if (e == std::string::npos) {
          if (collect_diagnostics) out.diagnostics.push_back("unterminated CSS comment");
          break;
        }
        css.append(e - i - 2, ' ');
        i = e + 2;
      } else {
        css.push_back(raw[i++]);
      }
    }
    const std::string_view view(css);
    std::size_t pos = 0;
    while (pos < view.size()) {
      while (pos < view.size() && is_ascii_space(view[pos])) ++pos;
      if (pos == view.size()) break;
      if (view[pos] == '@') {
        const auto semi = view.find(';', pos);
        const auto brace = view.find('{', pos);
        if (semi != std::string_view::npos && (brace == std::string_view::npos || semi < brace)) {
          if (collect_diagnostics) {
            const std::string_view at = trim_view(view.substr(pos, semi - pos));
            if (at.rfind("@import", 0) != 0 && at.rfind("@charset", 0) != 0)
              out.diagnostics.push_back("unsupported CSS at-rule: " + std::string(at));
          }
          pos = semi + 1;
          continue;
        }
        if (brace != std::string_view::npos) {
          const auto close = view.find('}', brace);
          if (close == std::string_view::npos) {
            if (collect_diagnostics) out.diagnostics.push_back("unterminated CSS at-rule");
            break;
          }
          if (collect_diagnostics)
            out.diagnostics.push_back("unsupported CSS at-rule: " + trim(view.substr(pos, brace - pos)));
          pos = close + 1;
          continue;
        }
        break;
      }
      const auto brace = view.find('{', pos);
      if (brace == std::string_view::npos) break;
      const auto close = view.find('}', brace + 1);
      if (close == std::string_view::npos) {
        if (collect_diagnostics) out.diagnostics.push_back("unterminated CSS rule");
        break;
      }
      const std::string_view pre = trim_view(view.substr(pos, brace - pos));
      const std::string_view body = view.substr(brace + 1, close - brace - 1);
      std::vector<ParsedDecl> decl;
      std::size_t dpos = 0;
      while (dpos < body.size()) {
        auto semi = body.find(';', dpos);
        if (semi == std::string_view::npos) semi = body.size();
        const std::string_view part = body.substr(dpos, semi - dpos);
        dpos = semi + 1;
        const auto colon = part.find(':');
        if (colon == std::string_view::npos) continue;
        const std::string k = lower(trim_view(part.substr(0, colon)));
        std::string_view v = trim_view(part.substr(colon + 1));
        bool important = false;
        const auto bang = v.find("!important");
        if (bang != std::string_view::npos) { important = true; v = trim_view(v.substr(0, bang)); }
        if (collect_diagnostics && !is_known_css_property(k))
          out.diagnostics.push_back("unsupported CSS property: " + k);
        expand_declaration(k, v, important, [&](PropId prop, std::string_view val, bool imp) {
          decl.push_back({prop, std::string(val), imp});
        });
      }
      std::size_t spos = 0;
      while (spos < pre.size()) {
        auto comma = pre.find(',', spos);
        if (comma == std::string_view::npos) comma = pre.size();
        const std::string_view sel = trim_view(pre.substr(spos, comma - spos));
        spos = comma + 1;
        if (!supported(sel)) {
          if (collect_diagnostics) out.diagnostics.push_back("unsupported selector: " + std::string(sel));
        } else if (!sel.empty() && !decl.empty()) {
          Rule rule;
          split_selector(sel, rule.parts, rule.combs);
          auto [a, b, c] = specificity(sel, rule.parts);
          rule.ids = a;
          rule.classes = b;
          rule.tags = c;
          rule.order = order++;
          rule.declarations = decl;
          rules.push_back(std::move(rule));
        }
      }
      pos = close + 1;
    }
  }
  impl->index = build_rule_index(impl->rules);
  out.impl = std::move(impl);
  return out;
}

void apply_compiled_css(Node& root, const CompiledStylesheet& compiled) {
  if (!compiled.impl) {
    std::vector<Rule> empty_rules;
    RuleIndex empty_idx;
    std::vector<std::size_t> candidates;
    walk(root, empty_rules, empty_idx, ComputedStyle{}, candidates, nullptr);
    return;
  }
  std::vector<std::size_t> candidates;
  candidates.reserve(32);
  walk(root, compiled.impl->rules, compiled.impl->index, ComputedStyle{}, candidates, nullptr);
}

Stylesheet apply_css(Node& root, const std::vector<std::string>& sheets) {
  CompiledStylesheet compiled = compile_css(sheets, /*collect_diagnostics=*/true);
  apply_compiled_css(root, compiled);
  return Stylesheet{std::move(compiled.diagnostics)};
}

std::vector<FontFaceSource> parse_font_faces(const std::string& css) {
  std::vector<FontFaceSource> out;
  std::size_t pos = 0;
  while ((pos = css.find("@font-face", pos)) != std::string::npos) {
    const auto brace = css.find('{', pos);
    if (brace == std::string::npos) break;
    const auto close = css.find('}', brace + 1);
    if (close == std::string::npos) break;
    const std::string_view body(css.data() + brace + 1, close - brace - 1);
    pos = close + 1;
    std::string family, source;
    std::size_t dpos = 0;
    while (dpos < body.size()) {
      auto semi = body.find(';', dpos);
      if (semi == std::string_view::npos) semi = body.size();
      const std::string_view part = body.substr(dpos, semi - dpos);
      dpos = semi + 1;
      const auto colon = part.find(':');
      if (colon == std::string_view::npos) continue;
      const std::string key = lower(trim_view(part.substr(0, colon)));
      const std::string_view value = trim_view(part.substr(colon + 1));
      if (key == "font-family") {
        family = lower(value);
        if (family.size() >= 2 && (family.front() == '"' || family.front() == '\''))
          family = trim(std::string_view(family).substr(1, family.size() - 2));
      } else if (key == "src") {
        const std::string lowered = lower(value);
        std::size_t at = 0;
        while ((at = lowered.find("url(", at)) != std::string::npos) {
          const auto open = value.find('(', at);
          const auto end = value.find(')', open == std::string_view::npos ? at : open + 1);
          if (open == std::string_view::npos || end == std::string_view::npos) break;
          std::string_view url = trim_view(value.substr(open + 1, end - open - 1));
          if (url.size() >= 2 && (url.front() == '"' || url.front() == '\''))
            url = url.substr(1, url.size() - 2);
          const std::string lower_url = lower(url);
          if (!url.empty() && lower_url.rfind("data:", 0) != 0 &&
              lower_url.find(".woff") == std::string::npos) {
            source = std::string(url);
            break;
          }
          at = end + 1;
        }
      }
    }
    if (!family.empty() && !source.empty()) out.push_back({family, source});
  }
  return out;
}
} // namespace epub
