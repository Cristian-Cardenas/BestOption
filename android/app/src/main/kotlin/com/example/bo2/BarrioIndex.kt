package com.example.bo2

import android.content.Context
import android.util.Log
import kotlin.math.abs

/**
 * Índice offline de barrios de Cali.
 *
 * Fuente: capa de nomenclatura de Cali (300.000 direcciones) cruzada espacialmente
 * contra los polígonos de barrios de Cali (337 barrios). Se empaqueta como asset.
 *
 * Formato del asset:
 *   B|barrio|comuna
 *   P|via|cruce|barrio|comuna
 *   O|via|cruce|placa|barrio|comuna
 *   V|via|barrio|comuna|conteo
 *
 * P = resultado mayoritario para una esquina (vía + cruce).
 * O = excepciones por placa cuando una esquina cambia de barrio.
 * V = barrios observados sobre una vía, para direcciones sin cruce en el índice.
 */
class BarrioIndex private constructor() {
    data class Entry(val barrio: String, val comuna: String)

    private data class NameEntry(val key: String, val entry: Entry)

    private val pairs = HashMap<String, Entry>(24000)
    private val overrides = HashMap<String, Entry>(8000)
    private val names = ArrayList<NameEntry>()
    private val viaCrosses = HashMap<String, MutableList<String>>(6000)
    private val viaStats = HashMap<String, MutableList<Pair<Entry, Int>>>(6000)
    private val zonedNames = HashMap<String, String>(256)
    private val comunaZones = HashMap<String, String>(32)
    private val comunaBarrios = HashMap<String, List<String>>(32)
    private val aliasEntries = HashMap<String, Entry>(64)

    constructor(context: Context) : this() {
        try {
            context.assets.open("cali_barrios_index.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                load(lines)
            }
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo cargar el índice de barrios", e)
        }
        // Índice complementario opcional: nombre de barrio -> zona. Si falta, los
        // overlay solo muestran el barrio (no se inventa una zona).
        try {
            context.assets.open("cali_zonas_index.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                loadZones(lines)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Sin índice de zonas (cali_zonas_index.txt): no se mostrará la zona.", e)
        }
        // Índice complementario opcional: 2 barrios principales por comuna, para
        // mostrar "por dónde es" cuando la dirección es un negocio sin barrio.
        try {
            context.assets.open("cali_comunas_index.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                loadComunas(lines)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Sin índice de comunas (cali_comunas_index.txt): no se sugerirán barrios.", e)
        }
        generateAliases()
    }

    /** Constructor para pruebas unitarias, sin Android. */
    internal constructor(lines: Sequence<String>, zones: Sequence<String> = emptySequence()) : this() {
        load(lines)
        loadZones(zones)
        generateAliases()
    }

    /**
     * Constructor para pruebas unitarias con los tres índices.
     */
    internal constructor(
        lines: Sequence<String>,
        zones: Sequence<String>,
        comunas: Sequence<String>
    ) : this() {
        load(lines)
        loadZones(zones)
        loadComunas(comunas)
        generateAliases()
    }

