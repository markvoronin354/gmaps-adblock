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
