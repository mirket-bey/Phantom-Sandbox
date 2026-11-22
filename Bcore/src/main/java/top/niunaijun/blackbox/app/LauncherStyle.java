package top.niunaijun.blackbox.app;

/**
 * Palette bridge for the virtual-app launch splash (LauncherActivity).
 *
 * Bcore cannot see the app module's Compose theme, so the app pushes the
 * currently effective scheme's key colors here (App.onCreate, every
 * ThemePrefs change, and home-screen resume). 0 means "never pushed" —
 * LauncherTheme's DayNight attrs stay in charge as the fallback.
 *
 * LauncherActivity runs in the host process (no android:process in the
 * manifest), so plain statics are enough — no cross-process plumbing.
 */
public final class LauncherStyle {

    /** ARGB background, or 0 when the palette has not been pushed yet. */
    public static volatile int background = 0;

    /** ARGB foreground for the app-name label. */
    public static volatile int onBackground = 0;

    private LauncherStyle() {}

    public static void set(int background, int onBackground) {
        LauncherStyle.background = background;
        LauncherStyle.onBackground = onBackground;
    }
}
