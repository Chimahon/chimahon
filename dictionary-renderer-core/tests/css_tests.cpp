#include "styled_document.h"
#include "drawing_plan.h"
#include <algorithm>
#include <cmath>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace {
using namespace std::string_view_literals;

void expect(std::string_view actual, std::string_view wanted, std::string_view context) {
    if (actual != wanted)
        throw std::runtime_error(std::string(context) + " expected '" + std::string(wanted) +
                                 "', got '" + std::string(actual) + "'");
}

struct Document {
    std::unique_ptr<dc_prepared_document, decltype(&dc_prepared_document_destroy)> doc{nullptr, dc_prepared_document_destroy};
    dc_prepared_view view{};

    Document(std::string_view css, std::vector<std::string_view> texts, std::vector<float> widths = {},
             std::vector<const char*> names = {}, bool dark = false, bool e_ink = false) {
        dc_error error{};
        auto check = [&](int status) { if (status) throw std::runtime_error(error.message); };
        const dc_css_source source{css.data(), css.size()};
        dc_stylesheets* sheets;
        check(dc_stylesheets_create(&source, 1, &sheets, &error));
        std::unique_ptr<dc_stylesheets, decltype(&dc_stylesheets_destroy)> styles(sheets, dc_stylesheets_destroy);
        std::vector<dc_source> sources;
        for (auto text : texts) sources.push_back({text.data(), text.size()});
        dc_document* raw;
        check(dc_prepare_utf8(sources.data(), sources.size(), &raw, &error));
        std::unique_ptr<dc_document, decltype(&dc_document_destroy)> input(raw, dc_document_destroy);
        dc_compile_options options{};
        options.font_size_px = 16;
        options.dark_mode = dark;
        options.e_ink_mode = e_ink;
        options.dictionary_names = names.data();
        options.dictionary_names_count = names.size();
        dc_prepared_document* result;
        std::vector<uint32_t> indices(texts.size());
        if (widths.empty()) {
            check(dc_compile_styled_configured(raw, sheets, indices.data(), indices.size(), &options, &result, &error));
        } else {
            if (widths.size() != texts.size()) throw std::logic_error("Width count mismatch");
            check(dc_compile_styled_for_widths(raw, sheets, indices.data(), indices.size(), &options,
                                               widths.data(), &result, &error));
        }
        doc.reset(result);
        view = dc_prepared_document_view(result);
    }

    std::string_view text(const dc_text_run& run) const {
        return {view.text + run.text_offset, run.text_bytes};
    }
    uint32_t style(std::string_view content) const {
        for (size_t i = 0; i < view.run_count; ++i)
            if (text(view.runs[i]) == content) return view.runs[i].style;
        throw std::runtime_error("Missing text run " + std::string(content));
    }
    template<class Range>
    std::string_view property(const Range& range, std::string_view name) const {
        for (size_t i = 0; i < range.property_count; ++i) {
            const auto& p = view.properties[range.first_property + i];
            if (std::string_view(view.text + p.name_offset, p.name_bytes) == name)
                return {view.text + p.value_offset, p.value_bytes};
        }
        return {};
    }
    void check(std::string_view content, std::string_view name, std::string_view value) const {
        expect(property(view.styles[style(content)], name), value, std::string(content) + " " + std::string(name));
    }
    void size(std::string_view content, float expected) const {
        const float actual = view.styles[style(content)].font_size_px;
        if (std::abs(actual - expected) > .001f)
            throw std::runtime_error(std::string(content) + " unexpected font size " + std::to_string(actual));
    }
};

