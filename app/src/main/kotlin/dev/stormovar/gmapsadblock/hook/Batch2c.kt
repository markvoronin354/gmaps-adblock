package dev.stormovar.gmapsadblock.hook

import android.app.Activity
import android.content.Context
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.lang.reflect.Modifier
import app.mapsmorphe.extension.MorpheSettings
import app.mapsmorphe.extension.OledMap as XOledMap
import app.mapsmorphe.extension.DrivingMode as XDrivingMode
import app.mapsmorphe.extension.DrivingScreen as XDrivingScreen
import app.mapsmorphe.extension.MapReports as XMapReports
import app.mapsmorphe.extension.SearchBarPosition as XSearchBarPosition
import app.mapsmorphe.extension.LayersButton as XLayersButton
import app.mapsmorphe.extension.StockBugFixes as XStockBugFixes
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private fun dJ(javaName: String) = "L" + javaName.replace('.', '/') + ";"
private fun jD(descriptor: String) = descriptor.removePrefix("L").removeSuffix(";").replace('/', '.')

/**
 * The OLED map: the black map of the power saving screen on the normal map. The map's style chooser reads a flag the
 * power saving screen sets; while OLED is on the hook sets that flag around the method that picks the style. The map
 * is drawn into a TextureView the extension recolors, and navigation's 3D view is turned off.
 */
object OledMap : HookFeature {
    override val key = "morphe_oled_map"
    private const val MIN_MODE = "Lcom/google/android/apps/gmm/features/minmode/MinModeActivity;"

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        // 1. The style chooser: MinModeActivity sets its flag, asks whether it may style (Z), then restyles (V).
        val activity = r.code.classDef(MIN_MODE) ?: missing("MinModeActivity not found")
        var found: Triple<FieldReference, String, String>? = null
        for (m in activity.methods) {
            val code = m.implementation?.instructions?.toList() ?: continue
            for ((i, insn) in code.withIndex()) {
                if (insn.opcode != Opcode.IPUT_BOOLEAN) continue
                val flag = (insn as ReferenceInstruction).reference as FieldReference
                val calls = code.drop(i + 1).take(6).mapNotNull { Bytecode.method(it) }
                    .filter { it.definingClass == flag.definingClass && it.parameterTypes.isEmpty() }
                val may = calls.firstOrNull { it.returnType == "Z" } ?: continue
                val restyle = calls.firstOrNull { it.returnType == "V" } ?: continue
                found = Triple(flag, may.name, restyle.name)
                break
            }
            if (found != null) break
        }
        val (flag, may, restyle) = found ?: missing("the map's style chooser not found")
        val chooser = r.code.classDef(flag.definingClass) ?: missing("chooser code")
        val pickers = chooser.methods.filter { m ->
            m.parameterTypes.isEmpty() && m.returnType.startsWith("L") &&
                m.implementation?.instructions?.any { i ->
                    i.opcode == Opcode.IGET_BOOLEAN && ((i as ReferenceInstruction).reference as FieldReference).let {
                        it.name == flag.name && it.definingClass == flag.definingClass
                    }
                } == true
        }.map { Bytecode.descriptor(it.definingClass, it.name, it.parameterTypes, it.returnType) }
        if (pickers.isEmpty()) missing("the chooser never reads the power saving flag")
        t["chooser"] = jD(flag.definingClass)
        t["flag"] = flag.name
        t["pickers"] = joined(pickers)
        t["may"] = may
        t["restyle"] = restyle

        // 2. Navigation's 3D view: on a class made with 5 arguments, the last a Set, the Z() method that asks two
        //    other Z() methods of its own.
        runCatching {
            val owners = r.bridge.findMethod {
                matcher {
                    name("<init>")
                    paramCount(5)
                }
            }.filter { it.paramTypeNames.last() == "java.util.Set" }.map { it.className }.distinct()
            val views = owners.flatMap { owner ->
                val def = r.code.classDef(dJ(owner)) ?: return@flatMap emptyList()
                def.methods.filter { m ->
                    m.returnType == "Z" && m.parameterTypes.isEmpty() &&
                        (m.implementation?.instructions?.mapNotNull { Bytecode.method(it) }?.filter {
                            it.definingClass == def.type && it.returnType == "Z" && it.parameterTypes.isEmpty()
                        }?.map { it.name }?.distinct()?.size ?: 0) == 2
                }.map { Bytecode.descriptor(it.definingClass, it.name, it.parameterTypes, it.returnType) }
            }
            views.singleOrNull() ?: missing("navigation 3D setting: ${views.size}")
        }.onSuccess { t["view3d"] = it }.onFailure { Log.i("oled map: ${it.message}") }

        // 3. The map's view: a SurfaceView with a TextureView twin, each with two fields, one a Context.
        fun twoFields(c: Class<*>) = c.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.map { it.type.name }.sorted()
            .takeIf { it.size == 2 && "android.content.Context" in it }
        val surfaces = r.bridge.findClass { matcher { superClass("android.view.SurfaceView") } }
            .mapNotNull { r.clsOrNull(it.name) }.mapNotNull { c -> twoFields(c)?.let { it to c.name } }.toMap()
        val textures = r.bridge.findClass { matcher { superClass("android.view.TextureView") } }
            .mapNotNull { r.clsOrNull(it.name) }.mapNotNull { twoFields(it) }.toSet()
        val mapView = surfaces.filterKeys { it in textures }.values.singleOrNull() ?: missing("the map's view not found")
        t["mapView"] = mapView

