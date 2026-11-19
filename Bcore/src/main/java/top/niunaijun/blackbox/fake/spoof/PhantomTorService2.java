package top.niunaijun.blackbox.fake.spoof;

/**
 * Second Tor daemon slot: an empty subclass purely so the manifest can declare the same
 * service logic under a second process name (":phantom_tor2"). A <service-alias> would be the
 * prettier way but AAPT rejects service-alias in library-module manifests, and one tor
 * instance per process is a hard tor constraint — so two classes, two processes.
 * Loading this class loads PhantomTorService's static initializer (libphantotor) in THIS
 * process only, same rule as the base service. See TorDaemon.
 */
public class PhantomTorService2 extends PhantomTorService {
}
