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
        val t = mutableMapOf<String, String>()
        runCatching { pins(r, t) }.onFailure { Log.i("external data: map pins not found: ${it.message}") }
        runCatching { toggle(r, t) }.onFailure { Log.i("external data: pins along a route not found: ${it.message}") }
        NavMuteHook.resolve(r)?.let { t["mute"] = it }
        if (t.isEmpty()) t["none"] = ""
        return t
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
        if (t["generator"] != null) runCatching { installPins(h, t) }.onFailure { Log.e("external data: map pins failed", it) }
        MorpheSettings.markPatched("ExternalData")
        XExternalData.register(h.app)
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
