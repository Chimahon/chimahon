#pragma once
#include "dictionary_core.h"
#include <array>
#include <charconv>
#include <cmath>
#include <cstdint>
#include <limits>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace dictionary_core {
enum class Kind : uint8_t { object, array, key, string, number, boolean, null_value };
enum class Field : uint8_t { other, type, tag, content, text, ruby, rt, data, style };
struct Token {
    Kind kind;
    Field field;
    uint16_t reserved = 0;
    uint32_t end, offset, length;
};
enum class OpKind : uint8_t { open, close, text, reading_open, reading_close };
struct Operation { OpKind kind; uint8_t reserved[3]{}; uint32_t token; };
struct SourceRange { uint32_t first, end; bool json; uint32_t first_operation, end_operation; bool card = false; };

inline uint32_t checked_index(size_t size) {
    if (size >= UINT32_MAX) throw std::length_error("Document exceeds 32-bit storage limit");
    return static_cast<uint32_t>(size);
}
inline Field field_name(std::string_view name) {
    if (name == "content") return Field::content;
    if (name == "tag") return Field::tag;
    if (name == "type") return Field::type;
    if (name == "text") return Field::text;
    if (name == "ruby") return Field::ruby;
    if (name == "rt") return Field::rt;
    if (name == "data") return Field::data;
    if (name == "style") return Field::style;
    return Field::other;
}

struct Storage {
    std::vector<Token> tokens;
    std::string strings;
    std::vector<Operation> operations;
    std::vector<SourceRange> sources;
    dc_counts counts{};

    std::string_view value(uint32_t at) const {
        const auto& token = tokens.at(at);
        return std::string_view(strings).substr(token.offset, token.length);
    }
    uint32_t scalar(Kind kind, std::string_view text, Field field = Field::other) {
        const auto at = checked_index(tokens.size());
        const auto offset = checked_index(strings.size());
        checked_index(strings.size() + text.size());
        strings.append(text);
        tokens.push_back({kind, field, 0, at + 1, offset, checked_index(text.size())});
        return at;
    }
    template<class T> void number(T n) {
        std::array<char, 64> buffer;
        auto result = std::to_chars(buffer.data(), buffer.data() + buffer.size(), n);
        if (result.ec != std::errc{}) throw std::runtime_error("Number conversion failed");
        scalar(Kind::number, {buffer.data(), static_cast<size_t>(result.ptr - buffer.data())});
    }
    uint32_t begin(Kind kind) { return scalar(kind, {}); }
    void end(uint32_t at) { tokens[at].end = checked_index(tokens.size()); }

    // Input fields may arrive in any order. Metadata and unknown fields remain
    // on the tape; lowering only follows the content-bearing fields.
    std::array<uint32_t, 9> fields(uint32_t object) const {
        std::array<uint32_t, 9> found;
        found.fill(UINT32_MAX);
        for (auto at = object + 1; at < tokens[object].end;) {
            const auto key = at++;
            if (tokens[key].kind != Kind::key || at >= tokens[object].end)
                throw std::runtime_error("Invalid object tape");
            found[static_cast<uint8_t>(tokens[key].field)] = at;
            at = tokens[at].end;
        }
        return found;
    }
    uint32_t make_element_token(std::string_view tag_name, std::string_view class_name = {}) {
        const auto obj = begin(Kind::object);
        scalar(Kind::key, "tag", Field::tag);
        scalar(Kind::string, tag_name);
        if (!class_name.empty()) {
            scalar(Kind::key, "htmlAttributes");
            const auto attrs = begin(Kind::object);
            scalar(Kind::key, "class");
            scalar(Kind::string, class_name);
            end(attrs);
        }
        end(obj);
        return obj;
    }

