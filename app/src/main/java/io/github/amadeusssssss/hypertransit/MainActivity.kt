package io.github.amadeusssssss.hypertransit

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.amadeusssssss.hypertransit.ui.TransitHeroAnimation
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

private enum class SettingsPage(val title: String, val target: MetroTarget? = null) {
    HOME(""), SAMPLING("地铁通勤采集"),
    FINAL(MetroTarget.FINAL.title, MetroTarget.FINAL),
    TRANSFER(MetroTarget.TRANSFER.title, MetroTarget.TRANSFER),
    TOOLS("预览与调试"), ABOUT("关于与更新")
}

class MainActivity : ComponentActivity() {
    private var page by mutableStateOf(SettingsPage.HOME)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == OPEN_SAMPLING) page = SettingsPage.SAMPLING
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("settingsPage", page.name)
        super.onSaveInstanceState(outState)
    }


    private var service: XposedService? = null
    private var remotePrefs: SharedPreferences? = null

    private var apiVersion by mutableIntStateOf(0)
    private var sysuiPing by mutableStateOf("")
    private var amapPing by mutableStateOf("")
    private var restartMessage by mutableStateOf("")

    private var enabled by mutableStateOf(true)
    private var metroRules by mutableStateOf<Map<MetroTarget, MetroRule>>(emptyMap())
    private var waitCountdown by mutableStateOf(false)
    private var takeoverHmc by mutableStateOf(true)
    private var mockLocDebug by mutableStateOf(false)

    private var showcaseIndex by mutableIntStateOf(-1)
    private var showcaseTotal by mutableIntStateOf(0)
    private var showcaseLabel by mutableStateOf("")
    private var showcaseError by mutableStateOf("")
    private var dumpResult by mutableStateOf("")

    private var checkingUpdate by mutableStateOf(false)
    private var updateSummary by mutableStateOf("")
    private var availableRelease by mutableStateOf<UpdateChecker.ReleaseInfo?>(null)
    private var showUpdateDialog by mutableStateOf(false)
    private var autoCheckUpdate by mutableStateOf(true)

    private val appPrefs by lazy {
        getSharedPreferences(APP_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val listener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(svc: XposedService) {
            service = svc
            runOnUiThread {
                apiVersion = svc.apiVersion
                val prefs = runCatching { svc.getRemotePreferences(TransitContract.PREFS_NAME) }.getOrNull()
                remotePrefs = prefs
                if (prefs != null) {
                    metroRules = MetroTarget.entries.associateWith { it.read(prefs) }
                    enabled = prefs.getBoolean(TransitContract.KEY_ENABLED, true)
                    waitCountdown = prefs.getBoolean(TransitContract.KEY_WAIT_COUNTDOWN, false)
                    takeoverHmc = prefs.getBoolean(TransitContract.KEY_TAKEOVER_HMC, true)
                    mockLocDebug = prefs.getBoolean(TransitContract.KEY_MOCK_LOC_DEBUG, false)
                }
            }
        }

        override fun onServiceDied(svc: XposedService) {
            runOnUiThread {
                service = null
                remotePrefs = null
                metroRules = emptyMap()
                apiVersion = 0
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = SettingsPage.entries.find { it.name == savedInstanceState?.getString("settingsPage") }
            ?: if (intent.action == OPEN_SAMPLING) SettingsPage.SAMPLING else SettingsPage.HOME
        enableEdgeToEdge()
        autoCheckUpdate = appPrefs.getBoolean(KEY_AUTO_CHECK_UPDATE, true)
        XposedServiceHelper.registerListener(listener)
        refreshPings()

        val amapInstalled = isInstalled(TransitContract.PKG_AMAP)
        val hmcInstalled = isInstalled(TransitContract.PKG_HMC)

        setContent {
            val controller = remember { ThemeController(ColorSchemeMode.System) }
            val scope = rememberCoroutineScope()
            var restarting by remember { mutableStateOf(false) }

            val runUpdateCheck: (Boolean) -> Unit = { silent ->
                val pending = availableRelease
                if (pending != null) {
                    if (!silent) showUpdateDialog = true
                } else if (!checkingUpdate) {
                    checkingUpdate = true
                    if (!silent) updateSummary = getString(R.string.check_update_checking)
                    scope.launch {
                        when (val res = UpdateChecker.check(BuildConfig.VERSION_NAME)) {
                            is UpdateChecker.Result.UpdateAvailable -> {
                                appPrefs.edit().putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis()).apply()
                                availableRelease = res.release
                                updateSummary = getString(R.string.check_update_found, res.release.version)
                                showUpdateDialog = true
                            }
                            is UpdateChecker.Result.UpToDate -> {
                                appPrefs.edit().putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis()).apply()
                                if (!silent) {
                                    updateSummary = getString(R.string.check_update_latest, res.currentVersion)
                                }
                            }
                            is UpdateChecker.Result.Error -> {
                                if (!silent) {
                                    updateSummary = getString(R.string.check_update_error, res.message)
                                }
                            }
                        }
                        checkingUpdate = false
                    }
                }
            }

            LaunchedEffect(Unit) {
                if (UpdateChecker.shouldAutoCheck(autoCheckUpdate, appPrefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L))) {
                    runUpdateCheck(true)
                }
            }

            val triggerRestart: () -> Unit = {
                if (!restarting) {
                    restarting = true
                    restartMessage = getString(R.string.restarting_scope)
                    scope.launch {
                        val ok = restartScope()
                        restartMessage = getString(
                            if (ok) R.string.restart_scope_ok else R.string.restart_scope_fail
                        )
                        restarting = false
                        delay(1500)
                        refreshPings()
                    }
                }
            }

            MiuixTheme(controller = controller) {
                if (showUpdateDialog) {
                    availableRelease?.let { release ->
                        UpdateAvailableDialog(
                            release = release,
                            onDismiss = { showUpdateDialog = false },
                            onDownload = {
                                showUpdateDialog = false
                                openUrl(release.apkUrl ?: release.htmlUrl)
                            },
                        )
                    }
                }
                TransitSettingsScreen(
                    page = page,
                    navigate = { page = it },
                    apiVersion = apiVersion,
                    amapInstalled = amapInstalled,
                    hmcInstalled = hmcInstalled,
                    sysuiPing = sysuiPing,
                    amapPing = amapPing,
                    restartMessage = restartMessage,
                    restarting = restarting,
                    enabled = enabled,
                    metroRules = metroRules,
                    onMetroChange = { target, rule ->
                        remotePrefs?.let { prefs ->
                            metroRules = metroRules + (target to rule)
                            prefs.edit().putString(target.key, rule.encode()).apply()
                            val intent = Intent(TransitContract.ACTION_AMAP_PROBE)
                                .setPackage(TransitContract.PKG_AMAP).putExtra(target.key, rule.encode())
                            val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
                            sendBroadcast(intent, null, options.toBundle())
                        }
                    },
                    waitCountdown = waitCountdown,
                    takeoverHmc = takeoverHmc,
                    mockLocDebug = mockLocDebug,
                    showcaseIndex = showcaseIndex,
                    showcaseTotal = showcaseTotal,
                    showcaseLabel = showcaseLabel,
                    showcaseError = showcaseError,
                    dumpResult = dumpResult,
                    autoCheckUpdate = autoCheckUpdate,
                    updateSummary = updateSummary,
                    onRefresh = { refreshPings() },
                    onRestartScope = triggerRestart,
                    onToggleEnabled = { v ->
                        enabled = v
                        saveAndSync(TransitContract.KEY_ENABLED, v)
                    },
                    onToggleWaitCountdown = { v ->
                        waitCountdown = v
                        saveAndSync(TransitContract.KEY_WAIT_COUNTDOWN, v)
                    },
                    onToggleTakeoverHmc = { v ->
                        takeoverHmc = v
                        saveAndSync(TransitContract.KEY_TAKEOVER_HMC, v)
                    },
                    onToggleMockLocDebug = { v ->
                        mockLocDebug = v
                        saveAndSync(TransitContract.KEY_MOCK_LOC_DEBUG, v)
                    },
                    onStepShowcase = { delta -> stepShowcase(delta) },
                    onStopShowcase = { stopShowcase() },
                    onDumpCapture = { dumpCapture() },
                    onOpenReleases = { openUrl(UpdateChecker.RELEASES_PAGE) },
                    onToggleAutoCheckUpdate = { v ->
                        autoCheckUpdate = v
                        appPrefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATE, v).apply()
                        if (v && availableRelease == null &&
                            UpdateChecker.shouldAutoCheck(true, appPrefs.getLong(KEY_LAST_AUTO_CHECK_MS, 0L))
                        ) {
                            runUpdateCheck(true)
                        }
                    },
                    onCheckUpdate = { runUpdateCheck(false) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPings()
    }

    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun isInstalled(pkg: String): Boolean = runCatching {
        packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        true
    }.getOrDefault(false)

    private fun refreshPings() {
        sendOrdered(
            Intent(TransitContract.ACTION_SYSUI_PROBE)
                .setPackage(TransitContract.PKG_SYSUI)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("op", "ping")
        ) { res -> sysuiPing = res }
        sendOrdered(
            Intent(TransitContract.ACTION_AMAP_PROBE)
                .setPackage(TransitContract.PKG_AMAP)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("transit", "ping")
        ) { res -> amapPing = res }
    }

    private suspend fun restartScope(): Boolean = withContext(Dispatchers.IO) {
        val pkgs = listOf(TransitContract.PKG_AMAP, TransitContract.PKG_SYSUI)
        var allOk = true
        for (pkg in pkgs) {
            val ok = runCatching {
                val p = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "pkill -f '^$pkg($|:)' ; true")
                )
                p.waitFor() == 0
            }.getOrDefault(false)
            if (!ok) allOk = false
        }
        allOk
    }

    private fun saveAndSync(key: String, value: Boolean) {
        remotePrefs?.edit()?.putBoolean(key, value)?.apply()
        sendBroadcast(
            Intent(TransitContract.ACTION_AMAP_PROBE)
                .setPackage(TransitContract.PKG_AMAP)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra(key, value)
        )
    }

    private fun stepShowcase(delta: Int) {
        val next = if (showcaseIndex < 0) 0 else (showcaseIndex + delta).coerceAtLeast(0)
        sendAmapProbe("showcase", next.toString()) { result ->
            if (result.startsWith("showcase|")) {
                val parts = result.split("|", limit = 3)
                val total = parts.getOrNull(1)?.toIntOrNull() ?: 12
                val label = parts.getOrNull(2).orEmpty()
                showcaseTotal = total
                showcaseIndex = next.coerceAtMost(total - 1)
                showcaseLabel = label
                showcaseError = ""
            } else {
                showcaseError = getString(R.string.showcase_unreached)
            }
        }
    }

    private fun stopShowcase() {
        showcaseIndex = -1
        showcaseLabel = ""
        showcaseError = ""
        sendAmapProbe("end", "") {}
    }

    private fun dumpCapture() {
        sendAmapProbe("dump", "") { result ->
            dumpResult = result.ifEmpty { getString(R.string.showcase_unreached) }
        }
    }

    private fun sendAmapProbe(op: String, json: String, onResult: (String) -> Unit) {
        val intent = Intent(TransitContract.ACTION_AMAP_PROBE)
            .setPackage(TransitContract.PKG_AMAP)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra("transit", op)
            .putExtra("json", json)
        sendOrdered(intent, onResult)
    }

    companion object {
        private const val APP_PREFS_NAME = "ht_app_prefs"
        private const val KEY_AUTO_CHECK_UPDATE = "auto_check_update"
        private const val KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
    }

    private fun sendOrdered(intent: Intent, onResult: (String) -> Unit) {
        sendOrderedBroadcast(
            intent,
            null,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    onResult(resultData.orEmpty())
                }
            },
            null,
            Activity.RESULT_OK,
            null,
            null,
        )
    }
}