void body_characters() {
    float *characters = nullptr;
    size_t count = 1;
    if (dc_body_characters(nullptr, 0, &characters, &count) != DC_BODY_ERROR || characters || count)
        throw std::runtime_error("Invalid plan must report an error and clear the output");

    Document d("", {"ab"});
    constexpr float width = 100;
    dc_drawing_plan *raw = nullptr;
    dc_error error{};
    if (dc_drawing_begin(d.doc.get(), &width, 1, 0, 0, &raw, &error))
        throw std::runtime_error(error.message);
    std::unique_ptr<dc_drawing_plan, decltype(&dc_drawing_plan_destroy)> plan(raw, dc_drawing_plan_destroy);
    const auto view = dc_drawing_plan_view(raw);
    std::fill_n(view.metrics, view.request_count, dc_run_metrics{-12, 4, 12, 4});
    std::fill_n(view.advances, view.text_count, 8.f);
    if (dc_drawing_finish(raw, &error))
        throw std::runtime_error(error.message);

    if (dc_body_characters(raw, 1, &characters, &count) != DC_BODY_EMPTY || characters || count)
        throw std::runtime_error("Absent source must yield an empty result");
    const int status = dc_body_characters(raw, 0, &characters, &count);
    std::unique_ptr<float, decltype(&dc_selection_rects_destroy)> buffer(characters, dc_selection_rects_destroy);
    constexpr size_t stride = 7;
    if (status != DC_BODY_OK || !characters || count != 2 * stride ||
        characters[1] != 'a' || characters[stride + 1] != 'b')
        throw std::runtime_error("Expected one record per character in reading order");
}

void media_and_reuse() {
    constexpr auto css = R"CSS(
        .entry:nth-of-type(1) .gloss-plain-text { font-weight: bold }
        .definition-item[data-dictionary="A"] { --size: 12px }
        [data-theme="dark"] .gloss-plain-text { font-size: var(--size, 18px) }
        @media (max-width: 500px) {
            .definition-item { & .gloss-plain-text { font-size: 10px } }
        }
        @media (min-width: 501px) { .gloss-plain-text { font-style: italic } }
        .gloss-plain-text { text-align: right }
    )CSS"sv;
    Document d(css, {"one", "two", "three", "four", "five"}, {500, 500, 501, 501, 0},
               {"A", "A", "A", "B", "A"}, true);
    d.size("one", 10);
    d.size("two", 10);
    d.size("three", 12);
    d.size("four", 18);
    d.size("five", 12);
    d.check("two", "font-weight", "bold");
    d.check("three", "font-style", "italic");
    d.check("one", "text-align", "right");
    Document legacy(css, {"old"}, {}, {"A"}, true);
    legacy.size("old", 12);
}

void spacing_and_borders() {
    Document d(R"CSS(
        .gloss-sc-span { direction: rtl; margin-inline: 3px 7px; padding-block: 1px 2px;
            border: 1px solid red; border-inline-start-width: 4px; border-block-end: none;
            border-radius: 1px; border-top-right-radius: 3px }
        [data-sc-mode="vertical"] { writing-mode: vertical-rl }
    )CSS", {R"([{"tag":"span","content":"rtl"},{"tag":"span","content":"vertical","data":{"mode":"vertical"}}])"});
    d.check("rtl", "margin-right", "3px");
    d.check("rtl", "padding-bottom", "2px");
    d.check("rtl", "border-right-width", "4px");
    d.check("rtl", "border-bottom-width", "0px");
    d.check("rtl", "border-radius", "1px 3px 1px 1px");
    d.check("vertical", "display", "inline-block");
    d.check("vertical", "margin-bottom", "3px");
    d.check("vertical", "padding-right", "1px");
    d.check("vertical", "border-bottom-width", "4px");
    d.check("vertical", "border-left-width", "0px");
}

void inheritance() {
    Document d(R"CSS(
        .gloss-sc-div { color: red; line-height: 150%; text-indent: .5em }
        .gloss-sc-span { font-size: 50%; color: var(--missing); border: 1px solid var(--missing) }
        [data-sc-unit] { line-height: 1.5 }
    )CSS", {R"([{"tag":"div","style":{"fontSize":"20px"},"content":{"tag":"span","content":"child"}},
                  {"tag":"div","data":{"unit":"yes"},"content":{"tag":"span","content":"unit"}}])"});
    d.size("child", 10);
    d.check("child", "color", "red");
    d.check("child", "border", "");
    d.check("child", "line-height", "30.000000px");
    d.check("child", "text-indent", "10.000000px");
    d.check("unit", "line-height", "1.5");
}

