#include "xhtml.hpp"
#include <algorithm>
#include <cctype>
#include <charconv>
#include <cstdint>
#include <string_view>
#include <unordered_map>

namespace epub {
std::string Node::attr(std::string_view key) const {
  auto it = attrs.find(key);
  return it == attrs.end() ? std::string{} : it->second;
}
std::string_view Node::attr_view(std::string_view key) const {
  auto it = attrs.find(key);
  return it == attrs.end() ? std::string_view{} : std::string_view(it->second);
}
namespace {
std::string lower(std::string_view s) {
  std::string out(s);
  for (char& c : out) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  return out;
}
inline bool space(char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f' || c == '\v'; }
// Common HTML named character references. XHTML books use these even though XML
// only predefines amp/lt/gt/quot/apos; unknown names stay literal text.
std::uint32_t named_entity(std::string_view name) {
  static const std::unordered_map<std::string_view, std::uint32_t> table{
      {"Tab", 0x0009}, {"NewLine", 0x000A},
      {"nbsp", 0x00A0}, {"iexcl", 0x00A1}, {"cent", 0x00A2}, {"pound", 0x00A3},
      {"curren", 0x00A4}, {"yen", 0x00A5}, {"brvbar", 0x00A6}, {"sect", 0x00A7},
      {"uml", 0x00A8}, {"copy", 0x00A9}, {"ordf", 0x00AA}, {"laquo", 0x00AB},
      {"not", 0x00AC}, {"shy", 0x00AD}, {"reg", 0x00AE}, {"macr", 0x00AF},
      {"deg", 0x00B0}, {"plusmn", 0x00B1}, {"sup2", 0x00B2}, {"sup3", 0x00B3},
      {"acute", 0x00B4}, {"micro", 0x00B5}, {"para", 0x00B6}, {"middot", 0x00B7},
      {"cedil", 0x00B8}, {"sup1", 0x00B9}, {"ordm", 0x00BA}, {"raquo", 0x00BB},
      {"frac14", 0x00BC}, {"frac12", 0x00BD}, {"frac34", 0x00BE}, {"iquest", 0x00BF},
      {"times", 0x00D7}, {"divide", 0x00F7}, {"oslash", 0x00F8},
      {"ensp", 0x2002}, {"emsp", 0x2003}, {"thinsp", 0x2009}, {"zwnj", 0x200C},
      {"zwj", 0x200D}, {"lrm", 0x200E}, {"rlm", 0x200F}, {"ndash", 0x2013},
      {"mdash", 0x2014}, {"lsquo", 0x2018}, {"rsquo", 0x2019}, {"sbquo", 0x201A},
      {"ldquo", 0x201C}, {"rdquo", 0x201D}, {"bdquo", 0x201E}, {"dagger", 0x2020},
      {"Dagger", 0x2021}, {"bull", 0x2022}, {"hellip", 0x2026}, {"permil", 0x2030},
      {"prime", 0x2032}, {"Prime", 0x2033}, {"lsaquo", 0x2039}, {"rsaquo", 0x203A},
      {"oline", 0x203E}, {"frasl", 0x2044}, {"euro", 0x20AC}, {"trade", 0x2122},
      {"larr", 0x2190}, {"uarr", 0x2191}, {"rarr", 0x2192}, {"darr", 0x2193},
      {"harr", 0x2194}, {"minus", 0x2212}, {"lowast", 0x2217}, {"radic", 0x221A},
      {"asymp", 0x2248}, {"ne", 0x2260}, {"le", 0x2264}, {"ge", 0x2265}};
  auto it = table.find(name);
  return it == table.end() ? 0u : it->second;
}
void emit_utf8(std::string& out, std::vector<std::size_t>& map, std::uint32_t cp, std::size_t a, std::size_t b) {
  char bytes[4];
  std::size_t n = 0;
  if (cp <= 0x7f) { bytes[n++] = char(cp); }
  else if (cp <= 0x7ff) { bytes[n++] = char(0xc0 | (cp >> 6)); bytes[n++] = char(0x80 | (cp & 63)); }
  else if (cp <= 0xffff) { bytes[n++] = char(0xe0 | (cp >> 12)); bytes[n++] = char(0x80 | ((cp >> 6) & 63)); bytes[n++] = char(0x80 | (cp & 63)); }
  else { bytes[n++] = char(0xf0 | (cp >> 18)); bytes[n++] = char(0x80 | ((cp >> 12) & 63)); bytes[n++] = char(0x80 | ((cp >> 6) & 63)); bytes[n++] = char(0x80 | (cp & 63)); }
  for (std::size_t k = 0; k < n; ++k) {
    out.push_back(bytes[k]);
    map.push_back(k + 1 == n ? b : a);
  }
}
bool is_identity_utf8_no_amp(std::string_view raw) {
  for (std::size_t i = 0; i < raw.size();) {
    const auto lead = static_cast<unsigned char>(raw[i]);
    if (lead == '&') return false;
    if (lead <= 0x7f) { ++i; continue; }
    std::size_t count = 0;
    std::uint32_t cp = 0;
    if (lead >= 0xc2 && lead <= 0xdf) { count = 2; cp = lead & 0x1f; }
    else if (lead >= 0xe0 && lead <= 0xef) { count = 3; cp = lead & 0x0f; }
    else if (lead >= 0xf0 && lead <= 0xf4) { count = 4; cp = lead & 0x07; }
    else return false;
    if (i + count > raw.size()) return false;
    for (std::size_t j = 1; j < count; ++j) {
      const auto cb = static_cast<unsigned char>(raw[i + j]);
      if ((cb & 0xc0) != 0x80) return false;
      cp = (cp << 6) | (cb & 0x3f);
    }
    if ((count == 3 && cp < 0x800) || (count == 4 && cp < 0x10000) ||
        (cp >= 0xd800 && cp <= 0xdfff) || cp > 0x10ffff) return false;
    i += count;
  }
  return true;
}
std::string decode_text(std::string_view raw, std::size_t absolute, std::vector<std::size_t>& map) {
  map.clear();
  if (raw.empty()) return {};
  // Fast path: 99%+ of novel text nodes are valid UTF-8 with no entities.
  // Leaving text_source_map empty signals identity mapping (source_begin + i),
  // saving 8 bytes per byte of chapter text and millions of vector pushes.
  if (is_identity_utf8_no_amp(raw)) {
    return std::string(raw);
  }
  std::string out;
  out.reserve(raw.size());
  map.reserve(raw.size() + 1);
  map.push_back(absolute);
  for (std::size_t i = 0; i < raw.size();) {
    if (raw[i] == '&') {
      auto semi = raw.find(';', i + 1);
      if (semi != raw.npos && semi - i < 16) {
        std::string_view ent = raw.substr(i + 1, semi - i - 1);
        std::uint32_t cp = 0;
        bool known = true;
        if (ent == "amp") cp = '&';
        else if (ent == "lt") cp = '<';
        else if (ent == "gt") cp = '>';
        else if (ent == "quot") cp = '"';
        else if (ent == "apos") cp = '\'';
        else if (!ent.empty() && ent[0] == '#') {
          int base = 10;
          auto digits = ent.substr(1);
          if (!digits.empty() && (digits[0] == 'x' || digits[0] == 'X')) {
            base = 16;
            digits.remove_prefix(1);
          }
          auto [ptr, ec] = std::from_chars(digits.data(), digits.data() + digits.size(), cp, base);
          known = ec == std::errc{} && ptr == digits.data() + digits.size() && cp <= 0x10ffff && !(cp >= 0xd800 && cp <= 0xdfff);
        } else {
          auto named = named_entity(ent);
          known = named != 0;
          cp = named;
        }
        if (known) {
          emit_utf8(out, map, cp, absolute + i, absolute + semi + 1);
          i = semi + 1;
          continue;
        }
      }
    }
    const auto lead = static_cast<unsigned char>(raw[i]);
    std::size_t count = 0;
    std::uint32_t cp = 0;
    if (lead <= 0x7f) { count = 1; cp = lead; }
    else if (lead >= 0xc2 && lead <= 0xdf) { count = 2; cp = lead & 0x1f; }
    else if (lead >= 0xe0 && lead <= 0xef) { count = 3; cp = lead & 0x0f; }
    else if (lead >= 0xf0 && lead <= 0xf4) { count = 4; cp = lead & 0x07; }
    bool valid = count > 0 && i + count <= raw.size();
    for (std::size_t j = 1; valid && j < count; ++j) {
      const auto cb = static_cast<unsigned char>(raw[i + j]);
      if ((cb & 0xc0) != 0x80) valid = false;
      else cp = (cp << 6) | (cb & 0x3f);
    }
    if (valid && ((count == 3 && cp < 0x800) || (count == 4 && cp < 0x10000) || (cp >= 0xd800 && cp <= 0xdfff) || cp > 0x10ffff)) valid = false;
    if (valid) {
      for (std::size_t k = 0; k < count; ++k) {
        out.push_back(raw[i + k]);
        map.push_back(absolute + i + k + 1);
      }
      i += count;
    } else {
      emit_utf8(out, map, 0xFFFD, absolute + i, absolute + i + 1);
      ++i;
    }
  }
  return out;
}
inline bool is_void_tag(std::string_view tag) {
  switch (tag.size()) {
    case 2: return tag == "br" || tag == "hr";
    case 3: return tag == "img" || tag == "col" || tag == "wbr";
    case 4: return tag == "meta" || tag == "link" || tag == "area" || tag == "base";
    case 5: return tag == "input" || tag == "embed" || tag == "param" || tag == "track";
    case 6: return tag == "source";
    default: return false;
  }
}
}
Document parse_xhtml(std::string_view s) {
  Document d;
  d.root = std::make_unique<Node>();
  d.root->tag = "#document";
  std::vector<Node*> stack{d.root.get()};
  stack.reserve(32);
  auto append = [&](std::unique_ptr<Node> n) {
    n->parent = stack.back();
    auto* p = n.get();
    stack.back()->children.push_back(std::move(n));
    return p;
  };
  std::size_t i = 0;
  while (i < s.size()) {
    if (s[i] != '<') {
      auto e = s.find('<', i);
      if (e == s.npos) e = s.size();
      auto n = std::make_unique<Node>();
      n->kind = Node::Kind::text;
      n->text = decode_text(s.substr(i, e - i), i, n->text_source_map);
      n->source_begin = i;
      n->source_end = e;
      append(std::move(n));
      i = e;
      continue;
    }
    if (i + 4 <= s.size() && s.compare(i, 4, "<!--") == 0) {
      auto e = s.find("-->", i + 4);
      i = e == s.npos ? s.size() : e + 3;
      continue;
    }
    if (i + 2 <= s.size() && (s.compare(i, 2, "<!") == 0 || s.compare(i, 2, "<?") == 0)) {
      auto e = s.find('>', i + 2);
      i = e == s.npos ? s.size() : e + 1;
      continue;
    }
    std::size_t end = i + 1;
    bool quote = false;
    char q = 0;
    for (; end < s.size(); ++end) {
      char c = s[end];
      if (quote) {
        if (c == q) quote = false;
      } else if (c == '\'' || c == '"') {
        quote = true;
        q = c;
      } else if (c == '>') {
        break;
      }
    }
    if (end == s.size()) {
      d.diagnostics.push_back("unterminated tag at byte " + std::to_string(i));
      break;
    }
    std::size_t p = i + 1;
    bool closing = p < s.size() && s[p] == '/';
    if (closing) ++p;
    while (p < end && space(s[p])) ++p;
    std::size_t ns = p;
    while (p < end && !space(s[p]) && s[p] != '/' && s[p] != '>') ++p;
    std::string tag = lower(s.substr(ns, p - ns));
    if (tag.empty()) { i = end + 1; continue; }
    if (closing) {
      for (std::size_t k = stack.size(); k > 1; --k)
        if (stack[k - 1]->tag == tag) { stack.resize(k - 1); break; }
      i = end + 1;
      continue;
    }
    auto n = std::make_unique<Node>();
    n->tag = std::move(tag);
    n->source_begin = i;
    n->source_end = end + 1;
    while (p < end) {
      while (p < end && (space(s[p]) || s[p] == '/')) ++p;
      if (p >= end) break;
      std::size_t as = p;
      while (p < end && !space(s[p]) && s[p] != '=' && s[p] != '/' && s[p] != '>') ++p;
      if (as == p) { ++p; continue; }
      std::string key = lower(s.substr(as, p - as));
      while (p < end && space(s[p])) ++p;
      std::string val;
      if (p < end && s[p] == '=') {
        ++p;
        while (p < end && space(s[p])) ++p;
        if (p < end && (s[p] == '\'' || s[p] == '"')) {
          char aq = s[p++];
          auto vs = p;
          while (p < end && s[p] != aq) ++p;
          val.assign(s.data() + vs, p - vs);
          if (p < end) ++p;
        } else {
          auto vs = p;
          while (p < end && !space(s[p])) ++p;
          val.assign(s.data() + vs, p - vs);
        }
      }
      n->attrs.emplace(std::move(key), std::move(val));
    }
    const bool self = s[end - 1] == '/' || is_void_tag(n->tag);
    Node* added = append(std::move(n));
    // HTML5 / Blink tree-builder safety cap: bound DOM nesting depth so
    // malformed markup or corrupted/binary spine items can never stack-overflow
    // recursive CSS/layout traversals.
    constexpr std::size_t kMaxDomDepth = 512;
    if (!self && stack.size() < kMaxDomDepth) stack.push_back(added);
    i = end + 1;
  }
  if (stack.size() > 1) d.diagnostics.push_back("unclosed element(s) at end of document");
  return d;
}
}