@Composable
private fun TransitSettingsScreen(
    page: SettingsPage,
    navigate: (SettingsPage) -> Unit,
    apiVersion: Int,
    amapInstalled: Boolean,
    hmcInstalled: Boolean,
    sysuiPing: String,
    amapPing: String,
    restartMessage: String,
    restarting: Boolean,
    enabled: Boolean,
    metroRules: Map<MetroTarget, MetroRule>,
    onMetroChange: (MetroTarget, MetroRule) -> Unit,
    waitCountdown: Boolean,
    takeoverHmc: Boolean,
    mockLocDebug: Boolean,
    showcaseIndex: Int,
    showcaseTotal: Int,
    showcaseLabel: String,
    showcaseError: String,
    dumpResult: String,
    autoCheckUpdate: Boolean,
    updateSummary: String,
    onRefresh: () -> Unit,
    onRestartScope: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleWaitCountdown: (Boolean) -> Unit,
    onToggleTakeoverHmc: (Boolean) -> Unit,
    onToggleMockLocDebug: (Boolean) -> Unit,
    onStepShowcase: (Int) -> Unit,
    onStopShowcase: () -> Unit,
    onDumpCapture: () -> Unit,
    onOpenReleases: () -> Unit,
    onToggleAutoCheckUpdate: (Boolean) -> Unit,
    onCheckUpdate: () -> Unit,
) {
    val home = page == SettingsPage.HOME
    val homeList = rememberLazyListState()
    val listState = if (home) homeList else rememberLazyListState()
    val scrollBehavior = androidx.compose.runtime.key(page) { MiuixScrollBehavior() }
    BackHandler(enabled = !home) { navigate(SettingsPage.HOME) }
    var confirmRestart by remember { mutableStateOf(false) }

    if (confirmRestart) {
        RestartConfirmDialog(
            onDismiss = { confirmRestart = false },
            onConfirm = {
                confirmRestart = false
                onRestartScope()
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = if (home) stringResource(R.string.app_name) else page.title,
                navigationIcon = {
                    if (!home) IconButton(onClick = { navigate(SettingsPage.HOME) }) {
                        Icon(MiuixIcons.Back, contentDescription = "返回", modifier = Modifier.size(24.dp))
                    }
                },
                scrollBehavior = scrollBehavior,
                actions = {
                    if (!home) return@TopAppBar
                    IconButton(onClick = onRefresh) {
                        RefreshGlyph(color = MiuixTheme.colorScheme.onSurface)
                    }
                    IconButton(
                        onClick = { if (!restarting) confirmRestart = true },
                        enabled = !restarting,
                    ) {
                        RestartGlyph(color = MiuixTheme.colorScheme.onSurface)
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (home) item(key = "status_bento") {
                val amapOk = amapPing.startsWith("ok|")
                val sysuiOk = sysuiPing.startsWith("ok|")
                val allReady = apiVersion > 0 && amapOk && sysuiOk
                val dark = isSystemInDarkTheme()

                val heroBg = if (allReady) {
                    if (dark) Color(0xFF1A3825) else Color(0xFFDFFAE4)
                } else {
                    if (dark) Color(0xFF3D1C1C) else Color(0xFFFDE8E8)
                }
                val watermarkTint = if (allReady) Color(0xFF36D167) else Color(0xFFDC3545)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Left primary semantic status card
                        Box(
                            modifier = Modifier
                                .weight(1.32f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(CardDefaults.CornerRadius))
                                .background(heroBg)
                                .clickable(onClick = onRefresh),
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val r = 46.dp.toPx()
                                val cx = size.width - 14.dp.toPx()
                                val cy = size.height - 10.dp.toPx()
                                drawCircle(
                                    color = watermarkTint.copy(alpha = 0.22f),
                                    radius = r,
                                    center = Offset(cx, cy),
                                    style = Stroke(width = 7.dp.toPx()),
                                )
                                if (allReady) {
                                    val path = Path().apply {
                                        moveTo(cx - r * 0.42f, cy + r * 0.02f)
                                        lineTo(cx - r * 0.10f, cy + r * 0.34f)
                                        lineTo(cx + r * 0.44f, cy - r * 0.28f)
                                    }
                                    drawPath(
                                        path = path,
                                        color = watermarkTint.copy(alpha = 0.26f),
                                        style = Stroke(
                                            width = 7.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round,
                                        ),
                                    )
                                } else {
                                    drawLine(
                                        color = watermarkTint.copy(alpha = 0.26f),
                                        start = Offset(cx, cy - r * 0.36f),
                                        end = Offset(cx, cy + r * 0.10f),
                                        strokeWidth = 7.dp.toPx(),
                                        cap = StrokeCap.Round,
                                    )
                                    drawCircle(
                                        color = watermarkTint.copy(alpha = 0.26f),
                                        radius = 4.5.dp.toPx(),
                                        center = Offset(cx, cy + r * 0.34f),
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = stringResource(
                                            if (allReady) R.string.status_active_title else R.string.status_inactive_title
                                        ),
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = if (apiVersion > 0) {
                                            stringResource(R.string.status_detail_active, BuildConfig.VERSION_NAME)
                                        } else {
                                            stringResource(R.string.status_detail_inactive)
                                        },
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                                Spacer(Modifier.height(18.dp))
                                Text(
                                    text = stringResource(R.string.status_tap_refresh),
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        // Right stacked scope mini cards
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ScopeStatusMiniCard(
                                title = stringResource(R.string.scope_amap),
                                ok = amapOk,
                                statusText = when {
                                    !amapInstalled -> stringResource(R.string.scope_missing)
                                    amapOk -> stringResource(R.string.scope_ready)
                                    else -> stringResource(R.string.scope_waiting)
                                },
                                modifier = Modifier.weight(1f),
                            )
                            ScopeStatusMiniCard(
                                title = stringResource(R.string.scope_sysui),
                                ok = sysuiOk,
                                statusText = if (sysuiOk) {
                                    stringResource(R.string.scope_ready)
                                } else {
                                    stringResource(R.string.scope_waiting)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (restartMessage.isNotEmpty()) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = restartMessage,
                                style = MiuixTheme.textStyles.footnote1,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }

            if (home) item(key = "commute") {
                SmallTitle(text = "地铁通勤")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        val recording = SamplingService.session.value
                        ArrowPreference(title = SettingsPage.SAMPLING.title,
                            summary = if (recording == null) "广州 3 号线 · M3.1 本地对照与双卡采集"
                                else "采集中 · ${SamplingCard(recording).title}",
                            onClick = { navigate(SettingsPage.SAMPLING) })
                        for (entry in listOf(SettingsPage.FINAL, SettingsPage.TRANSFER)) {
                            val rule = metroRules[entry.target]
                            ArrowPreference(title = entry.title, summary = when {
                                rule == null -> "等待连接 LSPosed"
                                !enabled -> "需开启出行超级岛"
                                !rule.enabled -> "已关闭"
                                else -> "提前 ${rule.lead} 站 · " + when {
                                    rule.vibrate && rule.sound -> "振动和响铃"
                                    rule.vibrate -> "仅振动"
                                    rule.sound -> "仅响铃"
                                    else -> "仅通知"
                                }
                            }, onClick = { navigate(entry) })
                        }
                    }
                }
            }

            if (home) item(key = "core") {
                SmallTitle(text = stringResource(R.string.section_core))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        SwitchPreference(
                            title = stringResource(R.string.pref_enabled),
                            summary = stringResource(R.string.pref_enabled_summary),
                            checked = enabled,
                            onCheckedChange = onToggleEnabled,
                        )
                        AnimatedVisibility(
                            visible = enabled,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            SwitchPreference(
                                title = stringResource(R.string.pref_wait_countdown),
                                summary = stringResource(R.string.pref_wait_countdown_summary),
                                checked = waitCountdown,
                                onCheckedChange = onToggleWaitCountdown,
                            )
                        }
                    }
                }
            }

            if (home) item(key = "more") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        ArrowPreference(title = SettingsPage.TOOLS.title,
                            summary = if (showcaseIndex >= 0) "演示中 · $showcaseLabel"
                                else if (mockLocDebug) "模拟定位调试已开启" else "场景演示、调试与兼容性",
                            onClick = { navigate(SettingsPage.TOOLS) })
                        ArrowPreference(title = SettingsPage.ABOUT.title,
                            summary = "v${BuildConfig.VERSION_NAME}", onClick = { navigate(SettingsPage.ABOUT) })
                    }
                }
            }

            if (page == SettingsPage.SAMPLING) item(key = "sampling") { SamplingPanel() }

            val target = page.target
            if (target != null) item(key = target.key) {
                val rule = metroRules[target]
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        when {
                            rule == null -> BasicComponent(title = "请先连接 LSPosed 模块服务")
                            !enabled -> BasicComponent(title = "请先在首页开启出行超级岛")
                            else -> {
                                SwitchPreference(title = "开启${target.title}", checked = rule.enabled,
                                    onCheckedChange = { onMetroChange(target, rule.copy(enabled = it)) })
                                if (rule.enabled) BasicComponent(title = "提前 ${rule.lead} 站",
                                    summary = "点击切换 1 站或 2 站",
                                    onClick = { onMetroChange(target, rule.copy(lead = 3 - rule.lead)) })
                            }
                        }
                    }
                }
                if (enabled && rule != null && rule.enabled) {
                    MetroChannels(rule) { onMetroChange(target, it) }
                    SmallTitle(text = "允许高德后台运行、通知和锁屏显示。按音量键或点击通知、展开岛的停止按钮可停止提醒。提前两站时可展开通知选择剩一站再提醒。")
                }
            }

            if (page == SettingsPage.TOOLS) item(key = "hero_anim") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    TransitHeroAnimation()
                }
            }

            if (page == SettingsPage.TOOLS) item(key = "coexist") {
                SmallTitle(text = stringResource(R.string.section_coexist))
                Card(modifier = Modifier.fillMaxWidth()) {
                    if (hmcInstalled) {
                        SwitchPreference(
                            title = stringResource(R.string.pref_takeover_hmc),
                            summary = stringResource(R.string.pref_takeover_hmc_summary),
                            checked = takeoverHmc,
                            onCheckedChange = onToggleTakeoverHmc,
                        )
                    } else {
                        BasicComponent(
                            title = stringResource(R.string.section_coexist),
                            summary = stringResource(R.string.hmc_not_installed_summary),
                        )
                    }
                }
            }

            if (page == SettingsPage.TOOLS) item(key = "demo") {
                SmallTitle(text = stringResource(R.string.section_demo))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        BasicComponent(
                            title = stringResource(R.string.showcase_title),
                            summary = when {
                                showcaseError.isNotEmpty() -> showcaseError
                                showcaseIndex >= 0 && showcaseTotal > 0 -> stringResource(
                                    R.string.showcase_progress,
                                    showcaseIndex + 1,
                                    showcaseTotal,
                                    showcaseLabel,
                                )
                                else -> stringResource(R.string.showcase_summary)
                            },
                            endActions = {
                                if (showcaseIndex < 0) {
                                    Button(
                                        onClick = { onStepShowcase(1) },
                                        colors = ButtonDefaults.buttonColorsPrimary(),
                                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) {
                                        Text(stringResource(R.string.btn_start_demo))
                                    }
                                }
                            },
                        )
                        AnimatedVisibility(
                            visible = showcaseIndex >= 0,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { onStepShowcase(-1) },
                                    enabled = showcaseIndex > 0,
                                    modifier = Modifier.weight(1f),
                                    insideMargin = PaddingValues(vertical = 8.dp),
                                ) {
                                    Text(stringResource(R.string.btn_prev_step))
                                }
                                Button(
                                    onClick = { onStepShowcase(1) },
                                    enabled = showcaseIndex + 1 < showcaseTotal,
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                    modifier = Modifier.weight(1f),
                                    insideMargin = PaddingValues(vertical = 8.dp),
                                ) {
                                    Text(stringResource(R.string.btn_next_step))
                                }
                                Button(
                                    onClick = onStopShowcase,
                                    modifier = Modifier.weight(1f),
                                    insideMargin = PaddingValues(vertical = 8.dp),
                                ) {
                                    Text(stringResource(R.string.btn_stop_demo))
                                }
                            }
                        }
                        BasicComponent(
                            title = stringResource(R.string.dump_capture_title),
                            summary = dumpResult.ifEmpty { stringResource(R.string.dump_capture_summary) },
                            onClick = onDumpCapture,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.pref_mock_loc_debug),
                            summary = stringResource(R.string.pref_mock_loc_debug_summary),
                            checked = mockLocDebug,
                            onCheckedChange = onToggleMockLocDebug,
                        )
                    }
                }
            }

            if (page == SettingsPage.ABOUT) item(key = "about") {
                SmallTitle(text = stringResource(R.string.section_about))
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column {
                        BasicComponent(
                            title = stringResource(R.string.about_version_title, BuildConfig.VERSION_NAME),
                            summary = stringResource(R.string.about_license_summary),
                            onClick = onOpenReleases,
                        )
                        SwitchPreference(
                            title = stringResource(R.string.pref_auto_check_update),
                            summary = stringResource(R.string.pref_auto_check_update_summary),
                            checked = autoCheckUpdate,
                            onCheckedChange = onToggleAutoCheckUpdate,
                        )
                        BasicComponent(
                            title = stringResource(R.string.check_update_title),
                            summary = updateSummary.ifEmpty { stringResource(R.string.check_update_summary) },
                            onClick = onCheckUpdate,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeStatusMiniCard(
    title: String,
    ok: Boolean,
    statusText: String,
    modifier: Modifier = Modifier,
) {
    val dotColor = if (ok) Color(0xFF28C76F) else Color(0xFFF59E0B)
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                style = MiuixTheme.textStyles.body2,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = statusText,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun UpdateAvailableDialog(
    release: UpdateChecker.ReleaseInfo,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.update_dialog_title, release.version),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.update_dialog_notes_header),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                val formattedNotes = remember(release.body) {
                    UpdateChecker.formatReleaseNotes(release.body)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                        .padding(12.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = formattedNotes.ifEmpty { stringResource(R.string.update_dialog_empty_notes) },
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.btn_update_later))
                    }
                    Button(
                        onClick = onDownload,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.btn_update_download))
                    }
                }
            }
        }
    }
}