void structure() {
    Document d(".gloss-sc-span::before {content:'pre'} .gloss-sc-span::after {content:'post'}", {
        R"({"tag":"details","content":[{"tag":"summary","content":"first"},{"tag":"summary","content":"hidden"}]})",
        R"({"tag":"details","open":true,"content":[{"tag":"summary","content":"second"},{"tag":"summary","content":"body"}]})",
        R"({"tag":"ruby","content":["base",{"tag":"rt","content":"reading"}]})",
        R"({"tag":"table","content":{"tag":"tr","content":{"tag":"th","content":"header"}}})",
        R"({"tag":"ul","content":{"tag":"li","content":{"tag":"ul","content":{"tag":"li","content":"nested"}}}})",
        R"({"tag":"span","content":"inside"})"
    });
    for (size_t i = 0; i < d.view.run_count; ++i)
        if (d.text(d.view.runs[i]) == "hidden") throw std::runtime_error("Second summary escaped closed details");
    d.check("first", "display", "list-item");
    d.check("body", "display", "block");
    d.check("base", "display", "ruby");
    d.check("reading", "display", "ruby-text");
    d.size("reading", 8);
    d.check("header", "text-align", "center");
    // The glossary is already inside ol.definition-list.
    d.check("nested", "list-style-type", "square");
    d.style("pre");
    d.style("post");

    // Structured-content <a> links must match `a` selectors (e.g. Daijirin4 idiom separators).
    Document links("a { color: #426cf5; text-decoration: underline; } a:not(:last-child)::after { content: ' | '; }", {
        R"({"tag":"span","content":[{"tag":"a","href":"?query=one","content":"one"},{"tag":"a","href":"?query=two","content":"two"}]})"
    });
    links.check("one", "text-decoration", "underline");
    links.style(" | ");

    // Top-level array of structured-content wrappers (Daijirin4 句 idioms) lowers to ul.glossary-list > li.
    Document idiom_list(".glossary-list > li { display: inline; } .glossary-list > li:not(:first-child)::before { content: ' | '; }", {
        R"([{"type":"structured-content","content":{"tag":"a","href":"?query=a","content":"first_idiom"}},{"type":"structured-content","content":{"tag":"a","href":"?query=b","content":"second_idiom"}}])"
    });
    idiom_list.check("first_idiom", "display", "inline");
    idiom_list.style(" | ");

    // Empty inline spacer spans (Daijirin4 語構成 marginRight: 0.5) must emit an inline box.
    Document spacer("", {
        R"({"tag":"span","content":["left",{"tag":"span","style":{"marginRight":0.5}},"right"]})"
    });
    if (spacer.view.inline_box_count == 0) throw std::runtime_error("Empty inline spacer dropped");
}

void images() {
    Document d(R"CSS(.gloss-image-link[data-path="pic.png"][data-background="false"] .gloss-image {
        filter: invert(1) })CSS", {R"({"tag":"img","path":"pic.png","background":false,
            "verticalAlign":"middle","border":"2px solid black","width":3,"height":2})"});
    if (d.view.image_count != 1) throw std::runtime_error("Image count");
    const auto& image = d.view.images[0];
    expect(d.property(image, "dc-css-filter"), "invert(1)", "image filter");
    auto style = [&](std::string_view key) {
        const auto index = std::stoul(std::string(d.property(image, key)));
        if (index >= d.view.style_count) throw std::runtime_error("Invalid image style");
        return d.view.styles[index];
    };
    expect(d.property(style("container-style"), "border-top-width"), "2px", "image border");
    expect(d.property(style("link-style"), "vertical-align"), "middle", "image alignment");
}

