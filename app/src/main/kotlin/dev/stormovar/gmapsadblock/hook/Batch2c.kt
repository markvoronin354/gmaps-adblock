package dev.stormovar.gmapsadblock.hook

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
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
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

        // The Layers menu: a static (Z) factory called next to a PopupWindow, its result shown by a V(1 arg) method.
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
        menus.singleOrNull()?.let { (f, s) -> t["layersFactory"] = f; t["layersShow"] = s } ?: Log.i("driving screen: Layers menu found ${menus.size} times")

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
 * the top. Unlike the Morphe patch, the compass and Layers button stay where Maps puts them.
 */
object BottomSearchBar : HookFeature {
    override val key = "morphe_search_bar_at_bottom"
    private const val DIRECTIONS_ENTRY_KEY = 116191555L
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
        return t
    }

    override fun install(h: H, t: T) {
        MorpheSettings.markPatched("SearchBarPosition")
        app.mapsmorphe.extension.SearchBarPosition.register(h.app)
        t["logo"]?.let { name ->
            val z = java.lang.Boolean.TYPE
            h.before(h.cls(name).getDeclaredConstructor(z, z)) { p ->
                p.args[0] = app.mapsmorphe.extension.SearchBarPosition.logoVisible(p.args[0] as Boolean)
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
                    p.args[1] = app.mapsmorphe.extension.SearchBarPosition.directionsShown(p.args[1])
                }
            }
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
        h.after(getTop) { p -> if (depth()[0] > 0 && app.mapsmorphe.extension.SearchBarPosition.isOutOfTheWay(p.thisObject as View)) p.result = 0 }
        h.after(getBottom) { p -> if (depth()[0] > 0 && app.mapsmorphe.extension.SearchBarPosition.isOutOfTheWay(p.thisObject as View)) p.result = 0 }
    }
}