        // 4. The renderer's maker, which takes the view to draw into.
        val maker = r.bridge.findMethod { matcher { usingStrings("Unable to initialize Impress API") } }.singleOrNull { m ->
            Modifier.isStatic(m.modifiers) && m.returnTypeName == m.className && "android.view.View" in m.paramTypeNames
        } ?: missing("the renderer's maker not found")
        t["maker"] = maker.descriptor
        t["makerView"] = maker.paramTypeNames.indexOf("android.view.View").toString()
        return t
    }

    override fun install(h: H, t: T) {
        XOledMap.register(h.app)
        XOledMap.mayStyle = t.getValue("may")
        XOledMap.restyle = t.getValue("restyle")
        MorpheSettings.markPatched("OledMap")

        val chooser = h.cls(t.getValue("chooser"))
        val flag = chooser.getDeclaredField(t.getValue("flag")).apply { isAccessible = true }
        for (c in chooser.declaredConstructors) h.after(c) { XOledMap.chooser(it.thisObject) }
        val saved = ThreadLocal<Boolean?>()
        for (d in list(t, "pickers")) {
            val m = h.method(d)
            h.before(m) {
                val was = flag.getBoolean(it.thisObject)
                val now = XOledMap.powerSaving(was)
                if (now != was) {
                    saved.set(was)
                    flag.setBoolean(it.thisObject, now)
                } else saved.set(null)
            }
            h.after(m) { saved.get()?.let { was -> flag.setBoolean(it.thisObject, was); saved.set(null) } }
        }
        t["view3d"]?.let { d -> h.after(h.method(d)) { p -> (p.result as? Boolean)?.let { p.result = XOledMap.navigation3d(it) } } }

        val mapView = h.cls(t.getValue("mapView"))
        for (c in mapView.declaredConstructors) h.after(c) { XOledMap.mapView(it.thisObject as View) }
        val index = t.getValue("makerView").toInt()
        h.before(h.method(t.getValue("maker"))) { p ->
            (p.args[index] as? View)?.let { p.args[index] = XOledMap.surface(it) }
        }
    }
}

private fun md(m: com.android.tools.smali.dexlib2.iface.Method) =
    Bytecode.descriptor(m.definingClass, m.name, m.parameterTypes, m.returnType)

/** In the method that makes `new type(...)` in one case of a switch, that case's key: a provider id. */
private fun switchCase(r: R, method: String, type: String): Int {
    val code = r.code.instructions(method) ?: missing("no code for $method")
    val addresses = IntArray(code.size)
    var address = 0
    code.forEachIndexed { i, insn -> addresses[i] = address; address += insn.codeUnits }
    val made = code.indexOfFirst { it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == type }
    if (made < 0) missing("$method makes no $type")
    val madeAt = addresses[made]
    var best: Pair<Int, Int>? = null
    code.forEachIndexed { i, insn ->
        if (insn.opcode != Opcode.PACKED_SWITCH && insn.opcode != Opcode.SPARSE_SWITCH) return@forEachIndexed
        val payloadAt = addresses[i] + (insn as OffsetInstruction).codeOffset
        val payload = code.getOrNull(addresses.indexOf(payloadAt)) as? SwitchPayload ?: return@forEachIndexed
        payload.switchElements.forEach { e ->
            val caseAt = addresses[i] + e.offset
            if (caseAt <= madeAt && (best == null || caseAt > best!!.second)) best = e.key to caseAt
        }
    }
    return best?.first ?: missing("no provider id for $type")
}

/** The one method outside [type] that makes a new [type]: Maps' provider, switching on an id. */
private fun provider(r: R, type: String): Pair<String, Int> {
    val makers = r.bridge.findMethod { matcher { addInvoke { declaredClass(jD(type)); name("<init>") } } }
        .filter { it.className != jD(type) }
    val maker = makers.singleOrNull() ?: missing("expected one maker of $type, found ${makers.size}")
    return maker.className to switchCase(r, maker.descriptor, type)
}

/**
 * The driving mode button: once the map is centered on you, the locate button starts Maps' Driving mode instead of
 * compass mode, with a navigation arrow for its icon.
 */
object DrivingButton : HookFeature {
    override val key = "morphe_driving_mode_button"

