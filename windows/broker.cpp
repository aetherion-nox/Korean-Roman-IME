#include <winsock2.h>
#include <ws2tcpip.h>
#include <shlobj.h>
#include "broker.h"

#include <algorithm>
#include <chrono>
#include <cstring>
#include <charconv>
#include <fstream>
#include <sstream>
#include <thread>

using namespace std::chrono_literals;

namespace {
struct Socket {
    SOCKET handle = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    ~Socket() { if (handle != INVALID_SOCKET) closesocket(handle); }
};
struct Winsock {
    WSADATA data{};
    const bool ready = WSAStartup(MAKEWORD(2, 2), &data) == 0;
    ~Winsock() { if (ready) WSACleanup(); }
};

std::filesystem::path UserDirectory() {
    PWSTR path = nullptr;
    if (FAILED(SHGetKnownFolderPath(FOLDERID_LocalAppData, 0, nullptr, &path))) return {};
    std::filesystem::path result(path);
    CoTaskMemFree(path);
    return result / L"KoreanRomanIME";
}

bool Launch(const std::filesystem::path& executable, std::wstring arguments, DWORD flags) {
    std::wstring command = L"\"" + executable.wstring() + L"\" " + arguments;
    STARTUPINFOW startup{};
    startup.cb = sizeof(startup);
    PROCESS_INFORMATION process{};
    if (!CreateProcessW(executable.c_str(), command.data(), nullptr, nullptr, FALSE,
                        flags, nullptr, executable.parent_path().c_str(), &startup, &process)) return false;
    CloseHandle(process.hThread);
    CloseHandle(process.hProcess);
    return true;
}

bool StartEngine(const std::filesystem::path& installation, const std::filesystem::path& user) {
    return Launch(installation / L"runtime/bin/javaw.exe",
        L"-Xms16m -Xmx384m -cp \"" + (installation / L"engine/lib/*").wstring()
        + L"\" io.github.aetherionnox.koreanroman.desktop.Main \"" + user.wstring()
        + L"\" \"" + (installation / L"assets").wstring() + L"\"", CREATE_NO_WINDOW);
}

std::filesystem::path ActivePayload(HMODULE module) {
    wchar_t value[32768]{};
    DWORD size = sizeof(value);
    if (RegGetValueW(HKEY_LOCAL_MACHINE, L"Software\\KoreanRomanIME", L"PayloadDir",
                     RRF_RT_REG_SZ | RRF_SUBKEY_WOW6464KEY, nullptr, value, &size) == ERROR_SUCCESS
        && value[0] != L'\0') return value;
    return ModuleDirectory(module);
}

bool Send(SOCKET socket, const char* data, int remaining) {
    while (remaining > 0) {
        int sent = send(socket, data, remaining, 0);
        if (sent <= 0) return false;
        remaining -= sent;
        data += sent;
    }
    return true;
}

// Keep the existing wire protocol. Pack one request before sending and
// consume a reply in blocks instead of a recv for every field and string.
struct Packet {
    std::string data;
    void number(uint32_t value) {
        value = htonl(value);
        data.append(reinterpret_cast<const char*>(&value), sizeof(value));
    }
    void string(const std::string& text) {
        number(static_cast<uint32_t>(text.size()));
        data.append(text);
    }
};

struct Reader {
    SOCKET handle;
    char bytes[8192];
    int offset = 0, end = 0;
    explicit Reader(SOCKET socket) : handle(socket) {}

    bool receive(char* buffer, int size) {
        while (size > 0) {
            if (offset == end) {
                end = recv(handle, bytes, static_cast<int>(sizeof(bytes)), 0);
                if (end <= 0) return false;
                offset = 0;
            }
            int n = (std::min)(size, end - offset);
            std::memcpy(buffer, bytes + offset, n);
            offset += n;
            buffer += n;
            size -= n;
        }
        return true;
    }
};

bool GetInt(Reader& input, uint32_t& value) {
    if (!input.receive(reinterpret_cast<char*>(&value), sizeof(value))) return false;
    value = ntohl(value);
    return true;
}

std::string Utf8(const std::wstring& value) {
    if (value.empty()) return {};
    int size = WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, value.data(),
                                  static_cast<int>(value.size()), nullptr, 0, nullptr, nullptr);
    std::string output(size, '\0');
    if (size) WideCharToMultiByte(CP_UTF8, WC_ERR_INVALID_CHARS, value.data(),
                                  static_cast<int>(value.size()), output.data(), size, nullptr, nullptr);
    return output;
}

