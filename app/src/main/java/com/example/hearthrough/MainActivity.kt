package com.example.hearthrough

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager

import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan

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
        const val ORIGINAL_SUBTITLE_SUFFIX = ".lrc"
        const val TRANSLATION_SUBTITLE_SUFFIX = ".zh-CN.lrc"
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
        bindViews()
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
    }

    private fun setupListeners() {
        btnOpen.setOnClickListener { pickFile() }
        btnSubtitle.setOnClickListener { pickOriginalSubtitle(auto = false) }
        btnSubtitleTranslation.setOnClickListener { pickTranslationSubtitle() }
        btnPlay.setOnClickListener { togglePlay() }
        btnBack.setOnClickListener { seekRelative(-5000) }
        btnForward.setOnClickListener { seekRelative(5000) }
        btnAb.setOnClickListener { toggleAbLoop() }
        abOverlay.onRangeAdjusted = { a, b -> onAbRangeAdjusted(a, b) }
        svContent.setOnScrollChangeListener { _, _, _, _, _ -> abOverlay.invalidate() }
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

    private fun loadFromUri(uri: Uri) {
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
                val sibling = findSiblingSubtitle(uri, loadedName, ORIGINAL_SUBTITLE_SUFFIX)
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
                // 未匹配到时不再弹出文件选择对话框，用户可通过「原文」按钮手动选择。
                if (foundRaw == null) {
                    showMissingSubtitleDialog()
                }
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

    private fun findSiblingSubtitle(
        uri: Uri,
        audioName: String,
        suffix: String
    ): Pair<Uri, String>? {
        val base = baseName(audioName)
        if (base.isBlank()) return null
        val targetName = base + suffix
        try {
            if (uri.scheme == "file") {
                val file = uri.path?.let { File(it) } ?: return null
                val sibling = file.parentFile?.listFiles()?.firstOrNull {
                    it.isFile && it.name.equals(targetName, ignoreCase = true)
                } ?: return null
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
            var foundId: String? = null
            var foundName: String? = null
            contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    if (name.equals(targetName, ignoreCase = true)) {
                        foundId = id
                        foundName = name
                        break
                    }
                }
            }
            val id = foundId ?: return null
            val name = foundName ?: return null
            return if (tree != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, id) to name
            } else {
                DocumentsContract.buildDocumentUri(authority, id) to name
            }
        } catch (_: Exception) {
            return null
        }
    }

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
            }
            player = newPlayer
            durationMs = newPlayer.duration.toLong().coerceAtLeast(0L)
            if (durationMs <= 0L) {
                throw IOException("无法读取音频时长")
            }
            seekBar.max = durationMs.coerceAtLeast(1L).toInt()
            seekBar.progress = 0
            btnPlay.text = getString(R.string.play)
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
            btnPlay.text = getString(R.string.play)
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
            startPlaybackService()
            btnPlay.text = getString(R.string.pause)
        }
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

        btnOriginal.isEnabled = learning

        btnCompare.isEnabled = learning

        btnAb.isEnabled = !isBusy && hasPlayer && hasSubtitle()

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
            svContent.scrollTo(0, 0)
            return
        }

        if (!hasSubtitle()) {
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.text_no_subtitle)
            abOverlay.setBlockRanges(emptyList())
            svContent.scrollTo(0, 0)
            return
        }

        if (activeTabs.isEmpty()) {
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.blind_mode)
            abOverlay.setBlockRanges(emptyList())
            svContent.scrollTo(0, 0)
            return
        }

        tvContent.setTextColor(getColor(R.color.text_primary))
        tvContent.text = buildCaptionSpanned()
        abOverlay.setBlockRanges(captionBlockRanges)
        abOverlay.invalidate()
        tvContent.post { scrollToCurrentLine() }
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

    private fun scrollToCurrentLine() {
        val layout = tvContent.layout ?: return
        if (tvContent.text.isEmpty()) {
            svContent.scrollTo(0, 0)
            return
        }
        val offset = currentLineOffset.coerceIn(0, tvContent.text.length)
        val line = layout.getLineForOffset(offset)
        val lineTop = layout.getLineTop(line)
        val target = lineTop - (svContent.height / 3)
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
        releasePlayer()
    }
}