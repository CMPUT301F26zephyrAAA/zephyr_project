package com.example.zephyrcampsites

/**
 * Shared identity and display name for stored app records.
 * Feature models load and persist these records.
 *
 * @property id Document identifier.
 */
open class DataHolder(open val id: String) {
    open val name: String = ""
}