package dev.stormovar.gmapsadblock.hook

import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType

object Features {
    val all: List<HookFeature> = listOf(
        PromotedPins, SponsoredResults, PlaceSheetAd,
        AskMaps, OrderButtons, AddPlaceRows, BusinessRow, PromoPopups, ScreenshotShare, LocalVibe, MapsLogo,
        VoiceButton, LensButton,
        FollowPhoneTheme, HighRefreshRate, NavRefreshRate,
        ThemeSync, SearchBoxClear, KeepAccountSheet, ProfileMenu, NavigationBar,
        PowerSaving, SearchBadges, SortByDistance,
        OledMap, DrivingButton, DrivingScreen, ReportButton, NavigationButtons, NavGeminiButton, BottomSearchBar,
        FloatingTheme, CameraCutout, SearchShortcuts, SearchBarIcon, MapsSettingsStyle, Proxy, SpeedingChime, ExternalDataFeature, MapLabels, AvoidFlock, RemoveTelemetry, DrivingShortcut, RoundMapButtons,
        BadgeEdge,
    )
}

/**
 * Client parameter groups: the server turns features on with groups of parameters, looked up with
 * `ClientParameters.get(Group) -> GroupValue`, Group being an enum that keeps its constant names.
 * Answering a group as if the server had not sent it gives every reader, the Java side and the map
 * renderer's copy alike, the group's default parameters, in which the feature is off.
 */
object ParamGroups {
    /**
     * Several enums can have a constant with the group's name (the Morphe notes count three for PROMOTED_PLACES):
     * every one that has a lookup is hooked, entries numbered 0, 1, ...
     */
    fun resolve(r: R, group: String): T {
        val all = r.enumsWith(group)
        val t = mutableMapOf("group" to group)
        var n = 0
        for (e in all) {
            val one = runCatching { resolveFor(r, group, listOf(e)) }.getOrNull() ?: continue
            t["enum.$n"] = one.getValue("enum")
            t["lookups.$n"] = one.getValue("lookups")
            n++
        }
        if (n == 0) missing("no parameter lookup for $group among ${all.map { it.name }}")
        return t
    }

    private fun resolveFor(r: R, group: String, enums: List<org.luckypray.dexkit.result.ClassData>): T {
        for (e in enums) {
            val takers = r.bridge.findMethod { matcher { paramTypes(e.name) } }
                .filter { it.isMethod && r.isProtoMessage(it.returnTypeName) }
            // The interface method and its implementations share name and return type.
            val groups = takers.groupBy { it.name + "->" + it.returnTypeName }
                .filterValues { g -> g.any { Modifier.isAbstract(it.modifiers) } }
            val impls = groups.values.singleOrNull()?.filter { !Modifier.isAbstract(it.modifiers) } ?: continue
            if (impls.isEmpty()) continue
            return mapOf("enum" to e.name, "group" to group, "lookups" to joined(impls.map { it.descriptor }))
        }
        // Every reader of a group loads its constant and passes it straight to the lookup.
        for (e in enums) {
            val enumClass = r.clsOrNull(e.name) ?: continue
            val constant = enumClass.enumConstants?.firstOrNull { (it as Enum<*>).name == group } ?: continue
            val field = enumClass.declaredFields.firstOrNull { f ->
                Modifier.isStatic(f.modifiers) && f.type == enumClass && runCatching { f.isAccessible = true; f.get(null) }.getOrNull() === constant
            } ?: continue
            val fieldDescriptor = "L${e.name.replace('.', '/')};->${field.name}:L${e.name.replace('.', '/')};"
            val readers = r.bridge.findMethod { matcher { addUsingField(fieldDescriptor) } }
            val gets = readers.flatMap { it.invokes }.filter {
                it.isMethod && it.paramTypeNames == listOf(e.name) && r.isProtoMessage(it.returnTypeName)
            }.distinctBy { it.descriptor }
            val get = gets.groupingBy { it.name + "->" + it.returnTypeName }.eachCount().maxByOrNull { it.value }?.key
                ?: continue
            val (name, returnType) = get.split("->")
            val impls = r.bridge.findMethod {
                matcher {
                    name(name)
                    paramTypes(e.name)
                    returnType(returnType)
                }
            }.filter { !Modifier.isAbstract(it.modifiers) }
            if (impls.isEmpty()) continue
            return mapOf("enum" to e.name, "group" to group, "lookups" to joined(impls.map { it.descriptor }))
        }
        missing("no parameter lookup for $group among ${enums.map { it.name }}")
    }

