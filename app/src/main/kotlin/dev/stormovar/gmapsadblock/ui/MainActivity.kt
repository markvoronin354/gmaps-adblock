package dev.stormovar.gmapsadblock.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.stormovar.gmapsadblock.BuildConfig
import dev.stormovar.gmapsadblock.Catalog
import dev.stormovar.gmapsadblock.FeatureInfo

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val (prefs, shared) = openPrefs(this)
        setContent {
            val context = LocalContext.current
            val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            MaterialTheme(colorScheme = colors) {
                SettingsScreen(prefs, shared, onApply = { restartMaps(this) })
            }
        }
    }

    companion object {
        /**
         * Vector lets the module's hooks in Maps read these settings when they are opened world readable.
         * That only works while the module is enabled; otherwise Android refuses the mode.
         */
        @SuppressLint("WorldReadableFiles")
        fun openPrefs(context: Context): Pair<SharedPreferences, Boolean> = try {
            @Suppress("DEPRECATION")
            context.getSharedPreferences(Catalog.PREFS, Context.MODE_WORLD_READABLE) to true
        } catch (_: SecurityException) {
            context.getSharedPreferences(Catalog.PREFS, Context.MODE_PRIVATE) to false
        }

        /**
         * Collects the module's log lines with root, from Vector's/LSPosed's module log files and logcat,
         * and opens the share sheet with them.
         */
        fun shareLog(context: Context) {
            Thread {
                val script = "{ cat /data/adb/lspd/log/modules*.log /data/adb/vector/log/modules*.log " +
                    "/data/adb/*/log/modules*.log 2>/dev/null; logcat -d -v time 2>/dev/null; } | grep GMapsAdblock"
                val text = runCatching {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", script))
                    val out = p.inputStream.bufferedReader().readLines()
                    p.waitFor()
                    trim(out.distinct())
                }.getOrNull()
                // Also saved as a file, for when the text is too long to paste.
                val saved = text?.takeIf { it.isNotBlank() }?.let { t ->
                    runCatching {
                        val tmp = java.io.File(context.cacheDir, "GMapsAdblock-log.txt").apply { writeText(t) }
                        tmp.setReadable(true, false)
                        Runtime.getRuntime().exec(arrayOf("su", "-c",
                            "cp ${tmp.absolutePath} /sdcard/Download/GMapsAdblock-log.txt && chmod 666 /sdcard/Download/GMapsAdblock-log.txt")).waitFor() == 0
                    }.getOrDefault(false)
                } ?: false
                android.os.Handler(context.mainLooper).post {
                    when {
                        text == null -> Toast.makeText(context, "Couldn't get root to read the log.", Toast.LENGTH_LONG).show()
                        text.isBlank() -> Toast.makeText(context, "No GMapsAdblock lines yet. Open Maps first.", Toast.LENGTH_LONG).show()
                        else -> {
                            if (saved) Toast.makeText(context, "Also saved to Download/GMapsAdblock-log.txt", Toast.LENGTH_LONG).show()
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_SUBJECT, "Maps Adblock log")
                                .putExtra(android.content.Intent.EXTRA_TEXT, text)
                            context.startActivity(android.content.Intent.createChooser(send, "Share log"))
                        }
                    }
                }
            }.start()
        }

        /**
         * The last Maps launch in full, plus what the module found the last time it scanned Maps (only logged on
         * the first launch after an update), with long lines cut.
         */
        private fun trim(lines: List<String>): String {
            val cut = lines.map { if (it.length > 400) it.take(400) + " …" else it }
            val start = cut.indexOfLast { "loaded into" in it }.coerceAtLeast(0)
            val last = cut.drop(start)
            val earlierScan = cut.take(start).filter { "found '" in it || "resolved in" in it || "ERROR" in it }
                .filter { it !in last }.takeLast(80)
            val parts = mutableListOf<String>()
            if (earlierScan.isNotEmpty()) parts += "--- last scan ---\n" + earlierScan.joinToString("\n")
            parts += "--- last Maps launch ---\n" + last.takeLast(250).joinToString("\n")
            return parts.joinToString("\n")
        }

        fun restartMaps(context: Context) {
            Thread {
                val ok = runCatching {
                    Runtime.getRuntime().exec(arrayOf("su", "-c", "am force-stop ${Catalog.MAPS}")).waitFor() == 0
                }.getOrDefault(false)
                val launch = context.packageManager.getLaunchIntentForPackage(Catalog.MAPS)
                android.os.Handler(context.mainLooper).post {
                    if (!ok) {
                        Toast.makeText(context, "Couldn't get root to restart Maps. Force-stop it yourself.", Toast.LENGTH_LONG).show()
                    } else if (launch != null) {
                        context.startActivity(launch)
                    }
                }
            }.start()
        }
    }
}

