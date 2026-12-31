#include "layout.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <unordered_map>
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

inline double unit_size(const Unit& unit) { return std::max(0.0, unit.end - unit.start); }

inline bool is_whitespace_fragment(const std::string& s) {
  if (s.empty()) return false;
  std::size_t i = 0;
  while (i < s.size()) {
    char32_t cp = 0;
    const unsigned char c0 = static_cast<unsigned char>(s[i]);
    std::size_t len = 1;
    if (c0 < 0x80) cp = c0;
    else if ((c0 & 0xe0) == 0xc0 && i + 1 < s.size()) { cp = ((c0 & 0x1f) << 6) | (static_cast<unsigned char>(s[i + 1]) & 0x3f); len = 2; }
    else if ((c0 & 0xf0) == 0xe0 && i + 2 < s.size()) { cp = ((c0 & 0x0f) << 12) | ((static_cast<unsigned char>(s[i + 1]) & 0x3f) << 6) | (static_cast<unsigned char>(s[i + 2]) & 0x3f); len = 3; }
    else if ((c0 & 0xf8) == 0xf0 && i + 3 < s.size()) { cp = ((c0 & 0x07) << 18) | ((static_cast<unsigned char>(s[i + 1]) & 0x3f) << 12) | ((static_cast<unsigned char>(s[i + 2]) & 0x3f) << 6) | (static_cast<unsigned char>(s[i + 3]) & 0x3f); len = 4; }
    i += len;
    if (cp == ' ' || cp == '\t' || cp == '\r' || cp == '\n' || cp == '\f' ||
        cp == 0x00a0 || cp == 0x200b || cp == 0x3000) continue;
    return false;
  }
  return true;
}

inline bool page_has_visible_content(const LayoutResult& page) {
  if (!page.images.empty()) return true;
  for (const auto& f : page.fragments) {
    if (!is_whitespace_fragment(f.text)) return true;
  }
  return false;
}

} // namespace

