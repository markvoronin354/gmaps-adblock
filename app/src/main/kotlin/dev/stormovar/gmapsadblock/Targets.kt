package dev.stormovar.gmapsadblock

import android.content.Context
import org.luckypray.dexkit.DexKitBridge

/**
 * What [Resolver] found, as DexKit descriptors so it can be cached. Every part is optional:
 * an empty value means that filter could not find its target on this Maps version.
 */
data class Targets(
    /** Enum class of client parameter groups that has PROMOTED_PLACES. */
    val paramGroupEnum: String = "",
    /** Implementations of ClientParameters.get(Group) -> GroupValue. */
    val paramLookups: List<String> = emptyList(),
    /** SearchListViewModelImpl.createOrUpdateLayoutItems. */
    val searchLayoutMethod: String = "",
    /** Fields read by that method (the list of results is one of them). */
    val searchLayoutFields: List<String> = emptyList(),
    /** PlaceResult.getPlaceViewModel() and PlaceViewModel.getAdLabelType(). */
    val placeViewModelGetter: String = "",
    val adLabelTypeGetter: String = "",
    /** Getter of a place's advertiser name, read by the place sheet's "Sponsored · By ..." line. */
    val advertiserGetter: String = "",
) {
    fun encode(): String = listOf(
        paramGroupEnum,
        paramLookups.joinToString(SEP),
        searchLayoutMethod,
        searchLayoutFields.joinToString(SEP),
        placeViewModelGetter,
        adLabelTypeGetter,
        advertiserGetter,
    ).joinToString("\n")

    companion object {
        private const val SEP = "|"
        fun decode(text: String): Targets? {
            val p = text.split("\n")
            if (p.size != 7) return null
            fun list(s: String) = if (s.isEmpty()) emptyList() else s.split(SEP)
            return Targets(p[0], list(p[1]), p[2], list(p[3]), p[4], p[5], p[6])
        }
    }
}

/** Caches [Targets] in Maps' own preferences, keyed by Maps' version and this module's version. */
object TargetCache {
    private const val PREFS = "gmaps_adblock_targets"

    fun loadOrResolve(context: Context, classLoader: ClassLoader, modulePath: String?): Targets {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName, 0)
        val key = "${info.longVersionCode}:${info.lastUpdateTime}:${BuildConfig.VERSION_CODE}"
        Log.i("Maps ${info.versionName} (${info.longVersionCode}), module ${BuildConfig.VERSION_NAME}")

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("key", null) == key) {
            Targets.decode(prefs.getString("targets", "") ?: "")?.let {
                Log.i("targets from cache")
                return it
            }
        }

        loadDexKit(modulePath)
        val start = System.currentTimeMillis()
        val targets = DexKitBridge.create(context.applicationInfo.sourceDir).use { bridge ->
            Resolver(bridge, classLoader, context).resolve()
        }
        Log.i("resolved in ${System.currentTimeMillis() - start} ms")
        prefs.edit().putString("key", key).putString("targets", targets.encode()).apply()
        return targets
    }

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
