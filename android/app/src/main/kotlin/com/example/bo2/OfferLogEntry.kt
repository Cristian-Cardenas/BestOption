package com.example.bo2

/**
 * Una oferta detectada en pantalla por el overlay.
 *
 * Se persiste offline (archivo local del dispositivo) para poder revisar después
 * errores de OCR o barrios que no se resolvieron en el índice.
 */
data class OfferLogEntry(
    val ts: Long,
    val price: Double,
    val kmSum: Double,
    val tripKm: Double?,
    val minSum: Double,
    val firstKm: Double?,
    val prox: String?,
    val rate: Double?,
    val verdict: String?,
    val stops: Int?,
    val stopsNoun: String?,
    val pickupRaw: String?,
    val pickupBarrio: String?,
    val pickupComuna: String?,
    val destRaw: String?,
    val destBarrio: String?,
    val destComuna: String?,
    val displayedRate: Double?
)