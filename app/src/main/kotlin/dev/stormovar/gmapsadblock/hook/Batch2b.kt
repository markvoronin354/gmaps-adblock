package dev.stormovar.gmapsadblock.hook

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.io.Serializable
import java.lang.reflect.Modifier
import app.mapsmorphe.extension.NavigationSpeed as XNavigationSpeed
import app.mapsmorphe.extension.NavGeminiButton as XNavGeminiButton
import app.mapsmorphe.extension.NavRefreshRate as XNavRefreshRate
import app.mapsmorphe.extension.NavigationButtons as XNavigationButtons
import app.mapsmorphe.extension.PowerSavingMode as XPowerSavingMode
import app.mapsmorphe.extension.PowerSavingOptions as XPowerSavingOptions
import app.mapsmorphe.extension.SearchBadges as XSearchBadges
import app.mapsmorphe.extension.SearchSort as XSearchSort

private fun desc(javaName: String) = "L" + javaName.replace('.', '/') + ";"
private fun javaName(descriptor: String) = descriptor.removePrefix("L").removeSuffix(";").replace('/', '.')
private fun strings(code: List<com.android.tools.smali.dexlib2.iface.instruction.Instruction>) =
    code.mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }
private fun field(insn: com.android.tools.smali.dexlib2.iface.instruction.Instruction) =
    (insn as? ReferenceInstruction)?.reference as? FieldReference

/**
 * Power saving mode: opens Maps' black power saving navigation screen when the screen turns off during navigation,
 * with its options (the map's frame rate, the normal screen near turns) and the speed and speed limit on it.
 * Each part is found on its own; the screen itself needs none of Maps' code.
 */
object PowerSaving : HookFeature {
    override val key = "morphe_power_saving_mode"
    private const val MPS_TO_MPH_BITS = 0x400f29f7

    override fun resolve(r: R): T {
        val t = mutableMapOf("screen" to "")
        runCatching { speed(r, t) }.onFailure { Log.i("power saving: speed not found: ${it.message}") }
        runCatching { frameRate(r, t) }.onFailure { Log.i("power saving: frame rate not found: ${it.message}") }
        runCatching { progress(r, t) }.onFailure { Log.i("power saving: route progress not found: ${it.message}") }
        return t
    }

