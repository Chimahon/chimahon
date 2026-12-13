#pragma once
#include "xhtml.hpp"
#include <cstdint>
#include <memory>
#include <string>
#include <vector>
namespace epub {
struct Stylesheet { std::vector<std::string> diagnostics; };
struct CompiledStylesheet {
  struct Impl;
  std::shared_ptr<const Impl> impl;
  std::vector<std::string> diagnostics;
};
CompiledStylesheet compile_css(const std::vector<std::string>& css_sheets,
                               bool collect_diagnostics = true);
void apply_compiled_css(Node& root, const CompiledStylesheet& compiled);
Stylesheet apply_css(Node& root, const std::vector<std::string>& css_sheets);
ComputedStyle style_of(const Node& node);
void clear_style_cache();

// One @font-face declaration. url is still relative to the stylesheet that
// declared it; the caller resolves it against that file.
struct FontFaceSource {
  std::string family; // lower-case, unquoted
  std::string url;
};
std::vector<FontFaceSource> parse_font_faces(const std::string& css);
}