    override fun resolve(r: R): T {
        val state = r.bridge.findClass { matcher { usingStrings("IncognitoCenterLocation", "EnterFollowMe", "ExitFollowMe") } }
            .singleOrNull { r.clsOrNull(it.name)?.isEnum == true }?.name ?: missing("locate button states not found")
        val getters = r.bridge.findMethod {
            matcher {
                returnType(state)
                paramCount(0)
            }
        }
        val model = getters.map { it.className }.distinct().mapNotNull { r.clsOrNull(it) }.singleOrNull { c ->
            c.isInterface && c.declaredMethods.any { it.returnType == Void.TYPE && it.parameterTypes.isEmpty() }
        } ?: missing("locate button model not found")
        val getState = model.declaredMethods.single { it.returnType.name == state && it.parameterTypes.isEmpty() }.name
        val tap = model.declaredMethods.single { it.returnType == Void.TYPE && it.parameterTypes.isEmpty() }.name
        val taps = r.bridge.findMethod {
            matcher {
                name(tap)
                paramCount(0)
                returnType("void")
            }
        }.filter { m -> !Modifier.isAbstract(m.modifiers) && r.clsOrNull(m.className)?.let { model.isAssignableFrom(it) } == true }
        if (taps.isEmpty()) missing("the locate button has no model")
        val drawers = r.bridge.findMethod {
            matcher {
                modifiers(Modifier.STATIC)
                returnType("void")
                paramCount(3)
            }
        }.filter { it.paramTypeNames[0] == state && it.paramTypeNames[2] == "int" }
        val draw = drawers.singleOrNull() ?: missing("expected one drawer of the locate button, found ${drawers.size}")
        val code = r.code.instructions(draw.descriptor) ?: missing("drawer code")
        val images = LinkedHashSet<String>()
        val labels = LinkedHashSet<String>()
        code.forEachIndexed { i, insn ->
            if (insn.opcode != Opcode.INVOKE_STATIC && insn.opcode != Opcode.INVOKE_STATIC_RANGE) return@forEachIndexed
            val called = Bytecode.method(insn) ?: return@forEachIndexed
            val types = called.parameterTypes.map { it.toString() }
            if (types.firstOrNull() != "I") return@forEachIndexed
            if (called.returnType == "Ljava/lang/String;" && types.size == 2) labels += Bytecode.descriptor(called)
            else if (called.returnType.startsWith("L") && types.size == 3 && types[2] == "I") images += Bytecode.descriptor(called)
        }
        if (images.isEmpty() || labels.isEmpty()) missing("the locate button is not drawn as expected")
        return mapOf(
            "state" to state, "getState" to getState, "taps" to joined(taps.map { it.descriptor }),
            "draw" to draw.descriptor, "images" to joined(images), "labels" to joined(labels),
        )
    }

    override fun install(h: H, t: T) {
        MorpheSettings.markPatched("DrivingMode")
        for (d in list(t, "taps")) {
            val m = h.method(d)
            val get = m.declaringClass.getMethod(t.getValue("getState")).apply { isAccessible = true }
            h.before(m) { p -> if (XDrivingMode.tapped(get.invoke(p.thisObject) as? Enum<*>)) p.result = null }
        }
        val inside = ThreadLocal<IntArray>()
        fun depth() = inside.get() ?: IntArray(1).also(inside::set)
        val draw = h.method(t.getValue("draw"))
        h.before(draw) { depth()[0]++ }
        h.after(draw) { depth()[0]-- }
        for (d in list(t, "images")) h.before(h.method(d)) { p ->
            if (depth()[0] > 0) p.args[0] = XDrivingMode.icon(p.args[0] as Int)
        }
        for (d in list(t, "labels")) h.after(h.method(d)) { p ->
            if (depth()[0] > 0) (p.result as? String)?.let { p.result = XDrivingMode.label(it) }
        }
    }
}

/**
 * Maps' Layers menu: a static (Z) factory called next to a PopupWindow, its result shown by a V(1 arg) method.
 *
 * @return The factory's descriptor and the name of the method that shows the menu, or null if there is not exactly one.
 */
private fun layersMenu(r: R): Pair<String, String>? {
    val popupUsers = r.bridge.findMethod { matcher { addInvoke { declaredClass("android.widget.PopupWindow"); name("<init>") } } }
    val menus = LinkedHashSet<Pair<String, String>>()
    for (u in popupUsers) {
        val code = r.code.instructions(u.descriptor) ?: continue
        if (code.none { it.opcode == Opcode.INSTANCE_OF }) continue
        code.forEachIndexed { i, insn ->
            val make = Bytecode.method(insn) ?: return@forEachIndexed
            if (insn.opcode != Opcode.INVOKE_STATIC || make.parameterTypes.map { it.toString() } != listOf("Z") || !make.returnType.startsWith("L")) return@forEachIndexed
            val made = (code.getOrNull(i + 1) as? OneRegisterInstruction)?.registerA ?: return@forEachIndexed
            val show = code.drop(i + 1).take(3).firstNotNullOfOrNull { c ->
                Bytecode.method(c)?.takeIf { m ->
                    c.opcode == Opcode.INVOKE_VIRTUAL && m.returnType == "V" && m.parameterTypes.size == 1 && (c as FiveRegisterInstruction).registerC == made
                }
            } ?: return@forEachIndexed
            menus += Bytecode.descriptor(make) to show.name
        }
    }
    return menus.singleOrNull()
}

/**
 * Driving mode's screen: the search bar opens the standard search, the controls stay, it gets the report and Layers
 * buttons, and traffic shows as the Layers menu has it.
 */
