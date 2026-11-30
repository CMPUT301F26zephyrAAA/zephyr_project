// Generates the promotional QR code attached to each campsite.
package com.example.zephyrcampsites

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import qrcode.QRCode
import qrcode.color.Colors

/**
 * Generates promotional QR codes for campsite details.
 */
class QRCodeHandler {
    /**
     * Generates a QR code that, when scanned, opens the intended page.
     *
     * @param type The type of detail page to lead to. Campsite codes use "campsite".
     * @param id The id of the entry to open of set type.
     */
    fun qRGenerate(type: String, id: Int) : ImageBitmap {
        val targetQRCode = QRCode.ofRoundedSquares().withBackgroundColor(Colors.WHITE).build("$type://$id")
        val pngBytes = targetQRCode.render().nativeImage() as Bitmap
        val image = pngBytes.asImageBitmap()
        return image
    }

}
