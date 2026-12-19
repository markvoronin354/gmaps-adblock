package dev.stormovar.gmapsadblock.hook

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.mapsmorphe.extension.MorpheSettings
import java.lang.reflect.Modifier
import app.mapsmorphe.extension.ExternalData as XExternalData
import app.mapsmorphe.extension.MapPins as XMapPins
import app.mapsmorphe.extension.Steer as XSteer
import app.mapsmorphe.extension.WindowWatcher as XWindowWatcher

private fun d4(javaName: String) = "L" + javaName.replace('.', '/') + ";"
private fun j4(descriptor: String) = descriptor.removePrefix("L").removeSuffix(";").replace('/', '.')
private fun Instruction.ref() = (this as? ReferenceInstruction)?.reference
private const val STRING = "java.lang.String"
private const val IMMUTABLE_LIST = "com.google.common.collect.ImmutableList"

/**
 * Waze & external data source: speed and Flock cameras from OpenStreetMap and a Waze's alerts, with chimes and pins on
 * Maps' own map. The pins are Maps' personal places (as Morphe's MapPinsHookPatch draws them): the personal place
 * label generator's list setter adds them, and Maps' toggle that hides the generator along a route asks MapPins first.
 * Without the pins the alerts and chimes still work.
 */
object ExternalDataFeature : HookFeature {
    override val key = "external_data"

    override fun resolve(r: R): T {
        val t = resolvePins(r).toMutableMap()
        NavMuteHook.resolve(r)?.let { t["mute"] = it }
        if (t.isEmpty()) t["none"] = ""
        return t
    }

    /** Maps' label generator and the toggle that hides it along a route: for the pins here and for [MapLabels]. */
    fun resolvePins(r: R): T {
        val t = mutableMapOf<String, String>()
        runCatching { pins(r, t) }.onFailure { Log.i("external data: map pins not found: ${it.message}") }
        runCatching { toggle(r, t) }.onFailure { Log.i("external data: pins along a route not found: ${it.message}") }
        return t
    }

    private var pinsInstalled = false

    /** Hooks the label generator, once, for whichever of this and [MapLabels] is turned on. */
    @Synchronized
    fun installPinsOnce(h: H, t: T) {
        if (pinsInstalled || t["generator"] == null) return
        pinsInstalled = true
        runCatching { installPins(h, t) }.onFailure { Log.e("external data: map pins failed", it) }
    }