void background_shorthand_cascade() {
    constexpr auto scoped_css = R"CSS(
        .gloss-sc-span[data-sc-kind="tag"] { background-color: #8a8a91; color: #fff; }
        .gloss-sc-span[data-sc-kind="freq"] { background-color: color-mix(in srgb, #000 10%, #fff); color: #000; }
        .gloss-sc-span[data-sc-kind="hover"] { background-color: rgba(0, 0, 0, 0.04); }
        .gloss-sc-span[data-sc-kind="grad"] { background: radial-gradient(circle, red, blue); background-color: white; }
        .gloss-sc-span[data-sc-kind="init"] { background-color: #8a8a91; background: initial !important; }
        html[data-chima-eink-mode="true"] .gloss-sc-span[data-sc-kind="tag"] { background: #fff !important; color: #000 !important; }
        html[data-chima-eink-mode="true"] .gloss-sc-span[data-sc-kind="freq"] { background: #fff !important; color: #000 !important; }
        html[data-chima-eink-mode="true"] .gloss-sc-span[data-sc-kind="hover"] { background: transparent !important; }
        html[data-theme="dark"][data-chima-eink-mode="true"] .gloss-sc-span[data-sc-kind="freq"] { background: #000 !important; color: #fff !important; }
    )CSS"sv;
    const std::vector<std::string_view> nodes = {
        R"({"tag":"span","data":{"kind":"tag"},"content":"tag"})",
        R"({"tag":"span","data":{"kind":"freq"},"content":"freq"})",
        R"({"tag":"span","data":{"kind":"hover"},"content":"hover"})",
        R"({"tag":"span","data":{"kind":"grad"},"content":"grad"})",
        R"({"tag":"span","data":{"kind":"init"},"content":"init"})",
    };
    Document normal(scoped_css, nodes, {}, {}, false, false);
    normal.check("tag", "background-color", "#8a8a91");
    normal.check("freq", "background-color", "color-mix(in srgb, #000 10%, #fff)");
    normal.check("grad", "background-color", "white");
    normal.check("grad", "background-image", "radial-gradient(circle, red, blue)");
    normal.check("init", "background-color", "transparent");

    Document eink_light(scoped_css, nodes, {}, {}, false, true);
    eink_light.check("tag", "background-color", "#fff");
    eink_light.check("tag", "background-image", "none");
    eink_light.check("freq", "background-color", "#fff");
    eink_light.check("freq", "color", "#000");
    eink_light.check("hover", "background-color", "transparent");

    Document eink_dark(scoped_css, nodes, {}, {}, true, true);
    eink_dark.check("freq", "background-color", "#000");
    eink_dark.check("freq", "color", "#fff");
}

void inline_box_whitespace() {
    const auto css = R"CSS(
        span[data-sc-class="badge"] { border: 1px solid red; padding: 0 2px; }
    )CSS"sv;
    const std::vector<std::string_view> nodes = {
        R"(["label ",{"tag":"span","data":{"class":"badge"},"content":"TAG"}])",
    };
    Document doc(css, nodes);
    const auto& v = doc.view;
    if (v.inline_box_count != 1)
        throw std::runtime_error("expected 1 inline box, got " + std::to_string(v.inline_box_count));
    const auto& box = v.inline_boxes[0];
    std::string inside;
    for (uint32_t i = 0; i < box.run_count; ++i) {
        inside.append(doc.text(v.runs[box.first_run + i]));
    }
    expect(inside, "TAG", "badge inline box");
    std::string full;
    for (size_t i = 0; i < v.run_count; ++i) full.append(doc.text(v.runs[i]));
    expect(full, "label TAG", "full paragraph text");
}
}

int main() try {
    body_characters();
    media_and_reuse();
    spacing_and_borders();
    inheritance();
    structure();
    images();
    background_shorthand_cascade();
    inline_box_whitespace();
} catch (const std::exception& e) {
    std::cerr << e.what() << '\n';
    return 1;
}
