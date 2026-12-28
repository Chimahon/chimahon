#include "styled_document.h"
#include "profile.hpp"
#include "prepared_links.hpp"
#include "resolved_style.hpp"
#include "document_storage.hpp"
#include "css_color.hpp"
#include "css_numeric.hpp"
#include "css_nesting.hpp"
#include <lexbor/style/style.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <charconv>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace {
using namespace dictionary_core;
constexpr uint32_t none = UINT32_MAX;
// CSS property sets are small and ordered. Keep them contiguous instead of
// allocating a tree node for every inherited property of every element.
// Insertion invalidates references; interned property sets remain immutable.
class Properties {
    using Values = std::vector<std::pair<std::string, std::string>>;
    Values values;
public:
    using iterator = Values::iterator;
    using const_iterator = Values::const_iterator;
    iterator begin() { return values.begin(); }
    iterator end() { return values.end(); }
    const_iterator begin() const { return values.begin(); }
    const_iterator end() const { return values.end(); }
    void reserve(size_t count) { values.reserve(count); }
    size_t size() const { return values.size(); }
    void push_sorted(std::string_view name, std::string_view value) {
        values.emplace_back(std::string(name), std::string(value));
    }
    void push_sorted(std::string name, std::string value) {
        values.emplace_back(std::move(name), std::move(value));
    }
    iterator find(std::string_view name) {
        auto at=std::lower_bound(values.begin(),values.end(),name,[](const auto& p,std::string_view key){return p.first<key;});
        return at!=values.end() && at->first==name?at:values.end();
    }
    const_iterator find(std::string_view name) const {
        auto at=std::lower_bound(values.begin(),values.end(),name,[](const auto& p,std::string_view key){return p.first<key;});
        return at!=values.end() && at->first==name?at:values.end();
    }
    bool contains(std::string_view name) const { return find(name)!=end(); }
    iterator erase(iterator at) { return values.erase(at); }
    std::string& operator[](std::string_view name) {
        auto at=std::lower_bound(values.begin(),values.end(),name,[](const auto& p,std::string_view key){return p.first<key;});
        if(at==values.end() || at->first!=name)at=values.emplace(at,std::string(name),std::string{});
        return at->second;
    }
    bool operator==(const Properties&) const = default;
};
const lxb_char_t* bytes(std::string_view s) { return reinterpret_cast<const lxb_char_t*>(s.data()); }
void require_status(lxb_status_t status, const char* operation) {
    if (status != LXB_STATUS_OK) throw std::runtime_error(operation);
}
std::string_view trim(std::string_view s) {
    auto start = s.find_first_not_of(" \t\n\r");
    if (start == s.npos) return {};
    return s.substr(start, s.find_last_not_of(" \t\n\r") - start + 1);
}
void kebab_append(std::string& result, std::string_view s) {
    for (char c : s) {
        if (c >= 'A' && c <= 'Z') { result += '-'; result += static_cast<char>(c + 32); }
        else result += c;
    }
}
std::string kebab(std::string_view s) {
    std::string result;
    result.reserve(s.size() + 4);
    kebab_append(result, s);
    return result;
}
bool inherited(std::string_view name) {
    return name.starts_with("--") || name.starts_with("font-") || name == "text-align" || name == "text-indent" || name == "text-transform" ||
        name == "color" || name == "line-height" || name == "white-space" || name == "visibility" ||
        name == "direction" || name == "writing-mode" || name == "word-break" || name == "word-spacing" ||
        name == "letter-spacing" || name == "text-spacing-trim" || name.starts_with("list-style") || name.starts_with("ruby-");
}
std::string_view property(const Properties& p, std::string_view name) {
    auto it = p.find(name); return it == p.end() ? std::string_view{} : std::string_view(it->second);
}
bool space(char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f'; }

struct Dom {
    lxb_html_document_t* value = nullptr;
    Dom() {
        value = lxb_html_document_create();
        if (!value) throw std::bad_alloc();
        try {
            require_status(lxb_style_init(value), "Lexbor style initialization failed");
            constexpr std::string_view shell = "<!doctype html><html><head></head><body></body></html>";
            require_status(lxb_html_document_parse(value, bytes(shell), shell.size()), "DOM initialization failed");
        } catch (...) { lxb_style_destroy(value); lxb_html_document_destroy(value); throw; }
    }
    ~Dom() { lxb_style_destroy(value); lxb_html_document_destroy(value); }
};
lxb_dom_element_t* element(Dom& doc, std::string_view name) {
    auto result = lxb_dom_document_create_element(lxb_dom_interface_document(doc.value), bytes(name), name.size(), nullptr);
    if (!result) throw std::runtime_error("Cannot create structured element");
    return result;
}
void attribute(lxb_dom_element_t* node, std::string_view name, std::string_view value) {
    if (!lxb_dom_element_set_attribute(node, bytes(name), name.size(), bytes(value), value.size()))
        throw std::runtime_error("Cannot assign structured attribute");
}
void append(lxb_dom_node_t* parent, lxb_dom_node_t* child) {
    if (lxb_dom_node_append_child(parent, child) != LXB_DOM_EXCEPTION_OK)
        throw std::runtime_error("Cannot append structured node");
}
uint32_t find(const Storage& s, uint32_t object, std::string_view name) {
    if (s.tokens[object].kind != Kind::object) return none;
    for (auto at = object + 1; at < s.tokens[object].end;) {
        const auto key = at++;
        if (s.value(key) == name) return at;
        at = s.tokens[at].end;
    }
    return none;
}
std::string_view scalar_view(const Storage& s, uint32_t at) {
    if (at == none) return {};
    const auto kind = s.tokens[at].kind;
    if (kind == Kind::string || kind == Kind::number || kind == Kind::boolean) return s.value(at);
    return {};
}
std::string scalar(const Storage& s, uint32_t at) {
    return std::string(scalar_view(s, at));
}
uint32_t positive(const Storage& s, uint32_t object, std::string_view name) {
    const auto value = scalar_view(s, find(s, object, name));
    uint32_t n = 1;
    std::from_chars(value.data(), value.data() + value.size(), n);
    return std::clamp(n, 1u, 1000u);
}

std::string inline_css(const Storage& s, uint32_t object) {
    const auto data = s.fields(object)[static_cast<uint8_t>(Field::style)];
    if (data == none || s.tokens[data].kind != Kind::object) return {};
    constexpr std::string_view supported = "|font-size|line-height|letter-spacing|font-family|font-style|font-weight|color|background|background-color|text-decoration-style|text-decoration-color|text-decoration|text-decoration-line|border|border-color|border-style|border-radius|border-width|clip-path|vertical-align|text-align|text-emphasis|text-shadow|margin|padding|padding-top|padding-left|padding-right|padding-bottom|white-space|word-break|cursor|list-style-type|filter|-webkit-filter|";
    std::string result;
    std::string name;
    std::string needle;
    std::string value;
    for (auto at = data + 1; at < s.tokens[data].end;) {
        const auto key = at++;
        name.clear();
        kebab_append(name, s.value(key));
        value.clear();
        const bool side = name == "margin-top" || name == "margin-right" || name == "margin-bottom" || name == "margin-left";
        if (name == "text-decoration-line" && s.tokens[at].kind == Kind::array) {
            for (auto item = at + 1; item < s.tokens[at].end; item = s.tokens[item].end) {
                if (!value.empty()) value += ' ';
                value.append(scalar_view(s, item));
            }
        } else if (s.tokens[at].kind != Kind::string && !(side && s.tokens[at].kind == Kind::number)) {
            at = s.tokens[at].end;
            continue;
        } else {
            value.assign(scalar_view(s, at));
        }
        if (side && s.tokens[at].kind == Kind::number) value += "em";
        bool ok = side;
        if (!ok && !value.empty()) {
            needle.clear();
            needle.push_back('|');
            needle.append(name);
            needle.push_back('|');
            ok = supported.find(needle) != supported.npos;
        }
        if (ok && !value.empty()) {
            result.append(name);
            result.push_back(':');
            result.append(value);
            result.push_back(';');
        }
        at = s.tokens[at].end;
    }
    return result;
}
void copy_attributes(const Storage& s, uint32_t object, lxb_dom_element_t* target) {
    if (s.tokens[object].kind != Kind::object) return;
    uint32_t html = none, f_href = none, f_title = none, f_lang = none, f_open = none, f_colspan = none, f_rowspan = none;
    for (auto at = object + 1; at < s.tokens[object].end;) {
        const auto key = s.value(at++);
        if (key == "htmlAttributes") html = at;
        else if (key == "href") f_href = at;
        else if (key == "title") f_title = at;
        else if (key == "lang") f_lang = at;
        else if (key == "open") f_open = at;
        else if (key == "colSpan") f_colspan = at;
        else if (key == "rowSpan") f_rowspan = at;
        at = s.tokens[at].end;
    }
    if(html!=none && s.tokens[html].kind==Kind::object)
        for(auto at=html+1;at<s.tokens[html].end;) {
            const auto name = s.value(at++);
            const auto value = s.value(at);
            attribute(target,name,value);
            at=s.tokens[at].end;
        }
    const auto fields = s.fields(object);
    const auto data = fields[static_cast<uint8_t>(Field::data)];
    if (data != none && s.tokens[data].kind == Kind::object) {
        std::string mapped;
        mapped.reserve(32);
        std::string merged;
        for (auto at = data + 1; at < s.tokens[data].end;) {
            const auto key = at++;
            const auto name = s.value(key);
            // DOMStringMap rejects a hyphen followed by a lower-case ASCII letter.
            bool valid = true;
            for (size_t i = 0; i + 1 < name.size(); ++i)
                if (name[i] == '-' && name[i+1] >= 'a' && name[i+1] <= 'z') { valid = false; break; }
            if (valid && s.tokens[at].kind != Kind::null_value) {
                const auto raw = scalar_view(s, at);
                // renderer.js applyDataAttributes() adds data.class values to the element's class
                // list as well as data-sc-class; base.css styles these (.tag, .tag-label, ...).
                if (name == "class") {
                    size_t existing = 0;
                    const auto* current = lxb_dom_element_get_attribute(target, bytes("class"), 5, &existing);
                    merged.clear();
                    if (current && existing) merged.assign(reinterpret_cast<const char*>(current), existing);
                    if (!merged.empty() && !raw.empty()) merged += ' ';
                    merged.append(raw);
                    if (!merged.empty()) attribute(target, "class", merged);
                }
                mapped.assign("data-sc");
                if (!name.empty() && name.front() >= 'a' && name.front() <= 'z') mapped += '-';
                kebab_append(mapped, name);
                attribute(target, mapped, raw);
            }
            at = s.tokens[at].end;
        }
    }
    const std::pair<std::string_view, uint32_t> fixed_attrs[] = {
        {"href", f_href}, {"title", f_title}, {"lang", f_lang},
        {"open", f_open}, {"colspan", f_colspan}, {"rowspan", f_rowspan}
    };
    for (const auto& [mapped_name, at] : fixed_attrs) {
        if (at != none && s.tokens[at].kind != Kind::null_value) {
            const auto val = scalar_view(s, at);
            if (mapped_name == "open" && val != "true") continue;
            attribute(target, mapped_name, val);
        }
    }
    const auto style = inline_css(s, object);
    if (!style.empty()) attribute(target, "style", style);
}
lxb_status_t serialize(const lxb_char_t* data, size_t length, void* context) {
    try { static_cast<std::string*>(context)->append(reinterpret_cast<const char*>(data), length); }
    catch (...) { return LXB_STATUS_ERROR_MEMORY_ALLOCATION; }
    return LXB_STATUS_OK;
}
enum DeclFlags : uint8_t {
    kDeclSpacing = 1 << 0,
    kDeclBorder = 1 << 1,
    kDeclHasVar = 1 << 2,
    kDeclCustom = 1 << 3,
    kDeclImportant = 1 << 4,
    kDeclInherited = 1 << 5,
    kDeclRadius = 1 << 6,
    kDeclBackground = 1 << 7,
};
inline uint8_t classify_decl_flags(std::string_view name, std::string_view value, bool important = false) {
    uint8_t f = 0;
    if (name == "margin" || name == "padding" ||
        (name.size() > 7 && (name.starts_with("margin-") || name.starts_with("padding-")))) f |= kDeclSpacing;
    if (name == "border" || (name.starts_with("border-") && name.find("radius") == std::string_view::npos)) f |= kDeclBorder;
    if (name.ends_with("-radius") && (name.starts_with("border-") || name == "-webkit-border-radius"))
        f |= kDeclRadius;
    if (name == "background" || name == "background-color" || name == "background-image")
        f |= kDeclBackground;
    if (name.starts_with("--")) f |= kDeclCustom;
    else if (value.find("var(") != std::string_view::npos) f |= kDeclHasVar;
    if (important) f |= kDeclImportant;
    if (inherited(name)) f |= kDeclInherited;
    return f;
}
struct Declaration {
    std::string_view value;
    uint32_t specificity;
    size_t offset;
    std::string_view text;
    uint32_t name_id = UINT32_MAX;
    uint8_t flags = 0;
};
/* `text` is the exact signature contribution of this declaration, "<len>:<name><len>:<value>",
   built once per sheet so resolving an element appends one fragment per declaration instead of
   formatting two lengths and four fragments. */
struct DeclarationText { std::string name, value, text; uint8_t flags = 0; };
struct SheetDecl {
    const lxb_css_rule_declaration_t* raw = nullptr;
    std::string name, value, text;
    uint32_t name_id = 0;
    size_t offset = 0;
    uint8_t flags = 0;
};
using DeclarationTexts = std::unordered_map<const lxb_css_rule_declaration_t*, DeclarationText>;
using DeclPtrIndex = std::unordered_map<const lxb_css_rule_declaration_t*, uint32_t>;
void append_length_prefixed(std::string& out, std::string_view part) {
    char digits[24];
    const auto written = std::to_chars(digits, digits + sizeof digits, part.size());
    out.append(digits, written.ptr);
    out.push_back(':');
    out.append(part);
}
DeclarationText declaration_text(const lxb_css_rule_declaration_t* value) {
    DeclarationText result;
    require_status(lxb_css_property_serialize_name(value->u.user, static_cast<lxb_css_property_type_t>(value->type), serialize, &result.name), "Property name serialization failed");
    require_status(lxb_css_property_serialize(value->u.user, static_cast<lxb_css_property_type_t>(value->type), serialize, &result.value), "Property serialization failed");
    result.text.reserve(result.name.size() + result.value.size() + 16);
    append_length_prefixed(result.text, result.name);
    append_length_prefixed(result.text, result.value);
    result.flags = classify_decl_flags(result.name, result.value, value->important != 0);
    return result;
}
struct DeclarationCollector {
    std::vector<std::pair<std::string_view,Declaration>> declarations;
    DeclarationTexts& inline_text;
    const std::vector<SheetDecl>* sheet_decls = nullptr;
    const DeclPtrIndex* sheet_ptr_index = nullptr;
    dc_profile::Span callback_span, slots_span;
    int64_t declaration_count = 0, inline_count = 0;
    bool all_sheet = true;
    void reset() { declarations.clear(); all_sheet = true; }
    bool contains(std::string_view name) const {
        const auto it = std::lower_bound(declarations.begin(), declarations.end(), name,
                                        [](const auto& item, auto key) { return item.first < key; });
        return it != declarations.end() && it->first == name;
    }
};
lxb_status_t declaration(lxb_dom_element_t*, const lxb_css_rule_declaration_t* value, void* context,
                         lxb_css_selector_specificity_t specificity, bool) {
    try {
        auto& collector = *static_cast<DeclarationCollector*>(context);
        dc_profile::open(collector.callback_span);
        ++collector.declaration_count;
        if (collector.sheet_ptr_index && collector.sheet_decls) {
            if (auto it = collector.sheet_ptr_index->find(value); it != collector.sheet_ptr_index->end()) {
                const auto& sd = (*collector.sheet_decls)[it->second];
                collector.declarations.emplace_back(sd.name, Declaration{sd.value, specificity, sd.offset, sd.text, sd.name_id, sd.flags});
                dc_profile::close(collector.callback_span);
                return LXB_STATUS_OK;
            }
        }
        ++collector.inline_count;
        collector.all_sheet = false;
        auto found = collector.inline_text.find(value);
        if (found == collector.inline_text.end())
            found = collector.inline_text.emplace(value, declaration_text(value)).first;
        const auto& text = found->second;
        collector.declarations.emplace_back(text.name, Declaration{text.value, specificity, value->offset.name_begin, text.text, UINT32_MAX, text.flags});
        dc_profile::close(collector.callback_span);
        return LXB_STATUS_OK;
    } catch (...) { return LXB_STATUS_ERROR; }
}
// Physical sides (top, right, bottom, left) in logical start/end order.
struct LogicalSides {
    unsigned block_start, block_end, inline_start, inline_end;
    explicit LogicalSides(const Properties& style) {
        const auto mode = property(style, "writing-mode");
        const bool vertical = mode == "vertical-rl" || mode == "vertical-lr";
        block_start = vertical ? (mode == "vertical-rl" ? 1 : 3) : 0;
        block_end = (block_start + 2) % 4;
        inline_start = vertical ? 0 : 3;
        inline_end = (inline_start + 2) % 4;
        if (property(style, "direction") == "rtl") std::swap(inline_start, inline_end);
    }
};

void expand_spacing(Properties& computed,const DeclarationCollector& collector) {
    for(std::string_view group:{"margin","padding"}) {
        std::vector<std::pair<std::pair<uint32_t,size_t>,std::string_view>> ordered;
        for(const auto& [name,decl]:collector.declarations)if(name==group || (name.size()>group.size() && name.starts_with(group) && name[group.size()]=='-'))ordered.emplace_back(std::pair{decl.specificity,decl.offset},name);
        std::sort(ordered.begin(),ordered.end());
        std::array<std::string,4> sides{};
        const LogicalSides axes(computed);
        for(const auto& [rank,name]:ordered) {
            const auto value=property(computed,name);if(value.empty())continue;
            std::vector<std::string_view> tokens;
            size_t at=0;
            while(at<value.size()) {
                while(at<value.size() && space(value[at]))++at;
                const auto first=at;unsigned depth=0;
                for(;at<value.size();++at){if(value[at]=='(')++depth;if(value[at]==')' && depth)--depth;if(space(value[at]) && depth==0)break;}
                if(at>first)tokens.emplace_back(value.substr(first,at-first));
            }
            if(tokens.empty() || tokens.size()>4)continue;
            if (group == "padding" && std::any_of(tokens.begin(), tokens.end(), [](auto token) {
                return token.starts_with('-') && CssNumeric(token,16,16,100).evaluate().value_or(0) < 0;
            })) continue;
            auto assign=[&](unsigned side,unsigned token){sides[side]=tokens[std::min<size_t>(token,tokens.size()-1)];};
            const auto suffix=name.substr(group.size());
            if(suffix.empty()) {assign(0,0);assign(1,tokens.size()>1?1:0);assign(2,tokens.size()>2?2:0);assign(3,tokens.size()>3?3:tokens.size()>1?1:0);}
            else if(suffix=="-top")assign(0,0);else if(suffix=="-right")assign(1,0);else if(suffix=="-bottom")assign(2,0);else if(suffix=="-left")assign(3,0);
            else if(suffix=="-block"){assign(axes.block_start,0);assign(axes.block_end,1);}
            else if(suffix=="-inline"){assign(axes.inline_start,0);assign(axes.inline_end,1);}
            else if(suffix=="-block-start")assign(axes.block_start,0);else if(suffix=="-block-end")assign(axes.block_end,0);
            else if(suffix=="-inline-start")assign(axes.inline_start,0);else if(suffix=="-inline-end")assign(axes.inline_end,0);
        }
        if(ordered.empty())continue;
        for(const auto& [rank,name]:ordered)if(auto found=computed.find(name);found!=computed.end())computed.erase(found);
        constexpr std::string_view names[]{"-top","-right","-bottom","-left"};
        for(unsigned i=0;i<4;++i)if(!sides[i].empty())computed[std::string(group)+std::string(names[i])]=std::move(sides[i]);
    }
}
std::vector<std::string> css_words(std::string_view value) {
    std::vector<std::string> words;size_t at=0;
    while(at<value.size()) {
        while(at<value.size() && space(value[at]))++at;
        const auto start=at;unsigned depth=0;
        while(at<value.size()) {
            if(value[at]=='(')++depth;
            if(value[at]==')' && depth)--depth;
            if(space(value[at]) && depth==0)break;
            ++at;
        }
        if(at>start)words.emplace_back(value.substr(start,at-start));
    }
    return words;
}
// The drawing plan consumes four clockwise corner radii. Reconcile the
// physical and logical longhands with the shorthand in cascade order.
void expand_radii(Properties& computed, const DeclarationCollector& collector) {
    using Rank = std::pair<uint32_t,size_t>;
    std::vector<std::pair<Rank,std::string_view>> ordered;
    for (const auto& [name, decl] : collector.declarations)
        if (decl.flags & kDeclRadius) ordered.push_back({{decl.specificity,decl.offset},name});
    if (ordered.size() == 1 && ordered.front().second == "border-radius") return;
    std::sort(ordered.begin(), ordered.end());
    const LogicalSides axes(computed);
    auto corner = [](unsigned a, unsigned b) { return (a + 1) % 4 == b ? b : a; };
    const std::pair<std::string_view,unsigned> indices[] = {
        {"border-top-left-radius",0}, {"border-top-right-radius",1},
        {"border-bottom-right-radius",2}, {"border-bottom-left-radius",3},
        {"border-start-start-radius",corner(axes.block_start, axes.inline_start)},
        {"border-start-end-radius",corner(axes.block_start, axes.inline_end)},
        {"border-end-end-radius",corner(axes.block_end, axes.inline_end)},
        {"border-end-start-radius",corner(axes.block_end, axes.inline_start)}
    };
    std::array<std::string,4> corners{"0","0","0","0"};
    for (auto [rank, name] : ordered) {
        const auto words = css_words(property(computed, name));
        if (words.empty()) continue;
        if (name == "border-radius" || name == "-webkit-border-radius") {
            corners[0] = words[0];
            corners[1] = words.size() > 1 ? words[1] : words[0];
            corners[2] = words.size() > 2 ? words[2] : words[0];
            corners[3] = words.size() > 3 ? words[3] : corners[1];
        } else {
            for (auto [longhand, i] : indices) if (name == longhand) corners[i] = words[0];
        }
    }
    computed["border-radius"] = corners[0] + " " + corners[1] + " " + corners[2] + " " + corners[3];
}

void expand_borders(Properties& computed,const DeclarationCollector& collector) {
    std::vector<std::pair<std::pair<uint32_t,size_t>,std::string_view>> ordered;
    for(const auto& [name,decl]:collector.declarations)
        if(name=="border" || (name.starts_with("border-") && name.find("radius")==name.npos))ordered.emplace_back(std::pair{decl.specificity,decl.offset},name);
    if(ordered.empty())return;
    std::sort(ordered.begin(),ordered.end());
    struct Side {std::string width="medium",style="none",color="currentcolor";};
    std::array<Side,4> sides;
    const LogicalSides axes(computed);
    const std::pair<std::string_view, unsigned> edges[] = {
        {"top",0}, {"right",1}, {"bottom",2}, {"left",3},
        {"block-start",axes.block_start}, {"block-end",axes.block_end},
        {"inline-start",axes.inline_start}, {"inline-end",axes.inline_end}
    };
    constexpr std::string_view names[]{"top","right","bottom","left"};
    for(const auto& [rank,name]:ordered) {
        const auto value=property(computed,name);auto tokens=css_words(value);if(tokens.empty())continue;
        std::string_view suffix=name=="border"?std::string_view{}:name.substr(7);
        int side=-1;
        for (const auto& [edge, index] : edges) {
            if (!suffix.starts_with(edge)) continue;
            const auto rest = suffix.substr(edge.size());
            if (!rest.empty() && rest.front() != '-') continue;
            side = index;
            suffix = rest.empty() ? rest : rest.substr(1);
            break;
        }
        auto assign=[&](Side& target,const std::string& token) {
            if(suffix=="width")target.width=token;
            else if(suffix=="style")target.style=token;
            else if(suffix=="color")target.color=token;
        };
        if(!suffix.empty()) {
            if(side>=0)assign(sides[side],tokens[0]);
            else if(suffix=="width" || suffix=="style" || suffix=="color") {
                const size_t indices[]{0,tokens.size()>1?1u:0u,tokens.size()>2?2u:0u,tokens.size()>3?3u:tokens.size()>1?1u:0u};
                for(int i=0;i<4;++i)assign(sides[i],tokens[indices[i]]);
            }
        } else {
            // CSS-wide keywords cannot be mixed with individual border components.
            if (tokens.size() > 1 && std::find(tokens.begin(), tokens.end(), "inherit") != tokens.end()) continue;
            Side shorthand;
            for(const auto& token:tokens) {
                if(token=="none" || token=="hidden" || token=="solid" || token=="dotted" || token=="dashed" || token=="double" ||
                    token=="groove" || token=="ridge" || token=="inset" || token=="outset")shorthand.style=token;
                else if(token=="thin" || token=="medium" || token=="thick" || CssNumeric(token,16,16,0).evaluate(false))shorthand.width=token;
                else shorthand.color=token;
            }
            if(side>=0)sides[side]=shorthand;else sides.fill(shorthand);
        }
    }
    for(int i=0;i<4;++i) {
        const std::string prefix="border-"+std::string(names[i]);
        computed[prefix+"-width"]=(sides[i].style=="none" || sides[i].style=="hidden")?"0px":
            sides[i].width=="thin"?"1px":sides[i].width=="medium"?"3px":sides[i].width=="thick"?"5px":sides[i].width;
        computed[prefix+"-style"]=sides[i].style;computed[prefix+"-color"]=sides[i].color;
    }
}
void expand_background(Properties& computed, const DeclarationCollector& collector) {
    struct Entry {
        std::pair<uint32_t, size_t> rank;
        std::string_view name;
        std::string_view raw_value;
    };
    std::vector<Entry> ordered;
    bool has_shorthand = false;
    for (const auto& [name, decl] : collector.declarations) {
        if (name == "background" || name == "background-color" || name == "background-image") {
            ordered.push_back({{decl.specificity, decl.offset}, name, decl.value});
            if (name == "background") has_shorthand = true;
        }
    }
    if (!has_shorthand || ordered.size() < 2) return;
    std::sort(ordered.begin(), ordered.end(), [](const Entry& a, const Entry& b) {
        return a.rank < b.rank;
    });
    std::string color = "transparent";
    std::string image = "none";
    for (const auto& entry : ordered) {
        const auto value = property(computed, entry.name);
        if (value.empty()) {
            if (entry.raw_value == "initial" || entry.raw_value == "unset") {
                if (entry.name == "background-color") color = "transparent";
                else if (entry.name == "background-image") image = "none";
                else { color = "transparent"; image = "none"; }
            }
            continue;
        }
        if (entry.name == "background-color") {
            color = value;
        } else if (entry.name == "background-image") {
            image = value;
        } else {
            // The background shorthand resets both color and image before applying specified components.
            color = "transparent";
            image = "none";
            for (const auto& token : css_words(value)) {
                if (token == "none" || token == "transparent") continue;
                if (token.starts_with("radial-gradient(") || token.starts_with("linear-gradient(") ||
                    token.starts_with("conic-gradient(") || token.starts_with("url(")) {
                    image = token;
                } else if (dictionary_core::css_color(token, 0x01000001u) != 0x01000001u) {
                    color = token;
                }
            }
        }
    }
    computed["background-color"] = color;
    computed["background-image"] = image;
}
std::string resolve_vars(std::string_view input, const Properties& properties, unsigned depth, uint64_t& unresolved) {
    if (depth > 32) { ++unresolved; return std::string(input); }
    std::string out;
    size_t at = 0;
    while (at < input.size()) {
        const auto begin = input.find("var(", at);
        if (begin == input.npos) { out.append(input.substr(at)); break; }
        out.append(input.substr(at, begin - at));
        size_t end = begin + 4, comma = input.npos;
        unsigned nesting = 1;
        for (; end < input.size() && nesting; ++end) {
            if (input[end] == '(') ++nesting;
            if (input[end] == ')') --nesting;
            if (input[end] == ',' && nesting == 1 && comma == input.npos) comma = end;
        }
        if (nesting) { ++unresolved; out.append(input.substr(begin)); break; }
        const auto key_end = comma == input.npos ? end - 1 : comma;
        const auto key = trim(input.substr(begin + 4, key_end - begin - 4));
        auto found = properties.find(key);
        if (found != properties.end()) out += resolve_vars(found->second, properties, depth + 1, unresolved);
        else if (comma != input.npos) out += resolve_vars(trim(input.substr(comma + 1, end - comma - 2)), properties, depth + 1, unresolved);
        else { ++unresolved; out.append(input.substr(begin, end - begin)); }
        at = end;
    }
    return out;
}
float font_size(std::string_view value, float parent, float root, uint64_t& unresolved) {
    if (value.empty() || value == "inherit") return parent;
    // Chromium's absolute-size keywords at the default 16px medium.
    constexpr std::string_view keywords[]{"xx-small","x-small","small","medium","large","x-large","xx-large","xxx-large"};
    constexpr float sizes[]{9,10,13,16,18,24,32,48};
    for (size_t i = 0; i < std::size(keywords); ++i)
        if (value == keywords[i]) return sizes[i];
    if (value == "smaller") return parent / 1.2f;
    if (value == "larger") return parent * 1.2f;
    if (auto result = CssNumeric(value,parent,root>0?root:16.f,parent).evaluate(false); result && *result >= 0) return *result;
    ++unresolved; return parent;
}
std::string default_display(std::string_view tag) {
    if (tag == "ruby") return "ruby";
    if (tag == "rt") return "ruby-text";
    if (tag == "table") return "table";
    if (tag == "tbody") return "table-row-group";
    if (tag == "thead") return "table-header-group";
    if (tag == "tfoot") return "table-footer-group";
    if (tag == "tr") return "table-row";
    if (tag == "td" || tag == "th") return "table-cell";
    if (tag == "li") return "list-item";
    if (tag == "div" || tag == "p" || tag == "ul" || tag == "ol" || tag == "details" || tag == "summary" || tag == "section") return "block";
    if (tag == "rp") return "none";
    return "inline";
}
/* CSS text-transform. ASCII and Latin-1 are mapped one-to-one except U+00DF, whose uppercase is
   the two-character "SS" in Chromium; other scripts pass through unchanged. capitalize() follows
   CSS word boundaries over ASCII/Latin-1 letters and digits. */
std::string transform_text(std::string_view text, std::string_view transform) {
    if (text.empty() || transform.empty() || transform == "none") return std::string(text);
    auto decode = [&](size_t& at) -> uint32_t {
        const auto lead = static_cast<unsigned char>(text[at]);
        if (lead < 0x80) { ++at; return lead; }
        unsigned extra = lead < 0xE0 ? 1 : lead < 0xF0 ? 2 : 3;
        uint32_t cp = lead & (0x3F >> extra);
        for (unsigned i = 0; i < extra && at + 1 < text.size(); ++i)
            cp = (cp << 6) | (static_cast<unsigned char>(text[++at]) & 0x3F);
        ++at;
        return cp;
    };
    auto append = [](std::string& out, uint32_t cp) {
        if (cp < 0x80) out.push_back(static_cast<char>(cp));
        else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    };
    auto upper = [](uint32_t cp) -> uint32_t {
        if (cp >= 'a' && cp <= 'z') return cp - 32;
        if (cp >= 0xE0 && cp <= 0xFE && cp != 0xF7) return cp - 32;
        return cp;
    };
    auto lower_cp = [](uint32_t cp) -> uint32_t {
        if (cp >= 'A' && cp <= 'Z') return cp + 32;
        if (cp >= 0xC0 && cp <= 0xDE && cp != 0xD7) return cp + 32;
        return cp;
    };
    std::string out;
    out.reserve(text.size() + 8);
    const bool capitalize = transform == "capitalize";
    bool word_start = true;
    for (size_t at = 0; at < text.size();) {
        uint32_t cp = decode(at);
        if (capitalize) {
            const bool word = (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z') ||
                (cp >= '0' && cp <= '9') || (cp >= 0xC0 && cp <= 0xFF && cp != 0xD7 && cp != 0xF7);
            if (word) {
                append(out, word_start ? upper(cp) : cp);
                word_start = false;
            } else {
                append(out, cp);
                // Apostrophes stay inside the word ("don't" -> "Don't"); other punctuation
                // starts a new one, which matches Chromium for the common cases.
                word_start = cp != '\'' && cp != 0x2019;
            }
            continue;
        }
        if (transform == "uppercase") {
            if (cp == 0xDF) { out += "SS"; continue; }
            append(out, upper(cp));
        } else if (transform == "lowercase") append(out, lower_cp(cp));
        else append(out, cp);
    }
    return out;
}
}

namespace {
struct WidthQuery {
    float min = -1, max = -1;
    bool matches(float width) const {
        return (min < 0 && max < 0) || (width > 0 && width >= min && (max < 0 || width <= max));
    }
    bool intersect(std::string_view query) {
        query = trim(query);
        if (!query.starts_with('(') || !query.ends_with(')')) return false;
        query = query.substr(1, query.size() - 2);
        const auto colon = query.find(':');
        if (colon == query.npos) return false;
        const auto name = trim(query.substr(0, colon));
        const auto limit = CssNumeric(trim(query.substr(colon + 1)), 16, 16, 0).evaluate(false);
        if (!limit || *limit < 0 || query.find('%') != query.npos) return false;
        if (name == "max-width") max = max < 0 ? *limit : std::min(max, *limit);
        else if (name == "min-width") min = std::max(min, *limit);
        else return false;
        return true;
    }
};
}

struct RuleCandidate {
    lxb_css_rule_style_t* rule;
    uint32_t first_decl = 0;
    uint32_t decl_count = 0;
    WidthQuery width;
};

/* Fast matcher for the selector subset the dictionary sheets actually use: type, class, id,
   attribute, universal (*), and structural/state pseudo-classes joined by the four combinators.

   lexbor's matcher is a general state machine that costs ~127 ns per (element, rule) even when the
   rule cannot match, because each rule is a separate full-tree walk and each node runs the entry
   stack. Here a rule is compiled once into integer keys, elements are indexed per document into
   key bitsets, and a rule's rightmost compound yields its candidate elements by ANDing those
   bitsets. Only candidates are verified, by walking parent and sibling indices. Anything outside
   the subset (:has, :not, :is, :where, pseudo-elements, namespaces, attribute modifiers) marks the
   rule unsupported and it keeps using lexbor, so output cannot drift. */
namespace fastmatch {
enum class Kind : uint8_t { Tag, Class, Id, Attr };
enum class Comb : uint8_t { Descendant, Child, Sibling, Following };
enum class PseudoKind : uint8_t {
    Root, FirstChild, LastChild, OnlyChild,
    FirstOfType, LastOfType, OnlyOfType,
    NthChild, NthLastChild, NthOfType, NthLastOfType
};
struct Pseudo {
    PseudoKind kind;
    int32_t a = 0;
    int32_t b = 0;
};
struct Key {
    Kind kind = Kind::Tag;
    lxb_css_selector_match_t match = LXB_CSS_SELECTOR_MATCH_EQUAL;
    uint32_t slot = 0;
    std::string_view value;
    bool presence = false;  /* [attr] with no value, lexbor stores value.data == NULL */
};
struct Compound {
    std::vector<Key> keys;
    std::vector<Pseudo> pseudos;
    bool has_root = false;
};
struct Part {
    std::vector<Compound> compounds;  /* leftmost first */
    std::vector<Comb> links;          /* links[i] joins compounds[i] to compounds[i+1] */
    lxb_css_selector_specificity_t specificity = 0;
};
struct Rule { bool supported = false; std::vector<Part> parts; };
struct SvHash {
    using is_transparent = void;
    size_t operator()(std::string_view sv) const noexcept { return std::hash<std::string_view>{}(sv); }
};
struct SvEq {
    using is_transparent = void;
    bool operator()(std::string_view a, std::string_view b) const noexcept { return a == b; }
};
struct Table {
    std::vector<std::string> names;
    std::vector<uint8_t> kinds;
    std::unordered_map<std::string, uint32_t> index;
    /* Read-only fast lookup per Kind populated once in finalize() after names stops growing. */
    std::array<std::unordered_map<std::string_view, uint32_t, SvHash, SvEq>, 4> by_kind;
    uint32_t slot(Kind kind, std::string_view name) {
        std::string key(1, static_cast<char>('0' + static_cast<int>(kind)));
        key.append(name);
        auto found = index.find(key);
        if (found != index.end()) return found->second;
        const auto id = static_cast<uint32_t>(names.size());
        names.emplace_back(name);
        kinds.push_back(static_cast<uint8_t>(kind));
        index.emplace(std::move(key), id);
        return id;
    }
    void finalize() {
        for (auto& m : by_kind) m.clear();
        for (size_t i = 0; i < names.size(); ++i) {
            by_kind[kinds[i]].emplace(std::string_view(names[i]), static_cast<uint32_t>(i));
        }
    }
    uint32_t find(Kind kind, std::string_view name) const noexcept {
        const auto& m = by_kind[static_cast<size_t>(kind)];
        auto it = m.find(name);
        return it == m.end() ? 0xFFFFFFFFu : it->second;
    }
};
/* lexbor compares these legacy HTML attribute values case-insensitively, so a rule using them
   keeps the general matcher. */
bool legacy_attribute(std::string_view name) {
    static constexpr std::string_view names[] = {
        "accept", "accept-charset", "align", "alink", "axis", "bgcolor", "charset", "checked",
        "clear", "codetype", "color", "compact", "declare", "defer", "dir", "direction",
        "disabled", "enctype", "face", "frame", "hreflang", "http-equiv", "lang", "language",
        "link", "media", "method", "multiple", "nohref", "noresize", "noshade", "nowrap",
        "readonly", "rel", "rev", "rules", "scope", "scrolling", "selected", "shape", "target",
        "text", "type", "valign", "valuetype", "vlink"};
    for (const auto candidate : names) if (candidate == name) return true;
    return false;
}
void add_key(Rule& rule, Table& table, Compound& compound, Kind kind,
             lxb_css_selector_match_t match, std::string_view name, std::string_view value,
             bool presence = false) {
    (void)rule;
    Key key{kind, match, table.slot(kind, name), value, presence};
    compound.keys.push_back(key);
}
void compile_list(const lxb_css_selector_list_t* first_list, Table& table, Rule& out) {
    out = Rule{};
    if (!first_list) return;
    bool saw_list = false;
    for (auto* list = first_list; list; list = list->next) {
        if (!list->first || !list->last) return;
        saw_list = true;
        Part part;
        std::vector<Compound> compounds;
        std::vector<Comb> combs;
        Compound current;
        bool branch_impossible = false;
        for (auto* sel = list->last; sel; sel = sel->prev) {
            if (sel->ns.length) return;
            switch (sel->type) {
                case LXB_CSS_SELECTOR_TYPE_ANY:
                    break;
                case LXB_CSS_SELECTOR_TYPE_ELEMENT: {
                    std::string name(reinterpret_cast<const char*>(sel->name.data), sel->name.length);
                    for (auto& c : name) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c + 32);
                    add_key(out, table, current, Kind::Tag, LXB_CSS_SELECTOR_MATCH_EQUAL, name, {});
                    break;
                }
                case LXB_CSS_SELECTOR_TYPE_CLASS: {
                    const std::string_view name(reinterpret_cast<const char*>(sel->name.data), sel->name.length);
                    add_key(out, table, current, Kind::Class, LXB_CSS_SELECTOR_MATCH_EQUAL, name, {});
                    break;
                }
                case LXB_CSS_SELECTOR_TYPE_ID: {
                    const std::string_view name(reinterpret_cast<const char*>(sel->name.data), sel->name.length);
                    add_key(out, table, current, Kind::Id, LXB_CSS_SELECTOR_MATCH_EQUAL, name, {});
                    break;
                }
                case LXB_CSS_SELECTOR_TYPE_ATTRIBUTE: {
                    if (sel->u.attribute.modifier != LXB_CSS_SELECTOR_MODIFIER_UNSET) return;
                    std::string name(reinterpret_cast<const char*>(sel->name.data), sel->name.length);
                    for (auto& c : name) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c + 32);
                    const bool presence = sel->u.attribute.value.data == NULL;
                    const std::string_view value = presence ? std::string_view{}
                        : std::string_view(reinterpret_cast<const char*>(sel->u.attribute.value.data), sel->u.attribute.value.length);
                    if (!presence && value.empty() && sel->u.attribute.match != LXB_CSS_SELECTOR_MATCH_EQUAL) return;
                    if (legacy_attribute(name)) return;
                    add_key(out, table, current, Kind::Attr, sel->u.attribute.match, name, value, presence);
                    break;
                }
                case LXB_CSS_SELECTOR_TYPE_PSEUDO_CLASS: {
                    switch (sel->u.pseudo.type) {
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_ROOT:
                            current.pseudos.push_back({PseudoKind::Root, 0, 0});
                            current.has_root = true;
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FIRST_CHILD:
                            current.pseudos.push_back({PseudoKind::FirstChild, 0, 0});
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_LAST_CHILD:
                            current.pseudos.push_back({PseudoKind::LastChild, 0, 0});
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_ONLY_CHILD:
                            current.pseudos.push_back({PseudoKind::OnlyChild, 0, 0});
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FIRST_OF_TYPE:
                            current.pseudos.push_back({PseudoKind::FirstOfType, 0, 0});
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_LAST_OF_TYPE:
                            current.pseudos.push_back({PseudoKind::LastOfType, 0, 0});
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_ONLY_OF_TYPE:
                            current.pseudos.push_back({PseudoKind::OnlyOfType, 0, 0});
                            break;
                        /* Match lexbor's exact static DOM behavior for :hover/:active/:focus (attribute check). */
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_HOVER:
                            add_key(out, table, current, Kind::Attr, LXB_CSS_SELECTOR_MATCH_EQUAL, "hover", {}, true);
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_ACTIVE:
                            add_key(out, table, current, Kind::Attr, LXB_CSS_SELECTOR_MATCH_EQUAL, "active", {}, true);
                            break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FOCUS:
                            add_key(out, table, current, Kind::Attr, LXB_CSS_SELECTOR_MATCH_EQUAL, "focus", {}, true);
                            break;
                        /* Pseudo-classes that lexbor unconditionally evaluates to false on static DOM. */
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_CURRENT:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_DEFAULT:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FOCUS_VISIBLE:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FOCUS_WITHIN:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FULLSCREEN:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FUTURE:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_IN_RANGE:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_INDETERMINATE:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_INVALID:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_LOCAL_LINK:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_OUT_OF_RANGE:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_PAST:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_SCOPE:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_TARGET:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_TARGET_WITHIN:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_USER_INVALID:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_VALID:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_VISITED:
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_WARNING:
                            branch_impossible = true;
                            break;
                        default:
                            return;
                    }
                    break;
                }
                case LXB_CSS_SELECTOR_TYPE_PSEUDO_CLASS_FUNCTION: {
                    if (sel->u.pseudo.type == LXB_CSS_SELECTOR_PSEUDO_CLASS_FUNCTION_WHERE ||
                        sel->u.pseudo.type == LXB_CSS_SELECTOR_PSEUDO_CLASS_FUNCTION_IS) {
                        auto* inner = static_cast<lxb_css_selector_list_t*>(sel->u.pseudo.data);
                        if (!inner || inner->next || !inner->first || inner->first != inner->last) return;
                        auto* s = inner->first;
                        if (s->ns.length) return;
                        if (s->type == LXB_CSS_SELECTOR_TYPE_ELEMENT) {
                            std::string name(reinterpret_cast<const char*>(s->name.data), s->name.length);
                            for (auto& c : name) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c + 32);
                            add_key(out, table, current, Kind::Tag, LXB_CSS_SELECTOR_MATCH_EQUAL, name, {});
                            break;
                        } else if (s->type == LXB_CSS_SELECTOR_TYPE_CLASS) {
                            add_key(out, table, current, Kind::Class, LXB_CSS_SELECTOR_MATCH_EQUAL,
                                std::string_view(reinterpret_cast<const char*>(s->name.data), s->name.length), {});
                            break;
                        } else if (s->type == LXB_CSS_SELECTOR_TYPE_ID) {
                            add_key(out, table, current, Kind::Id, LXB_CSS_SELECTOR_MATCH_EQUAL,
                                std::string_view(reinterpret_cast<const char*>(s->name.data), s->name.length), {});
                            break;
                        }
                        return;
                    }
                    auto* anb = static_cast<lxb_css_selector_anb_of_t*>(sel->u.pseudo.data);
                    if (!anb || anb->of != NULL) return;
                    PseudoKind pk;
                    switch (sel->u.pseudo.type) {
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FUNCTION_NTH_CHILD: pk = PseudoKind::NthChild; break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FUNCTION_NTH_LAST_CHILD: pk = PseudoKind::NthLastChild; break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FUNCTION_NTH_OF_TYPE: pk = PseudoKind::NthOfType; break;
                        case LXB_CSS_SELECTOR_PSEUDO_CLASS_FUNCTION_NTH_LAST_OF_TYPE: pk = PseudoKind::NthLastOfType; break;
                        default: return;
                    }
                    current.pseudos.push_back({pk, static_cast<int32_t>(anb->anb.a), static_cast<int32_t>(anb->anb.b)});
                    break;
                }
                default:
                    return;  /* pseudo-elements, :has(), :not(), :is(), :where(), ... */
            }
            /* A selector's combinator relates it to the selector on its left; the first selector of
               a list carries the default DESCENDANT, so only a selector with a predecessor can start
               a new compound. CLOSE keeps simple selectors inside one compound. */
            if (sel->prev && sel->combinator != LXB_CSS_SELECTOR_COMBINATOR_CLOSE) {
                Comb comb;
                switch (sel->combinator) {
                    case LXB_CSS_SELECTOR_COMBINATOR_DESCENDANT: comb = Comb::Descendant; break;
                    case LXB_CSS_SELECTOR_COMBINATOR_CHILD: comb = Comb::Child; break;
                    case LXB_CSS_SELECTOR_COMBINATOR_SIBLING: comb = Comb::Sibling; break;
                    case LXB_CSS_SELECTOR_COMBINATOR_FOLLOWING: comb = Comb::Following; break;
                    default: return;
                }
                compounds.push_back(std::move(current));
                current = Compound{};
                combs.push_back(comb);
            }
        }
        if (branch_impossible) continue;
        compounds.push_back(std::move(current));
        if (compounds.size() != combs.size() + 1) return;
        std::reverse(compounds.begin(), compounds.end());
        std::reverse(combs.begin(), combs.end());
        part.compounds = std::move(compounds);
        part.links = std::move(combs);
        part.specificity = list->specificity;
        out.parts.push_back(std::move(part));
    }
    out.supported = saw_list;
}
void compile(const lxb_css_rule_style_t* rule, Table& table, Rule& out) {
    out = Rule{};
    if (!rule || !rule->selector) return;
    compile_list(rule->selector, table, out);
}
}
struct GeneratedRule {
    size_t candidate;
    lxb_css_selector_list_t* list;
    std::vector<uint32_t> required_slots;
    std::vector<lxb_css_selector_t> owner_selectors;
    lxb_css_selector_list_t owner_list{};
    fastmatch::Rule owner_program;
    uint8_t kind = 0; // 0=after, 1=before, 2=marker
};
struct ParsedSheet {
    std::atomic<uint32_t> refs{1};
    lxb_css_parser_t* parser = nullptr;
    lxb_css_stylesheet_t* sheet = nullptr;
    uint64_t unsupported = 0;
    std::vector<RuleCandidate> candidates;
    std::vector<fastmatch::Rule> programs;
    std::vector<std::vector<std::vector<uint32_t>>> alternative_slots;  /* per rule, per alternative, match-table slots */
    fastmatch::Table matcher;
    std::vector<GeneratedRule> generated;
    std::vector<SheetDecl> sheet_decls;
    DeclPtrIndex decl_ptr_index;
    ~ParsedSheet() {
        if (sheet) lxb_css_stylesheet_destroy(sheet, true);
        if (parser) lxb_css_parser_destroy(parser, true);
    }
};
void release_parsed(ParsedSheet* sheet) {
    if(sheet && sheet->refs.fetch_sub(1)==1) delete sheet;
}
struct dc_stylesheets {
    std::atomic<uint32_t> refs{1};
    std::vector<ParsedSheet*> sheets;
    bool verify_candidates = false;
    ~dc_stylesheets() { for (auto* sheet : sheets) release_parsed(sheet); }
};
/* A popup open parses the same stylesheets once per preparation worker and again
   on later opens, often in a different order or subset. Each parsed sheet is
   read-only while compiling and is never referenced by a prepared document, so
   sheets are kept individually and composed into sets. */