object DrivingScreen : HookFeature {
    override val key = "driving_screen"

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        val stateCls = r.bridge.findMethod {
            matcher {
                name("toString")
                usingStrings("GmmPostTransitionState(shouldKeepAwake=")
            }
        }.singleOrNull()?.className ?: missing("screen state not found")
        val screen = r.code.classDef(dJ(stateCls))?.methods?.singleOrNull { m ->
            (m.accessFlags and Modifier.STATIC) != 0 && m.parameterTypes.size == 3 &&
                m.parameterTypes[1].toString() == "Z" && m.returnType.startsWith("L")
        } ?: missing("driving mode's screen state not found")
        val sc = screen.implementation!!.instructions.toList()
        val layers = sc.singleOrNull { i ->
            val c = Bytecode.method(i)
            i.opcode == Opcode.INVOKE_VIRTUAL && c?.definingClass == screen.returnType && c.parameterTypes.map { it.toString() } == listOf("Ljava/util/List;")
        }?.let { Bytecode.method(it)!! } ?: missing("driving mode's layers not found")
        t["screen"] = md(screen)
        t["layers"] = Bytecode.descriptor(layers)

        val start = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramTypes("java.lang.String")
                usingStrings("SearchVeneerImpl.showSearchStartPage")
            }
        }.singleOrNull() ?: missing("search start page not found")
        t["searcher"] = start.className
        t["searchStart"] = start.name
        val (searchProvider, searchId) = provider(r, dJ(start.className))
        t["searchProvider"] = searchProvider
        t["searchProviderId"] = searchId.toString()

        layersMenu(r)?.let { (f, s) -> t["layersFactory"] = f; t["layersShow"] = s } ?: Log.i("driving screen: Layers menu not found")

        r.clsOrNull("com.google.android.apps.gmm.base.layout.MainLayout")?.declaredMethods?.singleOrNull {
            it.returnType == android.graphics.Rect::class.java && it.parameterTypes.toList() == listOf(Integer.TYPE, java.lang.Boolean.TYPE)
        }?.let { t["visible"] = it.name } ?: Log.i("driving screen: visible area not found")
        return t
    }

    override fun install(h: H, t: T) {
        MorpheSettings.markPatched("DrivingScreen")
        XDrivingScreen.searchStartNameValue = t.getValue("searchStart")
        XDrivingScreen.searchProviderIdValue = t.getValue("searchProviderId").toInt()
        t["layersFactory"]?.let { XDrivingScreen.layersFactory = h.method(it) }
        t["layersShow"]?.let { XDrivingScreen.layersShowNameValue = it }
        XDrivingScreen.register(h.app)

        val inside = ThreadLocal<IntArray>()
        fun depth() = inside.get() ?: IntArray(1).also(inside::set)
        val screen = h.method(t.getValue("screen"))
        h.before(screen) { p -> depth()[0]++; p.args[1] = false }
        h.after(screen) { depth()[0]-- }
        h.before(h.method(t.getValue("layers"))) { p ->
            @Suppress("UNCHECKED_CAST")
            val overrides = p.args[0] as? MutableList<Any>
            if (depth()[0] > 0 && overrides != null) p.args[0] = XDrivingScreen.layerOverrides(overrides)
        }
        for (c in h.cls(t.getValue("searcher")).declaredConstructors) h.after(c) { XDrivingScreen.searcher(it.thisObject) }
        for (c in h.cls(t.getValue("searchProvider")).declaredConstructors) {
            if (c.parameterTypes.lastOrNull() != Integer.TYPE) continue
            h.after(c) { p -> XDrivingScreen.searchProvider(p.thisObject, p.args.last() as Int) }
        }
        t["visible"]?.let { name ->
            val m = h.cls("com.google.android.apps.gmm.base.layout.MainLayout")
                .getDeclaredMethod(name, Integer.TYPE, java.lang.Boolean.TYPE)
            h.after(m) { p -> (p.result as? android.graphics.Rect)?.let(XDrivingScreen::visibleArea) }
        }
    }
}

/** A report button on the map (crash, police, jam, hazards) that reports without starting navigation. */
object ReportButton : HookFeature {
    override val key = "morphe_map_report_button"

    override fun resolve(r: R): T {
        val send = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramCount(8)
                usingStrings("UserIncidentType")
            }
        }.singleOrNull { it.paramTypeNames[2] == "java.lang.Float" } ?: missing("report sender not found")
        val reporter = r.code.classDef(dJ(send.className)) ?: missing("reporter code")
        val list = "Lcom/google/common/collect/ImmutableList;"
        val requestType = reporter.methods.firstOrNull { m ->
            m.returnType == "V" && m.parameterTypes.size == 2 && m.parameterTypes[1].toString() == list &&
                m.parameterTypes[0].toString().let { it.startsWith("L") && !it.startsWith("Ljava/") }
        }?.parameterTypes?.get(0)?.toString() ?: missing("report request method not found")
        val sending = reporter.methods.first { m -> m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf(requestType, list) }
        val created = reporter.methods.firstOrNull { m ->
            m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf("Ljava/lang/String;", requestType)
        } ?: missing("report id method not found")
        val (provider, id) = provider(r, reporter.type)
        return mapOf(
            "reporter" to send.className, "sending" to md(sending), "created" to md(created),
            "provider" to provider, "providerId" to id.toString(),
        )
    }

    override fun install(h: H, t: T) {
        MorpheSettings.markPatched("MapReports")
        XMapReports.providerIdValue = t.getValue("providerId").toInt()
        for (c in h.cls(t.getValue("reporter")).declaredConstructors) h.after(c) { XMapReports.setReporter(it.thisObject) }
        h.before(h.method(t.getValue("sending"))) { XMapReports.sending() }
        h.before(h.method(t.getValue("created"))) { XMapReports.created(it.args[0] as String?) }
        for (c in h.cls(t.getValue("provider")).declaredConstructors) {
            if (c.parameterTypes.size != 2 || c.parameterTypes[1] != Integer.TYPE) continue
            h.after(c) { p -> XMapReports.setProvider(p.thisObject, p.args[1] as Int) }
        }
        XMapReports.register(h.app)
    }
}

