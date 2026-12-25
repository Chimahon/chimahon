#include "dictionary_core.h"
#include "drawing_plan.h"
#include "prepared_links.hpp"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <string>
#include <vector>

namespace {

bool is_boundary(uint16_t c) {
    switch (c) {
    case 0x3002: case 0xFF01: case 0xFF1F: case '.':
    case '!': case '?': case '\n': case '\r':
        return true;
    default:
        return false;
    }
}

/* Kotlin Char.isWhitespace */
bool is_space(uint16_t c) {
    const unsigned v = c;
    return v == 0x20 || (v >= 0x09 && v <= 0x0D) || (v >= 0x1C && v <= 0x1F) ||
           v == 0x1680 || (v >= 0x2000 && v <= 0x2006) || (v >= 0x2008 && v <= 0x200A) ||
           v == 0x2028 || v == 0x2029 || v == 0x205F || v == 0x3000;
}

bool same_word(const uint16_t *text, size_t length, const uint16_t *word, size_t word_length) {
    if (word_length > length)
        return false;
    for (size_t i = 0; i < word_length; ++i)
        if (text[i] != word[i])
            return false;
    return true;
}

uint16_t *copy(const uint16_t *text, size_t length, size_t *out_length) {
    if (out_length)
        *out_length = length;
    if (!length)
        return nullptr;
    auto *storage = static_cast<uint16_t *>(std::malloc(length * sizeof(uint16_t)));
    if (storage)
        std::memcpy(storage, text, length * sizeof(uint16_t));
    return storage;
}

uint16_t *utf8_to_utf16(std::string_view input, size_t *out_length) {
    std::vector<uint16_t> out;
    out.reserve(input.size());
    for (size_t i = 0; i < input.size();) {
        uint32_t c = static_cast<uint8_t>(input[i++]);
        unsigned more = 0;
        if (c >= 0xf0) {
            c &= 7;
            more = 3;
        } else if (c >= 0xe0) {
            c &= 15;
            more = 2;
        } else if (c >= 0xc0) {
            c &= 31;
            more = 1;
        }
        while (more--) {
            if (i >= input.size() || (static_cast<uint8_t>(input[i]) & 0xc0) != 0x80) {
                c = 0xfffd;
                break;
            }
            c = (c << 6) | (static_cast<uint8_t>(input[i++]) & 63);
        }
        if (c > 0x10ffff)
            c = 0xfffd;
        if (c > 0xffff) {
            c -= 0x10000;
            out.push_back(static_cast<uint16_t>(0xd800 + (c >> 10)));
            out.push_back(static_cast<uint16_t>(0xdc00 + (c & 1023)));
        } else {
            out.push_back(static_cast<uint16_t>(c));
        }
    }
    return copy(out.data(), out.size(), out_length);
}

} // namespace

int dc_hit_lookup(dc_drawing_plan *plan, uint32_t source, float x, float y,
                  dc_hit_lookup_result *result, dc_error *error) {
    if (result)
        *result = {};
    if (result)
        result->character = -1, result->text_offset = -1, result->offset = -1;
    if (!plan || !result)
        return -1;
    try {
        const auto view = dc_drawing_plan_view(plan);
        if (source >= view.source_count)
            return 0;
        if (const auto href = dictionary_core::lookup_link_at(plan, source, x, y); !href.empty()) {
            result->href = utf8_to_utf16(href, &result->href_length);
            return 1;
        }
        const auto &item = view.sources[source];
        int32_t offset = -1;
        for (uint32_t i = item.first_hit + item.hit_count; i-- > item.first_hit;) {
            const auto &hit = view.hits[i];
            if (x < hit.x || y < hit.y || x >= hit.x + hit.width || y >= hit.y + hit.height)
                continue;
            offset = static_cast<int32_t>(hit.offset);
            break;
        }
        if (offset < 0)
            return 0;
        result->offset = offset;
        if (view.text && static_cast<size_t>(offset) < view.text_count)
            result->character = view.text[offset];

        int32_t body_start = -1, body_count = 0;
        for (size_t i = 0; i < view.context_count; ++i) {
            const auto &context = view.contexts[i];
            if (context.source != source || (context.annotation & 1) != 0)
                continue;
            if (static_cast<uint32_t>(offset) >= context.start &&
                static_cast<uint32_t>(offset) < context.start + context.count) {
                body_start = static_cast<int32_t>(context.start);
                body_count = static_cast<int32_t>(context.count);
                break;
            }
        }
        if (body_start < 0)
            return 1;

        const auto *body = view.text + body_start;
        const int32_t local = offset - body_start;
        const uint16_t *word = nullptr;
        size_t word_length = 0;
        if (!dc_lookup_word_at(body, static_cast<size_t>(body_count), local, &word, &word_length))
            return 1;

        int32_t find = -1;
        const int32_t limit = std::min<int32_t>(local, body_count - static_cast<int32_t>(word_length));
        for (int32_t at = limit; at >= 0; --at) {
            if (same_word(body + at, body_count - at, word, word_length)) {
                find = at;
                break;
            }
        }
        const int32_t lookup_start = find >= 0 && local < find + static_cast<int32_t>(word_length)
                                         ? find
                                         : local;

        int32_t sentence_start = local;
        while (sentence_start > 0 && !is_boundary(body[sentence_start - 1]))
            --sentence_start;
        int32_t sentence_end = local;
        while (sentence_end < body_count && !is_boundary(body[sentence_end]))
            ++sentence_end;
        if (sentence_end < body_count)
            ++sentence_end;
        while (sentence_start < local && is_space(body[sentence_start]))
            ++sentence_start;
        while (sentence_end > sentence_start && is_space(body[sentence_end - 1]))
            --sentence_end;

        result->text_offset = body_start + lookup_start;
        result->sentence_offset = local - sentence_start;
        result->word = copy(word, word_length, &result->word_length);
        result->sentence = copy(body + sentence_start,
                                static_cast<size_t>(sentence_end - sentence_start),
                                &result->sentence_length);
        return 1;
    } catch (const std::exception &failure) {
        if (error)
            std::snprintf(error->message, sizeof(error->message), "%s", failure.what());
        return -1;
    }
}

