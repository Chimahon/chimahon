#ifndef DC_CSS_COLOR_HPP
#define DC_CSS_COLOR_HPP
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <string_view>

namespace dictionary_core {
/* CSS colour parsing shared by the drawing plan and the prepared-document style
 * snapshot. Returns ARGB; `fallback` is returned for unsupported input. */
inline uint32_t css_color(std::string_view value, uint32_t fallback, unsigned depth = 0) {
    if (depth > 32)
        return fallback;
    auto trim = [](std::string_view s) {
        const auto first = s.find_first_not_of(" \r\n\t");
        return first == s.npos ? std::string_view{} : s.substr(first, s.find_last_not_of(" \r\n\t") - first + 1);
    };
    value = trim(value);
    if (value.empty())
        return fallback;
    auto ascii_lower = [](char c) -> char {
        return (c >= 'A' && c <= 'Z') ? static_cast<char>(c + 32) : c;
    };
    auto starts_with_ci = [&](std::string_view prefix) -> bool {
        if (value.size() < prefix.size())
            return false;
        for (size_t i = 0; i < prefix.size(); ++i)
            if (ascii_lower(value[i]) != prefix[i])
                return false;
        return true;
    };
    if (value[0] == '#') {
        auto hex = [](char c) -> int {
            if (c >= '0' && c <= '9')
                return c - '0';
            if (c >= 'a' && c <= 'f')
                return c - 'a' + 10;
            if (c >= 'A' && c <= 'F')
                return c - 'A' + 10;
            return -1;
        };
        uint32_t n = 0;
        for (char c : value.substr(1)) {
            int d = hex(c);
            if (d < 0)
                return fallback;
            n = (n << 4) | d;
        }
        if (value.size() == 4 || value.size() == 5) {
            uint32_t r = (n >> (value.size() == 5 ? 12 : 8)) & 15, g = (n >> (value.size() == 5 ? 8 : 4)) & 15,
                     b = (n >> (value.size() == 5 ? 4 : 0)) & 15, a = value.size() == 5 ? n & 15 : 15;
            return (a * 17 << 24) | (r * 17 << 16) | (g * 17 << 8) | b * 17;
        }
        if (value.size() == 7)
            return 0xff000000 | n;
        if (value.size() == 9)
            return (n >> 8) | (n << 24);
    }
    // Case-insensitive keyword matching (currentcolor, transparent, and all 148 CSS Color 4 named colors).
    if (value.size() <= 32 && value.find('(') == value.npos) {
        char buf[32];
        for (size_t i = 0; i < value.size(); ++i)
            buf[i] = ascii_lower(value[i]);
        const std::string_view lower(buf, value.size());
        if (lower == "currentcolor")
            return fallback;
        if (lower == "transparent")
            return 0;
        struct Name {
            std::string_view name;
            uint32_t value;
        };
        static constexpr std::array<Name, 148> names = {{
            {"aliceblue", 0xfff0f8ff}, {"antiquewhite", 0xfffaebd7}, {"aqua", 0xff00ffff},
            {"aquamarine", 0xff7fffd4}, {"azure", 0xfff0ffff}, {"beige", 0xfff5f5dc},
            {"bisque", 0xffffe4c4}, {"black", 0xff000000}, {"blanchedalmond", 0xffffebcd},
            {"blue", 0xff0000ff}, {"blueviolet", 0xff8a2be2}, {"brown", 0xffa52a2a},
            {"burlywood", 0xffdeb887}, {"cadetblue", 0xff5f9ea0}, {"chartreuse", 0xff7fff00},
            {"chocolate", 0xffd2691e}, {"coral", 0xffff7f50}, {"cornflowerblue", 0xff6495ed},
            {"cornsilk", 0xfffff8dc}, {"crimson", 0xffdc143c}, {"cyan", 0xff00ffff},
            {"darkblue", 0xff00008b}, {"darkcyan", 0xff008b8b}, {"darkgoldenrod", 0xffb8860b},
            {"darkgray", 0xffa9a9a9}, {"darkgreen", 0xff006400}, {"darkgrey", 0xffa9a9a9},
            {"darkkhaki", 0xffbdb76b}, {"darkmagenta", 0xff8b008b}, {"darkolivegreen", 0xff556b2f},
            {"darkorange", 0xffff8c00}, {"darkorchid", 0xff9932cc}, {"darkred", 0xff8b0000},
            {"darksalmon", 0xffe9967a}, {"darkseagreen", 0xff8fbc8f}, {"darkslateblue", 0xff483d8b},
            {"darkslategray", 0xff2f4f4f}, {"darkslategrey", 0xff2f4f4f}, {"darkturquoise", 0xff00ced1},
            {"darkviolet", 0xff9400d3}, {"deeppink", 0xffff1493}, {"deepskyblue", 0xff00bfff},
            {"dimgray", 0xff696969}, {"dimgrey", 0xff696969}, {"dodgerblue", 0xff1e90ff},
            {"firebrick", 0xffb22222}, {"floralwhite", 0xfffffaf0}, {"forestgreen", 0xff228b22},
            {"fuchsia", 0xffff00ff}, {"gainsboro", 0xffdcdcdc}, {"ghostwhite", 0xfff8f8ff},
            {"gold", 0xffffd700}, {"goldenrod", 0xffdaa520}, {"gray", 0xff808080},
            {"green", 0xff008000}, {"greenyellow", 0xffadff2f}, {"grey", 0xff808080},
            {"honeydew", 0xfff0fff0}, {"hotpink", 0xffff69b4}, {"indianred", 0xffcd5c5c},
            {"indigo", 0xff4b0082}, {"ivory", 0xfffffff0}, {"khaki", 0xfff0e68c},
            {"lavender", 0xffe6e6fa}, {"lavenderblush", 0xfffff0f5}, {"lawngreen", 0xff7cfc00},
            {"lemonchiffon", 0xfffffacd}, {"lightblue", 0xffadd8e6}, {"lightcoral", 0xfff08080},
            {"lightcyan", 0xffe0ffff}, {"lightgoldenrodyellow", 0xfffafad2}, {"lightgray", 0xffd3d3d3},
            {"lightgreen", 0xff90ee90}, {"lightgrey", 0xffd3d3d3}, {"lightpink", 0xffffb6c1},
            {"lightsalmon", 0xffffa07a}, {"lightseagreen", 0xff20b2aa}, {"lightskyblue", 0xff87cefa},
            {"lightslategray", 0xff778899}, {"lightslategrey", 0xff778899}, {"lightsteelblue", 0xffb0c4de},
            {"lightyellow", 0xffffffe0}, {"lime", 0xff00ff00}, {"limegreen", 0xff32cd32},
            {"linen", 0xfffaf0e6}, {"magenta", 0xffff00ff}, {"maroon", 0xff800000},
            {"mediumaquamarine", 0xff66cdaa}, {"mediumblue", 0xff0000cd}, {"mediumorchid", 0xffba55d3},
            {"mediumpurple", 0xff9370db}, {"mediumseagreen", 0xff3cb371}, {"mediumslateblue", 0xff7b68ee},
            {"mediumspringgreen", 0xff00fa9a}, {"mediumturquoise", 0xff48d1cc}, {"mediumvioletred", 0xffc71585},
            {"midnightblue", 0xff191970}, {"mintcream", 0xfff5fffa}, {"mistyrose", 0xffffe4e1},
            {"moccasin", 0xffffe4b5}, {"navajowhite", 0xffffdead}, {"navy", 0xff000080},
            {"oldlace", 0xfffdf5e6}, {"olive", 0xff808000}, {"olivedrab", 0xff6b8e23},
            {"orange", 0xffffa500}, {"orangered", 0xffff4500}, {"orchid", 0xffda70d6},
            {"palegoldenrod", 0xffeee8aa}, {"palegreen", 0xff98fb98}, {"paleturquoise", 0xffafeeee},
            {"palevioletred", 0xffdb7093}, {"papayawhip", 0xffffefd5}, {"peachpuff", 0xffffdab9},
            {"peru", 0xffcd853f}, {"pink", 0xffffc0cb}, {"plum", 0xffdda0dd},
            {"powderblue", 0xffb0e0e6}, {"purple", 0xff800080}, {"rebeccapurple", 0xff663399},
            {"red", 0xffff0000}, {"rosybrown", 0xffbc8f8f}, {"royalblue", 0xff4169e1},
            {"saddlebrown", 0xff8b4513}, {"salmon", 0xfffa8072}, {"sandybrown", 0xfff4a460},
            {"seagreen", 0xff2e8b57}, {"seashell", 0xfffff5ee}, {"sienna", 0xffa0522d},
            {"silver", 0xffc0c0c0}, {"skyblue", 0xff87ceeb}, {"slateblue", 0xff6a5acd},
            {"slategray", 0xff708090}, {"slategrey", 0xff708090}, {"snow", 0xfffffafa},
            {"springgreen", 0xff00ff7f}, {"steelblue", 0xff4682b4}, {"tan", 0xffd2b48c},
            {"teal", 0xff008080}, {"thistle", 0xffd8bfd8}, {"tomato", 0xffff6347},
            {"turquoise", 0xff40e0d0}, {"violet", 0xffee82ee}, {"wheat", 0xfff5deb3},
            {"white", 0xffffffff}, {"whitesmoke", 0xfff5f5f5}, {"yellow", 0xffffff00},
            {"yellowgreen", 0xff9acd32},
        }};
        static_assert([]() constexpr {
            for (size_t i = 1; i < names.size(); ++i)
                if (!(names[i - 1].name < names[i].name))
                    return false;
            return true;
        }(), "CSS color name table must be strictly sorted");
        auto it = std::lower_bound(names.begin(), names.end(), lower,
                                   [](const Name &n, std::string_view key) { return n.name < key; });
        if (it != names.end() && it->name == lower)
            return it->value;
    }
    if (starts_with_ci("color-mix(") && value.ends_with(')')) {
        std::array<std::string_view, 3> parts{};
        size_t begin = 10, count = 0;
        unsigned nesting = 0;
        for (size_t i = begin; i < value.size() - 1; ++i) {
            if (value[i] == '(')
                ++nesting;
            if (value[i] == ')' && nesting)
                --nesting;
            if (value[i] == ',' && nesting == 0) {
                if (count >= 2)
                    return fallback;
                parts[count++] = trim(value.substr(begin, i - begin));
                begin = i + 1;
            }
        }
        if (count != 2 || parts[0] != "in srgb")
            return fallback;
        parts[2] = trim(value.substr(begin, value.size() - 1 - begin));
        float weights[]{-1, -1};
        uint32_t colors[2]{};
        for (int i = 0; i < 2; ++i) {
            auto part = parts[i + 1];
            if (part.ends_with('%')) {
                auto split = part.find_last_of(" \t\n");
                if (split == part.npos)
                    return fallback;
                std::string number(part.substr(split + 1));
                char *end = nullptr;
                const float parsed = std::strtof(number.c_str(), &end);
                if (end == number.c_str() || !std::isfinite(parsed))
                    return fallback;
                weights[i] = parsed / 100;
                if (weights[i] < 0)
                    return fallback;
                part = trim(part.substr(0, split));
            }
            colors[i] = css_color(part, fallback, depth + 1);
        }
        if (weights[0] < 0 && weights[1] < 0)
            weights[0] = weights[1] = .5f;
        else if (weights[0] < 0)
            weights[0] = std::max(0.f, 1 - weights[1]);
        else if (weights[1] < 0)
            weights[1] = std::max(0.f, 1 - weights[0]);
        const float sum = weights[0] + weights[1];
        if (sum <= 0)
            return 0;
        const float a = (colors[0] >> 24) / 255.f * weights[0] / sum, b = (colors[1] >> 24) / 255.f * weights[1] / sum;
        if (a + b <= 0)
            return 0;
        uint32_t result = static_cast<uint32_t>(std::lround((a + b) * std::min(1.f, sum) * 255)) << 24;
        for (int shift : {16, 8, 0})
            result |= static_cast<uint32_t>(std::lround((((colors[0] >> shift) & 255) * a + ((colors[1] >> shift) & 255) * b) / (a + b))) << shift;
        return result;
    }
    if (starts_with_ci("rgb(") || starts_with_ci("rgba(")) {
        std::string s(value.substr(value.find('(') + 1));
        float channels[4]{0, 0, 0, 1};
        char *p = s.data();
        for (int i = 0; i < 4; ++i) {
            while (*p == ' ' || *p == ',' || *p == '/')
                ++p;
            if (*p == ')' || !*p)
                break;
            char *end;
            float n = std::strtof(p, &end);
            if (end == p)
                return fallback;
            p = end;
            bool percent = *p == '%';
            if (percent)
                ++p;
            channels[i] = i < 3 ? (percent ? n * 2.55f : n) : (percent ? n / 100.f : n);
        }
        auto byte = [](float n) { return static_cast<uint32_t>(std::clamp(std::lround(n), 0l, 255l)); };
        return (byte(channels[3] * 255) << 24) | (byte(channels[0]) << 16) | (byte(channels[1]) << 8) |
               byte(channels[2]);
    }
    if (starts_with_ci("hsl(") || starts_with_ci("hsla(")) {
        std::string s(value.substr(value.find('(') + 1));
        float channels[4]{0, 0, 0, 1};
        char *p = s.data();
        int parsed_count = 0;
        for (int i = 0; i < 4; ++i) {
            while (*p == ' ' || *p == ',' || *p == '/' || *p == '\t')
                ++p;
            if (*p == ')' || !*p)
                break;
            char *end;
            float n = std::strtof(p, &end);
            if (end == p || !std::isfinite(n))
                return fallback;
            p = end;
            if (i == 0) {
                std::string unit;
                while ((*p >= 'a' && *p <= 'z') || (*p >= 'A' && *p <= 'Z'))
                    unit.push_back(ascii_lower(*p++));
                if (unit == "rad")
                    n *= 180.f / 3.14159265358979323846f;
                else if (unit == "grad")
                    n *= 0.9f;
                else if (unit == "turn")
                    n *= 360.f;
                else if (!unit.empty() && unit != "deg")
                    return fallback;
                channels[0] = n;
            } else if (i == 1 || i == 2) {
                if (*p == '%')
                    ++p;
                channels[i] = std::clamp(n / 100.f, 0.f, 1.f);
            } else {
                const bool percent = *p == '%';
                if (percent)
                    ++p;
                channels[3] = std::clamp(percent ? n / 100.f : n, 0.f, 1.f);
            }
            ++parsed_count;
        }
        if (parsed_count < 3)
            return fallback;
        float h = std::fmod(channels[0], 360.f);
        if (h < 0.f)
            h += 360.f;
        const float sat = channels[1], lit = channels[2];
        const float c = (1.f - std::abs(2.f * lit - 1.f)) * sat;
        const float x = c * (1.f - std::abs(std::fmod(h / 60.f, 2.f) - 1.f));
        const float m = lit - c * 0.5f;
        float rf = 0.f, gf = 0.f, bf = 0.f;
        if (h < 60.f) { rf = c; gf = x; }
        else if (h < 120.f) { rf = x; gf = c; }
        else if (h < 180.f) { gf = c; bf = x; }
        else if (h < 240.f) { gf = x; bf = c; }
        else if (h < 300.f) { rf = x; bf = c; }
        else { rf = c; bf = x; }
        auto byte = [](float n) { return static_cast<uint32_t>(std::clamp(std::lround(n), 0l, 255l)); };
        return (byte(channels[3] * 255.f) << 24) | (byte((rf + m) * 255.f) << 16) |
               (byte((gf + m) * 255.f) << 8) | byte((bf + m) * 255.f);
    }
    return fallback;
}
/* Serialise ARGB as the 8-digit CSS form css_color reads (#RRGGBBAA). */
inline std::string css_color_text(uint32_t argb) {
    char text[10];
    std::snprintf(text, sizeof text, "#%02X%02X%02X%02X",
        (argb >> 16) & 255, (argb >> 8) & 255, argb & 255, argb >> 24);
    return text;
}
} // namespace dictionary_core
#endif
