package dev.stormovar.gmapsadblock

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Installs each ad filter on its own, so one that fails does not stop the others. */
object Filters {
    fun install(cl: ClassLoader, t: Targets) {
        val done = mutableListOf<String>()
        fun run(name: String, ready: Boolean, block: () -> Unit) {
            if (!ready) {
                Log.i("filter '$name' skipped: target not found on this Maps version")
                return
            }
            try {
                block(); done += name
            } catch (e: Throwable) {
                Log.e("filter '$name' failed to install", e)
            }
        }
        run("promoted pins", t.paramLookups.isNotEmpty()) { promotedPins(cl, t) }
        run("sponsored results", t.searchLayoutMethod.isNotEmpty()) { sponsoredResults(cl, t) }
        run("place sheet ad", t.advertiserGetter.isNotEmpty()) { placeSheetAd(cl, t) }
        Log.i("filters active: $done")
    }

    private fun method(cl: ClassLoader, descriptor: String): Method =
        DexMethod(descriptor).getMethodInstance(cl).apply { isAccessible = true }

    // region Promoted pins

    /**
     * Answers the PROMOTED_PLACES parameter group as if the server had not sent it. Every reader,
     * the Java side and the map renderer's copy alike, then falls back to the default parameters,
     * in which promoted pins are off, so Maps never even requests them.
     */
    private fun promotedPins(cl: ClassLoader, t: Targets) {
        @Suppress("UNCHECKED_CAST")
        val enumClass = cl.loadClass(t.paramGroupEnum) as Class<out Enum<*>>
        val promoted = enumClass.enumConstants!!.first { it.name == "PROMOTED_PLACES" }
        for (d in t.paramLookups) {
            val m = method(cl, d)
            val valueType = m.returnType
            val default = valueType.declaredFields
                .single { Modifier.isStatic(it.modifiers) && it.type == valueType }
                .apply { isAccessible = true }
                .get(null)
            XposedBridge.hookMethod(m, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (param.args[0] === promoted) param.result = default
                }
            })
        }
        Log.i("promoted pins: hooked ${t.paramLookups.size} parameter lookups")
    }

    // endregion

    // region Sponsored search results

    /** Visual element type the server gives a sponsored search result (216933 is a regular one). */
    private const val SPONSORED_ELEMENT = "dataElement=239189"
    private const val AD_LABEL_TYPE_NONE = 1

    private fun sponsoredResults(cl: ClassLoader, t: Targets) {
        val m = method(cl, t.searchLayoutMethod)
        val fields = t.searchLayoutFields.mapNotNull { d ->
            runCatching { DexField(d).getFieldInstance(cl).apply { isAccessible = true } }.getOrNull()
        }
        val placeViewModel = t.placeViewModelGetter.takeIf { it.isNotEmpty() }?.let { method(cl, it) }
        val adLabelType = t.adLabelTypeGetter.takeIf { it.isNotEmpty() }?.let { method(cl, it) }
        val filter = SearchListFilter(m, fields, placeViewModel, adLabelType)
        XposedBridge.hookMethod(m, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) = filter.filter(param)
        })
        Log.i("sponsored results: hooked ${m.declaringClass.name}.${m.name}, ${fields.size} fields, label check=${placeViewModel != null}")
    }

    private class SearchListFilter(
        private val method: Method,
        private val fields: List<Field>,
        private val placeViewModel: Method?,
        private val adLabelType: Method?,
    ) {
        private var logged = false

        fun isSponsored(item: Any?): Boolean {
            if (item == null) return false
            try {
                if (placeViewModel != null && adLabelType != null &&
                    placeViewModel.declaringClass.isInstance(item)
                ) {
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

        fun filter(param: XC_MethodHook.MethodHookParam) {
            val removed = mutableListOf<String>()
            // Lists passed in as arguments.
            val types = method.parameterTypes
            for (i in param.args.indices) {
                val list = param.args[i] as? List<*> ?: continue
                filtered(list, types[i])?.let {
                    removed += "arg$i:${list.size - it.size}"
                    param.args[i] = it
                }
            }
            // Lists read from fields of this or of an argument.
            val owners = listOfNotNull(param.thisObject) + param.args.filterNotNull()
            for (f in fields) {
                val owner = if (Modifier.isStatic(f.modifiers)) null
                else owners.firstOrNull { f.declaringClass.isInstance(it) } ?: continue
                val list = runCatching { f.get(owner) }.getOrNull() as? List<*> ?: continue
                filtered(list, f.type)?.let {
                    if (it !== list) runCatching { f.set(owner, it) }
                    removed += "${f.name}:${list.size - it.size}"
                }
            }
            if (removed.isNotEmpty()) {
                Log.i("sponsored results removed $removed")
            } else if (!logged) {
                logged = true
                Log.i("sponsored results: first call, args=${param.args.map { it?.javaClass?.name }} (no ads in it)")
            }
        }

        /** A copy of [list] without sponsored items, of a type that fits [declared], or null if none. */
        private fun filtered(list: List<*>, declared: Class<*>): List<*>? {
            if (list.none(::isSponsored)) return null
            val kept = list.filterNot(::isSponsored)
            if (declared.isAssignableFrom(ArrayList::class.java)) return ArrayList(kept)
            // An immutable list type (Guava's ImmutableList, obfuscated): use its static copyOf.
            val copyOf = declared.declaredMethods.firstOrNull { m ->
                Modifier.isStatic(m.modifiers) && m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == Collection::class.java && declared.isAssignableFrom(m.returnType)
            } ?: return null
            copyOf.isAccessible = true
            return copyOf.invoke(null, kept) as? List<*>
        }
    }

    // endregion

    // region Place sheet ad

    /** No advertiser: the place sheet leaves out its "Sponsored · By ..." line and "About this ad" menu. */
    private fun placeSheetAd(cl: ClassLoader, t: Targets) {
        val m = method(cl, t.advertiserGetter)
        XposedBridge.hookMethod(m, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.result != null) param.result = null
            }
        })
        Log.i("place sheet ad: hooked ${m.declaringClass.name}.${m.name}")
    }

    // endregion
}