void release_sheets(dc_stylesheets* sheets) {
    if(sheets && sheets->refs.fetch_sub(1)==1) delete sheets;
}
uint64_t stylesheet_key(const dc_css_source* sources,size_t count) {
    uint64_t hash=14695981039346656037ull;
    auto mix=[&](const void* data,size_t size) {
        auto* p=static_cast<const uint8_t*>(data);
        for(size_t i=0;i<size;++i){hash^=p[i];hash*=1099511628211ull;}
    };
    mix(&count,sizeof count);
    for(size_t i=0;i<count;++i){mix(&sources[i].bytes,sizeof sources[i].bytes);mix(sources[i].utf8,sources[i].bytes);}
    return hash;
}
struct SheetCache {
    std::mutex mutex;
    std::vector<std::pair<uint64_t,ParsedSheet*>> entries;
    ~SheetCache() { for(auto& entry:entries) release_parsed(entry.second); }
};
SheetCache& sheet_cache() { static SheetCache cache; return cache; }
ParsedSheet* parse_sheet(const dc_css_source& source) {
    auto parsed=std::make_unique<ParsedSheet>();
    parsed->parser=lxb_css_parser_create();
    if(!parsed->parser) throw std::bad_alloc();
    require_status(lxb_css_parser_init(parsed->parser,nullptr),"CSS parser initialization failed");
    auto* sheet=lxb_css_stylesheet_create(nullptr);
    if(!sheet) throw std::bad_alloc();
    parsed->sheet=sheet;
    require_status(lxb_css_stylesheet_parse(sheet,parsed->parser,reinterpret_cast<const lxb_char_t*>(source.utf8),source.bytes),"CSS parse failed");
    std::string_view css(source.utf8, source.bytes);
    std::string flattened;
    if(dictionary_core::has_nested_rules(lxb_css_rule_list(sheet->root))) {
        dictionary_core::flatten_css(lxb_css_rule_list(sheet->root),{},flattened,css);
        css = flattened;
        lxb_css_stylesheet_destroy(sheet,true);
        parsed->sheet=nullptr;
        auto* normalized=lxb_css_stylesheet_create(nullptr);
        if(!normalized)throw std::bad_alloc();
        parsed->sheet=normalized;
        require_status(lxb_css_stylesheet_parse(normalized,parsed->parser,bytes(flattened),flattened.size()),"Flattened CSS parse failed");
        sheet=normalized;
    }
    std::vector<std::pair<lxb_css_rule_style_t*, WidthQuery>> rules;
    auto collect = [&](auto&& self, lxb_css_rule_list_t* list, WidthQuery width, unsigned depth) -> void {
        if (depth > 128) throw std::length_error("CSS media nesting limit");
        for (auto* rule = list->first; rule; rule = rule->next) {
            if (rule->type == LXB_CSS_RULE_STYLE) {
                rules.emplace_back(lxb_css_rule_style(rule), width);
                continue;
            }
            if (rule->type == LXB_CSS_RULE_AT_RULE && lxb_css_rule_at(rule)->type == LXB_CSS_AT_RULE_MEDIA) {
                auto* media = lxb_css_rule_at(rule);
                auto condition = width;
                if (media->u.media->block &&
                    condition.intersect(css.substr(media->prelude_begin, media->prelude_end - media->prelude_begin))) {
                    self(self, media->u.media->block, condition, depth + 1);
                    continue;
                }
            }
            ++parsed->unsupported;
        }
    };
    collect(collect, lxb_css_rule_list(sheet->root), {}, 0);
    for (const auto& [style_rule, condition] : rules) {
        const auto first_decl = static_cast<uint32_t>(parsed->sheet_decls.size());
        if (style_rule->declarations) {
            for (auto* item = style_rule->declarations->first; item; item = item->next) {
                if (item->type == LXB_CSS_RULE_DECLARATION) {
                    auto* value = lxb_css_rule_declaration(item);
                    auto dt = declaration_text(value);
                    const auto idx = static_cast<uint32_t>(parsed->sheet_decls.size());
                    parsed->sheet_decls.push_back({value, std::move(dt.name), std::move(dt.value), std::move(dt.text),
                        0, value->offset.name_begin, dt.flags});
                    parsed->decl_ptr_index.emplace(value, idx);
                }
            }
        }
        const auto decl_count = static_cast<uint32_t>(parsed->sheet_decls.size()) - first_decl;
        RuleCandidate candidate{style_rule, first_decl, decl_count, condition};
        if(candidate.rule->declarations) for(auto* list=candidate.rule->selector;list;list=list->next) {
            const auto* pseudo=list->last;
            if(!pseudo || pseudo->type!=LXB_CSS_SELECTOR_TYPE_ATTRIBUTE)continue;
            const std::string_view name(reinterpret_cast<const char*>(pseudo->name.data),pseudo->name.length);
            if(name=="data-dc-generated-before" || name=="data-dc-generated-after" || name=="data-dc-generated-marker") {
                GeneratedRule gr;
                gr.candidate = parsed->candidates.size();
                gr.list = list;
                gr.kind = (name == "data-dc-generated-before") ? 1 : (name == "data-dc-generated-marker") ? 2 : 0;
                for(auto* selector=list->first;selector!=pseudo;selector=selector->next) {
                    gr.owner_selectors.push_back(*selector);
                    if(selector->ns.length)continue;
                    fastmatch::Kind kind;
                    if(selector->type==LXB_CSS_SELECTOR_TYPE_ELEMENT) kind=fastmatch::Kind::Tag;
                    else if(selector->type==LXB_CSS_SELECTOR_TYPE_ATTRIBUTE) kind=fastmatch::Kind::Attr;
                    else if(selector->type==LXB_CSS_SELECTOR_TYPE_CLASS) kind=fastmatch::Kind::Class;
                    else if(selector->type==LXB_CSS_SELECTOR_TYPE_ID) kind=fastmatch::Kind::Id;
                    else continue;
                    std::string sname(reinterpret_cast<const char*>(selector->name.data),selector->name.length);
                    if(selector->type==LXB_CSS_SELECTOR_TYPE_ELEMENT || selector->type==LXB_CSS_SELECTOR_TYPE_ATTRIBUTE)
                        for(auto& c:sname)if(c>='A' && c<='Z')c=static_cast<char>(c+32);
                    gr.required_slots.push_back(parsed->matcher.slot(kind, sname));
                }
                if(gr.owner_selectors.empty()) {
                    gr.owner_selectors.push_back({});
                    gr.owner_selectors.back().type = LXB_CSS_SELECTOR_TYPE_ANY;
                }
                gr.owner_list = *list;
                gr.owner_list.next = gr.owner_list.prev = nullptr;
                parsed->generated.push_back(std::move(gr));
            }
        }
        std::vector<std::vector<uint32_t>> slots;
        for(auto* list=candidate.rule->selector;list;list=list->next) {
            std::vector<uint32_t> required;
            for(auto* selector=list->first;selector;selector=selector->next) {
                if(selector->ns.length)continue;
                const auto type=selector->type;
                fastmatch::Kind kind;
                if(type==LXB_CSS_SELECTOR_TYPE_ELEMENT) kind=fastmatch::Kind::Tag;
                else if(type==LXB_CSS_SELECTOR_TYPE_ATTRIBUTE) kind=fastmatch::Kind::Attr;
                else if(type==LXB_CSS_SELECTOR_TYPE_CLASS) kind=fastmatch::Kind::Class;
                else if(type==LXB_CSS_SELECTOR_TYPE_ID) kind=fastmatch::Kind::Id;
                else continue;
                std::string name(reinterpret_cast<const char*>(selector->name.data),selector->name.length);
                if(type==LXB_CSS_SELECTOR_TYPE_ELEMENT || type==LXB_CSS_SELECTOR_TYPE_ATTRIBUTE)
                    for(auto& c:name)if(c>='A' && c<='Z')c=static_cast<char>(c+32);
                required.push_back(parsed->matcher.slot(kind, name));
            }
            slots.push_back(std::move(required));
        }
        parsed->alternative_slots.push_back(std::move(slots));
        parsed->candidates.push_back(std::move(candidate));
    }
    /* Assign canonical lexicographical name_id per sheet declaration. */
    if (!parsed->sheet_decls.empty()) {
        std::vector<std::string_view> unique_names;
        unique_names.reserve(parsed->sheet_decls.size());
        for (const auto& sd : parsed->sheet_decls) unique_names.emplace_back(sd.name);
        std::sort(unique_names.begin(), unique_names.end());
        unique_names.erase(std::unique(unique_names.begin(), unique_names.end()), unique_names.end());
        std::unordered_map<std::string_view, uint32_t, fastmatch::SvHash, fastmatch::SvEq> name_to_id;
        name_to_id.reserve(unique_names.size() * 2);
        for (uint32_t i = 0; i < unique_names.size(); ++i) name_to_id.emplace(unique_names[i], i);
        for (auto& sd : parsed->sheet_decls) sd.name_id = name_to_id[sd.name];
    }
    parsed->programs.resize(parsed->candidates.size());
    for (size_t i = 0; i < parsed->candidates.size(); ++i)
        fastmatch::compile(parsed->candidates[i].rule, parsed->matcher, parsed->programs[i]);
    for (auto& gr : parsed->generated) {
        auto selectors = gr.owner_selectors;
        auto owner_list = gr.owner_list;
        for (size_t i = 0; i < selectors.size(); ++i) {
            selectors[i].prev = i ? &selectors[i - 1] : nullptr;
            selectors[i].next = i + 1 < selectors.size() ? &selectors[i + 1] : nullptr;
            selectors[i].list = &owner_list;
        }
        owner_list.first = &selectors.front();
        owner_list.last = &selectors.back();
        fastmatch::compile_list(&owner_list, parsed->matcher, gr.owner_program);
    }
    parsed->matcher.finalize();
    return parsed.release();
}
struct StyleInfo {
    std::string_view display, white_space, list_style_type, text_transform;
    int8_t box_extra = -1; /* -1 unknown, 0 none, 1 non-zero box property */
};
struct dc_prepared_document {
    std::string text;
    std::vector<dc_text_run> runs;
    std::vector<dc_paragraph_input> paragraphs;
    std::vector<dc_ruby_input> rubies;
    std::vector<dc_table_input> tables;
    std::vector<dc_row_input> rows;
    std::vector<dc_cell_input> cells;
    std::vector<dc_style_input> styles;
    std::vector<dc_style_property> properties;
    std::vector<dc_flow_input> flow;
    std::vector<dc_image_input> images;
    std::vector<dc_inline_box> inline_boxes;
    dictionary_core::PreparedLinks links;
    std::vector<Properties> computed;
    std::vector<Properties> var_sets{Properties{}};
    std::vector<uint32_t> style_vars;
    std::unordered_multimap<size_t, uint32_t> interned_vars;
    std::unique_ptr<dictionary_core::ResolvedStyles> resolved;
    std::vector<StyleInfo> info;
    std::vector<float> font_sizes;
    std::unordered_multimap<size_t, uint32_t> interned;
    std::unordered_map<std::string, uint32_t> resolved_styles;
    uint32_t intern_vars(Properties vars) {
        if (vars.size() == 0) return 0;
        size_t key = 0x9e3779b9u;
        for (const auto& [name, value] : vars) {
            key ^= std::hash<std::string_view>{}(name) + size_t(0x9e3779b9u) + (key << 6) + (key >> 2);
            key ^= std::hash<std::string_view>{}(value) + size_t(0x9e3779b9u) + (key << 6) + (key >> 2);
        }
        const auto [first_m, last_m] = interned_vars.equal_range(key);
        for (auto it = first_m; it != last_m; ++it) {
            if (var_sets[it->second] == vars) return it->second;
        }
        const auto id = checked_index(var_sets.size());
        var_sets.push_back(std::move(vars));
        interned_vars.emplace(key, id);
        return id;
    }
    float box_extra_base = -1;
    bool has_box_extra(uint32_t style, float base) {
        if (box_extra_base != base) { for (auto& i : info) i.box_extra = -1; box_extra_base = base; }
        auto& flag = info[style].box_extra;
        if (flag < 0) {
            const auto& props = computed[style];
            const float font = styles[style].font_size_px;
            flag = 0;
            for (const auto& p : props) {
                if(p.second.empty() || p.second=="none" || p.second=="transparent" || p.second=="auto" ||
                    p.second=="baseline")continue;
                const bool box=p.first.starts_with("background") || p.first=="border" ||
                    p.first=="border-width" || p.first=="border-radius" ||
                    ((p.first.starts_with("border-top") || p.first.starts_with("border-right") ||
                      p.first.starts_with("border-bottom") || p.first.starts_with("border-left")) &&
                     p.first.find("color")==p.first.npos && p.first.find("style")==p.first.npos) ||
                    p.first.starts_with("padding") || p.first.starts_with("margin") || p.first=="vertical-align";
                if(!box)continue;
                // Universal zero spacing resets must not split every otherwise mergeable text run.
                const auto numeric=CssNumeric(p.second,font,base>0?base:16.f,1).evaluate(false);
                if(!numeric || *numeric!=0) { flag = 1; break; }
            }
        }
        return flag != 0;
    }
    uint64_t elements = 0, unresolved = 0, unsupported = 0;
    size_t source_count = 0;
    float base_font_size_px = 16;
    uint32_t save(std::string_view s) { auto at = checked_index(text.size()); text.append(s); return at; }
    uint32_t intern(Properties properties, uint32_t vars_id, float size, float computed_size) {
        const float normalized_size = size == 0.f ? 0.f : size;
        uint32_t size_bits = 0;
        std::memcpy(&size_bits, &normalized_size, sizeof(size_bits));
        size_t key = std::hash<uint32_t>{}(size_bits);
        key ^= std::hash<uint32_t>{}(vars_id) + size_t(0x9e3779b9u) + (key << 6) + (key >> 2);
        auto combine=[&](std::string_view value) {
            key ^= std::hash<std::string_view>{}(value) + size_t(0x9e3779b9u) + (key << 6) + (key >> 2);
        };
        for (const auto& [name,value] : properties) {
            combine(name); combine(value);
        }
        // Hashes select candidates only; compare the original values to handle collisions.
        const auto [first_match,last_match]=interned.equal_range(key);
        for(auto found=first_match;found!=last_match;++found) {
            const auto style=found->second;
            if(styles[style].font_size_px==size && style_vars[style]==vars_id && computed[style]==properties)return style;
        }
        const auto index = checked_index(styles.size());
        const auto first = checked_index(this->properties.size());
        for (const auto& [name,value] : properties) {
            this->properties.push_back({save(name),checked_index(name.size()),save(value),checked_index(value.size())});
        }
        styles.push_back({first,checked_index(this->properties.size())-first,size});
        font_sizes.push_back(computed_size);
        style_vars.push_back(vars_id);
        computed.push_back(std::move(properties));
        info.push_back({property(computed.back(),"display"),property(computed.back(),"white-space"),property(computed.back(),"list-style-type"),
            property(computed.back(),"text-transform"),-1});
        interned.emplace(key, index);
        return index;
    }
};