private fun mapsVersion(context: Context): String = try {
    val info = context.packageManager.getPackageInfo(Catalog.MAPS, 0)
    "Google Maps ${info.versionName}"
} catch (_: PackageManager.NameNotFoundException) {
    "Google Maps is not installed"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(prefs: SharedPreferences, shared: Boolean, onApply: () -> Unit) {
    val context = LocalContext.current
    val values = remember {
        mutableStateMapOf<String, Boolean>().apply {
            Catalog.features.filter { it.input == null }.forEach { put(it.key, prefs.getBoolean(it.key, it.default)) }
        }
    }
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = page != null) { page = null }
    // On the home screen, Back first clears the search, then leaves the app.
    BackHandler(enabled = page == null && query.isNotEmpty()) { query = "" }
    val onChange: (String, Boolean) -> Unit = { key, on ->
        values[key] = on
        prefs.edit().putBoolean(key, on).apply()
        if (key == Catalog.APPLE_LINKS) appleLinks(context, on)
    }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(page ?: "Maps Adblock") },
                navigationIcon = {
                    if (page != null) TextButton(onClick = { page = null }) { Text("‹ Back") }
                },
                actions = { TextButton(onClick = { MainActivity.shareLog(context) }) { Text("Share log") } },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onApply) { Text("Apply and restart Maps") }
        },
    ) { padding ->
        val contentPadding = PaddingValues(
            start = 16.dp, end = 16.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 96.dp,
        )
        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val forward = targetState != null
                val enter = slideInHorizontally(tween(320)) { w -> if (forward) w / 4 else -w / 4 } + fadeIn(tween(320))
                val exit = slideOutHorizontally(tween(320)) { w -> if (forward) -w / 4 else w / 4 } + fadeOut(tween(200))
                enter togetherWith exit
            },
            label = "page",
        ) { current ->
        if (current == null) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { SearchField(query) { query = it } }
                if (query.isBlank()) {
                    item { StatusCard(mapsVersion(context), shared) }
                    items(Catalog.categories) { category ->
                        val features = Catalog.features.filter { it.category == category }
                        PageCard(category, features, values) { page = category }
                    }
                    item {
                        Text(
                            "Changes take effect after Maps restarts. Features that can't find their code in your Maps " +
                                "version do nothing; Share log lists them.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                } else {
                    val results = searchFeatures(query)
                    if (results.isEmpty()) {
                        item {
                            Text(
                                "No settings match \"${query.trim()}\".",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }
                    } else {
                        items(results, key = { it.first }) { (heading, found) ->
                            Section(heading, found, values, prefs, onChange)
                        }
                    }
                }
            }
        } else {
            val groups = Catalog.features.filter { it.category == current }.groupBy { it.group }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(groups.keys.toList()) { group ->
                    Section(group, groups.getValue(group), values, prefs, onChange)
                }
            }
        }
        }
    }
}

/** The search box at the top of the home screen. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        placeholder = { Text("Search settings") },
        trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { onQueryChange("") }) { Text("Clear") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/**
 * The features whose title, summary, page or heading contain every word of [query], grouped by the page and heading
 * they live under. Features with all the words in their title come first.
 */
private fun searchFeatures(query: String): List<Pair<String, List<FeatureInfo>>> {
    val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    return Catalog.features
        .mapNotNull { f ->
            val title = f.title.lowercase()
            val rest = "${f.summary} ${f.group} ${f.category}".lowercase()
            when {
                words.all { it in title } -> 0 to f
                words.all { it in title || it in rest } -> 1 to f
                else -> null
            }
        }
        .sortedBy { it.first }
        .map { it.second }
        .groupBy { if (it.group.isEmpty()) it.category else "${it.category} · ${it.group}" }
        .toList()
}

