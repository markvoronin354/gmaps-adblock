package dev.stormovar.gmapsadblock.hook

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.lang.reflect.Modifier

/**
 * Remove telemetry, the parts a hook can do: every ad impression and click ping and the promoted-content impression
 * are dropped, and Firebase Analytics' measurement client marks itself unavailable as it is made, as it does in an
 * app without Firebase Analytics. Maps' manifest (Phenotype registrations, Primes' receivers) can't be changed from
 * a module, and the Play services compliance host is left alone.
 */
object RemoveTelemetry : HookFeature {
    override val key = "remove_telemetry"

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        runCatching {
            val senders = r.bridge.findMethod {
                matcher {
                    modifiers(Modifier.PRIVATE or Modifier.FINAL)
                    returnType("void")
                    addInvoke("Landroid/webkit/URLUtil;->isNetworkUrl(Ljava/lang/String;)Z")
                }
            }.filter { Modifier.isPrivate(it.modifiers) }
            val byClass = senders.groupBy { it.className }.values.filter { it.size == 2 }
            val pair = byClass.singleOrNull() ?: missing("ad ping senders: ${senders.size}")
            t["pings"] = joined(pair.map { it.descriptor })
        }.onFailure { Log.i("telemetry: ad pings not found: ${it.message}") }
        runCatching {
            val adview = r.bridge.findMethod {
                matcher {
                    returnType("void")
                    paramTypes("java.lang.String", "com.google.android.apps.gmm.util.clearcut.metrics.Metrics\$IntegerMetric")
                    usingStrings("HTTPS", "www.google.com")
                }
            }.singleOrNull() ?: missing("adview")
            t["adview"] = adview.descriptor
        }.onFailure { Log.i("telemetry: ad view impressions not found: ${it.message}") }
        runCatching {
            val ctor = r.bridge.findMethod {
                matcher {
                    name("<init>")
                    paramTypes("android.content.Context", "android.os.Bundle")
                    usingStrings("com.google.firebase.analytics.FirebaseAnalytics")
                }
            }.singleOrNull() ?: missing("measurement client")
            val code = r.code.instructions(ctor.descriptor) ?: missing("measurement client code")
            val own = "L" + ctor.className.replace('.', '/') + ";"
            // Its "FirebaseAnalytics not bundled" exit: a boolean of its own set right before leaving.
            val flags = code.indices.mapNotNull { i ->
                val f = (code[i] as? ReferenceInstruction)?.reference as? FieldReference ?: return@mapNotNull null
                val next = code.getOrNull(i + 1)?.opcode
                f.takeIf {
                    code[i].opcode == Opcode.IPUT_BOOLEAN && it.definingClass == own &&
                        (next == Opcode.RETURN_VOID || next == Opcode.GOTO || next == Opcode.GOTO_16 || next == Opcode.GOTO_32)
                }?.name
            }.distinct()
            t["measurement"] = ctor.descriptor
            t["unavailable"] = flags.singleOrNull() ?: missing("measurement client's unavailable flag: $flags")
        }.onFailure { Log.i("telemetry: measurement client not found: ${it.message}") }
        if (t.isEmpty()) missing("nothing found")
        return t
    }

    override fun install(h: H, t: T) {
        for (d in list(t, "pings")) h.before(h.method(d)) { it.result = null }
        t["adview"]?.let { d -> h.before(h.method(d)) { it.result = null } }
        val ctor = t["measurement"]
        val flag = t["unavailable"]
        if (ctor != null && flag != null) {
            val c = h.member(ctor)
            val field = c.declaringClass.getDeclaredField(flag).apply { isAccessible = true }
            h.after(c) { field.setBoolean(it.thisObject, true) }
        }
    }
}

/**
 * Driving mode shortcut: a Driving entry in Maps' icon menu (touch and hold the icon) that starts Maps' Driving
 * mode, navigation without a destination, which Google only offers in some regions. Published by Maps itself as a
 * dynamic shortcut.
 */
object DrivingShortcut : HookFeature {
    override val key = "driving_shortcut"
    private const val ID = "gmaps_adblock_driving_mode"

    override fun resolve(r: R): T = mapOf("none" to "")

    override fun install(h: H, t: T) {
        val app = h.app
        // Publishing is a call into the system: not on the thread that is starting Maps.
        Thread({ publish(app) }, "gmapsadblock-shortcut").start()
    }

    private fun publish(app: android.app.Application) {
        val manager = app.getSystemService(ShortcutManager::class.java) ?: return
        val res = app.resources
        val iconId = listOf("driving_icon" to "mipmap", "driving_icon" to "drawable", "quantum_ic_drive_eta_black_24" to "drawable")
            .firstNotNullOfOrNull { (n, type) -> res.getIdentifier(n, type, app.packageName).takeIf { it != 0 } }
        val labelId = res.getIdentifier("DRIVING_MODE_SHORTCUT_TITLE", "string", app.packageName)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:/?free=1&mode=d"))
            .setComponent(ComponentName(app.packageName, "com.google.android.maps.MapsActivity"))
        val shortcut = ShortcutInfo.Builder(app, ID)
            .setShortLabel(if (labelId != 0) res.getString(labelId) else "Driving")
            .setIntent(intent)
            .apply { iconId?.let { setIcon(Icon.createWithResource(app, it)) } }
            .setRank(0)
            .build()
        runCatching { manager.addDynamicShortcuts(listOf(shortcut)) }
            .onFailure { Log.e("driving shortcut could not be published", it) }
    }

    /** Switched off: take the shortcut away again. */
    fun remove(app: android.content.Context) {
        Thread({
            runCatching { app.getSystemService(ShortcutManager::class.java)?.removeDynamicShortcuts(listOf(ID)) }
        }, "gmapsadblock-shortcut").start()
    }
}