namespace {
struct Element {
    lxb_dom_element_t* dom;
    uint32_t parent, token, style = 0;
    std::string tag;
    bool hidden = false;
    bool disclosure_hidden = false;
    std::string marker;
    bool marker_used = false;
    uint32_t marker_style = none;
    uint32_t image_container = none;
    bool sizing_only = false;
    float computed_font_size = 16;
    uint32_t before = none, after = none, marker_pseudo = none;
    uint32_t disclosure = none;
    bool has_summary = false;
};
// Batch-local only. With one nonempty text node, the wrapper tree and
// selector inputs repeat. Never reuse generated content or disclosure state.
struct TextTemplate {
    const ParsedSheet* sheet = nullptr;
    std::string_view dictionary;
    float width = 0, root_size = 0;
    bool json = false;
    uint32_t style = 0;
    size_t elements = 0;
};

struct SourceCompiler {
    const Storage& input;
    dc_prepared_document& output;
    uint32_t source;
    dc_compile_options options;
    float viewport_width = 0;
    std::vector<Element> elements;
    DeclarationTexts declaration_cache;
    /* Sheet declarations are appended to a flat per-element list instead of lexbor's per-element
       style AVL. The AVL is only ever read to take a max by (specificity, offset), so its ordering
       is dead weight: one insert per declaration plus an O(n log n) re-walk per element. Inline and
       generated declarations stay on the AVL. */
    struct FlatDeclaration {
        uint32_t element;
        uint32_t decl_idx;
        lxb_css_selector_specificity_t specificity;
    };
    struct FlatContext {
        SourceCompiler* self;
        lxb_dom_document_t* document;
        const RuleCandidate* candidate;
        const std::unordered_map<lxb_dom_element_t*, uint32_t>* index;
    };
    std::vector<FlatDeclaration> flat_declarations;
    std::vector<uint32_t> flat_ranges;

    /* Per-document index for the fast matcher: dense tag/class/id ids per element, key bitsets,
       parent/sibling links, and 1-based child positions by element index. Only tags/classes/ids/attrs
       referenced by the stylesheet's match table are indexed — zero hash maps or string allocations
       per document. */
    struct MatchIndex {
        static constexpr uint32_t kNone = 0xFFFFFFFFu;
        std::vector<uint32_t> tag, id, parent, prev, next;
        std::vector<uint32_t> child_index, child_count;
        std::vector<lxb_tag_id_t> dom_tag;
        std::vector<uint64_t> classes;
        std::vector<uint64_t> tag_bits, class_bits, id_bits, attr_bits;
        std::vector<uint32_t> resolved;
        size_t words = 0;
        uint32_t tag_count = 0, id_count = 0, class_count = 0, attr_count = 0;
        bool overflow = false;
        void set(std::vector<uint64_t>& bits, uint32_t which, uint32_t element) {
            bits[static_cast<size_t>(which) * words + (element >> 6)] |= 1ull << (element & 63);
        }
    };
    MatchIndex index;
    const fastmatch::Table* matcher = nullptr;
    const std::vector<SheetDecl>* sheet_decls = nullptr;
    const DeclPtrIndex* sheet_ptr_index = nullptr;
    std::vector<uint64_t> buckets;

