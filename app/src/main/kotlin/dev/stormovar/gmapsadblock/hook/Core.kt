package dev.stormovar.gmapsadblock.hook

import android.app.Application
import android.content.Context
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import dev.stormovar.gmapsadblock.BuildConfig
import org.json.JSONObject
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Targets of one feature: names to descriptors (class names, method or field descriptors), cached as strings. */
typealias T = Map<String, String>

/** One feature: finds its code with DexKit, then hooks it. */
interface HookFeature {
    val key: String

    /** Finds the feature's targets, or throws [Missing] if they are not in this Maps version. */
    fun resolve(r: R): T

    fun install(h: H, t: T)
}

class Missing(message: String) : Exception(message)

fun missing(message: String): Nothing = throw Missing(message)

/** What a feature has to find its targets: DexKit over Maps' code, Maps' class loader and resources. */
class R(val bridge: DexKitBridge, val cl: ClassLoader, val context: Context) {
    /** Maps' bytecode, for the patterns DexKit can't express (which register flows where). */
    val code by lazy { Bytecode(context.applicationInfo.sourceDir) }

    fun cls(name: String): Class<*> = cl.loadClass(name)
    fun clsOrNull(name: String): Class<*>? = runCatching { cl.loadClass(name) }.getOrNull()

    fun id(type: String, name: String): Int =
        context.resources.getIdentifier(name, type, context.packageName).takeIf { it != 0 }
            ?: missing("resource $type/$name not found")

    /** Enum classes whose constants include all of [names]. */
    fun enumsWith(vararg names: String): List<ClassData> = bridge.findClass {
        matcher {
            superClass("java.lang.Enum")
            usingStrings(*names)
        }
    }.filter { c ->
        val constants = clsOrNull(c.name)?.enumConstants?.map { (it as Enum<*>).name } ?: return@filter false
        constants.containsAll(names.toList())
    }

    fun enumWith(vararg names: String): ClassData =
        enumsWith(*names).singleOrNull() ?: missing("expected one enum with ${names.toList()}")

    /** A protobuf-lite message: has a static field of its own type (its default instance). */
    fun isProtoMessage(typeName: String): Boolean {
        if (isPlatformOrPrimitive(typeName)) return false
        val c = clsOrNull(typeName) ?: return false
        return c.declaredFields.any { Modifier.isStatic(it.modifiers) && it.type == c }
    }
}

/** What a feature has to hook: Maps' class loader and its application. */
class H(val cl: ClassLoader, val context: Context, val app: Application) {
    fun cls(name: String): Class<*> = cl.loadClass(name)

    /** A method from its descriptor, by plain reflection (DexKit's own lookup needs its native library). */
    fun method(descriptor: String): Method {
        val (owner, name, params, ret) = parse(descriptor)
        val c = type(owner)
        // Compared by descriptor, not by Class: a type can come from another of Maps' class loaders.
        fun matches(m: Method) = m.name == name && desc(m.returnType) == ret && m.parameterTypes.map(::desc) == params
        val seen = HashSet<Class<*>>()
        val queue = ArrayDeque<Class<*>>().apply { add(c) }
        while (queue.isNotEmpty()) {
            val k = queue.removeFirst()
            if (!seen.add(k)) continue
            k.declaredMethods.firstOrNull(::matches)?.let { return it.apply { isAccessible = true } }
            k.superclass?.let(queue::add)
            queue.addAll(k.interfaces)
        }
        // Never DexKit here: its lookup needs a native library that only loads during a scan.
        val near = seen.flatMap { k -> k.declaredMethods.filter { it.name == name }.map { "${k.name}.${it.name}(${it.parameterTypes.joinToString { p -> p.name }})${it.returnType.name}" } }
        throw NoSuchMethodException("$descriptor not found by reflection; same name: $near")
    }

    /** A method or constructor from its descriptor. */
    fun member(descriptor: String): Member {
        val (owner, name, params, _) = parse(descriptor)
        if (name != "<init>") return method(descriptor)
        return type(owner).getDeclaredConstructor(*params.map(::type).toTypedArray()).apply { isAccessible = true }
    }

    fun field(descriptor: String): Field {
        val owner = descriptor.substringBefore("->")
        val name = descriptor.substringAfter("->").substringBefore(":")
        val t = type(descriptor.substringAfterLast(":"))
        var k: Class<*>? = type(owner)
        while (k != null) {
            k.declaredFields.firstOrNull { it.name == name && desc(it.type) == desc(t) }?.let { return it.apply { isAccessible = true } }
            k = k.superclass
        }
        throw NoSuchFieldException("$descriptor not found by reflection")
    }

    private fun desc(c: Class<*>): String = when {
        c.isPrimitive -> when (c) {
            Void.TYPE -> "V"; java.lang.Boolean.TYPE -> "Z"; java.lang.Byte.TYPE -> "B"; Character.TYPE -> "C"
            java.lang.Short.TYPE -> "S"; Integer.TYPE -> "I"; java.lang.Long.TYPE -> "J"; java.lang.Float.TYPE -> "F"
            else -> "D"
        }
        c.isArray -> c.name.replace('.', '/')
        else -> "L" + c.name.replace('.', '/') + ";"
    }

    private data class Sig(val owner: String, val name: String, val params: List<String>, val ret: String)