    private fun pins(r: R, t: MutableMap<String, String>) {
        val generator = r.bridge.findMethod { matcher { usingStrings("PersonalPlaceLabelGenerator.onUpdateLabels") } }
            .map { it.className }.distinct().singleOrNull() ?: missing("label generator")
        val gen = r.code.classDef(d4(generator)) ?: missing("label generator code")
        fun params(m: com.android.tools.smali.dexlib2.iface.Method) = m.parameterTypes.map { it.toString() }
        val listDesc = d4(IMMUTABLE_LIST)
        val setter = gen.methods.singleOrNull { it.returnType == "V" && params(it) == listOf(listDesc) } ?: missing("place setter")
        val places = setter.implementation!!.instructions.firstNotNullOfOrNull { i ->
            (i.ref() as? FieldReference)?.takeIf { i.opcode == Opcode.IPUT_OBJECT && it.definingClass == gen.type && it.type == listDesc }
        } ?: missing("place list field")
        val switch = gen.methods.singleOrNull { it.returnType == "Z" && params(it) == listOf("Z") } ?: missing("on/off switch")
        // The "places changed" flag Maps sets just before calling the setter.
        val setterDesc = Bytecode.descriptor(setter.definingClass, setter.name, setter.parameterTypes, setter.returnType)
        val changed = mutableSetOf<String>()
        for (caller in r.bridge.findMethod { matcher { addInvoke(setterDesc) } }) {
            val code = r.code.instructions(caller.descriptor) ?: continue
            for (i in code.indices) {
                val call = code[i].ref() as? MethodReference ?: continue
                if (call.definingClass != gen.type || call.name != setter.name) continue
                (i - 1 downTo maxOf(0, i - 6)).mapNotNull { code[it].ref() as? MethodReference }.firstOrNull {
                    it.definingClass == gen.type && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("Z")
                }?.let { changed += it.name }
            }
        }
        val changedFlag = changed.singleOrNull() ?: missing("changed flag: $changed")

        // A personal place: (feature id, position, title, subtitle) -> builder, whose build() gives the place.
        val position = r.bridge.findMethod { matcher { name("toString"); usingStrings("lat/lng: (") } }
            .map { it.className }.distinct()
        val factories = r.bridge.findMethod {
            matcher {
                modifiers(Modifier.STATIC or Modifier.PUBLIC)
                paramTypes(null, null, STRING, STRING)
            }
        }.filter { m ->
            m.paramTypeNames[1] in position &&
                runCatching { r.cls(m.paramTypeNames[0]).getDeclaredConstructor(Long::class.java, Long::class.java) }.isSuccess &&
                r.code.classDef(d4(m.returnTypeName))?.methods?.any { it.parameterTypes.isEmpty() && it.returnType == d4(m.className) } == true
        }
        val factory = factories.singleOrNull() ?: missing("personal place factory: ${factories.map { it.className }}")
        val item = factory.className
        val builder = r.code.classDef(d4(factory.returnTypeName)) ?: missing("builder code")
        val build = builder.methods.single { it.parameterTypes.isEmpty() && it.returnType == d4(item) }
        val listSetter = builder.methods.singleOrNull { it.returnType == "V" && params(it) == listOf("Ljava/util/Set;") }
            ?: missing("list setter")
        val starred = (r.code.instructions(factory.descriptor) ?: missing("factory code"))
            .mapNotNull { it.ref() as? MethodReference }
            .filter { it.definingClass == builder.type && it.parameterTypes.map(CharSequence::toString) == listOf("Z") }
            .map { it.name }.distinct().singleOrNull() ?: missing("starred setter")
        val itemDef = r.code.classDef(d4(item))!!
        val alias = itemDef.fields.map { it.type }.filter { r.clsOrNull(j4(it))?.isEnum == true }.distinct().singleOrNull()
            ?: missing("alias enum")
        val aliasNames = r.cls(j4(alias)).enumConstants!!.map { (it as Enum<*>).name }
        if (!aliasNames.containsAll(listOf("HOME", "WORK", "NICKNAME"))) missing("$alias is not the alias enum")
        val aliasField = build.implementation!!.instructions.mapNotNull { i ->
            (i.ref() as? FieldReference)?.takeIf { i.opcode == Opcode.IGET_OBJECT && it.definingClass == builder.type && it.type == alias }
        }.distinct().singleOrNull() ?: missing("builder's alias field")
        val itemAlias = itemDef.fields.single { it.type == alias }.name

        // A saved list, as Maps describes it to the generator.
        val infos = r.bridge.findMethod {
            matcher {
                name("<init>")
                paramTypes(
                    STRING, null, "int", STRING, "boolean", "boolean", "boolean", "boolean", "long", null,
                    STRING, STRING, STRING, STRING, "boolean", IMMUTABLE_LIST,
                )
            }
        }.filter { r.clsOrNull(it.paramTypeNames[1])?.isEnum == true }
        val info = infos.singleOrNull() ?: missing("saved list description: ${infos.map { it.className }}")
        val kind = info.paramTypeNames[1]
        val kinds = r.cls(kind).enumConstants!!.map { (it as Enum<*>).name }
        if (!kinds.containsAll(listOf("FAVORITES", "WANT_TO_GO", "CUSTOM"))) missing("$kind is not the saved list kind")

        t += mapOf(
            "generator" to generator, "setter" to setter.name, "places" to places.name, "switch" to switch.name,
            "changed" to changedFlag, "feature" to factory.paramTypeNames[0], "position" to factory.paramTypeNames[1],
            "item" to item, "factory" to factory.name, "builder" to j4(builder.type), "build" to build.name,
            "listSetter" to listSetter.name, "starred" to starred, "alias" to j4(alias), "aliasField" to aliasField.name,
            "itemAlias" to itemAlias, "info" to info.className, "infoParams" to info.paramTypeNames.joinToString("|"),
            "kind" to kind,
        )
    }