    private fun load(lines: Sequence<String>) {
        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('|')
            when (p[0]) {
                "B" -> if (p.size >= 3) {
                    addName(p[1], p[2])
                }
                "P" -> if (p.size >= 5) {
                    val entry = Entry(p[3], p[4])
                    pairs[p[1] + "|" + p[2]] = entry
                    viaCrosses.getOrPut(p[1]) { ArrayList() }.add(p[2])
                }
                "O" -> if (p.size >= 6) {
                    overrides[p[1] + "|" + p[2] + "|" + p[3]] = Entry(p[4], p[5])
                }
                "V" -> if (p.size >= 5) {
                    val count = p[4].toIntOrNull() ?: 1
                    viaStats.getOrPut(p[1]) { ArrayList() }.add(Entry(p[2], p[3]) to count)
                }
            }
        }
        Log.i(
            TAG,
            "BarrioIndex: ${pairs.size} esquinas, ${overrides.size} placas, " +
                "${names.size} barrios, ${viaStats.size} vías"
        )
    }

    /** Zona de un barrio del índice (Norte, Sur, Oriente, Occidente, Centro histórico, Centro geográfico), o null. */
    fun zonaOf(barrio: String): String? = zonedNames[AddressParser.normalize(barrio)]

    /** Zona de una comuna del índice (usada cuando no hay barrio resuelto), o null. */
    fun zonaOfComuna(comuna: String): String? =
        comunaZones[comuna.trim().toIntOrNull()?.toString()?.padStart(2, '0') ?: comuna.trim()]

    /** Barrios principales de una comuna (para mostrar "por dónde es" sin barrio), o lista vacía. */
    fun barriosOfComuna(comuna: String): List<String> =
        comunaBarrios[comuna.trim().toIntOrNull()?.toString()?.padStart(2, '0') ?: comuna.trim()] ?: emptyList()

    /**
     * Genera alias para barrios con sufijo numérico/romano cuando todos tienen la misma comuna.
     * Ej: "Petecuy I/II/III" (Comuna 06) -> alias "Petecuy" (Comuna 06).
     * También registra la zona del alias si el barrio original la tiene.
     */
    private fun generateAliases() {
        val byPrefix = HashMap<String, MutableList<Entry>>()
        for (name in names) {
            val prefix = name.key.replace(Regex("""\s+(I|II|III|IV|V|\d+[A-Z]?)$"""), "").trim()
            if (prefix != name.key && prefix.length >= MIN_NAME_LENGTH) {
                byPrefix.getOrPut(prefix) { ArrayList() }.add(name.entry)
            }
        }
        for ((prefix, entries) in byPrefix) {
            val comunas = entries.map { it.comuna }.distinct()
            if (comunas.size == 1) {
                names.add(NameEntry(prefix, entries.first()))
                val zona = zonedNames[AddressParser.normalize(entries.first().barrio)]
                if (zona != null && zona.isNotEmpty()) zonedNames[prefix] = zona
            }
        }
        Log.i(TAG, "BarrioIndex alias: ${byPrefix.count { it.value.map { e -> e.comuna }.distinct().size == 1 }} generados")
    }

    private fun isOutsideCali(text: String): Boolean {
        val n = text.uppercase()
        return setOf("YUMBO", "PALMIRA", "JAMUNDI", "CANDELARIA", "FLORIDA", "SALENTO", "GUABINAS", "GUABIN", "HORMIGUERO").any { n.contains(it) }
    }

    private fun loadZones(lines: Sequence<String>) {
        for (line in lines) {
            val l = line.trim()
            if (l.isBlank() || l.startsWith("#")) continue
            val p = l.split('|')
            if (p.size < 3) continue
            val zona = p[2].trim()
            if (zona.isEmpty()) continue
            when (p[0]) {
                "Z" -> zonedNames[AddressParser.normalize(p[1])] = zona
                "C" -> {
                    val c = p[1].trim().toIntOrNull()?.toString()?.padStart(2, '0')
                    if (c != null) comunaZones[c] = zona
                }
            }
        }
        Log.i(TAG, "BarrioIndex zonas: ${zonedNames.size} barrios, ${comunaZones.size} comunas")
    }

    private fun loadComunas(lines: Sequence<String>) {
        for (line in lines) {
            val l = line.trim()
            if (l.isBlank() || l.startsWith("#")) continue
            val p = l.split('|')
            if (p[0] != "C" || p.size < 4) continue
            val c = p[1].trim().toIntOrNull()?.toString()?.padStart(2, '0') ?: continue
            val b1 = p[2].trim()
            val b2 = p[3].trim()
            val list = listOf(b1, b2).filter { it.isNotEmpty() }
            if (list.isNotEmpty()) comunaBarrios[c] = list
        }
        Log.i(TAG, "BarrioIndex comunas: ${comunaBarrios.size} comunas con barrios sugeridos")
    }

    /** true si la línea parece una dirección o contiene un barrio conocido. */
    fun looksLikeAddress(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (PURE_COMUNA.matches(t)) return false
        if (ADDRESS_RE.containsMatchIn(t)) return true
        if (HASH_RE.containsMatchIn(t)) return true
        if (COMUNA_RE.containsMatchIn(t)) return true
        // El parser ya tolera artículos y errores de OCR ("Cra. la 12", "Cra. l 70").
        if (AddressParser.parse(t) != null) return true
        return findName(t) != null
    }

    /** Resuelve una dirección OCR a barrio/comuna, o null si no hay coincidencia o es de un municipio vecino. */
    fun resolve(raw: String): Entry? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // Si la dirección es de un municipio vecino o barrio de municipio vecino, no resolver.
        if (isOutsideCali(text)) return null
        val p = AddressParser.parse(text)
        if (p != null) {
            resolveVia(p, text)?.let { return it }
            // Sin dirección al final, el índice sí suele tener la vía ("CALLE 72F NORTE" -> "CALLE 72F").
            var alt: String? = AddressParser.viaWithoutTrailingDirection(p.via)
            while (alt != null) {
                resolveVia(p.copy(via = alt), text)?.let { return it }
                alt = AddressParser.viaWithoutTrailingDirection(alt)
            }
            // El índice puede no tener la vía con su letra pegada: "CARRERA 37A" -> "CARRERA 37".
            AddressParser.viaWithoutLetterSuffix(p.via)?.let { v ->
                resolveVia(p.copy(via = v), text)?.let { return it }
            }
        }
        return findName(text)?.entry
    }

    private fun resolveVia(p: AddressParser.Parsed, raw: String): Entry? {
        if (p.plate != null) {
            overrides[p.via + "|" + p.cross + "|" + p.plate]?.takeUnless { isGenericEntry(it) }?.let { return it }
        }
        if (p.cross != null) {
            pairs[p.via + "|" + p.cross]?.takeUnless { isGenericEntry(it) }?.let { return it }
            nearestCross(p)?.takeUnless { isGenericEntry(it) }?.let { return it }
        }
        return viaFallback(p, raw)
    }

    private fun isGenericEntry(entry: Entry): Boolean =
        AddressParser.normalize(entry.barrio) in GENERIC_NAMES

    private fun nearestCross(p: AddressParser.Parsed): Entry? {
        val want = AddressParser.numericPrefix(p.cross ?: return null) ?: return null
        var bestCross: String? = null
        var bestDist = Double.MAX_VALUE
        for (cross in viaCrosses[p.via] ?: return null) {
            val v = AddressParser.numericPrefix(cross) ?: continue
            val d = abs(v - want)
            if (d < bestDist) {
                bestDist = d
                bestCross = cross
            }
        }
        if (bestCross == null || bestDist > MAX_NEAREST_CROSS) return null
        return pairs[p.via + "|" + bestCross]
    }

    /**
     * Cuando la vía existe pero el cruce no está indexado (por ejemplo, una
     * dirección de Calle 49 Norte con Carrera 8 Norte), se usa el barrio
     * mayoritario de esa vía. Solo se acepta si la comuna del texto coincide,
     * para no asignar un barrio equivocado.
     */
    private fun viaFallback(p: AddressParser.Parsed, raw: String): Entry? {
        val stats = viaStats[p.via] ?: return null
        val comuna = AddressParser.comunaHint(raw)
        val filtered = if (comuna != null) stats.filter { it.first.comuna == comuna } else stats
        if (filtered.isEmpty()) return null
        // Sin comuna, solo es seguro si toda la vía pertenece a un único barrio.
        if (comuna == null && filtered.map { it.first.barrio }.distinct().size > 1) return null
        val top = filtered.maxOf { it.second }
        val best = filtered.filter { it.second == top }
        // Si hay empate entre barrios, no se inventa una respuesta.
        if (best.map { it.first.barrio }.distinct().size > 1) return null
        val winner = best.first().first
        // Un barrio genérico ("Urbanización", etc.) no es información útil.
        if (AddressParser.normalize(winner.barrio) in GENERIC_NAMES) return null
        return winner
    }

    private fun findName(text: String): NameEntry? {
        val n = AddressParser.normalize(text)
        if (n.isEmpty()) return null
        var best: NameEntry? = null
        var bestAt = Int.MAX_VALUE
        for (name in names) {
            if (name.key.length < MIN_NAME_LENGTH) continue
            if (name.key in GENERIC_NAMES) continue // "Urbanización" suelto no es un barrio.
            var from = 0
            while (true) {
                val at = n.indexOf(name.key, from)
                if (at < 0) break
                if (isWordBoundary(n, at, name.key.length) && at < bestAt) {
                    best = name
                    bestAt = at
                }
                from = at + 1
            }
        }
        return best
    }

    // Agrega el nombre completo y un alias sin prefijos ("Urbanización Ciudad Jardín" → "Ciudad Jardín").
    private fun addName(display: String, comuna: String) {
        val entry = Entry(display, comuna)
        names.add(NameEntry(AddressParser.normalize(display), entry))
        val cleaned = display.replace(PREFIX, " ").replace(SPACES, " ").trim()
        if (cleaned != display && cleaned.length >= MIN_NAME_LENGTH) {
            names.add(NameEntry(AddressParser.normalize(cleaned), entry))
        }
    }

    private fun isWordBoundary(s: String, at: Int, len: Int): Boolean {
        val before = if (at > 0) s[at - 1] else ' '
        val after = if (at + len < s.length) s[at + len] else ' '
        return !before.isLetterOrDigit() && !after.isLetterOrDigit()
    }

    companion object {
        private const val TAG = "BO2Barrio"
        private const val MIN_NAME_LENGTH = 4
        private const val MAX_NEAREST_CROSS = 12.0

        // Nombres de barrio genéricos en el asset: no son información útil y solo
        // confunden al overlay (una entrada llamada literalmente "Urbanización").
        private val GENERIC_NAMES = setOf("URBANIZACION", "SECTOR", "BARRIO")

        private val ADDRESS_RE = Regex("""(?i)\b(calle|carrera|avenida|diagonal|transversal|autopista|cl|ci|c1|cra|kr|av|dg|tv)\b\.?\s*\d""")
        private val HASH_RE = Regex("""#\s*\d""")
        private val COMUNA_RE = Regex("""(?i)\bcomuna\s*\d{1,2}""")
        private val PURE_COMUNA = Regex("""(?i)^comuna\s*\d{1,2}$""")
        private val PREFIX = Regex("""(?i)\b(urbanización|urbanizacion|sector|barrio|ciudadela|unidad residencial|urb\.?)\b""")
        private val SPACES = Regex("""\s+""")
    }
}