    void lower(uint32_t at, size_t depth = 0, std::string_view parent_tag = {}) {
        if (depth > 512) throw std::length_error("Glossary nesting exceeds 512");
        const auto kind = tokens[at].kind;
        const auto token_end = tokens[at].end;
        const auto token_length = tokens[at].length;
        if (kind == Kind::array) {
            std::vector<uint32_t> children;
            bool all_strings = true;
            for (auto child = at + 1; child < token_end; child = tokens[child].end) {
                children.push_back(child);
                if (tokens[child].kind != Kind::string) all_strings = false;
            }
            const bool is_block_parent = parent_tag.empty() || parent_tag == "div" || parent_tag == "section" || parent_tag == "article";
            bool all_structured_wrappers = children.size() > 1 && depth == 0;
            if (all_structured_wrappers) {
                for (const uint32_t child : children) {
                    if (tokens[child].kind != Kind::object) { all_structured_wrappers = false; break; }
                    const auto t = fields(child)[static_cast<uint8_t>(Field::type)];
                    if (t == UINT32_MAX || value(t) != "structured-content") { all_structured_wrappers = false; break; }
                }
            }
            if ((all_strings && children.size() > 1 && is_block_parent) || all_structured_wrappers) {
                const auto ul_token = make_element_token("ul", "glossary-list");
                ++counts.elements;
                ++counts.lists;
                operations.push_back({OpKind::open, {}, ul_token});
                for (const uint32_t child : children) {
                    const auto li_token = make_element_token("li");
                    ++counts.elements;
                    operations.push_back({OpKind::open, {}, li_token});
                    lower(child, depth + 1, "li");
                    operations.push_back({OpKind::close, {}, li_token});
                }
                operations.push_back({OpKind::close, {}, ul_token});
                return;
            }
            const std::string next_parent(parent_tag);
            for (const uint32_t child : children) lower(child, depth + 1, next_parent);
            return;
        }
        if (kind == Kind::string || kind == Kind::number || kind == Kind::boolean) {
            operations.push_back({OpKind::text, {}, at});
            counts.text_bytes += token_length;
            return;
        }
        if (kind != Kind::object) return;
        const auto members = fields(at);
        const auto data = members[static_cast<uint8_t>(Field::data)];
        if(data != UINT32_MAX && tokens[data].kind == Kind::object) {
            const auto data_content = fields(data)[static_cast<uint8_t>(Field::content)];
            if(data_content != UINT32_MAX && value(data_content) == "attribution") return;
        }
        const auto tag = members[static_cast<uint8_t>(Field::tag)];
        const auto type = members[static_cast<uint8_t>(Field::type)];
        const auto text = members[static_cast<uint8_t>(Field::text)];
        const auto ruby = members[static_cast<uint8_t>(Field::ruby)];
        const auto content = members[static_cast<uint8_t>(Field::content)];
        const auto tag_name = tag == UINT32_MAX ? std::string_view{} : value(tag);
        const auto type_name = type == UINT32_MAX ? std::string_view{} : value(type);
        const bool wrapper = type_name == "structured-content";
        const bool is_rt = tag_name == "rt";
        const std::string child_parent = wrapper ? std::string(parent_tag)
            : (tag_name.empty() ? std::string("span") : std::string(tag_name));
        if (!wrapper) {
            ++counts.elements;
            if (tag_name == "ruby" || ruby != UINT32_MAX) ++counts.ruby_groups;
            if (is_rt) ++counts.ruby_readings;
            if (tag_name == "table") ++counts.tables;
            if (tag_name == "tr") ++counts.rows;
            if (tag_name == "td" || tag_name == "th") ++counts.cells;
            if (tag_name == "ol" || tag_name == "ul") ++counts.lists;
            operations.push_back({is_rt ? OpKind::reading_open : OpKind::open, {}, at});
        }
        if (text != UINT32_MAX) lower(text, depth + 1, child_parent);
        else if (ruby != UINT32_MAX && tokens[ruby].kind == Kind::object) {
            const auto ruby_members = fields(ruby);
            const auto base = ruby_members[static_cast<uint8_t>(Field::text)];
            const auto reading = ruby_members[static_cast<uint8_t>(Field::rt)];
            if (base != UINT32_MAX) lower(base, depth + 1, child_parent);
            if (reading != UINT32_MAX) {
                ++counts.ruby_readings;
                operations.push_back({OpKind::reading_open, {}, reading});
                lower(reading, depth + 1, "rt");
                operations.push_back({OpKind::reading_close, {}, reading});
            }
        } else if (content != UINT32_MAX) lower(content, depth + 1, child_parent);
        if (!wrapper) operations.push_back({is_rt ? OpKind::reading_close : OpKind::close, {}, at});
    }
    void finish_source(uint32_t first, bool json) {
        const auto first_operation = checked_index(operations.size());
        lower(first);
        sources.push_back({first, checked_index(tokens.size()), json, first_operation, checked_index(operations.size())});
    }
    void finish() {
        counts.sources = sources.size();
        counts.json_tokens = tokens.size();
        counts.operations = operations.size();
    }
    uint64_t digest() const {
        uint64_t hash = 14695981039346656037ull;
        auto add = [&](uint64_t n) {
            for (unsigned i = 0; i < 8; ++i) { hash ^= (n >> (8 * i)) & 255; hash *= 1099511628211ull; }
        };
        for (const auto& t : tokens) {
            add(static_cast<uint8_t>(t.kind)); add(static_cast<uint8_t>(t.field));
            add(t.end); add(t.offset); add(t.length);
        }
        for (unsigned char c : strings) { hash ^= c; hash *= 1099511628211ull; }
        for (const auto& op : operations) { add(static_cast<uint8_t>(op.kind)); add(op.token); }
        for (const auto& source : sources) { add(source.first); add(source.end); add(source.json); }
        return hash;
    }
};
}

struct dc_document { dictionary_core::Storage storage; };
