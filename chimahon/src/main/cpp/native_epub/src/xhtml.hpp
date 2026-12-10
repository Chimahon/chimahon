#pragma once
#include <cstddef>
#include <map>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace epub {
struct Node {
  enum class Kind { element, text } kind{Kind::element};
  std::string tag, text;
  std::map<std::string, std::string> attrs;
  std::size_t source_begin{}, source_end{}; // original UTF-8 byte offsets
  std::vector<std::size_t> text_source_map; // decoded text byte boundaries -> original source byte boundaries
  Node* parent{};
  std::vector<std::unique_ptr<Node>> children;
  std::string attr(std::string_view key) const;
  std::string_view attr_view(std::string_view key) const;
};
struct Document { std::unique_ptr<Node> root; std::vector<std::string> diagnostics; };
Document parse_xhtml(std::string_view source);
}