@Composable
private fun RestartConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.restart_confirm_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.restart_confirm_body),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    Button(
                        onClick = onConfirm,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.btn_confirm))
                    }
                }
            }
        }
    }
}

@Composable
private fun RefreshGlyph(color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 2.dp.toPx()
        val inset = 2.5.dp.toPx()
        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 285f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        val ax = size.width - inset - 1.5.dp.toPx()
        val ay = inset + 3.2.dp.toPx()
        drawLine(color, Offset(ax - 4.dp.toPx(), ay), Offset(ax, ay), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(ax, ay - 4.dp.toPx()), Offset(ax, ay), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun RestartGlyph(color: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 2.dp.toPx()
        val inset = 2.5.dp.toPx()
        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = androidx.compose.ui.geometry.Size(size.width - inset * 2, size.height - inset * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(size.width / 2f, inset - 0.5.dp.toPx()),
            end = Offset(size.width / 2f, size.height / 2f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

private inline fun <reified T : Enum<T>> T.next(): T {
    val values = enumValues<T>()
    return values[(ordinal + 1) % values.size]
}

@Composable
private fun MetroChannels(rule: MetroRule, change: (MetroRule) -> Unit) {
    SmallTitle(text = "振动")
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            SwitchPreference(title = "开启振动", checked = rule.vibrate,
                onCheckedChange = { change(rule.copy(vibrate = it)) })
            if (rule.vibrate) {
                BasicComponent(title = "振动时长", summary = rule.vibrationDuration.label,
                    onClick = { change(rule.copy(vibrationDuration = rule.vibrationDuration.next())) })
                BasicComponent(title = "振动节奏", summary = rule.pulse.label,
                    onClick = { change(rule.copy(pulse = rule.pulse.next())) })
                BasicComponent(title = "振动强度", summary = "${rule.strength}% · 取决于设备支持",
                    onClick = { change(rule.copy(strength = rule.strength % 100 + 25)) })
            }
        }
    }
    SmallTitle(text = "响铃")
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            SwitchPreference(title = "开启响铃", checked = rule.sound,
                onCheckedChange = { change(rule.copy(sound = it)) })
            if (rule.sound) {
                BasicComponent(title = "响铃时长", summary = rule.soundDuration.label +
                    if (rule.soundDuration == AlertDuration.ONCE) " · 最多 10 秒" else "",
                    onClick = { change(rule.copy(soundDuration = rule.soundDuration.next())) })
                BasicComponent(title = "铃声", summary = rule.tone.label,
                    onClick = { change(rule.copy(tone = rule.tone.next())) })
                BasicComponent(title = "响铃音量", summary = "系统闹钟音量的 ${rule.volume}%",
                    onClick = { change(rule.copy(volume = rule.volume % 100 + 25)) })
            }
        }
    }
    if (!rule.sound && !rule.vibrate) {
        SmallTitle(text = "仅显示提醒通知")
    }
}
