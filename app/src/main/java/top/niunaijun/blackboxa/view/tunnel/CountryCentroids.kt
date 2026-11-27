package top.niunaijun.blackboxa.view.tunnel

/**
 * Country label-point centroids (approximate geographic centres), generated
 * 2026-11-27 from Natural Earth 110m admin-0 countries (public domain,
 * https://www.naturalearthdata.com/) via
 * ne_110m_admin_0_countries.geojson LABEL_X/LABEL_Y. Objective geography,
 * not fabricated per-project data; used ONLY to rank "countries near my map
 * location" for Tor exit pools — never shown to the user as exact.
 */
object CountryCentroids {
    /** ISO alpha-2 -> (lat, lon), parsed once. */
    val ALL: Map<String, Pair<Double, Double>> by lazy {
        val m = HashMap<String, Pair<Double, Double>>()
        for (row in RAW.split('|')) {
            val p = row.split(' ')
            if (p.size == 3) {
                try {
                    m[p[0]] = Pair(p[1].toDouble(), p[2].toDouble())
                } catch (e: NumberFormatException) {
                    // generated data; a bad row would only drop one country
                }
            }
        }
        m
    }

    private const val RAW =
            "ae 23.47 54.55|af 34.16 66.5|al 40.65 20.11|am 40.46 44.8|ao -12.18 17.98|aq -79.84 35.89|ar -33" +
            ".5 -64.17|at 47.52 14.13|au -24.13 134.05|az 40.4 47.21|ba 44.09 18.07|bd 24.21 89.68|be 50.79 4" +
            ".8|bf 12.67 -1.36|bg 42.51 25.16|bi -3.33 29.92|bj 10.32 2.35|bn 4.45 114.55|bo -16.67 -64.59|br" +
            " -12.1 -49.56|bs 26.4 -77.15|bt 27.54 90.04|bw -22.1 24.18|by 53.82 28.42|bz 17.2 -88.71|ca 60.3" +
            "2 -101.91|cd -1.86 23.46|cf 6.99 20.91|cg 0.14 15.9|ch 46.72 7.46|ci 7.49 -5.57|cl -38.15 -72.32" +
            "|cm 4.59 12.47|cn 32.5 106.34|co 3.37 -73.17|cr 10.07 -84.08|cu 21.33 -77.98|cy 34.91 33.08|cz 4" +
            "9.88 15.38|de 50.96 9.68|dj 11.98 42.5|dk 55.97 9.02|do 19.1 -70.65|dz 27.4 2.81|ec -1.26 -78.19" +
            "|ee 58.72 25.87|eg 26.19 29.45|eh 23.97 -12.63|er 15.79 38.29|es 40.09 -3.46|et 8.03 39.09|fi 63" +
            ".25 27.28|fj -17.83 177.98|fk -51.61 -58.74|ga -0.44 11.84|gb 54.4 -2.12|ge 41.87 43.74|gh 7.72 " +
            "-1.04|gl 74.32 -39.34|gm 13.64 -15.0|gn 10.62 -10.02|gq 2.33 8.99|gr 39.49 21.73|gt 14.98 -90.5|" +
            "gw 12.16 -14.52|gy 5.12 -58.94|hn 14.79 -86.89|hr 45.81 16.37|ht 19.26 -72.22|hu 47.09 19.45|id " +
            "-0.95 101.89|ie 53.08 -7.8|il 30.91 34.85|in 22.69 79.36|iq 33.09 43.26|ir 32.17 54.93|is 64.78 " +
            "-18.67|it 44.73 11.08|jm 18.14 -77.32|jo 30.81 36.38|jp 36.14 138.44|ke 0.55 37.91|kg 41.67 74.5" +
            "3|kh 12.65 104.5|kp 39.89 126.44|kr 36.38 128.13|kw 29.41 47.31|kz 49.05 68.69|la 19.43 102.53|l" +
            "b 34.13 35.99|lk 7.58 80.7|lr 6.45 -9.46|ls -29.48 28.25|lt 55.1 24.09|lu 49.73 6.08|lv 57.07 25" +
            ".46|ly 26.64 18.01|ma 31.65 -7.19|md 47.43 28.49|me 42.8 19.14|mg -18.63 46.7|mk 41.56 21.56|ml " +
            "18.69 -2.04|mm 21.57 95.8|mn 46.0 104.15|mr 19.59 -9.74|mw -13.39 33.61|mx 23.92 -102.29|my 2.53" +
            " 113.84|mz -13.94 37.84|na -20.58 17.11|nc -21.06 165.08|ne 17.45 9.5|ng 9.44 7.5|ni 12.67 -85.0" +
            "7|nl 52.42 5.61|np 28.3 83.64|nz -39.76 172.79|om 22.12 57.34|pa 8.72 -80.35|pe -12.98 -72.9|pg " +
            "-5.7 143.91|ph 11.2 122.47|pk 29.33 68.55|pl 51.99 19.49|pr 18.23 -66.48|ps 32.05 35.29|pt 39.61" +
            " -8.27|py -21.67 -60.15|qa 25.24 51.14|ro 45.73 24.97|rs 44.19 20.79|ru 58.25 44.69|rw -1.9 30.1" +
            "|sa 23.81 44.7|sb -8.03 159.17|sd 16.33 29.26|se 65.86 19.02|si 46.06 14.92|sk 48.73 19.05|sl 8." +
            "62 -11.76|sn 15.14 -14.78|so 3.57 45.19|sr 4.14 -55.91|ss 7.23 30.39|sv 13.69 -88.89|sy 35.01 38" +
            ".28|sz -26.53 31.47|td 15.14 18.65|tf -49.3 69.12|tg 8.81 1.06|th 15.46 101.07|tj 38.2 72.59|tl " +
            "-8.8 125.85|tm 39.86 58.68|tn 33.69 9.01|tr 39.35 34.51|tt 11.0 -60.92|tz -6.05 34.96|ua 49.72 3" +
            "2.14|ug 1.97 32.95|us 39.54 -97.48|uy -32.96 -55.97|uz 41.69 64.01|ve 7.18 -64.6|vn 21.72 105.39" +
            "|vu -15.37 166.91|ye 15.33 45.87|za -29.71 23.67|zm -14.66 26.4|zw -18.91 29.93"
}
