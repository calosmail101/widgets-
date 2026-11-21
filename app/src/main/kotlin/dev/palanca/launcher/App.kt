package dev.palanca.launcher

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.Uri
import dev.palanca.launcher.data.AppRepository
import dev.palanca.launcher.data.Config
import dev.palanca.launcher.data.JsonStore
import dev.palanca.launcher.data.migrate
import dev.palanca.launcher.data.Stats
import dev.palanca.launcher.icons.IconPacks
import dev.palanca.launcher.icons.IconRenderer
import dev.palanca.launcher.system.Feedback
import dev.palanca.launcher.system.WidgetHost
import dev.palanca.launcher.ui.Navigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Lo que solo la Activity puede hacer: selectores del sistema y flujo de widgets. */
interface HostBridge {
    val activity: Activity
    fun pickImage(onResult: (Uri?) -> Unit)
    fun createDocument(name: String, mime: String, onResult: (Uri?) -> Unit)
    fun openDocument(types: Array<String>, onResult: (Uri?) -> Unit)
    fun addWidget(provider: android.appwidget.AppWidgetProviderInfo)
    fun pickAudio(onResult: (List<Uri>) -> Unit)
}

/** Dependencias de la app. Un único sitio, sin inyección: es un launcher pequeño. */
object Env {
    lateinit var ctx: Context
    lateinit var cfg: JsonStore<Config>
    lateinit var stats: JsonStore<Stats>
    lateinit var apps: AppRepository
    lateinit var icons: IconRenderer
    lateinit var feedback: Feedback
    lateinit var widgets: WidgetHost
    val nav = Navigator()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var host: HostBridge? = null

    /** true con el launcher en primer plano: fuera de ahí no se muestrea ni se anima nada. */
    val foreground = kotlinx.coroutines.flow.MutableStateFlow(true)

    /** En pruebas: dibuja los iconos en el mismo hilo para que salgan en las capturas. */
    var syncIcons = false

    /** Si no es null, la siguiente tecla pulsada se entrega aquí en vez de a la interfaz. */
    var keyCapture: ((Int) -> Unit)? = null
    val ready get() = ::ctx.isInitialized

    fun init(context: Context, dir: File = context.filesDir) {
        ctx = context.applicationContext
        cfg = JsonStore(File(dir, "config.json"), Config.serializer(), ::Config, scope)
        cfg.update(::migrate)
        stats = JsonStore(File(dir, "stats.json"), Stats.serializer(), ::Stats, scope)
        apps = AppRepository(ctx, scope)
        icons = IconRenderer(ctx, IconPacks(ctx))
        feedback = Feedback(ctx)
        widgets = WidgetHost(ctx)
    }
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Env.init(this)
        Env.apps.start()
        dev.palanca.launcher.system.Sleep.register(this)
        keepAsHome()
    }

    /**
     * Al actualizar Heaven con componentes nuevos, Android a veces olvida que era la pantalla de inicio
     * «siempre» y vuelve a preguntar con cada pulsación de Inicio. Si Heaven sigue teniendo el rol de
     * inicio pero ya no es la actividad predeterminada, lo restablece con PServer.
     */
    private fun keepAsHome() {
        Thread {
            runCatching {
                val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
                val current = packageManager.resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                val role = getSystemService(android.app.role.RoleManager::class.java)
                if (current != packageName && role?.isRoleHeld(android.app.role.RoleManager.ROLE_HOME) == true)
                    dev.palanca.launcher.system.Privileged.run("cmd package set-home-activity $packageName/.MainActivity")
            }
        }.start()
    }
}
