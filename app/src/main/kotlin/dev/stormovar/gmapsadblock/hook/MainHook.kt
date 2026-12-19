package dev.stormovar.gmapsadblock.hook

import app.mapsmorphe.extension.MorpheSettings
import android.app.Application
import android.content.Context
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.stormovar.gmapsadblock.BuildConfig
import dev.stormovar.gmapsadblock.Catalog
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Entry point. Runs inside Google Maps' main process.
 *
 * Maps is obfuscated and its class names change with every release, so nothing is hooked by name.
 * Once the app is attached, each feature finds its code with DexKit (from strings, enum names and
 * resource ids that survive obfuscation). The result is cached per Maps version, and each feature
 * is installed on its own, so one that no longer matches does not stop the others.
 */
class MainHook : IXposedHookLoadPackage, IXposedHookZygoteInit {

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        modulePath = startupParam.modulePath
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName !in TARGET_PACKAGES) return
        if (lpparam.processName != lpparam.packageName) return // only the main process
        Log.i("loaded into ${lpparam.processName}")

        val installed = AtomicBoolean()
        XposedHelpers.findAndHookMethod(
            Application::class.java, "attach", Context::class.java,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!installed.compareAndSet(false, true)) return
                    install(param.args[0] as Context, param.thisObject as Application, lpparam.classLoader)
                }
            },
        )
    }

    private fun install(context: Context, app: Application, classLoader: ClassLoader) {
        try {
            val settings = Settings.load()
            // The ported Morphe code reads its switches through MorpheSettings: hand it this module's.
            try {
                MorpheSettings.module = settings.all()
                MorpheSettings.setContext(app)
            } catch (t: Throwable) {
                Log.e("Morphe settings bridge failed", t)
            }
            val targets = TargetCache.loadOrResolve(context, classLoader, modulePath)
            val h = H(classLoader, context, app)
            val active = mutableListOf<String>()
            val skipped = mutableListOf<String>()
            for (feature in Features.all) {
                if (!settings.enabled(feature.key)) continue
                val t = targets[feature.key]
                if (t == null) {
                    skipped += feature.key
                    continue
                }
                try {
                    feature.install(h, t)
                    active += feature.key
                } catch (e: Throwable) {
                    Log.e("feature '${feature.key}' failed to install", e)
                    skipped += feature.key
                }
            }
            if (!settings.enabled(DrivingShortcut.key)) DrivingShortcut.remove(app)
            Log.i("filters active: $active")
            if (skipped.isNotEmpty()) Log.i("not active on this Maps version: $skipped")
        } catch (t: Throwable) {
            Log.e("installation failed", t)
        }
    }

    companion object {
        val TARGET_PACKAGES = setOf(
            Catalog.MAPS,
            "app.morphe.android.maps", // Morphe-patched Maps, in case it is scoped too
        )
        var modulePath: String? = null
    }
}

/** The switches from the settings app, read once per Maps launch. */
class Settings private constructor(private val prefs: XSharedPreferences?) {
    fun enabled(key: String): Boolean {
        // Remove Gemini needs these hooks whatever their own switches say (the extension reads the same master switch).
        if (key in GEMINI_HOOKS && enabled(Catalog.REMOVE_GEMINI)) return true
        val default = Catalog.features.firstOrNull { it.key == key }?.default ?: true
        return prefs?.getBoolean(key, default) ?: default
    }

    /** Every switch, with the catalog's defaults for those never changed in the settings app. */
    fun all(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        for (f in Catalog.features) if (f.input == null) map[f.key] = f.default
        prefs?.all?.let { map.putAll(it) }
        // Morphe features this module doesn't port yet: off, so the ported code doesn't count on them. The floating
        // search bar is what lays the search box over the suggestions; without it a box moved down is covered.
        for (key in NOT_PORTED) map.putIfAbsent(key, false)
        // A switch under a main switch that is off counts as off, as it shows dimmed in the app.
        for (f in Catalog.features) {
            val parent = f.parent ?: continue
            if (map[parent] == false) map[f.key] = false
        }
        // Waze alert types: Morphe keeps them as one number, a bit per kind.
        var kinds = 0
        Catalog.WAZE_KINDS.indices.forEach { i -> if (map["${Catalog.WAZE_KIND}$i"] == true) kinds = kinds or (1 shl i) }
        map["morphe_waze_alert_types"] = kinds
        return map
    }

    companion object {
        private val NOT_PORTED = listOf<String>()

        /** The hooks behind every Ask Maps / Gemini button: place sheets and search, the navigation footer, the search badge. */
        private val GEMINI_HOOKS = setOf("ask_maps", "hide_nav_gemini", "search_badges")

        fun load(): Settings {
            val prefs = try {
                XSharedPreferences(BuildConfig.APPLICATION_ID, Catalog.PREFS).also { it.reload() }
            } catch (t: Throwable) {
                Log.e("settings unreadable, using defaults", t)
                null
            }
            if (prefs != null && !prefs.file.canRead()) Log.i("settings file not readable yet, using defaults")
            return Settings(prefs)
        }
    }
}

object Log {
    private const val TAG = "GMapsAdblock: "
    fun i(msg: String) = XposedBridge.log(TAG + msg)
    /** Errors carry their exception and stack on lines of their own, each with the prefix, so a grep keeps them. */
    fun e(msg: String, t: Throwable? = null) {
        XposedBridge.log(TAG + "ERROR " + msg + (if (t != null) ": $t" else ""))
        var cause = t
        var depth = 0
        while (cause != null && depth < 3) {
            if (depth > 0) XposedBridge.log("$TAG   caused by: $cause")
            cause.stackTrace.take(12).forEach { XposedBridge.log("$TAG     at $it") }
            cause = cause.cause
            depth++
        }
    }
}