    void build_index(const fastmatch::Table& table) {
        const size_t count = elements.size();
        index = MatchIndex{};
        index.words = (count + 63) / 64;
        index.tag.assign(count, MatchIndex::kNone);
        index.id.assign(count, MatchIndex::kNone);
        index.parent.assign(count, MatchIndex::kNone);
        index.prev.assign(count, MatchIndex::kNone);
        index.next.assign(count, MatchIndex::kNone);
        index.child_index.assign(count, 1);
        index.child_count.assign(count, 0);
        index.dom_tag.resize(count);
        index.classes.assign(count, 0);
        index.resolved.assign(table.names.size(), MatchIndex::kNone);
        /* <html> (element 0) has <head> as its first DOM child before <body> (element 1). */
        if (count > 0) index.child_count[0] = 1;
        auto local_for = [&](uint32_t slot, uint32_t& counter) -> uint32_t {
            uint32_t& mapped = index.resolved[slot];
            if (mapped == MatchIndex::kNone) mapped = counter++;
            return mapped;
        };
        std::vector<uint32_t> last_child(count, MatchIndex::kNone);
        std::vector<std::pair<uint32_t, uint32_t>> attr_links;  /* element, local attr id */
        attr_links.reserve(count * 3);
        std::string scratch;
        auto lookup_lower = [&](fastmatch::Kind kind, std::string_view raw) -> uint32_t {
            bool has_upper = false;
            for (char c : raw) if (c >= 'A' && c <= 'Z') { has_upper = true; break; }
            if (!has_upper) return table.find(kind, raw);
            scratch.assign(raw);
            for (char& c : scratch) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c + 32);
            return table.find(kind, scratch);
        };
        for (uint32_t i = 0; i < count; ++i) {
            auto& node = elements[i];
            index.dom_tag[i] = node.dom->node.local_name;
            if (node.parent != none) {
                index.parent[i] = node.parent;
                const uint32_t prev = last_child[node.parent];
                index.prev[i] = prev;
                if (prev != MatchIndex::kNone) index.next[prev] = i;
                last_child[node.parent] = i;
                index.child_index[i] = ++index.child_count[node.parent];
            }
            size_t tag_length = 0;
            const auto* local = lxb_dom_element_local_name(node.dom, &tag_length);
            if (const auto slot = lookup_lower(fastmatch::Kind::Tag,
                    std::string_view(reinterpret_cast<const char*>(local), tag_length)); slot != MatchIndex::kNone) {
                index.tag[i] = local_for(slot, index.tag_count);
            }
            for (auto* attr = lxb_dom_element_first_attribute(node.dom); attr; attr = lxb_dom_element_next_attribute(attr)) {
                size_t name_len = 0;
                const auto* raw_name = lxb_dom_attr_local_name(attr, &name_len);
                const std::string_view aname(reinterpret_cast<const char*>(raw_name), name_len);
                if (const auto slot = lookup_lower(fastmatch::Kind::Attr, aname); slot != MatchIndex::kNone) {
                    attr_links.emplace_back(i, local_for(slot, index.attr_count));
                }
                if (aname == "class") {
                    size_t val_len = 0;
                    const auto* val = lxb_dom_attr_value(attr, &val_len);
                    if (val && val_len) {
                        const std::string_view list(reinterpret_cast<const char*>(val), val_len);
                        size_t at = 0;
                        while (at < list.size()) {
                            while (at < list.size() && space(list[at])) ++at;
                            const auto first = at;
                            while (at < list.size() && !space(list[at])) ++at;
                            if (at == first) continue;
                            const auto slot = table.find(fastmatch::Kind::Class, list.substr(first, at - first));
                            if (slot == MatchIndex::kNone) continue;
                            const auto cid = local_for(slot, index.class_count);
                            if (cid >= 64) { index.overflow = true; return; }
                            index.classes[i] |= 1ull << cid;
                        }
                    }
                } else if (aname == "id") {
                    size_t val_len = 0;
                    const auto* val = lxb_dom_attr_value(attr, &val_len);
                    if (val && val_len) {
                        if (const auto slot = table.find(fastmatch::Kind::Id,
                                std::string_view(reinterpret_cast<const char*>(val), val_len)); slot != MatchIndex::kNone) {
                            index.id[i] = local_for(slot, index.id_count);
                        }
                    }
                }
            }
        }
        index.tag_bits.assign(static_cast<size_t>(index.tag_count) * index.words, 0);
        index.class_bits.assign(static_cast<size_t>(index.class_count) * index.words, 0);
        index.id_bits.assign(static_cast<size_t>(index.id_count) * index.words, 0);
        index.attr_bits.assign(static_cast<size_t>(index.attr_count) * index.words, 0);
        for (uint32_t i = 0; i < count; ++i) {
            if (index.tag[i] != MatchIndex::kNone) index.set(index.tag_bits, index.tag[i], i);
            if (index.id[i] != MatchIndex::kNone) index.set(index.id_bits, index.id[i], i);
            for (uint64_t mask = index.classes[i]; mask; mask &= mask - 1)
                index.set(index.class_bits, static_cast<uint32_t>(__builtin_ctzll(mask)), i);
        }
        for (const auto& [element, attr] : attr_links)
            index.set(index.attr_bits, attr, element);
    }

    static bool anb_matches(int32_t a, int32_t b, uint32_t pos) noexcept {
        if (a == 0) return b >= 0 && static_cast<uint32_t>(b) == pos;
        const int64_t diff = static_cast<int64_t>(pos) - static_cast<int64_t>(b);
        if (a > 0) return diff >= 0 && (diff % a) == 0;
        return diff <= 0 && ((-diff) % (-static_cast<int64_t>(a))) == 0;
    }
    bool pseudo_matches(const fastmatch::Pseudo& pseudo, uint32_t element) const noexcept {
        using PK = fastmatch::PseudoKind;
        const uint32_t parent = index.parent[element];
        switch (pseudo.kind) {
            case PK::Root:
                return element == 0;
            case PK::FirstChild:
                return index.child_index[element] == 1;
            case PK::LastChild:
                return parent == MatchIndex::kNone || index.child_index[element] == index.child_count[parent];
            case PK::OnlyChild:
                return index.child_index[element] == 1 &&
                       (parent == MatchIndex::kNone || index.child_count[parent] == 1);
            case PK::NthChild:
                return anb_matches(pseudo.a, pseudo.b, index.child_index[element]);
            case PK::NthLastChild: {
                const uint32_t total = parent == MatchIndex::kNone ? 1u : index.child_count[parent];
                return anb_matches(pseudo.a, pseudo.b, total - index.child_index[element] + 1);
            }
            case PK::FirstOfType: {
                const auto tag = index.dom_tag[element];
                for (uint32_t s = index.prev[element]; s != MatchIndex::kNone; s = index.prev[s])
                    if (index.dom_tag[s] == tag) return false;
                return true;
            }
            case PK::LastOfType: {
                const auto tag = index.dom_tag[element];
                for (uint32_t s = index.next[element]; s != MatchIndex::kNone; s = index.next[s])
                    if (index.dom_tag[s] == tag) return false;
                return true;
            }
            case PK::OnlyOfType: {
                const auto tag = index.dom_tag[element];
                for (uint32_t s = index.prev[element]; s != MatchIndex::kNone; s = index.prev[s])
                    if (index.dom_tag[s] == tag) return false;
                for (uint32_t s = index.next[element]; s != MatchIndex::kNone; s = index.next[s])
                    if (index.dom_tag[s] == tag) return false;
                return true;
            }
            case PK::NthOfType: {
                const auto tag = index.dom_tag[element];
                uint32_t pos = 1;
                for (uint32_t s = index.prev[element]; s != MatchIndex::kNone; s = index.prev[s])
                    if (index.dom_tag[s] == tag) ++pos;
                return anb_matches(pseudo.a, pseudo.b, pos);
            }
            case PK::NthLastOfType: {
                const auto tag = index.dom_tag[element];
                uint32_t pos = 1;
                for (uint32_t s = index.next[element]; s != MatchIndex::kNone; s = index.next[s])
                    if (index.dom_tag[s] == tag) ++pos;
                return anb_matches(pseudo.a, pseudo.b, pos);
            }
        }
        return false;
    }
    bool attribute_matches(uint32_t element, const fastmatch::Key& key) const {
        const auto& name = matcher->names[key.slot];
        size_t size = 0;
        const auto* value = lxb_dom_element_get_attribute(elements[element].dom, bytes(name), name.size(), &size);
        if (!value) return false;
        if (key.presence) return true;
        const std::string_view actual(reinterpret_cast<const char*>(value), size);
        const auto wanted = key.value;
        switch (key.match) {
            case LXB_CSS_SELECTOR_MATCH_EQUAL: return actual == wanted;
            case LXB_CSS_SELECTOR_MATCH_PREFIX:
                return actual.size() >= wanted.size() && actual.compare(0, wanted.size(), wanted) == 0;
            case LXB_CSS_SELECTOR_MATCH_SUFFIX:
                return actual.size() >= wanted.size() &&
                       actual.compare(actual.size() - wanted.size(), wanted.size(), wanted) == 0;
            case LXB_CSS_SELECTOR_MATCH_SUBSTRING: return actual.find(wanted) != std::string_view::npos;
            case LXB_CSS_SELECTOR_MATCH_DASH:
                return actual == wanted || (actual.size() > wanted.size() &&
                    actual.compare(0, wanted.size(), wanted) == 0 && actual[wanted.size()] == '-');
            case LXB_CSS_SELECTOR_MATCH_INCLUDE: {
                size_t at = 0;
                while (at < actual.size()) {
                    while (at < actual.size() && space(actual[at])) ++at;
                    const auto first = at;
                    while (at < actual.size() && !space(actual[at])) ++at;
                    if (at > first && actual.substr(first, at - first) == wanted) return true;
                }
                return false;
            }
            default: return false;
        }
    }
    bool compound_matches(const fastmatch::Compound& compound, uint32_t element) const {
        for (const auto& key : compound.keys) {
            switch (key.kind) {
                case fastmatch::Kind::Tag:
                    if (index.resolved[key.slot] != index.tag[element]) return false;
                    break;
                case fastmatch::Kind::Class: {
                    const auto id = index.resolved[key.slot];
                    if (id == MatchIndex::kNone || !(index.classes[element] & (1ull << id))) return false;
                    break;
                }
                case fastmatch::Kind::Id:
                    if (index.resolved[key.slot] != index.id[element]) return false;
                    break;
                case fastmatch::Kind::Attr:
                    if (!attribute_matches(element, key)) return false;
                    break;
            }
        }
        for (const auto& pseudo : compound.pseudos) {
            if (!pseudo_matches(pseudo, element)) return false;
        }
        return true;
    }
    bool rightmost_extra_matches(const fastmatch::Compound& compound, uint32_t element) const {
        for (const auto& key : compound.keys) {
            if (key.kind == fastmatch::Kind::Attr && !key.presence && !attribute_matches(element, key)) return false;
        }
        for (const auto& pseudo : compound.pseudos) {
            if (!pseudo_matches(pseudo, element)) return false;
        }
        return true;
    }
    bool match_part(const fastmatch::Part& part, uint32_t element, bool skip_rightmost_indexed = false) const {
        const auto last = static_cast<int>(part.compounds.size()) - 1;
        uint32_t current = element;
        if (skip_rightmost_indexed) {
            if (!rightmost_extra_matches(part.compounds[last], current)) return false;
        } else {
            if (!compound_matches(part.compounds[last], current)) return false;
        }
        for (int i = last - 1; i >= 0; --i) {
            const auto comb = part.links[i];
            if (comb == fastmatch::Comb::Child) {
                current = index.parent[current];
                if (current == MatchIndex::kNone || !compound_matches(part.compounds[i], current)) return false;
            } else if (comb == fastmatch::Comb::Descendant) {
                bool found = false;
                for (current = index.parent[current]; current != MatchIndex::kNone; current = index.parent[current])
                    if (compound_matches(part.compounds[i], current)) { found = true; break; }
                if (!found) return false;
            } else if (comb == fastmatch::Comb::Sibling) {
                current = index.prev[current];
                if (current == MatchIndex::kNone || !compound_matches(part.compounds[i], current)) return false;
            } else {
                bool found = false;
                for (current = index.prev[current]; current != MatchIndex::kNone; current = index.prev[current])
                    if (compound_matches(part.compounds[i], current)) { found = true; break; }
                if (!found) return false;
            }
        }
        return true;
    }
    void attach_fast(const fastmatch::Rule& program, const RuleCandidate& candidate,
                     lxb_dom_document_t* document) {
        int64_t pairs = 0;
        for (const auto& part : program.parts) {
            const auto& rightmost = part.compounds.back();
            if (rightmost.has_root) {
                if (!elements.empty()) {
                    ++pairs;
                    if (match_part(part, 0))
                        append_declarations(0, part.specificity, candidate, document);
                }
                continue;
            }
            bool impossible = false;
            buckets.assign(index.words, ~0ull);
            for (const auto& key : rightmost.keys) {
                const auto id = index.resolved[key.slot];
                if (id == MatchIndex::kNone) { impossible = true; break; }
                const auto* bits = key.kind == fastmatch::Kind::Tag ? &index.tag_bits
                                 : key.kind == fastmatch::Kind::Class ? &index.class_bits
                                 : key.kind == fastmatch::Kind::Id ? &index.id_bits : &index.attr_bits;
                const auto* at = bits->data() + static_cast<size_t>(id) * index.words;
                for (size_t w = 0; w < index.words; ++w) buckets[w] &= at[w];
            }
            if (impossible) continue;
            bool simple_rightmost = (part.compounds.size() == 1) && rightmost.pseudos.empty();
            if (simple_rightmost) {
                for (const auto& key : rightmost.keys) {
                    if (key.kind == fastmatch::Kind::Attr && !key.presence) { simple_rightmost = false; break; }
                }
            }
            for (size_t w = 0; w < index.words; ++w) {
                for (uint64_t bits = buckets[w]; bits; bits &= bits - 1) {
                    const auto element = static_cast<uint32_t>(w * 64 + __builtin_ctzll(bits));
                    if (element >= elements.size()) continue;
                    ++pairs;
                    if (simple_rightmost || match_part(part, element, true))
                        append_declarations(element, part.specificity, candidate, document);
                }
            }
        }
        dc_profile::count("attach.fast.pairs", pairs);
    }
    void append_declarations(uint32_t element, lxb_css_selector_specificity_t specificity,
                             const RuleCandidate& candidate, lxb_dom_document_t* document) {
        (void)document;
        if (!candidate.decl_count) return;
        const auto& decls = *sheet_decls;
        const uint32_t end = candidate.first_decl + candidate.decl_count;
        for (uint32_t d = candidate.first_decl; d < end; ++d) {
            const auto& sd = decls[d];
            auto score = specificity;
            if (sd.flags & kDeclImportant) lxb_css_selector_sp_set_i(score, 1);
            flat_declarations.push_back({element, d, score});
        }
    }
    static lxb_status_t collect_declaration(lxb_dom_node_t* node,
        lxb_css_selector_specificity_t specificity, void* raw) {
        try {
            auto& context = *static_cast<FlatContext*>(raw);
            if (!context.candidate->decl_count) return LXB_STATUS_OK;
            const auto found = context.index->find(lxb_dom_interface_element(node));
            if (found == context.index->end()) return LXB_STATUS_OK;
            context.self->append_declarations(found->second, specificity, *context.candidate, context.document);
            return LXB_STATUS_OK;
        } catch (...) { return LXB_STATUS_ERROR_MEMORY_ALLOCATION; }
    }
    std::vector<uint32_t> operation_elements;
    uint32_t paragraph = none, cell = none, row = none, table = none, ruby = none;
    uint32_t block_style = 0;
    uint32_t marker_owner = none;
    uint32_t disclosure_owner = none;
    uint32_t disclosure_open = 0;
    bool pending_space = false;
    bool merge_barrier = false;
    bool structured_line_breaks = false;

    static std::string_view sanitize_href(std::string_view raw) {
        while (!raw.empty() && static_cast<unsigned char>(raw.front()) <= ' ') raw.remove_prefix(1);
        while (!raw.empty() && static_cast<unsigned char>(raw.back()) <= ' ') raw.remove_suffix(1);
        if (raw.size() >= 11) {
            bool is_js = raw[10] == ':';
            for (size_t i = 0; is_js && i < 10; ++i)
                if ((raw[i] | 32) != "javascript"[i]) is_js = false;
            if (is_js) return {};
        }
        return raw;
    }

