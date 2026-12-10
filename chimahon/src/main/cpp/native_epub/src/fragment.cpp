#include "layout.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <map>
#include <set>
#include <vector>

namespace epub {
namespace {

struct Unit {
  int block{};
  double start{};
  double end{};
  std::size_t order{};
  std::vector<std::size_t> fragments;
  std::vector<std::size_t> images;
};

struct PlacedUnit {
  const Unit* unit{};
  std::size_t page{};
  double delta{};
};

double unit_size(const Unit& unit) { return std::max(0.0, unit.end - unit.start); }

} // namespace

std::vector<LayoutResult> fragment_pages(LayoutResult flow, bool vertical, bool rtl,
                                         double page_width, double page_height) {
  const double page_size = vertical ? page_width : page_height;
  if (page_size <= 0) return {flow};

  std::vector<Unit> units;
  std::vector<int> fragment_unit(flow.fragments.size(), -1);

  auto axis_of = [&](const Fragment& fragment) {
    return vertical ? fragment.bounds.x : fragment.bounds.y;
  };
  auto add_axis = [&](Unit& unit, const Rect& rect) {
    const double start = vertical ? rect.x : rect.y;
    const double end = vertical ? rect.x + rect.width : rect.y + rect.height;
    unit.start = std::min(unit.start, start);
    unit.end = std::max(unit.end, end);
  };

  for (std::size_t index = 0; index < flow.fragments.size(); ++index) {
    const auto& fragment = flow.fragments[index];
    std::size_t unit_index = units.size();
    const bool has_base = fragment.ruby && fragment.base_fragment &&
                          *fragment.base_fragment < index &&
                          fragment_unit[*fragment.base_fragment] >= 0;
    if (has_base) {
      unit_index = std::size_t(fragment_unit[*fragment.base_fragment]);
    } else {
      // Group by overlap on the page axis, not by an exact coordinate. Inline
      // runs with their own font size or emphasis dots shift the axis by a
      // pixel or two; exact keys split those characters into one-character
      // columns, which is what made vertical text fall apart. Requiring true
      // overlap keeps adjacent lines (which only touch) separate.
      const double start = axis_of(fragment);
      const double end = start + (vertical ? fragment.bounds.width : fragment.bounds.height);
      std::size_t found = units.size();
      for (std::size_t candidate = 0; candidate < units.size(); ++candidate) {
        const auto& unit = units[candidate];
        if (start < unit.end - 0.01 && end > unit.start + 0.01) {
          found = candidate;
          break;
        }
      }
      if (found == units.size()) {
        Unit unit;
        unit.block = fragment.block;
        unit.start = start;
        unit.end = end;
        unit.order = units.size();
        units.push_back(std::move(unit));
        unit_index = units.size() - 1;
      } else {
        unit_index = found;
      }
    }
    fragment_unit[index] = int(unit_index);
    auto& unit = units[unit_index];
    if (unit.block != fragment.block) unit.block = -1;
    unit.fragments.push_back(index);
    add_axis(unit, fragment.bounds);
  }

  // Block images form their own units; small inline images join the text line
  // they overlap so a gaiji cannot create a separate page line.
  for (std::size_t index = 0; index < flow.images.size(); ++index) {
    const auto& image = flow.images[index];
    const double start = vertical ? image.bounds.x : image.bounds.y;
    const double end = vertical ? image.bounds.x + image.bounds.width
                                : image.bounds.y + image.bounds.height;
    std::size_t target = units.size();
    // Only gaiji-sized images merge into a text unit. A large illustration
    // merged into a small neighbouring unit dragged that unit (and its text)
    // onto the image's page, overlapping the artwork.
    if (end - start <= 96.0) {
      for (std::size_t u = 0; u < units.size(); ++u) {
        const auto& unit = units[u];
        if (start <= unit.end + 0.5 && end >= unit.start - 0.5 &&
            unit.fragments.size() <= 8) {
          target = u;
          break;
        }
      }
    }
    if (target == units.size()) {
      Unit unit;
      unit.block = image.block;
      unit.start = start;
      unit.end = end;
      unit.order = units.size();
      units.push_back(std::move(unit));
      target = units.size() - 1;
    }
    units[target].images.push_back(index);
    units[target].start = std::min(units[target].start, start);
    units[target].end = std::max(units[target].end, end);
  }

  // A wide image's left edge sits far from its flow position (it is centred
  // in its column), so sorting by start would move following text before
  // it. Image-only units sort by their centre, which tracks flow position.
  auto sort_key = [&](const Unit& u) {
    return (vertical && !u.images.empty() && u.fragments.empty())
               ? u.start + unit_size(u) * 0.5
               : u.start;
  };
  std::sort(units.begin(), units.end(), [&](const Unit& a, const Unit& b) {
    const double ka = sort_key(a), kb = sort_key(b);
    if (ka != kb) {
      if (vertical && rtl) return ka > kb;
      return ka < kb;
    }
    if (a.end != b.end) {
      if (vertical && rtl) return a.end > b.end;
      return a.end < b.end;
    }
    return a.order < b.order;
  });

  std::map<int, std::vector<std::size_t>> block_units;
  for (std::size_t index = 0; index < units.size(); ++index) {
    block_units[units[index].block].push_back(index);
  }

  auto block_measure = [&](int block) {
    double total = 0;
    bool first = true;
    const Unit* previous = nullptr;
    for (std::size_t index : block_units[block]) {
      const auto& unit = units[index];
      if (!first) {
        const double gap = (vertical && rtl)
                               ? std::max(0.0, previous->start - unit.end)
                               : std::max(0.0, unit.start - previous->end);
        total += gap;
      }
      total += unit_size(unit);
      previous = &unit;
      first = false;
    }
    return total;
  };

  std::map<int, double> block_extent;
  for (const auto& [block, indices] : block_units) block_extent[block] = block_measure(block);

  auto block_info = [&](int block) -> const BlockInfo* {
    for (const auto& info : flow.blocks)
      if (info.id == block) return &info;
    return nullptr;
  };

  std::vector<LayoutResult> pages;
  LayoutResult page;
  page.diagnostics = flow.diagnostics;
  std::vector<PlacedUnit> placed;
  double cursor = 0;
  bool has_content = false;
  bool force_break = false;
  const Unit* previous = nullptr;
  std::map<std::size_t, std::size_t> old_to_new;
  std::set<int> block_started;
  std::map<int, int> on_page_count;
  std::map<int, int> block_allowance;

  std::vector<int> pos_in_block(units.size(), 0);
  for (const auto& [block, indices] : block_units) {
    for (std::size_t k = 0; k < indices.size(); ++k) pos_in_block[indices[k]] = int(k);
  }
  auto gap_between = [&](std::size_t prev, std::size_t next) {
    const Unit& a = units[prev];
    const Unit& b = units[next];
    return (vertical && rtl) ? std::max(0.0, a.start - b.end)
                             : std::max(0.0, b.start - a.end);
  };
  // How many of a block's units, from position `pos`, fit starting at cursor.
  auto simulate_fit = [&](int block, int pos, double start_cursor) {
    const auto& indices = block_units[block];
    double c = start_cursor;
    int count = 0;
    for (int k = pos; k < int(indices.size()); ++k) {
      if (k > pos) c += gap_between(indices[size_t(k) - 1], indices[size_t(k)]);
      const double sz = unit_size(units[indices[size_t(k)]]);
      if (count > 0 && c + sz > page_size + 1e-6) break;
      c += sz;
      ++count;
    }
    return count;
  };

  auto remap_ruby = [&]() {
    for (auto& fragment : page.fragments) {
      if (!fragment.ruby || !fragment.base_fragment) continue;
      auto found = old_to_new.find(*fragment.base_fragment);
      if (found == old_to_new.end()) fragment.base_fragment.reset();
      else fragment.base_fragment = found->second;
    }
  };

  auto flush = [&]() {
    if (!has_content) return;
    remap_ruby();
    pages.push_back(std::move(page));
    page = LayoutResult{};
    page.diagnostics = flow.diagnostics;
    cursor = 0;
    has_content = false;
    force_break = false;
    previous = nullptr;
    old_to_new.clear();
    on_page_count.clear();
    block_allowance.clear();
  };

  for (std::size_t unit_index = 0; unit_index < units.size(); ++unit_index) {
    const auto& unit = units[unit_index];
    const double size = unit_size(unit);
    const BlockInfo* info = block_info(unit.block);
    const bool first_in_block = block_started.insert(unit.block).second;
    const bool last_in_block = block_units[unit.block].back() == unit_index;

    if (first_in_block && info && info->break_before == 2 && has_content) flush();
    if (force_break) {
      flush();
      force_break = false;
    }

    if (first_in_block && info && info->break_inside == 1) {
      const double total = block_extent[unit.block];
      if (total > 0 && total <= page_size && has_content) {
        double gap = 0;
        if (previous) {
          if (vertical && rtl) gap = std::max(0.0, previous->start - unit.start);
          else gap = std::max(0.0, unit.start - previous->end);
        }
        if (cursor + gap + total > page_size + 1e-6) flush();
      }
    }

    double gap = 0;
    if (has_content && previous) {
      if (vertical && rtl) gap = std::max(0.0, previous->start - unit.end);
      else gap = std::max(0.0, unit.start - previous->end);
      gap = std::min(gap, page_size);
    }

    // Orphans/widows (CSS initial values are both 2): a block broken across
    // pages keeps at least `orphans` lines at the end of the first page and
    // at least `widows` at the start of the last. Without this a paragraph
    // can strand one character ("た。") at the top of the next page.
    if (info && unit.block >= 0) {
      const int pos = pos_in_block[unit_index];
      const int total = int(block_units[unit.block].size());
      if (first_in_block || on_page_count[unit.block] == 0) {
        int fit = simulate_fit(unit.block, pos, cursor + gap);
        if (first_in_block && fit < info->orphans && total - pos > fit && has_content) {
          flush();
          gap = 0;
          fit = simulate_fit(unit.block, pos, 0);
        }
        const int remaining_after = (total - pos) - fit;
        if (remaining_after > 0 && remaining_after < info->widows) {
          int allow = fit - (info->widows - remaining_after);
          // Holding units back must not itself break the orphan minimum for
          // a block that starts here; move the whole start instead.
          if (allow < std::max(1, info->orphans) && first_in_block && has_content) {
            flush();
            gap = 0;
            fit = simulate_fit(unit.block, pos, 0);
            const int rem2 = (total - pos) - fit;
            allow = rem2 > 0 ? fit - (info->widows - rem2) : fit;
          }
          if (allow >= 1) block_allowance[unit.block] = allow;
        }
      }
      const auto ait = block_allowance.find(unit.block);
      if (ait != block_allowance.end() && has_content &&
          on_page_count[unit.block] >= ait->second) {
        flush();
        gap = 0;
      }
    }

    if (has_content && size <= page_size &&
        cursor + gap + size > page_size + 1e-6) {
      flush();
      gap = 0;
    }

    const double placement = cursor + gap;
    double delta = 0;
    if (vertical) {
      const double x = rtl ? page_width - placement - size : placement;
      delta = x - unit.start;
    } else {
      delta = placement - unit.start;
    }

    page.fragments.reserve(page.fragments.size() + unit.fragments.size());
    page.images.reserve(page.images.size() + unit.images.size());
    for (std::size_t index : unit.fragments) {
      Fragment copy = std::move(flow.fragments[index]);
      if (vertical) {
        copy.bounds.x += delta;
        for (auto& glyph : copy.glyphs) glyph.pen_x += delta;
      } else {
        copy.bounds.y += delta;
        for (auto& glyph : copy.glyphs) glyph.baseline_y += delta;
      }
      old_to_new.emplace(index, page.fragments.size());
      page.fragments.push_back(std::move(copy));
    }
    for (std::size_t index : unit.images) {
      ImagePlacement copy = std::move(flow.images[index]);
      if (vertical) copy.bounds.x += delta;
      else copy.bounds.y += delta;
      page.images.push_back(std::move(copy));
    }

    placed.push_back({&unit, pages.size(), delta});
    cursor += gap + size;
    ++on_page_count[unit.block];
    has_content = true;
    previous = &unit;
    if (last_in_block && info && info->break_after == 2) force_break = true;
  }
  flush();

  if (pages.empty()) {
    LayoutResult empty;
    empty.diagnostics = flow.diagnostics;
    pages.push_back(std::move(empty));
  }

  // Thin border boxes follow the block's first placement.
  for (const auto& box : flow.boxes) {
    auto unit_it = std::find_if(placed.begin(), placed.end(), [&](const PlacedUnit& item) {
      return item.unit->block == box.block;
    });
    if (unit_it == placed.end()) continue;
    Box copy = box;
    if (vertical) copy.rect.x += unit_it->delta;
    else copy.rect.y += unit_it->delta;
    pages[unit_it->page].boxes.push_back(copy);
  }

  // Anchors go to the nearest line/column in the block axis.
  for (const auto& anchor : flow.anchors) {
    const double axis = vertical ? anchor.point.x : anchor.point.y;
    const PlacedUnit* best = nullptr;
    double best_distance = std::numeric_limits<double>::max();
    for (const auto& item : placed) {
      const double start = item.unit->start;
      const double end = item.unit->end;
      const double distance = axis < start ? start - axis : (axis > end ? axis - end : 0);
      if (distance < best_distance) {
        best_distance = distance;
        best = &item;
      }
    }
    if (!best || best_distance > page_size) continue;
    Anchor copy = anchor;
    if (vertical) copy.point.x += best->delta;
    else copy.point.y += best->delta;
    pages[best->page].anchors.push_back(copy);
  }

  return pages;
}

} // namespace epub
