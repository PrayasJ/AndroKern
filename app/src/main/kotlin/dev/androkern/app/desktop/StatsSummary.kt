package dev.androkern.app.desktop

/** Turns the compositor's stats JSON into a short human line such as "60 fps · 2 windows". */
object StatsSummary {
    private fun num(json: String, key: String): Double? =
        Regex("\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(json)?.groupValues?.get(1)?.toDoubleOrNull()

    fun summary(json: String): String {
        if (json.isBlank()) return ""
        val parts = ArrayList<String>(2)
        num(json, "fps")?.let { if (it >= 1) parts += "${Math.round(it)} fps" }
        num(json, "windows")?.toInt()?.let { parts += if (it == 1) "1 window" else "$it windows" }
        return parts.joinToString(" · ")
    }
}
