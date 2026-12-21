// Desktop replacement for android_dictionary_fonts.cpp: the upstream file
// enumerates Android system fonts via the NDK font matcher (dlopen of
// libandroid.so). On desktop the portable renderer only needs a process-wide
// catalog of font files to fall back to when the app-selected font lacks a
// glyph (measurePortable puts the app font first), so scan host font
// directories and return every .ttf/.otf/.ttc found, deterministically
// ordered. Override/extend with CHIMAHON_FONTS_DIR (path-separator list).
#include "android_dictionary_fonts.h"

#include <algorithm>
#include <cstdlib>
#include <filesystem>
#include <mutex>
#include <string>
#include <vector>

namespace {

bool supported_font(const std::filesystem::path &path) {
    std::string ext = path.extension().string();
    for (char &c : ext) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return ext == ".ttf" || ext == ".otf" || ext == ".ttc";
}

void scan_dir(const std::filesystem::path &dir, std::vector<std::filesystem::path> &out) {
    std::error_code ec;
    if (!std::filesystem::is_directory(dir, ec)) return;
    for (std::filesystem::recursive_directory_iterator it(dir, std::filesystem::directory_options::skip_permission_denied, ec), end;
         it != end; it.increment(ec)) {
        if (ec) break;
        if (it->is_regular_file(ec) && supported_font(it->path())) out.push_back(it->path());
    }
}

std::vector<std::filesystem::path> font_dirs() {
    std::vector<std::filesystem::path> dirs;
    if (const char *env = std::getenv("CHIMAHON_FONTS_DIR")) {
        std::string value(env);
        size_t start = 0;
        while (start <= value.size()) {
            const size_t sep = value.find_first_of(";:|", start);
            const std::string part = value.substr(start, sep == std::string::npos ? std::string::npos : sep - start);
            if (!part.empty()) dirs.emplace_back(part);
            if (sep == std::string::npos) break;
            start = sep + 1;
        }
    }
#ifdef _WIN32
    if (const char *windir = std::getenv("WINDIR")) dirs.emplace_back(std::string(windir) + "\\Fonts");
    dirs.emplace_back("C:\\Windows\\Fonts");
    if (const char *local = std::getenv("LOCALAPPDATA")) {
        dirs.emplace_back(std::string(local) + "\\Microsoft\\Windows\\Fonts");
    }
#elif defined(__APPLE__)
    dirs.emplace_back("/System/Library/Fonts");
    dirs.emplace_back("/Library/Fonts");
    if (const char *home = std::getenv("HOME")) dirs.emplace_back(std::string(home) + "/Library/Fonts");
#else
    dirs.emplace_back("/usr/share/fonts");
    dirs.emplace_back("/usr/local/share/fonts");
    if (const char *home = std::getenv("HOME")) {
        dirs.emplace_back(std::string(home) + "/.fonts");
        dirs.emplace_back(std::string(home) + "/.local/share/fonts");
    }
#endif
    return dirs;
}

int preferred_rank(const std::filesystem::path &path) {
    std::string name = path.filename().string();
    for (char &c : name) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    static const char *const kPreferred[] = {
        // Clean system UI sans-serif + CJK fonts first (avoid alphabetical A* display fonts).
        "segoeui.ttf",
        "segoeuib.ttf",
        "arial.ttf",
        "arialbd.ttf",
        "meiryo.ttc",
        "yugothr.ttc",
        "yugothm.ttc",
        "msgothic.ttc",
        "malgun.ttf",
        "msyh.ttc",
        "seguiemj.ttf",
        "seguisym.ttf",
        "notosans-regular.ttf",
        "dejavusans.ttf",
        "notosanscjk-regular.ttc",
        "notosansjp-regular.otf",
    };
    for (int i = 0; i < static_cast<int>(sizeof(kPreferred) / sizeof(kPreferred[0])); ++i) {
        if (name == kPreferred[i]) return i;
    }
    return 1000;
}

struct Catalog {
    std::vector<std::string> paths;
    std::vector<dc_font_file> view;

    Catalog() {
        std::vector<std::filesystem::path> found;
        for (const auto &dir : font_dirs()) scan_dir(dir, found);
        std::sort(found.begin(), found.end());
        found.erase(std::unique(found.begin(), found.end()), found.end());
        std::stable_sort(found.begin(), found.end(), [](const auto &a, const auto &b) {
            return preferred_rank(a) < preferred_rank(b);
        });
        paths.reserve(found.size());
        for (const auto &path : found) paths.push_back(path.string());
        view.reserve(paths.size());
        for (const auto &path : paths) view.push_back({path.c_str(), 0});
    }
};

const Catalog &catalog() {
    static const Catalog instance;
    return instance;
}

} // namespace

const std::vector<dc_font_file> &dictionary_system_fonts(const char * /*language*/, const char * /*generic_family*/) {
    return catalog().view;
}