    fun install(h: H, t: T) {
        var hooked = 0
        var n = 0
        while (t.containsKey("enum.$n")) {
            hooked += installFor(h, t.getValue("enum.$n"), t.getValue("group"), list(t, "lookups.$n"))
            n++
        }
        if (hooked == 0) error("no parameter lookup could be hooked")
    }

    private fun installFor(h: H, enumName: String, groupName: String, lookups: List<String>): Int {
        @Suppress("UNCHECKED_CAST")
        val enumClass = h.cls(enumName) as Class<out Enum<*>>
        val names = groupName.split("|").toSet()
        val groups: Set<Any> = enumClass.enumConstants!!.filter { it.name in names }.toSet()
        if (groups.isEmpty()) return 0
        var hooked = 0
        for (d in lookups) {
            try {
                val m = h.method(d)
                // A forwarding class whose lookup is inherited from an abstract base: nothing to hook there.
                if (Modifier.isAbstract(m.modifiers)) continue
                val valueType = m.returnType
                // The message's default instance: its static field of its own type (the first one set, if R8 left several).
                val default = valueType.declaredFields
                    .filter { Modifier.isStatic(it.modifiers) && it.type == valueType }
                    .firstNotNullOfOrNull { f -> f.isAccessible = true; f.get(null) }
                    ?: error("no default instance in ${valueType.name}")
                val told = java.util.concurrent.atomic.AtomicBoolean()
                h.before(m) {
                    val asked = it.args[0]
                    if (asked != null && asked in groups) {
                        it.result = default
                        if (told.compareAndSet(false, true)) Log.i("answered $asked as unsent (${m.declaringClass.name}.${m.name})")
                    }
                }
                hooked++
            } catch (e: Throwable) {
                Log.e("parameter lookup $d could not be hooked", e)
            }
        }
        Log.i("$groupName: ${enumName}: $hooked lookups hooked")
        return hooked
    }
}

object PromotedPins : HookFeature {
    override val key = "promoted_pins"
    private val AD_LIKE = Regex("PROMOT|SPONSOR|(^|_)ADS?(_|$)|ADVERT|PIN_AD|LOCAL_AD")

    override fun resolve(r: R): T {
        val t = ParamGroups.resolve(r, "PROMOTED_PLACES").toMutableMap()
        // Every group named for promoted content, in each enum the lookups take; the other ad-like names are logged.
        val promoted = linkedSetOf("PROMOTED_PLACES")
        var n = 0
        while (t.containsKey("enum.$n")) {
            val names = r.clsOrNull(t.getValue("enum.$n"))?.enumConstants?.map { (it as Enum<*>).name }.orEmpty()
            Log.i("promoted pins: ad-like groups in ${t["enum.$n"]}: ${names.filter { AD_LIKE.containsMatchIn(it) }}")
            promoted += names.filter { "PROMOT" in it }
            n++
        }
        t["group"] = joined(promoted)
        runCatching {
            r.bridge.findMethod { matcher { usingStrings("ListPromotedPinAds") } }.forEach { m ->
                Log.i("promoted pins: ListPromotedPinAds used by ${m.descriptor}, called from ${m.callers.take(5).map { it.descriptor }}")
            }
            r.bridge.findClass { matcher { usingStrings("PromotedPin") } }.take(10).forEach { c -> Log.i("promoted pins: class ${c.name} mentions PromotedPin") }
        }
        return t
    }