    /** Maps hides the generator whenever a route is drawn; the toggle that does it asks MapPins.visible first. */
    private fun toggle(r: R, t: MutableMap<String, String>) {
        val generator = t["generator"] ?: missing("no generator")
        val gen = r.code.classDef(d4(generator))!!
        val switch = t.getValue("switch")
        val owner = gen.methods.filter { it.name == "<init>" }.singleOrNull()?.parameterTypes?.singleOrNull()?.toString()
            ?.takeIf { it.startsWith("L") } ?: missing("generator owner")
        val ownerDef = r.code.classDef(owner) ?: missing("owner code")
        val ownerGenerator = ownerDef.fields.singleOrNull { !Modifier.isStatic(it.accessFlags) && it.type == gen.type }
            ?: missing("owner's generator field")
        fun switchesTo(m: com.android.tools.smali.dexlib2.iface.Method): Set<Int> {
            val code = m.implementation?.instructions?.toList() ?: return emptySet()
            return code.indices.mapNotNull { i ->
                val call = code[i].ref() as? MethodReference ?: return@mapNotNull null
                if (code[i].opcode != Opcode.INVOKE_VIRTUAL || call.definingClass != gen.type || call.name != switch) return@mapNotNull null
                val register = (code[i] as Instruction35c).registerD
                (i - 1 downTo 0).map { code[it] }.firstOrNull { (it as? OneRegisterInstruction)?.registerA == register && it.opcode.setsRegister() }
                    ?.let { (it as? NarrowLiteralInstruction)?.narrowLiteral }
            }.toSet()
        }
        fun ownerSwitch(on: Int) = ownerDef.methods.singleOrNull { it.returnType == "V" && it.parameterTypes.isEmpty() && switchesTo(it) == setOf(on) }
            ?: missing("owner's switch $on")
        val enable = ownerSwitch(1)
        val disable = ownerSwitch(0)
        val candidates = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramTypes("boolean")
                addInvoke(Bytecode.descriptor(enable.definingClass, enable.name, enable.parameterTypes, enable.returnType))
                addInvoke(Bytecode.descriptor(disable.definingClass, disable.name, disable.parameterTypes, disable.returnType))
            }
        }.filter { !Modifier.isStatic(it.modifiers) }
        class Toggle(val cls: String, val method: String, val created: String, val holder: String)
        val toggles = candidates.mapNotNull { m ->
            val code = r.code.instructions(m.descriptor) ?: return@mapNotNull null
            if (code.none { it.opcode == Opcode.CHECK_CAST && (it.ref() as TypeReference).type == owner }) return@mapNotNull null
            val own = d4(m.className)
            val created = code.mapNotNull { i -> (i.ref() as? FieldReference)?.takeIf { i.opcode == Opcode.IGET_BOOLEAN && it.definingClass == own } }
                .map { it.name }.distinct().singleOrNull() ?: return@mapNotNull null
            val holder = code.mapNotNull { i -> (i.ref() as? FieldReference)?.takeIf { i.opcode == Opcode.IGET_OBJECT && it.definingClass == own } }
                .map { it.name }.distinct().singleOrNull() ?: return@mapNotNull null
            Toggle(m.className, m.descriptor, created, holder)
        }
        val toggle = toggles.singleOrNull() ?: missing("route toggle: ${toggles.map { it.method }}")
        t += mapOf(
            "owner" to j4(owner), "ownerGenerator" to ownerGenerator.name,
            "toggle" to toggle.method, "toggleCls" to toggle.cls, "created" to toggle.created, "holder" to toggle.holder,
        )
    }

    override fun install(h: H, t: T) {
        t["mute"]?.let { NavMuteHook.install(h, it) }
        installPinsOnce(h, t)
        MorpheSettings.markPatched("ExternalData")
        XExternalData.register(h.app)
        // The Flock and Labels tiles of the Layers menu's Map details are added by the window watcher.
        if (t["generator"] != null) XWindowWatcher.register(h.app)
    }

    private fun installPins(h: H, t: T) {
        fun cls(k: String) = h.cls(t.getValue(k))
        fun Class<*>.m(name: String, vararg p: Class<*>) = getDeclaredMethod(name, *p).apply { isAccessible = true }
        fun Class<*>.f(name: String) = getDeclaredField(name).apply { isAccessible = true }
        val list = h.cls(IMMUTABLE_LIST)
        val gen = cls("generator")
        val setter = gen.m(t.getValue("setter"), list)
        val places = gen.f(t.getValue("places"))
        val switch = gen.m(t.getValue("switch"), Boolean::class.javaPrimitiveType!!)
        val changed = gen.m(t.getValue("changed"), Boolean::class.javaPrimitiveType!!)
        val feature = cls("feature").getDeclaredConstructor(Long::class.javaPrimitiveType, Long::class.javaPrimitiveType).apply { isAccessible = true }
        val position = cls("position").getDeclaredConstructor(Double::class.javaPrimitiveType, Double::class.javaPrimitiveType).apply { isAccessible = true }
        val item = cls("item")
        val factory = item.m(t.getValue("factory"), cls("feature"), cls("position"), String::class.java, String::class.java)
        val builder = cls("builder")
        val build = builder.m(t.getValue("build"))
        val listSetter = builder.m(t.getValue("listSetter"), Set::class.java)
        val starredSetter = builder.m(t.getValue("starred"), Boolean::class.javaPrimitiveType!!)
        @Suppress("UNCHECKED_CAST") val aliasEnum = cls("alias") as Class<out Enum<*>>
        val aliasField = builder.f(t.getValue("aliasField"))
        val itemAlias = item.f(t.getValue("itemAlias"))
        val infoCtor = cls("info").declaredConstructors.single { it.parameterTypes.size == 16 }.apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val kind = cls("kind") as Class<out Enum<*>>
        val copyOf = list.getMethod("copyOf", Collection::class.java)
        val emptyList = list.getMethod("of")
        fun enumValue(c: Class<out Enum<*>>, name: String) = c.enumConstants!!.first { it.name == name }

        XMapPins.impl = object : XMapPins.Impl {
            override fun redraw(labels: Any) {
                changed.invoke(labels, true)
                setter.invoke(labels, XMapPins.placesFor(labels, places.get(labels)))
            }

            override fun aliasName(place: Any?): String? =
                if (place != null && item.isInstance(place)) (itemAlias.get(place) as Enum<*>?)?.name else null

            override fun immutable(places: List<Any>): Any = copyOf.invoke(null, places)!!

            override fun listInfo(id: String, type: String, name: String, emoji: String?): Any = infoCtor.newInstance(
                id, enumValue(kind, type), 4, name, true, false, false, false, 0L, null,
                null, null, null, emoji, false, emptyList.invoke(null),
            )

            override fun item(
                high: Long, low: Long, lat: Double, lng: Double, title: String, subtitle: String, alias: Int,
                list: Any?, starred: Boolean,
            ): Any {
                val b = factory.invoke(null, feature.newInstance(high, low), position.newInstance(lat, lng), title, subtitle)!!
                if (alias != 0) aliasField.set(b, enumValue(aliasEnum, when (alias) { 1 -> "HOME"; 2 -> "WORK"; else -> "NICKNAME" }))
                if (list != null) listSetter.invoke(b, java.util.Collections.singleton(list))
                starredSetter.invoke(b, starred)
                return build.invoke(b)!!
            }
        }
        h.before(setter) { it.args[0] = XMapPins.withLocal(it.thisObject, it.args[0]) }
        h.before(switch) { XMapPins.shown(it.thisObject, it.args[0] as Boolean) }

        val toggleDesc = t["toggle"]
        if (toggleDesc == null) {
            Log.i("external data: pins hide along a route")
            return
        }
        val toggleCls = h.cls(t.getValue("toggleCls"))
        val created = toggleCls.f(t.getValue("created"))
        val holder = toggleCls.f(t.getValue("holder"))
        val owner = cls("owner")
        val ownerGenerator = owner.f(t.getValue("ownerGenerator"))
        h.before(h.method(toggleDesc)) { p ->
            val g = if (created.getBoolean(p.thisObject)) holder.get(p.thisObject)?.takeIf(owner::isInstance)?.let(ownerGenerator::get) else null
            p.args[0] = XMapPins.visible(g, p.args[0] as Boolean)
        }
    }

}

