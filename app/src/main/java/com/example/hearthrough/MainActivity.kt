package com.example.hearthrough

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager

import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan

import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.Locale
import kotlin.math.abs


class MainActivity : Activity() {

    private companion object {
        const val REQ_OPEN = 1001
        const val REQ_SUBTITLE = 1002
        const val REQ_TREE = 1003
        const val REQ_TRANSLATION_SUBTITLE = 1004
        const val REQ_NOTIFICATION = 1005
        const val CACHE_DIR = "hearthrough"
        const val PREFS = "hearthrough"
        const val KEY_LAST_NAME = "last_name"
        const val KEY_LAST_URI = "last_uri"
        const val KEY_LAST_SUBTITLE_NAME = "last_subtitle_name"
        const val KEY_LAST_SUBTITLE_URI = "last_subtitle_uri"
        const val KEY_LAST_TRANSLATION_SUBTITLE_NAME = "last_translation_subtitle_name"
        const val KEY_LAST_TRANSLATION_SUBTITLE_URI = "last_translation_subtitle_uri"

        const val KEY_NOTIFICATION_PROMPTED = "notification_prompted"
        const val KEY_TREE_URIS = "tree_uris"
        const val CACHE_SUBTITLE = "lesson_subtitle.lrc"
        const val CACHE_SUBTITLE_TRANSLATION = "lesson_subtitle_translation.lrc"
        const val TRANSLATION_SUBTITLE_SUFFIX = ".zh-CN.lrc"

        // 滑动字幕联动进度：拖动中的节流 seek 间隔；松手后等待惯性滚动结束的时间
        const val SUBTITLE_SCROLL_SEEK_INTERVAL_MS = 150L
        const val SUBTITLE_SCROLL_SETTLE_MS = 350L

    }

    private enum class MaterialTab {
        ORIGINAL,

        COMPARE
    }

    private lateinit var prefs: SharedPreferences

    private lateinit var btnOpen: Button
    private lateinit var btnSubtitle: Button
    private lateinit var btnSubtitleTranslation: Button
    private lateinit var btnPlay: Button
    private lateinit var btnBack: Button
    private lateinit var btnForward: Button
    private lateinit var btnAb: Button
    private lateinit var abOverlay: ABLoopOverlayView
    private lateinit var btnOriginal: Button

    private lateinit var btnCompare: Button
    private lateinit var tvFile: TextView
    private lateinit var tvAbout: TextView
    private lateinit var etSubtitle: EditText
    private lateinit var etSubtitleTranslation: EditText
    private lateinit var tvTime: TextView
    private lateinit var tvContent: TextView
    private lateinit var svContent: ScrollView
    private lateinit var llSourceCard: LinearLayout
    private lateinit var seekBar: SeekBar
    private lateinit var progressBar: ProgressBar

    private val uiHandler = Handler(Looper.getMainLooper())

    private var player: MediaPlayer? = null
    private var audioFile: File? = null
    private var audioUri: Uri? = null
    private var sourceName = ""
    private var subtitleName = ""
    private var subtitleRaw = ""
    private var subtitleParagraphs: List<SubtitleParagraph> = emptyList()
    private var translationSubtitleName = ""
    private var translationSubtitleRaw = ""
    private var translationParagraphs: List<SubtitleParagraph> = emptyList()
    private var durationMs = 0L
    private var currentParagraph = 0
    private val activeTabs = mutableSetOf<MaterialTab>()
    private var isBusy = false
    private var userSeeking = false
    private val materials = mutableListOf<ParagraphMaterial>()
    private var subtitleUri: Uri? = null
    private var translationSubtitleUri: Uri? = null
    private var playbackServiceActive = false
    private var currentLineOffset = 0
    private var captionBlockRanges: List<IntRange> = emptyList()
    private var abLoopEnabled = false
    private var abStartMs = 0L
    private var abEndMs = 0L
    private var abStartParagraph = 0
    private var abEndParagraph = 0

    private lateinit var btnPrevAudio: Button
    private lateinit var btnNextAudio: Button
    private lateinit var btnSpeedPlus: Button
    private lateinit var btnSpeedMinus: Button
    private lateinit var tvSpeed: TextView

    /** 当前播放倍速，0.25×–2.0×；切换音频与界面重建后重新应用到播放器。 */
    private var playbackSpeed = 1.0

    // 滑动字幕联动进度：用户正在拖动字幕；拖动中抑制自动回位滚动并节流 seek
    private var userScrollingSubtitle = false
    private var lastScrollSeekAt = 0L

