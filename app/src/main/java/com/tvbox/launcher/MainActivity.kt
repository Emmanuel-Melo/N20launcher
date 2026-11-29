package com.tvbox.launcher

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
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

    // Top Shelf
    private lateinit var tvIp: TextView
    private lateinit var tvStatus: TextView
    private lateinit var serverDot: View
    private lateinit var btnTvMode: Button
    private lateinit var btnRestore: Button
    private lateinit var btnOverlay: Button
    private lateinit var btnAccessibility: Button
    private lateinit var btnMirror: Button
    private lateinit var btnBattery: Button
    private lateinit var btnScreenSaver: Button
    private lateinit var btnBrightness: Button
    private lateinit var btnSettings: Button

    // Grade
    private lateinit var tvEmpty: TextView
    private lateinit var appGrid: RecyclerView
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var adapter: HomeGridAdapter

    // Protetor de tela
    private lateinit var screenSaver: ScreenSaverController
    private var swallowTouch = false
    private var swallowKeyCode = KeyEvent.KEYCODE_UNKNOWN

    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var firstLoad = true
    private var receiverRegistered = false

    /** Todos os apps instalados que podem ser abertos (última consulta). */
    private var allApps: List<AppEntry> = emptyList()
    /** Ordem dos apps da Home atualmente visíveis. */
    private var visiblePackages: List<String> = emptyList()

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

    // ================================================================== Ciclo de vida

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
        setupShelfButtons()

        screenSaver = ScreenSaverController(
            this,
            findViewById(R.id.screenSaver),
            findViewById(R.id.saverClockBox)
        )
        // Comandos recebidos pelo WebSocket também contam como atividade.
        RemoteActivityBus.setListener { screenSaver.onUserActivity() }

        // Launcher: Voltar apenas retorna ao início da grade.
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
        screenSaver.onResume()
    }

    override fun onPause() {
        screenSaver.onPause()
        mainHandler.removeCallbacks(headerRefresher)
        super.onPause()
    }

    override fun onDestroy() {
        RemoteActivityBus.setListener(null)
        screenSaver.release()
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
        screenSaver.onUserActivity()
        scrollToTopAndFocus()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        gridLayoutManager.spanCount = computeSpanCount()
        hideSystemBars()
        updateHeader()
    }

    // ================================================================== Interação / protetor

    override fun onUserInteraction() {
        super.onUserInteraction()
        screenSaver.onUserActivity()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isVolume = code == KeyEvent.KEYCODE_VOLUME_UP ||
            code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE

        // Protetor ativo: a primeira tecla só acorda a tela (não abre app nem clica botão).
        if (screenSaver.isActive) {
            screenSaver.onUserActivity()
            if (isVolume) return super.dispatchKeyEvent(event)
            if (event.action == KeyEvent.ACTION_DOWN) swallowKeyCode = code
            return true
        }
        if (swallowKeyCode != KeyEvent.KEYCODE_UNKNOWN && code == swallowKeyCode) {
            if (event.action == KeyEvent.ACTION_UP) swallowKeyCode = KeyEvent.KEYCODE_UNKNOWN
            return true
        }

        screenSaver.onUserActivity()
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Protetor ativo: o toque só acorda a tela e é descartado até o dedo sair.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && screenSaver.isActive) {
            screenSaver.onUserActivity()
            swallowTouch = true
            return true
        }
        if (swallowTouch) {
            if (ev.actionMasked == MotionEvent.ACTION_UP ||
                ev.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                swallowTouch = false
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    // ================================================================== Tela cheia

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    // ================================================================== Views

    private fun bindViews() {
        tvIp = findViewById(R.id.tvIp)
        tvStatus = findViewById(R.id.tvStatus)
        serverDot = findViewById(R.id.serverDot)
        btnTvMode = findViewById(R.id.btnTvMode)
        btnRestore = findViewById(R.id.btnRestore)
        btnOverlay = findViewById(R.id.btnOverlay)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        btnMirror = findViewById(R.id.btnMirror)
        btnBattery = findViewById(R.id.btnBattery)
        btnScreenSaver = findViewById(R.id.btnScreenSaver)
        btnBrightness = findViewById(R.id.btnBrightness)
        btnSettings = findViewById(R.id.btnSettings)
        tvEmpty = findViewById(R.id.tvEmpty)
        appGrid = findViewById(R.id.appGrid)
    }

    private fun computeSpanCount(): Int =
        (resources.configuration.screenWidthDp / 170).coerceIn(3, 8)

    private fun setupGrid() {
        adapter = HomeGridAdapter(
            onAppClick = { launchApp(it) },
            onAppLongClick = { entry, position -> showAppMenu(entry, position) },
            onAddClick = { openAppPicker() }
        )
        gridLayoutManager = GridLayoutManager(this, computeSpanCount())
        appGrid.layoutManager = gridLayoutManager
        appGrid.adapter = adapter
        appGrid.itemAnimator = null
        appGrid.setHasFixedSize(true)
    }

    private fun setupShelfButtons() {
        btnTvMode.setOnClickListener { onDisplayButton(enable = true) }
        btnRestore.setOnClickListener { onDisplayButton(enable = false) }
        btnOverlay.setOnClickListener {
            if (LandscapeLock.canDrawOverlays(this)) {
                toast(getString(R.string.toast_overlay_ok))
                LandscapeLock.ensure(this)
            } else {
                safeStart(LandscapeLock.permissionIntent(this))
            }
        }
        btnAccessibility.setOnClickListener { showAccessibilityDialog() }
        btnMirror.setOnClickListener { toggleMirror() }
        btnBattery.setOnClickListener { showBatteryDialog() }
        btnScreenSaver.setOnClickListener { screenSaver.show() }
        btnBrightness.setOnClickListener {
            safeStart(BrightnessController.permissionIntent(this))
        }
        btnSettings.setOnClickListener {
            safeStart(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        // Leve crescimento dos botões em foco, no mesmo ritmo dos cartões.
        listOf(
            btnTvMode, btnRestore, btnOverlay, btnAccessibility, btnMirror,
            btnBattery, btnScreenSaver, btnBrightness, btnSettings
        ).forEach { button ->
            button.setOnFocusChangeListener { v, hasFocus ->
                val scale = if (hasFocus) 1.06f else 1f
                v.animate().scaleX(scale).scaleY(scale)
                    .setDuration(HomeGridAdapter.FOCUS_DURATION_MS).start()
            }
        }
    }

    private fun scrollToTopAndFocus() {
        appGrid.scrollToPosition(0)
        appGrid.post { focusPosition(0) }
    }

    private fun focusPosition(position: Int) {
        if (position < 0 || position >= adapter.itemCount) return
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

    // ================================================================== Apps

    private fun loadApps() {
        if (io.isShutdown) return
        io.execute {
            val apps = AppRepository.loadLaunchableApps(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allApps = apps
                rebuildGrid()
                if (firstLoad) {
                    firstLoad = false
                    appGrid.post { focusPosition(0) }
                }
            }
        }
    }

    /**
     * Monta a grade com os apps escolhidos (na ordem salva) e o cartão "+ Adicionar App"
     * no fim. Se [focusPackage] for informado, devolve o foco a ele; senão, ao item mais
     * próximo de [fallbackPosition].
     */
    private fun rebuildGrid(focusPackage: String? = null, fallbackPosition: Int = -1) {
        val byPackage = allApps.associateBy { it.packageName }
        val packages = HomeAppsStore.packages(this).filter { byPackage.containsKey(it) }
        visiblePackages = packages

        val items = ArrayList<HomeItem>(packages.size + 1)
        packages.forEach { items += HomeItem.App(byPackage.getValue(it)) }
        items += HomeItem.Add

        adapter.submit(items)
        tvEmpty.isVisible = packages.isEmpty()

        if (focusPackage != null || fallbackPosition >= 0) {
            var pos = focusPackage?.let { adapter.positionOf(it) } ?: -1
            if (pos < 0) pos = adapter.nearestPosition(fallbackPosition.coerceAtLeast(0))
            focusPosition(pos)
        }
    }

    private fun launchApp(entry: AppEntry) {
        val intent = AppRepository.launchIntent(this, entry.packageName)
        if (intent == null) {
            toast("Não foi possível abrir ${entry.label}")
            loadApps()
            return
        }
        safeStart(
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
        )
    }

    private fun openAppPicker() {
        if (allApps.isEmpty()) {
            toast(getString(R.string.picker_loading))
            if (io.isShutdown) return
            io.execute {
                val apps = AppRepository.loadLaunchableApps(applicationContext)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    allApps = apps
                    rebuildGrid()
                    showPicker()
                }
            }
        } else {
            showPicker()
        }
    }

    private fun showPicker() {
        AppPickerDialog(this, allApps, HomeAppsStore.packages(this)) { chosen ->
            val before = visiblePackages.toSet()
            HomeAppsStore.save(this, chosen)
            val firstNew = chosen.firstOrNull { it !in before && allApps.any { a -> a.packageName == it } }
            rebuildGrid(focusPackage = firstNew, fallbackPosition = adapter.addCardPosition().coerceAtLeast(0))
            if (firstNew == null) focusPosition(adapter.addCardPosition())
        }.show()
    }

    /** Segurar OK/Enter no cartão: remover da Home (sem desinstalar), reordenar ou ver info. */
    private fun showAppMenu(entry: AppEntry, position: Int) {
        val pkg = entry.packageName
        val index = visiblePackages.indexOf(pkg)
        val last = visiblePackages.size - 1
        val options = ArrayList<Pair<String, () -> Unit>>()

        options += getString(R.string.menu_remove) to {
            HomeAppsStore.remove(this, pkg)
            toast(getString(R.string.toast_removed, entry.label))
            rebuildGrid(fallbackPosition = position)
        }
        if (index > 0) {
            options += getString(R.string.menu_move_left) to { moveApp(pkg, -1) }
        }
        if (index in 0 until last) {
            options += getString(R.string.menu_move_right) to { moveApp(pkg, 1) }
        }
        if (index > 1) {
            options += getString(R.string.menu_move_first) to { moveApp(pkg, -index) }
        }
        options += getString(R.string.menu_info) to { openAppDetails(pkg) }

        AlertDialog.Builder(this)
            .setTitle(entry.label)
            .setIcon(entry.icon.constantState?.newDrawable()?.mutate() ?: entry.icon)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second.invoke()
            }
            .setNegativeButton(R.string.dlg_close, null)
            .show()
    }

    private fun moveApp(pkg: String, delta: Int) {
        if (HomeAppsStore.move(this, pkg, delta, visiblePackages)) {
            rebuildGrid(focusPackage = pkg)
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

    // ================================================================== Top Shelf

    private fun serverUrl(): String {
        val ip = NetworkUtils.localIpv4(this)
        return if (ip != null) "http://$ip:${MirrorService.PORT}" else getString(R.string.no_network)
    }

    private fun updateHeader() {
        if (isFinishing || isDestroyed) return
        tvIp.text = serverUrl()

        val running = MirrorService.isRunning
        serverDot.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (running) R.color.ok_green else R.color.dot_idle)
        )

        val acc = RemoteControlAccessibilityService.isEnabled(this)
        val battery = BatteryHelper.isIgnoringOptimizations(this)
        val bright = BrightnessController.canWrite(this)
        val secure = DisplayModeManager.hasSecurePermission(this)
        val tv = DisplayModeManager.isTvResolutionActive(this)
        val real = ScreenInfo.real(this)
        val hdmi = when (HdmiMonitor.hdmiConnected) {
            true -> "HDMI conectado"
            false -> "HDMI desconectado"
            null -> "HDMI ?"
        }
        val server = if (running) {
            "Controle remoto ativo · ${MirrorService.clientCount} conectado(s)"
        } else {
            MirrorService.lastError?.let { "Servidor parado · $it" } ?: "Servidor parado"
        }

        tvStatus.text = buildString {
            append(server)
            append('\n')
            append(real.width).append('×').append(real.height)
            append(" · ").append(real.densityDpi).append(" dpi")
            append(" · ").append(hdmi)
            if (!secure) append(" · Modo TV requer adb")
        }

        btnTvMode.setText(if (tv) R.string.btn_tv_mode_on else R.string.btn_tv_mode)
        btnOverlay.setText(
            if (LandscapeLock.canDrawOverlays(this)) R.string.btn_overlay_on
            else R.string.btn_overlay_off
        )
        btnAccessibility.setText(
            if (acc) R.string.btn_accessibility_on else R.string.btn_accessibility_off
        )
        btnMirror.setText(if (running) R.string.btn_mirror_stop else R.string.btn_mirror_start)
        btnBattery.setText(if (battery) R.string.btn_battery_on else R.string.btn_battery_off)
        btnBrightness.setText(if (bright) R.string.btn_brightness_on else R.string.btn_brightness_off)
    }

    // ================================================================== Ações da Top Shelf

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

    // ================================================================== Utilitários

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