std::vector<LayoutResult> fragment_pages(LayoutResult flow, bool vertical, bool rtl,
                                         double page_width, double page_height) {
  const double page_size = vertical ? page_width : page_height;
  if (page_size <= 0) return {flow};

  std::vector<Unit> units;
  std::vector<int> fragment_unit(flow.fragments.size(), -1);

  // 1D spatial bucket index along the page axis: finds the exact minimum
  // overlapping unit index in O(1) amortized time instead of O(F * U).
  const double bucket_size = std::max(16.0, page_size / 32.0);
  const double inv_bucket = 1.0 / bucket_size;
  auto bucket_of = [&](double coord) -> int {
    return static_cast<int>(std::floor(coord * inv_bucket));
  };
  std::unordered_map<int, std::vector<std::size_t>> buckets;
  std::vector<std::pair<int, int>> unit_buckets;
  auto register_unit_buckets = [&](std::size_t uid, double s, double e) {
    const int b0 = bucket_of(s - 0.5);
    const int b1 = bucket_of(e + 0.5);
    if (uid == unit_buckets.size()) {
      unit_buckets.emplace_back(b0, b1);
      for (int b = b0; b <= b1; ++b) buckets[b].push_back(uid);
    } else {
      auto& [old0, old1] = unit_buckets[uid];
      for (int b = b0; b < old0; ++b) buckets[b].push_back(uid);
      for (int b = old1 + 1; b <= b1; ++b) buckets[b].push_back(uid);
      if (b0 < old0) old0 = b0;
      if (b1 > old1) old1 = b1;
    }
  };

  auto axis_of = [&](const Fragment& fragment) {
    return vertical ? fragment.bounds.x : fragment.bounds.y;
  };
  auto add_axis = [&](std::size_t uid, const Rect& rect) {
    auto& unit = units[uid];
    const double start = vertical ? rect.x : rect.y;
    const double end = vertical ? rect.x + rect.width : rect.y + rect.height;
    const double new_start = std::min(unit.start, start);
    const double new_end = std::max(unit.end, end);
    if (new_start != unit.start || new_end != unit.end) {
      unit.start = new_start;
      unit.end = new_end;
      register_unit_buckets(uid, unit.start, unit.end);
    }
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
      const double start = axis_of(fragment);
      const double end = start + (vertical ? fragment.bounds.width : fragment.bounds.height);
      std::size_t found = units.size();
      const int b0 = bucket_of(start);
      const int b1 = bucket_of(end);
      for (int b = b0; b <= b1; ++b) {
        const auto bit = buckets.find(b);
        if (bit == buckets.end()) continue;
        for (const std::size_t candidate : bit->second) {
          if (candidate >= found) continue;
          const auto& unit = units[candidate];
          if (start < unit.end - 0.01 && end > unit.start + 0.01) {
            found = candidate;
            break; // bucket lists are in ascending candidate order
          }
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
        register_unit_buckets(unit_index, start, end);
      } else {
        unit_index = found;
      }
    }
    fragment_unit[index] = int(unit_index);
    auto& unit = units[unit_index];
    if (unit.block != fragment.block) unit.block = -1;
    unit.fragments.push_back(index);
    add_axis(unit_index, fragment.bounds);
  }

  // Block images form their own units; small inline images join the text line
  // they overlap so a gaiji cannot create a separate page line.
  for (std::size_t index = 0; index < flow.images.size(); ++index) {
    const auto& image = flow.images[index];
    const double start = vertical ? image.bounds.x : image.bounds.y;
    const double end = vertical ? image.bounds.x + image.bounds.width
                                : image.bounds.y + image.bounds.height;
    std::size_t target = units.size();
    if (image.is_inline || end - start <= 96.0) {
      const int b0 = bucket_of(start - 0.5);
      const int b1 = bucket_of(end + 0.5);
      double best_overlap = -1.0;
      bool best_same_block = false;
      for (int b = b0; b <= b1; ++b) {
        const auto bit = buckets.find(b);
        if (bit == buckets.end()) continue;
        for (const std::size_t u : bit->second) {
          const auto& unit = units[u];
          if (start < unit.end - 0.5 && end > unit.start + 0.5 &&
              (image.is_inline || unit.fragments.size() <= 8)) {
            const double overlap = std::min(end, unit.end) - std::max(start, unit.start);
            const bool same_block = (image.block >= 0 && unit.block == image.block);
            if (same_block > best_same_block ||
                (same_block == best_same_block && (overlap > best_overlap + 1e-6 ||
                 (std::abs(overlap - best_overlap) <= 1e-6 && u < target)))) {
              best_overlap = overlap;
              best_same_block = same_block;
              target = u;
            }
          }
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
      register_unit_buckets(target, start, end);
    }
    units[target].images.push_back(index);
    const double ns = std::min(units[target].start, start);
    const double ne = std::max(units[target].end, end);
    if (ns != units[target].start || ne != units[target].end) {
      units[target].start = ns;
      units[target].end = ne;
      register_unit_buckets(target, ns, ne);
    }
  }

  // Reading-order start edge: in vertical-rl columns/images flow right-to-left,
  // so every unit's reading start is its right edge (u.end), keeping wide images
  // and narrow text columns strictly monotonic without midpoint inversions.
  auto sort_key = [&](const Unit& u) {
    return (vertical && rtl) ? u.end : u.start;
  };
  std::sort(units.begin(), units.end(), [&](const Unit& a, const Unit& b) {
    const double ka = sort_key(a), kb = sort_key(b);
    if (std::abs(ka - kb) > 0.5) {
      if (vertical && rtl) return ka > kb;
      return ka < kb;
    }
    return a.order < b.order;
  });

  // Flat block indexing: block IDs are >= -1 (shifted by +1).
  int max_block = 0;
  for (const auto& u : units) if (u.block > max_block) max_block = u.block;
  for (const auto& b : flow.blocks) if (b.id > max_block) max_block = b.id;
  for (const auto& bx : flow.boxes) if (bx.block > max_block) max_block = bx.block;
  const std::size_t bslots = std::size_t(max_block) + 2;
  auto bslot = [](int block) -> std::size_t { return block < -1 ? 0 : std::size_t(block + 1); };

  std::vector<const BlockInfo*> block_info_map(bslots, nullptr);
  for (const auto& info : flow.blocks) {
    if (info.id >= -1) block_info_map[bslot(info.id)] = &info;
  }

  std::vector<std::vector<std::size_t>> block_units(bslots);
  std::vector<int> pos_in_block(units.size(), 0);
  for (std::size_t index = 0; index < units.size(); ++index) {
    auto& vec = block_units[bslot(units[index].block)];
    pos_in_block[index] = int(vec.size());
    vec.push_back(index);
  }

  std::vector<double> block_extent(bslots, 0.0);
  for (std::size_t s = 0; s < bslots; ++s) {
    const auto& indices = block_units[s];
    if (indices.empty()) continue;
    double total = 0;
    const Unit* prev = nullptr;
    for (std::size_t idx : indices) {
      const auto& unit = units[idx];
      if (prev) {
        const double gap = (vertical && rtl)
                               ? std::max(0.0, prev->start - unit.end)
                               : std::max(0.0, unit.start - prev->end);
        total += gap;
      }
      total += unit_size(unit);
      prev = &unit;
    }
    block_extent[s] = total;
  }

  std::vector<LayoutResult> pages;
  LayoutResult page;
  std::vector<PlacedUnit> placed;
  placed.reserve(units.size());
  double cursor = 0;
  bool has_content = false;
  bool force_break = false;
  const Unit* previous = nullptr;

  // Flat fragment remap table cleared in O(page.fragments.size()) per flush.
  std::vector<std::size_t> old_to_new(flow.fragments.size(), std::size_t(-1));
  std::vector<std::size_t> touched_frags;
  std::vector<bool> block_started(bslots, false);
  std::vector<int> on_page_count(bslots, 0);
  std::vector<int> block_allowance(bslots, -1);
  std::vector<std::size_t> touched_blocks;
  std::vector<std::size_t> first_placed_for_block(bslots, std::size_t(-1));

  auto gap_between = [&](std::size_t prev, std::size_t next) {
    const Unit& a = units[prev];
    const Unit& b = units[next];
    return (vertical && rtl) ? std::max(0.0, a.start - b.end)
                             : std::max(0.0, b.start - a.end);
  };
  auto simulate_fit = [&](std::size_t slot, int pos, double start_cursor) {
    const auto& indices = block_units[slot];
    double c = start_cursor;
    int count = 0;
    for (int k = pos; k < int(indices.size()); ++k) {
      if (k > pos) c += gap_between(indices[std::size_t(k) - 1], indices[std::size_t(k)]);
      const double sz = unit_size(units[indices[std::size_t(k)]]);
      if (count > 0 && c + sz > page_size + 1e-6) break;
      c += sz;
      ++count;
    }
    return count;
  };

  auto remap_ruby = [&]() {
    for (auto& fragment : page.fragments) {
      if (!fragment.ruby || !fragment.base_fragment) continue;
      const std::size_t orig = *fragment.base_fragment;
      if (orig >= old_to_new.size() || old_to_new[orig] == std::size_t(-1))
        fragment.base_fragment.reset();
      else
        fragment.base_fragment = old_to_new[orig];
    }
  };

  auto flush = [&]() {
    if (!has_content) return;
    if (page_has_visible_content(page)) {
      remap_ruby();
      pages.push_back(std::move(page));
    }
    page = LayoutResult{};
    cursor = 0;
    has_content = false;
    force_break = false;
    previous = nullptr;
    for (const std::size_t orig : touched_frags) old_to_new[orig] = std::size_t(-1);
    touched_frags.clear();
    for (const std::size_t s : touched_blocks) {
      on_page_count[s] = 0;
      block_allowance[s] = -1;
    }
    touched_blocks.clear();
  };

  for (std::size_t unit_index = 0; unit_index < units.size(); ++unit_index) {
    const auto& unit = units[unit_index];
    const std::size_t slot = bslot(unit.block);
    const double size = unit_size(unit);
    const BlockInfo* info = block_info_map[slot];
    const bool first_in_block = !block_started[slot];
    block_started[slot] = true;
    const bool last_in_block = block_units[slot].back() == unit_index;

    if (first_in_block && info && info->break_before == 2 && has_content) flush();
    if (force_break) {
      flush();
      force_break = false;
    }

    if (first_in_block && info && info->break_inside == 1) {
      const double total = block_extent[slot];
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

    if (info && unit.block >= 0) {
      const int pos = pos_in_block[unit_index];
      const int total = int(block_units[slot].size());
      if (first_in_block || on_page_count[slot] == 0) {
        int fit = simulate_fit(slot, pos, cursor + gap);
        if (first_in_block && fit < info->orphans && total - pos > fit && has_content) {
          flush();
          gap = 0;
          fit = simulate_fit(slot, pos, 0);
        }
        const int remaining_after = (total - pos) - fit;
        if (remaining_after > 0 && remaining_after < info->widows) {
          int allow = fit - (info->widows - remaining_after);
          if (allow < std::max(1, info->orphans) && first_in_block && has_content) {
            flush();
            gap = 0;
            fit = simulate_fit(slot, pos, 0);
            const int rem2 = (total - pos) - fit;
            allow = rem2 > 0 ? fit - (info->widows - rem2) : fit;
          }
          if (allow >= 1) {
            if (on_page_count[slot] == 0 && block_allowance[slot] < 0) touched_blocks.push_back(slot);
            block_allowance[slot] = allow;
          }
        }
      }
      if (block_allowance[slot] >= 0 && has_content &&
          on_page_count[slot] >= block_allowance[slot]) {
        flush();
        gap = 0;
      }
    }

    if (has_content && cursor + gap + size > page_size + 1e-6) {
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
      old_to_new[index] = page.fragments.size();
      touched_frags.push_back(index);
      page.fragments.push_back(std::move(copy));
    }
    for (std::size_t index : unit.images) {
      ImagePlacement copy = std::move(flow.images[index]);
      if (vertical) copy.bounds.x += delta;
      else copy.bounds.y += delta;
      page.images.push_back(std::move(copy));
    }

    if (first_placed_for_block[slot] == std::size_t(-1)) {
      first_placed_for_block[slot] = placed.size();
    }
    placed.push_back({&unit, pages.size(), delta});
    cursor += gap + size;
    if (on_page_count[slot] == 0 && block_allowance[slot] < 0) touched_blocks.push_back(slot);
    ++on_page_count[slot];
    has_content = true;
    previous = &unit;
    if (last_in_block && info && info->break_after == 2) force_break = true;
  }
  flush();

  if (pages.empty()) {
    LayoutResult empty;
    pages.push_back(std::move(empty));
  }
  // Keep flow diagnostics on page 0 without deep-copying hundreds of strings
  // onto every single page of a long chapter.
  pages[0].diagnostics = std::move(flow.diagnostics);

  // Place background, gradient, <hr>, and border boxes on the page(s) where
  // their flow coordinates landed. Using unit axis overlap handles container
  // blocks, inline spans, floats merged into shared units, and multi-page boxes.
  for (const auto& box : flow.boxes) {
    if (placed.empty()) continue;
    const double bstart = vertical ? box.rect.x : box.rect.y;
    const double bend = bstart + (vertical ? box.rect.width : box.rect.height);
    std::vector<const PlacedUnit*> hits;
    for (const auto& item : placed) {
      if (item.unit->start < bend - 0.01 && item.unit->end > bstart + 0.01) {
        hits.push_back(&item);
      }
    }
    if (hits.empty()) {
      const std::size_t s = bslot(box.block);
      if (s < first_placed_for_block.size() && first_placed_for_block[s] != std::size_t(-1)) {
        hits.push_back(&placed[first_placed_for_block[s]]);
      } else {
        const PlacedUnit* nearest = nullptr;
        double best_dist = std::numeric_limits<double>::max();
        for (const auto& item : placed) {
          const double d = bend <= item.unit->start ? item.unit->start - bend
                         : (bstart >= item.unit->end ? bstart - item.unit->end : 0.0);
          if (d < best_dist) { best_dist = d; nearest = &item; }
        }
        if (nearest && best_dist <= page_size) hits.push_back(nearest);
      }
    }
    if (hits.empty()) continue;
    std::vector<std::size_t> hit_pages;
    for (const auto* item : hits) {
      if (hit_pages.empty() || hit_pages.back() != item->page) {
        if (std::find(hit_pages.begin(), hit_pages.end(), item->page) == hit_pages.end())
          hit_pages.push_back(item->page);
      }
    }
    if (hit_pages.size() == 1) {
      const PlacedUnit* item = hits.front();
      Box copy = box;
      if (vertical) copy.rect.x += item->delta;
      else copy.rect.y += item->delta;
      pages[item->page].boxes.push_back(copy);
    } else {
      for (const std::size_t p : hit_pages) {
        double p_delta = 0, p_min = std::numeric_limits<double>::max(), p_max = std::numeric_limits<double>::lowest();
        for (const auto* item : hits) {
          if (item->page != p) continue;
          p_delta = item->delta;
          p_min = std::min(p_min, item->unit->start);
          p_max = std::max(p_max, item->unit->end);
        }
        const double clip_s = (p == hit_pages.front()) ? bstart : p_min;
        const double clip_e = (p == hit_pages.back()) ? bend : p_max;
        if (clip_e <= clip_s) continue;
        Box copy = box;
        if (vertical) {
          copy.rect.x = clip_s + p_delta;
          copy.rect.width = clip_e - clip_s;
        } else {
          copy.rect.y = clip_s + p_delta;
          copy.rect.height = clip_e - clip_s;
        }
        pages[p].boxes.push_back(copy);
      }
    }
  }

  // Anchors go to the nearest line/column in the block axis.
  if (!flow.anchors.empty() && !placed.empty()) {
    // Build a start-sorted index for O(log U) anchor lookup while checking
    // neighbors to guarantee exact nearest distance.
    std::vector<std::size_t> by_start(placed.size());
    for (std::size_t i = 0; i < placed.size(); ++i) by_start[i] = i;
    std::sort(by_start.begin(), by_start.end(), [&](std::size_t a, std::size_t b) {
      return placed[a].unit->start < placed[b].unit->start;
    });
    for (const auto& anchor : flow.anchors) {
      const double axis = vertical ? anchor.point.x : anchor.point.y;
      auto it = std::lower_bound(by_start.begin(), by_start.end(), axis, [&](std::size_t idx, double val) {
        return placed[idx].unit->start < val;
      });
      const PlacedUnit* best = nullptr;
      double best_distance = std::numeric_limits<double>::max();
      auto consider = [&](std::size_t pidx) {
        const auto& item = placed[pidx];
        const double start = item.unit->start;
        const double end = item.unit->end;
        const double distance = axis < start ? start - axis : (axis > end ? axis - end : 0);
        if (distance < best_distance || (distance == best_distance && (!best || &item < best))) {
          best_distance = distance;
          best = &item;
        }
      };
      const std::size_t pos = std::size_t(it - by_start.begin());
      const std::size_t lo = pos > 8 ? pos - 8 : 0;
      const std::size_t hi = std::min(by_start.size(), pos + 8);
      for (std::size_t k = lo; k < hi; ++k) consider(by_start[k]);
      if (!best || best_distance > page_size) continue;
      Anchor copy = anchor;
      if (vertical) copy.point.x += best->delta;
      else copy.point.y += best->delta;
      pages[best->page].anchors.push_back(copy);
    }
  }

  // Center standalone single-image pages (covers, full-page illustrations)
  // within the page bounds after flow fragmentation.
  for (auto& pg : pages) {
    bool has_visible_text = false;
    for (const auto& f : pg.fragments) {
      if (!is_whitespace_fragment(f.text)) { has_visible_text = true; break; }
    }
    if (!has_visible_text && pg.boxes.empty() &&
        pg.images.size() == 1 && !pg.images[0].is_inline) {
      auto& im = pg.images[0];
      if (!vertical) {
        if (page_width > 0 && im.bounds.width < page_width - 1.0)
          im.bounds.x = (page_width - im.bounds.width) * 0.5;
        if (page_height > 0 && im.bounds.height < page_height - 1.0)
          im.bounds.y = (page_height - im.bounds.height) * 0.5;
      } else {
        if (page_width > 0 && im.bounds.width < page_width - 1.0)
          im.bounds.x = (page_width - im.bounds.width) * 0.5;
        if (page_height > 0 && im.bounds.height < page_height - 1.0)
          im.bounds.y = (page_height - im.bounds.height) * 0.5;
      }
    }
  }

  return pages;
}

std::vector<LayoutResult> tile_continuous(LayoutResult flow, bool vertical, bool rtl,
                                          double page_width, double page_height) {
  const double page_size = vertical ? page_width : page_height;
  if (page_size <= 0) return {flow};

  double origin_min = std::numeric_limits<double>::max();
  double origin_max = std::numeric_limits<double>::lowest();
  auto include_span = [&](double s, double e) {
    if (!std::isfinite(s) || !std::isfinite(e) || e <= s) return;
    if (s < origin_min) origin_min = s;
    if (e > origin_max) origin_max = e;
  };
  for (const auto& f : flow.fragments) {
    const double s = vertical ? f.bounds.x : f.bounds.y;
    const double e = s + (vertical ? f.bounds.width : f.bounds.height);
    include_span(s, e);
  }
  for (const auto& im : flow.images) {
    const double s = vertical ? im.bounds.x : im.bounds.y;
    const double e = s + (vertical ? im.bounds.width : im.bounds.height);
    include_span(s, e);
  }
  for (const auto& bx : flow.boxes) {
    const double s = vertical ? bx.rect.x : bx.rect.y;
    const double e = s + (vertical ? bx.rect.width : bx.rect.height);
    include_span(s, e);
  }
  if (origin_min >= origin_max) {
    LayoutResult empty;
    empty.diagnostics = std::move(flow.diagnostics);
    return {std::move(empty)};
  }

  const double total_extent = std::max(0.0, origin_max - origin_min);
  const std::size_t num_tiles = std::max<std::size_t>(
      1, static_cast<std::size_t>(std::ceil((total_extent - 1e-6) / page_size)));
  std::vector<LayoutResult> tiles(num_tiles);
  tiles[0].diagnostics = std::move(flow.diagnostics);

  auto to_strip = [&](double s, double e, double& ps, double& pe) {
    if (vertical && rtl) {
      ps = std::max(0.0, origin_max - e);
      pe = std::max(ps, origin_max - s);
    } else {
      ps = std::max(0.0, s - origin_min);
      pe = std::max(ps, e - origin_min);
    }
  };
  auto tile_delta = [&](std::size_t t) -> double {
    if (vertical && rtl) return page_width - origin_max + double(t) * page_size;
    return -origin_min - double(t) * page_size;
  };
  auto tile_range = [&](double ps, double pe, std::size_t& t0, std::size_t& t1) {
    const long long i0 = static_cast<long long>(std::floor(ps / page_size));
    const long long i1 = static_cast<long long>(std::floor(std::max(ps, pe - 1e-6) / page_size));
    t0 = static_cast<std::size_t>(std::clamp<long long>(i0, 0, static_cast<long long>(num_tiles) - 1));
    t1 = static_cast<std::size_t>(std::clamp<long long>(i1, 0, static_cast<long long>(num_tiles) - 1));
  };

  // Track original-to-tile fragment indices only for fragments placed on each tile.
  std::vector<std::unordered_map<std::size_t, std::size_t>> frag_maps(num_tiles);
  for (std::size_t idx = 0; idx < flow.fragments.size(); ++idx) {
    const auto& f = flow.fragments[idx];
    const double s = vertical ? f.bounds.x : f.bounds.y;
    const double e = s + (vertical ? f.bounds.width : f.bounds.height);
    double ps = 0, pe = 0;
    to_strip(s, e, ps, pe);
    std::size_t t0 = 0, t1 = 0;
    tile_range(ps, pe, t0, t1);
    for (std::size_t t = t0; t <= t1; ++t) {
      const double delta = tile_delta(t);
      Fragment copy = f;
      if (vertical) {
        copy.bounds.x += delta;
        for (auto& g : copy.glyphs) g.pen_x += delta;
      } else {
        copy.bounds.y += delta;
        for (auto& g : copy.glyphs) g.baseline_y += delta;
      }
      frag_maps[t].emplace(idx, tiles[t].fragments.size());
      tiles[t].fragments.push_back(std::move(copy));
    }
  }
  for (std::size_t t = 0; t < num_tiles; ++t) {
    const auto& fmap = frag_maps[t];
    for (auto& f : tiles[t].fragments) {
      if (!f.ruby || !f.base_fragment) continue;
      auto it = fmap.find(*f.base_fragment);
      if (it == fmap.end()) f.base_fragment.reset();
      else f.base_fragment = it->second;
    }
  }

  for (const auto& im : flow.images) {
    const double s = vertical ? im.bounds.x : im.bounds.y;
    const double e = s + (vertical ? im.bounds.width : im.bounds.height);
    double ps = 0, pe = 0;
    to_strip(s, e, ps, pe);
    std::size_t t0 = 0, t1 = 0;
    tile_range(ps, pe, t0, t1);
    for (std::size_t t = t0; t <= t1; ++t) {
      const double delta = tile_delta(t);
      ImagePlacement copy = im;
      if (vertical) copy.bounds.x += delta;
      else copy.bounds.y += delta;
      tiles[t].images.push_back(std::move(copy));
    }
  }

  for (const auto& bx : flow.boxes) {
    const double s = vertical ? bx.rect.x : bx.rect.y;
    const double e = s + (vertical ? bx.rect.width : bx.rect.height);
    double ps = 0, pe = 0;
    to_strip(s, e, ps, pe);
    std::size_t t0 = 0, t1 = 0;
    tile_range(ps, pe, t0, t1);
    for (std::size_t t = t0; t <= t1; ++t) {
      const double delta = tile_delta(t);
      Box copy = bx;
      if (vertical) copy.rect.x += delta;
      else copy.rect.y += delta;
      tiles[t].boxes.push_back(std::move(copy));
    }
  }

  for (const auto& anchor : flow.anchors) {
    const double axis = vertical ? anchor.point.x : anchor.point.y;
    double ps = 0, pe = 0;
    to_strip(axis, axis, ps, pe);
    std::size_t t0 = 0, t1 = 0;
    tile_range(ps, pe, t0, t1);
    const double delta = tile_delta(t0);
    Anchor copy = anchor;
    if (vertical) copy.point.x += delta;
    else copy.point.y += delta;
    tiles[t0].anchors.push_back(std::move(copy));
  }

  // Center standalone single-image chapters (covers, color spreads).
  if (num_tiles == 1 && tiles[0].fragments.empty() && tiles[0].boxes.empty() &&
      tiles[0].images.size() == 1 && !tiles[0].images[0].is_inline) {
    auto& im = tiles[0].images[0];
    if (page_width > 0 && im.bounds.width < page_width - 1.0)
      im.bounds.x = (page_width - im.bounds.width) * 0.5;
    if (page_height > 0 && im.bounds.height < page_height - 1.0)
      im.bounds.y = (page_height - im.bounds.height) * 0.5;
  }

  return tiles;
}

} // namespace epub
