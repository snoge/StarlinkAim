package com.starlinkaim

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Hosts the app UI (assets/index.html) in a WebView and gives it what a web page
 * can't easily get on its own: GPS, a tilt-compensated true-north compass,
 * a tilt meter, and network downloads without browser restrictions.
 */
class MainActivity : Activity(), SensorEventListener {

    private lateinit var web: WebView
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private val main = Handler(Looper.getMainLooper())

    private val tleFile by lazy { File(filesDir, "starlink.tle") }
    private var declination = 0f          // magnetic -> true north correction
    private var lastPush = 0L
    private var gravity: FloatArray? = null
    private var accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
    private var pendingLocation = false
    private var locationListener: LocationListener? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensors = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locations = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "Android")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    override fun onResume() {
        super.onResume()
        sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
        sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
            // only used to read calibration accuracy
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onPause() {
        super.onPause()
        sensors.unregisterListener(this)
        stopLocationUpdates()
    }

    // ------------------------------------------------------------------ JS helpers
    private fun js(code: String) = main.post { web.evaluateJavascript(code, null) }
    private fun q(s: String) = JSONObject.quote(s)

    // ------------------------------------------------------------------ sensors
    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val g = gravity ?: FloatArray(3).also { gravity = it }
                for (i in 0..2) g[i] = 0.85f * g[i] + 0.15f * e.values[i]
            }
            Sensor.TYPE_MAGNETIC_FIELD -> accuracy = e.accuracy
            Sensor.TYPE_ROTATION_VECTOR -> {
                val now = System.currentTimeMillis()
                if (now - lastPush < 100) return
                lastPush = now
                val r = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(r, e.values)
                val o = FloatArray(3)
                SensorManager.getOrientation(r, o)
                val magnetic = Math.toDegrees(o[0].toDouble())
                val trueHeading = ((magnetic + declination) % 360 + 360) % 360
                // tilt of the phone's screen away from horizontal (0 = lying flat)
                var tilt = -1.0
                gravity?.let { g ->
                    val n = sqrt((g[0] * g[0] + g[1] * g[1] + g[2] * g[2]).toDouble())
                    if (n > 1) tilt = Math.toDegrees(acos((abs(g[2]) / n).coerceIn(0.0, 1.0)))
                }
                js("window.onSensor && onSensor($trueHeading,$tilt,$accuracy)")
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, acc: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) accuracy = acc
    }

    // ------------------------------------------------------------------ location
    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (!hasLocationPermission()) {
            pendingLocation = true
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1
            )
            return
        }
        try {
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { locations.isProviderEnabled(it) }
            if (providers.isEmpty()) {
                js("onLocationError(${q("Location is turned off. Switch it on in your phone's settings.")})")
                return
            }
            // quick answer from the last known fix, then refine with a fresh one
            providers.mapNotNull { locations.getLastKnownLocation(it) }
                .maxByOrNull { it.time }?.let { deliver(it, false) }
            stopLocationUpdates()
            val l = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    deliver(loc, true)
                    if (loc.accuracy < 50) stopLocationUpdates()
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            locationListener = l
            providers.forEach { locations.requestLocationUpdates(it, 1000L, 0f, l, Looper.getMainLooper()) }
            main.postDelayed({ stopLocationUpdates() }, 60_000)
        } catch (e: SecurityException) {
            js("onLocationError(${q("Location permission was refused.")})")
        }
    }

    private fun stopLocationUpdates() {
        locationListener?.let { locations.removeUpdates(it) }
        locationListener = null
    }

    private fun deliver(loc: Location, fresh: Boolean) {
        declination = GeomagneticField(
            loc.latitude.toFloat(), loc.longitude.toFloat(), loc.altitude.toFloat(), System.currentTimeMillis()
        ).declination
        js("onLocation(${loc.latitude},${loc.longitude},${loc.accuracy},$fresh,$declination)")
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (pendingLocation) {
            pendingLocation = false
            if (hasLocationPermission()) startLocation()
            else js("onLocationError(${q("Location permission was refused. You can still search for a place.")})")
        }
    }

    // ------------------------------------------------------------------ network
    private fun httpGet(url: String, timeoutMs: Int = 30_000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", "StarlinkAim-Android/1.0")
        try {
            if (c.responseCode != 200) throw RuntimeException("server replied ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------------ bridge
    inner class Bridge {
        @JavascriptInterface
        fun requestLocation() = main.post { startLocation() }

        /** Hours since the cached satellite data was downloaded, or -1 if none. */
        @JavascriptInterface
        fun tleAgeHours(): Double =
            if (tleFile.exists()) (System.currentTimeMillis() - tleFile.lastModified()) / 3_600_000.0 else -1.0

        @JavascriptInterface
        fun readTle(): String = if (tleFile.exists()) tleFile.readText() else ""

        /**
         * Tries each source in turn. CelesTrak refuses repeat downloads from the same
         * connection for ~2 hours and is sometimes down, so the app falls back to a copy
         * that this project's GitHub repository refreshes every 6 hours.
         */
        @JavascriptInterface
        fun downloadTle() {
            Thread {
                val sources = listOf(
                    "CelesTrak" to "https://celestrak.org/NORAD/elements/gp.php?GROUP=starlink&FORMAT=tle",
                    "GitHub copy" to "https://github.com/snoge/StarlinkAim/releases/download/tle-data/starlink.tle",
                    "CelesTrak (SpaceX data)" to
                        "https://celestrak.org/NORAD/elements/supplemental/sup-gp.php?FILE=starlink&FORMAT=tle",
                )
                val errors = mutableListOf<String>()
                for ((name, url) in sources) {
                    try {
                        val text = httpGet(url, 45_000)
                        if (text.lines().count { it.startsWith("1 ") } < 500) throw RuntimeException("incomplete data")
                        tleFile.writeText(text)
                        js("onTleDownloaded(true, ${q(name)})")
                        return@Thread
                    } catch (e: Exception) {
                        errors += "$name: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
                js("onTleDownloaded(false, ${q(errors.joinToString("; "))})")
            }.start()
        }

        /** Reads the dish's own pointing data (current + where Starlink wants it). */
        @JavascriptInterface
        fun dishStatus() {
            Thread {
                try {
                    js("onDishStatus(${q(DishClient.alignment().toString())})")
                } catch (e: Exception) {
                    js("onDishError(${q(e.message ?: e.javaClass.simpleName)})")
                }
            }.start()
        }

        @JavascriptInterface
        fun searchPlace(query: String) {
            Thread {
                try {
                    val url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" +
                        URLEncoder.encode(query, "UTF-8")
                    js("onPlaceResult(${q(httpGet(url, 20_000))}, '')")
                } catch (e: Exception) {
                    js("onPlaceResult('[]', ${q(e.message ?: "search failed")})")
                }
            }.start()
        }

        @JavascriptInterface
        fun setDeclinationFor(lat: Double, lon: Double) {
            declination = GeomagneticField(
                lat.toFloat(), lon.toFloat(), 0f, System.currentTimeMillis()
            ).declination
        }

        @JavascriptInterface
        fun declination(): Float = declination
    }
}
