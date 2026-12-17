package dev.stormovar.gmapsadblock.hook

import app.mapsmorphe.extension.MorpheSettings
import app.mapsmorphe.extension.NavRefreshRate as XNavRefreshRate
import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * A place sheet is made of modules, each saying whether it shows through the one `()Z` method of its
 * interface. "Add your business" is the class that uses its storefront icon, "Add a missing place" the
 * module that uses its title. Both say no.
 */
object AddPlaceRows : HookFeature {
    override val key = "add_place_rows"

    override fun resolve(r: R): T {
        val icon = r.id("drawable", "quantum_ic_add_business_black_24")
        val business = r.bridge.findMethod { matcher { usingNumbers(icon) } }.map { it.className }.toSet()
            .singleOrNull() ?: missing("expected one class using the Add your business icon")
        val modules = r.cls(business).interfaces.filter { i ->
            i.declaredMethods.count { it.returnType == Boolean::class.javaPrimitiveType && it.parameterTypes.isEmpty() } == 1
        }
        val module = modules.singleOrNull() ?: missing("expected one place sheet module interface, found ${modules.size}")
        val shown = module.declaredMethods.single { it.returnType == Boolean::class.javaPrimitiveType && it.parameterTypes.isEmpty() }
        val title = r.id("string", "ADD_A_MISSING_PLACE")
        val missingPlace = r.bridge.findMethod { matcher { usingNumbers(title) } }.map { it.className }.toSet()
            .filter { r.clsOrNull(it)?.let(module::isAssignableFrom) == true }
            .singleOrNull() ?: missing("expected one Add a missing place module")
        return mapOf("classes" to joined(listOf(business, missingPlace)), "shown" to shown.name)
    }

    override fun install(h: H, t: T) {
        for (c in list(t, "classes")) {
            val m = h.cls(c).getDeclaredMethod(t.getValue("shown")).apply { isAccessible = true }
            h.before(m) { it.result = false }
        }
    }
}

/**
 * The row of businesses under an address on its place sheet (a preview of its Directory). The place sheet
 * header's carousel getter, `return shown ? holder.carousel : null`, answers null, as for a place without one.
 */
object BusinessRow : HookFeature {
    override val key = "business_row"
    private val SHAPE = listOf("iget-boolean", "if-nez", "const/4", "iget-object", "iget-object")

    override fun resolve(r: R): T {
        val headers = r.bridge.findClass { matcher { usingStrings("GeospatialContent") } }
        val getters = headers.flatMap { c ->
            c.methods.filter { m ->
                m.isMethod && m.paramCount == 0 && !isPlatformOrPrimitive(m.returnTypeName) &&
                    m.opNames.filter { !it.startsWith("return") && !it.startsWith("goto") } == SHAPE
            }
        }
        val getter = getters.singleOrNull() ?: missing("expected one directory carousel getter, found ${getters.size}")
        return mapOf("getter" to getter.descriptor)
    }

    override fun install(h: H, t: T) {
        h.before(h.method(t.getValue("getter"))) { it.result = null }
    }
}

/**
 * Maps shows its promotional sheets, dialogs and tooltips through one promo manager, `boolean show(Promo)`.
 * Promos of priority HIGH or LOW (an enum with LEGALLY_REQUIRED, CRITICAL, HIGH and LOW) are turned down,
 * and so are a few notices by id (an enum that keeps its names). The arrival feedback card is not a promo:
 * the classes that build it return before building anything.
 */
object PromoPopups : HookFeature {
    override val key = "promo_popups"
    private val BLOCKED_IDS = setOf(
        "NAVIGATION_WELCOME", "NAVIGATION_PRIVACY_DISCLOSURE",
        "DARK_MODE_FIRST_RUN_DIALOG", "DARK_MODE_USER_EDUCATION_TUTORIAL", "DARK_MODE_USER_EDUCATION_TOOLTIP",
    )
    private val PRIORITIES = listOf("LEGALLY_REQUIRED", "CRITICAL", "HIGH", "LOW")

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        r.bridge.findMethod {
            matcher {
                usingStrings("Timestamp for start of promo throttler visit not found")
                returnType("boolean")
                paramCount(1)
            }
        }.singleOrNull()?.let { t["show"] = it.descriptor }
            ?: Log.i("promo popups: promo manager not found")

