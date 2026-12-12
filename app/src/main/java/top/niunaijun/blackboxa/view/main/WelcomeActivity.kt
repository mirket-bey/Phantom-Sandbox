package top.niunaijun.blackboxa.view.main

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.InjectionUtil
import top.niunaijun.blackboxa.view.list.ListViewModel
import top.niunaijun.blackboxa.view.setup.SetupActivity
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cold-start splash (also the LAUNCH screen the user sees on every cold app
 * open). Renders a plain panel in the current scheme's background color, so
 * there is no un-themed white/icon flash in either color mode. It waits for
 * the sandbox core services (addServiceAvailableCallback) with a timeout and
 * a minimum on-screen time, then hands over to MainActivity.
 *
 * Deliberately NOT the loader screen anymore (2026-11-22, user decision):
 * the chosen loader belongs to VIRTUAL-app launches — it stays in
 * MainActivity's launch overlay (with the real step list) and in the GMS
 * install screen. The host boot is quiet.
 *
 * The old implementation was a static windowBackground splash (green droid on
 * white) that jumped immediately — the white window stayed visible for the
 * whole MainActivity cold start because Main's first Compose frame is seconds
 * behind process start.
 */
class WelcomeActivity : AppCompatActivity() {

    private val jumped = AtomicBoolean(false)
    private val shownAt = System.currentTimeMillis()
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        jump()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PhantomTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            }
        }

        previewInstalledAppList()

        try {
            BlackBoxCore.get().addServiceAvailableCallback { jump() }
        } catch (e: Exception) {
            // Core already up or hook unavailable — the timeout below covers us.
        }
        // Fallbacks: never hold the splash longer than 2.5s even if the
        // callback never fires (core already connected before we registered).
        mainHandler.postDelayed({ jump() }, 2500)
    }

    /** Jump to Main but keep the splash a beat (>=600ms) so it never flickers. */
    private fun jump() {
        if (!jumped.compareAndSet(false, true)) return
        val stay = 600L - (System.currentTimeMillis() - shownAt)
        if (stay > 0) {
            mainHandler.postDelayed(::doJump, stay)
        } else {
            doJump()
        }
    }

    private fun doJump() {
        if (isFinishing) return
        // First-run gate (2026-12-11, user ask): a fresh install stops at the
        // setup wizard until the user completes or skips it once.
        if (SetupActivity.isConfigured(this)) MainActivity.start(this)
        else SetupActivity.start(this)
        finish()
    }

    private fun previewInstalledAppList() {
        try {
            val viewModel =
                    ViewModelProvider(this, InjectionUtil.getListFactory())
                            .get(ListViewModel::class.java)
            viewModel.previewInstalledList()
        } catch (e: Exception) {
            // Non-fatal: the home screen reloads its own list on resume.
        }
    }
}