    void flush() { paragraph = none; pending_space = false; }
    void add_text(std::string_view text, uint32_t style, uint32_t role, bool forced_break=false) {
        // appendTextWithLineBreaks() in the shipping JSON renderer turns literal
        // newlines into BRs, independently of CSS white-space collapsing.
        if(structured_line_breaks && !forced_break &&
            (text.find_first_of("\r\n")!=text.npos || text.find("\\n")!=text.npos)) {
            size_t first=0;
            while(first<text.size()) {
                const auto end=std::min(text.find_first_of("\r\n",first),text.find("\\n",first));
                if(end==text.npos){add_text(text.substr(first),style,role);break;}
                add_text(text.substr(first,end-first),style,role);
                pending_space=false;add_text("\n",style,role,true);pending_space=false;
                first=end+((text[end]=='\\' || (text[end]=='\r' && end+1<text.size() && text[end+1]=='\n'))?2:1);
            }
            return;
        }
        const auto whitespace = output.info[style].white_space;
        const bool preserve = whitespace == "pre" || whitespace == "pre-wrap" || whitespace == "break-spaces";
        std::string normalized;
        normalized.reserve(text.size());
        if (forced_break || preserve) normalized = text;
        else {
            bool previous_cr=false;
            for (char c : text) {
                if(whitespace=="pre-line" && (c=='\n' || c=='\r')) {
                    if(c!='\n' || !previous_cr)normalized+='\n';
                    previous_cr=c=='\r';pending_space=false;continue;
                }
                previous_cr=false;
                if (space(c)) { pending_space = true; continue; }
                if (pending_space && (!normalized.empty() || (paragraph != none && output.paragraphs[paragraph].run_count))) normalized += ' ';
                pending_space = false; normalized += c;
            }
        }
        if (normalized.empty()) return;
        if (!output.info[style].text_transform.empty())
            normalized = transform_text(normalized, output.info[style].text_transform);
        if (normalized.empty()) return;
        if (paragraph == none) {
            paragraph = checked_index(output.paragraphs.size());
            uint32_t marker_offset=0,marker_bytes=0,marker_style=block_style;
            if(marker_owner!=none) {
                auto& owner=elements[marker_owner];
                if(!owner.marker_used) {
                    marker_offset=output.save(owner.marker);marker_bytes=checked_index(owner.marker.size());
                    marker_style=owner.marker_style!=none?owner.marker_style:owner.style;
                    owner.marker_used=true;
                }
            }
            output.paragraphs.push_back({checked_index(output.runs.size()),0,source,cell,block_style,marker_offset,marker_bytes,marker_style,
                disclosure_owner,disclosure_open});
            output.flow.push_back({0,paragraph,source,cell});
        }
        const auto offset = output.save(normalized);
        auto& p = output.paragraphs[paragraph];
        if (!merge_barrier && p.run_count && !output.runs.empty()) {
            auto& previous = output.runs.back();
            if (role != 3 && previous.paragraph == paragraph && previous.style == style && previous.role == role &&
                previous.ruby == ruby && previous.text_offset + previous.text_bytes == offset) {
                previous.text_bytes += checked_index(normalized.size()); return;
            }
        }
        output.runs.push_back({offset,checked_index(normalized.size()),style,role,ruby,paragraph});
        merge_barrier = false;
        ++p.run_count;
    }
    void resolve_styles() {
        dc_profile::Span walk, key, computed_span, intern, find, reset, store, hit;
        std::string signature;
        signature.reserve(128);
        DeclarationCollector collector{{}, declaration_cache, sheet_decls, sheet_ptr_index};
        collector.declarations.reserve(24);
        const auto& decls = *sheet_decls;
        const uintptr_t sheet_tag = reinterpret_cast<uintptr_t>(sheet_decls);
        int64_t resolved_hits = 0;
        for (size_t element = 0; element < elements.size(); ++element) {
            auto& node = elements[element];
            dc_profile::open(reset);
            collector.reset();
            dc_profile::close(reset);
            {
                dc_profile::open(walk);
                if (node.dom->style)
                    require_status(lxb_dom_element_style_walk(node.dom, declaration, &collector, false), "CSS cascade extraction failed");
                const uint32_t f_begin = flat_ranges[element], f_end = flat_ranges[element + 1];
                collector.declaration_count += static_cast<int64_t>(f_end - f_begin);
                dc_profile::close(walk);
            }
            dc_profile::open(key);
            const auto parent_style = node.parent == none ? none : elements[node.parent].style;
            const bool primary_summary = node.tag == "summary" && node.disclosure != none;
            bool flex_has_next = false;
            if (node.parent != none) {
                const auto pdisp = output.info[parent_style].display;
                if (pdisp == "flex" || pdisp == "inline-flex") {
                    for (auto* sib = lxb_dom_interface_node(node.dom)->next; sib; sib = sib->next) {
                        if (sib->type == LXB_DOM_NODE_TYPE_ELEMENT) { flex_has_next = true; break; }
                    }
                }
            }
            unsigned list_depth = 0;
            if (node.tag == "ul") {
                for (auto ancestor = node.parent; ancestor != none && list_depth < 2; ancestor = elements[ancestor].parent) {
                    const auto& tag = elements[ancestor].tag;
                    if (tag == "ul" || tag == "ol") ++list_depth;
                }
            }
            // Probe before expanding/sorting matched sheet declarations. A sheet
            // index identifies the declaration including its source order. Keep
            // specificity too: different selector branches can win on siblings.
            signature.clear();
            auto append_pod = [&](const auto& v) {
                signature.append(reinterpret_cast<const char*>(&v), sizeof(v));
            };
            append_pod(sheet_tag);
            append_pod(parent_style);
            if (node.parent != none) append_pod(output.base_font_size_px);
            const bool table_row = node.tag == "tr" && node.parent != none && elements[node.parent].tag == "table";
            signature.push_back(static_cast<char>(node.sizing_only | (flex_has_next << 1) | (table_row << 2) | (list_depth << 3) | (primary_summary << 5)));
            append_pod(node.tag.size());
            signature.append(node.tag);
            const uint32_t first = flat_ranges[element], end = flat_ranges[element + 1];
            append_pod(end - first);
            for (auto at = first; at < end; ++at) {
                const auto& flat = flat_declarations[at];
                append_pod(flat.decl_idx);
                append_pod(flat.specificity);
            }
            // The inline/generated walk above has no stable cross-source pointer.
            for (const auto& [name, decl] : collector.declarations) {
                append_pod(decl.specificity);
                append_pod(decl.offset);
                signature.append(decl.text);
            }
            dc_profile::close(key);
            dc_profile::open(find);
            auto found = output.resolved_styles.find(signature);
            dc_profile::close(find);
            if (found != output.resolved_styles.end()) {
                dc_profile::open(hit);
                node.style = found->second;
                node.computed_font_size = output.font_sizes[node.style];
                if(node.parent==none)output.base_font_size_px=node.computed_font_size;
                node.hidden = node.disclosure_hidden || (node.parent != none && elements[node.parent].hidden) || output.info[node.style].display == "none";
                dc_profile::close(hit);
                ++resolved_hits;
                ++output.elements;
                continue;
            }
            dc_profile::open(key);
            for (auto at = first; at < end; ++at) {
                const auto& flat = flat_declarations[at];
                const auto& sd = decls[flat.decl_idx];
                collector.declarations.emplace_back(sd.name, Declaration{sd.value, flat.specificity, sd.offset, sd.text, sd.name_id, sd.flags});
            }
            auto& all = collector.declarations;
            if (all.size() > 1) {
                if (collector.all_sheet) {
                    auto less_sheet = [](const auto& a, const auto& b) {
                        if (a.second.name_id != b.second.name_id) return a.second.name_id < b.second.name_id;
                        if (a.second.specificity != b.second.specificity) return a.second.specificity < b.second.specificity;
                        return a.second.offset < b.second.offset;
                    };
                    if (all.size() <= 24) {
                        for (size_t i = 1; i < all.size(); ++i) {
                            auto item = all[i];
                            size_t j = i;
                            while (j > 0 && less_sheet(item, all[j - 1])) { all[j] = all[j - 1]; --j; }
                            all[j] = item;
                        }
                    } else {
                        std::sort(all.begin(), all.end(), less_sheet);
                    }
                    size_t kept = 0;
                    for (size_t at = 0; at < all.size(); ++at) {
                        if (at + 1 < all.size() && all[at + 1].second.name_id == all[at].second.name_id) continue;
                        all[kept++] = all[at];
                    }
                    all.resize(kept);
                } else {
                    std::sort(all.begin(), all.end(),
                              [](const auto& a, const auto& b) {
                                  if (a.first != b.first) return a.first < b.first;
                                  return std::pair{a.second.specificity, a.second.offset} <
                                         std::pair{b.second.specificity, b.second.offset};
                              });
                    size_t kept = 0;
                    for (size_t at = 0; at < all.size(); ++at) {
                        if (at + 1 < all.size() && all[at + 1].first == all[at].first) continue;
                        all[kept++] = all[at];
                    }
                    all.resize(kept);
                }
            }
            dc_profile::close(key);
            dc_profile::open(computed_span);
            Properties computed;
            const Properties* parent_props = node.parent != none ? &output.computed[parent_style] : nullptr;
            computed.reserve(all.size() + 16 + (parent_props ? parent_props->size() : 0));
            float parent_size = 16.f;
            if (node.parent != none) {
                const auto& parent = elements[node.parent];
                parent_size = parent.computed_font_size;
                node.hidden = node.disclosure_hidden || parent.hidden;
            }
            /* Linear O(N+M) merge of sorted inherited parent properties and sorted matched declarations.
               Custom --* variables are stored separately in shared var_sets so elements inherit them in O(1). */
            uint8_t agg_flags = 0;
            size_t pi = 0, ci = 0;
            const size_t p_end = parent_props ? parent_props->size() : 0;
            const size_t c_end = all.size();
            auto advance_parent = [&]() {
                while (pi < p_end && !inherited((*parent_props).begin()[pi].first)) ++pi;
            };
            advance_parent();
            while (pi < p_end || ci < c_end) {
                if (ci < c_end && (all[ci].second.flags & kDeclCustom)) {
                    agg_flags |= all[ci].second.flags;
                    ++ci;
                    continue;
                }
                if (ci == c_end || (pi < p_end && (*parent_props).begin()[pi].first < all[ci].first)) {
                    const auto& [pname, pval] = (*parent_props).begin()[pi];
                    computed.push_sorted(pname, pval);
                    ++pi;
                    advance_parent();
                } else {
                    const auto& [cname, decl] = all[ci];
                    agg_flags |= decl.flags;
                    const bool same = (pi < p_end && (*parent_props).begin()[pi].first == cname);
                    const auto value = decl.value;
                    if (value == "inherit" || (value == "unset" && (decl.flags & kDeclInherited))) {
                        if (same) {
                            computed.push_sorted(cname, (*parent_props).begin()[pi].second);
                        } else if (parent_props && !(decl.flags & kDeclInherited)) {
                            if (auto pf = parent_props->find(cname); pf != parent_props->end())
                                computed.push_sorted(cname, pf->second);
                        }
                    } else if (value == "initial" || value == "unset") {
                        /* Drop inherited value / omit property. */
                    } else {
                        computed.push_sorted(cname, value);
                    }
                    ++ci;
                    if (same) { ++pi; advance_parent(); }
                }
            }
            uint32_t vars_id = node.parent == none ? 0u : output.style_vars[parent_style];
            if (agg_flags & kDeclCustom) {
                Properties vars = output.var_sets[vars_id];
                const Properties& parent_vars = output.var_sets[vars_id];
                for (const auto& [cname, decl] : all) {
                    if (!(decl.flags & kDeclCustom)) continue;
                    const auto value = decl.value;
                    if (value == "inherit" || value == "unset") {
                        if (auto pf = parent_vars.find(cname); pf != parent_vars.end()) vars[cname] = pf->second;
                    } else if (value == "initial") {
                        if (auto vf = vars.find(cname); vf != vars.end()) vars.erase(vf);
                    } else {
                        vars[cname] = value;
                    }
                }
                vars_id = output.intern_vars(std::move(vars));
            }
            if(!collector.contains("font-weight") && (node.tag=="b" || node.tag=="strong" || node.tag=="th"))computed["font-weight"]="bold";
            if(!collector.contains("font-style") && (node.tag=="i" || node.tag=="em"))computed["font-style"]="italic";
            if(!collector.contains("text-decoration") && node.tag=="u")computed["text-decoration"]="underline";
            if(!computed.contains("display"))computed["display"] = primary_summary ? "list-item" : default_display(node.tag);
            if(auto ls=computed.find("list-style"); ls!=computed.end()) {
                for(const auto& tok:css_words(ls->second)) {
                    if(tok=="inside" || tok=="outside") {
                        if(!collector.contains("list-style-position"))computed["list-style-position"]=tok;
                    } else if(!tok.starts_with("url(")) {
                        if(!collector.contains("list-style-type"))computed["list-style-type"]=tok;
                    }
                }
            }
            if (node.tag == "th" && !collector.contains("text-align") && !computed.contains("text-align"))
                computed["text-align"] = "center";
            if ((node.tag == "ul" || node.tag == "ol") &&
                !collector.contains("list-style-type") && !collector.contains("list-style")) {
                computed["list-style-type"] = node.tag == "ol" ? "decimal" :
                    list_depth == 0 ? "disc" : list_depth == 1 ? "circle" : "square";
            }
            if (node.tag == "ruby" || node.tag == "rt" || node.tag == "table") {
                if (!collector.contains("text-indent")) computed["text-indent"] = "0px";
                if (node.tag == "rt" && !collector.contains("text-align")) computed["text-align"] = "start";
            }
            if (!collector.contains("vertical-align")) {
                if (node.tag == "tbody" || node.tag == "thead" || node.tag == "tfoot")
                    computed["vertical-align"] = "middle";
                else if (node.tag == "tr" && parent_props) {
                    const auto parent_align = property(*parent_props, "vertical-align");
                    if (!parent_align.empty()) computed["vertical-align"] = parent_align;
                    else if (elements[node.parent].tag == "table") computed["vertical-align"] = "middle";
                }
            }
            if(primary_summary && !collector.contains("list-style-type") && !collector.contains("list-style"))computed["list-style-type"]="disclosure-closed";
            if(primary_summary && !collector.contains("list-style-position"))computed["list-style-position"]="inside";
            if (agg_flags & kDeclHasVar) {
                const auto& vars = output.var_sets[vars_id];
                for (auto it = computed.begin(); it != computed.end();) {
                    auto& [name, value] = *it;
                    if (value.find("var(") != value.npos) {
                        const auto before = output.unresolved;
                        value = resolve_vars(value, vars, 0, output.unresolved);
                        if (before != output.unresolved) {
                            // Invalid at computed-value time behaves as unset. In
                            // particular, never paint a half-resolved shorthand.
                            if (inherited(name) && parent_props && parent_props->contains(name))
                                value = property(*parent_props, name);
                            else {
                                it = computed.erase(it);
                                continue;
                            }
                        }
                    }
                    ++it;
                }
                if (!computed.contains("display")) computed["display"] = primary_summary ? "list-item" : default_display(node.tag);
            }
            if (agg_flags & kDeclSpacing) expand_spacing(computed,collector);
            if (node.parent != none) {
                const auto& pprops = *parent_props;
                const auto pdisp = output.info[parent_style].display;
                const auto position = property(computed, "position");
                if (pdisp == "flex" || pdisp == "inline-flex" || pdisp == "grid" || pdisp == "inline-grid" ||
                    position == "absolute" || position == "fixed") {
                    auto& display = computed["display"];
                    if (display == "inline" || display == "inline-block") display = "block";
                    else if (display == "inline-flex") display = "flex";
                    else if (display == "inline-grid") display = "grid";
                } else if (computed["display"] == "inline" &&
                           property(computed, "writing-mode").starts_with("vertical") !=
                           property(pprops, "writing-mode").starts_with("vertical")) {
                    computed["display"] = "inline-block";
                }
                if (pdisp == "flex" || pdisp == "inline-flex") {
                    const auto pdir = property(pprops, "flex-direction");
                    if (pdir != "column" && pdir != "column-reverse") {
                        auto gap = property(pprops, "column-gap");
                        std::vector<std::string> g;
                        if (gap.empty()) {
                            g = css_words(property(pprops, "gap"));
                            if (g.size() >= 2) gap = g[1];
                            else if (g.size() == 1) gap = g[0];
                        }
                        if (!gap.empty() && !computed.contains("margin-right") && flex_has_next) {
                            computed["margin-right"] = std::string(gap);
                        }
                    }
                }
            }
            if (agg_flags & kDeclRadius) expand_radii(computed,collector);
            if (agg_flags & kDeclBorder) expand_borders(computed,collector);
            if (agg_flags & kDeclBackground) expand_background(computed,collector);
            // Relative font sizes resolve only on the element that specifies them.
            float size = parent_size;
            if (collector.contains("font-size")) size = font_size(property(computed,"font-size"),parent_size,output.base_font_size_px,output.unresolved);
            else if(node.tag=="rt")size=parent_size*.5f;
            else if(node.tag=="small")size=parent_size*.8f;
            else if(node.tag=="sup" || node.tag=="sub")size=parent_size*.75f;
            // Minimum font size affects painted text, not inherited computed em
            // sizes: a 0.5em wrapper followed by 2em must restore the parent size.
            node.computed_font_size=size;
            if(node.parent==none)output.base_font_size_px=size;
            const float used_size=size>0 && !node.sizing_only?std::max(size,options.minimum_font_size_px):size;
            if(node.tag=="rt" && !collector.contains("line-height"))computed["line-height"]="normal";
            // Inherit a computed length, not an em multiplier evaluated again
            // against each child's font. Only unitless line heights scale.
            for (std::string_view key : {"line-height", "text-indent", "letter-spacing", "word-spacing"}) {
                auto value = computed.find(key);
                if (value == computed.end()) continue;
                const std::string_view raw = value->second;
                if (raw.ends_with("px") || raw == "normal" || raw == "0") continue;
                if (key != "line-height" && raw.find('%') != raw.npos) continue;
                if (auto px = CssNumeric(raw, size, output.base_font_size_px, size).evaluate(false))
                    value->second = std::to_string(*px) + "px";
            }
            computed["font-size"] = std::to_string(size) + "px";
            node.hidden = node.hidden || property(computed,"display") == "none";
            dc_profile::close(computed_span);
            dc_profile::open(intern);
            node.style = output.intern(std::move(computed), vars_id, used_size, size);
            dc_profile::close(intern);
            dc_profile::open(store);
            output.resolved_styles.emplace(signature, node.style);
            dc_profile::close(store);
            ++output.elements;
        }
        dc_profile::add("resolve.walk", walk.total);
        dc_profile::add("resolve.key", key.total);
        dc_profile::add("resolve.find", find.total);
        dc_profile::add("resolve.computed", computed_span.total);
        dc_profile::add("resolve.intern", intern.total);
        dc_profile::add("resolve.reset", reset.total);
        dc_profile::add("resolve.store", store.total);
        dc_profile::add("resolve.hit", hit.total);
        dc_profile::add("resolve.callback", collector.callback_span.total);
        dc_profile::count("decl.total", collector.declaration_count);
        dc_profile::count("decl.inline", collector.inline_count);
        dc_profile::count("resolve.elements", static_cast<int64_t>(elements.size()));
        dc_profile::count("resolve.hits", static_cast<int64_t>(resolved_hits));
    }
    void compile(const SourceRange& range, const ParsedSheet* sheet, TextTemplate& previous, bool verify_candidates) {
        dc_profile::Span styled_dom, styled_attach, styled_resolve, styled_hidden, styled_flow;
        const auto& candidates = sheet->candidates;
        const auto& programs = sheet->programs;
        const auto& alternative_slots = sheet->alternative_slots;
        const auto& generated_rules = sheet->generated;
        sheet_decls = &sheet->sheet_decls;
        sheet_ptr_index = &sheet->decl_ptr_index;
        matcher = &sheet->matcher;
        structured_line_breaks=range.json;
        const char* dict_name = (options.dictionary_names && source < options.dictionary_names_count)
            ? options.dictionary_names[source] : nullptr;
        const std::string_view dictionary = dict_name ? dict_name : "";
        const bool simple = !verify_candidates && !range.card && range.end_operation == range.first_operation + 1 &&
            input.operations[range.first_operation].kind == OpKind::text &&
            !input.value(input.operations[range.first_operation].token).empty();
        if (simple && previous.sheet == sheet && previous.dictionary == dictionary &&
            previous.width == viewport_width && previous.json == range.json) {
            output.base_font_size_px = previous.root_size;
            output.elements += previous.elements;
            block_style = previous.style;
            output.flow.push_back({2, block_style, source, none});
            add_text(input.value(input.operations[range.first_operation].token), block_style, 0);
            output.flow.push_back({3, block_style, source, none});
            return;
        }
        dc_profile::Span doc_create;
        dc_profile::open(doc_create);
        Dom doc;
        dc_profile::close(doc_create);
        dc_profile::add("doc.create", doc_create.total);
        auto* body = lxb_dom_interface_element(lxb_html_document_body_element(doc.value));
        // DictionaryWebViewState.injectFontSize writes this inline style before results flush, so an
        // author rule on body loses to it in the WebView. Mirror it here for the same cascade.
        // font-family:inherit keeps native face selection host-driven: base.css's stack is a list of
        // desktop families, while the portable renderer receives the configured face list instead.
        // #entries and any rule naming an element still select a family normally.
        attribute(body,"style","font-size:"+std::to_string(options.font_size_px)+"px;font-family:inherit !important");
        auto* html = lxb_dom_document_element(lxb_dom_interface_document(doc.value));
        if(options.dark_mode) attribute(html,"data-theme","dark");
        else attribute(html,"data-theme","light");
        if(options.e_ink_mode) attribute(html,"data-chima-eink-mode","true");
        attribute(html,"data-compact-glossary",options.compact_glossary?"true":"false");
        attribute(html,"data-glossary-layout-mode",options.compact_glossary?"compact":"default");
        attribute(html,"style","--font-size-no-units:"+std::to_string(options.font_size_px));
        auto* popup = element(doc, "div");
        attribute(popup,"id","yomitan-popup");
        attribute(popup,"class","yomitan-popup popup-container popup");
        auto* entries = element(doc, "main");
        attribute(entries,"id","entries");
        attribute(entries,"class","entries");
        auto* article = element(doc, "article");
        attribute(article,"class","entry");
        auto* entry_body = element(doc, "div");
        attribute(entry_body,"class","entry-body");
        append(lxb_dom_interface_node(body), lxb_dom_interface_node(popup));
        append(lxb_dom_interface_node(popup), lxb_dom_interface_node(entries));
        append(lxb_dom_interface_node(entries), lxb_dom_interface_node(article));
        append(lxb_dom_interface_node(article), lxb_dom_interface_node(entry_body));
        elements.reserve(range.end_operation - range.first_operation + 12);
        elements.push_back({html,none,none,0,"html"});
        elements.push_back({body,0,none,0,"body"});
        elements.push_back({popup,1,none,0,"div"});
        elements.push_back({entries,2,none,0,"main"});
        elements.push_back({article,3,none,0,"article"});
        elements.push_back({entry_body,4,none,0,"div"});
        uint32_t root_element = 5;
        uint32_t definition_list_id = none, definition_item_id = none;
        if (!range.card) {
            // Mirror the WebView ancestry of one glossary so custom CSS written against
            // .yomitan-popup / .yomitan-glossary / .gloss-content / .definition-item and
            // [data-dictionary="..."] resolves the same way.
            auto* dictionary_group = element(doc, "div");
            attribute(dictionary_group,"class","dictionary-group");
            if (dict_name && *dict_name) attribute(dictionary_group,"data-dictionary",dict_name);
            auto* definition_list = element(doc, "ol");
            attribute(definition_list,"class","definition-list");
            attribute(definition_list,"data-count","1");
            auto* definition_item = element(doc, "li");
            attribute(definition_item,"class","definition-item");
            if (dict_name && *dict_name) attribute(definition_item,"data-dictionary",dict_name);
            auto* definition_content = element(doc, "div");
            attribute(definition_content,"class","definition-item-content");
            auto* gloss_content = element(doc, "div");
            attribute(gloss_content,"class","gloss-content yomitan-glossary");
            auto* root = element(doc, "span");
            // buildGlossaryNode() emits span.gloss-plain-text for a JSON-less glossary and
            // span.structured-content for structured content; selectors on either name must match.
            attribute(root, "class", range.json ? "structured-content" : "gloss-plain-text");
            if(!range.json)attribute(root,"style","white-space:pre-wrap");
            append(lxb_dom_interface_node(entry_body), lxb_dom_interface_node(dictionary_group));
            append(lxb_dom_interface_node(dictionary_group), lxb_dom_interface_node(definition_list));
            append(lxb_dom_interface_node(definition_list), lxb_dom_interface_node(definition_item));
            append(lxb_dom_interface_node(definition_item), lxb_dom_interface_node(definition_content));
            append(lxb_dom_interface_node(definition_content), lxb_dom_interface_node(gloss_content));
            append(lxb_dom_interface_node(gloss_content), lxb_dom_interface_node(root));
            const auto dictionary_group_id = checked_index(elements.size());
            elements.push_back({dictionary_group,root_element,none,0,"div"});
            definition_list_id = checked_index(elements.size());
            elements.push_back({definition_list,dictionary_group_id,none,0,"ol"});
            definition_item_id = checked_index(elements.size());
            elements.push_back({definition_item,definition_list_id,none,0,"li"});
            const auto definition_content_id = checked_index(elements.size());
            elements.push_back({definition_content,definition_item_id,none,0,"div"});
            const auto gloss_content_id = checked_index(elements.size());
            elements.push_back({gloss_content,definition_content_id,none,0,"div"});
            root_element = checked_index(elements.size());
            elements.push_back({root,gloss_content_id,none,0,"span"});
        }
        std::vector<uint32_t> stack{root_element};
        const size_t first = range.first_operation, last = range.end_operation;
        operation_elements.reserve(last - first);
        uint32_t next_disclosure = 0;
        dc_profile::open(styled_dom);
        for (size_t at = first; at < last; ++at) {
            const auto& op = input.operations[at];
            if (op.kind == OpKind::close || op.kind == OpKind::reading_close) {
                const bool table_close=elements[stack.back()].tag=="table";
                operation_elements.push_back(stack.back()); stack.pop_back();
                if(table_close)stack.pop_back();
                continue;
            }
            if (op.kind == OpKind::text) {
                const auto text = input.value(op.token);
                auto* node = lxb_dom_document_create_text_node(lxb_dom_interface_document(doc.value), bytes(text), text.size());
                if (!node) throw std::bad_alloc();
                append(lxb_dom_interface_node(elements[stack.back()].dom), lxb_dom_interface_node(node));
                operation_elements.push_back(stack.back()); continue;
            }
            std::string_view tag_sv;
            if (op.kind == OpKind::reading_open) {
                tag_sv = "rt";
            } else if (input.tokens[op.token].kind == Kind::object) {
                uint32_t f_tag = none, f_ruby = none, f_type = none;
                for (auto cur = op.token + 1; cur < input.tokens[op.token].end;) {
                    const auto k = input.value(cur++);
                    if (k == "tag") f_tag = cur;
                    else if (k == "ruby") f_ruby = cur;
                    else if (k == "type") f_type = cur;
                    cur = input.tokens[cur].end;
                }
                tag_sv = scalar_view(input, f_tag);
                if (op.kind == OpKind::open && f_ruby != none) tag_sv = "ruby";
                if (tag_sv.empty()) tag_sv = "span";
                if (scalar_view(input, f_type) == "image") tag_sv = "img";
            } else {
                tag_sv = "span";
            }
            std::string tag(tag_sv);
            if(tag=="img") {
                // Mirror the shipping image hierarchy so descendant CSS sizes the
                // container rather than an invented direct image box.
                auto synthetic=[&](std::string_view tag_name,std::string_view classes,uint32_t parent) {
                    auto* dom=element(doc,tag_name);attribute(dom,"class",classes);
                    append(lxb_dom_interface_node(elements[parent].dom),lxb_dom_interface_node(dom));
                    const auto id=checked_index(elements.size());
                    size_t open_size=0;
                    const bool closed=elements[parent].tag=="details" &&
                        !lxb_dom_element_get_attribute(elements[parent].dom,bytes("open"),4,&open_size);
                    elements.push_back({dom,parent,op.token,0,std::string(tag_name),false,elements[parent].disclosure_hidden || closed});
                    return id;
                };
                const auto link=synthetic("a","gloss-image-link gloss-sc-a",stack.back());
                copy_attributes(input,op.token,elements[link].dom);
                const auto data=find(input,op.token,"data");
                auto field=[&](std::string_view name) {
                    auto value=find(input,op.token,name);
                    if(value==none && data!=none)value=find(input,data,name);
                    return scalar(input,value);
                };
                auto numeric=[&](std::string_view name,float fallback) {
                    const auto value=field(name);
                    return CssNumeric(value,1,16,0).evaluate().value_or(fallback);
                };
                const float natural_width=numeric("width",100),natural_height=numeric("height",100);
                const float preferred_width=numeric("preferredWidth",0),preferred_height=numeric("preferredHeight",0);
                const float aspect=std::max(.01f,(preferred_height>0?preferred_height:natural_height)/
                    std::max(.01f,preferred_width>0?preferred_width:natural_width));
                const float used_width=preferred_width>0?preferred_width:preferred_height>0?preferred_height/aspect:natural_width;
                auto* link_dom = elements[link].dom;
                const auto path = field("path");
                attribute(link_dom, "data-path", path.empty() ? field("src") : path);
                if (options.dictionary_names && source < options.dictionary_names_count && options.dictionary_names[source])
                    attribute(link_dom, "data-dict-name", options.dictionary_names[source]);
                const auto appearance = field("appearance");
                attribute(link_dom, "data-appearance", appearance.empty() ? "auto" : appearance);
                attribute(link_dom, "data-background", field("background") == "false" ? "false" : "true");
                const auto rendering = field("imageRendering");
                attribute(link_dom, "data-image-rendering", rendering.empty() ?
                    (field("pixelated") == "true" ? "pixelated" : "auto") : rendering);
                attribute(link_dom, "data-image-load-state", "unloaded");
                const auto align = field("verticalAlign");
                std::string link_css = "max-width:100%;";
                if (!align.empty()) {
                    attribute(link_dom, "data-vertical-align", align);
                    link_css += "vertical-align:" + align + ";";
                }
                attribute(link_dom, "style", link_css + inline_css(input, op.token));
                const auto units=field("sizeUnits");
                if(!units.empty())attribute(elements[link].dom,"data-size-units",units);
                attribute(elements[link].dom,"data-has-aspect-ratio","true");
                const auto container=synthetic("span","gloss-image-container",link);
                elements[container].sizing_only=true;
                auto container_css = "width:" + std::to_string(used_width) + "em;max-width:100%;";
                if (const auto border = field("border"); !border.empty()) container_css += "border:" + border + ";";
                if (const auto radius = field("borderRadius"); !radius.empty()) container_css += "border-radius:" + radius + ";";
                attribute(elements[container].dom, "style", container_css);
                const auto sizer=synthetic("span","gloss-image-sizer",container);
                elements[sizer].sizing_only=true;
                attribute(elements[sizer].dom,"style","padding-top:"+std::to_string(aspect*100)+"%");
                synthetic("span","gloss-image-background",container);
                const auto image=synthetic("img","gloss-image gloss-sc-img",container);
                attribute(elements[image].dom, "style", "max-width:100%");
                elements[image].image_container=container;
                stack.push_back(image);operation_elements.push_back(image);continue;
            }
            // Emit real <a> elements for structured-content links so dictionary CSS
            // selectors targeting `a` (e.g. `a:not(:last-child)::after { content: " | "; }`,
            // `a + a::before`, `:has(a)`, link colors/underlines) match like Yomitan/HoshiReader.
            const bool link=tag=="a";
            if(tag=="table") {
                auto* wrapper=element(doc,"div");
                attribute(wrapper,"class","gloss-sc-table-container");
                append(lxb_dom_interface_node(elements[stack.back()].dom),lxb_dom_interface_node(wrapper));
                const auto wrapper_id=checked_index(elements.size());
                elements.push_back({wrapper,stack.back(),op.token,0,"div",false,elements[stack.back()].disclosure_hidden});
                stack.push_back(wrapper_id);
            }
            auto* node = element(doc, tag);
            if (!range.card) attribute(node, "class", link?"gloss-link gloss-sc-a":"gloss-sc-" + tag);
            copy_attributes(input,op.token,node);
            auto& parent = elements[stack.back()];
            uint32_t disclosure = none;
            if (tag == "details") {
                disclosure = next_disclosure++;
                if (options.expand_details) {
                    attribute(node, "open", "");
                } else if (options.open_details_set) {
                    bool open = false;
                    for (size_t i = 0; i < options.open_details_count; ++i) {
                        if (options.open_details[i] == disclosure) { open = true; break; }
                    }
                    if (open) attribute(node, "open", "");
                    else lxb_dom_element_remove_attribute(node, bytes("open"), 4);
                }
            } else if (tag == "summary" && parent.tag == "details" && !parent.has_summary) {
                parent.has_summary = true;
                disclosure = parent.disclosure;
            }
            append(lxb_dom_interface_node(elements[stack.back()].dom),lxb_dom_interface_node(node));
            const auto id = checked_index(elements.size());
            size_t attribute_length = 0;
            const bool closed = parent.tag == "details" && !lxb_dom_element_get_attribute(parent.dom,bytes("open"),4,&attribute_length);
            const bool disclosure_hidden = parent.disclosure_hidden || (closed && !(tag == "summary" && disclosure != none));
            elements.push_back({node,stack.back(),op.token,0,tag,false,disclosure_hidden});
            elements.back().disclosure = disclosure;
            stack.push_back(id); operation_elements.push_back(id);
        }
        dc_profile::close(styled_dom);
        dc_profile::add("styled.dom", styled_dom.total);
        dc_profile::count("dom.elements", static_cast<int64_t>(elements.size()));
        dc_profile::open(styled_attach);
        dc_profile::count("sheet.candidates", static_cast<int64_t>(candidates.size()));
        dc_profile::count("sheet.generated", static_cast<int64_t>(generated_rules.size()));
        auto* css_document = lxb_dom_interface_document(doc.value);
        bool css_inited = false;
        auto ensure_css_init = [&]() {
            if (!css_inited) {
                require_status(lxb_dom_document_css_init(css_document, false), "CSS init failed");
                css_inited = true;
            }
        };
        dc_profile::Span index_span;
        dc_profile::open(index_span);
        build_index(*matcher);
        dc_profile::close(index_span);
        dc_profile::add("attach.index", index_span.total);
        flat_declarations.reserve(elements.size() * 8);
        if (index.overflow) dc_profile::count("attach.class_overflow");
        std::unordered_map<lxb_dom_element_t*,uint32_t> element_index;
        auto ensure_element_index = [&]() {
            if (!element_index.empty()) return;
            element_index.reserve(elements.size() * 2);
            for(uint32_t i=0;i<elements.size();++i)element_index.emplace(elements[i].dom,i);
        };
        for(size_t candidate_at=0;candidate_at<candidates.size();++candidate_at) {
            const auto& candidate=candidates[candidate_at];
            if (!candidate.width.matches(viewport_width)) continue;
            // If build_index() overflowed (>64 classes), index.resolved is incomplete;
            // keep all rules eligible so they fall through to full Lexbor matching.
            bool possible=index.overflow;
            if(!possible && candidate_at<alternative_slots.size()) {
                for(const auto& required:alternative_slots[candidate_at]) {
                    bool all=true;
                    for(const auto slot:required) if(index.resolved[slot]==MatchIndex::kNone){all=false;break;}
                    if(all){possible=true;break;}
                }
            }
            if(possible) {
                dc_profile::count("attach.rules");
                if(verify_candidates) {
                    ensure_css_init();
                    require_status(lxb_dom_document_style_attach(css_document,candidate.rule),"CSS matching failed");
                } else if(candidate_at<programs.size() && programs[candidate_at].supported && !index.overflow) {
                    dc_profile::count("attach.fast");
                    static const bool verify_fast = std::getenv("DC_VERIFY_FAST") != nullptr;
                    if(!verify_fast) {
                        attach_fast(programs[candidate_at],candidate,css_document);
                    } else {
                        ensure_css_init();
                        ensure_element_index();
                        const auto first=flat_declarations.size();
                        attach_fast(programs[candidate_at],candidate,css_document);
                        const auto middle=flat_declarations.size();
                        FlatContext context{this,css_document,&candidate,&element_index};
                        require_status(lxb_selectors_find(css_document->css->selectors,
                            lxb_dom_interface_node(doc.value),candidate.rule->selector,collect_declaration,&context),
                            "CSS matching failed");
                        const auto end=flat_declarations.size();
                        using Entry=std::tuple<uint32_t,uint32_t,uint32_t>;
                        std::vector<Entry> fast, slow;
                        for(auto at=first;at<middle;++at)
                            fast.emplace_back(flat_declarations[at].element,flat_declarations[at].specificity,flat_declarations[at].decl_idx);
                        for(auto at=middle;at<end;++at)
                            slow.emplace_back(flat_declarations[at].element,flat_declarations[at].specificity,flat_declarations[at].decl_idx);
                        std::sort(fast.begin(),fast.end());
                        std::sort(slow.begin(),slow.end());
                        if(fast!=slow) {
                            std::fprintf(stderr,"FAST MISMATCH rule=%zu fast=%zu slow=%zu\n",candidate_at,fast.size(),slow.size());
                            std::fprintf(stderr,"  selectors:");
                            for(auto* list=candidate.rule->selector;list;list=list->next) {
                                std::fprintf(stderr," [");
                                for(auto* sel=list->first;sel;sel=sel->next)
                                    std::fprintf(stderr," type=%d comb=%d name=%.*s",static_cast<int>(sel->type),
                                        static_cast<int>(sel->combinator),static_cast<int>(sel->name.length),
                                        sel->name.data?reinterpret_cast<const char*>(sel->name.data):"");
                                std::fprintf(stderr," ]");
                            }
                            std::fprintf(stderr,"\n  slow elements:");
                            for(const auto& e:slow)std::fprintf(stderr," %u",std::get<0>(e));
                            for(const auto& e:slow) {
                                const auto at=std::get<0>(e);
                                std::fprintf(stderr,"\n  element %u tag=%s",at,elements[at].tag.c_str());
                                size_t size=0;
                                const auto* cls=lxb_dom_element_get_attribute(elements[at].dom,bytes("class"),5,&size);
                                if(cls)std::fprintf(stderr," class=%.*s",static_cast<int>(size),reinterpret_cast<const char*>(cls));
                            }
                            if(slow.empty())for(const auto& e:fast) {
                                const auto at=std::get<0>(e);
                                size_t local=0;
                                const auto* name=lxb_dom_element_local_name(elements[at].dom,&local);
                                std::fprintf(stderr,"\n  fast-only element %u tag=%s local=%.*s",at,elements[at].tag.c_str(),
                                    static_cast<int>(local),reinterpret_cast<const char*>(name));
                            }
                            std::fprintf(stderr,"\n");
                            for(size_t i=0;i<std::max(fast.size(),slow.size())&&i<4;++i) {
                                const auto show=[&](const std::vector<Entry>& v){
                                    if(i<v.size())std::fprintf(stderr,"  [e=%u sp=%u]",std::get<0>(v[i]),std::get<1>(v[i]));
                                    else std::fprintf(stderr,"  [none]");};
                                std::fprintf(stderr,"  %zu fast",i); show(fast); std::fprintf(stderr," slow"); show(slow); std::fprintf(stderr,"\n");
                            }
                            throw std::runtime_error("fast matcher mismatch");
                        }
                        flat_declarations.resize(middle);
                    }
                } else {
                    dc_profile::count("attach.fallback");
                    ensure_css_init();
                    ensure_element_index();
                    const auto before=flat_declarations.size();
                    FlatContext context{this,css_document,&candidate,&element_index};
                    require_status(lxb_selectors_find(css_document->css->selectors,
                        lxb_dom_interface_node(doc.value),candidate.rule->selector,collect_declaration,&context),
                        "CSS matching failed");
                    if(flat_declarations.size()==before)dc_profile::count("attach.empty");
                }
            } else if(verify_candidates) {
                dc_profile::count("attach.verify");
                ensure_css_init();
                bool matched=false;
                auto callback=[](lxb_dom_node_t*,lxb_css_selector_specificity_t,void* value)->lxb_status_t{*static_cast<bool*>(value)=true;return LXB_STATUS_OK;};
                require_status(lxb_selectors_find(css_document->css->selectors,lxb_dom_interface_node(doc.value),candidate.rule->selector,callback,&matched),"CSS candidate verification failed");
                if(matched)throw std::runtime_error("CSS candidate filter rejected a matching rule");
            }
        }
        // Match pseudo-elements against their originating elements without adding
        // DOM children (which would change :empty and structural selectors).
        const size_t base_element_count = elements.size();
        std::vector<uint32_t> gen_matched;
        for(const auto& entry:generated_rules) {
            bool possible = true;
            if (!index.overflow) {
                for(const auto slot : entry.required_slots) {
                    if(index.resolved[slot] == MatchIndex::kNone) { possible = false; break; }
                }
            }
            if(!possible) continue;
            const auto& candidate=candidates[entry.candidate];
            if (!candidate.width.matches(viewport_width)) continue;
            auto* list=entry.list;
            gen_matched.clear();
            if (!verify_candidates && entry.owner_program.supported && !index.overflow) {
                for (const auto& part : entry.owner_program.parts) {
                    const auto& rightmost = part.compounds.back();
                    if (rightmost.has_root) {
                        if (base_element_count > 0 && match_part(part, 0)) gen_matched.push_back(0);
                        continue;
                    }
                    bool impossible = false;
                    buckets.assign(index.words, ~0ull);
                    for (const auto& key : rightmost.keys) {
                        const auto id = index.resolved[key.slot];
                        if (id == MatchIndex::kNone) { impossible = true; break; }
                        const auto* bits = key.kind == fastmatch::Kind::Tag ? &index.tag_bits
                                         : key.kind == fastmatch::Kind::Class ? &index.class_bits
                                         : key.kind == fastmatch::Kind::Id ? &index.id_bits : &index.attr_bits;
                        const auto* at = bits->data() + static_cast<size_t>(id) * index.words;
                        for (size_t w = 0; w < index.words; ++w) buckets[w] &= at[w];
                    }
                    if (impossible) continue;
                    for (size_t w = 0; w < index.words; ++w) {
                        for (uint64_t bits = buckets[w]; bits; bits &= bits - 1) {
                            const auto el = static_cast<uint32_t>(w * 64 + __builtin_ctzll(bits));
                            if (el >= base_element_count) continue;
                            if (match_part(part, el, true)) gen_matched.push_back(el);
                        }
                    }
                }
            } else {
                ensure_css_init();
                std::vector<lxb_css_selector_t> selectors = entry.owner_selectors;
                auto owner_list = entry.owner_list;
                for(size_t i=0;i<selectors.size();++i) {
                    selectors[i].prev=i?&selectors[i-1]:nullptr;
                    selectors[i].next=i+1<selectors.size()?&selectors[i+1]:nullptr;
                    selectors[i].list=&owner_list;
                }
                owner_list.first=&selectors.front();owner_list.last=&selectors.back();
                std::vector<lxb_dom_element_t*> matched;
                auto callback=[](lxb_dom_node_t* node,lxb_css_selector_specificity_t,void* context)->lxb_status_t {
                    try {static_cast<std::vector<lxb_dom_element_t*>*>(context)->push_back(lxb_dom_interface_element(node));return LXB_STATUS_OK;}
                    catch(...){return LXB_STATUS_ERROR_MEMORY_ALLOCATION;}
                };
                require_status(lxb_selectors_find(lxb_dom_interface_document(doc.value)->css->selectors,
                    lxb_dom_interface_node(doc.value),&owner_list,callback,&matched),"Generated content matching failed");
                if (!matched.empty()) {
                    ensure_element_index();
                    for (auto* dom : matched) {
                        // Universal-owner generated rules (e.g. the e-ink `*::before`/`*::after`
                        // reset in base.css) also match DOM nodes outside the compiled element
                        // tree, such as <head>. Skip them instead of throwing.
                        const auto owner_it = element_index.find(dom);
                        if (owner_it != element_index.end()) gen_matched.push_back(owner_it->second);
                    }
                }
            }
            for(const auto owner : gen_matched) {
                auto& slot = entry.kind == 1 ? elements[owner].before
                    : entry.kind == 2 ? elements[owner].marker_pseudo
                    : elements[owner].after;
                auto id = slot;
                if(id==none) {
                    id=checked_index(elements.size());
                    // push_back can invalidate the reference into the owner.
                    slot=id;
                    elements.push_back({element(doc,"span"),owner,none,0,"span"});
                }
                auto specificity=list->specificity;
                lxb_css_selector_sp_set_b(specificity,lxb_css_selector_sp_b(specificity)-1);
                lxb_css_selector_sp_add_c(specificity,1);
                ensure_css_init();
                require_status(lxb_dom_element_style_list_append(elements[id].dom,candidate.rule->declarations,specificity),
                    "Generated content cascade failed");
            }
        }
        /* True O(N) counting sort bucketing flat sheet declarations by element. */
        flat_ranges.assign(elements.size() + 1, 0);
        for (const auto& d : flat_declarations) ++flat_ranges[d.element + 1];
        for (size_t i = 0; i < elements.size(); ++i) flat_ranges[i + 1] += flat_ranges[i];
        if (!flat_declarations.empty()) {
            std::vector<FlatDeclaration> sorted(flat_declarations.size());
            std::vector<uint32_t> cursors(flat_ranges.begin(), flat_ranges.begin() + elements.size());
            for (const auto& d : flat_declarations) sorted[cursors[d.element]++] = d;
            flat_declarations.swap(sorted);
        }
        dc_profile::close(styled_attach);
        dc_profile::add("styled.attach", styled_attach.total);
        dc_profile::open(styled_resolve);
        resolve_styles();
        dc_profile::close(styled_resolve);
        dc_profile::add("styled.resolve", styled_resolve.total);
        std::unordered_map<std::string, int> css_counters;
        auto apply_counters = [&](uint32_t style_id, int initial_offset = 0) {
            const auto& props = output.computed[style_id];
            if (const auto reset = property(props, "counter-reset"); !reset.empty() && reset != "none") {
                const auto tokens = css_words(reset);
                for (size_t i = 0; i < tokens.size(); ++i) {
                    int val = initial_offset;
                    if (i + 1 < tokens.size()) {
                        int parsed = 0;
                        const auto& next = tokens[i + 1];
                        auto r = std::from_chars(next.data(), next.data() + next.size(), parsed);
                        if (r.ec == std::errc{} && r.ptr == next.data() + next.size()) {
                            val = parsed + initial_offset;
                            ++i;
                        }
                    }
                    css_counters[tokens[i]] = val;
                }
            }
            if (const auto inc = property(props, "counter-increment"); !inc.empty() && inc != "none") {
                const auto tokens = css_words(inc);
                for (size_t i = 0; i < tokens.size(); ++i) {
                    int step = 1;
                    if (i + 1 < tokens.size()) {
                        int parsed = 0;
                        const auto& next = tokens[i + 1];
                        auto r = std::from_chars(next.data(), next.data() + next.size(), parsed);
                        if (r.ec == std::errc{} && r.ptr == next.data() + next.size()) {
                            step = parsed;
                            ++i;
                        }
                    }
                    css_counters[tokens[i]] += step;
                }
            }
        };
        auto base64_encode = [](std::string_view raw) {
            static constexpr char tbl[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
            std::string out;
            out.reserve((raw.size() + 2) / 3 * 4);
            size_t i = 0;
            while (i + 2 < raw.size()) {
                uint32_t v = (static_cast<uint8_t>(raw[i]) << 16) | (static_cast<uint8_t>(raw[i + 1]) << 8) | static_cast<uint8_t>(raw[i + 2]);
                out.push_back(tbl[(v >> 18) & 63]); out.push_back(tbl[(v >> 12) & 63]);
                out.push_back(tbl[(v >> 6) & 63]); out.push_back(tbl[v & 63]);
                i += 3;
            }
            if (i < raw.size()) {
                uint32_t v = static_cast<uint8_t>(raw[i]) << 16;
                if (i + 1 < raw.size()) v |= static_cast<uint8_t>(raw[i + 1]) << 8;
                out.push_back(tbl[(v >> 18) & 63]); out.push_back(tbl[(v >> 12) & 63]);
                out.push_back(i + 1 < raw.size() ? tbl[(v >> 6) & 63] : '=');
                out.push_back('=');
            }
            return out;
        };
        auto serialize_svg = [&](auto&& self, lxb_dom_node_t* n, std::string& out, bool root_svg) -> void {
            if (!n) return;
            if (n->type == LXB_DOM_NODE_TYPE_TEXT) {
                const auto& d = lxb_dom_interface_character_data(n)->data;
                out.append(reinterpret_cast<const char*>(d.data), d.length);
                return;
            }
            if (n->type != LXB_DOM_NODE_TYPE_ELEMENT) return;
            auto* el = lxb_dom_interface_element(n);
            size_t len = 0;
            const auto* local = lxb_dom_element_local_name(el, &len);
            const std::string_view name(reinterpret_cast<const char*>(local), len);
            out.push_back('<'); out.append(name);
            bool has_xmlns = false;
            for (auto* a = lxb_dom_element_first_attribute(el); a; a = lxb_dom_element_next_attribute(a)) {
                size_t nl = 0, vl = 0;
                const auto* an = lxb_dom_attr_local_name(a, &nl);
                const auto* av = lxb_dom_attr_value(a, &vl);
                std::string_view key(reinterpret_cast<const char*>(an), nl);
                if (key == "xmlns") has_xmlns = true;
                static constexpr std::pair<std::string_view, std::string_view> svg_case[] = {
                    {"viewbox", "viewBox"}, {"preserveaspectratio", "preserveAspectRatio"},
                    {"gradientunits", "gradientUnits"}, {"gradienttransform", "gradientTransform"},
                    {"clippathunits", "clipPathUnits"}, {"patternunits", "patternUnits"},
                    {"patterntransform", "patternTransform"}, {"spreadmethod", "spreadMethod"},
                    {"stddeviation", "stdDeviation"}, {"markerwidth", "markerWidth"},
                    {"markerheight", "markerHeight"}, {"markerunits", "markerUnits"},
                    {"refx", "refX"}, {"refy", "refY"}, {"textlength", "textLength"},
                    {"lengthadjust", "lengthAdjust"}, {"startoffset", "startOffset"},
                    {"maskunits", "maskUnits"}, {"maskcontentunits", "maskContentUnits"},
                };
                for (const auto& [lo, camel] : svg_case) if (key == lo) { key = camel; break; }
                out.push_back(' '); out.append(key); out.append("=\"");
                if (av) {
                    for (size_t k = 0; k < vl; ++k) {
                        const char ch = static_cast<char>(av[k]);
                        if (ch == '"') out.append("&quot;");
                        else if (ch == '&') out.append("&amp;");
                        else if (ch == '<') out.append("&lt;");
                        else out.push_back(ch);
                    }
                }
                out.push_back('"');
            }
            if (root_svg && !has_xmlns) out.append(" xmlns=\"http://www.w3.org/2000/svg\"");
            out.push_back('>');
            for (auto* ch = n->first_child; ch; ch = ch->next) self(self, ch, out, false);
            out.append("</"); out.append(name); out.push_back('>');
        };
        auto generated=[&](uint32_t id, uint32_t owner_id = none) {
            if(id==none || elements[id].hidden)return;
            const auto& node=elements[id];const auto content=property(output.computed[node.style],"content");
            if(content.empty() || content=="none" || content=="normal")return;
            auto* raw=lxb_css_syntax_tokenizer_create();if(!raw)throw std::bad_alloc();
            std::unique_ptr<lxb_css_syntax_tokenizer_t,decltype(&lxb_css_syntax_tokenizer_destroy)> tokens(raw,lxb_css_syntax_tokenizer_destroy);
            css_require(lxb_css_syntax_tokenizer_init(raw));
            lxb_css_syntax_tokenizer_buffer_set(raw,bytes(content),content.size());
            std::string text;
            for(;;) {
                auto* token=lxb_css_syntax_token(raw);if(!token)throw std::runtime_error("Generated content tokenization failed");
                if(token->type==LXB_CSS_SYNTAX_TOKEN__EOF)break;
                if(token->type==LXB_CSS_SYNTAX_TOKEN_STRING)text.append(reinterpret_cast<const char*>(token->types.string.data),token->types.string.length);
                else if(token->type==LXB_CSS_SYNTAX_TOKEN_FUNCTION) {
                    std::string_view fn(reinterpret_cast<const char*>(token->types.function.data),token->types.function.length);
                    if(fn=="counter") {
                        lxb_css_syntax_token_consume(raw);
                        std::string cname;
                        for(;;) {
                            auto* arg=lxb_css_syntax_token(raw);
                            if(!arg || arg->type==LXB_CSS_SYNTAX_TOKEN__EOF || arg->type==LXB_CSS_SYNTAX_TOKEN_R_PARENTHESIS)break;
                            if(cname.empty() && arg->type==LXB_CSS_SYNTAX_TOKEN_IDENT)
                                cname.assign(reinterpret_cast<const char*>(arg->types.ident.data),arg->types.ident.length);
                            lxb_css_syntax_token_consume(raw);
                        }
                        if(!cname.empty())text+=std::to_string(css_counters[cname]);
                        auto* close=lxb_css_syntax_token(raw);
                        if(close && close->type==LXB_CSS_SYNTAX_TOKEN_R_PARENTHESIS)lxb_css_syntax_token_consume(raw);
                        continue;
                    } else { ++output.unsupported; return; }
                }
                else if(token->type!=LXB_CSS_SYNTAX_TOKEN_WHITESPACE){++output.unsupported;return;}
                lxb_css_syntax_token_consume(raw);
            }
            if(text.empty())return;
            if(owner_id!=none && property(output.computed[node.style],"position")=="absolute") {
                // Emit as a zero-height marker paragraph when the owner is a block container
                // (e.g. .definition-item::before) so nested list items with their own ::before
                // markers never shadow the outer block's badge.
                const auto owner_display = output.info[elements[owner_id].style].display;
                const bool owner_is_block = owner_display != "inline" && owner_display != "inline-block" && owner_display != "inline-flex";
                if (owner_is_block && owner_id == definition_item_id) {
                    const auto moff = output.save(text);
                    const auto mlen = checked_index(text.size());
                    const auto pid = checked_index(output.paragraphs.size());
                    output.paragraphs.push_back({checked_index(output.runs.size()), 0, source, cell, block_style,
                        moff, mlen, node.style, disclosure_owner, disclosure_open});
                    output.flow.push_back({0, pid, source, cell});
                    return;
                }
                elements[owner_id].marker=std::move(text);
                elements[owner_id].marker_style=node.style;
                elements[owner_id].marker_used=false;
                marker_owner=owner_id;
                return;
            }
            const auto first_run=checked_index(output.runs.size());
            const bool want_box=output.has_box_extra(node.style,output.base_font_size_px);
            if(want_box)merge_barrier=true;
            add_text(text,node.style,ruby!=none?1:0);
            if(want_box) {
                const auto count=checked_index(output.runs.size())-first_run;
                if(count){output.inline_boxes.push_back({first_run,count,node.style});merge_barrier=true;}
            }
        };
        dc_profile::open(styled_hidden);
        std::vector<bool> block_descendants(elements.size(),false);
        for(size_t i=elements.size();i-->0;) {
            if(elements[i].hidden || elements[i].parent==none)continue;
            if(property(output.computed[elements[i].style],"position")=="absolute")continue;
            const auto display=output.info[elements[i].style].display;
            const auto pdisp=output.info[elements[elements[i].parent].style].display;
            const bool parent_row_flex=(pdisp=="flex" || pdisp=="inline-flex") &&
                property(output.computed[elements[elements[i].parent].style],"flex-direction")!="column" &&
                property(output.computed[elements[elements[i].parent].style],"flex-direction")!="column-reverse";
            const bool block=display!="inline" && display!="inline-block" && display!="inline-flex" &&
                display!="flex" && display!="ruby" && display!="ruby-text" && display!="contents";
            if((block && !parent_row_flex) || block_descendants[i])block_descendants[elements[i].parent]=true;
        }
        dc_profile::close(styled_hidden);
        dc_profile::add("styled.hidden", styled_hidden.total);
        if (elements[root_element].hidden) return;
        bool wrap_definition_item = false;
        if (!range.card && definition_item_id != none && !options.compact_glossary) {
            const uint32_t def_index = (options.definition_indices && source < options.definition_indices_count && options.definition_indices[source] > 0)
                ? options.definition_indices[source] : 1u;
            apply_counters(elements[definition_list_id].style, static_cast<int>(def_index) - 1);
            apply_counters(elements[definition_item_id].style);
            const auto& def_props = output.computed[elements[definition_item_id].style];
            const auto pad_left = property(def_props, "padding-left");
            const auto pad_left_n = pad_left.empty() ? std::optional<float>{} : CssNumeric(pad_left, output.styles[elements[definition_item_id].style].font_size_px, output.base_font_size_px, 0).evaluate(false);
            if (elements[definition_item_id].before != none || (pad_left_n && *pad_left_n > 0.01f)) {
                wrap_definition_item = true;
            }
        }
        if (simple && !wrap_definition_item && elements.size() == base_element_count)
            previous = {sheet, dictionary, viewport_width, output.base_font_size_px, range.json,
                        elements[root_element].style, base_element_count};
        block_style = wrap_definition_item ? elements[definition_item_id].style : elements[root_element].style;
        output.flow.push_back({2,block_style,source,none});
        if (wrap_definition_item) generated(elements[definition_item_id].before, definition_item_id);
        dc_profile::open(styled_flow);
        struct Owners { uint32_t cell,row,table,ruby,block_style,marker_owner,first_run,disclosure,disclosure_open,href_offset,href_bytes; bool block,inline_box; };
        std::vector<Owners> owners;
        std::unordered_map<uint32_t,uint32_t> list_counters;
        uint32_t reading_start = none;
        uint32_t svg_skip_depth = 0;
        for (size_t at = first; at < last; ++at) {
            const auto& op = input.operations[at];
            if (svg_skip_depth > 0) {
                if (op.kind == OpKind::open || op.kind == OpKind::reading_open) ++svg_skip_depth;
                else if (op.kind == OpKind::close || op.kind == OpKind::reading_close) --svg_skip_depth;
                continue;
            }
            const uint32_t elem_id = operation_elements[at-first];
            auto& node = elements[elem_id];
            if (node.hidden) continue;
            if (op.kind == OpKind::text) {
                size_t open_size=0;
                if(node.tag=="details" && !lxb_dom_element_get_attribute(node.dom,bytes("open"),4,&open_size)) continue;
                add_text(input.value(op.token),node.style,node.tag == "rt" || reading_start != none ? 2 : ruby != none ? 1 : 0);
                continue;
            }
            if ((op.kind == OpKind::open || op.kind == OpKind::reading_open) && node.tag == "svg") {
                std::string svg_xml;
                serialize_svg(serialize_svg, lxb_dom_interface_node(node.dom), svg_xml, true);
                const std::string data_uri = "data:image/svg+xml;base64," + base64_encode(svg_xml);
                add_text("\xef\xbf\xbc", node.style, 3);
                const auto first_property = checked_index(output.properties.size());
                auto push_prop = [&](std::string_view k, std::string_view v) {
                    output.properties.push_back({output.save(k), checked_index(k.size()), output.save(v), checked_index(v.size())});
                };
                push_prop("path", data_uri);
                size_t wl = 0, hl = 0, vbl = 0;
                const auto* wa = lxb_dom_element_get_attribute(node.dom, bytes("width"), 5, &wl);
                const auto* ha = lxb_dom_element_get_attribute(node.dom, bytes("height"), 6, &hl);
                const auto* vba = lxb_dom_element_get_attribute(node.dom, bytes("viewbox"), 7, &vbl);
                if (!vba) vba = lxb_dom_element_get_attribute(node.dom, bytes("viewBox"), 7, &vbl);
                float sw = 24.f, sh = 24.f;
                if (vba && vbl) {
                    auto nums = css_words({reinterpret_cast<const char*>(vba), vbl});
                    if (nums.size() >= 4) {
                        sw = std::strtof(nums[2].c_str(), nullptr);
                        sh = std::strtof(nums[3].c_str(), nullptr);
                    }
                }
                if (wa && wl) {
                    if (auto n = CssNumeric({reinterpret_cast<const char*>(wa), wl}, output.styles[node.style].font_size_px, output.base_font_size_px, 0).evaluate(true)) sw = *n;
                }
                if (ha && hl) {
                    if (auto n = CssNumeric({reinterpret_cast<const char*>(ha), hl}, output.styles[node.style].font_size_px, output.base_font_size_px, 0).evaluate(true)) sh = *n;
                }
                push_prop("width", std::to_string(std::max(1.f, sw)));
                push_prop("height", std::to_string(std::max(1.f, sh)));
                output.images.push_back({checked_index(output.runs.size() - 1), first_property, checked_index(output.properties.size()) - first_property});
                svg_skip_depth = 1;
                continue;
            }
            // The synthetic absolute img paints inside the inline link. Its
            // blockified display must not split the paragraph around the link.
            const auto display = node.image_container != none ? std::string_view("inline") : output.info[node.style].display;
            const bool parent_row_flex = node.parent != none &&
                (output.info[elements[node.parent].style].display == "flex" ||
                 output.info[elements[node.parent].style].display == "inline-flex") &&
                property(output.computed[elements[node.parent].style], "flex-direction") != "column" &&
                property(output.computed[elements[node.parent].style], "flex-direction") != "column-reverse";
            bool inline_flex=false;
            if(display=="flex") {
                unsigned items=0;bool text_item=false;
                for(auto* child=lxb_dom_interface_node(node.dom)->first_child;child;child=child->next) {
                    if(child->type==LXB_DOM_NODE_TYPE_ELEMENT){++items;text_item=false;}
                    else if(child->type==LXB_DOM_NODE_TYPE_TEXT) {
                        const auto& data=lxb_dom_interface_character_data(child)->data;
                        const std::string_view text(reinterpret_cast<const char*>(data.data),data.length);
                        if(!trim(text).empty() && !text_item){++items;text_item=true;}
                    }
                }
                if(items==1) {
                    if (parent_row_flex) inline_flex = true;
                    else for(auto ancestor=node.parent;ancestor!=none;ancestor=elements[ancestor].parent) {
                        const auto ancestor_display=output.info[elements[ancestor].style].display;
                        if(ancestor_display=="inline-block" || ancestor_display=="inline-flex"){inline_flex=true;break;}
                        if(ancestor_display!="inline" && ancestor_display!="ruby" && ancestor_display!="ruby-text")break;
                    }
                }
            }
            const bool is_abs = property(output.computed[node.style],"position")=="absolute";
            bool inside_inline_box = false;
            if (is_abs) {
                for (auto it = owners.rbegin(); it != owners.rend(); ++it) {
                    if (it->block) break;
                    if (it->inline_box) { inside_inline_box = true; break; }
                }
            }
            const bool container=(display=="inline-block" || display=="inline-flex") && block_descendants[elem_id];
            const bool flex_item_inline = parent_row_flex && !block_descendants[elem_id] &&
                (display == "block" || display == "flex" || display == "inline-flex" || display == "inline-block" || display == "inline");
            const bool block = !(is_abs && inside_inline_box) && !inline_flex && !flex_item_inline &&
                (container || (display != "inline" && display != "inline-block" && display != "inline-flex" && display != "ruby" && display != "ruby-text"));
            if (op.kind == OpKind::open || op.kind == OpKind::reading_open) {
                apply_counters(node.style);
                if (display == "flex" || display == "grid") ++output.unsupported;
                const bool abs_box = is_abs && inside_inline_box;
                const bool inline_box=!block && (abs_box || ((display=="inline" || display=="inline-block" || display=="inline-flex" || inline_flex || flex_item_inline) &&
                    !(display=="inline" && block_descendants[elem_id]) &&
                    (display=="inline-block" || display=="inline-flex" || flex_item_inline || output.has_box_extra(node.style,output.base_font_size_px))));
                uint32_t href_offset = 0, href_bytes = 0;
                if(node.tag=="a") {
                    size_t href_size=0;
                    const auto* href_raw=lxb_dom_element_get_attribute(node.dom,bytes("href"),4,&href_size);
                    const auto clean=href_raw?sanitize_href({reinterpret_cast<const char*>(href_raw),href_size}):std::string_view{};
                    if(!clean.empty()) {
                        href_offset=checked_index(output.links.text.size());
                        href_bytes=checked_index(clean.size());
                        output.links.text.append(clean);
                        merge_barrier=true;
                    }
                }
                // Flush inter-element whitespace before opening an inline box so
                // the leading space stays outside the styled badge rectangle.
                if (inline_box && pending_space && paragraph != none && output.paragraphs[paragraph].run_count) {
                    const uint32_t space_style = node.parent != none ? elements[node.parent].style : block_style;
                    add_text(" ", space_style, 0, true);
                    pending_space = false;
                }
                owners.push_back({cell,row,table,ruby,block_style,marker_owner,checked_index(output.runs.size()),disclosure_owner,disclosure_open,href_offset,href_bytes,block,inline_box});
                if(inline_box)merge_barrier=true;
                if (node.tag == "summary" && node.disclosure != none) {
                    disclosure_owner = node.disclosure;
                    size_t open_size = 0;
                    disclosure_open = node.parent != none &&
                        lxb_dom_element_get_attribute(elements[node.parent].dom, bytes("open"), 4, &open_size) ? 1 : 0;
                }
                if (block) flush();
                const bool structural = node.tag == "table" || node.tag == "tr" || node.tag == "td" || node.tag == "th" || node.tag == "tbody" || node.tag == "thead" || node.tag == "tfoot";
                if (block && !structural) output.flow.push_back({2,node.style,source,cell});
                if (block) block_style = node.style;
                if(display=="list-item") {
                    const auto type=output.info[node.style].list_style_type;
                    if(type!="none") {
                        if(node.tag=="summary" && node.disclosure != none) {
                            size_t open_size=0;
                            const bool open=node.parent!=none && lxb_dom_element_get_attribute(elements[node.parent].dom,bytes("open"),4,&open_size);
                            node.marker=open?"\xe2\x96\xbe ":"\xe2\x96\xb8 ";
                        } else if(type=="decimal")node.marker=std::to_string(++list_counters[node.parent])+".";
                        else if(type=="circle")node.marker="\xe2\x97\xa6";
                        else if(type=="square")node.marker="\xe2\x96\xaa";
                        else if(type.size()>=2 && (type.front()=='\"' || type.front()=='\'') && type.back()==type.front())
                            node.marker=type.substr(1,type.size()-2);
                        else if(type.empty() || type=="disc")node.marker="\xe2\x80\xa2";
                        else ++output.unsupported;
                    }
                    if(node.marker_pseudo!=none) {
                        const auto& mnode = elements[node.marker_pseudo];
                        const auto mcontent = property(output.computed[mnode.style], "content");
                        if(mnode.hidden || mcontent=="none" || mcontent=="\"\"" || mcontent=="''") {
                            node.marker.clear();
                        } else if(!mcontent.empty() && mcontent!="normal") {
                            if(mcontent.size()>=2 && (mcontent.front()=='\"' || mcontent.front()=='\'') && mcontent.back()==mcontent.front())
                                node.marker = mcontent.substr(1, mcontent.size()-2);
                        }
                        if(!node.marker.empty()) node.marker_style = mnode.style;
                    }
                    if(!node.marker.empty())marker_owner=operation_elements[at-first];
                    else if(marker_owner!=none && elements[marker_owner].marker_used)marker_owner=none;
                }
                if (node.tag == "table") {
                    output.flow.push_back({2,elements[node.parent].style,source,cell});
                    table = checked_index(output.tables.size());
                    output.tables.push_back({checked_index(output.rows.size()),0,source,cell,node.style});
                    output.flow.push_back({1,table,source,cell});
                }
                else if (node.tag == "tr" && table != none) { row = checked_index(output.rows.size()); output.rows.push_back({checked_index(output.cells.size()),0,table}); ++output.tables[table].row_count; }
                else if ((node.tag == "td" || node.tag == "th") && row != none) {
                    cell = checked_index(output.cells.size());
                    output.cells.push_back({checked_index(output.paragraphs.size()),0,row,positive(input,op.token,"colSpan"),positive(input,op.token,"rowSpan"),node.style});
                    ++output.rows[row].cell_count;
                } else if (node.tag == "ruby") {
                    ruby = checked_index(output.rubies.size()); output.rubies.push_back({checked_index(output.runs.size()),0,0,0});
                } else if (node.tag == "rt" && ruby != none) {
                    auto& r = output.rubies[ruby];
                    r.base_run_count = checked_index(output.runs.size()) - r.first_base_run;
                    r.first_reading_run = checked_index(output.runs.size()); reading_start = r.first_reading_run;
                } else if (node.tag == "br") add_text("\n",node.style,0,true);
                else if (node.tag == "img") {
                    add_text("\xef\xbf\xbc",node.style,3);
                    const auto first_property=checked_index(output.properties.size());
                    auto copy=[&](uint32_t object) {
                        if(input.tokens[object].kind!=Kind::object)return;
                        for(auto at=object+1;at<input.tokens[object].end;) {
                            const auto name=input.value(at++);const auto value=scalar(input,at);
                            if(input.tokens[at].kind==Kind::string || input.tokens[at].kind==Kind::number || input.tokens[at].kind==Kind::boolean)
                                output.properties.push_back({output.save(name),checked_index(name.size()),output.save(value),checked_index(value.size())});
                            at=input.tokens[at].end;
                        }
                    };
                    if (node.image_container != none) {
                        auto save_style = [&](std::string_view name, uint32_t id) {
                            const auto value = std::to_string(elements[id].style);
                            output.properties.push_back({output.save(name), checked_index(name.size()), output.save(value), checked_index(value.size())});
                        };
                        save_style("container-style", node.image_container);
                        save_style("link-style", elements[node.image_container].parent);
                    }
                    const auto data=find(input,op.token,"data");if(data!=none)copy(data);copy(op.token);
                    // The WebView paints monochrome images with `currentColor`; native needs the
                    // image's inherited colour because it has no CSS cascade at draw time.
                    uint32_t current = dictionary_core::css_color(property(output.computed[node.style], "color"), none);
                    if (current == none && elements.size() > 1)
                        current = dictionary_core::css_color(property(output.computed[1], "color"), none);
                    if (current != none) {
                        const std::string name="dc-current-color", value=dictionary_core::css_color_text(current);
                        output.properties.push_back({output.save(name),checked_index(name.size()),output.save(value),checked_index(value.size())});
                    }
                    std::string filter_chain;
                    for (uint32_t cur = elem_id; cur != none && cur >= root_element; cur = elements[cur].parent) {
                        const auto& cprops = output.computed[elements[cur].style];
                        auto fv = property(cprops, "filter");
                        if (fv.empty()) fv = property(cprops, "-webkit-filter");
                        if (!fv.empty() && fv != "none") {
                            if (!filter_chain.empty()) filter_chain.push_back(' ');
                            filter_chain.append(fv);
                        }
                    }
                    if (!filter_chain.empty()) {
                        const std::string name="dc-css-filter";
                        output.properties.push_back({output.save(name),checked_index(name.size()),output.save(filter_chain),checked_index(filter_chain.size())});
                    }
                    output.images.push_back({checked_index(output.runs.size()-1),first_property,checked_index(output.properties.size())-first_property});
                }
                generated(node.before, elem_id);
            } else {
                generated(node.after);
                if (node.tag == "rt" && ruby != none) { output.rubies[ruby].reading_run_count = checked_index(output.runs.size()) - reading_start; reading_start = none; }
                if (node.tag == "ruby" && ruby != none &&
                    output.rubies[ruby].reading_run_count == 0 && output.rubies[ruby].base_run_count == 0) {
                    output.rubies[ruby].base_run_count = checked_index(output.runs.size()) - output.rubies[ruby].first_base_run;
                }
                if (node.tag == "td" || node.tag == "th") {
                    if (cell != none) output.cells[cell].paragraph_count = checked_index(output.paragraphs.size()) - output.cells[cell].first_paragraph;
                }
                if (block) flush();
                const bool structural = node.tag == "table" || node.tag == "tr" || node.tag == "td" || node.tag == "th" || node.tag == "tbody" || node.tag == "thead" || node.tag == "tfoot";
                if (block && !structural) output.flow.push_back({3,node.style,source,cell});
                const auto restore = owners.back(); owners.pop_back();
                if(node.tag=="table")output.flow.push_back({3,elements[node.parent].style,source,restore.cell});
                if(restore.inline_box) {
                    auto count=checked_index(output.runs.size())-restore.first_run;
                    if(!count && property(output.computed[node.style],"position")!="absolute" &&
                        output.has_box_extra(node.style,output.base_font_size_px)) {
                        // Preserve empty inline spacers (e.g. Daijirin4's <span style="margin-right:0.5em"></span>).
                        add_text("\xE2\x80\x8B",node.style,ruby!=none?1:0,true);
                        count=checked_index(output.runs.size())-restore.first_run;
                    }
                    if(count) {
                        output.inline_boxes.push_back({restore.first_run,count,node.style});
                        merge_barrier=true;
                    } else if(property(output.computed[node.style],"position")=="absolute") {
                        for(auto it=owners.rbegin();it!=owners.rend();++it) {
                            if(it->inline_box && checked_index(output.runs.size())>it->first_run) {
                                output.inline_boxes.push_back({it->first_run,0,node.style});
                                break;
                            }
                        }
                    }
                }
                if(restore.href_bytes) {
                    const auto count=checked_index(output.runs.size())-restore.first_run;
                    if(count)output.links.spans.push_back({restore.first_run,count,restore.href_offset,restore.href_bytes});
                    merge_barrier=true;
                }
                cell=restore.cell; row=restore.row; table=restore.table; ruby=restore.ruby;
                block_style=restore.block_style;
                marker_owner=restore.marker_owner;
                disclosure_owner=restore.disclosure;
                disclosure_open=restore.disclosure_open;
            }
        }
        flush();
        output.flow.push_back({3,wrap_definition_item ? elements[definition_item_id].style : elements[root_element].style,source,none});
        dc_profile::close(styled_flow);
        dc_profile::add("styled.flow", styled_flow.total);
    }
};
void failure(dc_error* error,const std::exception& e) {
    if(error) std::snprintf(error->message,sizeof(error->message),"%s",e.what());
}
}