    private fun speed(r: R, t: MutableMap<String, String>) {
        val speeds = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramTypes("float")
                usingNumbers(2.2369363f)
            }
        }
        for (speed in speeds) {
            val def = r.code.classDef(desc(speed.className)) ?: continue
            val limit = def.methods.firstOrNull { m ->
                val p = m.parameterTypes.map { it.toString() }
                if (m.returnType != "V" || p.size != 2 || p[0] != "I") return@firstOrNull false
                val units = p[1]
                m.implementation?.instructions?.mapNotNull { i ->
                    field(i)?.takeIf { i.opcode == Opcode.SGET_OBJECT && it.definingClass == units && it.type == units }?.name
                }.orEmpty().toSet().size >= 2
            } ?: continue
            val hasLiteral = def.methods.any { m ->
                m.name == speed.name && m.implementation?.instructions?.any { (it as? NarrowLiteralInstruction)?.narrowLiteral == MPS_TO_MPH_BITS } == true
            }
            if (!hasLiteral) continue
            t["speed"] = speed.descriptor
            t["limit"] = Bytecode.descriptor(limit.definingClass, limit.name, limit.parameterTypes, limit.returnType)
            return
        }
        missing("speed methods")
    }

    private fun frameRate(r: R, t: MutableMap<String, String>) {
        val limiter = r.bridge.findMethod { matcher { usingStrings("  targetFrameRate: ", "  targetFrameTimeMs: ") } }
            .map { it.className }.distinct().singleOrNull() ?: missing("frame limiter")
        val setter = r.code.classDef(desc(limiter))?.methods?.singleOrNull { m ->
            val code = m.implementation?.instructions?.toList() ?: return@singleOrNull false
            val literals = code.mapNotNull { (it as? WideLiteralInstruction)?.wideLiteral }
            m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf("J") &&
                30L in literals && 1000L in literals && code.any { it.opcode == Opcode.DIV_LONG_2ADDR }
        } ?: missing("frame rate setter")
        val setterDesc = Bytecode.descriptor(setter.definingClass, setter.name, setter.parameterTypes, setter.returnType)
        t["limiterSetter"] = setterDesc
        val controller = r.bridge.findMethod { matcher { usingStrings("Invalid parameter %s in setMinAdaptiveFrameRate.") } }
            .map { it.className }.distinct().singleOrNull() ?: return
        val target = r.code.classDef(desc(controller))?.methods?.singleOrNull { m ->
            m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf("I") &&
                m.implementation?.instructions?.any { i -> Bytecode.method(i)?.let { Bytecode.descriptor(it) } == setterDesc } == true
        } ?: return
        t["controllerTarget"] = Bytecode.descriptor(target.definingClass, target.name, target.parameterTypes, target.returnType)
    }

    /** The guided route's progress: the state's constructor casts it once; it comes from a call just before. */
    private fun progress(r: R, t: MutableMap<String, String>) {
        val dump = r.bridge.findMethod {
            matcher {
                name("toString")
                returnType("java.lang.String")
                paramCount(0)
                usingStrings("curStep", "metersToNextStep", "secondsToNextStep", "isOnRoute")
            }
        }.singleOrNull() ?: missing("route progress dump")
        val progress = desc(dump.className)
        val code = r.code.instructions(dump.descriptor) ?: missing("dump code")
        fun read(label: String, opcode: Opcode): FieldReference {
            val at = code.indexOfFirst { i -> ((i as? ReferenceInstruction)?.reference as? StringReference)?.string?.contains(label) == true }
            return (at - 1 downTo 0).firstNotNullOfOrNull { j ->
                field(code[j])?.takeIf { code[j].opcode == opcode && it.definingClass == progress }
            } ?: missing("progress field for $label")
        }
        val meters = read("metersToNextStep", Opcode.IGET)
        val onRoute = read("isOnRoute", Opcode.IGET_BOOLEAN)
        val step = read("curStep", Opcode.IGET_OBJECT)

        val state = r.bridge.findMethod {
            matcher { usingStrings("routes size == route states size", "selected route == guided route") }
        }.singleOrNull { it.isConstructor } ?: missing("navigation state constructor")
        val stateCode = r.code.instructions(state.descriptor) ?: missing("state code")
        val casts = stateCode.withIndex().filter { (_, i) ->
            i.opcode == Opcode.CHECK_CAST && ((i as ReferenceInstruction).reference as TypeReference).type == progress
        }
        val (at, cast) = casts.singleOrNull() ?: missing("progress cast ${casts.size} times")
        val register = (cast as OneRegisterInstruction).registerA
        val source = (at - 1 downTo maxOf(1, at - 6)).firstOrNull { Bytecode.isMoveResultObject(stateCode[it], register) }
            ?.let { Bytecode.method(stateCode[it - 1]) } ?: missing("progress source call")
        if (isPlatformOrPrimitive(javaName(source.definingClass))) missing("progress comes from ${source.definingClass}")
        t["progress"] = progress
        t["state"] = state.descriptor
        t["progressSource"] = Bytecode.descriptor(source)
        t["meters"] = meters.name
        t["onRoute"] = onRoute.name
        t["step"] = step.name
    }

    override fun install(h: H, t: T) {
        XPowerSavingMode.register(h.app)
        t["speed"]?.let { d -> h.before(h.method(d)) { XNavigationSpeed.speed(it.args[0] as Float) } }
        t["limit"]?.let { d -> h.before(h.method(d)) { XNavigationSpeed.limit(it.args[0] as Int, it.args[1]) } }
        t["limiterSetter"]?.let { d -> h.before(h.method(d)) { it.args[0] = XPowerSavingOptions.map(it.args[0] as Long) } }
        t["controllerTarget"]?.let { d ->
            val m = h.method(d)
            XPowerSavingOptions.targetMethod = m
            h.before(m) { it.args[0] = XPowerSavingOptions.map(it.thisObject, it.args[0] as Int) }
        }
        if (t["progress"] != null) {
            val progress = h.cls(javaName(t.getValue("progress")))
            fun f(name: String) = progress.getDeclaredField(name).apply { isAccessible = true }
            val meters = f(t.getValue("meters"))
            val onRoute = f(t.getValue("onRoute"))
            val step = f(t.getValue("step"))
            val inside = ThreadLocal<IntArray>()
            fun depth() = inside.get() ?: IntArray(1).also(inside::set)
            val state = h.member(t.getValue("state"))
            h.before(state) { depth()[0]++ }
            h.after(state) { depth()[0]-- }
            h.after(h.method(t.getValue("progressSource"))) { p ->
                val result = p.result
                if (depth()[0] > 0 && progress.isInstance(result)) {
                    XPowerSavingOptions.toNextStep(meters.getInt(result), step.get(result), onRoute.getBoolean(result))
                }
            }
        }
    }
}

