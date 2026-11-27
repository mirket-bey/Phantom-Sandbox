package top.niunaijun.blackboxa.view.tunnel

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Live "which countries have Tor exits, and how many" data, straight from
 * Onionoo — Tor's own official metrics service. Deliberately NOT a shipped
 * guess-list (project rule: no invented real-world facts): every count shown
 * in the picker was published by the Tor Project, and the list is refreshed
 * per app session (cached [CACHE_TTL_MS]).
 */
object TorExitRepository {
    private const val TAG = "TorExitRepository"
    private const val URL =
            "https://onionoo.torproject.org/details?type=relay&flag=Exit" +
                    "&fields=country,country_name&limit=8000"
    private const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L

    data class ExitCountry(val code: String, val name: String, val exits: Int)

    @Volatile private var cached: Pair<Long, List<ExitCountry>>? = null

    /**
     * Countries with at least one running exit relay, most exits first.
     * Throws on network failure — the caller shows the fallback message and
     * still offers the safe-pool / any / region choices (engine-side, offline).
     */
    suspend fun countries(): List<ExitCountry> {
        val hit = cached
        if (hit != null && System.currentTimeMillis() - hit.first < CACHE_TTL_MS) return hit.second
        return withContext(Dispatchers.IO) {
            val counts = HashMap<String, Int>()
            val names = HashMap<String, String>()
            val conn = URL(URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "PhantomSandbox/1.0 (exit picker)")
            try {
                val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val relays = root.optJSONArray("relays") ?: JSONArray0()
                for (i in 0 until relays.length()) {
                    val r = relays.optJSONObject(i) ?: continue
                    val cc = r.optString("country").lowercase(java.util.Locale.US)
                    if (cc.length != 2) continue
                    counts[cc] = (counts[cc] ?: 0) + 1
                    if (!names.containsKey(cc)) names[cc] = r.optString("country_name", cc.uppercase())
                }
            } finally {
                conn.disconnect()
            }
            val list =
                    counts.entries
                            .map { ExitCountry(it.key, names[it.key] ?: it.key.uppercase(), it.value) }
                            .sortedByDescending { it.exits }
            if (list.isNotEmpty()) cached = Pair(System.currentTimeMillis(), list)
            Log.i(TAG, "onionoo exit survey: ${list.size} countries, top=${list.firstOrNull()?.code}")
            list
        }
    }

    /** The picker's "Recommended" three = most exit relays (pool size ≈ speed). */
    fun recommended(list: List<ExitCountry>): List<ExitCountry> = list.take(3)

    /**
     * The [n] exit countries whose centroids are closest to (lat, lon) —
     * great-circle on the generated Natural Earth table. Countries without a
     * centroid are skipped. This is the "near my map location" pool the picker
     * fills in; a multi-country answer on purpose (single-country pools proved
     * flaky, see TunnelConfig/PhantomTorService history).
     */
    fun nearest(list: List<ExitCountry>, lat: Double, lon: Double, n: Int = 4): List<ExitCountry> =
            list.mapNotNull { ec ->
                        val c = CountryCentroids.ALL[ec.code] ?: return@mapNotNull null
                        Triple(ec, distanceKm(lat, lon, c.first, c.second), null)
                    }
                    .sortedBy { it.second }
                    .take(n)
                    .map { it.first }

    private fun distanceKm(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = Math.toRadians(bLat - aLat)
        val dLon = Math.toRadians(bLon - aLon)
        val h = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(aLat)) * Math.cos(Math.toRadians(bLat)) *
                        Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return 2 * 6371.0 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h))
    }

    // tiny alias so the loop reads cleanly without importing JSONArray bare
    private fun JSONArray0() = org.json.JSONArray()
}
