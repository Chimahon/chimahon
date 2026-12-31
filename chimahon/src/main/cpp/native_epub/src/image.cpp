#include "image.hpp"

#include <climits>
#include <stdexcept>
#include <string>

#define STB_IMAGE_IMPLEMENTATION
#define STBI_ONLY_JPEG
#define STBI_ONLY_PNG
#define STBI_ONLY_GIF
#include "stb_image.h"

namespace epub {

bool probe_image_size(const std::uint8_t* bytes, std::size_t size, int& width, int& height) {
  width = 0;
  height = 0;
  if (!bytes || size == 0 || size > static_cast<std::size_t>(INT_MAX)) return false;
  int channels = 0;
  if (!stbi_info_from_memory(bytes, static_cast<int>(size), &width, &height, &channels))
    return false;
  return width > 0 && height > 0;
}

bool probe_image_size(const std::vector<std::uint8_t>& bytes, int& width, int& height) {
  return probe_image_size(bytes.data(), bytes.size(), width, height);
}

Image decode_image(const std::uint8_t* bytes, std::size_t size) {
  if (!bytes || size == 0) throw std::runtime_error("image data is empty");
  if (size > static_cast<std::size_t>(INT_MAX)) throw std::runtime_error("image is too large to decode");
  int width = 0, height = 0, channels = 0;
  stbi_uc* pixels = stbi_load_from_memory(bytes, static_cast<int>(size), &width, &height, &channels, 4);
  if (!pixels) {
    const char* reason = stbi_failure_reason();
    throw std::runtime_error(reason ? std::string("cannot decode image: ") + reason : "cannot decode image");
  }
  if (width <= 0 || height <= 0 || std::size_t(width) * std::size_t(height) > (1u << 28)) {
    stbi_image_free(pixels);
    throw std::runtime_error("decoded image has invalid dimensions");
  }
  Image image;
  image.width = width;
  image.height = height;
  image.rgba.assign(pixels, pixels + std::size_t(width) * std::size_t(height) * 4);
  stbi_image_free(pixels);
  return image;
}

Image decode_image(const std::vector<std::uint8_t>& bytes) {
  return decode_image(bytes.data(), bytes.size());
}

Image decode_image(const std::string& bytes) {
  return decode_image(reinterpret_cast<const std::uint8_t*>(bytes.data()), bytes.size());
}

} // namespace epub