/**
 * Experimental: the search bar and badges at the bottom of the map. The extension moves the views itself; the hooks
 * leave the logo out, hide the Directions button, and have Maps' layout treat the moved views as taking no room at
 * the top. Unlike the Morphe patch, the compass stays where Maps puts it. Maps' Layers button, a Compose column of its
 * own at the top, is left out, and a button of the extension's takes its place above the locate button, in the same
 * look (see LayersButton).
 */
object BottomSearchBar : HookFeature {
    override val key = "morphe_search_bar_at_bottom"
    private const val DIRECTIONS_ENTRY_KEY = 116191555L
    /** The group key of the Compose column at the top right that holds the Layers button. */
    private const val LAYERS_COLUMN_KEY = -2131822102
    private const val MAIN_LAYOUT = "com.google.android.apps.gmm.base.layout.MainLayout"

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        r.bridge.findClass { matcher { usingStrings("WatermarkLogoState(isVisible=") } }.singleOrNull()?.let { t["logo"] = it.name }
        r.bridge.findMethod { matcher { usingNumbers(DIRECTIONS_ENTRY_KEY); paramCount(1) } }.singleOrNull()?.let { entry ->
            val code = r.code.instructions(entry.descriptor) ?: return@let
            code.mapNotNull { i -> Bytecode.method(i)?.takeIf { i.opcode == Opcode.INVOKE_DIRECT && it.definingClass == dJ(entry.returnTypeName) && it.name == "<init>" } }
                .distinct().singleOrNull()?.let { t["entry"] = entry.descriptor; t["entryInit"] = Bytecode.descriptor(it) }
        }
        val covered = r.bridge.findMethod {
            matcher {
                modifiers(Modifier.STATIC)
                returnType("android.graphics.Rect")
                paramTypes("android.view.View")
                addInvoke("Landroid/view/View;->getTop()I")
                addInvoke("Landroid/view/View;->getBottom()I")
                addInvoke("Landroid/view/View;->getTranslationY()F")
            }
        }.singleOrNull()
        covered?.let { t["covered"] = it.descriptor }
        r.clsOrNull(MAIN_LAYOUT) ?: missing("MainLayout not found")
        // Maps' Layers button: the first call of the visibility wrapper in the column of buttons at the top. Without
        // it the button stays where Maps puts it, under the status bar.
        r.bridge.findMethod { matcher { usingNumbers(LAYERS_COLUMN_KEY); returnType("void"); paramCount(3) } }.singleOrNull()?.let { column ->
            val code = r.code.instructions(column.descriptor) ?: return@let
            val wrap = code.mapNotNull { i ->
                Bytecode.method(i)?.takeIf {
                    (i.opcode == Opcode.INVOKE_STATIC || i.opcode == Opcode.INVOKE_STATIC_RANGE) &&
                        it.definingClass == dJ(column.className) && it.returnType == "V" && it.parameterTypes.size == 10
                }
            }.firstOrNull() ?: return@let
            val menu = layersMenu(r) ?: return@let
            t["layersColumn"] = column.descriptor
            t["layersWrap"] = Bytecode.descriptor(wrap)
            t["layersFactory"] = menu.first
            t["layersShow"] = menu.second
        } ?: Log.i("bottom search bar: Maps' Layers button not found, it stays at the top")
        return t
    }

    override fun install(h: H, t: T) {
        MorpheSettings.markPatched("SearchBarPosition")
        XSearchBarPosition.register(h.app)
        t["logo"]?.let { name ->
            val z = java.lang.Boolean.TYPE
            h.before(h.cls(name).getDeclaredConstructor(z, z)) { p ->
                p.args[0] = XSearchBarPosition.logoVisible(p.args[0] as Boolean)
            }
        }
        val inEntry = ThreadLocal<IntArray>()
        fun entryDepth() = inEntry.get() ?: IntArray(1).also(inEntry::set)
        t["entry"]?.let { d ->
            val entry = h.method(d)
            h.before(entry) { entryDepth()[0]++ }
            h.after(entry) { entryDepth()[0]-- }
            h.before(h.member(t.getValue("entryInit"))) { p ->
                if (entryDepth()[0] > 0 && p.args.size >= 2 && p.args[1] != null) {
                    p.args[1] = XSearchBarPosition.directionsShown(p.args[1])
                }
            }
        }
        // Maps' Layers button is left out, and a button of the extension's takes its place above the locate button.
        t["layersColumn"]?.let { column ->
            val wrap = h.method(t.getValue("layersWrap"))
            if (XDrivingScreen.layersFactory == null) {
                XDrivingScreen.layersFactory = h.method(t.getValue("layersFactory"))
                XDrivingScreen.layersShowNameValue = t.getValue("layersShow")
            }
            val calls = ThreadLocal<IntArray>()
            fun state() = calls.get() ?: IntArray(2).also(calls::set)
            h.before(h.method(column)) { val s = state(); s[0]++; s[1] = 0 }
            h.after(h.method(column)) { state()[0]-- }
            h.before(wrap) { p ->
                val s = state()
                if (s[0] > 0 && s[1]++ == 0 && XLayersButton.skip(p.args[1] as Boolean)) p.result = null
            }
            XLayersButton.hooked()
        }
        // Inside MainLayout and the covered-area helper, getTop()/getBottom() go through the extension.
        val inside = ThreadLocal<IntArray>()
        fun depth() = inside.get() ?: IntArray(1).also(inside::set)
        val scopes = h.cls(MAIN_LAYOUT).declaredMethods.filter { !Modifier.isAbstract(it.modifiers) }.toMutableList<java.lang.reflect.Method>()
        t["covered"]?.let { scopes += h.method(it) }
        for (m in scopes) {
            h.before(m) { depth()[0]++ }
            h.after(m) { depth()[0]-- }
        }
        val getTop = View::class.java.getDeclaredMethod("getTop")
        val getBottom = View::class.java.getDeclaredMethod("getBottom")
        // As if the moved views were a line just under the status bar: the buttons at the top (Layers, the compass)
        // stay below it instead of going off the top of the screen.
        fun statusBar(v: View): Int {
            val insets = v.rootWindowInsets ?: return 0
            return insets.getInsets(android.view.WindowInsets.Type.statusBars() or android.view.WindowInsets.Type.displayCutout()).top
        }
        h.after(getTop) { p -> if (depth()[0] > 0 && XSearchBarPosition.isOutOfTheWay(p.thisObject as View)) p.result = statusBar(p.thisObject as View) }
        h.after(getBottom) { p -> if (depth()[0] > 0 && XSearchBarPosition.isOutOfTheWay(p.thisObject as View)) p.result = statusBar(p.thisObject as View) }
    }
}