/** The badges under the search box: the ones switched off (Ask Maps and many categories by default) are left out. */
object SearchBadges : HookFeature {
    override val key = "search_badges"

    override fun resolve(r: R): T {
        val row = r.bridge.findClass { matcher { usingStrings("HomeAssistiveShortcutsRowViewModelImpl") } }.singleOrNull()
            ?: missing("search badge row not found")
        val getters = row.methods.filter {
            it.isMethod && it.returnTypeName == "java.util.List" && it.paramCount == 0 && !Modifier.isAbstract(it.modifiers)
        }
        val getter = getters.singleOrNull() ?: missing("expected one list of badges, found ${getters.size}")
        return mapOf("getter" to getter.descriptor)
    }

    override fun install(h: H, t: T) {
        XSearchBadges.filterOnly = true
        val copyOf = h.cls("com.google.common.collect.ImmutableList").getMethod("copyOf", java.util.Collection::class.java)
        val getter = h.method(t.getValue("getter"))
        h.before(getter) { XSearchBadges.setRow(it.thisObject) }
        h.after(getter) { p ->
            val list = p.result as? List<*> ?: return@after
            val filtered = XSearchBadges.filter(list)
            if (filtered !== list) p.result = copyOf.invoke(null, filtered)
        }
    }
}

/**
 * Sorts search results by distance unless another order is chosen, as a tap on "Distance" does: the sort
 * dropdown's view model, the filter chips' panel and the chosen filters report to the extension.
 */
object SortByDistance : HookFeature {
    override val key = "morphe_sort_by_distance"

