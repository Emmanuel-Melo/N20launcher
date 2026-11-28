package com.tvbox.launcher

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var tvIp: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var btnAccessibility: Button
    private lateinit var btnMirror: Button
    private lateinit var btnBattery: Button
    private lateinit var btnTvMode: Button
    private lateinit var btnRestore: Button
    private lateinit var btnBrightness: Button
    private lateinit var btnHidden: Button
    private lateinit var btnSettings: Button
    private lateinit var appGrid: RecyclerView
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var adapter: AppListAdapter

    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var firstLoad = true
    private var receiverRegistered = false

    /** Todos os apps instalados com ícone (resultado da última consulta). */
    private var allApps: List<AppEntry> = emptyList()
    /** Ordem dos favoritos atualmente visíveis na grade. */
    private var visibleFavoriteKeys: List<String> = emptyList()
    private var showHidden = false

    private val headerRefresher = object : Runnable {
        override fun run() {
            updateHeader()
            mainHandler.postDelayed(this, 2000)
        }
    }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                MirrorService.start(this, result.resultCode, data)
                toast(getString(R.string.mirror_started, serverUrl()))
                if (!RemoteControlAccessibilityService.isEnabled(this)) {
                    mainHandler.postDelayed({ toast(getString(R.string.tip_accessibility)) }, 2500)
                }
            } else {
                toast(getString(R.string.mirror_denied))
            }
            mainHandler.postDelayed({ updateHeader() }, 800)
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            loadApps()
        }
    }

    // ------------------------------------------------------------------ Ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
        bindViews()
        setupGrid()
        setupButtons()

        // Launcher: o botão Voltar apenas retorna ao início da grade.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                scrollToTopAndFocus()
            }
        })

        registerPackageReceiver()
        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        loadApps()
        mainHandler.removeCallbacks(headerRefresher)
        mainHandler.post(headerRefresher)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(headerRefresher)
        super.onPause()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try {
                unregisterReceiver(packageReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        io.shutdown()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Botão Home pressionado com o launcher já aberto.
        scrollToTopAndFocus()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        gridLayoutManager.spanCount = computeSpanCount()
        gridLayoutManager.spanSizeLookup.invalidateSpanIndexCache()
        hideSystemBars()
        updateHeader()
    }

    // ------------------------------------------------------------------ Tela cheia

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    // ------------------------------------------------------------------ Views

    private fun bindViews() {
        tvIp = findViewById(R.id.tvIp)
        tvStatus = findViewById(R.id.tvStatus)
        tvEmpty = findViewById(R.id.tvEmpty)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        btnMirror = findViewById(R.id.btnMirror)
        btnBattery = findViewById(R.id.btnBattery)
        btnTvMode = findViewById(R.id.btnTvMode)
        btnRestore = findViewById(R.id.btnRestore)
        btnBrightness = findViewById(R.id.btnBrightness)
        btnHidden = findViewById(R.id.btnHidden)
        btnSettings = findViewById(R.id.btnSettings)
        appGrid = findViewById(R.id.appGrid)
    }

    private fun computeSpanCount(): Int =
        (resources.configuration.screenWidthDp / 130).coerceIn(4, 10)

    private fun setupGrid() {
        adapter = AppListAdapter(
            onClick = { entry, _ -> launchApp(entry) },
            onLongClick = { entry, section, position -> showAppMenu(entry, section, position) }
        )
        gridLayoutManager = GridLayoutManager(this, computeSpanCount())
        // Cabeçalhos de seção ocupam a linha inteira.
        gridLayoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (adapter.isHeader(position)) gridLayoutManager.spanCount else 1
        }
        appGrid.layoutManager = gridLayoutManager
        appGrid.adapter = adapter
        appGrid.itemAnimator = null
        appGrid.setHasFixedSize(true)
    }

    private fun setupButtons() {
        btnAccessibility.setOnClickListener { showAccessibilityDialog() }
        btnMirror.setOnClickListener { toggleMirror() }
        btnBattery.setOnClickListener { showBatteryDialog() }
        btnTvMode.setOnClickListener { onDisplayButton(enable = true) }
        btnRestore.setOnClickListener { onDisplayButton(enable = false) }
        btnBrightness.setOnClickListener {
            safeStart(BrightnessController.permissionIntent(this))
        }
        btnSettings.setOnClickListener {
            safeStart(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        btnHidden.setOnClickListener {
            showHidden = !showHidden
            rebuildGrid()
            if (showHidden) focusPosition(adapter.firstAppPosition(Section.HIDDEN))
        }
    }

    private fun scrollToTopAndFocus() {
        appGrid.scrollToPosition(0)
        appGrid.post { focusFirstApp() }
    }

    private fun focusFirstApp() {
        val pos = adapter.firstAppPosition()
        if (pos >= 0) focusPosition(pos) else appGrid.requestFocus()
    }

    private fun focusPosition(position: Int) {
        if (position < 0) return
        appGrid.scrollToPosition(position)
        appGrid.post {
            val holder = appGrid.findViewHolderForAdapterPosition(position)
            if (holder != null) {
                holder.itemView.requestFocus()
            } else {
                appGrid.postDelayed({
                    appGrid.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
                }, 120)
            }
        }
    }

    // ------------------------------------------------------------------ Apps

    private fun loadApps() {
        if (io.isShutdown) return
        io.execute {
            val apps = queryApps()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = apps
                rebuildGrid()
                if (firstLoad && apps.isNotEmpty()) {
                    firstLoad = false
                    appGrid.post { focusFirstApp() }
                }
            }
        }
    }

    /**
     * Monta a grade: Favoritos (ordem do usuário) → Todos os apps → Ocultos (opcional).
     * Se [focusKey] for informado, devolve o foco a esse app na [focusSection];
     * caso não exista mais lá, foca o app mais próximo de [fallbackPosition].
     */
    private fun rebuildGrid(
        focusKey: String? = null,
        focusSection: Section? = null,
        fallbackPosition: Int = -1
    ) {
        val byKey = allApps.associateBy { it.key }
        val hidden = HomeLayoutStore.hidden(this)
        val favorites = HomeLayoutStore.favorites(this)
            .filter { byKey.containsKey(it) && it !in hidden }
        val favoriteSet = favorites.toHashSet()
        visibleFavoriteKeys = favorites

        val rest = allApps.filter { it.key !in favoriteSet && it.key !in hidden }
        val hiddenApps = allApps.filter { it.key in hidden }

        val items = ArrayList<GridItem>(allApps.size + 3)
        if (favorites.isNotEmpty()) {
            items += GridItem.Header(getString(R.string.section_favorites), null)
            favorites.forEach { key -> items += GridItem.App(byKey.getValue(key), Section.FAVORITE) }
        } else if (allApps.isNotEmpty()) {
            items += GridItem.Header(
                getString(R.string.section_favorites),
                getString(R.string.section_favorites_empty)
            )
        }
        if (rest.isNotEmpty()) {
            items += GridItem.Header(getString(R.string.section_all), "${rest.size} apps")
            rest.forEach { items += GridItem.App(it, Section.ALL) }
        }
        if (hiddenApps.isEmpty()) showHidden = false
        if (showHidden) {
            items += GridItem.Header(
                getString(R.string.section_hidden),
                getString(R.string.section_hidden_hint)
            )
            hiddenApps.forEach { items += GridItem.App(it, Section.HIDDEN) }
        }

        adapter.submit(items)
        tvEmpty.isVisible = allApps.isEmpty()

        btnHidden.isVisible = hiddenApps.isNotEmpty()
        btnHidden.text = if (showHidden) {
            getString(R.string.btn_hidden_hide)
        } else {
            getString(R.string.btn_hidden_show, hiddenApps.size)
        }

        if (focusKey != null || fallbackPosition >= 0) {
            var pos = if (focusKey != null && focusSection != null) {
                adapter.positionOf(focusKey, focusSection)
            } else {
                -1
            }
            if (pos < 0) pos = adapter.nearestAppPosition(fallbackPosition.coerceAtLeast(0))
            focusPosition(pos)
        }
    }

    // ------------------------------------------------------------------ Menu do app

    private fun showAppMenu(entry: AppEntry, section: Section, position: Int) {
        val key = entry.key
        val options = ArrayList<Pair<String, () -> Unit>>()

        when (section) {
            Section.FAVORITE -> {
                val index = visibleFavoriteKeys.indexOf(key)
                val last = visibleFavoriteKeys.size - 1
                if (index > 0) {
                    options += getString(R.string.menu_move_left) to { moveFavorite(key, -1) }
                }
                if (index in 0 until last) {
                    options += getString(R.string.menu_move_right) to { moveFavorite(key, 1) }
                }
                if (index > 1) {
                    options += getString(R.string.menu_move_first) to { moveFavorite(key, -index) }
                }
                options += getString(R.string.menu_unpin) to {
                    HomeLayoutStore.unpin(this, key)
                    rebuildGrid(key, Section.ALL, position)
                }
                options += getString(R.string.menu_hide) to { hideApp(entry, position) }
            }
            Section.ALL -> {
                options += getString(R.string.menu_pin) to {
                    HomeLayoutStore.pin(this, key)
                    toast(getString(R.string.toast_pinned, entry.label))
                    rebuildGrid(key, Section.FAVORITE, position)
                }
                options += getString(R.string.menu_hide) to { hideApp(entry, position) }
            }
            Section.HIDDEN -> {
                options += getString(R.string.menu_unhide) to {
                    HomeLayoutStore.unhide(this, key)
                    rebuildGrid(key, Section.ALL, position)
                }
                options += getString(R.string.menu_unhide_pin) to {
                    HomeLayoutStore.pin(this, key)
                    rebuildGrid(key, Section.FAVORITE, position)
                }
            }
        }
        options += getString(R.string.menu_info) to { openAppDetails(entry.packageName) }

        AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setIcon(entry.icon.constantState?.newDrawable()?.mutate() ?: entry.icon)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second.invoke()
            }
            .setNegativeButton(R.string.dlg_close, null)
            .show()
    }

    private fun moveFavorite(key: String, delta: Int) {
        if (HomeLayoutStore.move(this, key, delta, visibleFavoriteKeys)) {
            rebuildGrid(key, Section.FAVORITE)
        }
    }

    private fun hideApp(entry: AppEntry, position: Int) {
        HomeLayoutStore.hide(this, entry.key)
        toast(getString(R.string.toast_hidden, entry.label))
        rebuildGrid(fallbackPosition = position)
    }

    @Suppress("DEPRECATION")
    private fun queryActivities(intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            packageManager.queryIntentActivities(intent, 0)
        }

    private fun queryApps(): List<AppEntry> {
        val pm = packageManager
        val result = LinkedHashMap<String, AppEntry>()
        val packagesSeen = HashSet<String>()
        for (category in listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)) {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (ri in queryActivities(intent)) {
                val ai = ri.activityInfo ?: continue
                if (ai.packageName == packageName) continue
                val key = ai.packageName + "/" + ai.name
                if (result.containsKey(key)) continue
                // Apps só de TV entram; apps que já têm ícone LAUNCHER não são duplicados.
                if (category == Intent.CATEGORY_LEANBACK_LAUNCHER &&
                    packagesSeen.contains(ai.packageName)
                ) continue
                try {
                    result[key] = AppEntry(
                        label = ri.loadLabel(pm).toString(),
                        packageName = ai.packageName,
                        activityName = ai.name,
                        icon = ri.loadIcon(pm)
                    )
                    packagesSeen.add(ai.packageName)
                } catch (_: Exception) {
                }
            }
        }
        return result.values.sortedBy { it.label.lowercase() }
    }

    private fun launchApp(entry: AppEntry) {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(entry.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (!safeStart(intent)) {
            packageManager.getLaunchIntentForPackage(entry.packageName)?.let { safeStart(it) }
        }
    }

    private fun openAppDetails(pkg: String) {
        safeStart(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun registerPackageReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            this, packageReceiver, filter, ContextCompat.RECEIVER_EXPORTED
        )
        receiverRegistered = true
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ------------------------------------------------------------------ Cabeçalho

    private fun serverUrl(): String {
        val ip = NetworkUtils.localIpv4(this)
        return if (ip != null) "http://$ip:${MirrorService.PORT}" else getString(R.string.no_network)
    }

    private fun updateHeader() {
        if (isFinishing || isDestroyed) return
        tvIp.text = serverUrl()

        val acc = RemoteControlAccessibilityService.isEnabled(this)
        val battery = BatteryHelper.isIgnoringOptimizations(this)
        val bright = BrightnessController.canWrite(this)
        val secure = DisplayModeManager.hasSecurePermission(this)
        val tv = DisplayModeManager.isTvResolutionActive(this)
        val real = ScreenInfo.real(this)
        val hdmi = when (HdmiMonitor.hdmiConnected) {
            true -> "conectado"
            false -> "desconectado"
            null -> "?"
        }
        val server = if (MirrorService.isRunning) {
            "ATIVO (${MirrorService.clientCount} cliente(s))"
        } else {
            MirrorService.lastError?.let { "PARADO – $it" } ?: "PARADO"
        }

        tvStatus.text = buildString {
            append("Servidor: ").append(server)
            append("  •  Tela: ").append(real.width).append('x').append(real.height)
            append(" @").append(real.densityDpi).append("dpi")
            append("  •  HDMI: ").append(hdmi)
            append("  •  Secure Settings: ").append(if (secure) "✓" else "✗ (adb)")
        }

        btnAccessibility.setText(
            if (acc) R.string.btn_accessibility_on else R.string.btn_accessibility_off
        )
        btnMirror.setText(
            if (MirrorService.isRunning) R.string.btn_mirror_stop else R.string.btn_mirror_start
        )
        btnBattery.setText(if (battery) R.string.btn_battery_on else R.string.btn_battery_off)
        btnTvMode.setText(if (tv) R.string.btn_tv_mode_on else R.string.btn_tv_mode)
        btnBrightness.setText(if (bright) R.string.btn_brightness_on else R.string.btn_brightness_off)
    }

    // ------------------------------------------------------------------ Ações

    private fun toggleMirror() {
        if (MirrorService.isRunning) {
            MirrorService.stop(this)
            toast(getString(R.string.mirror_stopped))
            mainHandler.postDelayed({ updateHeader() }, 500)
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        try {
            projectionLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            toast("Captura de tela indisponível neste aparelho")
        }
    }

    private fun showAccessibilityDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dlg_accessibility_title)
            .setMessage(R.string.dlg_accessibility_msg)
            .setPositiveButton(R.string.dlg_open_accessibility) { _, _ ->
                safeStart(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .setNeutralButton(R.string.dlg_open_app_info) { _, _ -> openAppDetails(packageName) }
            .setNegativeButton(R.string.dlg_close, null)
            .show()
    }

    private fun showBatteryDialog() {
        val status = if (BatteryHelper.isIgnoringOptimizations(this)) {
            "otimização desativada ✓"
        } else {
            "otimizado pelo sistema (pode ser suspenso)"
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dlg_battery_title)
            .setMessage(getString(R.string.dlg_battery_msg, status))
            .setPositiveButton(R.string.dlg_battery_android) { _, _ ->
                if (!BatteryHelper.requestIgnoreOptimizations(this)) {
                    toast("Não foi possível abrir a tela de otimização")
                }
            }
            .setNeutralButton(R.string.dlg_battery_samsung) { _, _ ->
                if (!BatteryHelper.openSamsungDeepSleepSettings(this)) {
                    toast("Tela da Samsung indisponível")
                }
            }
            .setNegativeButton(R.string.dlg_close, null)
            .show()
    }

    private fun onDisplayButton(enable: Boolean) {
        if (!DisplayModeManager.hasSecurePermission(this)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.dlg_secure_title)
                .setMessage(getString(R.string.dlg_secure_msg, packageName))
                .setPositiveButton(R.string.dlg_try_anyway) { _, _ -> runDisplayChange(enable) }
                .setNegativeButton(R.string.dlg_close, null)
                .show()
        } else {
            runDisplayChange(enable)
        }
    }

    private fun runDisplayChange(enable: Boolean) {
        toast(getString(R.string.display_applying))
        val appContext = applicationContext
        if (io.isShutdown) return
        io.execute {
            val result = if (enable) {
                DisplayModeManager.applyTvMode(appContext)
            } else {
                DisplayModeManager.restore(appContext)
            }
            mainHandler.post {
                if (result.success) {
                    Toast.makeText(appContext, result.message, Toast.LENGTH_LONG).show()
                } else if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.display_failed_title)
                        .setMessage(
                            result.message + "\n\n" + getString(R.string.dlg_secure_msg, packageName)
                        )
                        .setPositiveButton(R.string.dlg_close, null)
                        .show()
                } else {
                    Toast.makeText(appContext, result.message, Toast.LENGTH_LONG).show()
                }
                if (!isFinishing && !isDestroyed) updateHeader()
            }
        }
    }

    // ------------------------------------------------------------------ Utilitários

    private fun safeStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        toast("Tela não disponível neste aparelho")
        false
    } catch (_: SecurityException) {
        toast("Acesso negado pelo sistema")
        false
    }

    private fun toast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
    }
}