/**
 * Fixes of Maps' own bugs, from Morphe's Stock Google Maps bug fixes patch. Those that work on views need nothing of
 * Maps' code, and are always there:
 * - The search badges' edge: the badge list starts 12 dp in from the screen's edge, and Android's stretch effect,
 *   drawn when the row is pulled past its end, clips to the list's bounds, so the leftmost badge was cut off in a
 *   straight line until the row was let go. The extension moves that space into the list's own padding, so the list
 *   reaches the edge and the badges rest where they did.
 * - The badges' outline, which the search box above them does not have: set to 0 on each badge, and the buttons this
 *   module adds follow.
 *
 * - The sound button's speaker icons: Maps draws the arcs of their SVG paths wrong, which leaves a stray speck inside
 *   the outer sound wave. The module cannot add the fixed copies Morphe's patch does to Maps' resources: it hands
 *   Maps the fixed SVG, arcs written as curves, as the raw resource is opened.
 *
 * Each of the others hooks Maps' code, and is left out where this Maps does not have it, without the rest:
 * - The search box's older style, which Maps draws while it has none of its server's parameters (the first launch
 *   after installing or clearing its data): a shape filled with mod_grey900_with_elevation_3 and outlined with
 *   mod_grey950. The method that picks the box's background makes it twice with one factory, which takes the fill,
 *   the outline's color, the outline's width and the corner radius. While the method runs, the factory gets a width
 *   of 0.
 * - The dark theme on the first launch: Maps keeps whether an activity is dark in its own state, which its colors
 *   follow, but sets that state only in onStart. The map's container, colored when the activity sets its layout, was
 *   white for a sixth of a second before the dark map. The state is set the way onStart sets it, right after the
 *   activity's fields are injected (the call Morphe's patch comes after), which is before the layout: the controller
 *   is had from the activity's own provider of it. (Morphe's patch also sets it right after onCreate applies the
 *   saved theme, which a hook cannot reach.)
 */
object BadgeEdge : HookFeature {
    override val key = "morphe_stock_bug_fixes"

    override fun resolve(r: R): T {
        val t = mutableMapOf("views" to "")
        try {
            t += searchBoxStyle(r)
        } catch (e: Missing) {
            Log.i("stock bug fixes: the search box's older style is not in this Maps: ${e.message}")
        }
        try {
            t += darkModeEarly(r)
        } catch (e: Missing) {
            Log.i("stock bug fixes: the dark theme's early state is not in this Maps: ${e.message}")
        }
        return t
    }