    /** 松手后等惯性滚动结束，再做终值 seek 并把当前段落对齐回 1/3 处。 */
    private val subtitleScrollEnd = object : Runnable {
        override fun run() {
            userScrollingSubtitle = false
            seekFromSubtitleScroll(svContent.scrollY, throttle = false)
            tvContent.post {
                scrollToCurrentLine()
                abOverlay.invalidate()
            }
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            val activePlayer = player ?: return
            if (!userSeeking && activePlayer.isPlaying) {
                var position = activePlayer.currentPosition.toLong()
                if (abLoopEnabled && position >= abEndMs) {
                    activePlayer.seekTo(abStartMs.toInt())
                    position = abStartMs
                }
                seekBar.progress = position.coerceIn(0L, seekBar.max.toLong()).toInt()
                updateTime()
                syncCaption(position)
            }
            uiHandler.postDelayed(this, if (abLoopEnabled) 40L else 150L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        playbackSpeed = loadPersistedSpeed()
        // 关闭应用后再次打开：进程若因后台服务存活，旧播放器可能仍在播；
        // 新实例先停掉遗留播放，确保"重开不自动播放"的契约成立。
        stopStalePlayback()
        bindViews()
        setupSubtitlePadding()
        setupListeners()
        restoreLastAudio()
        refreshUi()

        maybePromptNotificationPermission()
    }

    private fun bindViews() {
        btnOpen = findViewById(R.id.btnOpen)
        btnSubtitle = findViewById(R.id.btnSubtitle)
        btnSubtitleTranslation = findViewById(R.id.btnSubtitleTranslation)
        btnPlay = findViewById(R.id.btnPlay)
        btnBack = findViewById(R.id.btnBack)
        btnForward = findViewById(R.id.btnForward)
        btnOriginal = findViewById(R.id.btnOriginal)

        btnCompare = findViewById(R.id.btnCompare)
        tvFile = findViewById(R.id.tvFile)
        tvAbout = findViewById(R.id.tvAbout)
        etSubtitle = findViewById(R.id.etSubtitle)
        etSubtitleTranslation = findViewById(R.id.etSubtitleTranslation)
        tvTime = findViewById(R.id.tvTime)
        tvContent = findViewById(R.id.tvContent)
        svContent = findViewById(R.id.svContent)
        llSourceCard = findViewById(R.id.llSourceCard)
        seekBar = findViewById(R.id.seekBar)
        progressBar = findViewById(R.id.progressBar)
        btnAb = findViewById(R.id.btnAb)
        abOverlay = findViewById(R.id.abOverlay)
        abOverlay.contentView = tvContent
        abOverlay.scrollView = svContent
        btnPrevAudio = findViewById(R.id.btnPrevAudio)
        btnNextAudio = findViewById(R.id.btnNextAudio)
        btnSpeedPlus = findViewById(R.id.btnSpeedPlus)
        btnSpeedMinus = findViewById(R.id.btnSpeedMinus)
        tvSpeed = findViewById(R.id.tvSpeed)
    }

    /**
     * 让字幕框顶部 1/3 处严格对应 00:00.000：第一段必须能滚到 1/3 位置。
     * ScrollView 不允许负 scrollY，若文本直接顶到内容区顶部，第一段最多只能
     * 停在视口顶部（旧缺陷：向上滑到头也无法把第一段带到 1/3 处）。
     * 因此给 TextView 动态留白：顶部 1/3 视口高度（scrollY=0 时第一段恰在
     * 1/3 处），底部 2/3 视口高度（末段同样能滚到 1/3 处）。
     */
    private fun setupSubtitlePadding() {
        svContent.viewTreeObserver.addOnGlobalLayoutListener {
            val viewport = svContent.height
            if (viewport <= 0) return@addOnGlobalLayoutListener
            val top = viewport / 3
            val bottom = viewport * 2 / 3
            if (tvContent.paddingTop != top || tvContent.paddingBottom != bottom) {
                tvContent.setPadding(0, top, 0, bottom)
            }
        }
    }

    private fun setupListeners() {
        btnOpen.setOnClickListener { pickFile() }
        btnSubtitle.setOnClickListener { pickOriginalSubtitle(auto = false) }
        btnSubtitleTranslation.setOnClickListener { pickTranslationSubtitle() }
        btnPlay.setOnClickListener { togglePlay() }
        btnBack.setOnClickListener { seekRelative(-5000) }
        btnForward.setOnClickListener { seekRelative(5000) }
        btnAb.setOnClickListener { toggleAbLoop() }
        btnPrevAudio.setOnClickListener { navigateSiblingAudio(-1) }
        btnNextAudio.setOnClickListener { navigateSiblingAudio(1) }
        btnSpeedPlus.setOnClickListener { increaseSpeed() }
        btnSpeedMinus.setOnClickListener { decreaseSpeed() }
        abOverlay.onRangeAdjusted = { a, b -> onAbRangeAdjusted(a, b) }
        // 滑动字幕 = 拖动进度条：拖动中按滚动位置节流 seek；
        // 程序自身的定位滚动（userScrollingSubtitle=false）不会触发 seek。
        svContent.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            abOverlay.invalidate()
            if (userScrollingSubtitle) {
                seekFromSubtitleScroll(scrollY, throttle = true)
            }
        }
        svContent.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    uiHandler.removeCallbacks(subtitleScrollEnd)
                    userScrollingSubtitle = true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // 不立即结束：留出惯性滚动的余量，滚动稳定后再做终值 seek 与 1/3 对齐
                    uiHandler.removeCallbacks(subtitleScrollEnd)
                    uiHandler.postDelayed(subtitleScrollEnd, SUBTITLE_SCROLL_SETTLE_MS)
                }
            }
            false
        }
        btnOriginal.setOnClickListener { toggleTab(MaterialTab.ORIGINAL) }

        btnCompare.setOnClickListener { toggleTab(MaterialTab.COMPARE) }
        tvAbout.setOnClickListener { showAbout() }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                player?.seekTo(progress)
                updateTime()
                if (hasSubtitle()) {
                    syncCaption(progress.toLong())
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                userSeeking = false
            }
        })
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, REQ_OPEN)
    }

    private fun pickOriginalSubtitle(auto: Boolean) {
        if (audioFile == null) return
        startActivityForResult(subtitlePickerIntent(), REQ_SUBTITLE)
    }

    private fun pickTranslationSubtitle() {
        if (audioFile == null) return
        startActivityForResult(subtitlePickerIntent(), REQ_TRANSLATION_SUBTITLE)
    }

    /**
     * 字幕选择器：只开放文本类文件，隐藏 MP3 等音频；返回结果时再按 .lrc 后缀校验。
     * SAF 只能按 MIME 过滤，无法直接按扩展名限制，因此这里用文本类 MIME 收紧可见范围，
     * 并在 onActivityResult 中用 isLrcFile 兜底拒绝非 .lrc 文件。
     */
    private fun subtitlePickerIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("text/plain", "application/lrc", "text/*")
            )
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
    }

    /** 仅允许 .lrc 字幕文件，MP3 等其它文件一律拒绝。 */
    private fun isLrcFile(uri: Uri): Boolean {
        return queryName(uri).endsWith(".lrc", ignoreCase = true)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_OPEN -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                takePersistablePermission(uri)
                loadFromUri(uri)
            }

            REQ_SUBTITLE -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                if (!isLrcFile(uri)) {
                    showSubtitleInvalidDialog()
                    return
                }
                takePersistablePermission(uri)
                loadSubtitleFromUri(uri)
            }

            REQ_TRANSLATION_SUBTITLE -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                if (!isLrcFile(uri)) {
                    showSubtitleInvalidDialog()
                    return
                }
                takePersistablePermission(uri)
                loadTranslationSubtitleFromUri(uri)
            }

            REQ_TREE -> {
                if (resultCode != RESULT_OK) return
                val treeUri = data?.data ?: return
                if (persistTreePermission(treeUri)) {
                    Toast.makeText(this, R.string.status_folder_authorized, Toast.LENGTH_SHORT)
                        .show()
                    retryAutoMatchSubtitle()
                } else {
                    Toast.makeText(this, R.string.status_folder_auth_failed, Toast.LENGTH_SHORT)
                        .show()
                }
            }

        }
    }


    private fun maybePromptNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (prefs.getBoolean(KEY_NOTIFICATION_PROMPTED, false)) return
        prefs.edit().putBoolean(KEY_NOTIFICATION_PROMPTED, true).apply()
        AlertDialog.Builder(this)
            .setTitle(R.string.notification_permission_title)
            .setMessage(R.string.notification_permission_message)
            .setPositiveButton(R.string.notification_permission_grant) { _, _ ->
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIFICATION
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }


    private fun takePersistablePermission(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: Exception) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun loadFromUri(
        uri: Uri,

        onError: (() -> Unit)? = null
    ) {
        setBusy(true)
        Thread {
            var error: String? = null
            var loadedName = "audio.mp3"
            var loadedFile: File? = null
            var foundRaw: String? = null
            var foundName: String? = null
            var foundUri: Uri? = null
            var foundTranslationRaw: String? = null
            var foundTranslationName: String? = null
            var foundTranslationUri: Uri? = null

            try {
                val dir = File(cacheDir, CACHE_DIR)
                if (!dir.exists() && !dir.mkdirs()) {
                    throw IOException("无法创建缓存目录")
                }
                val incoming = File(dir, "incoming.mp3")
                val target = File(dir, "lesson.mp3")
                copyUri(uri, incoming)
                if (!incoming.renameTo(target)) {
                    incoming.copyTo(target, overwrite = true)
                    incoming.delete()
                }
                loadedName = queryName(uri)
                loadedFile = target
                val sibling = findSiblingSubtitle(uri, loadedName)
                if (sibling != null) {
                    val raw = readSubtitleText(sibling.first)
                    if (SubtitleParser.parse(raw).isNotEmpty()) {
                        foundRaw = raw
                        foundName = sibling.second
                        foundUri = sibling.first
                    }
                }
                val translationSibling =
                    findSiblingSubtitle(uri, loadedName, TRANSLATION_SUBTITLE_SUFFIX)
                if (translationSibling != null) {
                    val raw = readSubtitleText(translationSibling.first)
                    if (SubtitleParser.parse(raw).isNotEmpty()) {
                        foundTranslationRaw = raw
                        foundTranslationName = translationSibling.second
                        foundTranslationUri = translationSibling.first
                    }
                }
            } catch (e: Exception) {
                error = e.message ?: "无法读取文件"
            }

            runOnUiThread {
                setBusy(false)
                if (error != null) {
                    onError?.invoke()
                    return@runOnUiThread
                }
                applyLesson(
                    loadedFile!!,
                    loadedName,
                    uri,
                    restoring = false,
                    subtitleText = foundRaw,
                    subtitleFileName = foundName,
                    subtitleUri = foundUri,
                    translationText = foundTranslationRaw,
                    translationFileName = foundTranslationName,
                    translationUri = foundTranslationUri
                )
                // 选择音频后自动加载同目录同名的 .lrc 原文字幕；
                // 未匹配到时交由 onSubtitleAutoMatchFailed 处理（必要时引导一次目录授权）。
                if (foundRaw == null) {
                    onSubtitleAutoMatchFailed(uri)
                }
                // 载入新音频后一律处于暂停态：无论来源（选择文件 / 同目录导航），
                // 都不自动播放，必须由用户点击「播放」才开始。
                syncPlayButton()
            }
        }.start()
    }

    private fun loadSubtitleFromUri(uri: Uri) {
        setBusy(true)
        Thread {
            var error: String? = null
            var loadedName = "subtitle.lrc"
            var raw: String? = null

            try {
                loadedName = queryName(uri)
                raw = readSubtitleText(uri)
            } catch (e: Exception) {
                error = e.message ?: "无法读取字幕"
            }

            runOnUiThread {
                setBusy(false)
                val text = raw
                if (error != null || text == null) {
                    showSubtitleInvalidDialog()
                    return@runOnUiThread
                }
                if (applySubtitleInternal(text, loadedName, persist = true, uri = uri)) {
                    refreshUi()
                    updateTime()
                } else {
                    showSubtitleInvalidDialog()
                }
            }
        }.start()
    }

    private fun loadTranslationSubtitleFromUri(uri: Uri) {
        setBusy(true)
        Thread {
            var error: String? = null
            var loadedName = "translation.lrc"
            var raw: String? = null

            try {
                loadedName = queryName(uri)
                raw = readSubtitleText(uri)
            } catch (e: Exception) {
                error = e.message ?: "无法读取字幕"
            }

            runOnUiThread {
                setBusy(false)
                val text = raw
                if (error != null || text == null) {
                    showSubtitleInvalidDialog()
                    return@runOnUiThread
                }
                if (applyTranslationSubtitleInternal(text, loadedName, persist = true, uri = uri)) {
                    refreshUi()
                } else {
                    showSubtitleInvalidDialog()
                }
            }
        }.start()
    }

    private fun readSubtitleText(uri: Uri): String {
        val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("无法读取字幕文件")
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) {
            try {
                String(bytes, Charset.forName("GB18030"))
            } catch (_: Exception) {
                utf8
            }
        } else {
            utf8
        }
    }

    /**
     * 在音频同目录下查找同名字幕。
     *
     * “同名”指扩展名之前的主名与音频一致：
     * - suffix 为空（原文字幕）时，优先匹配 base + ".lrc"，
     *   其次匹配 base + ".<语言>.lrc"（如 uf261126.en.lrc），两者均视为同名字幕；
     * - suffix 非空（翻译字幕）时，精确匹配 base + suffix（如 base + ".zh-CN.lrc"）。
     *
     * 注意：SAF 单文件授权无法列出同目录文件，必须依赖已保存的目录（tree）授权；
     * 无授权时本方法会失败并返回 null，由调用方引导授权后重试。
     */
    private fun findSiblingSubtitle(
        uri: Uri,
        audioName: String,
        suffix: String? = null
    ): Pair<Uri, String>? {
        val base = baseName(audioName)
        if (base.isBlank()) return null
        try {
            if (uri.scheme == "file") {
                val file = uri.path?.let { File(it) } ?: return null
                val parent = file.parentFile ?: return null
                val names = parent.listFiles()?.map { it.name } ?: return null
                val match = SubtitleParser.pickSubtitleName(names, base, suffix) ?: return null
                val sibling = File(parent, match)
                return Uri.fromFile(sibling) to sibling.name
            }

            val authority = uri.authority ?: return null
            val documentId = DocumentsContract.getDocumentId(uri)
            val parentId = documentId.substringBeforeLast('/')
            if (parentId.isEmpty()) return null
            val tree = findAuthorizedTree(parentId)
            val childrenUri = if (tree != null) {
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            } else {
                DocumentsContract.buildChildDocumentsUri(authority, parentId)
            }
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            val children = mutableListOf<Pair<String, String>>()
            contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    children.add(id to name)
                }
            }
            if (children.isEmpty()) return null
            val matchName = SubtitleParser.pickSubtitleName(children.map { it.second }, base, suffix)
                ?: return null
            val matchId = children.firstOrNull {
                it.second.equals(matchName, ignoreCase = true)
            }?.first ?: return null
            return if (tree != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, matchId) to matchName
            } else {
                DocumentsContract.buildDocumentUri(authority, matchId) to matchName
            }
        } catch (_: Exception) {
            return null
        }
    }


    /** 查找已授权目录中包含指定 documentId 的 tree uri。 */
    private fun findAuthorizedTree(documentId: String): Uri? {
        val stored = prefs.getStringSet(KEY_TREE_URIS, emptySet()) ?: return null
        for (entry in stored) {
            val treeUri = try {
                Uri.parse(entry)
            } catch (_: Exception) {
                continue
            }
            val treeId = try {
                DocumentsContract.getTreeDocumentId(treeUri)
            } catch (_: Exception) {
                continue
            }
            val root = treeId.trimEnd('/')
            val prefix = if (root.endsWith(":")) root else "$root/"
            if (documentId == root || documentId.startsWith(prefix)) return treeUri
        }
        return null
    }

    private fun baseName(name: String): String {
        return name.substringBeforeLast('.', name)
    }

    private fun copyUri(uri: Uri, destination: File) {
        val input = contentResolver.openInputStream(uri)
            ?: throw IOException("无法读取所选文件")
        input.use { source ->
            destination.outputStream().use { target ->
                source.copyTo(target)
            }
        }
    }

    private fun queryName(uri: Uri): String {
        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        val name = cursor.getString(index)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "audio.mp3"
    }

    private fun restoreLastAudio() {
        val cached = File(cacheDir, "$CACHE_DIR/lesson.mp3")
        val name = prefs.getString(KEY_LAST_NAME, null)
        if (!cached.exists() || name.isNullOrBlank()) return
        val uri = prefs.getString(KEY_LAST_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?.let { Uri.parse(it) }
        applyLesson(
            cached,
            name,
            uri,
            restoring = true,
            subtitleText = null,
            subtitleFileName = null
        )
    }

    private fun applyLesson(
        file: File,
        name: String,
        uri: Uri?,
        restoring: Boolean,
        subtitleText: String?,
        subtitleFileName: String?,
        subtitleUri: Uri? = null,
        translationText: String? = null,
        translationFileName: String? = null,
        translationUri: Uri? = null
    ) {
        if (!loadPlayer(file)) {
            refreshUi()
            return
        }
        // 切换音频后 AB 循环属于旧音频，一并复位（按钮选中态与覆盖层清理）
        resetAbLoop()

        audioFile = file
        audioUri = uri
        sourceName = name
        tvFile.text = name
        currentParagraph = 0
        activeTabs.clear()
        seekBar.progress = 0

        var loadedSubtitle = false
        if (subtitleText != null && subtitleFileName != null) {
            loadedSubtitle = applySubtitleInternal(
                subtitleText,
                subtitleFileName,
                persist = !restoring,
                uri = subtitleUri
            )
        } else if (restoring) {
            val cached = readCachedSubtitle()
            if (cached != null) {
                val cachedUri = prefs.getString(KEY_LAST_SUBTITLE_URI, null)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { Uri.parse(it) }
                loadedSubtitle = applySubtitleInternal(
                    cached.first,
                    cached.second,
                    persist = false,
                    uri = cachedUri
                )
            }
        }
        if (!loadedSubtitle) {
            clearSubtitle()
        }

        if (restoring) {
            val cachedTranslation = readCachedTranslationSubtitle()
            if (cachedTranslation != null) {
                val cachedTranslationUri =
                    prefs.getString(KEY_LAST_TRANSLATION_SUBTITLE_URI, null)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { Uri.parse(it) }
                applyTranslationSubtitleInternal(
                    cachedTranslation.first,
                    cachedTranslation.second,
                    persist = false,
                    uri = cachedTranslationUri
                )
            } else {
                clearTranslationSubtitle()
            }
        } else if (loadedSubtitle && translationText != null && translationFileName != null) {
            applyTranslationSubtitleInternal(
                translationText,
                translationFileName,
                persist = true,
                uri = translationUri
            )
        } else {
            clearTranslationSubtitle()
        }

        if (!restoring) {
            prefs.edit()
                .putString(KEY_LAST_NAME, name)
                .putString(KEY_LAST_URI, uri?.toString().orEmpty())
                .apply()
        }

        refreshUi()
    }

    private fun applySubtitleInternal(
        raw: String,
        name: String,
        persist: Boolean,
        uri: Uri? = null
    ): Boolean {
        val paragraphs = SubtitleParser.parse(raw, durationMs)
        if (paragraphs.isEmpty()) return false

        if (uri != null) {
            subtitleUri = uri
        }
        subtitleRaw = raw
        subtitleName = name
        subtitleParagraphs = paragraphs
        currentParagraph = currentParagraph.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
        activeTabs.clear()

        materials.clear()
        materials.addAll(buildSubtitleMaterials(paragraphs))
        etSubtitle.setText(name)

        if (persist) {
            cacheSubtitle(raw, name)
            prefs.edit()
                .putString(KEY_LAST_SUBTITLE_URI, subtitleUri?.toString().orEmpty())
                .apply()
        }
        return true
    }

    private fun applyTranslationSubtitleInternal(
        raw: String,
        name: String,
        persist: Boolean,
        uri: Uri? = null
    ): Boolean {
        val paragraphs = SubtitleParser.parse(raw, durationMs)
        if (paragraphs.isEmpty()) return false
        if (uri != null) {
            translationSubtitleUri = uri
        }
        translationSubtitleRaw = raw
        translationSubtitleName = name
        translationParagraphs = paragraphs
        syncTranslationsToMaterials(paragraphs)
        etSubtitleTranslation.setText(name)
        if (persist) {
            cacheTranslationSubtitle(raw, name)
            prefs.edit()
                .putString(
                    KEY_LAST_TRANSLATION_SUBTITLE_URI,
                    translationSubtitleUri?.toString().orEmpty()
                )
                .apply()
        }
        return true
    }

    private fun syncTranslationsToMaterials(paragraphs: List<SubtitleParagraph>) {
        if (materials.isEmpty()) return
        val aligned = MutableList(materials.size) { "" }
        for (paragraph in paragraphs) {
            val index = paragraphIndexForStart(paragraph.startMs)
            if (index in aligned.indices) {
                aligned[index] = paragraph.text
            }
        }
        for (index in materials.indices) {
            materials[index] = materials[index].copy(translation = aligned[index])
        }
    }

    private fun paragraphIndexForStart(startMs: Long): Int {
        if (subtitleParagraphs.isEmpty()) return -1
        val tolerance = 100L
        val exact = subtitleParagraphs.indexOfFirst { abs(it.startMs - startMs) <= tolerance }
        if (exact >= 0) return exact
        val containing = subtitleParagraphs.indexOfFirst {
            startMs >= it.startMs && startMs < it.endMs
        }
        if (containing >= 0) return containing
        return subtitleParagraphs.indices.minByOrNull {
            abs(subtitleParagraphs[it].startMs - startMs)
        } ?: -1
    }

    private fun clearSubtitle() {
        subtitleName = ""
        subtitleRaw = ""
        subtitleParagraphs = emptyList()
        materials.clear()
        subtitleUri = null
        etSubtitle.setText("")
        File(cacheDir, "$CACHE_DIR/$CACHE_SUBTITLE").delete()
        prefs.edit()
            .remove(KEY_LAST_SUBTITLE_NAME)
            .remove(KEY_LAST_SUBTITLE_URI)
            .apply()
        clearTranslationSubtitle()
    }

    private fun clearTranslationSubtitle() {
        translationSubtitleName = ""
        translationSubtitleRaw = ""
        translationParagraphs = emptyList()
        translationSubtitleUri = null
        etSubtitleTranslation.setText("")
        File(cacheDir, "$CACHE_DIR/$CACHE_SUBTITLE_TRANSLATION").delete()
        prefs.edit()
            .remove(KEY_LAST_TRANSLATION_SUBTITLE_NAME)
            .remove(KEY_LAST_TRANSLATION_SUBTITLE_URI)
            .apply()
    }

    private fun cacheSubtitle(raw: String, name: String) {
        try {
            val dir = File(cacheDir, CACHE_DIR)
            if (!dir.exists()) dir.mkdirs()
            File(dir, CACHE_SUBTITLE).writeText(raw)
            prefs.edit().putString(KEY_LAST_SUBTITLE_NAME, name).apply()
        } catch (_: Exception) {
        }
    }

    private fun readCachedSubtitle(): Pair<String, String>? {
        val file = File(cacheDir, "$CACHE_DIR/$CACHE_SUBTITLE")
        if (!file.exists()) return null
        val name = prefs.getString(KEY_LAST_SUBTITLE_NAME, null) ?: return null
        return try {
            val raw = file.readText()
            if (SubtitleParser.parse(raw, durationMs).isEmpty()) null else raw to name
        } catch (_: Exception) {
            null
        }
    }

    private fun cacheTranslationSubtitle(raw: String, name: String) {
        try {
            val dir = File(cacheDir, CACHE_DIR)
            if (!dir.exists()) dir.mkdirs()
            File(dir, CACHE_SUBTITLE_TRANSLATION).writeText(raw)
            prefs.edit().putString(KEY_LAST_TRANSLATION_SUBTITLE_NAME, name).apply()
        } catch (_: Exception) {
        }
    }

    private fun readCachedTranslationSubtitle(): Pair<String, String>? {
        val file = File(cacheDir, "$CACHE_DIR/$CACHE_SUBTITLE_TRANSLATION")
        if (!file.exists()) return null
        val name = prefs.getString(KEY_LAST_TRANSLATION_SUBTITLE_NAME, null) ?: return null
        return try {
            val raw = file.readText()
            if (SubtitleParser.parse(raw, durationMs).isEmpty()) null else raw to name
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 自动匹配同名字幕失败后的处理。
     *
     * Android 的 SAF 单文件授权只授予所选音频本身，不允许列出同目录的其它文件，
     * 因此未授权目录时无法自动加载同名字幕：
     * - 已有目录授权（或本地路径）仍找不到，说明目录里确实没有 .lrc，仅提示；
     * - 尚无目录授权时，引导用户一次性授权音频所在文件夹，授权后自动重试匹配；
     *   授权持久保存，之后选择音频会直接自动加载同名字幕，不再弹任何对话框。
     */
    private fun onSubtitleAutoMatchFailed(uri: Uri) {
        if (uri.scheme == "file") {
            showMissingSubtitleDialog()
            return
        }
        val hasTreeGrant = try {
            val parentId = DocumentsContract.getDocumentId(uri).substringBeforeLast('/')
            parentId.isNotEmpty() && findAuthorizedTree(parentId) != null
        } catch (_: Exception) {
            false
        }
        if (hasTreeGrant) {
            showMissingSubtitleDialog()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_access_title)
            .setMessage(R.string.folder_access_message)
            .setPositiveButton(R.string.folder_access_grant) { _, _ -> requestFolderAccess() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 请求音频所在文件夹的访问授权（SAF 目录授权，仅需一次）。 */
    private fun requestFolderAccess() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            startActivityForResult(intent, REQ_TREE)
        } catch (_: Exception) {
        }
    }

    /** 持久化目录授权并保存 tree uri，供后续自动匹配同名字幕使用。 */
    private fun persistTreePermission(uri: Uri): Boolean {
        return try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            val stored = prefs.getStringSet(KEY_TREE_URIS, emptySet())
                ?.toMutableSet()
                ?: mutableSetOf()
            stored.add(uri.toString())
            prefs.edit().putStringSet(KEY_TREE_URIS, stored).apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 目录授权成功后，自动重试同名字幕匹配（含翻译字幕）。 */
    private fun retryAutoMatchSubtitle() {
        val audio = audioUri ?: return
        if (audio.scheme == "file") return
        setBusy(true)
        Thread {
            var subtitleRaw: String? = null
            var subtitleName: String? = null
            var subtitleUri: Uri? = null
            var translationRaw: String? = null
            var translationName: String? = null
            var translationUri: Uri? = null
            try {
                val sibling = findSiblingSubtitle(audio, sourceName)
                if (sibling != null) {
                    val raw = readSubtitleText(sibling.first)
                    if (SubtitleParser.parse(raw).isNotEmpty()) {
                        subtitleRaw = raw
                        subtitleName = sibling.second
                        subtitleUri = sibling.first
                    }
                }
                val translationSibling =
                    findSiblingSubtitle(audio, sourceName, TRANSLATION_SUBTITLE_SUFFIX)
                if (translationSibling != null) {
                    val raw = readSubtitleText(translationSibling.first)
                    if (SubtitleParser.parse(raw).isNotEmpty()) {
                        translationRaw = raw
                        translationName = translationSibling.second
                        translationUri = translationSibling.first
                    }
                }
            } catch (_: Exception) {
            }

            runOnUiThread {
                setBusy(false)
                var loaded = false
                val raw = subtitleRaw
                val name = subtitleName
                if (raw != null && name != null) {
                    loaded = applySubtitleInternal(raw, name, persist = true, uri = subtitleUri)
                }
                val translationText = translationRaw
                val translationLabel = translationName
                if (translationText != null && translationLabel != null) {
                    applyTranslationSubtitleInternal(
                        translationText,
                        translationLabel,
                        persist = true,
                        uri = translationUri
                    )
                }
                if (loaded) {
                    refreshUi()
                    updateTime()
                    Toast.makeText(
                        this,
                        getString(R.string.status_subtitle_loaded, name, subtitleParagraphs.size),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    showMissingSubtitleDialog()
                }
            }
        }.start()
    }

    private fun showMissingSubtitleDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.subtitle_missing_title)
            .setMessage(R.string.subtitle_missing_message)
            .setPositiveButton(R.string.about_ok, null)
            .show()
    }

    private fun showSubtitleInvalidDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.subtitle_missing_title)
            .setMessage(R.string.subtitle_invalid)
            .setPositiveButton(R.string.about_ok, null)
            .show()
    }

    private fun loadPlayer(file: File): Boolean {
        releasePlayer()
        return try {
            val newPlayer = MediaPlayer()
            newPlayer.setDataSource(file.absolutePath)
            newPlayer.prepare()
            newPlayer.isLooping = true
            newPlayer.setOnCompletionListener {
                val activePlayer = player ?: return@setOnCompletionListener
                if (abLoopEnabled) {
                    activePlayer.seekTo(abStartMs.toInt())
                    activePlayer.start()
                } else if (!activePlayer.isPlaying) {
                    activePlayer.seekTo(0)
                    activePlayer.start()
                }
                // 完成回调里重新 start 后，倍速与按钮文本都要与实际状态对齐
                btnPlay.post {
                    applyPlaybackSpeed()
                    syncPlayButton()
                }
            }
            // 注意：绝不能在此处调用 setPlaybackParams。MediaPlayer 在暂停/未播放
            // 状态下设置 playbackParams 会被平台隐式 start，导致选定/切换/重开时
            // 自动播放。倍速统一延迟到用户点击「播放」、player.start() 之后应用
            // （见 togglePlay / applyPlaybackSpeed），载入后始终保持暂停态。
            player = newPlayer
            durationMs = newPlayer.duration.toLong().coerceAtLeast(0L)
            if (durationMs <= 0L) {
                throw IOException("无法读取音频时长")
            }
            seekBar.max = durationMs.coerceAtLeast(1L).toInt()
            seekBar.progress = 0
            // 载入后处于暂停态：按钮文本由实际播放状态决定，不自动播放
            syncPlayButton()
            updateTime()
            startTicker()
            true
        } catch (_: Exception) {
            player = null
            durationMs = 0L
            false
        }
    }

    private fun releasePlayer() {
        uiHandler.removeCallbacks(ticker)
        stopPlaybackService()
        val oldPlayer = player
        player = null
        if (oldPlayer != null) {
            try {
                oldPlayer.stop()
            } catch (_: Exception) {
            }
            oldPlayer.release()
        }
    }

    /** 读取持久化的倍速；越界或缺失时回落到默认 1.0×。 */
    private fun loadPersistedSpeed(): Double {
        val saved = prefs.getFloat(KEY_PLAYBACK_SPEED, 1.0f).toDouble()
        return if (saved in MIN_PLAYBACK_SPEED..MAX_PLAYBACK_SPEED) saved else 1.0
    }

    /** 倍速 +：0.25× 步进递增，持久化并实时生效。 */
    private fun increaseSpeed() {
        if (isBusy) return
        playbackSpeed = nextSpeedValue(playbackSpeed)
        persistSpeed()
    }

    /** 倍速 -：0.25× 步进递减，持久化并实时生效。 */
    private fun decreaseSpeed() {
        if (isBusy) return
        playbackSpeed = prevSpeedValue(playbackSpeed)
        persistSpeed()
    }

    private fun persistSpeed() {
        prefs.edit().putFloat(KEY_PLAYBACK_SPEED, playbackSpeed.toFloat()).apply()
        applyPlaybackSpeed()
        Toast.makeText(
            this,
            getString(R.string.status_speed_changed, formatSpeedLabel(playbackSpeed)),
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * 应用当前倍速。
     * MediaPlayer.setPlaybackParams 在非播放态会隐式 start，因此默认只在播放中才下发；
     * 暂停态仅刷新 + / - 之间的速度显示，等下次 start 后再应用，避免任何自动播放。
     * force=true 用于刚调用 start() 之后，此时必须把倍速补应用上去。
     */
    private fun applyPlaybackSpeed(force: Boolean = false) {
        val activePlayer = player
        if (activePlayer == null) {
            updateSpeedDisplay()
            return
        }
        if (!force && !activePlayer.isPlaying) {
            updateSpeedDisplay()
            return
        }
        try {
            activePlayer.playbackParams =
                PlaybackParams().setSpeed(playbackSpeed.toFloat())
        } catch (_: Exception) {
        }
        updateSpeedDisplay()
    }

    private fun updateSpeedDisplay() {
        tvSpeed.text = formatSpeedDisplay(playbackSpeed)
    }

    /** 播放按钮文本始终与实际播放状态一致（防任何路径下显示漂移）。 */
    private fun syncPlayButton() {
        val playing = player?.isPlaying == true
        btnPlay.text = getString(if (playing) R.string.pause else R.string.play)
    }

    /** 切换音频后 AB 循环属于旧音频，需复位（按钮选中态与覆盖层一并清理）。 */
    private fun resetAbLoop() {
        abLoopEnabled = false
        abOverlay.active = false
        abOverlay.aIndex = -1
        abOverlay.bIndex = -1
        abOverlay.aTimeMs = -1L
        abOverlay.bTimeMs = -1L
        abOverlay.invalidate()
        btnAb.isSelected = false
    }

    /**
     * 同目录导航按钮的可用性：
     * - 当前音频无法枚举同目录（未授权目录 / 权限不足 / 文件被删）→ 两个按钮均禁用；
     * - 只有一个可播放文件 / 已在首个或最后一个 → 对应方向禁用。
     */
    private fun updateNavButtons() {
        val entries = if (!isBusy && audioUri != null) listSiblingAudio() else null
        val names = entries?.map { it.second }
        val index = names?.let { indexOfAudio(it, sourceName) }
        btnPrevAudio.isEnabled = !isBusy && index != null && index > 0
        btnNextAudio.isEnabled = !isBusy && index != null && index < (names?.size ?: 0) - 1
    }

    /**
     * 列出当前音频所在目录内应用支持的音频文件（仅 MP3），
     * 按名称不区分大小写排序。不跨目录；无法枚举（未授权目录 / 权限不足 /
     * 文件不存在）时返回 null，由调用方禁用导航或提示。
     */
    private fun listSiblingAudio(): List<Pair<Uri, String>>? {
        val uri = audioUri ?: return null
        return try {
            if (uri.scheme == "file") {
                val file = uri.path?.let { File(it) } ?: return null
                val parent = file.parentFile ?: return null
                parent.listFiles()
                    ?.filter { isSupportedAudioName(it.name) }
                    ?.map { Uri.fromFile(it) to it.name }
                    ?.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second })
                    ?.takeIf { it.isNotEmpty() }
                    ?: return null
            } else {
                val authority = uri.authority ?: return null
                val documentId = DocumentsContract.getDocumentId(uri)
                val parentId = documentId.substringBeforeLast('/')
                if (parentId.isEmpty()) return null
                val tree = findAuthorizedTree(parentId)
                val childrenUri = if (tree != null) {
                    DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
                } else {
                    DocumentsContract.buildChildDocumentsUri(authority, parentId)
                }
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                )
                val entries = mutableListOf<Pair<Uri, String>>()
                contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        if (!isSupportedAudioName(name)) continue
                        val childUri = if (tree != null) {
                            DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        } else {
                            DocumentsContract.buildDocumentUri(authority, id)
                        }
                        entries.add(childUri to name)
                    }
                }
                if (entries.isEmpty()) return null
                entries.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second })
                entries
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 在当前音频所在目录内切换音频（不跨目录）。
     * 无论切换前处于播放还是暂停，切换后统一重置为：
     * - 无音频处于播放状态（载入后暂停，不自动播放）；
     * - 播放按钮文本显示「播放」（syncPlayButton 依据 isPlaying 推导）；
     * - 原音频的按钮选中态取消（activeTabs / AB 循环在 applyLesson / resetAbLoop 中复位）；
     * - 播放速度恢复 1.0×（新播放器载入时自动应用）。
     */
    private fun navigateSiblingAudio(delta: Int) {
        if (isBusy || audioUri == null) return
        val entries = listSiblingAudio()
            ?: run {
                Toast.makeText(this, R.string.status_audio_nav_failed, Toast.LENGTH_SHORT).show()
                return
            }
        val index = indexOfAudio(entries.map { it.second }, sourceName)
        if (index < 0) {
            Toast.makeText(this, R.string.status_audio_nav_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val targetIndex = index + delta
        if (targetIndex !in entries.indices) return
        // 切换音频统一重置：播放速度恢复 1.0× 并持久化，新播放器载入时自动应用
        playbackSpeed = 1.0
        prefs.edit().putFloat(KEY_PLAYBACK_SPEED, 1.0f).apply()
        val (targetUri, _) = entries[targetIndex]
        // 切换音频只更换内容并保持暂停态，不自动播放
        loadFromUri(
            targetUri,
            onError = {
                Toast.makeText(this, R.string.status_audio_nav_failed, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun startTicker() {
        uiHandler.removeCallbacks(ticker)
        uiHandler.post(ticker)
    }

    private fun buildSubtitleMaterials(paragraphs: List<SubtitleParagraph>): List<ParagraphMaterial> {
        return paragraphs.map { paragraph ->
            ParagraphMaterial(
                original = paragraph.text,
                translation = "",
                keywords = emptyList(),
                startMs = paragraph.startMs,
                endMs = paragraph.endMs
            )
        }
    }

    private fun togglePlay() {
        val activePlayer = player ?: return
        if (activePlayer.isPlaying) {
            activePlayer.pause()
            stopPlaybackService()
        } else {
            if (abLoopEnabled) {
                val position = activePlayer.currentPosition.toLong()
                if (position < abStartMs || position >= abEndMs) {
                    activePlayer.seekTo(abStartMs.toInt())
                }
            } else if (activePlayer.currentPosition.toLong() >= durationMs - 100L) {
                activePlayer.seekTo(0)
            }
            activePlayer.start()
            // start 之后补应用倍速（载入时未下发，避免隐式自动播放）
            applyPlaybackSpeed(force = true)
            startPlaybackService()
        }
        syncPlayButton()
        updateTime()
    }

    /**
     * 切换 AB 循环状态。
     * 进入选中态：暂停播放、确保原文可见、以当前段落起止为 A/B 点并绘制水平线。
     * 退出选中态：清除水平线并停止 AB 循环，恢复正常播放。
     */
    private fun toggleAbLoop() {
        if (audioFile == null || !hasSubtitle()) return
        if (!abLoopEnabled) {
            if (player?.isPlaying == true) {
                player?.pause()
                stopPlaybackService()
                btnPlay.text = getString(R.string.play)
            }
            if (activeTabs.isEmpty()) {
                activeTabs.clear()
                activeTabs.add(MaterialTab.ORIGINAL)
            }
            val index = currentParagraph.coerceIn(0, subtitleParagraphs.lastIndex)
            abLoopEnabled = true
            abStartParagraph = index
            abEndParagraph = index
            abStartMs = subtitleParagraphs.getOrNull(index)?.startMs ?: 0L
            abEndMs = subtitleParagraphs.getOrNull(index)?.endMs ?: durationMs
            updateTabs()
            updateSourceCardVisibility()
            renderContent()
            abOverlay.active = true
            abOverlay.aIndex = abStartParagraph
            abOverlay.bIndex = abEndParagraph
            abOverlay.aTimeMs = abStartMs
            abOverlay.bTimeMs = abEndMs
            abOverlay.invalidate()
            btnAb.isSelected = true
            player?.seekTo(abStartMs.toInt())
            updateTime()
            Toast.makeText(this, R.string.status_ab_on, Toast.LENGTH_SHORT).show()
        } else {
            abLoopEnabled = false
            abOverlay.active = false
            abOverlay.aIndex = -1
            abOverlay.bIndex = -1
            abOverlay.aTimeMs = -1L
            abOverlay.bTimeMs = -1L
            abOverlay.invalidate()
            btnAb.isSelected = false
            Toast.makeText(this, R.string.status_ab_off, Toast.LENGTH_SHORT).show()
        }
    }

    private fun onAbRangeAdjusted(aIndex: Int, bIndex: Int) {
        if (!abLoopEnabled) return
        abStartParagraph = aIndex
        abEndParagraph = bIndex
        abStartMs = subtitleParagraphs.getOrNull(aIndex)?.startMs ?: abStartMs
        abEndMs = subtitleParagraphs.getOrNull(bIndex)?.endMs ?: abEndMs
        if (abEndMs <= abStartMs) {
            abEndMs = abStartMs + 200L
        }
        abOverlay.aTimeMs = abStartMs
        abOverlay.bTimeMs = abEndMs
        abOverlay.invalidate()
    }

    private fun seekRelative(deltaMs: Int) {
        val activePlayer = player ?: return
        val target = (activePlayer.currentPosition + deltaMs).toLong()
            .coerceIn(0L, durationMs)
        activePlayer.seekTo(target.toInt())
        seekBar.progress = target.toInt()
        updateTime()
        if (hasSubtitle()) {
            syncCaption(target)
        }
    }

    private fun toggleTab(tab: MaterialTab) {
        if (audioFile == null || !hasSubtitle()) return
        // 防御：对照视图依赖翻译字幕，未加载时不响应（按钮同时置灰）
        if (tab == MaterialTab.COMPARE && !hasTranslationSubtitle()) return
        val selected = if (activeTabs.contains(tab)) {
            activeTabs.remove(tab)
            false
        } else {
            activeTabs.clear()
            activeTabs.add(tab)
            true
        }
        if (selected) {
            currentParagraph = paragraphIndexAt(player?.currentPosition?.toLong() ?: 0L)
        }
        refreshUi()
    }

    private fun hasActiveCaption(): Boolean {
        return activeTabs.isNotEmpty()
    }

    private fun hasSubtitle(): Boolean {
        return subtitleParagraphs.isNotEmpty()
    }

    private fun hasTranslationSubtitle(): Boolean {
        return translationParagraphs.isNotEmpty()
    }

    private fun paragraphIndexAt(position: Long): Int {
        if (subtitleParagraphs.isEmpty()) return 0
        for (index in subtitleParagraphs.indices) {
            if (position < subtitleParagraphs[index].endMs) return index
        }
        return subtitleParagraphs.lastIndex
    }

    private fun syncCaption(position: Long) {
        if (!hasSubtitle()) return
        val index = paragraphIndexAt(position)
        if (index != currentParagraph) {
            currentParagraph = index
            if (hasActiveCaption()) {
                renderContent()
            }
        }
    }

    private fun refreshUi() {
        updateControls()
        updateSpeedDisplay()
        updateTabs()
        updateSourceCardVisibility()
        renderContent()
        updateTime()
    }

    private fun updateControls() {
        val hasAudio = audioFile != null
        val hasPlayer = player != null
        val learning = !isBusy && hasAudio && hasSubtitle()

        btnOpen.isEnabled = !isBusy
        btnSubtitle.isEnabled = !isBusy && hasAudio
        btnSubtitleTranslation.isEnabled = !isBusy && hasAudio
        btnPlay.isEnabled = !isBusy && hasPlayer
        btnBack.isEnabled = !isBusy && hasPlayer
        btnForward.isEnabled = !isBusy && hasPlayer
        seekBar.isEnabled = !isBusy && hasPlayer

        // 「原文」需要已加载原文字幕；「对照」需要原文与翻译字幕都已加载
        btnOriginal.isEnabled = learning

        btnCompare.isEnabled = learning && hasTranslationSubtitle()

        btnAb.isEnabled = !isBusy && hasPlayer && hasSubtitle()

        btnSpeedPlus.isEnabled = !isBusy && hasPlayer
        btnSpeedMinus.isEnabled = !isBusy && hasPlayer
        updateNavButtons()

        progressBar.visibility = if (isBusy) View.VISIBLE else View.GONE
    }

    private fun updateTabs() {
        btnOriginal.isSelected = activeTabs.contains(MaterialTab.ORIGINAL)
        btnCompare.isSelected = activeTabs.contains(MaterialTab.COMPARE)
    }

    /**
     * 焦点模式：选中「原文 / 对照」时隐藏音频与字幕选择区域，
     * 把空间让给字幕阅读；两者均未选中时恢复显示。
     */
    private fun updateSourceCardVisibility() {
        llSourceCard.visibility = if (hasActiveCaption()) View.GONE else View.VISIBLE
    }

    private fun renderContent() {
        tvContent.visibility = View.VISIBLE

        if (audioFile == null) {
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.status_ready)
            abOverlay.setBlockRanges(emptyList())
            abOverlay.anchorVisible = false
            svContent.scrollTo(0, 0)
            return
        }

        if (!hasSubtitle()) {
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.text_no_subtitle)
            abOverlay.setBlockRanges(emptyList())
            abOverlay.anchorVisible = false
            svContent.scrollTo(0, 0)
            return
        }

        if (activeTabs.isEmpty()) {
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.blind_mode)
            abOverlay.setBlockRanges(emptyList())
            abOverlay.anchorVisible = false
            svContent.scrollTo(0, 0)
            return
        }

        tvContent.setTextColor(getColor(R.color.text_primary))
        tvContent.text = buildCaptionSpanned()
        abOverlay.setBlockRanges(captionBlockRanges)
        abOverlay.anchorVisible = true
        abOverlay.invalidate()
        // 字幕文本更新后，TextView 的 layout 要到下一帧布局阶段才会重建；
        // 若在布局完成前绘制 AB 线，lineTopFor 会拿到旧 layout 而画不出线。
        // 因此在布局完成后再重绘一次 overlay，确保 A/B 线可靠出现。
        tvContent.post {
            scrollToCurrentLine()
            abOverlay.invalidate()
        }
    }

    private fun buildCaptionSpanned(): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        val normalColor = getColor(R.color.text_secondary)
        val highlightColor = getColor(R.color.text_primary)
        val highlightBackground = getColor(R.color.primary_soft)
        val index = currentParagraph
        val ranges = ArrayList<IntRange>(materials.size)

        for (i in materials.indices) {
            val start = builder.length
            if (i == index) {
                currentLineOffset = start
            }
            val block = buildMaterialBlock(materials[i], i)
            if (block.isBlank()) {
                ranges.add(IntRange(start, start - 1))
                continue
            }

            builder.append(block)
            val end = builder.length
            ranges.add(IntRange(start, end - 1))
            if (i == index) {
                builder.setSpan(
                    ForegroundColorSpan(highlightColor),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                builder.setSpan(

                    BackgroundColorSpan(highlightBackground),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            } else {
                builder.setSpan(
                    ForegroundColorSpan(normalColor),
                    start,
                    end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            builder.append("\n\n")
        }
        captionBlockRanges = ranges
        return builder
    }

    private fun buildMaterialBlock(material: ParagraphMaterial, index: Int): String {
        return when {
            activeTabs.contains(MaterialTab.COMPARE) -> {
                val original = material.original
                    .ifBlank { subtitleParagraphs.getOrNull(index)?.text.orEmpty() }
                val translation = material.translation
                    .ifBlank { translationParagraphs.getOrNull(index)?.text.orEmpty() }
                buildString {
                    if (original.isNotBlank()) append(original)
                    if (translation.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(translation)
                    }
                }
            }


            else -> {
                material.original
                    .ifBlank { subtitleParagraphs.getOrNull(index)?.text.orEmpty() }
            }
        }
    }

    /**
     * 滑动字幕联动播放进度：把当前滚动位置换算为时间并 seek。
     * 拖动过程中节流（SUBTITLE_SCROLL_SEEK_INTERVAL_MS），松手稳定后做一次精确终值 seek。
     */
    private fun seekFromSubtitleScroll(scrollY: Int, throttle: Boolean) {
        val activePlayer = player ?: return
        if (throttle) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastScrollSeekAt < SUBTITLE_SCROLL_SEEK_INTERVAL_MS) return
            lastScrollSeekAt = now
        }
        val target = timeForScrollY(scrollY).coerceIn(0L, durationMs)
        activePlayer.seekTo(target.toInt())
        seekBar.progress = target.coerceIn(0L, seekBar.max.toLong()).toInt()
        updateTime()
        if (hasSubtitle()) {
            // 段落变化时刷新高亮；用户拖动中 scrollToCurrentLine 会被抑制，不会抢滚动
            syncCaption(target)
        }
    }

    /**
     * 将字幕滚动位置换算为播放时间：
     * 视口上方 1/3 基准线所在的内容位置，落在哪两个段落起始行之间，
     * 就按行距比例在两段的时间戳之间线性插值；首尾按边界值收敛。
     */
    private fun timeForScrollY(scrollY: Int): Long {
        val layout = tvContent.layout
            ?: return player?.currentPosition?.toLong() ?: 0L
        if (subtitleParagraphs.isEmpty()) return 0L
        if (captionBlockRanges.size != subtitleParagraphs.size) return 0L
        val anchor = scrollY + svContent.height / 3

        fun topAt(index: Int): Int {
            val range = captionBlockRanges[index]
            val offset = range.first.coerceIn(0, layout.text.length)
            val line = layout.getLineForOffset(offset)
            // totalPaddingTop 是 1/3 定位预留的顶部留白，内容坐标需计入
            return tvContent.top + tvContent.totalPaddingTop + layout.getLineTop(line)
        }

        val lastIdx = subtitleParagraphs.lastIndex
        if (anchor <= topAt(0)) {
            return subtitleParagraphs.first().startMs.coerceAtLeast(0L)
        }
        if (anchor >= topAt(lastIdx)) {
            // 末段起始行之后：按末段时长比例外推，封顶到音频总时长
            val lastTop = topAt(lastIdx)
            val prevTop = topAt((lastIdx - 1).coerceAtLeast(0))
            val lastStart = subtitleParagraphs[lastIdx].startMs
            val lastEnd = subtitleParagraphs[lastIdx].endMs
            if (lastTop > prevTop && lastEnd > lastStart) {
                val ratio = ((anchor - lastTop).toFloat() / (lastTop - prevTop))
                    .coerceIn(0f, 1f)
                return (lastStart + ratio * (lastEnd - lastStart))
                    .toLong()
                    .coerceAtMost(durationMs)
            }
            return lastStart
        }
        for (i in 0 until lastIdx) {
            val t0 = topAt(i)
            val t1 = topAt(i + 1)
            if (anchor >= t0 && anchor < t1) {
                if (t1 <= t0) return subtitleParagraphs[i].startMs
                val ratio = (anchor - t0).toFloat() / (t1 - t0)
                val start = subtitleParagraphs[i].startMs
                val nextStart = subtitleParagraphs[i + 1].startMs
                return (start + ratio * (nextStart - start)).toLong()
            }
        }
        return subtitleParagraphs[lastIdx].startMs
    }

    private fun scrollToCurrentLine() {
        // 用户正在拖动字幕时不抢滚动，由松手后的 subtitleScrollEnd 统一对齐
        if (userScrollingSubtitle) return
        val layout = tvContent.layout ?: return
        if (tvContent.text.isEmpty()) {
            svContent.scrollTo(0, 0)
            return
        }
        val offset = currentLineOffset.coerceIn(0, tvContent.text.length)
        val line = layout.getLineForOffset(offset)
        val lineTop = layout.getLineTop(line)
        // totalPaddingTop 是为 1/3 定位预留的顶部留白，滚动目标必须把它计入
        val target = tvContent.totalPaddingTop + lineTop - (svContent.height / 3)
        svContent.smoothScrollTo(0, target.coerceAtLeast(0))
    }

    private fun updateTime() {
        val current = player?.currentPosition?.toLong() ?: 0L
        tvTime.text = getString(
            R.string.time_format,
            formatTime(current),
            formatTime(durationMs)
        )
    }

    private fun startPlaybackService() {
        if (playbackServiceActive) return
        playbackServiceActive = true
        try {
            val intent = Intent(this, PlaybackService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
            playbackServiceActive = false
        }
    }

    private fun stopPlaybackService() {
        if (!playbackServiceActive) return
        playbackServiceActive = false
        try {
            stopService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) {
        }
    }

    /** 停止上一个 Activity 实例遗留的播放（进程存活、应用被关闭后重开的兜底）。 */
    private fun stopStalePlayback() {
        val stale = StalePlayerHolder.player
        StalePlayerHolder.player = null
        if (stale == null) return
        try {
            stale.pause()
        } catch (_: Exception) {
        }
        try {
            stale.release()
        } catch (_: Exception) {
        }
    }

    private fun setBusy(busy: Boolean) {
        isBusy = busy
        updateControls()
    }

private fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0)
        val millis = safe % 1000
        val totalSeconds = safe / 1000
        val seconds = totalSeconds % 60
        val minutes = totalSeconds / 60
        return String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(R.string.about_message)
            .setPositiveButton(R.string.about_ok, null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(subtitleScrollEnd)
        // 关闭应用即停止播放：播放器移交静态持有（进程因后台服务存活时，
        // 由下次 onCreate 的 stopStalePlayback 兜底停止），并停掉播放服务。
        StalePlayerHolder.player = player
        player = null
        stopPlaybackService()
    }
}

/** 跨实例持有关闭应用时的遗留播放器，供下一次启动清理。 */
private object StalePlayerHolder {
    @Volatile
    var player: MediaPlayer? = null
}
