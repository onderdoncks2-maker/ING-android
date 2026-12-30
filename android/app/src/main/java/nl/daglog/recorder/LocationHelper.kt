package nl.daglog.recorder

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.tan

data class CapturedLocation(
    val label: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null
)

object LocationHelper {
    private const val MAX_CACHE_AGE_MS = 55_000L
    private const val SINGLE_FIX_TIMEOUT_MS = 4_000L
    private const val GEOCODE_TIMEOUT_MS = 4_000L

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    suspend fun resolveCurrentLocation(context: Context): CapturedLocation {
        if (!hasLocationPermission(context)) return CapturedLocation()
        val location = getBestLocation(context) ?: return CapturedLocation()
        val label = reverseGeocode(context, location)
        return CapturedLocation(
            label = label,
            latitude = location.latitude,
            longitude = location.longitude
        )
    }

    suspend fun resolveCurrentLocationLabel(context: Context): String {
        return resolveCurrentLocation(context).label
    }

    @SuppressLint("MissingPermission")
    private suspend fun getBestLocation(context: Context): Location? {
        val lm = runCatching {
            context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        }.getOrNull() ?: return null

        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )

        var bestCached: Location? = null
        val now = System.currentTimeMillis()
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (bestCached == null || isBetterLocation(loc, bestCached)) {
                bestCached = loc
            }
        }

        val cachedFresh = bestCached != null && (now - bestCached.time) <= MAX_CACHE_AGE_MS
        if (cachedFresh) return bestCached

        val freshFix = withTimeoutOrNull(SINGLE_FIX_TIMEOUT_MS) {
            requestSingleFix(lm)
        }
        return freshFix ?: bestCached
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleFix(lm: LocationManager): Location? {
        val preferred = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER
        ).firstOrNull { provider ->
            runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
        } ?: return null

        return suspendCancellableCoroutine { cont ->
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    runCatching { lm.removeUpdates(this) }
                    if (cont.isActive) cont.resume(location)
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }

            cont.invokeOnCancellation {
                runCatching { lm.removeUpdates(listener) }
            }

            val requested = runCatching {
                lm.requestLocationUpdates(
                    preferred,
                    0L,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                true
            }.getOrDefault(false)

            if (!requested && cont.isActive) {
                cont.resume(null)
            }
        }
    }

    private fun isBetterLocation(candidate: Location, current: Location): Boolean {
        val timeDelta = candidate.time - current.time
        if (timeDelta > 2 * 60 * 1000L) return true
        if (timeDelta < -2 * 60 * 1000L) return false
        val accuracyDelta = candidate.accuracy - current.accuracy
        return accuracyDelta < 0 || (timeDelta > 0 && accuracyDelta <= 100f)
    }

    private suspend fun reverseGeocode(context: Context, location: Location): String {
        val coordFallback = String.format(Locale.US, "%.4f, %.4f", location.latitude, location.longitude)
        if (!Geocoder.isPresent()) return coordFallback

        val geocoder = runCatching {
            Geocoder(context, Locale("nl", "NL"))
        }.getOrNull() ?: return coordFallback

        val address = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Address?> { cont ->
                        val ok = runCatching {
                            geocoder.getFromLocation(
                                location.latitude,
                                location.longitude,
                                1,
                                object : Geocoder.GeocodeListener {
                                    override fun onGeocode(addresses: MutableList<Address>) {
                                        if (cont.isActive) cont.resume(addresses.firstOrNull())
                                    }

                                    override fun onError(errorMessage: String?) {
                                        if (cont.isActive) cont.resume(null)
                                    }
                                }
                            )
                            true
                        }.getOrDefault(false)
                        if (!ok && cont.isActive) cont.resume(null)
                    }
                }
            } else {
                runCatching {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
                }.getOrNull()
            }
        }

        return formatAddress(address) ?: coordFallback
    }

    private fun formatAddress(address: Address?): String? {
        if (address == null) return null
        val street = listOfNotNull(
            address.thoroughfare?.trim()?.takeIf { it.isNotEmpty() },
            address.subThoroughfare?.trim()?.takeIf { it.isNotEmpty() }
        ).joinToString(" ").trim()
        val city = address.locality?.trim()?.takeIf { it.isNotEmpty() }
            ?: address.subAdminArea?.trim()?.takeIf { it.isNotEmpty() }
            ?: address.adminArea?.trim()?.takeIf { it.isNotEmpty() }

        val parts = listOfNotNull(
            street.takeIf { it.isNotEmpty() },
            city
        )
        if (parts.isNotEmpty()) return parts.joinToString(", ")

        val feature = address.featureName?.trim()?.takeIf { it.isNotEmpty() }
        return feature ?: address.getAddressLine(0)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private const val MAP_ZOOM = 15
    private val mapTileCache = LinkedHashMap<String, Bitmap>(24, 0.75f, true)

    fun loadPinnedMapBitmap(lat: Double, lon: Double): Bitmap? {
        val n = 1 shl MAP_ZOOM
        val xFloat = (lon + 180.0) / 360.0 * n
        val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        val yFloat = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        val tileX = xFloat.toInt().coerceIn(0, n - 1)
        val tileY = yFloat.toInt().coerceIn(0, n - 1)
        val pinFracX = (xFloat - tileX).toFloat().coerceIn(0.06f, 0.94f)
        val pinFracY = (yFloat - tileY).toFloat().coerceIn(0.06f, 0.94f)
        val cacheKey = "$MAP_ZOOM/$tileX/$tileY-${"%.3f".format(Locale.US, pinFracX)}-${"%.3f".format(Locale.US, pinFracY)}"

        synchronized(mapTileCache) {
            mapTileCache[cacheKey]?.let { return it }
        }

        val urlStr = "https://tile.openstreetmap.org/$MAP_ZOOM/$tileX/$tileY.png"
        val raw = runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", "DaglogAndroid/1.0 (personal-transcript-app)")
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null

        val mutable = raw.copy(Bitmap.Config.ARGB_8888, true) ?: return raw
        val canvas = Canvas(mutable)
        val px = pinFracX * mutable.width
        val py = pinFracY * mutable.height

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.argb(72, 10, 132, 255)
            style = Paint.Style.FILL
        }
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.WHITE
            style = Paint.Style.FILL
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(10, 132, 255)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(px, py, 20f, haloPaint)
        canvas.drawCircle(px, py, 9.5f, ringPaint)
        canvas.drawCircle(px, py, 6.5f, dotPaint)

        // Crop a 2:1 band centered on the pin so the marker stays visible nicely inside landscape card
        val cropH = (mutable.width / 2).coerceAtMost(mutable.height)
        val top = (py - cropH / 2f).toInt().coerceIn(0, (mutable.height - cropH).coerceAtLeast(0))
        val cropped = runCatching {
            Bitmap.createBitmap(mutable, 0, top, mutable.width, cropH)
        }.getOrDefault(mutable)

        synchronized(mapTileCache) {
            if (mapTileCache.size >= 24) {
                val eldest = mapTileCache.entries.firstOrNull()?.key
                if (eldest != null) mapTileCache.remove(eldest)
            }
            mapTileCache[cacheKey] = cropped
        }
        return cropped
    }
}
