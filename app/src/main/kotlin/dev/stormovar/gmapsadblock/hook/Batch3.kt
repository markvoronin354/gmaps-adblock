package dev.stormovar.gmapsadblock.hook

import android.content.Context
import app.mapsmorphe.extension.MorpheSettings
import app.mapsmorphe.extension.CameraCutout as XCameraCutout
import app.mapsmorphe.extension.FloatingSearchBar as XFloatingSearchBar
import app.mapsmorphe.extension.MapsSettingsStyle as XMapsSettingsStyle
import app.mapsmorphe.extension.NavigationDock as XNavigationDock
import app.mapsmorphe.extension.SearchBarIcon as XSearchBarIcon
import app.mapsmorphe.extension.SearchShortcuts as XSearchShortcuts
import app.mapsmorphe.extension.WindowWatcher as XWindowWatcher
import app.mapsmorphe.extension.ProxySettings as XProxySettings
import app.mapsmorphe.extension.SpeedAlerts as XSpeedAlerts
import app.mapsmorphe.extension.NavMute as XNavMute

/**
 * Ported Morphe features that need none of Maps' code: the extension follows Maps' screens and views itself once it
 * is registered. [patched] names the extension's patched() checks to answer yes.
 */
open class Registered(
    override val key: String,
    private val patched: List<String> = emptyList(),
    private val register: (Context) -> Unit,
) : HookFeature {
    override fun resolve(r: R): T = mapOf("none" to "")
    override fun install(h: H, t: T) {
        patched.forEach(MorpheSettings::markPatched)
        register(h.app)
    }
}

/** The floating theme: the search bar over the suggestions, navigation's dock, sheets and Layers menu as cards. */
object FloatingTheme : Registered("morphe_theme_floating", register = { c ->
    XFloatingSearchBar.register(c)
    XNavigationDock.register(c)
    XWindowWatcher.register(c)
})

object CameraCutout : Registered("morphe_fill_camera_cutout", listOf("CameraCutout"), XCameraCutout::register)

object SearchShortcuts : Registered("search_suggestions", register = XSearchShortcuts::register)

object SearchBarIcon : Registered("morphe_show_search_bar_icon", register = XSearchBarIcon::register)

object MapsSettingsStyle : Registered("morphe_restyle_maps_settings", register = XMapsSettingsStyle::register)

/**
 * Proxy: Maps' plain Java calls follow the JVM proxy properties the extension sets; every Cronet engine (tiles,
 * search, place data) is handed the proxy as it is built, with QUIC off. Cronet's classes are Maps', so the code
 * that uses them is loaded next to Maps' class loader.
 */
object Proxy : HookFeature {
    override val key = "morphe_proxy_on"
    private const val BUILDER = "org.chromium.net.CronetEngine\$Builder"

    override fun resolve(r: R): T {
        val b = r.clsOrNull(BUILDER) ?: missing("Cronet's builder not found")
        b.declaredMethods.firstOrNull { it.name == "buildExperimental" && it.parameterTypes.isEmpty() }
            ?: missing("buildExperimental() not found")
        return mapOf("builder" to BUILDER)
    }

    override fun install(h: H, t: T) {
        MorpheSettings.markPatched("ProxySettings")
        XProxySettings.apply(h.app)
        val path = MainHook.modulePath ?: error("module path unknown")
        val loader = dalvik.system.PathClassLoader(path, h.cl)
        val onBuild = loader.loadClass("app.mapsmorphe.extension.CronetProxy")
            .getMethod("onBuild", Any::class.java, String::class.java)
        val build = h.cls(t.getValue("builder")).getDeclaredMethod("buildExperimental")
        h.before(build) { p ->
            onBuild.invoke(null, p.thisObject, XProxySettings.effective())
        }
    }
}

/**
 * Speeding chime: a chime when your speed passes the limit during navigation, as Waze does. The navigation
 * speedometer's speed and limit setters report to the extension, which reads the speedometer's fields; the chime keeps
 * quiet while navigation is muted.
 */
object SpeedingChime : HookFeature {
    override val key = "speeding_chime"

