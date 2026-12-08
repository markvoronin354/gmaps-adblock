package dev.stormovar.gmapsadblock

import android.content.Context
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.result.MethodData
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType

/**
 * Finds Maps' ad code paths with DexKit. The anchors are the same ones the Morphe patches for
 * Maps 26.48 use, which survive obfuscation:
 *
 *  - Promoted pins: the client parameter group enum constant PROMOTED_PLACES, and the lookup that
 *    takes it, ClientParameters.get(Group) -> GroupValue (a protobuf with a default instance).
 *  - Sponsored search rows: the trace string "SearchListViewModelImpl.createOrUpdateLayoutItems",
 *    and the generic signature of SearchListPlaceTileLayout (its PlaceResult type) for the
 *    getPlaceViewModel().getAdLabelType() check.
 *  - Place sheet ad: the resource ABOUT_THIS_AD_CONTENT_DESCRIPTION, whose class draws the
 *    "Sponsored · By <advertiser>" line from a String that its callers get from one getter.
 */
class Resolver(
    private val bridge: DexKitBridge,
    private val cl: ClassLoader,
    private val context: Context,
) {
    fun resolve(): Targets {
        var t = Targets()
        t = step("promoted pins", t) { promotedPins(it) }
        t = step("search results", t) { searchResults(it) }
        t = step("place tile label", t) { placeTileLabel(it) }
        t = step("place sheet ad", t) { placeSheetAd(it) }
        return t
    }

    private inline fun step(name: String, t: Targets, block: (Targets) -> Targets): Targets = try {
        block(t)
    } catch (e: Throwable) {
        Log.e("resolve '$name' failed", e)
        t
    }

    // region Promoted pins

    private fun promotedPins(t: Targets): Targets {
        val enums = bridge.findClass {
            matcher {
                superClass("java.lang.Enum")
                usingStrings("PROMOTED_PLACES")
            }
        }
        for (e in enums) {
            val enumClass = runCatching { e.getInstance(cl) }.getOrNull() ?: continue
            if (enumClass.enumConstants?.none { (it as Enum<*>).name == "PROMOTED_PLACES" } != false) continue

            val takers = bridge.findMethod { matcher { paramTypes(e.name) } }
                .filter { it.isMethod && isProtoMessage(it.returnTypeName) }
            // Group by name and return type: the interface method and its implementations.
            val groups = takers.groupBy { it.name + "->" + it.returnTypeName }
                .filterValues { group -> group.any { Modifier.isAbstract(it.modifiers) } }
            if (groups.size != 1) {
                Log.i("promoted pins: enum ${e.name} has ${groups.size} lookup candidates ${groups.keys}")
                continue
            }
            val impls = groups.values.single().filter { !Modifier.isAbstract(it.modifiers) }
            if (impls.isEmpty()) continue
            return t.copy(paramGroupEnum = e.name, paramLookups = impls.map { it.descriptor })
        }
        Log.i("promoted pins: lookup not found among ${enums.map { it.name }}")
        return t
    }

    /** A protobuf-lite message: has a static field of its own type (DEFAULT_INSTANCE). */
    private fun isProtoMessage(typeName: String): Boolean {
        if (typeName.startsWith("java.") || !typeName.contains('.')) return false
        val c = runCatching { cl.loadClass(typeName) }.getOrNull() ?: return false
        return c.declaredFields.any { Modifier.isStatic(it.modifiers) && it.type == c }
    }

    // endregion

    // region Sponsored search results

    private fun searchResults(t: Targets): Targets {
        val m = bridge.findMethod {
            matcher { usingStrings("SearchListViewModelImpl.createOrUpdateLayoutItems") }
        }.singleOrNull() ?: run {
            Log.i("search results: createOrUpdateLayoutItems not found")
            return t
        }
        val fields = m.usingFields
            .filter { it.usingType == FieldUsingType.Read }
            .map { it.field }
            .filter { !it.typeName.let { n -> n == "int" || n == "boolean" || n == "long" } }
            .map { it.descriptor }
            .distinct()
        return t.copy(searchLayoutMethod = m.descriptor, searchLayoutFields = fields)
    }

    private fun placeTileLabel(t: Targets): Targets {
        val layout = bridge.findClass { matcher { usingStrings("SearchListPlaceTileLayout") } }
            .mapNotNull { runCatching { it.getInstance(cl) }.getOrNull() }
            .firstNotNullOfOrNull { c ->
                ((c.genericSuperclass as? ParameterizedType)?.actualTypeArguments?.firstOrNull() as? Class<*>)
            } ?: run {
            Log.i("place tile label: SearchListPlaceTileLayout result type not found")
            return t
        }
        val supertypes = LinkedHashSet<String>()
        fun collect(c: Class<*>) {
            if (supertypes.add(c.name)) c.interfaces.forEach(::collect)
        }
        collect(layout)

        val pairs = LinkedHashSet<Pair<MethodData, MethodData>>()
        for (type in supertypes) {
            val checks = bridge.findMethod {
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
                    if (a.className in supertypes && a.paramCount == 0 &&
                        b.className == a.returnTypeName && b.paramCount == 0 && b.returnTypeName == "int"
                    ) pairs += a to b
                }
            }
        }
        val pair = pairs.distinctBy { it.first.descriptor + it.second.descriptor }.singleOrNull() ?: run {
            Log.i("place tile label: expected one ad label check, found ${pairs.map { it.first.descriptor + " / " + it.second.descriptor }}")
            return t
        }
        return t.copy(placeViewModelGetter = pair.first.descriptor, adLabelTypeGetter = pair.second.descriptor)
    }

    // endregion

    // region Place sheet ad

    private fun placeSheetAd(t: Targets): Targets {
        val id = context.resources.getIdentifier("ABOUT_THIS_AD_CONTENT_DESCRIPTION", "string", context.packageName)
        if (id == 0) {
            Log.i("place sheet ad: resource not found")
            return t
        }
        val adClasses = bridge.findMethod { matcher { usingNumbers(id) } }.map { it.className }.toSet()
        val headers = adClasses.flatMap { cls ->
            bridge.findMethod {
                matcher {
                    declaredClass(cls)
                    modifiers(Modifier.STATIC)
                }
            }.filter { "java.lang.String" in it.paramTypeNames }
        }
        val getters = LinkedHashSet<String>()
        for (header in headers) {
            for (caller in header.callers) {
                val invokes = caller.invokes
                val at = invokes.indexOfFirst { it.descriptor == header.descriptor }
                if (at <= 0) continue
                val getter = invokes.subList(0, at).lastOrNull {
                    it.isMethod && it.paramCount == 0 && it.returnTypeName == "java.lang.String" &&
                        !it.className.startsWith("java.") && !it.className.startsWith("android.") &&
                        !Modifier.isStatic(it.modifiers) && !isInterface(it.className)
                } ?: continue
                getters += getter.descriptor
            }
        }
        val getter = getters.singleOrNull() ?: run {
            Log.i("place sheet ad: expected one advertiser getter, found $getters (ad classes $adClasses)")
            return t
        }
        return t.copy(advertiserGetter = getter)
    }

    private fun isInterface(name: String) =
        runCatching { cl.loadClass(name).isInterface }.getOrDefault(true)

    // endregion
}
