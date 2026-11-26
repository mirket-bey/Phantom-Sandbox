package top.niunaijun.blackboxa.view.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackboxa.R
import top.niunaijun.blackboxa.ui.PhantomScaffold
import top.niunaijun.blackboxa.ui.tonalCard
import top.niunaijun.blackboxa.ui.theme.PhantomTheme
import top.niunaijun.blackboxa.util.toast

/**
 * The in-app log console. Drains the device logcat into a capped private file
 * and shows it in one scrollable, selectable text box with copy/refresh/clear.
 *
 * Why it works: since Android 7 every app may read its OWN uid's log lines,
 * and every Phantom process (host UI, :black, :phantom_tor, :leak_guard, the
 * virtual apps) runs under the host uid — so `logcat -d` from here sees all
 * of them without READ_LOGS. No call-site retrofit: every existing
 * android.util.Log line lands here. (Caveat we already know from MIUI: if the
 * ROM drops our lines before they reach the buffer, nothing app-side can
 * recover them — this page sees the buffer, not less.)
 *
 * Persistence: captured lines accumulate in `files/phantom-logs/captured.log`
 * (trimmed past [MAX_FILE_BYTES]) and an incremental cursor in SharedPreferences
 * means each drain only fetches what is newer than the last fetch — so opening
 * the page later still shows engine logs that were produced while it was shut.
 */
class LogActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhantomTheme { LogScreen(onBack = { finish() }) } }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, LogActivity::class.java))
        }
    }
}

private object LogStore {
    private const val PREFS = "PhantomLogs"
    private const val KEY_CURSOR = "cursor"
    private const val DIR = "phantom-logs"
    private const val FILE = "captured.log"

    /** Trim the history file past this size (log console, not a journal). */
    private const val MAX_FILE_BYTES = 1_000_000L
    /** What the text box (and the copy) holds: the newest tail of the file. */
    private const val TAIL_BYTES = 300_000

    private fun file(context: Context) =
            java.io.File(context.filesDir, "$DIR/$FILE").apply {
                parentFile?.mkdirs()
            }

    /** "-v year" lines start with "YYYY-MM-DD HH:MM:SS.mmm" (23 chars). */
    private const val TS_LEN = 23
    private val TS_HEAD = Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}""")

    /**
     * Run `logcat -d`, incrementally (newer than the stored cursor), and append
     * the result to the history file. Safe to call from a background thread.
     */
    fun drain(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cursor = prefs.getString(KEY_CURSOR, null)
        val cmd =
                if (cursor == null) arrayOf("logcat", "-d", "-v", "year")
                else arrayOf("logcat", "-d", "-v", "year", "-T", cursor)
        val lines = StringBuilder()
        var newest = cursor
        try {
            val proc = Runtime.getRuntime().exec(cmd)
            proc.inputStream.bufferedReader().forEachLine {
                lines.append(it).append('\n')
                // Stack-trace continuation lines carry no timestamp; the cursor
                // only advances on real log lines, so they stay inside the
                // window of the entry they belong to.
                if (TS_HEAD.matches(it)) newest = it.substring(0, TS_LEN)
            }
            proc.waitFor()
        } catch (e: Exception) {
            // logcat binary missing / exec refused — the page still shows the
            // file history, which is the point of keeping one.
            return
        }
        if (lines.isEmpty()) return
        val f = file(context)
        f.appendText(lines.toString())
        trim(f)
        prefs.edit().putString(KEY_CURSOR, newest).apply()
    }

    private fun trim(f: java.io.File) {
        if (f.length() <= MAX_FILE_BYTES) return
        val all = f.readBytes()
        f.writeBytes(all.copyOfRange(all.size - (MAX_FILE_BYTES / 2).toInt(), all.size))
    }

    /** Newest [TAIL_BYTES] of the history, as one string for the text box. */
    fun tail(context: Context): String {
        val f = file(context)
        if (!f.exists()) return ""
        val all = f.readBytes()
        val from = (all.size - TAIL_BYTES).coerceAtLeast(0)
        return String(all, from, all.size - from, Charsets.UTF_8)
    }

    fun clear(context: Context) {
        file(context).delete()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CURSOR).apply()
    }
}

@Composable
private fun LogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    // Live while the page is open: drain every 2.5 s. A plain text file is the
    // source of truth, so a crash mid-page loses nothing already captured.
    LaunchedEffect(Unit) {
        while (true) {
            withContext(Dispatchers.IO) { LogStore.drain(context) }
            text = withContext(Dispatchers.IO) { LogStore.tail(context) }
            delay(2500)
        }
    }

    // Follow the tail only while already at the bottom, so scrolling up to read
    // is never snapped away by the next refresh. The second pass exists because
    // maxValue is still the PREVIOUS layout when this effect fires — after a
    // beat the new content is laid out and the real bottom can be reached.
    val atBottom = rememberUpdatedState(!scroll.canScrollForward)
    LaunchedEffect(text) {
        if (atBottom.value) {
            scroll.scrollTo(scroll.maxValue)
            delay(90)
            if (atBottom.value) scroll.scrollTo(scroll.maxValue)
        }
    }

    PhantomScaffold(
            title = stringResource(R.string.logs),
            onBack = onBack,
            scroll = false,
            actions = {
                IconButton(
                        onClick = {
                            // Clipboard payloads beyond ~1 MB get dropped by the
                            // system anyway — hand over the newest half-meg.
                            val payload = if (text.length > 500_000) text.takeLast(500_000) else text
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Phantom logs", payload))
                            context.toast(R.string.logs_copied)
                        }
                ) {
Icon(
                            painter = painterResource(R.drawable.ic_content_copy),
                            contentDescription = stringResource(R.string.logs_copied),
                    )
                }
                IconButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { LogStore.drain(context) }
                                text = withContext(Dispatchers.IO) { LogStore.tail(context) }
                            }
                        }
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.logs))
                }
                IconButton(
                        onClick = {
                            scope.launch { withContext(Dispatchers.IO) { LogStore.clear(context) } }
                            text = ""
                            context.toast(R.string.logs_cleared)
                        }
                ) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.logs_cleared))
                }
            },
    ) { modifier ->
        // The console reads from inside a rounded tonal panel now (2026-11-26,
        // user ask) — same card language as the rest of the app; only the
        // scroll lives inside it.
        Box(
                modifier =
                        modifier.fillMaxSize()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .tonalCard()
        ) {
            if (text.isEmpty()) {
                Text(
                        stringResource(R.string.logs_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
            } else {
                Box(
                        modifier =
                                Modifier.fillMaxSize()
                                        .verticalScroll(scroll)
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                            text,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