    override fun resolve(r: R): T {
        val setSpeed = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramTypes("float")
                usingNumbers(3.6f, 2.2369363f)
            }
        }.singleOrNull() ?: missing("the speedometer's speed setter not found")
        val code = r.code.instructions(setSpeed.descriptor) ?: missing("speed setter code")
        fun ref(i: com.android.tools.smali.dexlib2.iface.instruction.Instruction) =
            (i as? com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction)?.reference
        val speedometer = code.firstNotNullOfOrNull { i ->
            (ref(i) as? com.android.tools.smali.dexlib2.iface.reference.TypeReference)?.type
                ?.takeIf { i.opcode == com.android.tools.smali.dexlib2.Opcode.CHECK_CAST }
        } ?: missing("no speedometer cast")
        val fieldRef = { i: com.android.tools.smali.dexlib2.iface.instruction.Instruction ->
            ref(i) as? com.android.tools.smali.dexlib2.iface.reference.FieldReference
        }
        val units = code.firstNotNullOfOrNull { i ->
            fieldRef(i)?.takeIf { i.opcode == com.android.tools.smali.dexlib2.Opcode.IGET_OBJECT && it.definingClass == speedometer }
        } ?: missing("units field not found")
        val kmh = code.firstNotNullOfOrNull { i ->
            fieldRef(i)?.takeIf { i.opcode == com.android.tools.smali.dexlib2.Opcode.SGET_OBJECT && it.type == units.type }
        } ?: missing("km/h constant not found")
        val speed = code.lastOrNull { i ->
            i.opcode == com.android.tools.smali.dexlib2.Opcode.IPUT && fieldRef(i)?.let { it.definingClass == speedometer && it.type == "I" } == true
        }?.let(fieldRef) ?: missing("speed field not found")
        val owner = r.code.classDef("L" + setSpeed.className.replace('.', '/') + ";") ?: missing("speed setter class")
        val setLimit = owner.methods.singleOrNull { m ->
            m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf("I", units.type)
        } ?: missing("speed limit setter not found")
        val limitCode = setLimit.implementation!!.instructions.toList()
        val limit = limitCode.firstOrNull { i ->
            i.opcode == com.android.tools.smali.dexlib2.Opcode.IPUT &&
                fieldRef(i)?.let { it.definingClass == speedometer && it.type == "I" && it.name != speed.name } == true
        }?.let(fieldRef) ?: missing("speed limit field not found")
        val t = mutableMapOf(
            "setSpeed" to setSpeed.descriptor,
            "setLimit" to Bytecode.descriptor(setLimit.definingClass, setLimit.name, setLimit.parameterTypes, setLimit.returnType),
            "speedometer" to speedometer, "speed" to speed.name, "limit" to limit.name, "units" to units.name,
            "kmhOwner" to kmh.definingClass, "kmh" to kmh.name,
        )
        NavMuteHook.resolve(r)?.let { t["mute"] = it }
        return t
    }

    override fun install(h: H, t: T) {
        fun name(d: String) = d.removePrefix("L").removeSuffix(";").replace('/', '.')
        val meter = h.cls(name(t.getValue("speedometer")))
        fun field(n: String) = meter.getDeclaredField(n).apply { isAccessible = true }
        XSpeedAlerts.speedField = field(t.getValue("speed"))
        XSpeedAlerts.limitField = field(t.getValue("limit"))
        XSpeedAlerts.unitsField = field(t.getValue("units"))
        XSpeedAlerts.kmhUnits = h.cls(name(t.getValue("kmhOwner"))).getDeclaredField(t.getValue("kmh"))
            .apply { isAccessible = true }.get(null)
        MorpheSettings.markPatched("SpeedAlerts")
        // The speedometer is the setter's own object, or one it holds.
        fun speedometerOf(o: Any?): Any? {
            if (o == null || meter.isInstance(o)) return o
            var c: Class<*>? = o.javaClass
            while (c != null && c != Any::class.java) {
                for (f in c.declaredFields) {
                    if (java.lang.reflect.Modifier.isStatic(f.modifiers) || !meter.isAssignableFrom(f.type)) continue
                    f.isAccessible = true
                    return f.get(o)
                }
                c = c.superclass
            }
            return null
        }
        val report = { p: de.robv.android.xposed.XC_MethodHook.MethodHookParam ->
            speedometerOf(p.thisObject)?.let { XSpeedAlerts.onSpeedometer(it) }
            Unit
        }
        h.after(h.method(t.getValue("setSpeed")), report)
        h.after(h.method(t.getValue("setLimit")), report)
        t["mute"]?.let { NavMuteHook.install(h, it) }
    }
}

/** Navigation's Mute state, which the chimes keep quiet for: Maps' mute controller, kept as it is made. */
object NavMuteHook {
    private val installed = java.util.concurrent.atomic.AtomicBoolean()

    fun resolve(r: R): String? =
        r.bridge.findMethod { matcher { usingStrings("MuteControllerImpl:", "  muteLevel: ") } }.firstOrNull()?.className
            ?: null.also { Log.i("navigation mute controller not found") }

    fun install(h: H, name: String) {
        if (!installed.compareAndSet(false, true)) return
        val controller = h.cls(name)
        XNavMute.levelGetter = controller.declaredMethods.firstOrNull { m ->
            m.parameterTypes.isEmpty() && m.returnType.isEnum &&
                m.returnType.enumConstants!!.any { (it as Enum<*>).name == "MUTED" }
        }?.apply { isAccessible = true }
        for (c in controller.declaredConstructors) h.after(c) { XNavMute.onController(it.thisObject) }
    }
}
