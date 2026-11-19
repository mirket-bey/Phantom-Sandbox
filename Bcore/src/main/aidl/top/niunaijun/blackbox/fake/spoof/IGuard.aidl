package top.niunaijun.blackbox.fake.spoof;

import android.os.ParcelFileDescriptor;

/**
 * Cross-process helper of LeakGuardService (the null-VPN leak guard). VpnService.protect()
 * must run in the process that OWNS the tun interface, but the sockets that need protection
 * (Tor's ORCONNs in :phantom_tor) live elsewhere. The fd travels over Binder as a
 * ParcelFileDescriptor; protecting the receiver's dup of it protects the same socket.
 */
interface IGuard {
    void protectFd(in ParcelFileDescriptor fd);
}