    override fun install(h: H, t: T) = ParamGroups.install(h, t)
}

/**
 * Search results are filtered where the list is built (SearchListViewModelImpl.createOrUpdateLayoutItems):
 * a row is sponsored when the server marks it so (its logging params say visual element 239189), or when
 * its place has an ad label (`getPlaceViewModel().getAdLabelType() != 1`).
 */
object SponsoredResults : HookFeature {
    override val key = "sponsored_results"
    private const val SPONSORED_ELEMENT = "dataElement=239189"
    private const val AD_LABEL_TYPE_NONE = 1

    override fun resolve(r: R): T {
        val m = r.bridge.findMethod {
            matcher { usingStrings("SearchListViewModelImpl.createOrUpdateLayoutItems") }
        }.singleOrNull() ?: missing("createOrUpdateLayoutItems not found")
        val fields = m.usingFields
            .filter { it.usingType == FieldUsingType.Read }
            .map { it.field }
            .filter { it.typeName !in setOf("int", "boolean", "long", "float", "double") }
            .map { it.descriptor }
            .distinct()
        val t = mutableMapOf("method" to m.descriptor, "fields" to joined(fields))
        runCatching { labelCheck(r) }.onSuccess { t += it }
            .onFailure { Log.i("sponsored results: no ad label check (${it.message})") }
        return t
    }

    /** The getters of `placeResult.getPlaceViewModel().getAdLabelType()`, for place rows drawn by the app. */
    private fun labelCheck(r: R): T {
        val placeResult = r.bridge.findClass { matcher { usingStrings("SearchListPlaceTileLayout") } }
            .mapNotNull { r.clsOrNull(it.name) }
            .firstNotNullOfOrNull { c ->
                (c.genericSuperclass as? ParameterizedType)?.actualTypeArguments?.firstOrNull() as? Class<*>
            } ?: missing("SearchListPlaceTileLayout result type not found")
        val supertypes = LinkedHashSet<String>()
        fun collect(c: Class<*>) {
            if (supertypes.add(c.name)) c.interfaces.forEach(::collect)
        }
        collect(placeResult)

        val pairs = LinkedHashMap<String, Pair<MethodData, MethodData>>()
        for (type in supertypes) {
            val checks = r.bridge.findMethod {
                matcher {
                    addInvoke { declaredClass(type); paramCount(0) }
                    addInvoke { returnType("int"); paramCount(0) }
                    addInvoke("Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;")
                }
            }
            for (check in checks) {
                val invokes = check.invokes
                for (i in 0 until invokes.size - 1) {
                    val a = invokes[i]
                    val b = invokes[i + 1]
                    if (a.className in supertypes && a.paramCount == 0 && !isPlatformOrPrimitive(a.returnTypeName) &&
                        b.className == a.returnTypeName && b.paramCount == 0 && b.returnTypeName == "int"
                    ) pairs[a.descriptor + b.descriptor] = a to b
                }
            }
        }
        val pair = pairs.values.singleOrNull() ?: missing("expected one ad label check, found ${pairs.keys}")
        return mapOf("placeViewModel" to pair.first.descriptor, "adLabelType" to pair.second.descriptor)
    }

