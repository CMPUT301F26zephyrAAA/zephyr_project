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
    fun qRGenerate(type: String, id: Int): ImageBitmap {
        // AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
        val moduleSize = 12
        val code = QRCode.ofSquares().withSize(moduleSize).withMargin(4 * moduleSize)
            .withInnerSpacing(0).withColor(Colors.BLACK).withBackgroundColor(Colors.WHITE)
            .build("$type://$id")
        return (code.render().nativeImage() as Bitmap).asImageBitmap()
    }

}
