package com.loomis.stream

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.loomis.stream.ai.AiBackend
import com.loomis.stream.ai.AiCommandParser
import com.loomis.stream.ai.AiKeyVault
import com.loomis.stream.ai.AiMode
import com.loomis.stream.ai.AiRouteInput
import com.loomis.stream.ai.AiRouter
import com.loomis.stream.ai.AiTask
import com.loomis.stream.ai.CloudAiClient
import com.loomis.stream.ai.CloudProvider
import com.loomis.stream.ai.LocalLlamaBridge
import com.loomis.stream.ai.LocalModelCatalog
import com.loomis.stream.ai.LocalModelManager
import com.loomis.stream.ai.LocalModelSpec
import com.loomis.stream.ai.SnapdragonMonitor
import com.loomis.stream.ai.SnapdragonOptimizer
import com.loomis.stream.config.BorderStyle
import com.loomis.stream.config.InteractionProfile
import com.loomis.stream.config.ProfileKind
import com.loomis.stream.config.ProfileStore
import com.loomis.stream.config.ReticleShape
import com.loomis.stream.config.TurnMode
import com.loomis.stream.config.UiThemePreset
import com.loomis.stream.config.WindowAnchorMode
import com.loomis.stream.input.ControllerProfile
import com.loomis.stream.input.GamepadManager
import com.loomis.stream.input.StickRole
import rikka.shizuku.Shizuku
import java.io.File
import java.util.Locale

/** Start screen: readiness status, 5 calm grouped tabs (Overview, AI, Input, Display, Profiles) & sticky VR launch bar. */
class StartActivity : ComponentActivity() {
    private enum class DashTab(val label: String) {
        OVERVIEW("Overview"),
        AI("AI"),
        INPUT("Input"),
        DISPLAY("Display"),
        PROFILES("Profiles"),
    }

    private lateinit var prefs: Prefs
    private lateinit var aiVault: AiKeyVault
    private lateinit var gamepadManager: GamepadManager
    private lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var tabBar: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var footerBar: LinearLayout
    private lateinit var statusStrip: LinearLayout

    private var activeTab = DashTab.OVERVIEW
    @Volatile private var aiModelStatus: String? = null
    @Volatile private var aiProgressPct: Int? = null
    @Volatile private var aiActiveDownloadId: String? = null
    @Volatile private var aiTestReply: String? = null
    @Volatile private var aiTestBusy = false
    @Volatile private var cachedHwText: String = "Checking device"
    private var liveProgressBar: ProgressBar? = null
    private var liveProgressLabel: TextView? = null
    private var profileStatus: String? = null
    private var statusMessage: String? = null
    private val aiExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val dlExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var activeQuickCloud: CloudAiClient? = null
    private fun uiAlive() = !isFinishing && !isDestroyed

