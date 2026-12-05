#pragma once
#include <winsock2.h>
#include <chrono>
#include <stop_token>

namespace ime {
// On Windows a cross-thread shutdown does not reliably wake a blocked
// WinSock receive. Wait only for readability in short cancellable slices.
// A ready socket has one reader, so recv consumes the available bytes
// without waiting for an entire message. The deadline covers the whole reply.
inline bool ReceiveBroker(SOCKET socket, char* data, int length, std::stop_token stop,
                          std::chrono::steady_clock::time_point deadline) {
    using namespace std::chrono_literals;
    while (length > 0) {
        if (stop.stop_requested()) return false;
        auto remaining = std::chrono::ceil<std::chrono::microseconds>(
            deadline - std::chrono::steady_clock::now());
        if (remaining <= 0us) return false;
        if (stop.stop_possible() && remaining > 8ms) remaining = 8ms;
        timeval wait{static_cast<long>(remaining.count() / 1000000),
                     static_cast<long>(remaining.count() % 1000000)};
        fd_set readable;
        FD_ZERO(&readable);
        FD_SET(socket, &readable);
        const int ready = select(0, &readable, nullptr, nullptr, &wait);
        if (ready == SOCKET_ERROR || stop.stop_requested()) return false;
        if (!ready) continue;
        const int n = recv(socket, data, length, 0);
        if (n <= 0) return false;
        data += n;
        length -= n;
    }
    return true;
}
}
