package top.niunaijun.blackboxa.app

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.util.Log
import top.niunaijun.blackbox.BlackBoxCore


class App : Application() {

    companion object {

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private lateinit var mContext: Context

        @JvmStatic
        fun getContext(): Context {
            return mContext
        }
    }

    override fun attachBaseContext(base: Context?) {
        try {
            super.attachBaseContext(base)

            try {
                BlackBoxCore.get().closeCodeInit()
            } catch (e: Exception) {
                Log.e("App", "Error in closeCodeInit: ${e.message}")
            }

            try {
                BlackBoxCore.get().onBeforeMainApplicationAttach(this, base)
            } catch (e: Exception) {
                Log.e("App", "Error in onBeforeMainApplicationAttach: ${e.message}")
            }

            mContext = base!!

            try {
                AppManager.doAttachBaseContext(base)
            } catch (e: Exception) {
                Log.e("App", "Error in doAttachBaseContext: ${e.message}")
            }

            try {

                BlackBoxCore.get().onAfterMainApplicationAttach(this, base)

            } catch (e: Exception) {

                Log.e("App", "Error in onAfterMainApplicationAttach: ${e.message}")

            }
        } catch (e: Exception) {
            Log.e("App", "Critical error in attachBaseContext: ${e.message}")
            if (base != null) {
                mContext = base
            }
        }
    }

    override fun onCreate() {
        try {
            super.onCreate()
            AppManager.doOnCreate(mContext)

            // Appearance prefs: night mode (AppCompatDelegate drives the
            // still-XML screens) and the wallpaper-vs-graphite decision.
            // DynamicColors registers a lifecycle callback, so whether
            // wallpaper colors wrap XML activities is fixed at process start;
            // the Appearance screen notes that the XML side updates on
            // restart (Compose screens react live via PhantomTheme).
            top.niunaijun.blackboxa.ui.theme.ThemePrefs.init(this)
            top.niunaijun.blackboxa.ui.anim.LoaderCatalog.init(this)
            if (top.niunaijun.blackboxa.ui.theme.ThemePrefs.dynamicEnabledAtStart()) {
                com.google.android.material.color.DynamicColors.applyToActivitiesIfAvailable(this)
            }
        } catch (e: Exception) {
            Log.e("App", "Error in onCreate: ${e.message}")
        }
    }
}