int dc_stylesheets_create(const dc_css_source* sources,size_t count,dc_stylesheets** output,dc_error* error) {
    if(output) *output=nullptr;
    if(error) *error={};
    try {
        if(!output || (!sources && count)) throw std::invalid_argument("Invalid stylesheet arguments");
        auto result=std::make_unique<dc_stylesheets>();
        for(size_t i=0;i<count;++i) {
            const auto key=stylesheet_key(sources+i,1);
            ParsedSheet* parsed=nullptr;
            {
                std::lock_guard<std::mutex> lock(sheet_cache().mutex);
                auto& entries = sheet_cache().entries;
                for(size_t idx = 0; idx < entries.size(); ++idx) if(entries[idx].first==key) {
                    parsed=entries[idx].second;
                    ++parsed->refs;
                    if(idx + 1 < entries.size()) {
                        auto hit = entries[idx];
                        entries.erase(entries.begin() + static_cast<ptrdiff_t>(idx));
                        entries.push_back(hit);
                    }
                    break;
                }
            }
            if(!parsed) {
                auto* fresh=parse_sheet(sources[i]);
                std::lock_guard<std::mutex> lock(sheet_cache().mutex);
                auto& entries = sheet_cache().entries;
                for(auto& entry:entries)if(entry.first==key) {
                    parsed=entry.second;
                    ++parsed->refs;
                    break;
                }
                if(parsed) release_parsed(fresh);
                else {
                    parsed=fresh;
                    if(entries.size()>=512) {
                        release_parsed(entries.front().second);
                        entries.erase(entries.begin());
                    }
                    ++parsed->refs;
                    entries.emplace_back(key,parsed);
                }
            }
            result->sheets.push_back(parsed);
        }
        *output=result.release();
        return 0;
    } catch(const std::exception& e) { failure(error,e);return 1; }
    catch(...) { if(error) std::snprintf(error->message,sizeof(error->message),"Unknown native CSS failure"); return 1; }
}
void dc_stylesheets_destroy(dc_stylesheets* sheets) { release_sheets(sheets); }
void dc_stylesheets_verify_candidates(dc_stylesheets* sheets,int enabled) { if(sheets)sheets->verify_candidates=enabled!=0; }
int dc_compile_styled(const dc_document* input,dc_stylesheets* sheets,const uint32_t* indices,size_t count,dc_prepared_document** output,dc_error* error) {
    const dc_compile_options options{16.f,0,0,8.f};
    return dc_compile_styled_configured(input,sheets,indices,count,&options,output,error);
}
int dc_compile_styled_configured(const dc_document* input,dc_stylesheets* sheets,const uint32_t* indices,size_t count,const dc_compile_options* options,dc_prepared_document** output,dc_error* error) {
    return dc_compile_styled_for_widths(input, sheets, indices, count, options, nullptr, output, error);
}
int dc_compile_styled_for_widths(const dc_document* input, dc_stylesheets* sheets, const uint32_t* indices, size_t count,
                                 const dc_compile_options* options, const float* widths,
                                 dc_prepared_document** output, dc_error* error) {
    if(output) *output=nullptr;
    if(error) *error={};
    try {
        DC_PROFILE("compile.total");
        if(!input || !sheets || !output || (!indices && count) || count != input->storage.sources.size()) throw std::invalid_argument("Invalid styled batch arguments");
        if(!options || !std::isfinite(options->font_size_px) || options->font_size_px<=0) throw std::invalid_argument("Invalid font size");
        if(!std::isfinite(options->minimum_font_size_px) || options->minimum_font_size_px<0)throw std::invalid_argument("Invalid minimum font size");
        auto result=std::make_unique<dc_prepared_document>();
        result->source_count=count;
        TextTemplate previous;
        for(size_t i=0;i<count;++i) {
            if(error) error->source=static_cast<uint32_t>(i);
            if(indices[i]>=sheets->sheets.size()) throw std::out_of_range("Invalid stylesheet index");
            const auto* sheet=sheets->sheets[indices[i]];
            result->unsupported += sheet->unsupported;
            SourceCompiler compiler{input->storage,*result,static_cast<uint32_t>(i),*options,widths ? widths[i] : 0};
            compiler.compile(input->storage.sources[i], sheet, previous, sheets->verify_candidates);
        }
        result->resolved=std::make_unique<dictionary_core::ResolvedStyles>(dc_prepared_document_view(result.get()));
        *output=result.release();return 0;
    } catch(const std::exception& e) { failure(error,e);return 1; }
    catch(...) { if(error) std::snprintf(error->message,sizeof(error->message),"Unknown native lowering failure"); return 1; }
}
dc_prepared_view dc_prepared_document_view(const dc_prepared_document* d) {
    if(!d) return {};
    return {d->text.data(),d->text.size(),d->runs.data(),d->runs.size(),d->paragraphs.data(),d->paragraphs.size(),
        d->rubies.data(),d->rubies.size(),d->tables.data(),d->tables.size(),d->rows.data(),d->rows.size(),d->cells.data(),d->cells.size(),
        d->styles.data(),d->styles.size(),d->properties.data(),d->properties.size(),d->flow.data(),d->flow.size(),d->images.data(),d->images.size(),d->source_count,d->elements,d->unresolved,d->unsupported,d->base_font_size_px,d->inline_boxes.data(),d->inline_boxes.size()};
}
uint64_t dc_prepared_document_digest(const dc_prepared_document* d) {
    if(!d) return 0;
    uint64_t hash=14695981039346656037ull;
    auto add=[&](const void* value,size_t bytes) { auto* p=static_cast<const uint8_t*>(value);for(size_t i=0;i<bytes;++i){hash^=p[i];hash*=1099511628211ull;} };
    add(d->text.data(),d->text.size());
    add(d->runs.data(),d->runs.size()*sizeof(dc_text_run));
    add(d->paragraphs.data(),d->paragraphs.size()*sizeof(dc_paragraph_input));
    add(d->rubies.data(),d->rubies.size()*sizeof(dc_ruby_input));
    add(d->tables.data(),d->tables.size()*sizeof(dc_table_input));
    add(d->rows.data(),d->rows.size()*sizeof(dc_row_input));
    add(d->cells.data(),d->cells.size()*sizeof(dc_cell_input));
    add(d->styles.data(),d->styles.size()*sizeof(dc_style_input));
    add(d->properties.data(),d->properties.size()*sizeof(dc_style_property));
    add(d->flow.data(),d->flow.size()*sizeof(dc_flow_input));
    add(d->images.data(),d->images.size()*sizeof(dc_image_input));
    add(d->inline_boxes.data(),d->inline_boxes.size()*sizeof(dc_inline_box));
    return hash;
}
void dc_prepared_document_destroy(dc_prepared_document* document) { delete document; }
const dictionary_core::ResolvedStyles &dictionary_core::resolved_styles(const dc_prepared_document *document) {
    return *document->resolved;
}
const dictionary_core::PreparedLinks &dictionary_core::prepared_links(const dc_prepared_document *document) {
    return document->links;
}

