#pragma once
#include <winsock2.h>

namespace ime {
// The callback is destroyed before the socket owner closes the handle.
struct ShutdownSocket {
    SOCKET socket;
    void operator()() const noexcept { shutdown(socket, SD_BOTH); }
};
}