void dc_hit_lookup_result_destroy(dc_hit_lookup_result *result) {
    if (!result)
        return;
    std::free(result->word);
    std::free(result->sentence);
    std::free(result->href);
    *result = {};
}

int dc_selection_rects(dc_drawing_plan *plan, uint32_t source, uint32_t offset, uint32_t code_points,
                       float **rects, size_t *count) {
    if (rects)
        *rects = nullptr;
    if (count)
        *count = 0;
    if (!plan || !rects || !count)
        return 1;
    const auto view = dc_drawing_plan_view(plan);
    if (source >= view.source_count)
        return 0;
    int32_t body_start = -1, body_count = 0;
    for (size_t i = 0; i < view.context_count; ++i) {
        const auto &context = view.contexts[i];
        if (context.source != source || (context.annotation & 1) != 0)
            continue;
        if (offset >= context.start && offset < context.start + context.count) {
            body_start = static_cast<int32_t>(context.start);
            body_count = static_cast<int32_t>(context.count);
            break;
        }
    }
    if (body_start < 0)
        return 0;
    const int32_t limit = body_start + body_count;
    int32_t end = static_cast<int32_t>(offset);
    uint32_t counted = 0;
    while (end < limit && counted < code_points) {
        const uint32_t unit = view.text[end];
        end += (unit >= 0xD800 && unit <= 0xDBFF && end + 1 < limit &&
                view.text[end + 1] >= 0xDC00 && view.text[end + 1] <= 0xDFFF)
                   ? 2
                   : 1;
        ++counted;
    }
    const auto &item = view.sources[source];
    std::vector<float> out;
    for (uint32_t i = item.first_hit; i < item.first_hit + item.hit_count; ++i) {
        const auto &hit = view.hits[i];
        if (static_cast<int32_t>(hit.offset) < static_cast<int32_t>(offset) ||
            static_cast<int32_t>(hit.offset) >= end)
            continue;
        out.push_back(hit.x);
        out.push_back(hit.y);
        out.push_back(hit.width);
        out.push_back(hit.height);
    }
    if (out.empty())
        return 0;
    auto *storage = static_cast<float *>(std::malloc(out.size() * sizeof(float)));
    if (!storage)
        return 1;
    std::memcpy(storage, out.data(), out.size() * sizeof(float));
    *rects = storage;
    *count = out.size();
    return 1;
}

void dc_selection_rects_destroy(float *rects) { std::free(rects); }

int dc_source_text(dc_drawing_plan *plan, uint32_t source, uint16_t **text, size_t *length) {
    if (text)
        *text = nullptr;
    if (length)
        *length = 0;
    if (!plan || !text || !length)
        return 1;
    const auto view = dc_drawing_plan_view(plan);
    std::u16string out;
    for (size_t i = 0; i < view.context_count; ++i) {
        const auto &context = view.contexts[i];
        if (context.source != source || (context.annotation & 1) != 0)
            continue;
        if (!out.empty())
            out.push_back(u'\n');
        out.append(reinterpret_cast<const char16_t *>(view.text + context.start), context.count);
    }
    if (out.empty())
        return 0;
    *text = copy(reinterpret_cast<const uint16_t *>(out.data()), out.size(), length);
    return *text ? 1 : 2;
}

