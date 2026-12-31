#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace epub {

struct Image {
  int width = 0;
  int height = 0;
  std::vector<std::uint8_t> rgba; // width * height * 4
};

// Reads only the image header for its dimensions (no pixel decode), for
// layout-time size probing. Returns false for unsupported/corrupt data.
bool probe_image_size(const std::uint8_t* bytes, std::size_t size, int& width, int& height);
bool probe_image_size(const std::vector<std::uint8_t>& bytes, int& width, int& height);

// Decodes JPEG/PNG bytes into tightly packed RGBA. Throws on failure.
Image decode_image(const std::uint8_t* bytes, std::size_t size);
Image decode_image(const std::vector<std::uint8_t>& bytes);
Image decode_image(const std::string& bytes);

} // namespace epub
