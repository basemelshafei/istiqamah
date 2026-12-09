package com.basem.qiyam

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.basem.qiyam.ui.G
import com.basem.qiyam.ui.Glyph
import com.basem.qiyam.ui.Night
import com.basem.qiyam.ui.Rings
import com.basem.qiyam.ui.QiyamTheme

class MainActivity : ComponentActivity() {
    /** A tab asked for from outside (a widget, a notification, or the build's emulator test). */
    private val requestedTab = mutableStateOf<Tab?>(null)

    private fun tabFrom(i: Intent?) = i?.getStringExtra("tab")?.let { name -> Tab.entries.firstOrNull { it.name.equals(name, true) } }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestedTab.value = tabFrom(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedTab.value = tabFrom(intent)
        Secrets.migrate(this)
        SyncWorker.schedule(this)
        NightlyReminder.schedule(this)
        setContent { QiyamTheme { AppShell(requestedTab.value) } }
    }

    /** Each time you open the app: refresh anything that's gone stale (the background worker does the rest). */
    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { SyncWorker.syncAll(this@MainActivity, onlyIfStaleMinutes = 20) }
        }
    }
}

enum class Tab(val label: String, val glyph: G, val color: Color) {
    TODAY("Today", G.SUN, Color(0xFFFF9500)),
    DEEN("Deen", G.MOON, Rings.Deen),
    BODY("Body", G.HEART, Rings.Body),
    CAREER("Career", G.BRIEFCASE, Rings.Career),
    WEALTH("Wealth", G.CHART, Color(0xFFFFB800)),
}

@Composable
private fun AppShell(requested: Tab?) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var tab by rememberSaveable { mutableStateOf(requested ?: Tab.TODAY) }
    LaunchedEffect(requested) { if (requested != null) tab = requested }

    // Prayer times need your location: ask once, on first launch.
    val locationPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) fetchLocation(ctx, prefs) { }
    }
    val notifyPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!prefs.hasLocation) locationPerm.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        // Once, so the nightly reminder can show (Android 13+ asks for notifications separately).
        else if (android.os.Build.VERSION.SDK_INT >= 33 && !NightlyReminder.canNotify(ctx) && !prefs.getBool("notifyAsked")) {
            prefs.putBool("notifyAsked", true)
            notifyPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    BackHandler(enabled = tab != Tab.TODAY) { tab = Tab.TODAY }

    val content: @Composable () -> Unit = {
        Crossfade(targetState = tab, animationSpec = tween(if (com.basem.qiyam.ui.Motion.live) 180 else 0), label = "tab") { shown ->
        when (shown) {
            Tab.TODAY -> TodayScreen(onOpen = { tab = it })
            Tab.DEEN -> DeenScreen(onOpenQiyam = { QiyamLink.open(ctx) })
            Tab.BODY -> BodyScreen()
            Tab.CAREER -> CareerScreen()
            Tab.WEALTH -> WealthScreen()
        }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Night.sky)) {
        if (maxWidth >= 600.dp) {
            // Unfolded: a rail on the left, the page beside it.
            Row(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Column(
                    Modifier.width(92.dp).fillMaxHeight().padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { Tab.entries.forEach { TabButton(it, it == tab) { tab = it } } }
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                // iOS tab bar: hairline on top, translucent bar, blue when selected.
                HorizontalDivider(color = Night.CardEdge, thickness = 0.5.dp)
                Row(
                    Modifier.fillMaxWidth().background(Night.Bar).navigationBarsPadding().padding(top = 6.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) { Tab.entries.forEach { TabButton(it, it == tab) { tab = it } } }
            }
        }
    }
}

@Composable
private fun TabButton(t: Tab, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.testTag("tab_${t.name.lowercase()}")
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(t.glyph, if (selected) Night.Gold else Night.Muted, 25.dp)
        Text(t.label, color = if (selected) Night.Gold else Night.Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}
