// Handles Android permission requests and document-picker results.
package com.example.zephyrcampsites

import android.app.Activity
import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.location.Location
import android.widget.Toast
import java.io.IOException
import java.io.OutputStream
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Class with any handlers for permissions.
 */
class PermissionHandlers {
    /**
     * Requests a current fix after precise or approximate location access is granted.
     *
     * @param locationClient Location Provider Client to utilize to ask for location
     * @param filters Active browse filters, also checked when permission or location returns.
     * @param onDenied Called when the user declines both permissions.
     * @param locationSet Receives the fix, or null if the provider cannot supply one.
     */
    @SuppressLint("MissingPermission")
    @Composable
    fun locationHandler(
        locationClient: FusedLocationProviderClient,
        filters: UserFilter,
        onDenied: () -> Unit,
        locationSet: (Location?) -> Unit
    ) : ManagedActivityResultLauncher<Array<String>, Map<String, @JvmSuppressWildcards Boolean>> {
        // AI Citation [AI-27-Bhav]. Cancel outdated fixes on reset, retry or navigation.
        // See Bhav's entry in the team AI Documentation.
        var request by remember { mutableStateOf<CancellationTokenSource?>(null) }
        if (filters.hasDistanceLimit) {
            DisposableEffect(filters) {
                onDispose { request?.cancel() }
            }
        }
        return rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { isGranted ->
            val fineLocationCheck = isGranted[Manifest.permission.ACCESS_FINE_LOCATION]
            val coarseLocationCheck = isGranted[Manifest.permission.ACCESS_COARSE_LOCATION]
            if (filters.hasDistanceLimit) {
                request?.cancel()
                if (fineLocationCheck == true || coarseLocationCheck == true) {
                    val current = CancellationTokenSource()
                    request = current
                    try {
                        locationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, current.token)
                            .addOnCompleteListener { task ->
                                if (!current.token.isCancellationRequested && filters.hasDistanceLimit) {
                                    locationSet(if (task.isSuccessful) task.result else null)
                                }
                            }
                    } catch (_: SecurityException) {
                        onDenied()
                    }
                } else {
                    onDenied()
                }
            }
        }
    }

    /**
     * Handler/launcher to handle saving image files.
     * The launcher is able to open dialog to save files.
     *
     * @param saveTarget Image to save to client device.
     * @return Type ManagedActivityResultLauncher, not meant to be used directly, instead to call .launch on and open the file location picker.
     */
    @Composable
    fun imageSaveHandler (
        saveTarget : ImageBitmap
    ) : ManagedActivityResultLauncher<Intent, ActivityResult> {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        return rememberLauncherForActivityResult( // Launcher to save QR code (Opens destination picker)
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val uri = result.data?.data
            if (result.resultCode == Activity.RESULT_OK && uri != null) {
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        writeQrExport({ context.contentResolver.openOutputStream(uri) }) { stream ->
                            saveTarget.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, stream)
                        }
                    }
                    val message = if (saved) "QR code saved." else "Unable to save the QR code."
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

// AI Citation [AI-22-Bhav]. See the team AI Documentation.
/** Closes the chosen document on success and failure, including a rejected or unavailable provider. */
internal fun writeQrExport(open: () -> OutputStream?, encode: (OutputStream) -> Boolean): Boolean {
    return try {
        open()?.use(encode) ?: false
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
