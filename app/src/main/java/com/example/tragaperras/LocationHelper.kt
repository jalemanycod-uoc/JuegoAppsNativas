package com.example.tragaperras

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

// Helper para gestionar la obtención de la ubicación con FusedLocationProviderClient y fallback a LocationManager nativo
class LocationHelper(private val context: Context) {

    companion object {
        // Guarda en caché la última ubicación válida recibida
        var lastKnownLatitude: Double? = null
            internal set
        var lastKnownLongitude: Double? = null
            internal set
    }

    var lastKnownLatitude: Double?
        get() = Companion.lastKnownLatitude
        internal set(value) {
            Companion.lastKnownLatitude = value
        }

    var lastKnownLongitude: Double?
        get() = Companion.lastKnownLongitude
        internal set(value) {
            Companion.lastKnownLongitude = value
        }

    private val fusedLocationClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)

    // Obtiene la ubicación actual consultando primero LocationManager síncronamente,
    // y en caso de null recurre en paralelo a LocationManager y FusedLocationProviderClient.
    fun getCurrentLocation(onLocationResult: (Double?, Double?) -> Unit) {
        val hasFineLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val hasCoarseLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFineLocation && !hasCoarseLocation) {
            onLocationResult(null, null)
            return
        }

        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

        // 1. Consulta PRIMERO locationManager.getLastKnownLocation de forma síncrona e inmediata
        var syncLocation: Location? = null
        if (locationManager != null) {
            if (hasFineLocation) {
                try {
                    syncLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                } catch (_: Exception) {}
            }

            if (syncLocation == null) {
                try {
                    syncLocation = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                } catch (_: Exception) {}
            }
        }

        // Si devuelve ubicación (ej. panel de emulador), se guarda y se llama al instante
        if (syncLocation != null) {
            saveLocationAndReturn(syncLocation, onLocationResult)
            return
        }

        // 2. Solo si ambos son null, llama a fallbackToLocationManager y a fusedLocationClient en paralelo
        val lock = Any()
        var completedCount = 0
        var delivered = false

        val handleSuccess: (Location) -> Unit = { loc ->
            synchronized(lock) {
                if (!delivered) {
                    delivered = true
                    saveLocationAndReturn(loc, onLocationResult)
                }
            }
        }

        val handleDone: () -> Unit = {
            synchronized(lock) {
                completedCount++
                if (!delivered && completedCount >= 2) {
                    delivered = true
                    onLocationResult(Companion.lastKnownLatitude, Companion.lastKnownLongitude)
                }
            }
        }

        // Tarea 1: Fallback LocationManager (actualización única / getCurrentLocation)
        fallbackToLocationManager(hasFineLocation, hasCoarseLocation) { lat, lng ->
            synchronized(lock) {
                if (!delivered) {
                    if (lat != null && lng != null) {
                        delivered = true
                        onLocationResult(lat, lng)
                    } else {
                        handleDone()
                    }
                }
            }
        }

        // Tarea 2: FusedLocationProviderClient
        try {
            val cancellationTokenSource = CancellationTokenSource()
            fusedLocationClient.getCurrentLocation(
                Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                cancellationTokenSource.token
            ).addOnSuccessListener { location: Location? ->
                if (location != null) {
                    handleSuccess(location)
                } else {
                    try {
                        fusedLocationClient.lastLocation.addOnSuccessListener { lastLoc: Location? ->
                            if (lastLoc != null) {
                                handleSuccess(lastLoc)
                            } else {
                                handleDone()
                            }
                        }.addOnFailureListener {
                            handleDone()
                        }
                    } catch (_: SecurityException) {
                        handleDone()
                    }
                }
            }.addOnFailureListener {
                try {
                    fusedLocationClient.lastLocation.addOnSuccessListener { lastLoc: Location? ->
                        if (lastLoc != null) {
                            handleSuccess(lastLoc)
                        } else {
                            handleDone()
                        }
                    }.addOnFailureListener {
                        handleDone()
                    }
                } catch (_: SecurityException) {
                    handleDone()
                }
            }
        } catch (_: SecurityException) {
            handleDone()
        }
    }

    private fun saveLocationAndReturn(location: Location, onLocationResult: (Double?, Double?) -> Unit) {
        Companion.lastKnownLatitude = location.latitude
        Companion.lastKnownLongitude = location.longitude
        onLocationResult(location.latitude, location.longitude)
    }

    // Fallback al LocationManager nativo del sistema (ideal para emuladores y dispositivos sin Google Play Services)
    private fun fallbackToLocationManager(
        hasFineLocation: Boolean,
        hasCoarseLocation: Boolean,
        onLocationResult: (Double?, Double?) -> Unit
    ) {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (locationManager == null) {
            onLocationResult(null, null)
            return
        }

        try {
            var lastLocation: Location? = null

            // Consulta LocationManager.GPS_PROVIDER y LocationManager.NETWORK_PROVIDER
            if (hasFineLocation) {
                try {
                    lastLocation = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                } catch (_: Exception) {}
            }

            if (lastLocation == null && (hasFineLocation || hasCoarseLocation)) {
                try {
                    lastLocation = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                } catch (_: Exception) {}
            }

            if (lastLocation != null) {
                saveLocationAndReturn(lastLocation, onLocationResult)
                return
            }

            // Si ambos son null, solicitar una única actualización
            val provider = when {
                hasFineLocation && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                (hasFineLocation || hasCoarseLocation) && locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                hasFineLocation -> LocationManager.GPS_PROVIDER
                else -> LocationManager.NETWORK_PROVIDER
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val executor = ContextCompat.getMainExecutor(context)
                locationManager.getCurrentLocation(
                    provider,
                    null,
                    executor
                ) { location: Location? ->
                    if (location != null) {
                        saveLocationAndReturn(location, onLocationResult)
                    } else if (provider != LocationManager.NETWORK_PROVIDER && (hasFineLocation || hasCoarseLocation)) {
                        try {
                            locationManager.getCurrentLocation(
                                LocationManager.NETWORK_PROVIDER,
                                null,
                                executor
                            ) { netLocation: Location? ->
                                if (netLocation != null) {
                                    saveLocationAndReturn(netLocation, onLocationResult)
                                } else {
                                    onLocationResult(null, null)
                                }
                            }
                        } catch (_: Exception) {
                            onLocationResult(null, null)
                        }
                    } else {
                        onLocationResult(null, null)
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        try {
                            locationManager.removeUpdates(this)
                        } catch (_: Exception) {}
                        saveLocationAndReturn(location, onLocationResult)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                locationManager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
        } catch (_: SecurityException) {
            onLocationResult(null, null)
        } catch (_: Exception) {
            onLocationResult(null, null)
        }
    }
}
