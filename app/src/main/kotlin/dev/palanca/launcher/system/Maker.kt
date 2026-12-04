package dev.palanca.launcher.system

import android.os.Build

/**
 * Fabricante de la consola. Retroid y AYN comparten PServer y casi todas las claves de ajustes, así que
 * Heaven decide por las claves que existen; el fabricante solo cambia nombres y qué modos se ofrecen.
 */
enum class Maker {
    RETROID, AYN, OTHER;

    /** Nombre de la disposición de botones que no es Xbox (flip_button_layout = 0). */
    val nativePad: String get() = if (this == AYN) "Odin" else "Retro"

    /**
     * Modos de ventilador que se ofrecen. AYN tiene además Quiet (1). Personalizado (6) depende de «fan_speed»:
     * en la Odin 3 no está confirmado, así que solo aparece si la consola tiene esa clave.
     * Apagado (0) no se ofrece a propósito: dejaría la consola sin refrigeración.
     */
    fun fanModes(hasSpeed: Boolean): List<Pair<Int, String>> = buildList {
        if (this@Maker == AYN) add(1 to "Quiet")
        add(4 to "Smart")
        add(5 to "Sport")
        if (this@Maker != AYN || hasSpeed) add(6 to "Personalizado")
    }

    companion object {
        /** Función pura para poder probarla. */
        fun of(vararg ids: String?): Maker {
            val s = ids.filterNotNull().joinToString(" ").lowercase()
            return when {
                "retroid" in s -> RETROID
                Regex("(^|[^a-z])(ayn|odin[0-9]*|thor)([^a-z0-9]|$)").containsMatchIn(s) -> AYN
                else -> OTHER
            }
        }

        val current: Maker by lazy { of(Build.MANUFACTURER, Build.BRAND, Build.MODEL, Build.PRODUCT, Build.DEVICE) }
    }
}
