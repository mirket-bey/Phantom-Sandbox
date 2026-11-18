#ifndef VIRTUALM_NETBRIDGE_H
#define VIRTUALM_NETBRIDGE_H

// Per-profile network bridge: Dobby hooks on libc connect/socket/close/send/sendto
// inside a VIRTUAL APP process that redirect the app's outbound TCP traffic into the
// profile's local sing-box SOCKS5 port. Full design + v1 limitations: NetBridge.cpp.
class NetBridge {
public:
    // Installs the libc hooks. statePath is the per-profile bridge-state JSON file
    // written by TunnelManager (server process); see NetBridge.cpp for the protocol.
    // Idempotent. Must only be called from virtual-app processes — never from the
    // host/:black/tor processes (they must keep direct networking).
    static void init(const char *statePath);
};

#endif //VIRTUALM_NETBRIDGE_H
