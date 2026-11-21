package dev.palanca.launcher.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.palanca.launcher.Env
import dev.palanca.launcher.data.Files
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Qué pasa con la batería mientras la consola duerme.
 *
 * Al apagar la pantalla: se devuelven los modos de la consola (rendimiento, ventilador, Hz) a como
 * estaban antes del perfil del juego, se cierra la tira de estadísticas y se anota nivel y app delante.
 * A los 2 minutos de tiempo despierto se mira si la consola llegó a dormir: si no, se anota quién la
 * mantiene despierta (wakelocks y audio abierto). Al encenderla se anota cuánto gastó y, si fue
 * mucho, se avisa. Todo queda en Download/Heaven/bateria.txt.
 */
object Sleep {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var registered = false

    private var offAt = 0L          // elapsedRealtime al apagar
    private var offLevel = -1
    private var offApp: String? = null
    private var stayedAwake = false

    private const val CHECK_MS = 120_000L
    private const val MAX_LINES = 400

    fun register(ctx: Context) {
        if (registered) return
        registered = true
        val filter = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }
        ctx.applicationContext.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> onOff()
                    Intent.ACTION_SCREEN_ON -> onOn()
                }
            }
        }, filter)
    }

    private fun level(): Int = runCatching {
        Env.ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    }.getOrDefault(-1)

    /** Enchufada (cargue o no: con el cargador puesto el consumo dormida no cuenta). */
    private fun charging(): Boolean = runCatching {
        Env.ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }.getOrDefault(false)

    private fun onOff() {
        offAt = SystemClock.elapsedRealtime()
        offLevel = level()
        offApp = Profiles.current
        stayedAwake = false
        runCatching { Profiles.sleep() }
        runCatching { PointerService.instance?.onScreen(false) }
        log("apagada · ${offLevel}%${if (charging()) " (cargando)" else ""} · delante: ${offApp ?: "—"}")
        main.removeCallbacks(awakeCheck)
        // Handler cuenta tiempo despierto: si la consola duerme, esto se retrasa hasta que despierte.
        main.postDelayed(awakeCheck, CHECK_MS)
    }

    private val awakeCheck = Runnable {
        val elapsed = SystemClock.elapsedRealtime() - offAt
        if (elapsed > CHECK_MS + 30_000 || charging()) return@Runnable // durmió (o está cargando: no cuenta)
        stayedAwake = true
        io.execute {
            val locks = Privileged.output("dumpsys power | grep -A8 '^Wake Locks:' | grep WAKE_LOCK", 2500)
            val audio = Privileged.output("dumpsys audio | grep 'state:started' | grep -o 'u/pid:[0-9/]*.*usage=[A-Z_]*' | head -6", 2500)
            log("  sigue despierta a los 2 min. Wakelocks:\n${indent(locks)}\n  Audio abierto:\n${indent(audio)}")
        }
    }

    private fun indent(s: String?) = s?.trim()?.ifBlank { null }?.lines()?.joinToString("\n") { "    $it" } ?: "    (nada)"

    private fun onOn() {
        main.removeCallbacks(awakeCheck)
        runCatching { Profiles.wake() }
        runCatching { PointerService.instance?.onScreen(true) }
        if (offAt == 0L || offLevel < 0) return
        val now = level()
        val minutes = (SystemClock.elapsedRealtime() - offAt) / 60_000.0
        val drop = offLevel - now
        val perHour = if (minutes > 0) drop / (minutes / 60.0) else 0.0
        log("encendida · ${now}% · ${"%.0f".format(minutes)} min dormida · gastó ${drop}% (${"%.1f".format(perHour)} %/h)")
        // Dormida, una consola sana gasta ~0,5–1 %/h. Avisar si fue claramente más.
        if (!charging() && minutes >= 20 && drop >= 4 && perHour >= 4.0) {
            val who = offApp?.let { pkg -> Env.apps.apps.value.firstOrNull { it.pkg == pkg }?.label ?: pkg }
            Actions.toast(
                "Dormida gastó $drop % en ${"%.0f".format(minutes)} min" +
                    (if (who != null) " con $who abierto" else "") +
                    (if (stayedAwake) " · no llegó a dormir (detalles en Download/Heaven/bateria.txt)" else "")
            )
        }
        offAt = 0L
    }

    private val stamp = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

    private fun file() = File(Files.internal, "Download/Heaven/bateria.txt")

    fun log(line: String) {
        val text = "${stamp.format(Date())}  $line"
        io.execute {
            runCatching {
                val f = file().apply { parentFile?.mkdirs() }
                val lines = (if (f.exists()) f.readLines() else emptyList()) + text.lines()
                f.writeText(lines.takeLast(MAX_LINES).joinToString("\n") + "\n")
            }
        }
    }
}
