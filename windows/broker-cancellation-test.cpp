#include <winsock2.h>
#include "broker-socket-cancellation.h"
#include <chrono>
#include <future>
#include <iostream>
#include <stop_token>
#include <thread>

using namespace std::chrono_literals;
namespace {
struct Socket {
    SOCKET fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    ~Socket() { if (fd != INVALID_SOCKET) closesocket(fd); }
};
}
int main() {
    WSADATA info{};
    if (WSAStartup(MAKEWORD(2, 2), &info) != 0) return 1;
    auto result = [&]() {
        Socket listener, client;
        if (listener.fd == INVALID_SOCKET || client.fd == INVALID_SOCKET) return 2;
        sockaddr_in addr{};
        addr.sin_family = AF_INET;
        addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        int size = sizeof(addr);
        if (bind(listener.fd, reinterpret_cast<sockaddr*>(&addr), size) != 0 ||
            listen(listener.fd, 1) != 0 ||
            getsockname(listener.fd, reinterpret_cast<sockaddr*>(&addr), &size) != 0 ||
            connect(client.fd, reinterpret_cast<sockaddr*>(&addr), size) != 0) return 3;
        SOCKET peer = accept(listener.fd, nullptr, nullptr);
        if (peer == INVALID_SOCKET) return 4;
        const DWORD timeout = 1400;
        if (setsockopt(client.fd, SOL_SOCKET, SO_RCVTIMEO,
                       reinterpret_cast<const char*>(&timeout), sizeof(timeout)) != 0) {
            closesocket(peer);
            return 5;
        }
        std::stop_source request;
        std::promise<void> entered;
        std::promise<bool> received;
        auto ready = entered.get_future();
        auto done = received.get_future();
        std::jthread worker([&] {
            entered.set_value();
            char out{};
            received.set_value(ime::ReceiveBroker(client.fd, &out, 1, request.get_token(),
                                std::chrono::steady_clock::now() + 1400ms));
        });
        ready.wait();
        // The authenticated broker's old response is deliberately withheld here.
        const bool wasBlocked = done.wait_for(30ms) == std::future_status::timeout;
        const auto sent = std::chrono::steady_clock::now();
        request.request_stop();
        const bool promptly = done.wait_for(250ms) == std::future_status::ready;
        const auto elapsed = std::chrono::steady_clock::now() - sent;
        closesocket(peer);
        worker.join();
        if (!wasBlocked || !promptly || done.get()) return 6;
        std::cout << "Stale broker receive unblocked in "
                  << std::chrono::duration_cast<std::chrono::microseconds>(elapsed).count()
                  << " microseconds (1400ms socket timeout)\n";
        return 0;
    }();
    WSACleanup();
    return result;
}