/**
 * The Labels tile of the Layers menu's Map details, which shows and hides the account's custom labels (the blue flags)
 * on the map. It needs the label generator hook the pins use, and installs it without Camera and Waze alerts: with
 * that off, the hook only filters the labels, as no pins are drawn.
 */
object MapLabels : HookFeature {
    override val key = "map_labels_tile"

    override fun resolve(r: R): T {
        val t = ExternalDataFeature.resolvePins(r)
        if (t["generator"] == null) missing("label generator")
        return t
    }

    override fun install(h: H, t: T) {
        ExternalDataFeature.installPinsOnce(h, t)
        // The tile is added by the window watcher.
        XWindowWatcher.register(h.app)
    }
}

/**
 * Avoid Flock cameras: when Google's driving route passes a Flock camera, Steer works out a camera-free way with
 * BRouter and has Maps ask Google again through it. As Morphe's steerHookPatch: the request builder reads its
 * pass-through list through Steer.vias (here: the field holds Steer's list while the builder runs), the fetcher
 * reports each answer, and the directions screen's request session reports itself as it starts.
 */
object AvoidFlock : HookFeature {
    override val key = "morphe_avoid_flock_cameras"

    private fun params(m: com.android.tools.smali.dexlib2.iface.Method) = m.parameterTypes.map { it.toString() }
    private fun Instruction.field() = ref() as? FieldReference
    private fun Instruction.call() = ref() as? MethodReference
    private fun md(m: com.android.tools.smali.dexlib2.iface.Method) =
        Bytecode.descriptor(m.definingClass, m.name, m.parameterTypes, m.returnType)

