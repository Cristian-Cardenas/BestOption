package com.example.bo2

/** Cálculos de tarifa compartidos por el overlay y las pruebas. */
internal object RateCalculator {
    /**
     * COP por kilómetro del viaje. Se usa solo la distancia del trayecto
     * (no la distancia de recogida).
     */
    fun perKm(price: Double, tripKm: Double?): Double? =
        if (tripKm != null && tripKm > 0.0 && price > 0.0) price / tripKm else null

    /** menor al mínimo = MALO · entre mínimo y máximo = REGULAR · mayor al máximo = BUENO */
    fun classify(rate: Double, minNormal: Double, maxNormal: Double): String = when {
        rate > maxNormal -> "BUENO"
        rate < minNormal -> "MALO"
        else -> "REGULAR"
    }

    /**
     * Heurística anti-OCR: una recogida larga con un viaje muy corto (típicamente
     * un tramo mal OCRado) invalida la oferta.
     */
    fun unreasonablePickup(firstKm: Double?, tripKm: Double?): Boolean {
        if (firstKm == null || tripKm == null) return false
        return firstKm >= 10.0 && firstKm > tripKm * 3.0
    }

    /**
     * Corrige una distancia donde el OCR perdió un dígito (ej. "11,5 km" leído
     * como "1,5 km"). Si la velocidad implícita es absurda para un carro, se
     * prueba reponer un "1" delante de la parte entera y se acepta solo si la
     * velocidad resultante es plausible para la ciudad.
     */
    fun repairDistance(km: Double, minutes: Double): Double {
        if (km <= 0.0 || minutes <= 0.0) return km
        val speed = km / (minutes / 60.0)
        if (speed >= MIN_PLAUSIBLE_KMH) return km
        for (extra in listOf(10.0, 100.0)) {
            val candidate = km + extra
            val candidateSpeed = candidate / (minutes / 60.0)
            if (candidateSpeed in MIN_REPAIRED_KMH..MAX_PLAUSIBLE_KMH) return candidate
        }
        return km
    }

    private const val MIN_PLAUSIBLE_KMH = 7.0
    private const val MIN_REPAIRED_KMH = 10.0
    private const val MAX_PLAUSIBLE_KMH = 80.0
}
