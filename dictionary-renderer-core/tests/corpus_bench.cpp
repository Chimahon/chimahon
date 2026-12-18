// Replay corpus.py output through the public portable renderer API.
// Keep I/O, stylesheet creation, profiling and checksums outside phase timings.
#include "portable_renderer.h"
#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <memory>
#include <stdexcept>
#include <vector>

namespace fs = std::filesystem;
// Use thread CPU time where available to exclude scheduler preemption.
#if defined(CLOCK_THREAD_CPUTIME_ID)
struct Clock {
    static auto now() {
        timespec t{};
        if (clock_gettime(CLOCK_THREAD_CPUTIME_ID, &t)) throw std::runtime_error("Cannot read thread clock");
        return std::chrono::seconds(t.tv_sec) + std::chrono::nanoseconds(t.tv_nsec);
    }
};
#else
using Clock = std::chrono::steady_clock;
#endif

static std::string read(const fs::path& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) throw std::runtime_error("Cannot open " + path.string());
    return {std::istreambuf_iterator<char>(in), {}};
}

static uint64_t hash_bytes(const void* data, size_t count) {
    auto p = static_cast<const uint8_t*>(data);
    uint64_t hash = 14695981039346656037ull;
    while (count--) hash = (hash ^ *p++) * 1099511628211ull;
    return hash;
}

int main(int argc, char** argv) try {
    if (argc < 4 || argc > 6 || (argc == 6 && std::string(argv[5]) != "dark")) {
        std::cerr << "Usage: corpus_bench BASE_CSS CORPUS FONT [batch_size] [dark]\n";
        return 2;
    }
    const auto base = read(argv[1]);
    const dc_font_file font{argv[3], 0};
    const size_t batch = argc > 4 ? std::stoul(argv[4]) : 8;
    const bool optional = argc > 5;
    if (!batch) throw std::invalid_argument("Zero batch size");
    const bool profile = std::getenv("DC_PROFILE_CORPUS");
    std::vector<fs::path> paths;
    for (const auto& file : fs::directory_iterator(argv[2]))
        if (file.path().extension() == ".jsonl") paths.push_back(file.path());
    std::sort(paths.begin(), paths.end());
    if (paths.empty()) throw std::runtime_error("No corpus files");
    constexpr int width = 360, height = 480;
    std::vector<uint8_t> pixels(width * height * 4);
    std::cout << "id,start,count,elements,runs,unresolved,unsupported,prep_us,style_us,plan_us,measure_us,"
                 "layout_us,raster_us,total_us,prepared,commands,pixels\n";
    for (auto path : paths) {
        std::ifstream file(path);
        if (!file) throw std::runtime_error("Cannot open " + path.string());
        const std::string id = path.stem().string();
        const auto title = read(path.replace_extension(".name"));
        auto css = base + "\n" + read(path.replace_extension(".css"));
        if (optional) {
            if (!fs::exists(path.replace_extension(".optional"))) continue;
            css += "\n" + read(path);
        }
        dc_error error{};
        size_t start = 0;
        auto check = [&](int status) {
            if (status) throw std::runtime_error(id + ":" + std::to_string(start + error.source) + " " + error.message);
        };
        dc_css_source sheet{css.data(), css.size()};
        dc_stylesheets* sheets;
        check(dc_stylesheets_create(&sheet, 1, &sheets, &error));
        std::unique_ptr<dc_stylesheets, decltype(&dc_stylesheets_destroy)> owner(sheets, dc_stylesheets_destroy);
        std::vector<std::string> lines(batch);
        std::vector<dc_source> sources(batch);
        std::vector<uint32_t> indices(batch);
        std::vector<float> widths(batch, width);
        std::vector<const char*> names(batch, title.c_str());
        dc_compile_options options{};
        options.font_size_px = 16;
        options.dark_mode = optional;
        options.dictionary_names = names.data();
        options.dictionary_names_count = batch;
        while (file) {
            size_t n = 0;
            while (n < batch && std::getline(file, lines[n])) {
                sources[n] = {lines[n].data(), lines[n].size()};
                ++n;
            }
            if (!n) break;
            if (profile) dc_profile_begin_deep(start);
            dc_document* input;
            dc_prepared_document* doc;
            dc_drawing_plan* plan;
            dc_portable_document* renderer;
            const auto a = Clock::now();
            check(dc_prepare_utf8(sources.data(), n, &input, &error));
            const auto b = Clock::now();
            check(dc_compile_styled_for_widths(input, sheets, indices.data(), n, &options, widths.data(), &doc, &error));
            const auto c = Clock::now();
            check(dc_drawing_begin(doc, widths.data(), n, 0xff1f1f1f, 0x14000000, &plan, &error));
            const auto d = Clock::now();
            check(dc_portable_create(plan, &font, 1, &renderer, &error));
            check(dc_portable_measure(renderer, 1, &error));
            const auto e = Clock::now();
            check(dc_drawing_finish(plan, &error));
            const auto f = Clock::now();
            uint64_t raster = 0;
            double raster_us = 0;
            auto us = [](auto elapsed) { return std::chrono::duration<double, std::micro>(elapsed).count(); };
            for (uint32_t i = 0; i < n; ++i) {
                const auto t = Clock::now();
                check(dc_portable_raster(renderer, i, 1, 0, 0, width, height, pixels.data(), width * 4, &error));
                raster_us += us(Clock::now() - t);
                raster = raster * 31 + hash_bytes(pixels.data(), pixels.size());
            }
            if (profile) dc_profile_end();
            auto v = dc_prepared_document_view(doc);
            auto view = dc_drawing_plan_view(plan);
            std::cout << id << ',' << start << ',' << n << ',' << v.styled_elements << ',' << v.run_count
                      << ',' << v.unresolved_values << ',' << v.unsupported_nodes << ',' << us(b-a)
                      << ',' << us(c-b) << ',' << us(d-c) << ',' << us(e-d) << ',' << us(f-e)
                      << ',' << raster_us << ',' << us(f-a)+raster_us << ',' << dc_prepared_document_digest(doc)
                      << ',' << hash_bytes(view.commands, view.command_count * sizeof(dc_draw_command))
                      << ',' << raster << '\n';
            dc_portable_destroy(renderer);
            dc_drawing_plan_destroy(plan);
            dc_prepared_document_destroy(doc);
            dc_document_destroy(input);
            start += n;
        }
    }
} catch (const std::exception& error) {
    std::cerr << error.what() << '\n';
    return 1;
}