    override fun resolve(r: R): T {
        val listDesc = d4(IMMUTABLE_LIST)
        // The request parameters and their waypoint / pass-through lists, from its toString.
        val paramsToString = r.bridge.findMethod { matcher { name("toString"); usingStrings("options=", "\nwaypoints=", "\nviapoints=") } }
            .singleOrNull() ?: missing("directions request parameters")
        val params = d4(paramsToString.className)
        val toStringCode = r.code.instructions(paramsToString.descriptor) ?: missing("parameters code")
        fun listAfter(label: String): FieldReference {
            val at = toStringCode.indexOfFirst { it.opcode == Opcode.CONST_STRING && (it.ref() as StringReference).string == label }
            return toStringCode.drop(at).firstNotNullOfOrNull { i -> i.field()?.takeIf { i.opcode == Opcode.IGET_OBJECT && it.definingClass == params } }
                ?.takeIf { it.type == listDesc } ?: missing("the request's $label list")
        }
        val waypointsField = listAfter("\nwaypoints=")
        val viasField = listAfter("\nviapoints=")
        val viasDesc = "${viasField.definingClass}->${viasField.name}:${viasField.type}"

        // The request builder: takes the parameters first and iterates their pass-through list.
        val builders = r.bridge.findMethod { matcher { addUsingField(viasDesc) } }.filter { m ->
            m.paramTypeNames.size >= 2 && d4(m.paramTypeNames[0]) == params
        }.filter { m ->
            val code = r.code.instructions(m.descriptor) ?: return@filter false
            val read = code.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.field()?.name == viasField.name && it.field()?.definingClass == params }
            read >= 0 && code.getOrNull(read + 1)?.call()?.name == "iterator"
        }
        val builder = builders.singleOrNull() ?: missing("directions request builder: ${builders.size}")
        val builderCode = r.code.instructions(builder.descriptor)!!
        val viasRead = builderCode.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.field()?.name == viasField.name && it.field()?.definingClass == params }
        val via = builderCode.drop(viasRead).firstOrNull { it.opcode == Opcode.CHECK_CAST }?.let { (it.ref() as TypeReference).type }
            ?: missing("pass-through point type")
        val viaAdd = (viasRead until builderCode.size).firstOrNull { i ->
            builderCode[i].opcode == Opcode.INVOKE_INTERFACE && builderCode[i].call()?.name == "add" &&
                builderCode.subList(viasRead, i).any { it.opcode == Opcode.IGET_OBJECT && it.field()?.type?.startsWith("L") == true }
        } ?: missing("request body's pass-through list")
        val bodyViaList = builderCode.subList(viasRead, viaAdd).last { it.opcode == Opcode.IGET_OBJECT }.field()!!
        val body = bodyViaList.definingClass
        val waypointsRead = builderCode.indexOfFirst { it.opcode == Opcode.IGET_OBJECT && it.field()?.name == waypointsField.name && it.field()?.definingClass == params }
        if (waypointsRead < 0 || waypointsRead > viasRead) missing("request builder's waypoint loop")
        val bodyWaypointList = builderCode.subList(waypointsRead, viasRead).mapNotNull { i ->
            i.call()?.takeIf { i.opcode == Opcode.INVOKE_VIRTUAL && it.returnType == "V" && it.parameterTypes.size == 1 }
        }.firstNotNullOfOrNull { adder ->
            val m = r.code.classDef(adder.definingClass)?.methods?.firstOrNull {
                it.name == adder.name && params(it) == adder.parameterTypes.map { t -> t.toString() }
            } ?: return@firstNotNullOfOrNull null
            val c = m.implementation?.instructions?.toList() ?: return@firstNotNullOfOrNull null
            val add = c.indexOfFirst { it.opcode == Opcode.INVOKE_INTERFACE && it.call()?.name == "add" }
            if (add < 0) null else c.take(add).lastOrNull { it.opcode == Opcode.IGET_OBJECT }?.field()?.takeIf { it.definingClass == body }
        } ?: missing("request body's waypoint list")

        // The controller, its record factory (an OPTIONS_CHANGED, type 3, record for a session key) and its key.
        val traced = r.bridge.findMethod { matcher { usingStrings("RequestTriggeringControllerImpl.issueDirectionsRequest") } }
        val issue = traced.filter { it.returnTypeName == "void" && it.paramCount == 1 && !it.paramTypeNames[0].startsWith("java.") }
            .singleOrNull() ?: missing("issueDirectionsRequest: ${traced.map { it.descriptor }}")
        val controller = d4(issue.className)
        val record = d4(issue.paramTypeNames.single())
        val controllerDef = r.code.classDef(controller) ?: missing("controller code")
        val (factoryField, factoryMethod) = controllerDef.fields.firstNotNullOfOrNull { f ->
            val cd = r.code.classDef(f.type) ?: return@firstNotNullOfOrNull null
            cd.methods.singleOrNull { it.returnType == record && it.parameterTypes.size == 1 && params(it).single().startsWith("L") }
                ?.takeIf { m -> m.implementation?.instructions?.any { it.opcode == Opcode.CONST_4 && (it as NarrowLiteralInstruction).narrowLiteral == 3 } == true }
                ?.let { f to it }
        } ?: missing("record factory")
        val sessionKey = params(factoryMethod).single()
        val controllerKey = controllerDef.fields.singleOrNull { it.type == sessionKey } ?: missing("controller's session key")

        // The directions screen's request session: holds the controller, started with (session key)V.
        val sessions = r.bridge.findClass { matcher { addFieldForType(j4(controller)) } }.mapNotNull { c ->
            if (d4(c.name) == controller) return@mapNotNull null
            val def = r.code.classDef(d4(c.name)) ?: return@mapNotNull null
            def.methods.singleOrNull { it.returnType == "V" && params(it) == listOf(sessionKey) }?.let { def to it }
        }
        val (sessionDef, sessionStart) = sessions.singleOrNull() ?: missing("request session: ${sessions.size}")
        val sessionController = sessionDef.fields.single { it.type == controller }

        // The fetcher's answer method: f(request, answer, z) -> ListenableFuture.
        val fetcher = r.bridge.findMethod { matcher { usingStrings("DirectionsFetcherImpl.fetchDirectionsInternal") } }
            .map { it.className }.distinct().singleOrNull() ?: missing("directions fetcher")
        val answer = r.code.classDef(d4(fetcher))!!.methods.singleOrNull {
            it.returnType == "Lcom/google/common/util/concurrent/ListenableFuture;" && it.parameterTypes.size == 3 && params(it)[2] == "Z" &&
                params(it).take(2).all { t -> t.startsWith("L") && !t.startsWith("Ljava/") }
        } ?: missing("fetcher's answer method")
        val request = params(answer)[0]
        val response = params(answer)[1]
        val requestBody = r.code.classDef(request)?.fields?.singleOrNull { it.type == body } ?: missing("request's body")

        // The answer's trips, each trip's polyline, its points and their positions.
        val polyline = r.bridge.findMethod { matcher { name("toString"); usingStrings("Polyline{") } }
            .map { d4(it.className) }.distinct().singleOrNull() ?: missing("polyline")
        val responseDef = r.code.classDef(response)!!
        val polylineOf = responseDef.methods.singleOrNull { it.returnType == polyline && it.parameterTypes.size == 1 && params(it).single().startsWith("L") }
            ?: missing("answer's polyline of a trip")
        val trip = params(polylineOf).single()
        val trips = responseDef.fields.singleOrNull { it.type == "[$trip" } ?: missing("answer's trips")
        val tripAt = responseDef.methods.singleOrNull { it.returnType == trip && params(it) == listOf("I") } ?: missing("trip getter")
        val polyDef = r.code.classDef(polyline)!!
        val pointCount = polyDef.methods.singleOrNull { it.returnType == "I" && it.parameterTypes.isEmpty() && it.name != "hashCode" }
            ?: missing("polyline's point count")
        val pointAt = polyDef.methods.singleOrNull { params(it) == listOf("I") && it.returnType.startsWith("L") && !it.returnType.startsWith("Ljava/") }
            ?: missing("polyline's point getter")
        val latLngToString = r.bridge.findMethod { matcher { name("toString"); usingStrings("lat/lng: (") } }.singleOrNull()
            ?: missing("LatLng")
        val latLng = d4(latLngToString.className)
        val latLngOf = r.code.classDef(pointAt.returnType)?.methods?.singleOrNull { it.returnType == latLng && it.parameterTypes.isEmpty() }
            ?: missing("point's position")
        val viaOf = r.code.classDef(via)?.methods?.singleOrNull {
            Modifier.isStatic(it.accessFlags) && it.returnType == via && params(it).take(2) == listOf(latLng, "I") &&
                params(it).drop(2).all { t -> t == "I" } && params(it).size <= 3
        } ?: missing("pass-through point factory")

        // A trip's travel mode, read as TravelMode.forNumber(trip.summary().mode).
        val travelMode = r.enumWith("DRIVE", "WALK", "TWO_WHEELER")
        val forNumber = r.code.classDef(d4(travelMode.name))?.methods?.singleOrNull {
            Modifier.isStatic(it.accessFlags) && params(it) == listOf("I") && it.returnType == d4(travelMode.name)
        } ?: missing("TravelMode.forNumber")
        val counts = HashMap<Pair<String, String>, Int>()
        for (caller in r.bridge.findMethod { matcher { addInvoke(md(forNumber)) } }) {
            val c = r.code.instructions(caller.descriptor) ?: continue
            for (i in 0 until c.size - 3) {
                val get = c[i].call() ?: continue
                if (c[i].opcode != Opcode.INVOKE_VIRTUAL || get.definingClass != trip || get.parameterTypes.isNotEmpty()) continue
                if (c[i + 1].opcode != Opcode.MOVE_RESULT_OBJECT || c[i + 2].opcode != Opcode.IGET) continue
                val mode = c[i + 2].field() ?: continue
                val call = c[i + 3].call() ?: continue
                if (mode.definingClass != get.returnType || call.name != forNumber.name || call.definingClass != forNumber.definingClass) continue
                counts.merge(get.name to mode.name, 1, Int::plus)
            }
        }
        val (summaryGetter, modeField) = counts.maxByOrNull { it.value }?.key ?: missing("trip's travel mode")
        val summary = r.code.classDef(trip)!!.methods.single { it.name == summaryGetter && it.parameterTypes.isEmpty() }.returnType

        return mapOf(
            "builder" to builder.descriptor, "params" to j4(params), "vias" to viasField.name, "waypoints" to waypointsField.name,
            "request" to j4(request), "requestBody" to requestBody.name, "body" to j4(body),
            "bodyWaypoints" to bodyWaypointList.name, "bodyVias" to bodyViaList.name,
            "latLng" to j4(latLng), "via" to j4(via), "viaOf" to viaOf.name, "viaExtra" to (params(viaOf).size - 2).toString(),
            "response" to j4(response), "trips" to trips.name, "tripAt" to tripAt.name, "trip" to j4(trip),
            "summary" to j4(summary), "summaryGetter" to summaryGetter, "mode" to modeField,
            "polylineOf" to polylineOf.name, "polyline" to j4(polyline), "pointCount" to pointCount.name,
            "pointAt" to pointAt.name, "point" to j4(pointAt.returnType), "latLngOf" to latLngOf.name,
            "session" to j4(sessionDef.type), "sessionStart" to md(sessionStart), "sessionController" to sessionController.name,
            "controller" to j4(controller), "controllerKey" to controllerKey.name, "factoryField" to factoryField.name,
            "factoryMethod" to factoryMethod.name, "sessionKey" to j4(sessionKey), "issue" to issue.name, "record" to j4(record),
            "answer" to md(answer),
        )
    }

    override fun install(h: H, t: T) {
        fun cls(k: String) = h.cls(t.getValue(k))
        fun Class<*>.f(k: String) = getDeclaredField(t.getValue(k)).apply { isAccessible = true }
        fun Class<*>.m(k: String, vararg p: Class<*>) = getDeclaredMethod(t.getValue(k), *p).apply { isAccessible = true }
        val int = Int::class.javaPrimitiveType!!
        val list = h.cls(IMMUTABLE_LIST)
        val copyOf = list.getMethod("copyOf", Collection::class.java)
        val params = cls("params")
        val vias = params.f("vias")
        val waypoints = params.f("waypoints")
        val request = cls("request")
        val requestBody = request.f("requestBody")
        val body = cls("body")
        val bodyWaypoints = body.f("bodyWaypoints")
        val bodyVias = body.f("bodyVias")
        val latLng = cls("latLng").getDeclaredConstructor(Double::class.javaPrimitiveType, Double::class.javaPrimitiveType).apply { isAccessible = true }
        val viaExtra = t.getValue("viaExtra").toInt()
        val viaOf = cls("via").m("viaOf", cls("latLng"), *Array(1 + viaExtra) { int })
        val response = cls("response")
        val trips = response.f("trips")
        val trip = cls("trip")
        val tripAt = response.m("tripAt", int)
        val summaryGetter = trip.m("summaryGetter")
        val mode = cls("summary").f("mode")
        val polylineOf = response.m("polylineOf", trip)
        val polyline = cls("polyline")
        val pointCount = polyline.m("pointCount")
        val pointAt = polyline.m("pointAt", int)
        val latLngOf = cls("point").m("latLngOf")
        val latLngFields = cls("latLng").declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.type == Double::class.javaPrimitiveType }
            .onEach { it.isAccessible = true }
        if (latLngFields.size != 2) missing("LatLng's latitude and longitude")
        val session = cls("session")
        val sessionController = session.f("sessionController")
        val controller = cls("controller")
        val controllerKey = controller.f("controllerKey")
        val factoryField = controller.f("factoryField")
        val factoryMethod = factoryField.type.m("factoryMethod", cls("sessionKey"))
        val issue = controller.m("issue", cls("record"))

        XSteer.impl = object : XSteer.Impl {
            override fun counts(request: Any?): IntArray? {
                val b = requestBody.get(request) ?: return null
                return intArrayOf((bodyWaypoints.get(b) as List<*>).size, (bodyVias.get(b) as List<*>).size)
            }

            override fun via(lat: Double, lng: Double, leg: Int): Any? {
                val ll = latLng.newInstance(lat, lng)
                return if (viaExtra == 1) viaOf.invoke(null, ll, leg, 200) else viaOf.invoke(null, ll, leg)
            }

            override fun waypoints(request: Any?): List<*>? = waypoints.get(request) as List<*>?
            override fun immutable(items: List<Any>): Any = copyOf.invoke(null, items)!!
            override fun tripCount(response: Any?): Int = java.lang.reflect.Array.getLength(trips.get(response)!!)
            override fun tripMode(response: Any?, i: Int): Int = mode.getInt(summaryGetter.invoke(tripAt.invoke(response, i)))

            override fun polyline(response: Any?, i: Int): DoubleArray? {
                val line = polylineOf.invoke(response, tripAt.invoke(response, i)) ?: return null
                val n = pointCount.invoke(line) as Int
                val out = DoubleArray(n * 2)
                for (k in 0 until n) {
                    val ll = latLngOf.invoke(pointAt.invoke(line, k))
                    out[k * 2] = latLngFields[0].getDouble(ll)
                    out[k * 2 + 1] = latLngFields[1].getDouble(ll)
                }
                return out
            }

            override fun sessionActive(s: Any?): Boolean {
                val c = sessionController.get(s) ?: return false
                return controllerKey.get(c) != null
            }

            override fun refetch(session: Any?) {
                val c = sessionController.get(session) ?: return
                val key = controllerKey.get(c) ?: return
                issue.invoke(c, factoryMethod.invoke(factoryField.get(c), key))
            }
        }

        // The builder reads the pass-through list once: it holds Steer's list while the builder runs.
        h.before(h.method(t.getValue("builder"))) { p ->
            val ps = p.args[0] ?: return@before
            val original = vias.get(ps)
            val steered = XSteer.vias(ps, original)
            if (steered !== original) {
                vias.set(ps, steered)
                p.setObjectExtra("vias", original)
                p.setObjectExtra("params", ps)
            }
        }
        h.after(h.method(t.getValue("builder"))) { p ->
            val ps = p.getObjectExtra("params") ?: return@after
            vias.set(ps, p.getObjectExtra("vias"))
        }
        h.before(h.method(t.getValue("sessionStart"))) { XSteer.session(it.thisObject) }
        h.before(h.method(t.getValue("answer"))) { XSteer.response(it.thisObject, it.args[0], it.args[1]) }
        MorpheSettings.markPatched("Steer")
    }
}
