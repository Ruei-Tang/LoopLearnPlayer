package com.looplearn.player

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.OrientationEventListener
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : AppCompatActivity() {

    private lateinit var db: DatabaseHelper
    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var controlsCard: LinearLayout
    private lateinit var windowHudCard: LinearLayout
    private lateinit var playerView: PlayerView
    private lateinit var videoContainer: FrameLayout
    private lateinit var btnExitFullscreen: Button
    private lateinit var btnBookshelf: Button
    private lateinit var btnFullscreen: Button
    private lateinit var btnToggleVideo: Button
    private lateinit var btnSettings: Button
    private lateinit var tvNowPlaying: TextView
    private lateinit var btnRew10: Button
    private lateinit var btnPrev: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnNext: Button
    private lateinit var btnFwd10: Button
    private lateinit var tvWindowSummary: TextView
    private lateinit var tvCycleProgress: TextView
    private lateinit var pbWindowProgress: ProgressBar
    private lateinit var btnTabWindow: Button
    private lateinit var btnTabAll: Button
    private lateinit var btnShiftPrev: Button
    private lateinit var btnShiftNext: Button
    private lateinit var rvTracks: RecyclerView

    private lateinit var speedViews: Map<Float, TextView>
    private lateinit var adapter: TrackAdapter

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private var isWindowTab: Boolean = true
    private var isVideoVisible: Boolean = true
    private var isFullscreen: Boolean = false
    private var isOrientationForcedLandscape: Boolean = false
    private var isOrientationForcedPortrait: Boolean = false
    private var lastSystemInsets: Insets = Insets.NONE
    private var orientationListener: OrientationEventListener? = null

    private val busListener: (String?) -> Unit = { toastMsg ->
        if (!toastMsg.isNullOrBlank()) {
            Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        }
        refreshUI()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            handleNewFolderSelected(treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupEdgeToEdgeWindow()
        setContentView(R.layout.activity_main)

        db = DatabaseHelper.getInstance(this)
        requestNotificationPermissionIfNeeded()
        bindViews()
        setupWindowInsets()
        setupListeners()
        setupBackNavigation()
        setupOrientationUnlockListener()

        val startInLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyFullscreenUi(startInLandscape)
        refreshUI()
    }

    private fun setupEdgeToEdgeWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, windowInsets ->
            lastSystemInsets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            applyRootInsetsPadding()
            windowInsets
        }
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun applyRootInsetsPadding() {
        if (isFullscreen) {
            rootLayout.setPadding(0, 0, 0, 0)
            val exitLp = btnExitFullscreen.layoutParams as? FrameLayout.LayoutParams
            if (exitLp != null) {
                exitLp.topMargin = dpToPx(12)
                exitLp.marginEnd = dpToPx(14) + lastSystemInsets.right
                btnExitFullscreen.layoutParams = exitLp
            }
        } else {
            val pad = dpToPx(10)
            rootLayout.setPadding(
                pad + lastSystemInsets.left,
                pad + lastSystemInsets.top,
                pad + lastSystemInsets.right,
                pad + lastSystemInsets.bottom
            )
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun isSystemAutoRotateEnabled(): Boolean {
        return try {
            Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    private fun setupOrientationUnlockListener() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN || !isSystemAutoRotateEnabled()) return
                val isPhysicalLandscape = (orientation in 65..115) || (orientation in 245..295)
                val isPhysicalPortrait = (orientation <= 25) || (orientation >= 335)

                if (isOrientationForcedLandscape && isPhysicalLandscape) {
                    isOrientationForcedLandscape = false
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                } else if (isOrientationForcedPortrait && isPhysicalPortrait) {
                    isOrientationForcedPortrait = false
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isFullscreen) {
                    exitFullscreen()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            applyFullscreenUi(true)
        } else if (newConfig.orientation == Configuration.ORIENTATION_PORTRAIT) {
            applyFullscreenUi(false)
        }
    }

    private fun enterFullscreen() {
        isOrientationForcedPortrait = false
        isOrientationForcedLandscape = true
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        applyFullscreenUi(true)
    }

    private fun exitFullscreen() {
        val currentlyLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isOrientationForcedLandscape) {
            isOrientationForcedLandscape = false
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else if (currentlyLandscape) {
            isOrientationForcedPortrait = true
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        applyFullscreenUi(false)
    }

    private fun toggleFullscreen() {
        if (isFullscreen) {
            exitFullscreen()
        } else {
            enterFullscreen()
        }
    }

    private fun applyFullscreenUi(fullscreen: Boolean) {
        isFullscreen = fullscreen
        val chromeVisibility = if (fullscreen) View.GONE else View.VISIBLE
        topBar.visibility = chromeVisibility
        controlsCard.visibility = chromeVisibility
        windowHudCard.visibility = chromeVisibility
        rvTracks.visibility = chromeVisibility

        val lp = videoContainer.layoutParams as LinearLayout.LayoutParams
        if (fullscreen) {
            videoContainer.visibility = View.VISIBLE
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.weight = 1f
            videoContainer.layoutParams = lp
            btnExitFullscreen.visibility = View.VISIBLE

            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            videoContainer.visibility = if (isVideoVisible) View.VISIBLE else View.GONE
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = dpToPx(195)
            lp.weight = 0f
            videoContainer.layoutParams = lp
            btnExitFullscreen.visibility = View.GONE

            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        applyRootInsetsPadding()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun bindViews() {
        rootLayout = findViewById(R.id.rootLayout)
        topBar = findViewById(R.id.topBar)
        controlsCard = findViewById(R.id.controlsCard)
        windowHudCard = findViewById(R.id.windowHudCard)
        playerView = findViewById(R.id.playerView)
        videoContainer = findViewById(R.id.videoContainer)
        btnExitFullscreen = findViewById(R.id.btnExitFullscreen)
        btnBookshelf = findViewById(R.id.btnBookshelf)
        btnFullscreen = findViewById(R.id.btnFullscreen)
        btnToggleVideo = findViewById(R.id.btnToggleVideo)
        btnSettings = findViewById(R.id.btnSettings)
        tvNowPlaying = findViewById(R.id.tvNowPlaying)
        btnRew10 = findViewById(R.id.btnRew10)
        btnPrev = findViewById(R.id.btnPrev)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnFwd10 = findViewById(R.id.btnFwd10)
        tvWindowSummary = findViewById(R.id.tvWindowSummary)
        tvCycleProgress = findViewById(R.id.tvCycleProgress)
        pbWindowProgress = findViewById(R.id.pbWindowProgress)
        btnTabWindow = findViewById(R.id.btnTabWindow)
        btnTabAll = findViewById(R.id.btnTabAll)
        btnShiftPrev = findViewById(R.id.btnShiftPrev)
        btnShiftNext = findViewById(R.id.btnShiftNext)
        rvTracks = findViewById(R.id.rvTracks)

        speedViews = mapOf(
            0.75f to findViewById(R.id.speed075),
            0.85f to findViewById(R.id.speed085),
            1.00f to findViewById(R.id.speed100),
            1.15f to findViewById(R.id.speed115),
            1.25f to findViewById(R.id.speed125),
            1.50f to findViewById(R.id.speed150)
        )

        adapter = TrackAdapter { position, track ->
            if (isWindowTab) {
                sendServiceCommand(
                    PlaybackService.ACTION_SELECT_SLOT,
                    Bundle().apply { putInt(PlaybackService.EXTRA_SLOT_OFFSET, position) }
                )
            } else {
                showJumpToTrackDialog(track)
            }
        }
        rvTracks.layoutManager = LinearLayoutManager(this)
        rvTracks.adapter = adapter
    }

    private fun setupListeners() {
        btnBookshelf.setOnClickListener { showBookshelfManagerDialog() }

        btnFullscreen.setOnClickListener { enterFullscreen() }

        btnExitFullscreen.setOnClickListener { exitFullscreen() }

        playerView.setFullscreenButtonClickListener {
            toggleFullscreen()
        }

        playerView.setControllerVisibilityListener(
            PlayerView.ControllerVisibilityListener { visibility ->
                if (isFullscreen) {
                    btnExitFullscreen.visibility = visibility
                } else {
                    btnExitFullscreen.visibility = View.GONE
                }
            }
        )

        btnToggleVideo.setOnClickListener {
            isVideoVisible = !isVideoVisible
            if (!isFullscreen) {
                videoContainer.visibility = if (isVideoVisible) View.VISIBLE else View.GONE
            }
            btnToggleVideo.text = if (isVideoVisible) "隱藏" else "顯示"
        }

        btnSettings.setOnClickListener { showSettingsDialog() }

        speedViews.forEach { (speed, tv) ->
            tv.setOnClickListener {
                sendServiceCommand(
                    PlaybackService.ACTION_SET_SPEED,
                    Bundle().apply { putFloat(PlaybackService.EXTRA_SPEED, speed) }
                )
                updateSpeedHighlight(speed)
            }
        }

        btnRew10.setOnClickListener {
            val c = mediaController ?: return@setOnClickListener
            c.seekTo((c.currentPosition - 10_000L).coerceAtLeast(0L))
        }

        btnFwd10.setOnClickListener {
            val c = mediaController ?: return@setOnClickListener
            val dur = c.duration
            val target = if (dur > 0L) (c.currentPosition + 10_000L).coerceAtMost(dur - 500L) else c.currentPosition + 10_000L
            c.seekTo(target.coerceAtLeast(0L))
        }

        btnPrev.setOnClickListener {
            mediaController?.seekToPreviousMediaItem()
        }

        btnNext.setOnClickListener {
            mediaController?.seekToNextMediaItem()
        }

        btnPlayPause.setOnClickListener {
            val c = mediaController ?: return@setOnClickListener
            if (c.isPlaying) {
                c.pause()
            } else {
                if (c.mediaItemCount == 0) {
                    val activeId = db.getActiveBookshelfId()
                    if (activeId > 0L) {
                        sendServiceCommand(
                            PlaybackService.ACTION_LOAD_BOOKSHELF,
                            Bundle().apply {
                                putLong(PlaybackService.EXTRA_BOOKSHELF_ID, activeId)
                                putBoolean(PlaybackService.EXTRA_AUTO_PLAY, true)
                            }
                        )
                    } else {
                        showBookshelfManagerDialog()
                    }
                } else {
                    c.play()
                }
            }
        }

        btnTabWindow.setOnClickListener {
            isWindowTab = true
            refreshUI()
        }

        btnTabAll.setOnClickListener {
            isWindowTab = false
            refreshUI()
        }

        btnShiftPrev.setOnClickListener {
            sendServiceCommand(
                PlaybackService.ACTION_SHIFT_WINDOW,
                Bundle().apply { putInt(PlaybackService.EXTRA_DELTA, -1) }
            )
        }

        btnShiftNext.setOnClickListener {
            sendServiceCommand(
                PlaybackService.ACTION_SHIFT_WINDOW,
                Bundle().apply { putInt(PlaybackService.EXTRA_DELTA, 1) }
            )
        }
    }

    override fun onStart() {
        super.onStart()
        orientationListener?.enable()
        PlaybackStateBus.register(busListener)
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture?.addListener({
            val controller = controllerFuture?.get() ?: return@addListener
            mediaController = controller
            playerView.player = controller
            controller.addListener(controllerListener)
            refreshUI()
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        orientationListener?.disable()
        PlaybackStateBus.unregister(busListener)
        playerView.player = null
        mediaController?.removeListener(controllerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        mediaController = null
        super.onStop()
    }

    private val controllerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlayPauseButton()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            refreshUI()
        }
    }

    private fun sendServiceCommand(action: String, args: Bundle) {
        val c = mediaController
        if (c != null) {
            c.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), args)
        } else {
            Toast.makeText(this, "播放器服務初始化中，請稍候再試", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updatePlayPauseButton() {
        val isPlaying = mediaController?.isPlaying == true
        btnPlayPause.text = if (isPlaying) "⏸ 暫停" else "▶ 播放"
    }

    private fun updateSpeedHighlight(currentSpeed: Float) {
        speedViews.forEach { (speed, tv) ->
            val selected = kotlin.math.abs(speed - currentSpeed) < 0.02f
            tv.setBackgroundResource(if (selected) R.drawable.bg_chip_active else R.drawable.bg_chip_normal)
            tv.setTextColor(
                ContextCompat.getColor(this, if (selected) R.color.bg_dark else R.color.text_primary)
            )
        }
    }

    private fun refreshUI() {
        updatePlayPauseButton()

        val activeId = db.getActiveBookshelfId()
        val bookshelf = if (activeId > 0L) db.getBookshelf(activeId) else null

        if (bookshelf == null) {
            btnBookshelf.text = "📚 新增書櫃"
            tvNowPlaying.text = "尚未建立書櫃 — 請點擊上方按鈕選擇 MP3 / MP4 資料夾"
            tvWindowSummary.text = "尚未匯入任何教材"
            tvCycleProgress.text = "0 / 5"
            pbWindowProgress.progress = 0
            adapter.submitData(emptyList(), -1L, 5, isWindowTab, emptySet())
            return
        }

        btnBookshelf.text = "📚 ${bookshelf.name} ▾"
        updateSpeedHighlight(bookshelf.playbackSpeed)

        val allTracks = db.getTracksForBookshelf(bookshelf.id)
        val windowTracks = db.getActiveWindowTracks(bookshelf)
        val windowIds = windowTracks.map { it.id }.toSet()

        val playingMediaId = mediaController?.currentMediaItem?.mediaId?.toLongOrNull()
        val playingTrack = windowTracks.firstOrNull { it.id == playingMediaId }
            ?: windowTracks.getOrNull(bookshelf.currentSlotOffset)

        tvNowPlaying.text = if (playingTrack != null) {
            "目前單元：#${playingTrack.sortOrder + 1} ${playingTrack.displayName.substringBeforeLast(".")}"
        } else {
            "此資料夾尚無支援的 MP3 / MP4 檔案"
        }

        val minStageCount = windowTracks.minOfOrNull { it.stagePlayCount } ?: 0
        val rangeText = if (windowTracks.isNotEmpty()) {
            val nums = windowTracks.map { it.sortOrder + 1 }
            if (nums.size <= 6) nums.joinToString("→") else "${nums.first()}…${nums.last()}"
        } else {
            "無"
        }

        tvWindowSummary.text = "第 ${bookshelf.stageNumber} 階段｜$rangeText (共${allTracks.size}單元)"
        tvCycleProgress.text = "最低完播 $minStageCount / ${bookshelf.cyclesPerShift}"
        pbWindowProgress.max = bookshelf.cyclesPerShift.coerceAtLeast(1)
        pbWindowProgress.progress = minStageCount.coerceIn(0, bookshelf.cyclesPerShift)

        btnTabWindow.text = "當前視窗 (${windowTracks.size})"
        btnTabAll.text = "全部單元 (${allTracks.size})"

        val activeBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surface_card_active))
        val neutralBg = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.btn_neutral))
        val activeTxt = ContextCompat.getColor(this, R.color.accent_blue)
        val neutralTxt = ContextCompat.getColor(this, R.color.text_secondary)

        if (isWindowTab) {
            btnTabWindow.backgroundTintList = activeBg
            btnTabWindow.setTextColor(activeTxt)
            btnTabAll.backgroundTintList = neutralBg
            btnTabAll.setTextColor(neutralTxt)
        } else {
            btnTabAll.backgroundTintList = activeBg
            btnTabAll.setTextColor(activeTxt)
            btnTabWindow.backgroundTintList = neutralBg
            btnTabWindow.setTextColor(neutralTxt)
        }

        val displayList = if (isWindowTab) windowTracks else allTracks
        adapter.submitData(
            tracks = displayList,
            playingTrackId = playingTrack?.id ?: -1L,
            cyclesTarget = bookshelf.cyclesPerShift,
            isWindowMode = isWindowTab,
            activeWindowIds = windowIds
        )
    }

    private fun handleNewFolderSelected(treeUri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
        }

        val folderName = FolderScanner.getFolderName(this, treeUri)
        val scanned = FolderScanner.scanFolder(this, treeUri)
        if (scanned.isEmpty()) {
            Toast.makeText(this, "該資料夾中找不到 MP3 / MP4 檔案", Toast.LENGTH_LONG).show()
            return
        }

        val newId = db.createBookshelf(
            name = folderName,
            folderUri = treeUri.toString(),
            windowSize = 5,
            cyclesPerShift = 5,
            sortMode = SortMode.NAME_ASC
        )
        val count = db.syncTracksForBookshelf(newId, scanned, SortMode.NAME_ASC)
        db.setActiveBookshelfId(newId)

        sendServiceCommand(
            PlaybackService.ACTION_LOAD_BOOKSHELF,
            Bundle().apply {
                putLong(PlaybackService.EXTRA_BOOKSHELF_ID, newId)
                putBoolean(PlaybackService.EXTRA_AUTO_PLAY, false)
            }
        )
        Toast.makeText(this, "已建立書櫃「$folderName」，匯入 $count 個檔案", Toast.LENGTH_SHORT).show()
        refreshUI()
    }

    private fun showBookshelfManagerDialog() {
        val shelves = db.getAllBookshelves()
        val activeId = db.getActiveBookshelfId()

        val labels = shelves.map { s ->
            val count = db.getTrackCount(s.id)
            val mark = if (s.id == activeId) "✔ " else ""
            "$mark${s.name}（${count}檔｜視窗${s.windowSize}｜${s.cyclesPerShift}輪｜第${s.stageNumber}階段）"
        }.toTypedArray()

        val builder = AlertDialog.Builder(this)
            .setTitle("書櫃管理（多專案獨立記憶）")
            .setPositiveButton("＋ 匯入新資料夾") { _, _ ->
                folderPickerLauncher.launch(null)
            }
            .setNegativeButton("關閉", null)

        if (shelves.isEmpty()) {
            builder.setMessage("目前尚無任何書櫃。\n請點擊「＋ 匯入新資料夾」，選擇存放 MP3 / MP4 單元的資料夾即可開始學習。")
        } else {
            builder.setItems(labels) { _, which ->
                val chosen = shelves[which]
                if (chosen.id != activeId) {
                    sendServiceCommand(
                        PlaybackService.ACTION_LOAD_BOOKSHELF,
                        Bundle().apply {
                            putLong(PlaybackService.EXTRA_BOOKSHELF_ID, chosen.id)
                            putBoolean(PlaybackService.EXTRA_AUTO_PLAY, false)
                        }
                    )
                    Toast.makeText(this, "已切換至「${chosen.name}」", Toast.LENGTH_SHORT).show()
                }
            }
            builder.setNeutralButton("刪除目前書櫃") { _, _ ->
                val cur = db.getBookshelf(activeId) ?: return@setNeutralButton
                AlertDialog.Builder(this)
                    .setTitle("確認刪除書櫃")
                    .setMessage("確定要刪除「${cur.name}」的學習紀錄嗎？（不會刪除手機裡的原始影片檔）")
                    .setPositiveButton("確定刪除") { _, _ ->
                        db.deleteBookshelf(cur.id)
                        val nextShelf = db.getAllBookshelves().firstOrNull()
                        if (nextShelf != null) {
                            sendServiceCommand(
                                PlaybackService.ACTION_LOAD_BOOKSHELF,
                                Bundle().apply {
                                    putLong(PlaybackService.EXTRA_BOOKSHELF_ID, nextShelf.id)
                                    putBoolean(PlaybackService.EXTRA_AUTO_PLAY, false)
                                }
                            )
                        } else {
                            mediaController?.clearMediaItems()
                        }
                        refreshUI()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
        builder.show()
    }

    private fun showSettingsDialog() {
        val activeId = db.getActiveBookshelfId()
        val bookshelf = if (activeId > 0L) db.getBookshelf(activeId) else null
        if (bookshelf == null) {
            Toast.makeText(this, "請先匯入一個資料夾書櫃", Toast.LENGTH_SHORT).show()
            return
        }

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val etName = view.findViewById<EditText>(R.id.etName)
        val etWindowSize = view.findViewById<EditText>(R.id.etWindowSize)
        val etCycles = view.findViewById<EditText>(R.id.etCycles)
        val spSortMode = view.findViewById<Spinner>(R.id.spSortMode)
        val btnRescan = view.findViewById<Button>(R.id.btnRescan)
        val btnResetStage = view.findViewById<Button>(R.id.btnResetStage)

        etName.setText(bookshelf.name)
        etWindowSize.setText(bookshelf.windowSize.toString())
        etCycles.setText(bookshelf.cyclesPerShift.toString())

        val sortModes = SortMode.entries
        val spinnerAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            sortModes.map { it.label }
        )
        spSortMode.adapter = spinnerAdapter
        spSortMode.setSelection(sortModes.indexOf(bookshelf.sortMode).coerceAtLeast(0))

        val dialog = AlertDialog.Builder(this)
            .setTitle("書櫃與滑動視窗設定")
            .setView(view)
            .setPositiveButton("儲存設定") { _, _ ->
                val newName = etName.text.toString().trim().ifEmpty { bookshelf.name }
                val newW = etWindowSize.text.toString().toIntOrNull()?.coerceIn(1, 50) ?: bookshelf.windowSize
                val newC = etCycles.text.toString().toIntOrNull()?.coerceIn(1, 100) ?: bookshelf.cyclesPerShift
                val newSort = sortModes[spSortMode.selectedItemPosition]

                db.updateBookshelfSettings(bookshelf.id, newName, newW, newC, newSort)
                val wasPlaying = mediaController?.isPlaying == true
                sendServiceCommand(
                    PlaybackService.ACTION_LOAD_BOOKSHELF,
                    Bundle().apply {
                        putLong(PlaybackService.EXTRA_BOOKSHELF_ID, bookshelf.id)
                        putBoolean(PlaybackService.EXTRA_AUTO_PLAY, wasPlaying)
                    }
                )
                Toast.makeText(this, "設定已更新（視窗 $newW 單元 / 每輪 $newC 次）", Toast.LENGTH_SHORT).show()
                refreshUI()
            }
            .setNegativeButton("取消", null)
            .create()

        btnRescan.setOnClickListener {
            val scanned = FolderScanner.scanFolder(this, Uri.parse(bookshelf.folderUri))
            if (scanned.isEmpty()) {
                Toast.makeText(this, "重掃失敗或資料夾已無影音檔（請確認權限）", Toast.LENGTH_LONG).show()
            } else {
                val selectedSort = sortModes[spSortMode.selectedItemPosition]
                val count = db.syncTracksForBookshelf(bookshelf.id, scanned, selectedSort)
                sendServiceCommand(
                    PlaybackService.ACTION_LOAD_BOOKSHELF,
                    Bundle().apply {
                        putLong(PlaybackService.EXTRA_BOOKSHELF_ID, bookshelf.id)
                        putBoolean(PlaybackService.EXTRA_AUTO_PLAY, false)
                    }
                )
                Toast.makeText(this, "重掃完成，共同步 $count 個檔案（已保留歷史計次）", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        btnResetStage.setOnClickListener {
            db.resetStageCounts(bookshelf.id)
            sendServiceCommand(
                PlaybackService.ACTION_LOAD_BOOKSHELF,
                Bundle().apply {
                    putLong(PlaybackService.EXTRA_BOOKSHELF_ID, bookshelf.id)
                    putBoolean(PlaybackService.EXTRA_AUTO_PLAY, false)
                }
            )
            Toast.makeText(this, "已重置本輪計次（歷史累計次數已保留）", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showJumpToTrackDialog(track: Track) {
        AlertDialog.Builder(this)
            .setTitle("設定新視窗起點")
            .setMessage("要將「#${track.sortOrder + 1} ${track.displayName.substringBeforeLast(".")}」設為新的滑動視窗起點嗎？\n（本輪計次將歸零，歷史累計次數保留）")
            .setPositiveButton("設為起點") { _, _ ->
                sendServiceCommand(
                    PlaybackService.ACTION_JUMP_WINDOW_START,
                    Bundle().apply { putInt(PlaybackService.EXTRA_START_IDX, track.sortOrder) }
                )
                isWindowTab = true
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