    override fun install(h: H, t: T) {
        val m = h.method(t.getValue("method"))
        val fields = list(t, "fields").mapNotNull { runCatching { h.field(it) }.getOrNull() }
        val placeViewModel = t["placeViewModel"]?.let { d -> runCatching { h.method(d) }.onFailure { Log.e("sponsored results: ad label", it) }.getOrNull() }
        val adLabelType = t["adLabelType"]?.let { d -> runCatching { h.method(d) }.onFailure { Log.e("sponsored results: ad label", it) }.getOrNull() }

        fun isSponsored(item: Any?): Boolean {
            if (item == null) return false
            try {
                if (placeViewModel != null && adLabelType != null && placeViewModel.declaringClass.isInstance(item)) {
                    val vm = placeViewModel.invoke(item)
                    if (vm != null && adLabelType.invoke(vm) as Int != AD_LABEL_TYPE_NONE) return true
                }
                val text = item.toString()
                val i = text.indexOf(SPONSORED_ELEMENT)
                if (i < 0) return false
                val end = i + SPONSORED_ELEMENT.length
                return end >= text.length || !text[end].isDigit()
            } catch (_: Throwable) {
                return false
            }
        }

        h.before(m) { param ->
            val types = m.parameterTypes
            for (i in param.args.indices) {
                val list = param.args[i] as? List<*> ?: continue
                Lists.without(list, types[i], ::isSponsored)?.let { param.args[i] = it }
            }
            val owners = listOfNotNull(param.thisObject) + param.args.filterNotNull()
            for (f in fields) {
                val owner = if (Modifier.isStatic(f.modifiers)) null
                else owners.firstOrNull { f.declaringClass.isInstance(it) } ?: continue
                val list = runCatching { f.get(owner) }.getOrNull() as? List<*> ?: continue
                Lists.without(list, f.type, ::isSponsored)?.let { if (it !== list) runCatching { f.set(owner, it) } }
            }
        }
    }
}

object Lists {
    /** A copy of [list] without the items [drop] matches, of a type that fits [declared], or null if none match. */
    fun without(list: List<*>, declared: Class<*>, drop: (Any?) -> Boolean): List<*>? {
        // Each item is judged once: the judgement can mean printing the whole item.
        val dropped = list.map(drop)
        if (!dropped.any { it }) return null
        val kept = list.filterIndexed { i, _ -> !dropped[i] }
        if (declared.isAssignableFrom(ArrayList::class.java)) return ArrayList(kept)
        // An immutable list type (Guava's ImmutableList, obfuscated): use its static copyOf(Collection).
        val copyOf = declared.declaredMethods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) && m.parameterTypes.size == 1 &&
                m.parameterTypes[0] == Collection::class.java && declared.isAssignableFrom(m.returnType)
        } ?: return null
        copyOf.isAccessible = true
        return copyOf.invoke(null, kept) as? List<*>
    }
}

/**
 * The place sheet's "Sponsored · By <advertiser>" line is drawn by the class that uses the resource
 * ABOUT_THIS_AD_CONTENT_DESCRIPTION, from a String its callers get from one getter on the place. Without
 * an advertiser the line and its "About this ad" menu are left out.
 */
object PlaceSheetAd : HookFeature {
    override val key = "place_sheet_ad"

    override fun resolve(r: R): T {
        val id = r.id("string", "ABOUT_THIS_AD_CONTENT_DESCRIPTION")
        val adClasses = r.bridge.findMethod { matcher { usingNumbers(id) } }.map { it.className }.toSet()
        val headers = adClasses.flatMap { cls ->
            r.bridge.findMethod {
                matcher {
                    declaredClass(cls)
                    modifiers(Modifier.STATIC)
                }
            }.filter { "java.lang.String" in it.paramTypeNames }
        }
        // In each caller, the advertiser is the String argument of the header call, the result of a
        // no-argument String getter called just before (as the Morphe patch finds it).
        val getters = LinkedHashSet<String>()
        for (header in headers) {
            val textIndex = header.paramTypeNames.indexOf("java.lang.String")
            for (caller in header.callers) {
                val insns = r.code.instructions(caller.descriptor) ?: continue
                insns.forEachIndexed { i, insn ->
                    val called = Bytecode.method(insn) ?: return@forEachIndexed
                    if (Bytecode.descriptor(called) != header.descriptor) return@forEachIndexed
                    val register = Bytecode.registers(insn).getOrNull(textIndex) ?: return@forEachIndexed
                    for (j in i - 1 downTo maxOf(1, i - 12)) {
                        if (!Bytecode.isMoveResultObject(insns[j], register)) continue
                        val getter = Bytecode.method(insns[j - 1])
                        if (getter != null && Bytecode.isInvokeVirtual(insns[j - 1]) && getter.parameterTypes.isEmpty() &&
                            getter.returnType == "Ljava/lang/String;"
                        ) getters += Bytecode.descriptor(getter)
                        break
                    }
                }
            }
        }
        val getter = getters.singleOrNull() ?: missing("expected one advertiser getter, found $getters")
        return mapOf("getter" to getter)
    }