/** A page of the home screen: its name and how many of its main switches are on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageCard(title: String, features: List<FeatureInfo>, values: Map<String, Boolean>, onClick: () -> Unit) {
    val main = features.filter { it.parent == null }
    val on = main.count { values[it.key] == true }
    val names = main.take(3).joinToString(", ") { it.title } + if (main.size > 3) ", …" else ""
    Card(shape = RoundedCornerShape(24.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(names, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Spacer(Modifier.width(12.dp))
            Text("$on of ${main.size} on", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("  ›", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun StatusCard(maps: String, shared: Boolean) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (shared) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text(
                if (shared) "Module ready" else "Module not active",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (shared) "$maps · module ${BuildConfig.VERSION_NAME}"
                else "Enable Maps Adblock in Vector, scoped to Google Maps, then reopen this app. Until then Maps uses the defaults.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun Section(
    title: String,
    features: List<FeatureInfo>,
    values: Map<String, Boolean>,
    prefs: SharedPreferences,
    onChange: (String, Boolean) -> Unit,
) {
    Column {
        if (title.isNotEmpty()) Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        Card(shape = RoundedCornerShape(24.dp)) {
            features.forEachIndexed { i, f ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 20.dp))
                val enabled = f.parent == null || values[f.parent] == true
                Row(
                    Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
                        .padding(start = if (f.parent != null) 36.dp else 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(f.title, style = MaterialTheme.typography.bodyLarge)
                        if (f.summary.isNotEmpty()) Text(
                            f.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    if (f.input == null) {
                        Switch(checked = values[f.key] == true, enabled = enabled, onCheckedChange = { onChange(f.key, it) })
                    } else if (f.input.startsWith("choice:")) {
                        val options = f.input.removePrefix("choice:").split("|")
                        var index by remember(f.key) { mutableStateOf(prefs.all[f.key] as? Int ?: 1) }
                        var open by remember(f.key) { mutableStateOf(false) }
                        val context = LocalContext.current
                        val rates = remember { supportedRates(context) }
                        Box {
                            TextButton(
                                enabled = enabled,
                                modifier = Modifier.widthIn(max = 170.dp),
                                onClick = { open = true },
                            ) { Text(options.getOrElse(index) { options[0] } + " ▾") }
                            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                // Saved by position in the list, shown by rate: the non-rates first, then fastest to slowest.
                                val shown = options.indices.sortedByDescending { i ->
                                    RATE_LABEL.matchEntire(options[i])?.groupValues?.get(1)?.toInt() ?: Int.MAX_VALUE
                                }
                                shown.forEach { i ->
                                    val label = options[i]
                                    DropdownMenuItem(
                                        text = {
                                            Text(label, fontWeight = if (i == index) FontWeight.Bold else FontWeight.Normal)
                                        },
                                        // Only rates the screen has can be picked: the others are greyed out.
                                        enabled = rateAvailable(label, rates),
                                        onClick = {
                                            index = i
                                            prefs.edit().putInt(f.key, i).apply()
                                            open = false
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        val number = f.input == "number"
                        var text by remember(f.key) {
                            mutableStateOf(
                                if (number) prefs.all[f.key]?.toString().orEmpty() else prefs.getString(f.key, "").orEmpty()
                            )
                        }
                        OutlinedTextField(
                            value = text,
                            enabled = enabled,
                            singleLine = true,
                            modifier = Modifier.width(150.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Uri),
                            onValueChange = { v ->
                                text = v
                                val e = prefs.edit()
                                if (number) {
                                    val n = v.trim().toIntOrNull()
                                    if (n == null) e.remove(f.key) else e.putInt(f.key, n)
                                } else e.putString(f.key, v.trim())
                                e.apply()
                            },
                        )
                    }
                }
            }
        }
    }
}

/** The refresh rates, in Hz, the screen has at its current size: what Maps can be asked for. Empty if unknown. */
private fun supportedRates(context: Context): Set<Int> {
    val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        ?: return emptySet()
    val now = display.mode
    val rates = display.supportedModes
        .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        .map { Math.round(it.refreshRate) }
        .toMutableSet()
    // Adaptive refresh rate screens list only their top rates as modes (say 120 and 60) and can still render at
    // the steps in between, 30 and 24 Hz for one. Those steps come from getSupportedRefreshRates().
    if (Build.VERSION.SDK_INT >= 36 && display.hasArrSupport()) {
        display.supportedRefreshRates.forEach { rates.add(Math.round(it)) }
    }
    return rates
}

private val RATE_LABEL = Regex("""(\d+) Hz""")

/** Whether a choice such as "30 Hz" is a rate the screen has. Other choices, and an unknown screen, are always open. */
private fun rateAvailable(label: String, rates: Set<Int>): Boolean {
    val hz = RATE_LABEL.matchEntire(label)?.groupValues?.get(1)?.toInt() ?: return true
    return rates.isEmpty() || rates.any { kotlin.math.abs(it - hz) <= 1 }
}

/**
 * Apple Maps links are taken by this app's link activity, which hands them to Maps converted: Maps' own manifest
 * can't be changed from a module. Android only sends a link to an app once it is allowed on its Open by default page.
 */
fun appleLinks(context: Context, on: Boolean) {
    val component = android.content.ComponentName(context, "app.mapsmorphe.extension.MapLinks")
    context.packageManager.setComponentEnabledSetting(
        component,
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
    )
    if (on) runCatching {
        context.startActivity(
            android.content.Intent(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS)
                .setData(android.net.Uri.parse("package:" + context.packageName))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