        runCatching {
            val survey = r.bridge.findMethod {
                matcher {
                    usingStrings("loggedPostTripData")
                    returnType("void")
                }
            }.singleOrNull() ?: missing("arrival feedback card not found")
            val iface = r.cls(survey.className).interfaces.singleOrNull() ?: missing("feedback card has no single interface")
            val impls = r.bridge.findClass { matcher { addInterface(iface.name) } }.map { it.name }
            val methods = impls.mapNotNull { c ->
                r.cls(c).declaredMethods.singleOrNull { m ->
                    m.name == survey.name && m.returnType == Void.TYPE &&
                        m.parameterTypes.map { it.name } == survey.paramTypeNames
                }?.let { "$c#${it.name}" }
            }
            t["survey"] = joined(methods)
        }.onFailure { Log.i("promo popups: ${it.message}") }
        if (t.isEmpty()) missing("neither the promo manager nor the feedback card found")
        return t
    }

    private val getters = ConcurrentHashMap<Class<*>, List<Method>>()

    /** The promo's no-argument getters of its id and priority enums. */
    private fun enumGetters(c: Class<*>): List<Method> = getters.getOrPut(c) {
        val all = (c.methods.toList() + c.declaredMethods).distinct()
        all.filter { m ->
            m.parameterTypes.isEmpty() && m.returnType.isEnum && !Modifier.isStatic(m.modifiers) &&
                m.returnType.enumConstants!!.map { (it as Enum<*>).name }.let { names ->
                    "NAVIGATION_WELCOME" in names || names.containsAll(PRIORITIES)
                }
        }.onEach { it.isAccessible = true }
    }

    override fun install(h: H, t: T) {
        t["show"]?.let { d ->
            h.before(h.method(d)) { param ->
                val promo = param.args[0] ?: return@before
                for (g in enumGetters(promo.javaClass)) {
                    val value = g.invoke(promo) as? Enum<*> ?: continue
                    if (value.name in BLOCKED_IDS || (value.name == "HIGH" || value.name == "LOW")) {
                        param.result = false
                        return@before
                    }
                }
            }
        }
        for (entry in list(t, "survey")) {
            val (c, name) = entry.split("#")
            h.cls(c).declaredMethods.filter { it.name == name && it.returnType == Void.TYPE }.forEach { m ->
                h.before(m) { it.result = null }
            }
        }
    }
}

/** Maps opens its share sheet on every screenshot (Android 14's screen capture callback): never register it. */
object ScreenshotShare : HookFeature {
    override val key = "screenshot_share"
    override fun resolve(r: R): T = emptyMap()

    override fun install(h: H, t: T) {
        if (Build.VERSION.SDK_INT < 34) return
        val m = Activity::class.java.getMethod(
            "registerScreenCaptureCallback",
            java.util.concurrent.Executor::class.java, Activity.ScreenCaptureCallback::class.java,
        )
        h.before(m) { it.result = null }
    }
}

/**
 * The panel at the bottom of the Explore tab ("Local vibe", "Latest in ..."). The home fragment hands its
 * layout the state the sliding panel starts in (an enum with HIDDEN, COLLAPSED, EXPANDED and FULLY_EXPANDED);
 * the first such call in that method gets HIDDEN, so Maps lays the map out as if there were no panel.
 */
object LocalVibe : HookFeature {
    override val key = "local_vibe"

    override fun resolve(r: R): T {
        val home = r.bridge.findMethod { matcher { usingStrings("HomeFragment.onCreateView") } }
            .map { it.className }.distinct().singleOrNull() ?: missing("home fragment not found")
        val states = r.enumsWith("HIDDEN", "COLLAPSED", "EXPANDED", "FULLY_EXPANDED").map { it.name }.toSet()
        val home2 = r.bridge.getClassData(home) ?: missing("home fragment class data")
        val sites = home2.methods.mapNotNull { m ->
            m.invokes.firstOrNull { it.isMethod && it.returnTypeName == "void" && it.paramCount == 1 && it.paramTypeNames[0] in states }
                ?.let { m to it }
        }
        val (method, setter) = sites.singleOrNull() ?: missing("expected one method that sets the panel state, found ${sites.size}")
        return mapOf("method" to method.descriptor, "setter" to setter.descriptor)
    }