    override fun install(h: H, t: T) {
        h.after(h.method(t.getValue("getter"))) { if (it.result != null) it.result = null }
    }
}

/**
 * The place sheet's actions (its row of chips, the bar at the bottom of an expanded sheet) are added one by
 * one with `(action, type, ?, boolean) -> void`, the type an enum that keeps its names (ASK_MAPS, ORDER_FOOD, ...).
 */
object PlaceActionAdder {
    fun resolve(r: R): T {
        val type = r.enumWith("ASK_MAPS", "XUIKIT_COMMAND", "START_NAVIGATION")
        val adders = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramCount(4)
            }
        }.filter { it.paramTypeNames[1] == type.name && it.paramTypeNames[3] == "boolean" && !Modifier.isAbstract(it.modifiers) }
        val adder = adders.singleOrNull() ?: missing("expected one place action adder, found ${adders.size}")
        return mapOf("adder" to adder.descriptor)
    }

    fun hideTypes(h: H, t: T, vararg names: String) {
        h.before(h.method(t.getValue("adder"))) { param ->
            val type = param.args[1] as? Enum<*> ?: return@before
            if (type.name in names) param.result = null
        }
    }
}

/**
 * Ask Maps, Maps' Gemini chat. Maps' own entry points (such as "Still looking? Ask Maps" under search
 * results) are turned on by the ASKMAPS parameter group, answered as unsent; the place sheet's Ask action
 * is left out by its type.
 */
object AskMaps : HookFeature {
    override val key = "ask_maps"

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        runCatching { ParamGroups.resolve(r, "ASKMAPS") }.onSuccess { g -> g.forEach { (k, v) -> t["p.$k"] = v } }
            .onFailure { Log.i("ask maps: no ASKMAPS group (${it.message})") }
        runCatching { PlaceActionAdder.resolve(r) }.onSuccess { t += it }
            .onFailure { Log.i("ask maps: no place action adder (${it.message})") }
        if (t.isEmpty()) missing("neither the ASKMAPS group nor the place action adder found")
        return t
    }

    override fun install(h: H, t: T) {
        val group = t.filterKeys { it.startsWith("p.") }.mapKeys { it.key.removePrefix("p.") }
        if (group.isNotEmpty()) ParamGroups.install(h, group)
        if ("adder" in t) PlaceActionAdder.hideTypes(h, t, "ASK_MAPS")
        // The Ask Maps button of the directions sheet's bar is a view built from data out of reach: hidden in the tree.
        app.mapsmorphe.extension.AskMapsButtons.register(h.app)
    }
}

object OrderButtons : HookFeature {
    override val key = "order_buttons"
    override fun resolve(r: R) = PlaceActionAdder.resolve(r)
    override fun install(h: H, t: T) = PlaceActionAdder.hideTypes(h, t, "ORDER_FOOD", "ORDER_ON_ASSISTANT")
}

/** Reflection helper: a field of [owner]'s class (or a superclass) by descriptor-free lookup of its type. */
internal fun fieldsOfType(c: Class<*>, type: Class<*>): List<Field> {
    val out = mutableListOf<Field>()
    var k: Class<*>? = c
    while (k != null && k != Any::class.java) {
        k.declaredFields.filterTo(out) { !Modifier.isStatic(it.modifiers) && type.isAssignableFrom(it.type) }
        k = k.superclass
    }
    out.forEach { it.isAccessible = true }
    return out
}

internal fun Method.isZeroArg() = parameterTypes.isEmpty()