    override fun resolve(r: R): T {
        val refinementType = r.enumWith("UNKNOWN_REFINEMENT_TYPE", "SORT", "OPENING_HOURS").name
        val sortField = r.cls(refinementType).let { e ->
            val sort = e.enumConstants!!.first { (it as Enum<*>).name == "SORT" }
            e.declaredFields.first { f -> Modifier.isStatic(f.modifiers) && f.type == e && runCatching { f.isAccessible = true; f.get(null) }.getOrNull() === sort }
        }
        val sortFieldDesc = "${desc(refinementType)}->${sortField.name}:${desc(refinementType)}"

        val refinements = r.bridge.findMethod {
            matcher {
                returnType("java.util.List")
                paramTypes(refinementType)
            }
        }.map { it.className }.distinct().filter { c ->
            val cls = r.clsOrNull(c) ?: return@filter false
            Serializable::class.java.isAssignableFrom(cls) && cls.declaredMethods.any { m ->
                val p = m.parameterTypes
                m.returnType == Void.TYPE && p.size == 3 && p[0] == Int::class.javaPrimitiveType && p[2] == Int::class.javaPrimitiveType &&
                    !p[1].isPrimitive && !p[1].name.startsWith("java.")
            }
        }.singleOrNull() ?: missing("search refinements class not found")
        val refDef = r.code.classDef(desc(refinements)) ?: missing("refinements code")
        val clear = refDef.methods.firstOrNull { m ->
            m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf("I") &&
                m.implementation?.instructions?.any { i -> Bytecode.method(i)?.let { it.definingClass == "Ljava/util/Set;" && it.name == "clear" } == true } == true
        } ?: missing("refinements clear")
        val chosen = refDef.methods.firstOrNull { m ->
            m.returnType == "Ljava/util/Set;" && m.parameterTypes.map { it.toString() } == listOf("I")
        } ?: missing("refinements chosen values")
        val chosenDesc = Bytecode.descriptor(chosen.definingClass, chosen.name, chosen.parameterTypes, chosen.returnType)

        val sortUpdate = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramTypes(refinements)
                addUsingField(sortFieldDesc)
                addInvoke(chosenDesc)
            }
        }.firstOrNull() ?: missing("sort view model not found")

        // The chips' panel: apply(filters, x) hands the filters to a listener (filters, type, interaction);
        // update(filters) calls another method of its own that takes the filters.
        val refDesc = desc(refinements)
        val panelUpdate = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramTypes(refinements, null)
            }
        }.firstNotNullOfOrNull { apply ->
            val code = r.code.instructions(apply.descriptor) ?: return@firstNotNullOfOrNull null
            val hands = code.any { i ->
                (i.opcode == Opcode.INVOKE_INTERFACE || i.opcode == Opcode.INVOKE_INTERFACE_RANGE) &&
                    Bytecode.method(i)?.parameterTypes?.map { it.toString() }?.let { it.size == 3 && it[0] == refDesc } == true
            }
            if (!hands) return@firstNotNullOfOrNull null
            val owner = desc(apply.className)
            r.code.classDef(owner)?.methods?.firstOrNull { m ->
                m.returnType == "V" && m.parameterTypes.map { it.toString() } == listOf(refDesc) &&
                    m.implementation?.instructions?.any { i ->
                        Bytecode.method(i)?.let { it.definingClass == owner && it.parameterTypes.map { p -> p.toString() } == listOf(refDesc) } == true
                    } == true
            }?.let { Bytecode.descriptor(it.definingClass, it.name, it.parameterTypes, it.returnType) }
        }

        val t = mutableMapOf(
            "clear" to Bytecode.descriptor(clear.definingClass, clear.name, clear.parameterTypes, clear.returnType),
            "sortUpdate" to sortUpdate.descriptor,
        )
        if (panelUpdate != null) t["panelUpdate"] = panelUpdate else Log.i("sort by distance: filter panel not found")
        return t
    }

    override fun install(h: H, t: T) {
        h.before(h.method(t.getValue("clear"))) { p ->
            XSearchSort.clear(p.thisObject, p.args[0] as Int)
            p.result = null
        }
        val sortUpdate = h.method(t.getValue("sortUpdate"))
        h.before(sortUpdate) { XSearchSort.sortOptionsUpdating(it.args[0]) }
        h.after(sortUpdate) { XSearchSort.sortOptionsReady(it.thisObject) }
        t["panelUpdate"]?.let { d ->
            val m = h.method(d)
            h.before(m) { XSearchSort.filtersUpdating(it.args[0]) }
            h.after(m) { XSearchSort.filtersUpdated(it.thisObject) }
        }
    }
}

/**
 * The round buttons on the right of the navigation screen: hide the ones switched off, and add the power saving moon.
 * The extension follows Maps' screens itself; it only needs the screen listener power saving mode registers.
 */
object NavigationButtons : HookFeature {
    override val key = "navigation_buttons"
    override fun resolve(r: R): T = mapOf("none" to "")
    override fun install(h: H, t: T) {
        XNavigationButtons.enable()
        XPowerSavingMode.register(h.app)
    }
}

/** The Gemini button in the navigation footer: found in the view tree and kept invisible. Needs none of Maps' code. */
object NavGeminiButton : HookFeature {
    override val key = "hide_nav_gemini"
    override fun resolve(r: R): T = mapOf("none" to "")
    override fun install(h: H, t: T) = XNavGeminiButton.register(h.app)
}

/** The refresh rate of the navigation screen: the window's own request, so it needs none of Maps' code. */
object NavRefreshRate : HookFeature {
    override val key = "nav_refresh_cap"
    override fun resolve(r: R): T = mapOf("none" to "")
    override fun install(h: H, t: T) = XNavRefreshRate.register(h.app)
}
