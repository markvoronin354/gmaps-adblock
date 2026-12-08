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