    private fun darkModeEarly(r: R): T {
        // The controller's update of whether an activity is dark, which traces itself under this name.
        val update = r.bridge.findMethod {
            matcher {
                usingStrings("DarkModeControllerImpl.updateDarkModeEnabledInActivity")
                returnType("boolean")
                paramTypes("android.app.Activity")
            }
        }.singleOrNull() ?: missing("the dark mode controller's update not found")
        val controller = dJ(update.className)
        // The activity's onCreate applies the saved theme: it reads it from the controller, and hands it back.
        val onCreate = r.bridge.findMethod {
            matcher { name("onCreate"); usingStrings("DarkModeControllerImpl.onCreate") }
        }.singleOrNull() ?: missing("the activity's onCreate not found")
        val code = r.code.instructions(onCreate.descriptor) ?: missing("onCreate's code not found")
        val apply = code.indices.singleOrNull { i ->
            val called = Bytecode.method(code[i])
            val read = Bytecode.method(code.getOrNull(i - 2) ?: return@singleOrNull false)
            code[i].opcode == Opcode.INVOKE_VIRTUAL && called?.definingClass == controller &&
                called.returnType == "V" && called.parameterTypes.size == 1 &&
                read?.definingClass == controller && read.parameterTypes.isEmpty() &&
                read.returnType == called.parameterTypes.single().toString()
        } ?: missing("onCreate applies its theme in an unexpected way")
        // The activity injects its fields in a section the trace label "GmmActivity:onCreate:inject" opens: the call
        // between that and the section's close, which takes nothing, is the injection.
        val label = code.indexOfFirst {
            ((it as? ReferenceInstruction)?.reference as? com.android.tools.smali.dexlib2.iface.reference.StringReference)
                ?.string == "GmmActivity:onCreate:inject"
        }
        val close = if (label < 0) -1 else (label + 1 until code.size).firstOrNull {
            val called = Bytecode.method(code[it])
            code[it].opcode == Opcode.INVOKE_INTERFACE && called?.name == "close" && called.parameterTypes.isEmpty()
        } ?: -1
        val inject = if (close < 0) emptyList() else (label + 1 until close).mapNotNull { i ->
            Bytecode.method(code[i])?.takeIf {
                code[i].opcode == Opcode.INVOKE_VIRTUAL && it.parameterTypes.isEmpty() && it.returnType == "V"
            }
        }
        val injection = inject.singleOrNull() ?: missing("onCreate injects its fields in an unexpected way")
        val register = (code[apply] as FiveRegisterInstruction).registerC
        // check-cast vC, controller; before it, iget-object vC, vThis, <the activity's provider of it>; invoke-interface get.
        val cast = (apply - 1 downTo 0).firstOrNull {
            code[it].opcode == Opcode.CHECK_CAST && (code[it] as OneRegisterInstruction).registerA == register
        } ?: missing("the controller is not cast")
        val providerIndex = (cast - 1 downTo 0).firstOrNull {
            code[it].opcode == Opcode.IGET_OBJECT && (code[it] as TwoRegisterInstruction).registerA == register
        } ?: missing("onCreate gets the controller in an unexpected way")
        val provider = (code[providerIndex] as ReferenceInstruction).reference as FieldReference
        val get = Bytecode.method(code[providerIndex + 1])
        if (code[providerIndex + 1].opcode != Opcode.INVOKE_INTERFACE || get == null) {
            missing("onCreate gets the controller in an unexpected way")
        }
        return mapOf(
            "darkUpdate" to update.descriptor,
            "darkInject" to Bytecode.descriptor(injection),
            "darkProvider" to "${provider.definingClass}->${provider.name}:${provider.type}",
            "darkGet" to Bytecode.descriptor(get),
        )
    }

    private fun searchBoxStyle(r: R): T {
        val fill = r.id("color", "mod_grey900_with_elevation_3")
        val outline = r.id("color", "mod_grey950")
        val picker = r.bridge.findMethod { matcher { usingNumbers(fill, outline) } }.singleOrNull()
            ?: missing("expected one method that picks the box's background")
        val code = r.code.instructions(picker.descriptor) ?: missing("the picker's code not found")
        // invoke-static { fill, outline color, outline width, radius }, factory(A, A, B, B)R; move-result-object
        val calls = code.indices.filter { i ->
            val types = Bytecode.method(code[i])?.parameterTypes?.map(CharSequence::toString)
            code[i].opcode == Opcode.INVOKE_STATIC && types?.size == 4 &&
                types[0] == types[1] && types[2] == types[3] && types[0] != types[2] &&
                code.getOrNull(i + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
        }
        val factory = calls.map { Bytecode.method(code[it])!! }.distinctBy(Bytecode::descriptor).singleOrNull()
            ?: missing("the box's outlined shape is made in an unexpected way")
        if (calls.size != 2) missing("expected the outlined shape twice, found ${calls.size}")
        val dimension = factory.parameterTypes[2].toString()
        // The widths are dimensions made from a number: new-instance, invoke-direct <init>(I).
        val width = code.mapNotNull { insn ->
            val made = Bytecode.method(insn)
            made?.definingClass?.takeIf { type ->
                insn.opcode == Opcode.INVOKE_DIRECT && made.name == "<init>" &&
                    made.parameterTypes.map(CharSequence::toString) == listOf("I") &&
                    r.code.classDef(type)?.interfaces?.contains(dimension) == true
            }
        }.distinct().singleOrNull() ?: missing("the outline's width is made in an unexpected way")
        return mapOf("picker" to picker.descriptor, "factory" to Bytecode.descriptor(factory), "width" to width)
    }

    override fun install(h: H, t: T) {
        XStockBugFixes.registerViewFixes(h.app)
        installSoundIcons(h)
        t["picker"]?.let { installSearchBoxStyle(h, t) }
        t["darkUpdate"]?.let { installDarkModeEarly(h, t) }
    }

    /** Resources.openRawResource(int) opens through this one, so it is the one hook. */
    private fun installSoundIcons(h: H) {
        val open = android.content.res.Resources::class.java.getMethod(
            "openRawResource", Integer.TYPE, android.util.TypedValue::class.java,
        )
        h.after(open) { p ->
            val stream = p.result as? java.io.InputStream ?: return@after
            p.result = XStockBugFixes.soundIconSvg(p.args[0] as Int, stream)
        }
    }

    private fun installSearchBoxStyle(h: H, t: T) {
        val factory = h.method(t.getValue("factory"))
        val zeroWidth = h.cls(jD(t.getValue("width"))).getDeclaredConstructor(Integer.TYPE).apply { isAccessible = true }
        val inside = ThreadLocal<IntArray>()
        fun depth() = inside.get() ?: IntArray(1).also(inside::set)
        val pick = h.method(t.getValue("picker"))
        h.before(pick) { depth()[0]++ }
        h.after(pick) { depth()[0]-- }
        h.before(factory) { p ->
            if (depth()[0] > 0 && XStockBugFixes.fixesOn()) p.args[2] = zeroWidth.newInstance(0)
        }
    }

    private fun installDarkModeEarly(h: H, t: T) {
        val update = h.method(t.getValue("darkUpdate"))
        val provider = h.field(t.getValue("darkProvider"))
        val get = h.method(t.getValue("darkGet"))
        var done: java.lang.ref.WeakReference<Activity>? = null
        // Right after the activity's fields are injected, which comes before the layout: the map's container is not
        // yet colored.
        fun early(activity: Activity) {
            if (activity.javaClass.name != "com.google.android.maps.MapsActivity" || done?.get() === activity) return
            done = java.lang.ref.WeakReference(activity)
            if (!XStockBugFixes.fixesOn()) return
            val controller = provider.get(activity)?.let { get.invoke(it) } ?: return
            update.invoke(controller, activity)
        }
        h.after(h.method(t.getValue("darkInject"))) { p -> (p.thisObject as? Activity)?.let(::early) }
    }
}

/**
 * Round map buttons: the locate button is drawn as the small round button the compass and the Layers button use,
 * instead of Maps' large rounded square, as Morphe's Move search bar to the bottom patch does. Inside the locate
 * button's composable, the call to the large button goes to the round one, with the compass' style.
 */
object RoundMapButtons : HookFeature {
    override val key = "round_map_buttons"
    private const val LOCATE_BUTTON_KEY = -1991534070
    private const val COMPASS_BUTTON_KEY = -815733917

