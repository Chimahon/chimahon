// Native cross-platform launcher for Chimahon Desktop:
// - Windows: GUI-subsystem Chimahon.exe (zero console window, embedded chimahon.ico)
// - Linux:   Native ELF executable `Chimahon` (replaces shell wrapper)
// Both implement the modular updates/pending.env -> updates/current.env bootstrapper.

#include <filesystem>
#include <fstream>
#include <string>
#include <vector>

namespace fs = std::filesystem;

struct LaunchPaths {
    fs::path app_dir;
    fs::path lib_dir;
    fs::path native_dir;
    fs::path res_dir;
};

static std::string trim_cr(std::string s) {
    while (!s.empty() && (s.back() == '\r' || s.back() == '\n' || s.back() == ' ' || s.back() == '\t')) {
        s.pop_back();
    }
    return s;
}

static LaunchPaths resolve_launch_paths(const fs::path& base_dir) {
    std::error_code ec;
    fs::path updates = base_dir / "updates";
    fs::path pending = updates / "pending.env";
    fs::path current = updates / "current.env";
    fs::path previous = updates / "previous.env";

    if (fs::is_regular_file(pending, ec)) {
        if (fs::is_regular_file(current, ec)) {
            fs::copy_file(current, previous, fs::copy_options::overwrite_existing, ec);
        }
        fs::rename(pending, current, ec);
        if (ec) {
            ec.clear();
            fs::copy_file(pending, current, fs::copy_options::overwrite_existing, ec);
            fs::remove(pending, ec);
        }
    }

    LaunchPaths lp{base_dir / "app", base_dir / "lib", base_dir / "native", base_dir / "res"};
    if (fs::is_regular_file(current, ec)) {
        std::ifstream f(current);
        std::string line;
        while (std::getline(f, line)) {
            line = trim_cr(line);
            auto eq = line.find('=');
            if (eq == std::string::npos) continue;
            std::string k = line.substr(0, eq);
            std::string v = line.substr(eq + 1);
            if (v.empty()) continue;
            if (k == "APP_DIR") lp.app_dir = base_dir / v;
            else if (k == "LIB_DIR") lp.lib_dir = base_dir / v;
            else if (k == "NATIVE_DIR") lp.native_dir = base_dir / v;
            else if (k == "RES_DIR") lp.res_dir = base_dir / v;
        }
    }
    return lp;
}

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <shellapi.h>

static std::wstring quote_arg(const std::wstring& a) {
    if (a.empty()) return L"\"\"";
    bool need = false;
    for (wchar_t c : a) {
        if (c == L' ' || c == L'\t' || c == L'"') { need = true; break; }
    }
    if (!need) return a;
    std::wstring out = L"\"";
    size_t bs = 0;
    for (wchar_t c : a) {
        if (c == L'\\') {
            bs++;
        } else if (c == L'"') {
            out.append(bs * 2 + 1, L'\\');
            out.push_back(L'"');
            bs = 0;
        } else {
            if (bs > 0) { out.append(bs, L'\\'); bs = 0; }
            out.push_back(c);
        }
    }
    if (bs > 0) out.append(bs * 2, L'\\');
    out.push_back(L'"');
    return out;
}

