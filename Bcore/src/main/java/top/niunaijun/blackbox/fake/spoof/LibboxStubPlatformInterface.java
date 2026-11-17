package top.niunaijun.blackbox.fake.spoof;

import io.nekohasekai.libbox.BridgeOptions;
import io.nekohasekai.libbox.BridgeSession;
import io.nekohasekai.libbox.ConnectionOwner;
import io.nekohasekai.libbox.Int32Iterator;
import io.nekohasekai.libbox.InterfaceUpdateListener;
import io.nekohasekai.libbox.LocalDNSTransport;
import io.nekohasekai.libbox.NetworkInterface;
import io.nekohasekai.libbox.NetworkInterfaceIterator;
import io.nekohasekai.libbox.NeighborUpdateListener;
import io.nekohasekai.libbox.Notification;
import io.nekohasekai.libbox.PlatformInterface;
import io.nekohasekai.libbox.PlatformUser;
import io.nekohasekai.libbox.ShellSession;
import io.nekohasekai.libbox.StringIterator;
import io.nekohasekai.libbox.TunOptions;
import io.nekohasekai.libbox.WIFIState;

/**
 * Minimal {@link PlatformInterface} for in-process tunnels: no TUN/VpnService (traffic reaches
 * sing-box through a local SOCKS inbound instead), no notifications, no shell, no bridge.
 * Everything sing-box's core actually calls for a SOCKS-inbound/direct-outbound config gets a
 * benign default; anything that would require VPN/OS privileges throws instead of silently
 * pretending to work. Defaults follow SagerNet/sing-box-for-android's PlatformInterfaceWrapper
 * where that class also has a no-VPN path.
 */
final class LibboxStubPlatformInterface implements PlatformInterface {

    private static final NetworkInterfaceIterator EMPTY_INTERFACE_ITERATOR = new NetworkInterfaceIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public NetworkInterface next() {
            return null;
        }
    };

    private static final StringIterator EMPTY_STRING_ITERATOR = new StringIterator() {
        @Override
        public boolean hasNext() {
            return false;
        }

        @Override
        public int len() {
            return 0;
        }

        @Override
        public String next() {
            return "";
        }
    };

    @Override
    public void autoDetectInterfaceControl(int fd) {
        // No VPN service to protect sockets with; nothing to do.
    }

    @Override
    public void cancelNotification(String identifier, int type) {
        // We never post notifications.
    }

    @Override
    public void checkPlatformShell() throws Exception {
        throw new Exception("platform shell is not supported");
    }

    @Override
    public void clearDNSCache() {
        // Nothing to clear; the system resolver is untouched by us.
    }

    @Override
    public void closeDefaultInterfaceMonitor(InterfaceUpdateListener listener) {
    }

    @Override
    public void closeNeighborMonitor(NeighborUpdateListener listener) {
    }

    @Override
    public BridgeSession createBridge(BridgeOptions options) throws Exception {
        throw new Exception("bridges are not supported");
    }

    @Override
    public ConnectionOwner findConnectionOwner(int localIp, String localPort,
                                               int remoteIp, String remotePort, int uid) {
        // Must NOT return null: the Go-side wrapper dereferences the result unconditionally
        // (libbox/service.go FindConnectionOwner), so a null here SIGSEGVs the whole box when
        // the router does per-connection process attribution (CrashReport-Phantom.log panic
        // seen on first real connection). Return an empty-but-valid owner: attribution just
        // stays blank, which is all our configs need.
        ConnectionOwner owner = new ConnectionOwner();
        owner.setUserId(0);
        owner.setUserName("");
        owner.setProcessPath("");
        owner.setAndroidPackageNames(EMPTY_STRING_ITERATOR);
        return owner;
    }

    @Override
    public NetworkInterfaceIterator getInterfaces() {
        // Our minimal configs never bind by interface name, so an empty list is safe.
        return EMPTY_INTERFACE_ITERATOR;
    }

    @Override
    public boolean includeAllNetworks() {
        return false;
    }

    @Override
    public LocalDNSTransport localDNSTransport() {
        return null;
    }

    @Override
    public String lookupSFTPServer() throws Exception {
        throw new Exception("sftp is not supported");
    }

    @Override
    public PlatformUser lookupUser(String username) {
        // Same nil-deref contract as findConnectionOwner: the Go wrapper reads the returned
        // struct's fields (and iterates Groups()) unconditionally. Unknown users come back as
        // an empty-but-valid record instead of null.
        PlatformUser user = new PlatformUser();
        user.setUsername(username == null ? "" : username);
        user.setUid(0);
        user.setGid(0);
        user.setHomeDir("");
        user.setShell("");
        user.setGroups(new Int32Iterator() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public int len() {
                return 0;
            }

            @Override
            public int next() {
                return 0;
            }
        });
        return user;
    }

    @Override
    public ShellSession openShellSession(PlatformUser user, String command,
                                         StringIterator env, String term,
                                         int rows, int cols) throws Exception {
        throw new Exception("platform shell is not supported");
    }

    @Override
    public int openTun(TunOptions options) throws Exception {
        throw new Exception("TUN is not supported: Phantom tunnels use local SOCKS inbounds");
    }

    @Override
    public String readSystemSSHHostKey() throws Exception {
        throw new Exception("no system SSH host key available");
    }

    @Override
    public WIFIState readWIFIState() {
        return null;
    }

    @Override
    public void registerMyInterface(String name) {
    }

    @Override
    public void sendNotification(Notification notification) {
        // Tunnels are lifecycle-managed and silent by design; no status notifications.
    }

    @Override
    public void startDefaultInterfaceMonitor(InterfaceUpdateListener listener) {
    }

    @Override
    public void startNeighborMonitor(NeighborUpdateListener listener) {
    }

    @Override
    public String tailscaleHostname() {
        return "";
    }

    @Override
    public boolean underNetworkExtension() {
        return false;
    }

    @Override
    public boolean usePlatformAutoDetectInterfaceControl() {
        return false;
    }

    @Override
    public boolean usePlatformBridge() {
        return false;
    }

    @Override
    public boolean usePlatformShell() {
        return false;
    }
}