    override fun install(h: H, t: T) {
        val inside = ThreadLocal<IntArray>() // [depth, calls]
        fun state() = inside.get() ?: IntArray(2).also(inside::set)
        val method = h.method(t.getValue("method"))
        val setter = h.method(t.getValue("setter"))
        val hidden = setter.parameterTypes[0].enumConstants!!.first { (it as Enum<*>).name == "HIDDEN" }
        h.before(method) { state().let { s -> if (s[0]++ == 0) s[1] = 0 } }
        h.after(method) { state()[0]-- }
        h.before(setter) { param ->
            val s = state()
            if (s[0] > 0 && s[1]++ == 0) param.args[0] = hidden
        }
    }
}

/**
 * The "Google Maps" logo at the bottom left of the map. The Compose map buttons (the home screen's) show it
 * from `WatermarkLogoState(isVisible, requiresContrast)`, made with isVisible false. The older view-based
 * buttons show it from the watermark overlay, whose logo view is kept hidden.
 */
object MapsLogo : HookFeature {
    override val key = "maps_logo"

    override fun resolve(r: R): T {
        val t = mutableMapOf<String, String>()
        r.bridge.findClass { matcher { usingStrings("WatermarkLogoState(isVisible=") } }.singleOrNull()
            ?.let { t["state"] = it.name }
        r.bridge.findMethod { matcher { usingStrings("watermarkView visibility: ") } }.singleOrNull()?.let { dump ->
            val views = dump.usingFields.map { it.field }.filter { f ->
                f.className == dump.className && r.clsOrNull(f.typeName)?.let { View::class.java.isAssignableFrom(it) } == true
            }.map { it.descriptor }.distinct()
            if (views.isNotEmpty()) {
                t["overlay"] = dump.className
                t["views"] = joined(views)
            }
        }
        if (t.isEmpty()) missing("neither the logo state nor the watermark overlay found")
        return t
    }

    private val hidden: MutableSet<View> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    override fun install(h: H, t: T) {
        t["state"]?.let { name ->
            val z = Boolean::class.javaPrimitiveType
            val constructor = h.cls(name).getDeclaredConstructor(z, z)
            h.before(constructor) { it.args[0] = false }
        }
        val overlay = t["overlay"] ?: return
        val fields = list(t, "views").map(h::field)
        val z = Boolean::class.javaPrimitiveType
        val updates = h.cls(overlay).declaredMethods.filter {
            !Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(z))
        }
        for (m in updates) {
            h.after(m) { param ->
                for (f in fields) {
                    val v = f.get(param.thisObject) as? View ?: continue
                    hidden.add(v)
                    v.visibility = View.GONE
                }
            }
        }
        val setVisibility = View::class.java.getMethod("setVisibility", Int::class.javaPrimitiveType)
        h.before(setVisibility) { param ->
            if (hidden.isNotEmpty() && param.thisObject in hidden) param.args[0] = View.GONE
        }
    }
}

/**
 * A search bar button is left out when the binding lambda that gives the search bar its view model
 * (`Object apply(SearchBarViewModel)`) returns null. The button's layout class logs under its own name and
 * is declared `class <name> extends ViewLayout<ButtonViewModel>`.
 */
open class SearchBarButton(override val key: String, private val layoutName: String) : HookFeature {
    override fun resolve(r: R): T {
        val viewModel = r.bridge.findClass { matcher { usingStrings(layoutName) } }
            .mapNotNull { r.clsOrNull(it.name) }
            .firstNotNullOfOrNull { c ->
                (c.genericSuperclass as? ParameterizedType)?.actualTypeArguments?.firstOrNull() as? Class<*>
            } ?: missing("$layoutName view model not found")
        val lambdas = r.bridge.findMethod {
            matcher {
                returnType("java.lang.Object")
                paramCount(1)
                addInvoke {
                    returnType(viewModel.name)
                    paramCount(0)
                }
            }
        }.filter { !Modifier.isAbstract(it.modifiers) }
        if (lambdas.isEmpty()) missing("no binding for $layoutName")
        return mapOf("viewModel" to viewModel.name, "lambdas" to joined(lambdas.map { it.descriptor }))
    }

    override fun install(h: H, t: T) {
        val viewModel = h.cls(t.getValue("viewModel"))
        for (d in list(t, "lambdas")) {
            h.after(h.method(d)) { if (viewModel.isInstance(it.result)) it.result = null }
        }
    }
}

object VoiceButton : SearchBarButton("voice_button", "ModSearchOmniboxMicrophoneLayout")
object LensButton : SearchBarButton("lens_button", "ModSearchOmniboxLiveViewEntryLayout")