bool GetString(Reader& input, std::wstring& result) {
    uint32_t size = 0;
    if (!GetInt(input, size) || size > 65536) return false;
    if (size == 0) { result.clear(); return true; }
    std::string data(size, '\0');
    if (!input.receive(data.data(), static_cast<int>(size))) return false;
    int length = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, data.data(), static_cast<int>(size), nullptr, 0);
    if (!length) return false;
    result.resize(length);
    return MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, data.data(), static_cast<int>(size),
                               result.data(), length) == length;
}

std::optional<Reply> Exchange(const std::filesystem::path& user, const Request& request, bool legacy = false, bool* connected = nullptr) {
    unsigned port = 0;
    std::string token;
    std::ifstream endpoint(user / L"engine.endpoint");
    if (!(endpoint >> port >> token)
        || port == 0 || port > 65535 || token.size() != 64
        || token.find_first_not_of("0123456789abcdef") != std::string::npos) return std::nullopt;
    std::string version;
    unsigned features = 0;
    endpoint >> version >> features;
    endpoint.close();
    if (request.operation != 5 && (version != "0.1.4" || features < 4)) return std::nullopt;
    if (legacy && version == "0.1.4" && features >= 4) return std::nullopt;
    Socket socket;
    if (socket.handle == INVALID_SOCKET) return std::nullopt;
    const DWORD timeout = request.operation == 7 ? 22000 : 1400;
    const char* setting = reinterpret_cast<const char*>(&timeout);
    setsockopt(socket.handle, SOL_SOCKET, SO_RCVTIMEO, setting, sizeof(timeout));
    setsockopt(socket.handle, SOL_SOCKET, SO_SNDTIMEO, setting, sizeof(timeout));
    sockaddr_in address{};
    address.sin_family = AF_INET;
    address.sin_port = htons(static_cast<uint16_t>(port));
    address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (connect(socket.handle, reinterpret_cast<const sockaddr*>(&address), sizeof(address)) != 0)
        return std::nullopt;
    if (connected) *connected = true;
    Packet packet;
    packet.data.reserve(96 + request.text.size()*3 + request.expected.size()*3);
    packet.number(1);
    packet.string(token);
    packet.number(request.operation);
    if (request.operation != 3 && request.operation != 5 && request.operation != 7) {
        packet.string(Utf8(request.text));
        packet.number(static_cast<uint32_t>(request.selection));
        packet.string(Utf8(request.expected));
    }
    if (!Send(socket.handle, packet.data.data(), static_cast<int>(packet.data.size()))) return std::nullopt;
    Reader input(socket.handle);
    uint32_t protocol;
    if (!GetInt(input, protocol) || protocol != 1) return std::nullopt;
    Reply reply;
    if (request.operation == 3 || request.operation == 5) return reply;
    if (request.operation == 7) {
        uint32_t opened;
        if (!GetInt(input, opened)) return std::nullopt;
        reply.settingsOpened = opened == 1;
        return reply;
    }
    const bool grid = request.operation == CandidateGrid || request.operation == ConjugationGrid;
    uint32_t count, initializing, legacyMenuKey;
    if (!GetString(input, reply.composition) || !GetInt(input, legacyMenuKey)
        || !GetInt(input, initializing)
        || (grid && (!GetString(input, reply.preferredStyle) || !GetString(input, reply.styleHelp)
            || !GetString(input, reply.actionHelp) || !GetString(input, reply.originsTab)))
        || !GetInt(input, count) || count > (grid ? 4096u : 256u))
        return std::nullopt;
    reply.initializing = initializing != 0;
    reply.options.reserve(count);
    for (uint32_t i = 0; i < count; i++) {
        Option option;
        if (!GetString(input, option.label) || !GetString(input, option.output)
            || (grid && !GetString(input, option.style))) return std::nullopt;
        reply.options.push_back(std::move(option));
    }
    return reply;
}
}

Shortcuts ReadShortcuts() {
    auto user = UserDirectory();
    Shortcuts keys;
    if (user.empty()) return keys;
    auto file = std::ifstream(user / L"shortcuts.txt");
    std::string first;
    if (!(file >> first)) return keys;
    auto valid = [](unsigned key) { return key > 0 && key <= 0x7ff; };
    unsigned action = VK_SPACE, settings, size = keys.fontSize;
    if (first == "v2") {
        if (!(file >> action >> settings) || !valid(action) || !valid(settings) || action == settings) return keys;
    } else {
        unsigned forms = 0, candidate;
        auto conv = std::from_chars(first.data(), first.data() + first.size(), forms);
        if (conv.ec != std::errc{} || conv.ptr != first.data() + first.size()
            || !(file >> candidate >> settings) || !valid(forms) || !valid(candidate) || !valid(settings)
            || forms == candidate || forms == settings || candidate == settings) return keys;
        if (forms != (ModifierCtrl | ModifierShift | VK_SPACE)) action = forms;
        else if (candidate != (ModifierCtrl | ModifierAlt | VK_SPACE)) action = candidate;
        if (action == settings) action = VK_SPACE;
    }
    unsigned storedSize;
    if (file >> storedSize && storedSize >= 12 && storedSize <= 56) size = storedSize;
    return {action, settings, size};
}