void dc_source_text_destroy(uint16_t *text) { std::free(text); }

namespace {

/* The non-annotation context of an offset, or -1. */
template <typename View>
int64_t body_context(const View &view, uint32_t source, uint32_t offset) {
    for (size_t i = 0; i < view.context_count; ++i) {
        const auto &context = view.contexts[i];
        if (context.source != source || (context.annotation & 1) != 0)
            continue;
        if (offset >= context.start && offset < context.start + context.count)
            return static_cast<int64_t>(i);
    }
    return -1;
}

template <typename View>
bool is_body_offset(const View &view, uint32_t source, uint32_t offset) {
    return body_context(view, source, offset) >= 0;
}

uint32_t next_char_offset(const uint16_t *text, size_t text_count, uint32_t offset) {
    if (!text || offset >= text_count)
        return offset + 1;
    const uint16_t unit = text[offset];
    if (unit >= 0xD800 && unit <= 0xDBFF && offset + 1 < text_count &&
        text[offset + 1] >= 0xDC00 && text[offset + 1] <= 0xDFFF) {
        return offset + 2;
    }
    return offset + 1;
}

} // namespace

int dc_nearest_char_range(dc_drawing_plan *plan, uint32_t source, float x, float y,
                          int32_t *out_start, int32_t *out_end) {
    if (out_start)
        *out_start = -1;
    if (out_end)
        *out_end = -1;
    if (!plan || !out_start || !out_end)
        return 1;
    const auto view = dc_drawing_plan_view(plan);
    if (source >= view.source_count)
        return 0;
    const auto &item = view.sources[source];
    float best_score = std::numeric_limits<float>::max();
    int32_t best_offset = -1;
    for (uint32_t i = item.first_hit; i < item.first_hit + item.hit_count; ++i) {
        const auto &hit = view.hits[i];
        if (!is_body_offset(view, source, hit.offset))
            continue;
        const float dy = (y < hit.y) ? (hit.y - y)
                       : (y >= hit.y + hit.height) ? (y - (hit.y + hit.height))
                                                   : 0.0f;
        const float dx = (x < hit.x) ? (hit.x - x)
                       : (x >= hit.x + hit.width) ? (x - (hit.x + hit.width))
                                                  : 0.0f;
        const float score = dy * 4.0f + dx;
        if (score < best_score) {
            best_score = score;
            best_offset = static_cast<int32_t>(hit.offset);
            if (score == 0.0f)
                break;
        }
    }
    if (best_offset < 0)
        return 0;
    *out_start = best_offset;
    *out_end = static_cast<int32_t>(next_char_offset(view.text, view.text_count, static_cast<uint32_t>(best_offset)));
    return 1;
}

int dc_source_bounds(dc_drawing_plan *plan, uint32_t source, int32_t *out_start, int32_t *out_end) {
    if (out_start)
        *out_start = -1;
    if (out_end)
        *out_end = -1;
    if (!plan || !out_start || !out_end)
        return 1;
    const auto view = dc_drawing_plan_view(plan);
    if (source >= view.source_count)
        return 0;
    bool found = false;
    uint32_t min_start = std::numeric_limits<uint32_t>::max();
    uint32_t max_end = 0;
    for (size_t i = 0; i < view.context_count; ++i) {
        const auto &context = view.contexts[i];
        if (context.source != source || (context.annotation & 1) != 0 || context.count == 0)
            continue;
        found = true;
        min_start = std::min(min_start, context.start);
        max_end = std::max(max_end, context.start + context.count);
    }
    if (!found || min_start >= max_end)
        return 0;
    *out_start = static_cast<int32_t>(min_start);
    *out_end = static_cast<int32_t>(max_end);
    return 1;
}