    private val exportProfilesDoc = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            dlExecutor.execute {
                val msg = runCatching {
                    val items = ProfileStore.importJson(prefs.interactionProfilesJson).getOrNull()?.profiles ?: ProfileStore.builtIns()
                    val json = ProfileStore.exportJson(items, prefs.activeProfileId)
                    contentResolver.openOutputStream(uri)?.use { out -> out.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: error("Couldn't open file for export")
                    "Exported interaction profiles JSON"
                }.getOrElse { e -> "Export failed: ${e.message}" }
                runOnUiThread { if (uiAlive()) { profileStatus = msg; render() } }
            }
        }
    }

    private val importProfilesDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            dlExecutor.execute {
                val msg = runCatching {
                    val raw = contentResolver.openInputStream(uri)?.use { input ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            total += n
                            if (total > 2 * 1024 * 1024) error("Profile JSON exceeds 2 MB limit")
                            buf.write(chunk, 0, n)
                        }
                        buf.toString("UTF-8")
                    } ?: error("Couldn't read file")
                    val bundle = ProfileStore.importJson(raw).getOrThrow()
                    prefs.interactionProfilesJson = ProfileStore.exportJson(bundle.profiles, bundle.activeId)
                    prefs.activeProfileId = bundle.activeId
                    bundle.profiles.firstOrNull { it.id == bundle.activeId }?.let(::applyProfileToPrefs)
                    val mig = bundle.migratedFrom?.let { " (migrated v$it -> v${bundle.schemaVersion})" }.orEmpty()
                    "Imported ${bundle.profiles.size} profiles$mig"
                }.getOrElse { e -> "Invalid JSON: ${e.message}" }
                runOnUiThread { if (uiAlive()) { profileStatus = msg; render() } }
            }
        }
    }

    /** Imports a user-chosen GGUF model via SAF into app-private storage (no storage permission). */
    private val pickGgufModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = runCatching {
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: "qwen3-1.7b.gguf"
            aiModelStatus = "Importing $name"
            aiProgressPct = 0
            render()
            dlExecutor.execute {
                try {
                    val file = LocalLlamaBridge.importModel(this, uri, name) { pct ->
                        if (pct % 5 == 0 || pct == 100) {
                            aiProgressPct = pct
                            aiModelStatus = "Importing $name ($pct%)"
                            runOnUiThread { if (uiAlive()) updateAiProgressUi() }
                        }
                    }
                    prefs.aiLocalModelPath = file.absolutePath
                    prefs.aiLocalModelName = file.name
                    aiProgressPct = null
                    aiModelStatus = "Ready: ${file.name} (${LocalModelCatalog.formatBytes(file.length())})"
                } catch (e: Exception) {
                    aiProgressPct = null
                    aiModelStatus = e.message ?: "Failed to import GGUF model"
                }
                runOnUiThread { if (uiAlive()) render() }
            }
        }
    }

    /** Stores the PC address field when leaving Overview or the start screen. */
    private var savePc: (() -> Unit)? = null
    private var pendingStereo = true

    private val roomPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            prefs.room = false
            Toast.makeText(this, "Room scan needs camera permission", Toast.LENGTH_SHORT).show()
        }
        launch(pendingStereo)
    }

    private val binderReady = Shizuku.OnBinderReceivedListener { runOnUiThread(::render) }
    private val binderDead = Shizuku.OnBinderDeadListener { runOnUiThread(::render) }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread(::render) }
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prefs.hands = granted
        if (!granted) Toast.makeText(this, "Hand tracking needs camera permission", Toast.LENGTH_SHORT).show()
        render()
    }

    private val pickCustomEnv = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val mime = contentResolver.getType(uri).orEmpty()
            val isVideo = mime.startsWith("video/")
            val name = runCatching {
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()?.substringBeforeLast('.')?.take(24) ?: if (isVideo) "Custom 360 video" else "Custom 360 photo"
            prefs.customEnvUri = uri.toString()
            prefs.customEnvName = name
            prefs.customEnvIsVideo = isVideo
            prefs.environment = if (isVideo) Environment.CUSTOM_VIDEO else Environment.CUSTOM_PHOTO
            Toast.makeText(this, "Selected $name", Toast.LENGTH_SHORT).show()
            render()
        }
    }

    private val exportRoom = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            val text = SpatialStore.backupText(this)
            val ok = text != null && runCatching {
                contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: error("no stream")
            }.isSuccess
            statusMessage = if (ok) "Backup saved" else "Couldn't write the backup file"
            render()
        }
    }

    private val importRoom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val message = runCatching {
                val text = contentResolver.openInputStream(uri)?.use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > 64 * 1024 * 1024) throw IllegalArgumentException("Backup file is too large")
                        buf.write(chunk, 0, n)
                    }
                    buf.toString("UTF-8")
                } ?: throw IllegalArgumentException("Couldn't read that file")
                SpatialStore.restoreBackup(this, text)
            }.getOrElse { it.message ?: "Couldn't restore that file" }
            statusMessage = message
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            render()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        prefs = Prefs(this)
        aiVault = AiKeyVault(this)
        gamepadManager = GamepadManager(this, onDevicesChanged = { runOnUiThread(::render) })

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        header.addView(label("Loomis", 28f, 500, TEXT).apply { letterSpacing = -0.02f })
        header.addView(label("Spatial workspace and local AI for your headset", 14f, 400, TEXT_2).apply {
            setPadding(0, dp(4), 0, dp(12))
        })
        statusStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(statusStrip, WRAP_CONTENT, WRAP_CONTENT)
        }
        header.addView(statusScroll, params(bottom = 12))
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(CARD)
                setStroke(maxOf(1, dp(1) / 2), HAIRLINE)
            }
        }
        header.addView(tabBar, MATCH_PARENT, WRAP_CONTENT)
        root.addView(header, MATCH_PARENT, WRAP_CONTENT)

        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(20))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(list, MATCH_PARENT, WRAP_CONTENT)
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        footerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(16))
            setBackgroundColor(SURFACE_DEEP)
        }
        footerBar.addView(pill("Start VR", Pill.Primary) { enter(true) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.4f).apply { rightMargin = dp(8) })
        footerBar.addView(pill("Flat view", Pill.Secondary) { enter(false) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        root.addView(divider())
        root.addView(footerBar, MATCH_PARENT, WRAP_CONTENT)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
            header.setPadding(dp(20), bars.top + dp(16), dp(20), dp(8))
            footerBar.setPadding(dp(20), dp(12), dp(20), bars.bottom + dp(12))
            insets
        }
        setContentView(root)

        Shizuku.addBinderReceivedListenerSticky(binderReady)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permission)

        // Probe Snapdragon backend off the UI thread so renderAi() never triggers synchronous dlopen.
        aiExecutor.execute {
            cachedHwText = runCatching { SnapdragonMonitor(this).formatSummary(ThermalGuard.Level.COOL) }
                .getOrDefault("Android device")
            runOnUiThread { if (activeTab == DashTab.AI) render() }
        }
        // Automatically unpack a preloaded bundled GGUF model (e.g., Qwen3 0.6B Q4_K_M) in the background on first launch.
        if (prefs.aiLocalModelPath.isEmpty() || !File(prefs.aiLocalModelPath).isFile) {
            dlExecutor.execute {
                val unpacked = LocalModelManager.ensureBundledModel(this, prefs) { p ->
                    aiProgressPct = if (p.done || p.error != null) null else p.percent
                    aiModelStatus = p.error ?: p.message
                    runOnUiThread {
                        if (!uiAlive()) return@runOnUiThread
                        if (p.done || p.error != null) render() else updateAiProgressUi()
                    }
                }
                if (unpacked != null) {
                    aiProgressPct = null
                    aiModelStatus = "Preloaded ready: ${unpacked.name}"
                    runOnUiThread { if (uiAlive()) render() }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        gamepadManager.start()
        render()
    }

    override fun onPause() {
        super.onPause()
        gamepadManager.stop()
        savePc?.invoke()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReady)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permission)
        LocalModelManager.cancelActiveDownload()
        activeQuickCloud?.cancel()
        LocalLlamaBridge.cancel()
        aiExecutor.shutdownNow()
        dlExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun selectTab(tab: DashTab) {
        if (tab == activeTab) return
        if (activeTab == DashTab.OVERVIEW) {
            savePc?.invoke()
            savePc = null
        }
        activeTab = tab
        render()
        scroll.scrollTo(0, 0)
        list.alpha = 0f
        list.translationY = dp(8).toFloat()
        list.animate().alpha(1f).translationY(0f).setDuration(180L).setInterpolator(EASE_OUT).start()
    }

    /** Updates progress label and bar in place so typing in EditText fields is never interrupted. */
    private fun updateAiProgressUi() {
        val bar = liveProgressBar
        val lbl = liveProgressLabel
        val pct = aiProgressPct
        if (lbl != null) {
            val txt = aiModelStatus.orEmpty()
            lbl.text = txt
            lbl.visibility = if (txt.isEmpty()) View.GONE else View.VISIBLE
        }
        if (bar != null && pct != null) {
            bar.visibility = View.VISIBLE
            bar.progress = pct.coerceIn(0, 100)
        } else if (bar != null) {
            bar.visibility = View.GONE
        }
    }

    private fun render() {
        liveProgressBar = null
        liveProgressLabel = null
        renderStatusStrip()
        renderTabBar()
        list.removeAllViews()
        when (activeTab) {
            DashTab.OVERVIEW -> renderOverview()
            DashTab.AI -> renderAi()
            DashTab.INPUT -> renderInput()
            DashTab.DISPLAY -> renderDisplay()
            DashTab.PROFILES -> renderProfiles()
        }
    }

    private fun renderStatusStrip() {
        statusStrip.removeAllViews()
        val shizukuReady = ShellClient.state(this) == ShellClient.State.READY
        val camReady = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val aiReady = prefs.aiLocalModelPath.isNotEmpty() && File(prefs.aiLocalModelPath).isFile
        val padReady = gamepadManager.devices.isNotEmpty()
        fun chip(name: String, state: Int): View {
            val dotColor = when (state) {
                2 -> GOOD
                1 -> WARN
                else -> MUTED_DOT
            }
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(CARD)
                    setStroke(maxOf(1, dp(1) / 2), HAIRLINE)
                }
                addView(View(this@StartActivity).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
                }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { rightMargin = dp(8) })
                addView(label(name, 12f, 500, if (state == 2) TEXT else TEXT_2))
            }
        }
        val items = listOf(
            "Shizuku" to if (shizukuReady) 2 else 1,
            "Camera" to if (camReady) 2 else 0,
            "Local AI" to if (aiReady) 2 else if (aiProgressPct != null) 1 else 0,
            "Gamepad" to if (padReady) 2 else 0,
        )
        items.forEachIndexed { idx, (name, st) ->
            statusStrip.addView(chip(name, st), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (idx < items.lastIndex) rightMargin = dp(8)
            })
        }
    }

    private fun renderTabBar() {
        tabBar.removeAllViews()
        DashTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val view = label(tab.label, 13f, if (selected) 500 else 400, if (selected) TEXT else TEXT_2).apply {
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = dp(36)
                background = if (selected) GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(FIELD_ACTIVE)
                    setStroke(maxOf(1, dp(1) / 2), HAIRLINE_STRONG)
                } else null
                isClickable = true
                isFocusable = true
                setOnClickListener { selectTab(tab) }
            }
            tabBar.addView(view, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    private fun renderOverview() {
        card("App windows") {
            val state = ShellClient.state(this@StartActivity)
            val (message, action) = when (state) {
                ShellClient.State.NOT_INSTALLED -> "Opening apps inside VR requires the free Shizuku app. No root needed." to "Install Shizuku"
                ShellClient.State.NOT_RUNNING -> "Shizuku is installed but not running. Start it via Wireless debugging after reboot." to "Open Shizuku"
                ShellClient.State.NO_PERMISSION -> "Shizuku is running. Grant this app permission to open virtual displays." to "Grant permission"
                ShellClient.State.READY -> "Ready. Apps open as floating windows inside VR." to null
            }
            addView(body(message, bottom = if (action != null) 12 else 0))
            if (action != null) addView(pill(action, Pill.Tinted) { resolve(state) })
        }

        card("Room memory") {
            addView(body("Saves walls, floor, ceiling and furniture tops locally so windows return where you left them."))
            addView(label(SpatialStore.summary(this@StartActivity), 13f, 500, TEXT_3).apply { setPadding(0, 0, 0, dp(12)) })
            addView(divider())
            addView(toggleRow("Scan room on entry", prefs.room) { prefs.room = it })
            addView(divider())
            addView(toggleRow("Depth occlusion (if ARCore supports)", prefs.realWorldOcclusion) { prefs.realWorldOcclusion = it })
            addView(divider())
            addView(toggleRow("Room light matching", prefs.realWorldLightMatch) { prefs.realWorldLightMatch = it })
            addView(divider())
            addView(toggleRow("Safety breakthrough near walls", prefs.safetyBreakthrough) { prefs.safetyBreakthrough = it })
            addView(divider())
            addView(toggleRow("Surface snap preview", prefs.surfaceSnapPreview) { prefs.surfaceSnapPreview = it })
            addView(divider())
            val blendRow = LinearLayout(this@StartActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(4))
            }
            blendRow.addView(pill("Immersion ${prefs.envImmersionPct}%", Pill.Tinted) {
                prefs.envImmersionPct = when {
                    prefs.envImmersionPct >= 100 -> 60
                    prefs.envImmersionPct >= 60 -> 30
                    prefs.envImmersionPct >= 30 -> 0
                    else -> 100
                }
                render()
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            blendRow.addView(pill("Room dim ${prefs.roomDimPct}%", Pill.Tinted) {
                prefs.roomDimPct = when {
                    prefs.roomDimPct >= 75 -> 0
                    prefs.roomDimPct >= 50 -> 75
                    prefs.roomDimPct >= 25 -> 50
                    else -> 25
                }
                render()
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(blendRow)
            addView(divider())
            val cat = SpatialStore.loadCatalog(this@StartActivity)
            val vizModes = RoomVisualizerMode.entries
            addView(pill("Visualizer: ${vizModes[prefs.roomVisualizer.coerceIn(0, vizModes.lastIndex)].label}", Pill.Tinted) {
                prefs.roomVisualizer = (prefs.roomVisualizer + 1) % vizModes.size
                render()
            }, params(top = 8, bottom = 8))
            if (cat.rooms.isNotEmpty()) {
                for (rp in cat.rooms) {
                    val active = rp.id == cat.activeId
                    val row = LinearLayout(this@StartActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4), 0, dp(4))
                    }
                    row.addView(pill("${if (active) "Active: " else ""}${rp.name} (${rp.wallCount} surf)", if (active) Pill.Primary else Pill.Tinted) {
                        SpatialStore.switchRoom(this@StartActivity, rp.id)
                        render()
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
                    row.addView(pill("Delete", Pill.Tinted) {
                        android.app.AlertDialog.Builder(this@StartActivity)
                            .setTitle("Delete ${rp.name}?")
                            .setMessage("This removes its saved surfaces and window placements.")
                            .setPositiveButton("Delete") { _, _ ->
                                SpatialStore.deleteRoom(this@StartActivity, rp.id)
                                render()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { minimumWidth = dp(72) })
                    addView(row)
                }
            }
            val newRoomRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val newRoomName = field("New room name")
            newRoomRow.addView(newRoomName, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            newRoomRow.addView(pill("Add", Pill.Tinted) {
                val nm = newRoomName.text.toString().trim().ifEmpty { "Room ${cat.rooms.size + 1}" }
                SpatialStore.createRoom(this@StartActivity, nm)
                Toast.makeText(this@StartActivity, "Created $nm", Toast.LENGTH_SHORT).show()
                render()
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { minimumWidth = dp(68) })
            addView(newRoomRow, params(top = 8, bottom = 8))
            val actions = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(pill("Back up room", Pill.Tinted) {
                if (SpatialStore.backupText(this@StartActivity) == null) Toast.makeText(this@StartActivity, "No room saved yet", Toast.LENGTH_SHORT).show()
                else exportRoom.launch(SpatialStore.backupName())
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            actions.addView(pill("Restore", Pill.Tinted) {
                importRoom.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(actions)
            statusMessage?.let { addView(label(it, 13f, 500, TEXT_2).apply { setPadding(0, dp(8), 0, 0) }) }
            if (SpatialStore.hasPrevious(this@StartActivity)) {
                addView(pill("Restore previous room", Pill.Tinted) {
                    val ok = SpatialStore.restorePrevious(this@StartActivity)
                    statusMessage = if (ok) "Previous room restored" else "Restore failed"
                    render()
                }, params(top = 8))
            }
        }

        card("PC screen streaming") {
            addView(body("Enter the address shown in Loomis Stream on Windows, or type usb for a USB cable."))
            val input = field("192.168.1.20 or usb", prefs.pcAddress).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE
            }
            addView(input, MATCH_PARENT, WRAP_CONTENT)
            val status = label("", 13f, 500, TEXT_2).apply {
                setPadding(dp(2), dp(8), 0, 0)
                visibility = View.GONE
            }
            fun showStatus(text: String) {
                status.text = text
                status.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
            }
            fun save() {
                val raw = input.text.toString().trim()
                val usb = raw.equals(PcStreamProtocol.USB_ALIAS, ignoreCase = true)
                val parsed = PcStreamProtocol.parseAddress(raw)
                when {
                    raw.isEmpty() -> { prefs.pcAddress = ""; showStatus("Off") }
                    parsed == null -> showStatus("Use 192.168.1.20 or usb")
                    usb -> {
                        prefs.pcAddress = PcStreamProtocol.USB_ALIAS
                        showStatus("Saved: USB cable")
                    }
                    else -> {
                        val value = "${parsed.first}:${parsed.second}"
                        prefs.pcAddress = value
                        showStatus("Saved: $value")
                    }
                }
            }
            savePc = { save() }
            input.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) save() }
            input.setOnEditorActionListener { _, _, _ -> save(); input.clearFocus(); true }
            if (prefs.pcAddress.isNotEmpty()) showStatus("Saved: ${prefs.pcAddress}")
            addView(status)
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12) })
            addView(toggleRow("Control PC from VR", prefs.pcInteractive) { prefs.pcInteractive = it })
            addView(divider())
            addView(toggleRow("Open PC screen on entry", prefs.pcAuto) { prefs.pcAuto = it })
        }

        card("Demo recording") {
            addView(body("Saves a flat 1080p silent video to Movies/Loomis when leaving VR."))
            addView(divider())
            addView(toggleRow("Record demo video", prefs.demo) { prefs.demo = it })
        }
    }

    private fun renderAi() {
        val hwText = cachedHwText
        val freeMb = LocalModelManager.freeSpaceMb(this)

        card("Local AI model manager") {
            addView(body("Qwen3 0.6B unpacks once on first launch. Upgrade to Qwen3 1.7B for 8 GB Snapdragon devices."))
            addView(label("$hwText · ${freeMb} MB free", 12f, 400, TEXT_3).apply {
                fontFeatureSettings = "tnum"
                setPadding(0, 0, 0, dp(12))
            })

            val progLbl = label(aiModelStatus.orEmpty(), 13f, 500, TEXT).apply {
                setPadding(0, 0, 0, dp(8))
                visibility = if (aiModelStatus.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            liveProgressLabel = progLbl
            addView(progLbl)
            val bar = ProgressBar(this@StartActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = (aiProgressPct ?: 0).coerceIn(0, 100)
                visibility = if (aiProgressPct != null) View.VISIBLE else View.GONE
                progressTintList = ColorStateList.valueOf(accentColorInt())
                progressBackgroundTintList = ColorStateList.valueOf(FIELD)
            }
            liveProgressBar = bar
            addView(bar, params(bottom = 12))

            LocalModelCatalog.ALL.forEach { spec ->
                val installed = LocalModelManager.installedFile(this@StartActivity, spec)
                val active = installed != null && prefs.aiLocalModelPath == installed.absolutePath
                val busyThis = aiActiveDownloadId == spec.id
                addView(divider())
                val row = LinearLayout(this@StartActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(12), 0, dp(12))
                }
                val top = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                top.addView(label(spec.displayName, 15f, 600, TEXT), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                val sizeTag = if (active) "Active" else if (installed != null) "Installed" else LocalModelCatalog.formatBytes(spec.sizeBytes)
                top.addView(label(sizeTag, 12f, 600, if (active) GOOD else TEXT_2))
                row.addView(top)
                row.addView(label("${spec.summary} · ${spec.minRamGb} GB+ RAM", 13f, 400, TEXT_2).apply { setPadding(0, dp(2), 0, dp(8)) })
                val btns = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
                when {
                    busyThis -> btns.addView(pill("Pause", Pill.Tinted) { LocalModelManager.cancelActiveDownload() },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    installed != null -> {
                        if (!active) {
                            btns.addView(pill("Use model", Pill.Primary) {
                                prefs.aiLocalModelPath = installed.absolutePath
                                prefs.aiLocalModelName = installed.name
                                aiModelStatus = "Selected ${spec.displayName}"
                                render()
                            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
                        }
                        btns.addView(pill("Delete", Pill.Tinted) {
                            val delPath = installed.absolutePath
                            if (active) { prefs.aiLocalModelPath = ""; prefs.aiLocalModelName = "" }
                            aiModelStatus = "Deleting ${spec.displayName}…"
                            render()
                            dlExecutor.execute {
                                LocalLlamaBridge.deleteModelFile(delPath)
                                aiModelStatus = "Deleted ${spec.displayName}"
                                runOnUiThread { if (uiAlive()) render() }
                            }
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    }
                    else -> btns.addView(pill("Download (${spec.sizeMb} MB)", Pill.Tinted) { startModelDownload(spec) },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                }
                row.addView(btns)
                addView(row)
            }

            addView(divider())
            val customBtns = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            customBtns.addView(pill("Import custom .gguf", Pill.Tinted) { pickGgufModel.launch(arrayOf("*/*")) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(customBtns, params(top = 10))
        }

        card("Quick AI test") {
            addView(body("Send a real prompt to your active local Qwen3 model or configured cloud key without entering VR."))
            val promptInput = field("Ask Loomis something")
            addView(promptInput, params(bottom = 8))
            addView(pill(if (aiTestBusy) "Cancel" else "Run prompt", if (aiTestBusy) Pill.Tinted else Pill.Primary) {
                if (aiTestBusy) {
                    activeQuickCloud?.cancel()
                    LocalLlamaBridge.cancel()
                    aiTestReply = "Cancelled"
                    aiTestBusy = false
                    render()
                    return@pill
                }
                val q = promptInput.text.toString().trim()
                if (q.isEmpty()) return@pill
                runQuickAiTest(q)
            })
            aiTestReply?.let { reply ->
                addView(label(reply, 13f, 400, TEXT_2).apply {
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(FIELD) }
                }, params(top = 10))
            }
        }

        card("Hybrid routing & privacy") {
            val modeRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            AiMode.entries.forEachIndexed { idx, mode ->
                val active = prefs.aiMode == idx
                modeRow.addView(pill(mode.label, if (active) Pill.Primary else Pill.Tinted) {
                    prefs.aiMode = idx; render()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < 2) rightMargin = dp(8) })
            }
            addView(modeRow, params(bottom = 8))
            addView(toggleRow("Private mode (strictly offline)", prefs.aiPrivateMode) { prefs.aiPrivateMode = it })
            addView(divider())
            addView(toggleRow("Allow cloud camera uploads", prefs.aiCloudVisionConsent) { prefs.aiCloudVisionConsent = it })
            addView(divider())
            addView(toggleRow("Allow online speech recognition", prefs.aiCloudVoiceConsent) { prefs.aiCloudVoiceConsent = it })
            addView(divider())
            addView(toggleRow("Voice readback (TTS)", prefs.aiVoiceTts) { prefs.aiVoiceTts = it })
            addView(divider())
            addView(toggleRow("Custom AI hand gestures", prefs.aiCustomGestures) { prefs.aiCustomGestures = it })
            addView(divider())
            addView(toggleRow("Auto-unload on low RAM or heat", prefs.aiAutoUnload) { prefs.aiAutoUnload = it })
            addView(divider())
            addView(toggleRow("Prefer GPU offload when built", prefs.aiUseGpuOffload) { prefs.aiUseGpuOffload = it })
        }

        card("Cloud API keys") {
            addView(body("Encrypted via Android Keystore. Passed only in request headers."))
            val provRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            CloudProvider.entries.forEachIndexed { idx, prov ->
                provRow.addView(pill("Prefer ${prov.label}", if (prefs.aiCloudProvider == idx) Pill.Primary else Pill.Tinted) {
                    prefs.aiCloudProvider = idx; render()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx == 0) rightMargin = dp(8) })
            }
            addView(provRow, params(bottom = 8))
            val openAiInput = field(
                if (aiVault.hasOpenAiKey()) "OpenAI saved: ${aiVault.masked(aiVault.openAiKey)}" else "OpenAI API key (sk-...)",
            ).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
            addView(openAiInput, params(bottom = 8))
            val geminiInput = field(
                if (aiVault.hasGeminiKey()) "Gemini saved: ${aiVault.masked(aiVault.geminiKey)}" else "Google Gemini API key (AIza...)",
            ).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
            addView(geminiInput, params(bottom = 8))
            val keyBtns = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            keyBtns.addView(pill("Save keys", Pill.Tinted) {
                val k1 = openAiInput.text.toString().trim()
                val k2 = geminiInput.text.toString().trim()
                if (k1.isEmpty() && k2.isEmpty()) {
                    Toast.makeText(this@StartActivity, "Enter an API key first", Toast.LENGTH_SHORT).show()
                    return@pill
                }
                val ok1 = if (k1.isNotEmpty()) aiVault.saveOpenAiKey(k1) else true
                val ok2 = if (k2.isNotEmpty()) aiVault.saveGeminiKey(k2) else true
                openAiInput.setText(""); geminiInput.setText("")
                val msg = if (ok1 && ok2) "API keys saved" else "Keystore error — failed to save key"
                Toast.makeText(this@StartActivity, msg, Toast.LENGTH_SHORT).show()
                render()
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            keyBtns.addView(pill("Clear keys", Pill.Tinted) {
                aiVault.clearAll()
                Toast.makeText(this@StartActivity, "API keys cleared", Toast.LENGTH_SHORT).show()
                render()
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { minimumWidth = dp(96) })
            addView(keyBtns)
        }
    }

    private fun startModelDownload(spec: LocalModelSpec) {
        if (aiActiveDownloadId != null) return
        aiActiveDownloadId = spec.id
        aiProgressPct = 0
        aiModelStatus = "Connecting to Hugging Face"
        render()
        dlExecutor.execute {
            LocalModelManager.downloadModel(this, spec, prefs) { p ->
                aiProgressPct = if (p.done || p.error != null) null else p.percent
                aiModelStatus = p.error ?: p.message
                runOnUiThread {
                    if (!uiAlive()) return@runOnUiThread
                    if (p.done || p.error != null) render() else updateAiProgressUi()
                }
            }
            aiActiveDownloadId = null
            runOnUiThread { if (uiAlive()) render() }
        }
    }

    private fun runQuickAiTest(prompt: String) {
        aiTestBusy = true
        aiTestReply = null
        render()
        aiExecutor.execute {
            val out = try {
                val mon = SnapdragonMonitor(this)
                val hw = mon.snapshot(ThermalGuard.Level.COOL, allowProbe = true)
                val localPath = prefs.aiLocalModelPath
                val localReady = localPath.isNotEmpty() && File(localPath).isFile
                val decision = AiRouter.decide(
                    AiRouteInput(
                        mode = AiMode.fromIndex(prefs.aiMode),
                        privateMode = prefs.aiPrivateMode,
                        task = AiTask.CHAT,
                        online = mon.isOnline(),
                        localReady = localReady,
                        hasOpenAiKey = aiVault.hasOpenAiKey(),
                        hasGeminiKey = aiVault.hasGeminiKey(),
                        preferredCloud = CloudProvider.fromIndex(prefs.aiCloudProvider),
                        cloudVisionConsent = prefs.aiCloudVisionConsent,
                        hasImage = false,
                        lowMemoryCritical = hw.lowMemory || hw.availRamMb < SnapdragonOptimizer.UNLOAD_RAM_FLOOR_MB,
                        thermalCritical = false,
                    ),
                )
                when (decision.backend) {
                    AiBackend.LOCAL_QWEN -> {
                        val sizeBytes = File(localPath).length()
                        val plan = SnapdragonOptimizer.plan(hw, prefs.aiCtxSize, prefs.aiTargetThreads, prefs.aiUseGpuOffload, sizeBytes)
                        if (!LocalLlamaBridge.isLoaded() && !LocalLlamaBridge.loadModel(localPath, plan)) {
                            plan.denyReason ?: "Could not load local model (check free RAM or native lib)."
                        } else {
                            LocalLlamaBridge.generate(AiCommandParser.VR_SYSTEM_PROMPT, prompt, maxTokens = 140)
                        }
                    }
                    AiBackend.OPENAI -> {
                        val cloud = CloudAiClient().also { activeQuickCloud = it }
                        val resp = cloud.callOpenAi(aiVault.openAiKey, prefs.aiOpenAiModel, AiCommandParser.VR_SYSTEM_PROMPT, prompt)
                        activeQuickCloud = null
                        if (resp.ok) "${resp.backend.label}: ${resp.text}" else resp.error ?: "OpenAI request failed"
                    }
                    AiBackend.GEMINI -> {
                        val cloud = CloudAiClient().also { activeQuickCloud = it }
                        val resp = cloud.callGemini(aiVault.geminiKey, prefs.aiGeminiModel, AiCommandParser.VR_SYSTEM_PROMPT, prompt)
                        activeQuickCloud = null
                        if (resp.ok) "${resp.backend.label}: ${resp.text}" else resp.error ?: "Gemini request failed"
                    }
                    AiBackend.NONE -> decision.reason
                }
            } catch (e: Exception) {
                e.message ?: "Error running prompt"
            }
            aiTestReply = out
            aiTestBusy = false
            runOnUiThread { if (uiAlive()) render() }
        }
    }

    private fun renderInput() {
        card("Selection & core controls") {
            addView(toggleRow("Gaze to select", prefs.dwell) { prefs.dwell = it })
            addView(divider())
            addView(toggleRow("Hand tracking (rear camera)", prefs.hands) { checked ->
                if (checked && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    cameraPermission.launch(Manifest.permission.CAMERA)
                else prefs.hands = checked
            })
            addView(divider())
            addView(toggleRow("Keyboard click sounds", prefs.keySound) { prefs.keySound = it })
            addView(divider())
            addView(toggleRow("Inertia scrolling", prefs.inertiaScroll) { prefs.inertiaScroll = it })
            addView(divider())
            addView(toggleRow("Two-hand resize & rotate", prefs.twoHandResize) { prefs.twoHandResize = it })
        }

        card("Hand tracking pro & gestures") {
            addView(body("One Euro filtering, confidence threshold, low-light gamma boost, and custom gesture timing."))
            addView(sliderRow("One Euro cutoff", prefs.handSmoothCutoffPct, 30, 800, { String.format(Locale.US, "%.1f Hz", it / 100f) }) { prefs.handSmoothCutoffPct = it })
            addView(sliderRow("One Euro speed response", prefs.handSmoothBetaPct, 2, 250, { String.format(Locale.US, "%.2f", it / 100f) }) { prefs.handSmoothBetaPct = it })
            addView(sliderRow("Min hand confidence", prefs.handMinConfPct, 20, 85, { "$it%" }) { prefs.handMinConfPct = it })
            addView(sliderRow("Pinch calibration scale", prefs.handPinchBiasPct, 75, 135, { "$it%" }) { prefs.handPinchBiasPct = it })
            addView(sliderRow("Tracking-loss hold frames", prefs.handRecoveryFrames, 4, 24, { "$it frames" }) { prefs.handRecoveryFrames = it })
            addView(sliderRow("Gesture hold time", prefs.gestureHoldMs, 220, 1200, { "$it ms" }) { prefs.gestureHoldMs = it })
            addView(sliderRow("Gesture cooldown", prefs.gestureCooldownMs, 400, 3000, { "$it ms" }) { prefs.gestureCooldownMs = it })
            addView(sliderRow("Gesture sensitivity", prefs.gestureSensitivityPct, 60, 180, { "$it%" }) { prefs.gestureSensitivityPct = it })
            addView(divider())
            addView(toggleRow("Auto low-light boost (gamma LUT)", prefs.handLowLightBoost) { prefs.handLowLightBoost = it })
        }

        card("Game controllers") {
            addView(body("Supports Xbox, PlayStation, Switch and generic HID controllers. Battery and rumble appear only when exposed by Android."))
            addView(label(gamepadManager.statusSummary(), 13f, 500, TEXT_2).apply { setPadding(0, 0, 0, dp(12)) })
            val roles = StickRole.entries
            fun stickRoleGrid(selectedIdx: Int, onPick: (Int) -> Unit) {
                roles.chunked(3).forEachIndexed { rIdx, chunk ->
                    val row = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
                    chunk.forEachIndexed { idx, r ->
                        val shortLbl = when (r) {
                            StickRole.TURN -> "Turn"
                            StickRole.MOVE_WINDOW -> "Move"
                            else -> r.label.substringBefore(' ')
                        }
                        val ord = r.ordinal
                        row.addView(pill(shortLbl, if (selectedIdx == ord) Pill.Primary else Pill.Tinted) {
                            onPick(ord); render()
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < chunk.lastIndex) rightMargin = dp(4) })
                    }
                    addView(row, params(bottom = if (rIdx == 0) 4 else 12))
                }
            }
            addView(label("Left stick role", 13f, 500, TEXT_3).apply { setPadding(0, dp(4), 0, dp(8)) })
            stickRoleGrid(prefs.controllerLeftStickRole) { prefs.controllerLeftStickRole = it }
            addView(label("Right stick role", 13f, 500, TEXT_3).apply { setPadding(0, dp(4), 0, dp(8)) })
            stickRoleGrid(prefs.controllerRightStickRole) { prefs.controllerRightStickRole = it }
            addView(sliderRow("Left stick deadzone", prefs.controllerLeftDeadzonePct, 2, 45, { "$it%" }) { prefs.controllerLeftDeadzonePct = it })
            addView(sliderRow("Right stick deadzone", prefs.controllerRightDeadzonePct, 2, 45, { "$it%" }) { prefs.controllerRightDeadzonePct = it })
            addView(sliderRow("Stick sensitivity", prefs.controllerSensitivityPct, 40, 250, { "$it%" }) { prefs.controllerSensitivityPct = it })
            addView(divider())
            addView(toggleRow("Invert left stick Y", prefs.controllerInvertLeftY) { prefs.controllerInvertLeftY = it })
            addView(divider())
            addView(toggleRow("Invert right stick Y", prefs.controllerInvertRightY) { prefs.controllerInvertRightY = it })
            addView(divider())
            addView(toggleRow("Controller haptics", prefs.controllerHaptics) { prefs.controllerHaptics = it })
            addView(pill("Test rumble", Pill.Tinted) {
                gamepadManager.mapper.profile = ControllerProfile(calibration = prefs.controllerCalibration())
                val ok = gamepadManager.vibrate(60L, 180)
                Toast.makeText(this@StartActivity, if (ok) "Rumble sent" else "No haptic motor exposed", Toast.LENGTH_SHORT).show()
            }, params(top = 8))
        }
    }

    private fun renderDisplay() {
        card("Headset optics & 360 media") {
            addView(sliderRow("Eye distance (IPD)", prefs.ipdMm, 50, 78, { "$it mm" }) { prefs.ipdMm = it })
            addView(sliderRow("Lens distance (FOV)", prefs.lensMm, 30, 65, { "${100 * 42 / it}%" }) { prefs.lensMm = it })
            addView(sliderRow("Distortion correction", prefs.distortion, 0, 180, { "$it%" }) { prefs.distortion = it })
            addView(sliderRow("Render quality", prefs.renderScale, 80, 160, { "$it%" }) { prefs.renderScale = it })
            addView(sliderRow("Chromatic fix", prefs.chroma + 20, 0, 40, { "${it - 20}" }) { prefs.chroma = it - 20 })
            addView(divider())
            addView(toggleRow("Performance & thermal HUD", prefs.perfHud) { prefs.perfHud = it })
            val envActions = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            envActions.addView(pill("Pick 360 photo/video", Pill.Tinted) { pickCustomEnv.launch(arrayOf("image/*", "video/*")) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (prefs.customEnvUri.isNotEmpty()) rightMargin = dp(8) })
            if (prefs.customEnvUri.isNotEmpty()) {
                envActions.addView(pill("Clear", Pill.Tinted) {
                    prefs.customEnvUri = ""
                    prefs.customEnvName = "Custom 360"
                    prefs.customEnvIsVideo = false
                    if (prefs.environment == Environment.CUSTOM_PHOTO || prefs.environment == Environment.CUSTOM_VIDEO) {
                        prefs.environment = Environment.PHOTO_BASE
                    }
                    render()
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { minimumWidth = dp(80) })
            }
            addView(envActions, params(top = 8))
            if (prefs.customEnvUri.isNotEmpty()) {
                addView(label("Custom: ${prefs.customEnvName}", 13f, 500, TEXT_2).apply { setPadding(0, dp(8), 0, 0) })
            }
        }

        card("VR comfort, pointer & themes") {
            addView(label("Accent theme", 13f, 500, TEXT_3).apply { setPadding(0, 0, 0, dp(8)) })
            UiThemePreset.entries.chunked(3).forEach { chunk ->
                val row = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEachIndexed { idx, t ->
                    row.addView(pill(t.label, if (prefs.uiThemePreset == t.ordinal) Pill.Primary else Pill.Tinted) {
                        prefs.uiThemePreset = t.ordinal; render()
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < chunk.lastIndex) rightMargin = dp(8) })
                }
                addView(row, params(bottom = 8))
            }
            addView(label("Window border", 13f, 500, TEXT_3).apply { setPadding(0, dp(8), 0, dp(8)) })
            val bRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            BorderStyle.entries.forEachIndexed { idx, b ->
                bRow.addView(pill(b.label, if (prefs.windowBorderStyle == idx) Pill.Primary else Pill.Tinted) {
                    prefs.windowBorderStyle = idx; render()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < 3) rightMargin = dp(4) })
            }
            addView(bRow, params(bottom = 8))
            addView(label("Reticle shape", 13f, 500, TEXT_3).apply { setPadding(0, dp(4), 0, dp(8)) })
            val rtRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            ReticleShape.entries.forEachIndexed { idx, rs ->
                rtRow.addView(pill(rs.label, if (prefs.reticleShape == idx) Pill.Primary else Pill.Tinted) {
                    prefs.reticleShape = idx; render()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < 4) rightMargin = dp(4) })
            }
            addView(rtRow, params(bottom = 8))
            addView(toggleRow("Laser pointer beam", prefs.laserEnabled) { prefs.laserEnabled = it })
            addView(sliderRow("Pointer thickness", prefs.pointerThicknessPct, 50, 220, { "$it%" }) { prefs.pointerThicknessPct = it })
            addView(sliderRow("Pointer sensitivity", prefs.pointerSensitivityPct, 50, 220, { "$it%" }) { prefs.pointerSensitivityPct = it })
            addView(sliderRow("Panel transparency", prefs.panelTransparencyPct, 45, 100, { "$it%" }) { prefs.panelTransparencyPct = it })
            val tRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            TurnMode.entries.forEachIndexed { idx, tm ->
                tRow.addView(pill(tm.label, if (prefs.turnMode == idx) Pill.Primary else Pill.Tinted) {
                    prefs.turnMode = idx; render()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx == 0) rightMargin = dp(8) })
            }
            addView(tRow, params(top = 8, bottom = 8))
            addView(sliderRow("Snap turn angle", prefs.snapTurnDeg, 15, 90, { "$it°" }) { prefs.snapTurnDeg = it })
            addView(sliderRow("Smooth turn speed", prefs.smoothTurnDegPerSec, 25, 180, { "$it°/s" }) { prefs.smoothTurnDegPerSec = it })
            addView(sliderRow("Comfort vignette", prefs.vignettePct, 0, 100, { "$it%" }) { prefs.vignettePct = it })
            addView(sliderRow("Default distance", prefs.defaultDistanceCm, 110, 450, { String.format(Locale.US, "%.1f m", it / 100f) }) { prefs.defaultDistanceCm = it })
            val aRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            WindowAnchorMode.entries.forEachIndexed { idx, am ->
                aRow.addView(pill(am.label, if (prefs.windowAnchorMode == idx) Pill.Primary else Pill.Tinted) {
                    prefs.windowAnchorMode = idx; render()
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < 2) rightMargin = dp(4) })
            }
            addView(aRow, params(top = 8, bottom = 8))
            addView(sliderRow("Motion sensitivity", prefs.motionSensitivityPct, 40, 180, { "$it%" }) { prefs.motionSensitivityPct = it })
            addView(divider())
            addView(toggleRow("Game mode profile", prefs.gameModeEnabled) { prefs.gameModeEnabled = it })
        }

        card("Floating keyboard & workspace") {
            addView(sliderRow("Default window curve", prefs.defaultCurvePct, 0, 100, { "$it%" }) { prefs.defaultCurvePct = it })
            addView(sliderRow("Default window opacity", prefs.defaultOpacityPct, 35, 100, { "$it%" }) { prefs.defaultOpacityPct = it })
            addView(sliderRow("Default app DPI", prefs.defaultDpi, AppWindowProfile.MIN_DPI, AppWindowProfile.MAX_DPI, { "$it dpi" }) { prefs.defaultDpi = it })
            addView(sliderRow("Keyboard scale", prefs.kbScalePct, 70, 125, { "$it%" }) { prefs.kbScalePct = it })
            val kbRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            val themes = KeyboardTheme.entries
            kbRow.addView(pill("Theme: ${themes[prefs.kbTheme.coerceIn(0, themes.lastIndex)].label}", Pill.Tinted) {
                prefs.kbTheme = (prefs.kbTheme + 1) % themes.size; render()
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            val layouts = KeyboardLayoutMode.entries
            kbRow.addView(pill("Layout: ${layouts[prefs.kbLayout.coerceIn(0, layouts.lastIndex)].label}", Pill.Tinted) {
                prefs.kbLayout = (prefs.kbLayout + 1) % layouts.size; render()
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(kbRow, params(top = 8, bottom = 12))
            addView(label("Quick snippets (one per line)", 13f, 500, TEXT_3).apply { setPadding(0, 0, 0, dp(8)) })
            val snipInput = field("Add snippets").apply {
                setText(KeyboardSnippets.format(KeyboardSnippets.parse(prefs.kbSnippetsRaw)))
                isSingleLine = false
                minLines = 3
                maxLines = 6
                gravity = Gravity.TOP or Gravity.START
            }
            addView(snipInput, MATCH_PARENT, WRAP_CONTENT)
            addView(pill("Save snippets", Pill.Tinted) {
                prefs.kbSnippetsRaw = KeyboardSnippets.format(snipInput.text.toString().lines())
                Toast.makeText(this@StartActivity, "Snippets saved", Toast.LENGTH_SHORT).show()
            }, params(top = 8))
        }
    }

    private fun renderProfiles() {
        card("Interaction profiles") {
            addView(body("Each profile applies theme, border, reticle, comfort, hand tracking, gestures, and controller defaults together."))
            val profiles = ProfileStore.importJson(prefs.interactionProfilesJson).getOrNull()?.profiles ?: ProfileStore.builtIns()
            profiles.chunked(3).forEach { chunk ->
                val row = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEachIndexed { idx, p ->
                    val active = p.id == prefs.activeProfileId
                    row.addView(pill(p.name, if (active) Pill.Primary else Pill.Tinted) {
                        applyProfileToPrefs(p)
                        profileStatus = "Active: ${p.name}"
                        render()
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (idx < chunk.lastIndex) rightMargin = dp(8) })
                }
                addView(row, params(bottom = 8))
            }
            addView(divider().apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8) })
            addView(label("Backup & restore (versioned JSON)", 13f, 500, TEXT_3).apply { setPadding(0, dp(12), 0, dp(8)) })
            val bakRow = LinearLayout(this@StartActivity).apply { orientation = LinearLayout.HORIZONTAL }
            bakRow.addView(pill("Export JSON", Pill.Tinted) { exportProfilesDoc.launch("loomis-profiles.json") },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
            bakRow.addView(pill("Import JSON", Pill.Tinted) { importProfilesDoc.launch(arrayOf("application/json", "*/*")) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(bakRow)
            profileStatus?.let { addView(label(it, 13f, 500, TEXT_2).apply { setPadding(0, dp(12), 0, 0) }) }
        }
    }

    private fun applyProfileToPrefs(p: InteractionProfile) {
        prefs.activeProfileId = p.id
        prefs.uiThemePreset = p.theme.preset.ordinal
        prefs.panelTransparencyPct = (p.theme.panelTransparency * 100f).toInt()
        prefs.windowBorderStyle = p.theme.borderStyle.ordinal
        prefs.windowSizePreset = p.theme.windowSizePreset.ordinal
        prefs.reticleShape = p.pointer.reticle.ordinal
        prefs.laserEnabled = p.pointer.laserEnabled
        prefs.laserColorPreset = p.pointer.colorPreset.ordinal
        prefs.pointerThicknessPct = (p.pointer.thickness * 100f).toInt()
        prefs.pointerSensitivityPct = (p.pointer.sensitivity * 100f).toInt()
        prefs.turnMode = p.comfort.turnMode.ordinal
        prefs.snapTurnDeg = p.comfort.snapAngleDeg
        prefs.smoothTurnDegPerSec = p.comfort.smoothTurnDegPerSec
        prefs.vignettePct = (p.comfort.vignetteStrength * 100f).toInt()
        prefs.defaultDistanceCm = (p.comfort.defaultDistanceM * 100f).toInt()
        prefs.windowAnchorMode = p.comfort.anchorMode.ordinal
        prefs.motionSensitivityPct = (p.comfort.motionSensitivity * 100f).toInt()
        prefs.lensMm = p.comfort.lensMm
        prefs.handSensitivityPct = (p.handConfig.sensitivity * 100f).toInt()
        prefs.handMinConfPct = (p.handConfig.minDetectionConfidence * 100f).toInt()
        prefs.handSmoothCutoffPct = (p.handConfig.oneEuroMinCutoff * 100f).toInt()
        prefs.handSmoothBetaPct = (p.handConfig.oneEuroBeta * 100f).toInt()
        prefs.handLowLightBoost = p.handConfig.lowLightBoost
        prefs.handPinchBiasPct = (p.handConfig.pinchScaleBias * 100f).toInt()
        prefs.handRecoveryFrames = p.handConfig.recoveryHoldFrames
        prefs.kbTheme = p.keyboardTheme
        prefs.kbLayout = p.keyboardLayout
        prefs.kbScalePct = p.keyboardScalePct
        prefs.defaultCurvePct = p.defaultCurvePct
        prefs.defaultOpacityPct = p.defaultOpacityPct
        prefs.defaultDpi = p.defaultDpi
        prefs.gameModeEnabled = p.kind == ProfileKind.GAMING
        val cp = p.controllerProfile
        prefs.controllerLeftStickRole = cp.leftStick.ordinal
        prefs.controllerRightStickRole = cp.rightStick.ordinal
        prefs.controllerLeftDeadzonePct = (cp.calibration.leftDeadzone * 100f).toInt().coerceIn(2, 45)
        prefs.controllerRightDeadzonePct = (cp.calibration.rightDeadzone * 100f).toInt().coerceIn(2, 45)
        prefs.controllerSensitivityPct = (cp.calibration.stickSensitivity * 100f).toInt().coerceIn(40, 250)
        prefs.controllerInvertLeftY = cp.calibration.invertLeftY
        prefs.controllerInvertRightY = cp.calibration.invertRightY
        prefs.controllerHaptics = cp.calibration.hapticsEnabled
        val existing = ProfileStore.importJson(prefs.interactionProfilesJson).getOrNull()?.profiles?.toMutableList()
            ?: ProfileStore.builtIns().toMutableList()
        val idx = existing.indexOfFirst { it.id == p.id }
        if (idx >= 0) existing[idx] = p else existing.add(p)
        prefs.interactionProfilesJson = ProfileStore.exportJson(existing, p.id)
    }

    private fun enter(stereo: Boolean) {
        savePc?.invoke()
        if (prefs.room && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingStereo = stereo
            roomPermission.launch(Manifest.permission.CAMERA)
        } else launch(stereo)
    }

    private fun launch(stereo: Boolean) {
        prefs.stereo = stereo
        startActivity(Intent(this, VrActivity::class.java))
    }

    private fun resolve(state: ShellClient.State) {
        val opened = runCatching {
            when (state) {
                ShellClient.State.NOT_INSTALLED ->
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${ShellClient.SHIZUKU}")))
                ShellClient.State.NOT_RUNNING ->
                    startActivity(packageManager.getLaunchIntentForPackage(ShellClient.SHIZUKU)!!)
                ShellClient.State.NO_PERMISSION ->
                    if (Shizuku.shouldShowRequestPermissionRationale()) startActivity(packageManager.getLaunchIntentForPackage(ShellClient.SHIZUKU)!!)
                    else Shizuku.requestPermission(1)
                ShellClient.State.READY -> Unit
            }
        }
        if (opened.isFailure) Toast.makeText(this, "Couldn't open Shizuku", Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- refined dark grouped UI helpers

    private enum class Pill { Primary, Secondary, Tinted }

    private fun accentColorInt(): Int {
        val th = UiThemePreset.entries[prefs.uiThemePreset.coerceIn(0, UiThemePreset.entries.lastIndex)]
        return Color.rgb((th.r * 255).toInt(), (th.g * 255).toInt(), (th.b * 255).toInt())
    }

    private fun card(title: String, build: LinearLayout.() -> Unit) {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(CARD)
                setStroke(maxOf(1, dp(1) / 2), HAIRLINE)
            }
            addView(label(title, 15f, 500, TEXT).apply { setPadding(0, 0, 0, dp(8)) })
            build()
        }
        list.addView(view, params(bottom = 12))
    }

    private fun field(hintText: String, initial: String = "") = EditText(this).apply {
        hint = hintText
        if (initial.isNotEmpty()) setText(initial)
        setHintTextColor(TEXT_3)
        setTextColor(TEXT)
        textSize = 14f
        typeface = resources.getFont(R.font.inter)
        isSingleLine = true
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(FIELD)
            setStroke(maxOf(1, dp(1) / 2), HAIRLINE)
        }
        setPadding(dp(12), dp(12), dp(12), dp(12))
    }

    private fun body(value: String, bottom: Int = 12) = label(value, 14f, 400, TEXT_2).apply {
        setPadding(0, 0, 0, dp(bottom))
        setLineSpacing(0f, 1.2f)
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(HAIRLINE)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, (resources.displayMetrics.density * 0.6f).toInt()))
    }

    private fun sliderRow(
        title: String,
        value: Int,
        min: Int,
        max: Int,
        fmt: (Int) -> String,
        onChange: (Int) -> Unit,
    ): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val valueLabel = label(fmt(value), 13f, 500, TEXT_2).apply { fontFeatureSettings = "tnum" }
        top.addView(label(title, 14f, 400, TEXT), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(valueLabel)
        val bar = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            progress = (value - min).coerceIn(0, this.max)
            progressTintList = ColorStateList.valueOf(accentColorInt())
            thumbTintList = ColorStateList.valueOf(TEXT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = min + p
                    valueLabel.text = fmt(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        wrap.addView(top)
        wrap.addView(bar, params(top = 4))
        return wrap
    }

    private fun toggleRow(title: String, value: Boolean, change: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        row.addView(
            label(title, 14f, 400, TEXT).apply { setLineSpacing(0f, 1.15f) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
        )
        row.addView(
            IosSwitch(this).apply {
                contentDescription = title
                setChecked(value)
                onCheckedChange = change
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        return row
    }

    private fun pill(value: String, style: Pill, action: () -> Unit): View {
        val height = if (style == Pill.Tinted) 40 else 48
        return label(value, if (style == Pill.Tinted) 13f else 15f, 500, if (style == Pill.Primary) BG_DEEP else TEXT).apply {
            gravity = Gravity.CENTER
            minHeight = dp(height)
            setPadding(dp(12), 0, dp(12), 0)
            val shape = GradientDrawable().apply {
                cornerRadius = dp(if (style == Pill.Tinted) 8 else 10).toFloat()
                setColor(
                    when (style) {
                        Pill.Primary -> TEXT
                        Pill.Secondary -> CARD
                        Pill.Tinted -> FIELD
                    },
                )
                if (style != Pill.Primary) setStroke(maxOf(1, dp(1) / 2), HAIRLINE)
            }
            val ripple = if (style == Pill.Primary) 0x24000000 else 0x1FFFFFFF
            background = RippleDrawable(ColorStateList.valueOf(ripple), shape, null)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
    }

    private fun label(value: String, size: Float, weight: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        typeface = resources.getFont(R.font.inter)
        fontVariationSettings = "'wght' $weight"
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
    }

    private fun params(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        val BG_DEEP = 0xFF0F0F10.toInt()
        val BG = 0xFF141415.toInt()
        val SURFACE_DEEP = 0xFF0F0F10.toInt()
        val CARD = 0xFF19191B.toInt()
        val FIELD = 0xFF232325.toInt()
        val FIELD_ACTIVE = 0xFF2C2C2E.toInt()
        val TEXT = 0xFFEDEDED.toInt()
        val TEXT_2 = 0xFFA1A1A6.toInt()
        val TEXT_3 = 0xFF85858B.toInt()
        val HAIRLINE = 0x14EDEDED
        val HAIRLINE_STRONG = 0x24EDEDED
        val GOOD = 0xFF4CC38A.toInt()
        val WARN = 0xFFE5A93B.toInt()
        val MUTED_DOT = 0xFF55555C.toInt()
        val EASE_OUT = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }
}
