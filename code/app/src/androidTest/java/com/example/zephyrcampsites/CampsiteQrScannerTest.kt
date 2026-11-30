// Exercises scanner UI with decoded frames supplied at the camera boundary.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CampsiteQrScannerTest {
    @get:Rule
    val compose = createComposeRule()

    // AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
    @Test
    fun generatedPromotionalCodeDecodesToTheOriginalCampsiteId() {
        val id = 123456
        val bitmap = QRCodeHandler().qRGenerate("campsite", id).asAndroidBitmap()
        val file = java.io.ByteArrayOutputStream()
        assertEquals(true, writeQrExport({ file }) { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) })
        val bytes = file.toByteArray()
        val saved = checkNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        BarcodeScanning.getClient().use { reader ->
            val codes = Tasks.await(reader.process(InputImage.fromBitmap(saved, 0)), 20, TimeUnit.SECONDS)
            assertEquals(id, scannedCampsiteId(checkNotNull(codes.single().rawValue)))
        }
    }

    @Test
    fun deniedCameraShowsAnExplanationAndOffersPermissionAgain() {
        var requests = 0
        compose.setContent {
            ZephyrCampsitesTheme(accessibilityMode = true) {
                CampsiteQrScannerContent(
                    granted = false,
                    onRequestPermission = { requests++ },
                    campsiteExists = { error("No lookup without a scan.") },
                    onOpenCampsite = { error("No navigation without a scan.") },
                    onBack = {},
                    camera = { error("Camera must stay off without permission.") }
                )
            }
        }
        compose.onNodeWithText("Camera access is needed", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow camera access").performClick()
        compose.runOnIdle { assertEquals(1, requests) }
    }

    @Test
    fun acceptsOnlyExistingCampsiteCodesAndAllowsRetry() {
        val opened = mutableListOf<Int>()
        val checked = mutableListOf<Int>()
        compose.setContent {
            ZephyrCampsitesTheme {
                CampsiteQrScannerContent(
                    granted = true,
                    onRequestPermission = {},
                    campsiteExists = { id ->
                        checked.add(id)
                        id == 42
                    },
                    onOpenCampsite = { id -> opened.add(id) },
                    onBack = {},
                    camera = { scan ->
                        Column {
                            Button(onClick = { scan("lottery://42") }) { Text("Unsupported frame") }
                            Button(onClick = { scan("campsite://15") }) { Text("Deleted campsite frame") }
                            Button(onClick = {
                                scan("campsite://42")
                                scan("campsite://42")
                            }) { Text("Valid campsite frame") }
                        }
                    }
                )
            }
        }
        compose.onNodeWithText("Unsupported frame").performClick()
        compose.onNodeWithText("Invalid or unsupported campsite QR code.").assertIsDisplayed()
        compose.onNodeWithText("Scan again").performClick()
        compose.onNodeWithText("Deleted campsite frame").performClick()
        compose.onNodeWithText("Campsite no longer available").assertIsDisplayed()
        compose.onNodeWithText("Scan again").performClick()
        compose.onNodeWithText("Valid campsite frame").performClick()
        compose.runOnIdle {
            assertEquals(listOf(15, 42), checked)
            assertEquals(listOf(42), opened)
        }
    }
}