std::wstring ReadSeparationKeys() {
    constexpr wchar_t defaults[] = L"'";
    auto user = UserDirectory();
    if (user.empty()) return defaults;
    std::ifstream file(user / L"separation-keys.txt");
    char buffer[257]{};
    if (!file || !file.getline(buffer, sizeof(buffer))) return defaults;
    std::istringstream values(buffer);
    std::string version;
    if (!(values >> version) || version != "v1") return defaults;
    std::wstring keys;
    for (std::string token; values >> token;) {
        unsigned code = 0;
        auto parsed = std::from_chars(token.data(), token.data() + token.size(), code, 16);
        if (token.size() != 4 || parsed.ec != std::errc{} || parsed.ptr != token.data() + token.size()
            || code < 0x21 || code == 0x7f || (code >= 0xd800 && code <= 0xdfff) || keys.size() >= 32)
            return defaults;
        wchar_t text = static_cast<wchar_t>(code);
        WORD kind{};
        if (!GetStringTypeW(CT_CTYPE1, &text, 1, &kind) || (kind & (C1_ALPHA | C1_DIGIT | C1_SPACE | C1_CNTRL))
            || keys.find(text) != std::wstring::npos)
            return defaults;
        keys += text;
    }
    return keys;
}

CandidatePagingKeys ReadPagingKeys() {
    const auto user = UserDirectory();
    if (user.empty()) return {};
    std::ifstream file(user / L"candidate-page-keys.txt");
    char buffer[32]{};
    if (!file || !file.getline(buffer, sizeof(buffer))) return {};
    std::istringstream values(buffer);
    std::string version, extra;
    unsigned previous = 0, next = 0;
    if (!(values >> version >> previous >> next) || version != "v1" || (values >> extra)) return {};
    auto valid = [](unsigned code) {
        if (code == PageUpBinding || code == PageDownBinding) return true;
        if (code < 0x21 || code >= 0x10000 || code == 0x7f || (code >= 0xd800 && code <= 0xdfff)) return false;
        wchar_t text = static_cast<wchar_t>(code);
        WORD kind{};
        return GetStringTypeW(CT_CTYPE1, &text, 1, &kind) && !(kind & (C1_ALPHA | C1_DIGIT | C1_SPACE | C1_CNTRL));
    };
    return previous != next && valid(previous) && valid(next) ? CandidatePagingKeys{previous, next} : CandidatePagingKeys{};
}

bool TsfTraceEnabled() {
    auto user = UserDirectory();
    std::error_code error;
    return !user.empty() && std::filesystem::is_regular_file(user / L"tsf-trace.enabled", error);
}

std::filesystem::path ModuleDirectory(HMODULE module) {
    std::wstring file(32768, L'\0');
    DWORD size = GetModuleFileNameW(module, file.data(), static_cast<DWORD>(file.size()));
    if (!size || size == file.size()) return {};
    file.resize(size);
    return std::filesystem::path(file).parent_path();
}

std::optional<Reply> AskBroker(HMODULE module, const Request& request, std::stop_token stop) {
    Winsock winsock;
    if (!winsock.ready) return std::nullopt;
    auto user = UserDirectory();
    if (user.empty()) return std::nullopt;
    bool connected = false;
    if (auto result = Exchange(user, request, false, &connected)) return result;
    if (connected || request.operation == 5 || stop.stop_requested()) return std::nullopt;
    // Only a cold start needs the active installation from the registry.
    auto installation = ActivePayload(module);
    if (installation.empty()) return std::nullopt;
    Request shutdown;
    shutdown.operation = 5;
    if (Exchange(user, shutdown, true)) {
        // The old engine acknowledges before releasing its per-user lock.
        for (int i = 0; i < 40 && std::filesystem::exists(user / L"engine.endpoint") && !stop.stop_requested(); ++i)
            std::this_thread::sleep_for(50ms);
        std::this_thread::sleep_for(200ms);
    }
    if (!StartEngine(installation, user)) return std::nullopt;
    for (int i = 0; i < 60 && !stop.stop_requested(); ++i) {
        std::this_thread::sleep_for(100ms);
        if (auto result = Exchange(user, request, false, &connected)) return result;
        if (connected) return std::nullopt;
    }
    return std::nullopt;
}

void StartSettings(HMODULE module) {
    Launch(ActivePayload(module) / L"KoreanRomanSettings.exe", L"", CREATE_NO_WINDOW);
}
