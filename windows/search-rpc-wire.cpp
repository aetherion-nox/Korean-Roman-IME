#include "search-rpc.h"
#include <cstring>

namespace search {
namespace {
constexpr unsigned MaxOptions = 4096;
constexpr unsigned MaxString = 32768;

void append(std::vector<unsigned char>& data, const void* bytes, size_t size) {
    auto first = static_cast<const unsigned char*>(bytes);
    data.insert(data.end(), first, first + size);
}

void writeCount(std::vector<unsigned char>& data, unsigned count) {
    append(data, &count, sizeof(count));
}

bool writeText(std::vector<unsigned char>& data, const std::wstring& text) {
    if (text.size() > MaxString || data.size() + sizeof(unsigned) + text.size() * sizeof(wchar_t) > MaxReplyBytes)
        return false;
    writeCount(data, static_cast<unsigned>(text.size()));
    append(data, text.data(), text.size() * sizeof(wchar_t));
    return true;
}

struct Reader {
    std::span<const unsigned char> remaining;

    bool read(void* destination, size_t size) {
        if (size > remaining.size()) return false;
        if (size) std::memcpy(destination, remaining.data(), size);
        remaining = remaining.subspan(size);
        return true;
    }

    bool text(std::wstring& value) {
        unsigned count = 0;
        if (!read(&count, sizeof(count)) || count > MaxString || count > remaining.size() / sizeof(wchar_t))
            return false;
        value.resize(count);
        return read(value.data(), count * sizeof(wchar_t));
    }
};
}

std::vector<unsigned char> encodeReply(const Reply& reply) {
    if (reply.options.size() > MaxOptions) return {};
    std::vector<unsigned char> data;
    writeCount(data, static_cast<unsigned>(reply.options.size()));
    writeCount(data, reply.initializing ? 1 : 0);
    if (!writeText(data, reply.composition) || !writeText(data, reply.preferredStyle) ||
        !writeText(data, reply.styleHelp) || !writeText(data, reply.actionHelp) ||
        !writeText(data, reply.originsTab)) return {};
    for (const auto& option : reply.options) {
        if (!writeText(data, option.label) || !writeText(data, option.output) || !writeText(data, option.style))
            return {};
    }
    return data;
}

std::optional<Reply> decodeReply(std::span<const unsigned char> data) {
    if (data.size() > MaxReplyBytes) return {};
    Reader reader{data};
    unsigned count = 0, initializing = 0;
    Reply reply;
    if (!reader.read(&count, sizeof(count)) || count > MaxOptions ||
        !reader.read(&initializing, sizeof(initializing)) || initializing > 1 ||
        !reader.text(reply.composition) || !reader.text(reply.preferredStyle) ||
        !reader.text(reply.styleHelp) || !reader.text(reply.actionHelp) || !reader.text(reply.originsTab))
        return {};
    reply.initializing = initializing != 0;
    reply.options.resize(count);
    for (auto& option : reply.options) {
        if (!reader.text(option.label) || !reader.text(option.output) || !reader.text(option.style)) return {};
    }
    if (!reader.remaining.empty()) return {};
    return reply;
}
}
