package dev.stormovar.gmapsadblock

import android.app.Application
import android.content.Context
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Entry point. Runs inside Google Maps' main process.
 *
 * Maps is obfuscated and its class names change with every release, so nothing is hooked by name.
 * Once the app is attached, [Resolver] finds the ad code paths with DexKit (from strings, enum names
 * and resource ids that survive obfuscation), the result is cached per Maps version, and each
 * ad filter is installed on its own so one that no longer matches does not stop the others.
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
                    install(param.args[0] as Context, lpparam.classLoader)
                }
            },
        )
    }

    private fun install(context: Context, classLoader: ClassLoader) {
        try {
            val targets = TargetCache.loadOrResolve(context, classLoader, modulePath)
            Log.i("targets: $targets")
            Filters.install(classLoader, targets)
        } catch (t: Throwable) {
            Log.e("installation failed", t)
        }
    }

    companion object {
        val TARGET_PACKAGES = setOf(
            "com.google.android.apps.maps",
            "app.morphe.android.maps", // Morphe-patched Maps, in case it is scoped too
        )
        var modulePath: String? = null
    }
}

object Log {
    private const val TAG = "GMapsAdblock: "
    fun i(msg: String) = XposedBridge.log(TAG + msg)
    fun e(msg: String, t: Throwable? = null) {
        XposedBridge.log(TAG + "ERROR " + msg)
        if (t != null) XposedBridge.log(t)
    }
}