int dc_range_rects(dc_drawing_plan *plan, uint32_t source, uint32_t start_offset,
                   uint32_t end_offset, float **rects, size_t *count) {
    if (rects)
        *rects = nullptr;
    if (count)
        *count = 0;
    if (!plan || !rects || !count)
        return 1;
    if (start_offset >= end_offset)
        return 0;
    const auto view = dc_drawing_plan_view(plan);
    if (source >= view.source_count)
        return 0;
    const auto &item = view.sources[source];
    struct RectBox {
        float x, y, w, h;
    };
    std::vector<RectBox> merged;
    for (uint32_t i = item.first_hit; i < item.first_hit + item.hit_count; ++i) {
        const auto &hit = view.hits[i];
        if (hit.offset < start_offset || hit.offset >= end_offset)
            continue;
        if (!is_body_offset(view, source, hit.offset))
            continue;
        if (!merged.empty()) {
            auto &prev = merged.back();
            const float prev_right = prev.x + prev.w;
            const float hit_right = hit.x + hit.width;
            if (std::fabs(prev.y - hit.y) <= 2.5f &&
                std::fabs(prev.h - hit.height) <= 4.0f &&
                hit.x <= prev_right + 6.0f &&
                hit.x >= prev.x - 2.0f) {
                const float new_left = std::min(prev.x, hit.x);
                const float new_top = std::min(prev.y, hit.y);
                const float new_right = std::max(prev_right, hit_right);
                const float new_bottom = std::max(prev.y + prev.h, hit.y + hit.height);
                prev.x = new_left;
                prev.y = new_top;
                prev.w = new_right - new_left;
                prev.h = new_bottom - new_top;
                continue;
            }
        }
        merged.push_back({hit.x, hit.y, hit.width, hit.height});
    }
    if (merged.empty())
        return 0;
    std::vector<float> out;
    out.reserve(merged.size() * 4);
    for (const auto &r : merged) {
        out.push_back(r.x);
        out.push_back(r.y);
        out.push_back(r.w);
        out.push_back(r.h);
    }
    auto *storage = static_cast<float *>(std::malloc(out.size() * sizeof(float)));
    if (!storage)
        return 1;
    std::memcpy(storage, out.data(), out.size() * sizeof(float));
    *rects = storage;
    *count = out.size();
    return 1;
}

int dc_body_characters(dc_drawing_plan *plan, uint32_t source, float **characters, size_t *count) {
    constexpr size_t floats_per_character = 7;
    if (characters)
        *characters = nullptr;
    if (count)
        *count = 0;
    if (!plan || !characters || !count)
        return DC_BODY_ERROR;
    const auto view = dc_drawing_plan_view(plan);
    if (source >= view.source_count || !view.text)
        return DC_BODY_EMPTY;
    const auto &item = view.sources[source];
    if (!item.hit_count)
        return DC_BODY_EMPTY;
    // Each hit produces at most one record. Write directly to the caller-owned buffer.
    constexpr size_t bytes_per_character = floats_per_character * sizeof(float);
    auto *storage = static_cast<float *>(std::calloc(item.hit_count, bytes_per_character));
    if (!storage)
        return DC_BODY_ERROR;
    size_t written = 0;
    int64_t context = -1;
    for (uint32_t i = item.first_hit; i < item.first_hit + item.hit_count; ++i) {
        const auto &hit = view.hits[i];
        // The characters of a paragraph follow each other.
        if (context < 0 || hit.offset - view.contexts[context].start >= view.contexts[context].count)
            context = body_context(view, source, hit.offset);
        if (context < 0 || hit.offset >= view.text_count)
            continue;
        uint32_t code_point = view.text[hit.offset];
        if (next_char_offset(view.text, view.text_count, hit.offset) == hit.offset + 2)
            code_point = 0x10000 + ((code_point - 0xD800) << 10) + (view.text[hit.offset + 1] - 0xDC00);
        const float record[] = {static_cast<float>(hit.offset), static_cast<float>(code_point),
                                static_cast<float>(context), hit.x, hit.y, hit.width, hit.height};
        static_assert(sizeof(record) == bytes_per_character);
        std::memcpy(storage + written, record, sizeof(record));
        written += floats_per_character;
    }
    if (!written) {
        std::free(storage);
        return DC_BODY_EMPTY;
    }
    *characters = storage;
    *count = written;
    return DC_BODY_OK;
}

int dc_range_text(dc_drawing_plan *plan, uint32_t source, uint32_t start_offset,
                  uint32_t end_offset, uint16_t **text, size_t *length) {
    if (text)
        *text = nullptr;
    if (length)
        *length = 0;
    if (!plan || !text || !length)
        return 1;
    if (start_offset >= end_offset)
        return 0;
    const auto view = dc_drawing_plan_view(plan);
    if (source >= view.source_count || !view.text)
        return 0;
    std::u16string out;
    for (size_t i = 0; i < view.context_count; ++i) {
        const auto &context = view.contexts[i];
        if (context.source != source || (context.annotation & 1) != 0)
            continue;
        const uint32_t ctx_start = context.start;
        const uint32_t ctx_end = context.start + context.count;
        const uint32_t s = std::max(ctx_start, start_offset);
        const uint32_t e = std::min(ctx_end, end_offset);
        if (s >= e || e > view.text_count)
            continue;
        if (!out.empty())
            out.push_back(u'\n');
        out.append(reinterpret_cast<const char16_t *>(view.text + s), e - s);
    }
    if (out.empty())
        return 0;
    *text = copy(reinterpret_cast<const uint16_t *>(out.data()), out.size(), length);
    return *text ? 1 : 2;
}