    private fun parse(d: String): Sig {
        val owner = d.substringBefore("->")
        val rest = d.substringAfter("->")
        val name = rest.substringBefore("(")
        val sig = rest.substringAfter("(")
        val params = splitTypes(sig.substringBefore(")"))
        return Sig(owner, name, params, sig.substringAfter(")"))
    }

    private fun splitTypes(s: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < s.length) {
            val start = i
            while (s[i] == '[') i++
            if (s[i] == 'L') i = s.indexOf(';', i)
            i++
            out += s.substring(start, i)
        }
        return out
    }

    fun type(d: String): Class<*> = when (d) {
        "V" -> Void.TYPE
        "Z" -> java.lang.Boolean.TYPE
        "B" -> java.lang.Byte.TYPE
        "C" -> Character.TYPE
        "S" -> java.lang.Short.TYPE
        "I" -> Integer.TYPE
        "J" -> java.lang.Long.TYPE
        "F" -> java.lang.Float.TYPE
        "D" -> java.lang.Double.TYPE
        else -> if (d.startsWith("[")) Class.forName(d.replace('/', '.'), false, cl)
        else Class.forName(d.substring(1, d.length - 1).replace('/', '.'), false, cl)
    }

    fun before(m: Member, block: (XC_MethodHook.MethodHookParam) -> Unit) {
        XposedBridge.hookMethod(m, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) = guard(m) { block(param) }
        })
    }

    fun after(m: Member, block: (XC_MethodHook.MethodHookParam) -> Unit) {
        XposedBridge.hookMethod(m, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) = guard(m) { block(param) }
        })
    }

    private val reported = HashSet<Member>()

    /** A hook that throws must never crash Maps: log once and let the method run as it would. */
    private inline fun guard(m: Member, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            if (synchronized(reported) { reported.add(m) }) Log.e("hook on ${m.declaringClass.name}.${m.name} threw", t)
        }
    }
}

/** Maps' obfuscated classes have no package, so "not java.*, android.* or a primitive" is how to tell them. */
fun isPlatformOrPrimitive(typeName: String): Boolean =
    typeName.startsWith("java.") || typeName.startsWith("android.") || typeName.startsWith("kotlin.") ||
        typeName.endsWith("[]") || typeName in setOf("void", "boolean", "byte", "char", "short", "int", "long", "float", "double")

fun list(t: T, key: String): List<String> = t[key]?.split("|")?.filter { it.isNotEmpty() } ?: emptyList()
fun joined(items: Collection<String>) = items.joinToString("|")

/** Caches every feature's targets in Maps' own preferences, keyed by Maps' version and this module's version. */
object TargetCache {
    private const val PREFS = "gmaps_adblock_targets"

    fun loadOrResolve(context: Context, classLoader: ClassLoader, modulePath: String?): Map<String, T> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val key = "${info.longVersionCode}:${info.lastUpdateTime}:${BuildConfig.VERSION_CODE}"
        Log.i("Maps ${info.versionName} (${info.longVersionCode}), module ${BuildConfig.VERSION_NAME}")

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("key", null) == key) {
            decode(prefs.getString("targets", null))?.let {
                Log.i("targets from cache")
                return it
            }
        }

        loadDexKit(modulePath)
        val start = System.currentTimeMillis()
        val result = LinkedHashMap<String, T>()
        // A feature that could not be searched for lack of memory or a read error is not "not in this Maps":
        // the scan is kept out of the cache (twice at most) so the next launch searches again.
        var interrupted = false
        DexKitBridge.create(context.applicationInfo.sourceDir).use { bridge ->
            val r = R(bridge, classLoader, context)
            for (feature in Features.all) {
                try {
                    result[feature.key] = feature.resolve(r)
                    Log.i("found '${feature.key}': ${result[feature.key]}")
                } catch (e: Missing) {
                    Log.i("not found '${feature.key}': ${e.message}")
                } catch (e: Throwable) {
                    Log.e("finding '${feature.key}' failed", e)
                    if (e is OutOfMemoryError || e is java.io.IOException) interrupted = true
                }
            }
        }
        Log.i("resolved in ${System.currentTimeMillis() - start} ms")
        val retries = if (prefs.getString("retryKey", null) == key) prefs.getInt("retries", 0) else 0
        if (interrupted && retries < 2) {
            Log.i("the scan was interrupted: not cached, tried ${retries + 1} time(s)")
            prefs.edit().putString("retryKey", key).putInt("retries", retries + 1).apply()
        } else {
            prefs.edit().putString("key", key).putString("targets", encode(result)).apply()
        }
        return result
    }

    private fun encode(targets: Map<String, T>) = JSONObject().apply {
        targets.forEach { (feature, t) -> put(feature, JSONObject(t)) }
    }.toString()

    private fun decode(text: String?): Map<String, T>? = runCatching {
        val json = JSONObject(text ?: return null)
        json.keys().asSequence().associateWith { feature ->
            val t = json.getJSONObject(feature)
            t.keys().asSequence().associateWith { t.getString(it) }
        }
    }.getOrNull()

    private fun loadDexKit(modulePath: String?) {
        try {
            System.loadLibrary("dexkit")
        } catch (e: UnsatisfiedLinkError) {
            // Fall back to the library inside the module APK (stored uncompressed).
            val path = modulePath ?: throw e
            System.load("$path!/lib/arm64-v8a/libdexkit.so")
        }
    }
}