int dc_resolve_chrome_styles(dc_stylesheets* sheets, const dc_compile_options* options,
                             uint32_t default_fg, uint32_t default_bg, uint32_t default_border,
                             uint32_t default_accent, uint32_t default_on_accent,
                             dc_chrome_style* output, dc_error* error) {
    if (error) *error = {};
    if (!output) return 1;
    *output = {};
    output->bg_color = default_bg;
    output->text_color = default_fg;
    output->popup_radius = -1.f;
    output->entries_pad_top = -1.f; output->entries_pad_right = -1.f;
    output->entries_pad_bottom = -1.f; output->entries_pad_left = -1.f;
    output->entry_pad_top = -1.f; output->entry_pad_bottom = -1.f;
    output->entry_sep_width = -1.f; output->entry_sep_margin_top = -1.f; output->entry_sep_pad_top = -1.f;
    output->entry_sep_color = default_border;
    output->icon_group_gap = -1.f;
    output->action_btn_color = 0;
    output->action_btn_bg = 0;
    output->action_btn_size = -1.f;
    output->action_btn_radius = -1.f;
    output->action_icon_size = -1.f;
    output->tabs_bg = 0;
    output->tabs_border_color = 0;
    output->tabs_gap = -1.f; output->tabs_pad_v = -1.f; output->tabs_pad_h = -1.f;
    output->tab_bg = 0; output->tab_border_color = 0; output->tab_color = 0;
    output->tab_radius = -1.f; output->tab_pad_v = -1.f; output->tab_pad_h = -1.f;
    output->tab_active_bg = default_accent;
    output->tab_active_border_color = default_accent;
    output->tab_active_color = default_on_accent;
    output->pitch_graph_color = default_fg;
    output->def_list_pad_left = -1.f;
    try {
        if (!sheets || sheets->sheets.empty() || !options) return 0;
        const auto* sheet = sheets->sheets[0];
        Dom doc;
        auto* html = lxb_dom_document_element(lxb_dom_interface_document(doc.value));
        auto* body = lxb_dom_interface_element(lxb_html_document_body_element(doc.value));
        if (options->dark_mode) attribute(html, "data-theme", "dark");
        else attribute(html, "data-theme", "light");
        if (options->e_ink_mode) attribute(html, "data-chima-eink-mode", "true");
        attribute(html, "data-compact-glossary", options->compact_glossary ? "true" : "false");
        attribute(html, "style", "--font-size-no-units:" + std::to_string(options->font_size_px));
        attribute(body, "style", "font-size:" + std::to_string(options->font_size_px) + "px");
        std::vector<Element> elems;
        auto add_el = [&](uint32_t parent, std::string_view tag, std::string_view cls = {}, std::string_view id = {}) -> uint32_t {
            auto* dom = element(doc, tag);
            if (!cls.empty()) attribute(dom, "class", cls);
            if (!id.empty()) attribute(dom, "id", id);
            append(lxb_dom_interface_node(elems[parent].dom), lxb_dom_interface_node(dom));
            const auto idx = checked_index(elems.size());
            elems.push_back({dom, parent, none, 0, std::string(tag)});
            return idx;
        };
        elems.push_back({html, none, none, 0, "html"});
        elems.push_back({body, 0, none, 0, "body"});
        const uint32_t popup = add_el(1, "div", "yomitan-popup popup-container popup", "yomitan-popup");
        const uint32_t tabs = add_el(popup, "div", "lookup-tabs");
        const uint32_t tab = add_el(tabs, "button", "lookup-tab");
        const uint32_t tab_active = add_el(tabs, "button", "lookup-tab active");
        const uint32_t entries = add_el(popup, "main", "entries", "entries");
        const uint32_t entry1 = add_el(entries, "article", "entry");
        const uint32_t entry2 = add_el(entries, "article", "entry");
        const uint32_t entry_body = add_el(entry2, "div", "entry-body");
        const uint32_t head_row = add_el(entry_body, "div", "entry-body-section entry-headword-row");
        const uint32_t icon_group = add_el(head_row, "div", "entry-icon-group");
        const uint32_t audio_btn = add_el(icon_group, "button", "word-audio-btn action-btn");
        const uint32_t audio_svg = add_el(audio_btn, "svg");
        const uint32_t anki_add = add_el(icon_group, "button", "anki-add-btn action-btn");
        const uint32_t anki_open = add_el(icon_group, "button", "anki-open-btn action-btn");
        const uint32_t pitches = add_el(entry_body, "div", "entry-body-section pitches-section");
        const uint32_t pitch_line = add_el(pitches, "span", "pronunciation-graph-line");
        const uint32_t dict_group = add_el(entry_body, "div", "dictionary-group");
        const uint32_t def_list = add_el(dict_group, "ol", "definition-list");

        auto* css_doc = lxb_dom_interface_document(doc.value);
        require_status(lxb_dom_document_css_init(css_doc, false), "Chrome CSS init failed");
        std::unordered_map<lxb_dom_element_t*, uint32_t> idx_map;
        for (uint32_t i = 0; i < elems.size(); ++i) idx_map.emplace(elems[i].dom, i);
        struct ProbeFlat { uint32_t el; const lxb_css_rule_declaration_t* val; lxb_css_selector_specificity_t sp; };
        std::vector<ProbeFlat> flats;
        struct ProbeCtx { std::vector<ProbeFlat>* flats; lxb_dom_document_t* doc; const lxb_css_rule_style_t* rule; const std::unordered_map<lxb_dom_element_t*, uint32_t>* map; };
        auto cb = [](lxb_dom_node_t* n, lxb_css_selector_specificity_t sp, void* raw) -> lxb_status_t {
            auto& ctx = *static_cast<ProbeCtx*>(raw);
            if (!ctx.rule->declarations) return LXB_STATUS_OK;
            auto it = ctx.map->find(lxb_dom_interface_element(n));
            if (it == ctx.map->end()) return LXB_STATUS_OK;
            for (auto* item = ctx.rule->declarations->first; item; item = item->next) {
                if (item->type != LXB_CSS_RULE_DECLARATION) continue;
                auto* val = lxb_css_rule_declaration(item);
                auto score = sp;
                lxb_css_selector_sp_set_i(score, val->important);
                ctx.flats->push_back({it->second, val, score});
            }
            return LXB_STATUS_OK;
        };
        for (const auto& candidate : sheet->candidates) {
            if (!candidate.width.matches(0)) continue;
            ProbeCtx ctx{&flats, css_doc, candidate.rule, &idx_map};
            require_status(lxb_selectors_find(css_doc->css->selectors, lxb_dom_interface_node(doc.value),
                candidate.rule->selector, cb, &ctx), "Chrome CSS match failed");
        }
        std::sort(flats.begin(), flats.end(), [](const ProbeFlat& a, const ProbeFlat& b) { return a.el < b.el; });
        std::vector<Properties> computed(elems.size());
        std::vector<float> sizes(elems.size(), options->font_size_px);
        DeclarationTexts inline_cache;
        uint64_t unresolved = 0;
        size_t flat_at = 0;
        for (uint32_t i = 0; i < elems.size(); ++i) {
            DeclarationCollector collector{{}, inline_cache, &sheet->sheet_decls, &sheet->decl_ptr_index};
            if (elems[i].dom->style)
                require_status(lxb_dom_element_style_walk(elems[i].dom, declaration, &collector, false), "Chrome style walk failed");
            while (flat_at < flats.size() && flats[flat_at].el == i) {
                require_status(declaration(elems[i].dom, flats[flat_at].val, &collector, flats[flat_at].sp, false), "Chrome decl failed");
                ++flat_at;
            }
            std::sort(collector.declarations.begin(), collector.declarations.end(),
                [](const auto& a, const auto& b) {
                    if (a.first != b.first) return a.first < b.first;
                    return std::pair{a.second.specificity, a.second.offset} < std::pair{b.second.specificity, b.second.offset};
                });
            size_t kept = 0;
            for (size_t k = 0; k < collector.declarations.size(); ++k) {
                if (k + 1 < collector.declarations.size() && collector.declarations[k + 1].first == collector.declarations[k].first) continue;
                collector.declarations[kept++] = collector.declarations[k];
            }
            collector.declarations.resize(kept);
            float parent_size = options->font_size_px;
            if (elems[i].parent != none) {
                parent_size = sizes[elems[i].parent];
                for (const auto& [name, val] : computed[elems[i].parent]) if (inherited(name)) computed[i][name] = val;
            }
            for (const auto& [name, decl] : collector.declarations) {
                if (decl.value == "inherit") {
                    if (elems[i].parent != none) {
                        if (auto f = computed[elems[i].parent].find(name); f != computed[elems[i].parent].end()) computed[i][std::string(name)] = f->second;
                    }
                    continue;
                }
                if (decl.value == "initial" || decl.value == "unset") { if (auto f = computed[i].find(name); f != computed[i].end()) computed[i].erase(f); continue; }
                computed[i][std::string(name)] = decl.value;
            }
            for (auto& [name, val] : computed[i]) if (!name.starts_with("--") && val.find("var(") != val.npos)
                val = resolve_vars(val, computed[i], 0, unresolved);
            expand_spacing(computed[i], collector);
            expand_borders(computed[i], collector);
            float sz = parent_size;
            if (collector.contains("font-size")) sz = font_size(property(computed[i], "font-size"), parent_size, options->font_size_px, unresolved);
            sizes[i] = sz;
        }
        auto num = [&](uint32_t el, std::string_view name, float fallback = -1.f) -> float {
            const auto v = property(computed[el], name);
            if (v.empty() || v == "auto" || v == "none") return fallback;
            const auto words = css_words(v);
            if (words.empty()) return fallback;
            return CssNumeric(words[0], sizes[el], options->font_size_px, 0).evaluate(false).value_or(fallback);
        };
        auto col = [&](uint32_t el, std::string_view name, uint32_t fallback) -> uint32_t {
            return dictionary_core::css_color(property(computed[el], name), fallback);
        };
        auto bg = [&](uint32_t el, uint32_t fallback) -> uint32_t {
            const auto bc = property(computed[el], "background-color");
            if (!bc.empty()) return dictionary_core::css_color(bc, fallback);
            const auto b = property(computed[el], "background");
            if (!b.empty()) {
                for (const auto& tok : css_words(b)) {
                    const auto c = dictionary_core::css_color(tok, 0x01000001u);
                    if (c != 0x01000001u) return c;
                }
            }
            return fallback;
        };
        auto is_hidden = [&](uint32_t el) -> bool {
            for (uint32_t cur = el; cur != none; cur = elems[cur].parent)
                if (property(computed[cur], "display") == "none") return true;
            return false;
        };
        output->bg_color = bg(1, bg(0, default_bg));
        output->text_color = col(1, "color", col(0, "color", default_fg));
        output->popup_radius = num(popup, "border-radius", -1.f);
        output->entries_pad_top = num(entries, "padding-top", -1.f);
        output->entries_pad_right = num(entries, "padding-right", -1.f);
        output->entries_pad_bottom = num(entries, "padding-bottom", -1.f);
        output->entries_pad_left = num(entries, "padding-left", -1.f);
        output->entry_pad_top = num(entry1, "padding-top", -1.f);
        output->entry_pad_bottom = num(entry1, "padding-bottom", -1.f);
        output->entry_sep_width = num(entry2, "border-top-width", -1.f);
        output->entry_sep_margin_top = num(entry2, "margin-top", -1.f);
        output->entry_sep_pad_top = num(entry2, "padding-top", -1.f);
        output->entry_sep_color = col(entry2, "border-top-color", default_border);
        output->icon_group_hidden = is_hidden(icon_group) ? 1 : 0;
        output->icon_group_gap = num(icon_group, "gap", -1.f);
        output->audio_btn_hidden = is_hidden(audio_btn) ? 1 : 0;
        output->anki_add_hidden = is_hidden(anki_add) ? 1 : 0;
        output->anki_open_hidden = is_hidden(anki_open) ? 1 : 0;
        output->action_btn_color = col(audio_btn, "color", 0);
        output->action_btn_bg = bg(audio_btn, 0);
        output->action_btn_size = num(audio_btn, "width", num(audio_btn, "height", -1.f));
        output->action_btn_radius = num(audio_btn, "border-radius", -1.f);
        output->action_icon_size = num(audio_svg, "width", num(audio_svg, "height", -1.f));
        output->tabs_bg = bg(tabs, output->bg_color);
        output->tabs_border_color = col(tabs, "border-bottom-color", default_border);
        output->tabs_gap = num(tabs, "gap", -1.f);
        output->tabs_pad_v = num(tabs, "padding-top", -1.f);
        output->tabs_pad_h = num(tabs, "padding-left", -1.f);
        output->tab_bg = bg(tab, 0);
        output->tab_border_color = col(tab, "border-top-color", default_border);
        output->tab_color = col(tab, "color", output->text_color);
        output->tab_radius = num(tab, "border-radius", -1.f);
        output->tab_pad_v = num(tab, "padding-top", -1.f);
        output->tab_pad_h = num(tab, "padding-left", -1.f);
        const auto tw = property(computed[tab], "font-weight");
        output->tab_bold = (tw == "bold" || tw == "bolder" || std::strtof(std::string(tw).c_str(), nullptr) >= 600.f) ? 1 : 0;
        output->tab_active_bg = bg(tab_active, default_accent);
        output->tab_active_border_color = col(tab_active, "border-top-color", output->tab_active_bg);
        output->tab_active_color = col(tab_active, "color", default_on_accent);
        output->pitch_graph_color = col(pitch_line, "stroke", col(pitch_line, "color", col(pitches, "color", output->text_color)));
        output->def_list_pad_left = num(def_list, "padding-left", -1.f);
        return 0;
    } catch (const std::exception& e) { failure(error, e); return 1; }
    catch (...) { if (error) std::snprintf(error->message, sizeof(error->message), "Chrome style resolution failed"); return 1; }
}
