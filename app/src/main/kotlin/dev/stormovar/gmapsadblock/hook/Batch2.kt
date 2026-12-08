package dev.stormovar.gmapsadblock.hook

import android.view.View
import android.view.ViewGroup
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import java.lang.reflect.Modifier
import app.mapsmorphe.extension.KeepAccountSheet as XKeepAccountSheet
import app.mapsmorphe.extension.MorpheSettings
import app.mapsmorphe.extension.NavigationBar as XNavigationBar
import app.mapsmorphe.extension.ProfileMenu as XProfileMenu
import app.mapsmorphe.extension.SearchBoxClear as XSearchBoxClear
import app.mapsmorphe.extension.ThemeSync as XThemeSync

/*
 * Batch 2: ports of the Morphe patches that change the search box and the navigation UI. Each one hands
 * Maps' objects to the same extension code the Morphe patches call (vendored under app.mapsmorphe.extension),
 * so the behaviour matches the patched app.
 */

private val PRIMITIVES = setOf("void", "boolean", "byte", "char", "short", "int", "long", "float", "double")

private fun type(javaName: String) = "L" + javaName.replace('.', '/') + ";"

/** Sets navigation's day or night colors whenever the Maps theme changes. Needs no Maps code. */
object ThemeSync : HookFeature {
    override val key = "morphe_match_navigation_theme"
    override fun resolve(r: R): T = mapOf("none" to "")
    override fun install(h: H, t: T) = XThemeSync.register(h.app)
}

/**
 * The profile popup (the menu from your picture). The method that builds it takes the view it goes into, picks
 * a layout by the screen's smallest width and inflates it; the extension then hides the parts switched off.
 */
object ProfileMenu : HookFeature {
    override val key = "profile_popup"

    override fun resolve(r: R): T {
        val builders = r.bridge.findMethod {
            matcher {
                paramTypes("android.view.ViewGroup")
                addUsingField("Landroid/content/res/Configuration;->smallestScreenWidthDp:I")
                addInvoke("Landroid/view/LayoutInflater;->inflate(ILandroid/view/ViewGroup;)Landroid/view/View;")
            }
        }.filter { it.isMethod && it.returnTypeName !in PRIMITIVES }
        val builder = builders.singleOrNull() ?: missing("expected one profile popup builder, found ${builders.size}")
        return mapOf("builder" to builder.descriptor)
    }

    override fun install(h: H, t: T) {
        h.before(h.method(t.getValue("builder"))) { param ->
            (param.args[0] as? ViewGroup)?.let(XProfileMenu::attach)
        }
    }
}

/** The bottom bar (Explore, You, Contribute): its tabs, labels, and whether it shows at all. */
object NavigationBar : HookFeature {
    override val key = "navigation_bar"
    private const val BAR = "com.google.android.material.bottomnavigation.BottomNavigationView"

    override fun resolve(r: R): T {
        r.clsOrNull(BAR) ?: missing("$BAR not found")
        return mapOf("bar" to BAR)
    }

