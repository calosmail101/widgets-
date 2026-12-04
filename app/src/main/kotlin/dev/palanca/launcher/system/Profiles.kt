package dev.palanca.launcher.system

import android.os.Handler
import android.os.Looper
import dev.palanca.launcher.Env
import dev.palanca.launcher.data.Profile
import java.util.concurrent.Executors

/**
 * Perfiles por juego. El servicio del puntero avisa de cada app que pasa a primer plano (también las
 * que se abren desde Cocoon u otro frontend). Si la app tiene perfil, se guardan los ajustes de la
 * consola, se aplica el perfil y, al volver a Heaven o a una app sin perfil, se restauran.
 *
 * También vigila la temperatura mientras se juega y avisa una vez si la consola se calienta.
 */
object Profiles {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** App con el perfil aplicado ahora mismo, y los ajustes que había antes de aplicarlo. */
    private var active: String? = null
    private var saved: Profile? = null
    /** App en primer plano (sin contar las capas pasajeras de [TRANSIENT]): el juego, para el panel rápido. */
    var current: String? = null
        private set

    /** Paquetes que aparecen encima de un juego sin que se salga de él: no cuentan como cambio de app. */
    private val TRANSIENT = setOf(
        "com.android.systemui", "android", "com.rp.gameassistant", "com.google.android.inputmethod.latin",
        "com.android.permissioncontroller", "com.rp.mapping",
    )

    fun onForeground(pkg: String) {
        if (pkg in TRANSIENT || pkg == current) return
        current = pkg
        runCatching { Playtime.onForeground(pkg) }
        val ownLauncher = pkg == Env.ctx.packageName
        val profile = if (ownLauncher) null else Env.cfg.value.profiles[pkg]?.takeIf { !it.isEmpty() }
        when {
            profile != null && active != pkg -> {
                if (saved == null) saved = snapshot()
                active = pkg
                if (!asleep) io.execute { apply(profile) }
            }
            profile == null && active != null -> restore()
        }
        // Heaven FG: el multiplicador del perfil de este juego, o el del driver (propiedad vacía) en los demás.
        val fg = profile?.fg
        io.execute { FrameGen.set(fg) }
        if (!ownLauncher) startHeatWatch() else stopHeatWatch()
    }

    private fun snapshot() = Profile(
        performance = DeviceModes.performance().takeIf { it >= 0 },
        fan = DeviceModes.fan().takeIf { it >= 0 },
        fanSpeed = DeviceModes.fanSpeed(),
        hz = DeviceModes.refresh().takeIf { it > 0 },
    )

    /** El panel rápido cambió el FG del juego en marcha: se guarda en su perfil para la próxima vez. */
    fun saveFrameGen(pkg: String, mult: Int) = Env.cfg.update { c ->
        val p = (c.profiles[pkg] ?: Profile()).copy(fg = mult.takeIf { it != FrameGen.DEFAULT })
        c.copy(profiles = if (p.isEmpty()) c.profiles - pkg else c.profiles + (pkg to p))
    }

    private fun apply(p: Profile) {
        p.performance?.let { DeviceModes.setPerformance(it) }
        p.fan?.let { DeviceModes.setFan(it) }
        if (p.fan == 6) p.fanSpeed?.let { DeviceModes.setFanSpeed(it) }
        p.hz?.let { DeviceModes.setRefresh(it) }
    }

    /**
     * Pantalla apagada: la consola no necesita el rendimiento ni el ventilador del juego mientras duerme.
     * Se ponen los ajustes de antes del perfil (sin olvidar el perfil) y se para el aviso de temperatura.
     */
    private var asleep = false

    fun sleep() {
        if (asleep) return
        asleep = true
        stopHeatWatch()
        val back = saved
        if (active != null && back != null) io.execute { apply(back) }
    }

    /** Pantalla encendida: si el juego del perfil sigue delante, se vuelve a aplicar. */
    fun wake() {
        if (!asleep) return
        asleep = false
        val pkg = current ?: return
        if (pkg == Env.ctx.packageName) return
        val p = active?.takeIf { it == pkg }?.let { Env.cfg.value.profiles[it] }?.takeIf { !it.isEmpty() }
        if (p != null) io.execute { apply(p) }
        startHeatWatch()
    }

    private fun restore() {
        val back = saved
        active = null; saved = null
        if (back != null) io.execute { apply(back) }
    }

    // ---- Aviso de temperatura ----

    /** Modos flojos: Quiet (AYN) y Smart. */
    private val QUIET_FAN = setOf(1, 4)
    private const val HEAT_C = 45f
    private const val CHECK_MS = 30_000L
    private const val QUIET_MS = 10 * 60_000L
    private var watching = false
    private var lastAlert = 0L

    private val heatCheck = object : Runnable {
        override fun run() {
            if (!watching) return
            io.execute {
                val reading = Telemetry.snapshot(listOf(Metric.BAT_TEMP))[Metric.BAT_TEMP]
                val celsius = reading?.value?.toFloatOrNull()
                val now = System.currentTimeMillis()
                // Solo avisa si el ventilador no está ya fuerte (Sport o Personalizado) y no avisó hace poco.
                if (celsius != null && celsius >= HEAT_C && DeviceModes.fan() in QUIET_FAN && now - lastAlert > QUIET_MS && Env.cfg.value.heatAlert) {
                    lastAlert = now
                    main.post { Actions.toast("La consola está a ${celsius.toInt()} °C. Sube el ventilador a Sport en CNTRL › BOOST") }
                }
            }
            main.postDelayed(this, CHECK_MS)
        }
    }

    private fun startHeatWatch() {
        if (watching) return
        watching = true
        main.postDelayed(heatCheck, CHECK_MS)
    }

    private fun stopHeatWatch() {
        watching = false
        main.removeCallbacks(heatCheck)
    }
}