int WINAPI wWinMain(HINSTANCE, HINSTANCE, PWSTR, int) {
    wchar_t exe_buf[32768];
    DWORD len = GetModuleFileNameW(nullptr, exe_buf, 32768);
    if (len == 0 || len >= 32768) return 1;
    fs::path base_dir = fs::path(exe_buf).parent_path();
    LaunchPaths lp = resolve_launch_paths(base_dir);

    std::error_code ec;
    fs::path javaw = base_dir / "jre" / "bin" / "javaw.exe";
    if (!fs::is_regular_file(javaw, ec)) {
        wchar_t jh[32768];
        DWORD jlen = GetEnvironmentVariableW(L"JAVA_HOME", jh, 32768);
        if (jlen > 0 && jlen < 32768) {
            fs::path cand = fs::path(jh) / "bin" / "javaw.exe";
            if (fs::is_regular_file(cand, ec)) javaw = cand;
        }
    }
    if (!fs::is_regular_file(javaw, ec)) javaw = L"javaw.exe";

    // Prepend native dirs to PATH so mpv/ffmpeg/jni DLL dependencies resolve cleanly.
    std::wstring nat_path = lp.native_dir.wstring() + L";" + (base_dir / "native").wstring();
    std::wstring new_path = nat_path;
    wchar_t old_path[32768];
    DWORD plen = GetEnvironmentVariableW(L"PATH", old_path, 32768);
    if (plen > 0 && plen < 32768) {
        new_path += L";";
        new_path += old_path;
    }
    SetEnvironmentVariableW(L"PATH", new_path.c_str());

    std::wstring cp = (lp.app_dir / "app.jar").wstring() + L";" +
                      (base_dir / "lib-first" / "*").wstring() + L";" +
                      (lp.lib_dir / "*").wstring();

    std::vector<std::wstring> args = {
        javaw.wstring(),
        L"-Xmx2g",
        L"-Xss4m",
        L"--add-opens", L"java.desktop/sun.awt=ALL-UNNAMED",
        L"--add-opens", L"java.desktop/sun.awt.windows=ALL-UNNAMED",
        L"-Dchimahon.installDir=" + base_dir.wstring(),
        L"-Dchimahon.resDir=" + lp.res_dir.wstring(),
        L"-Djava.library.path=" + nat_path,
        L"-cp", cp,
        L"desktop.MainKt",
    };

    int argc = 0;
    LPWSTR* argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    if (argv != nullptr) {
        for (int i = 1; i < argc; ++i) args.emplace_back(argv[i]);
        LocalFree(argv);
    }

    std::wstring cmdline;
    for (size_t i = 0; i < args.size(); ++i) {
        if (i > 0) cmdline += L' ';
        cmdline += quote_arg(args[i]);
    }

    STARTUPINFOW si{};
    si.cb = sizeof(si);
    PROCESS_INFORMATION pi{};
    std::vector<wchar_t> cmd_mut(cmdline.begin(), cmdline.end());
    cmd_mut.push_back(L'\0');

    BOOL ok = CreateProcessW(
        nullptr,
        cmd_mut.data(),
        nullptr,
        nullptr,
        FALSE,
        CREATE_NO_WINDOW,
        nullptr,
        base_dir.wstring().c_str(),
        &si,
        &pi
    );
    if (!ok) {
        MessageBoxW(
            nullptr,
            L"Failed to launch Chimahon Desktop (javaw.exe not found in jre\\bin or JAVA_HOME).",
            L"Chimahon Desktop",
            MB_OK | MB_ICONERROR
        );
        return 1;
    }
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return 0;
}

#else
#include <cstdlib>
#include <unistd.h>

static void prepend_env(const char* name, const std::string& prefix) {
    const char* prev = std::getenv(name);
    std::string val = prefix;
    if (prev != nullptr && prev[0] != '\0') {
        val += ":";
        val += prev;
    }
    setenv(name, val.c_str(), 1);
}

int main(int argc, char** argv) {
    char buf[4096];
    ssize_t len = readlink("/proc/self/exe", buf, sizeof(buf) - 1);
    if (len <= 0) return 1;
    buf[len] = '\0';
    fs::path base_dir = fs::path(buf).parent_path();
    LaunchPaths lp = resolve_launch_paths(base_dir);

    std::error_code ec;
    fs::path java_bin = base_dir / "jre" / "bin" / "java";
    if (!fs::is_regular_file(java_bin, ec)) {
        const char* jh = std::getenv("JAVA_HOME");
        if (jh != nullptr && jh[0] != '\0') {
            fs::path cand = fs::path(jh) / "bin" / "java";
            if (fs::is_regular_file(cand, ec)) java_bin = cand;
        }
    }
    if (!fs::is_regular_file(java_bin, ec)) java_bin = "java";

    std::string nat_path = lp.native_dir.string() + ":" + (base_dir / "native").string();
    prepend_env("PATH", nat_path);
    prepend_env("LD_LIBRARY_PATH", nat_path);

    std::string cp = (lp.app_dir / "app.jar").string() + ":" +
                     (base_dir / "lib-first" / "*").string() + ":" +
                     (lp.lib_dir / "*").string();

    std::vector<std::string> args = {
        java_bin.string(),
        "-Xmx2g",
        "-Xss4m",
        "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
        "--add-opens", "java.desktop/sun.awt.X11=ALL-UNNAMED",
        "-Dchimahon.installDir=" + base_dir.string(),
        "-Dchimahon.resDir=" + lp.res_dir.string(),
        "-Djava.library.path=" + nat_path,
        "-cp", cp,
        "desktop.MainKt",
    };
    for (int i = 1; i < argc; ++i) args.emplace_back(argv[i]);

    std::vector<char*> c_args;
    c_args.reserve(args.size() + 1);
    for (auto& a : args) c_args.push_back(a.data());
    c_args.push_back(nullptr);

    execvp(c_args[0], c_args.data());
    return 127;
}
#endif