    private fun range(code: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>, size: Int) =
        code.withIndex().firstOrNull { (_, i) -> i.opcode == Opcode.INVOKE_STATIC_RANGE && Bytecode.method(i)?.parameterTypes?.size == size }

    override fun resolve(r: R): T {
        val compass = r.bridge.findMethod { matcher { usingNumbers(COMPASS_BUTTON_KEY); returnType("void"); paramCount(3) } }
            .singleOrNull() ?: missing("compass button")
        val compassCode = r.code.instructions(compass.descriptor) ?: missing("compass code")
        val (roundIndex, roundCall) = range(compassCode, 12) ?: missing("the compass draws no round button")
        val round = Bytecode.method(roundCall)!!
        val styleOwnerPrefix = round.parameterTypes[3].toString().dropLast(2)
        val style = compassCode.subList(0, roundIndex).mapNotNull { i ->
            ((i as? ReferenceInstruction)?.reference as? FieldReference)?.takeIf { i.opcode == Opcode.SGET_OBJECT }
        }.singleOrNull { it.type == it.definingClass && it.definingClass.startsWith(styleOwnerPrefix) } ?: missing("compass style")

        val locate = r.bridge.findMethod { matcher { usingNumbers(LOCATE_BUTTON_KEY) } }.singleOrNull() ?: missing("locate button")
        val locateCode = r.code.instructions(locate.descriptor) ?: missing("locate code")
        val key = locateCode.indexOfFirst { (it as? com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction)?.wideLiteral == LOCATE_BUTTON_KEY.toLong() }
        val large = range(locateCode.drop(maxOf(0, key)), 9)?.value?.let(Bytecode::method) ?: missing("the locate button draws no button")
        val shared = mapOf(0 to 0, 1 to 1, 2 to 5, 5 to 8, 6 to 9)
        if (shared.any { (l, s) -> large.parameterTypes[l].toString() != round.parameterTypes[s].toString() }) missing("button shapes changed")
        return mapOf(
            "locate" to locate.descriptor, "large" to Bytecode.descriptor(large), "round" to Bytecode.descriptor(round),
            "style" to "${style.definingClass}->${style.name}:${style.type}",
        )
    }

    override fun install(h: H, t: T) {
        val locate = h.method(t.getValue("locate"))
        val large = h.method(t.getValue("large"))
        val round = h.method(t.getValue("round"))
        val style = h.field(t.getValue("style"))
        val inside = ThreadLocal<IntArray>()
        fun depth() = inside.get() ?: IntArray(1).also(inside::set)
        h.before(locate) { depth()[0]++ }
        h.after(locate) { depth()[0]-- }
        h.before(large) { p ->
            if (depth()[0] <= 0) return@before
            val a = p.args
            // tap, modifier, flag, style, border, content, label, badge, logging, composer, and two bit masks.
            round.invoke(null, a[0], a[1], false, style.get(null), null, a[2], null, null, a[5], a[6], 0x30c00, 0xd4)
            p.result = null
        }
    }
}