/**
 * Maps saves its theme as an enum with FOLLOW_SYSTEM, ON (dark) and OFF (light). Where nothing is saved yet it
 * reads the setting with OFF as the default, so a new install is always light: that default becomes FOLLOW_SYSTEM.
 */
object FollowPhoneTheme : HookFeature {
    override val key = "follow_phone_theme"

    override fun resolve(r: R): T {
        val reader = r.bridge.findMethod { matcher { usingStrings("DarkModeControllerImpl.getDarkModeState") } }
            .singleOrNull() ?: missing("theme reader not found")
        val themes = r.enumsWith("FOLLOW_SYSTEM", "ON", "OFF").map { it.name }.toSet()
        val theme = reader.usingFields.map { it.field.className }.firstOrNull { it in themes }
            ?: themes.singleOrNull() ?: missing("theme enum not found among $themes")
        val read = reader.invokes.filter {
            it.isMethod && it.returnTypeName == "java.lang.Enum" &&
                it.paramTypeNames.takeLast(2) == listOf("java.lang.Class", "java.lang.Enum")
        }.distinctBy { it.descriptor }.singleOrNull() ?: missing("theme setting read not found")
        val impls = if (!Modifier.isAbstract(read.modifiers) && r.clsOrNull(read.className)?.isInterface != true) {
            listOf(read)
        } else {
            r.bridge.findMethod {
                matcher {
                    name(read.name)
                    paramTypes(read.paramTypeNames)
                    returnType("java.lang.Enum")
                }
            }.filter { !Modifier.isAbstract(it.modifiers) }
        }
        if (impls.isEmpty()) missing("no implementation of the theme setting read")
        return mapOf("theme" to theme, "reads" to joined(impls.map { it.descriptor }))
    }

    override fun install(h: H, t: T) {
        val theme = h.cls(t.getValue("theme"))
        val follow = theme.enumConstants!!.first { (it as Enum<*>).name == "FOLLOW_SYSTEM" }
        MorpheSettings.markPatched("FollowPhoneTheme")
        for (d in list(t, "reads")) {
            h.before(h.method(d)) { param ->
                val n = param.args.size
                if (n >= 2 && param.args[n - 2] == theme && (param.args[n - 1] as? Enum<*>)?.name == "OFF") {
                    param.args[n - 1] = follow
                }
            }
        }
    }
}

/**
 * Maps asks Android for 60 Hz. Each Maps window asks for the screen's fastest mode at its current size
 * instead, checked again every second as Maps sets its own rate after a screen opens.
 */
object HighRefreshRate : HookFeature {
    override val key = "high_refresh_rate"
    override fun resolve(r: R): T = emptyMap()

    private const val MIN_MODE_ACTIVITY = "com.google.android.apps.gmm.features.minmode.MinModeActivity"
    private val main = Handler(Looper.getMainLooper())
    private var current = WeakReference<Activity>(null)
    private var ticking = false

    override fun install(h: H, t: T) {
        h.app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                current = WeakReference(activity)
                apply(activity)
                if (!ticking) {
                    ticking = true
                    main.postDelayed(tick, 1000)
                }
            }

            override fun onActivityPaused(activity: Activity) {
                if (current.get() === activity) current = WeakReference(null)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    private val tick = object : Runnable {
        override fun run() {
            val activity = current.get() ?: run { ticking = false; return }
            apply(activity)
            main.postDelayed(this, 1000)
        }
    }

    private fun fastest(display: Display?): Display.Mode? {
        val now = display?.mode ?: return null
        return display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxByOrNull { it.refreshRate }
    }

    private fun apply(activity: Activity) {
        try {
            // The black power saving screen never runs fast, even where Own refresh rate in navigation is off.
            if (activity.javaClass.name == MIN_MODE_ACTIVITY) return
            // Navigation has its own rate (Own refresh rate in navigation), which this stays out of.
            if (XNavRefreshRate.active(activity)) return
            val best = fastest(activity.display) ?: return
            val window = activity.window
            val attributes = window.attributes
            if (attributes.preferredDisplayModeId == best.modeId && attributes.preferredRefreshRate == best.refreshRate) return
            attributes.preferredDisplayModeId = best.modeId
            attributes.preferredRefreshRate = best.refreshRate
            window.attributes = attributes
        } catch (t: Throwable) {
            Log.e("high refresh rate: could not set the window's rate", t)
        }
    }
}