    override fun install(h: H, t: T) {
        val bar = h.cls(t.getValue("bar"))
        val onMeasure = bar.getDeclaredMethod("onMeasure", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val setMeasured = View::class.java.getDeclaredMethod(
            "setMeasuredDimension", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        h.before(onMeasure) { param ->
            val view = param.thisObject as View
            if (XNavigationBar.hide(view)) {
                setMeasured.invoke(view, 0, 0)
                param.result = null
            }
        }
    }
}

/**
 * The search box's ✕ shows only on the search page, where you type. The search box is laid out in code, and
 * whether the ✕ is left out is a binding lambda handed to a static helper right after the ✕'s id. The lambda
 * is a shared class told apart by an int (its case), so the hook wraps the helper's argument only for that case.
 */
object SearchBoxClear : HookFeature {
    override val key = "search_box_clear"

    override fun resolve(r: R): T {
        val clearId = r.id("id", "search_omnibox_text_clear")
        val t = mutableMapOf<String, String>()
        for (m in r.bridge.findMethod { matcher { usingNumbers(clearId) } }) {
            val code = r.code.instructions(m.descriptor) ?: continue
            val id = code.indexOfFirst { (it as? WideLiteralInstruction)?.wideLiteral == clearId.toLong() }
            if (id < 0) continue
            for (i in id + 1 until code.size) {
                val insn = code[i]
                if (insn.opcode != Opcode.INVOKE_STATIC && insn.opcode != Opcode.INVOKE_STATIC_RANGE) continue
                val helper = Bytecode.method(insn) ?: continue
                if (helper.parameterTypes.size != 1 || helper.returnType.length < 3) continue
                val made = code[i - 1]
                val init = Bytecode.method(made) ?: continue
                if (made.opcode != Opcode.INVOKE_DIRECT || init.name != "<init>" ||
                    init.parameterTypes.map { it.toString() } != listOf("I")
                ) continue
                val (obj, selectorReg) = Bytecode.registers(made).let { it[0] to it[1] }
                if (Bytecode.registers(insn).firstOrNull() != obj) continue
                // The case number: the last constant loaded into the int register before the constructor.
                val selector = (i - 2 downTo 0).firstNotNullOfOrNull { j ->
                    val c = code[j]
                    if (c is WideLiteralInstruction && c is OneRegisterInstruction && c.registerA == selectorReg) c.wideLiteral else null
                }
                if (selector == null) {
                    val around = (maxOf(0, i - 8)..i).joinToString(" ") { j -> code[j].opcode.name + ((code[j] as? OneRegisterInstruction)?.registerA?.let { r -> "v$r" } ?: "") + Bytecode.registers(code[j]) }
                    missing("the clear button binding's case number was not found (v$selectorReg): $around")
                }
                t["helper"] = Bytecode.descriptor(helper)
                t["lambda"] = init.definingClass
                t["case"] = selector.toString()
                break
            }
            if (t.isNotEmpty()) break
        }
        if (t.isEmpty()) missing("the clear button's visibility binding was not found")

        // The view model's base class keeps the box's mode in an int: 2 on the search page.
        val model = r.bridge.findClass { matcher { usingStrings("SearchOmniboxViewModelImpl") } }.singleOrNull()
            ?: missing("search box view model not found")
        val base = model.superClass?.descriptor ?: missing("search box view model has no base class")
        val getters = r.code.classDef(base)?.methods?.filter { g ->
            if (g.returnType != "Z" || g.parameterTypes.isNotEmpty()) return@filter false
            val code = g.implementation?.instructions?.toList() ?: return@filter false
            code.size >= 3 && code[0].opcode == Opcode.IGET &&
                ((code[0] as ReferenceInstruction).reference as FieldReference).let { it.definingClass == base && it.type == "I" } &&
                (code[1] as? WideLiteralInstruction)?.wideLiteral == 2L && code[2].opcode == Opcode.IF_NE
        }.orEmpty()
        val getter = getters.singleOrNull() ?: missing("expected one search page getter in $base, found ${getters.size}")
        t["base"] = base
        t["searchPage"] = getter.name
        return t
    }

    override fun install(h: H, t: T) {
        val lambda = h.cls(t.getValue("lambda").removePrefix("L").removeSuffix(";").replace('/', '.'))
        val case = t.getValue("case").toInt()
        val caseField = lambda.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
            .singleOrNull()?.apply { isAccessible = true }
            ?: throw IllegalStateException("the binding lambda ${lambda.name} has no single case field")
        val base = h.cls(t.getValue("base").removePrefix("L").removeSuffix(";").replace('/', '.'))
        XSearchBoxClear.base = base
        XSearchBoxClear.searchPage = base.getDeclaredMethod(t.getValue("searchPage")).apply { isAccessible = true }
        h.before(h.method(t.getValue("helper"))) { param ->
            val binding = param.args[0] ?: return@before
            if (binding.javaClass == lambda && caseField.getInt(binding) == case) {
                param.args[0] = XSearchBoxClear.goneBinding(binding)
            }
        }
    }
}

/**
 * Brings the account sheet back when you return from Settings. The sheet's shower, the two Settings pages'
 * onDestroy and the sheet's Settings row report to the extension, as in the Morphe patch.
 */
object KeepAccountSheet : HookFeature {
    override val key = "morphe_keep_account_sheet_open"
    private const val ROW = "SettingsActionSpecClicked"

    override fun resolve(r: R): T {
        val shower = r.bridge.findMethod {
            matcher {
                returnType("void")
                paramCount(0)
                usingStrings("enableDynamicColors")
            }
        }.singleOrNull() ?: missing("account sheet shower not found")

        val pages = r.bridge.findMethod { matcher { usingStrings("mirroringConfigurationSettingsUiHelper") } }
            .map { type(it.className) }.distinct()
        if (pages.isEmpty()) missing("no Settings page found")
        val destroys = pages.mapNotNull { page ->
            r.code.classDef(page)?.methods?.singleOrNull { m ->
                val code = m.implementation?.instructions?.toList() ?: return@singleOrNull false
                val first = code.firstOrNull()
                m.returnType == "V" && m.parameterTypes.isEmpty() &&
                    (first?.opcode == Opcode.INVOKE_SUPER || first?.opcode == Opcode.INVOKE_SUPER_RANGE) &&
                    Bytecode.method(first)?.name == m.name &&
                    code.any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == "accountIdAtCreation" }
            }?.let { Bytecode.descriptor(it.definingClass, it.name, it.parameterTypes, it.returnType) }
        }
        if (destroys.isEmpty()) missing("no Settings page onDestroy found among $pages")

        // The row's case loads its event name and hands it to a call: hook that call, for that name.
        val click = r.bridge.findMethod {
            matcher {
                name("onClick")
                paramTypes("android.view.View")
                usingStrings(ROW)
            }
        }.singleOrNull() ?: missing("the Settings row click not found")
        val code = r.code.instructions(click.descriptor) ?: missing("the Settings row click has no code")
        val at = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == ROW }
        val register = (code.getOrNull(at) as? OneRegisterInstruction)?.registerA ?: missing("$ROW not loaded")
        val call = (at + 1 until minOf(code.size, at + 12)).firstNotNullOfOrNull { i ->
            Bytecode.method(code[i])?.takeIf { register in Bytecode.registers(code[i]) }
        } ?: missing("nothing takes $ROW")
        // An interface call: hook its implementations.
        fun jn(t: CharSequence): String = t.toString().let { d ->
            when {
                d.startsWith("L") -> d.substring(1, d.length - 1).replace('/', '.')
                d.startsWith("[") -> d.replace('/', '.')
                else -> mapOf("I" to "int", "Z" to "boolean", "J" to "long", "V" to "void", "F" to "float", "D" to "double", "B" to "byte", "C" to "char", "S" to "short").getValue(d)
            }
        }
        val rowCalls = r.bridge.findMethod {
            matcher {
                name(call.name)
                paramTypes(call.parameterTypes.map(::jn))
                returnType(jn(call.returnType))
            }
        }.filter { !Modifier.isAbstract(it.modifiers) }.map { it.descriptor }.ifEmpty { listOf(Bytecode.descriptor(call)) }

        return mapOf(
            "shower" to shower.descriptor,
            "destroys" to joined(destroys),
            "rowCalls" to joined(rowCalls),
        )
    }

    override fun install(h: H, t: T) {
        val shower = h.method(t.getValue("shower"))
        XKeepAccountSheet.showMethodName = shower.name
        h.before(shower) { XKeepAccountSheet.menuShown(it.thisObject) }
        for (d in list(t, "destroys")) h.after(h.method(d)) { XKeepAccountSheet.fragmentDestroyed(it.thisObject) }
        for (d in list(t, "rowCalls")) {
            val m = runCatching { h.method(d) }.getOrNull() ?: continue
            if (Modifier.isAbstract(m.modifiers)) continue
            h.before(m) { param -> if (param.args.any { it == ROW }) XKeepAccountSheet.rowClicked() }
        }
        MorpheSettings.markPatched("KeepAccountSheet")
    }
}
