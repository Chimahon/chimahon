// Pass Humor-Sans.ttf and LiberationMono-Regular.ttf, in that order.
#include "font_engine.hpp"
#include <cassert>
#include <iostream>

int main(int argc, char** argv) {
  assert(argc == 3);
  epub::text::FontFace font(argv[1], 24);
  const auto initial = font.shape("AЖ");
  assert(!initial.at(0).missing && initial.at(1).missing);
  font.set_fallbacks({"/no/such/font", argv[2]});
  const auto shaped = font.shape("AЖ");
  assert(shaped.at(0).id == initial.at(0).id);
  assert(!shaped.at(1).missing && (shaped.at(1).id >> 24) == 2);
  assert(shaped.at(1).cluster_begin == 1 && shaped.at(1).cluster_end == 3);
  assert(font.rasterize(shaped.at(1).id).width > 0);
  assert(!font.shape("Ж", epub::text::Direction::Vertical).at(0).missing);
  std::cout << "Font fallback test passed\n";
}
