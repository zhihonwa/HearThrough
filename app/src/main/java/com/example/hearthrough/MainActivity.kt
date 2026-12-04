package com.example.hearthrough

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private companion object {
        const val REQ_OPEN = 1001
        const val REQ_SUBTITLE = 1002
        const val REQ_TREE = 1003
        const val REQ_SAVE_TREE = 1004
        const val REQ_TRANSLATION_SUBTITLE = 1005
        const val REQ_NOTIFICATION = 1006
        const val CACHE_DIR = "hearthrough"
        const val PREFS = "hearthrough"
        const val KEY_LAST_NAME = "last_name"
        const val KEY_LAST_URI = "last_uri"
        const val KEY_LAST_SUBTITLE_NAME = "last_subtitle_name"
        const val KEY_LAST_SUBTITLE_URI = "last_subtitle_uri"
        const val KEY_LAST_TRANSLATION_SUBTITLE_NAME = "last_translation_subtitle_name"
        const val KEY_LAST_TRANSLATION_SUBTITLE_URI = "last_translation_subtitle_uri"
        const val KEY_CUSTOM_SUBTITLE_NAME = "custom_subtitle_name"
        const val KEY_CUSTOM_SUBTITLE_TARGET = "custom_subtitle_target"
        const val KEY_STORAGE_PROMPTED = "storage_prompted"
        const val KEY_NOTIFICATION_PROMPTED = "notification_prompted"
        const val KEY_TREE_URIS = "tree_uris"
        const val CACHE_SUBTITLE = "lesson_subtitle.srt"
        const val CACHE_SUBTITLE_TRANSLATION = "lesson_subtitle_translation.srt"
        val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sub", "txt")
    }

    private enum class MaterialTab {
        ORIGINAL,
        TRANSLATION,
        COMPARE
    }

    private lateinit var prefs: SharedPreferences

    private lateinit var btnOpen: Button
    private lateinit var btnSubtitle: Button
    private lateinit var btnSubtitleTranslation: Button
    private lateinit var btnPlay: Button
    private lateinit var btnBack: Button
    private lateinit var btnForward: Button
    private lateinit var btnPrevParagraph: Button
    private lateinit var btnNextParagraph: Button
    private lateinit var btnOriginal: Button
    private lateinit var btnTranslation: Button
    private lateinit var btnCompare: Button
    private lateinit var rgMode: RadioGroup
    private lateinit var rbParagraph: RadioButton
    private lateinit var rbWhole: RadioButton
    private lateinit var tvFile: TextView
    private lateinit var tvAbout: TextView
    private lateinit var etSubtitle: EditText
    private lateinit var etSubtitleTranslation: EditText
    private lateinit var tvParagraph: TextView
    private lateinit var tvTime: TextView
    private lateinit var tvContent: TextView
    private lateinit var svContent: ScrollView
    private lateinit var tvStatus: TextView
    private lateinit var btnLoop: TextView
    private lateinit var btnEdit: TextView
    private lateinit var llSourceCard: LinearLayout
    private lateinit var llParagraphNav: LinearLayout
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
    private var autoSubtitlePrompt = false
    private var suppressModeCallback = false
    private var durationMs = 0L
    private var paragraphCount = 0
    private var currentParagraph = 0
    private val activeTabs = mutableSetOf<MaterialTab>()
    private var focusMode = false
    private var isParagraphMode = true
    private var loopSegment = true
    private var wholeDone = false
    private var isBusy = false
    private var userSeeking = false
    private val completed = mutableSetOf<Int>()
    private val materials = mutableListOf<ParagraphMaterial>()
    private var subtitleFromScratch = false
    private var subtitleUri: Uri? = null
    private var translationSubtitleUri: Uri? = null
    private var savedSubtitleFile: File? = null
    private var savedSubtitleUri: Uri? = null
    private var pendingSaveTree: Uri? = null
    private var pendingSaveName = ""
    private var pendingSaveSubtitle = false
    private var pendingSaveTranslation = false
    private var editCreateSavedCallback: (() -> Unit)? = null
    private var editCreateDismissedCallback: (() -> Unit)? = null
    private var playbackServiceActive = false

    private val ticker = object : Runnable {
        override fun run() {
            val activePlayer = player ?: return
            if (!userSeeking && activePlayer.isPlaying) {
                val position = activePlayer.currentPosition.toLong()
                if (isParagraphMode && position >= segmentEndMs() - 60L) {
                    if (loopSegment) {
                        activePlayer.seekTo(segmentStartMs().toInt())
                        seekBar.progress = segmentStartMs().toInt()
                    } else {
                        activePlayer.pause()
                        stopPlaybackService()
                        activePlayer.seekTo(segmentStartMs().toInt())
                        seekBar.progress = segmentStartMs().toInt()
                        btnPlay.text = getString(R.string.play)
                        status(getString(R.string.status_segment_end))
                    }
                } else {
                    seekBar.progress = position.coerceIn(0L, seekBar.max.toLong()).toInt()
                    if (!isParagraphMode && hasSubtitle()) {
                        syncWholeParagraph(position)
                    }
                }
                updateTime()
            }
            uiHandler.postDelayed(this, 150L)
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
        maybePromptStoragePermission()
        maybePromptNotificationPermission()
    }

    private fun bindViews() {
        btnOpen = findViewById(R.id.btnOpen)
        btnSubtitle = findViewById(R.id.btnSubtitle)
        btnSubtitleTranslation = findViewById(R.id.btnSubtitleTranslation)
        btnPlay = findViewById(R.id.btnPlay)
        btnBack = findViewById(R.id.btnBack)
        btnForward = findViewById(R.id.btnForward)
        btnPrevParagraph = findViewById(R.id.btnPrevParagraph)
        btnNextParagraph = findViewById(R.id.btnNextParagraph)
        btnOriginal = findViewById(R.id.btnOriginal)
        btnTranslation = findViewById(R.id.btnTranslation)
        btnCompare = findViewById(R.id.btnCompare)
        rgMode = findViewById(R.id.rgMode)
        rbParagraph = findViewById(R.id.rbParagraph)
        rbWhole = findViewById(R.id.rbWhole)
        tvFile = findViewById(R.id.tvFile)
        tvAbout = findViewById(R.id.tvAbout)
        etSubtitle = findViewById(R.id.etSubtitle)
        etSubtitleTranslation = findViewById(R.id.etSubtitleTranslation)
        tvParagraph = findViewById(R.id.tvParagraph)
        tvTime = findViewById(R.id.tvTime)
        tvContent = findViewById(R.id.tvContent)
        svContent = findViewById(R.id.svContent)
        tvStatus = findViewById(R.id.tvStatus)
        btnLoop = findViewById(R.id.btnLoop)
        btnEdit = findViewById(R.id.btnEdit)
        llSourceCard = findViewById(R.id.llSourceCard)
        llParagraphNav = findViewById(R.id.llParagraphNav)
        seekBar = findViewById(R.id.seekBar)
        progressBar = findViewById(R.id.progressBar)
    }

    private fun setupListeners() {
        btnOpen.setOnClickListener { pickFile() }
        btnSubtitle.setOnClickListener { pickOriginalSubtitle(auto = false) }
        btnSubtitleTranslation.setOnClickListener { pickTranslationSubtitle() }
        btnPlay.setOnClickListener { togglePlay() }
        btnBack.setOnClickListener { seekRelative(-5000) }
        btnForward.setOnClickListener { seekRelative(5000) }
        btnPrevParagraph.setOnClickListener { moveParagraph(-1) }
        btnNextParagraph.setOnClickListener { moveParagraph(1) }
        btnOriginal.setOnClickListener { toggleTab(MaterialTab.ORIGINAL) }
        btnTranslation.setOnClickListener { toggleTab(MaterialTab.TRANSLATION) }
        btnCompare.setOnClickListener { toggleTab(MaterialTab.COMPARE) }
        btnEdit.setOnClickListener { showEditMaterial() }
        btnLoop.setOnClickListener { toggleLoop() }
        tvAbout.setOnClickListener { showAbout() }

        rgMode.setOnCheckedChangeListener { _, checkedId ->
            if (suppressModeCallback) return@setOnCheckedChangeListener
            setMode(checkedId == R.id.rbParagraph)
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (isParagraphMode && paragraphCount > 0) {
                    val index = paragraphIndexAt(progress.toLong())
                    if (index != currentParagraph) {
                        currentParagraph = index
                        renderContent()
                        updateTabs()
                        updateControls()
                        updateNav()
                        status(getString(R.string.status_seek_paragraph, index + 1))
                    }
                } else if (!isParagraphMode && hasSubtitle()) {
                    syncWholeParagraph(progress.toLong())
                }
                player?.seekTo(progress)
                tvTime.text = getString(
                    R.string.time_format,
                    formatTime(progress.toLong()),
                    formatTime(displayEndMs())
                )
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
        if (audioFile == null) {
            status(getString(R.string.status_choose_audio_first))
            return
        }
        autoSubtitlePrompt = auto
        startActivityForResult(subtitlePickerIntent(), REQ_SUBTITLE)
    }

    private fun pickTranslationSubtitle() {
        if (audioFile == null) {
            status(getString(R.string.status_choose_audio_first))
            return
        }
        startActivityForResult(subtitlePickerIntent(), REQ_TRANSLATION_SUBTITLE)
    }

    private fun subtitlePickerIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/x-subrip", "text/plain", "text/*", "application/octet-stream")
            )
        }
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
                if (resultCode != RESULT_OK) {
                    if (autoSubtitlePrompt) {
                        autoSubtitlePrompt = false
                        showMissingSubtitleDialog()
                    }
                    return
                }
                autoSubtitlePrompt = false
                val uri = data?.data ?: return
                takePersistablePermission(uri)
                loadSubtitleFromUri(uri)
            }

            REQ_TRANSLATION_SUBTITLE -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                takePersistablePermission(uri)
                loadTranslationSubtitleFromUri(uri)
            }

            REQ_TREE -> {
                if (resultCode != RESULT_OK) return
                val uri = data?.data ?: return
                if (persistTreePermission(uri)) {
                    status(getString(R.string.status_folder_authorized))
                } else {
                    status(getString(R.string.status_folder_auth_failed))
                }
            }

            REQ_SAVE_TREE -> {
                if (resultCode == RESULT_OK) {
                    val uri = data?.data
                    if (uri != null && persistTreePermission(uri)) {
                        pendingSaveTree = uri
                        status(getString(R.string.status_folder_authorized))
                    } else {
                        status(getString(R.string.status_folder_auth_failed))
                    }
                }
                if (pendingSaveSubtitle) {
                    pendingSaveSubtitle = false
                    showSaveSubtitleDialog(translation = false)
                } else if (pendingSaveTranslation) {
                    pendingSaveTranslation = false
                    showSaveSubtitleDialog(translation = true)
                }
            }
        }
    }

    private fun maybePromptStoragePermission() {
        if (prefs.getBoolean(KEY_STORAGE_PROMPTED, false)) return
        if (!prefs.getStringSet(KEY_TREE_URIS, emptySet()).isNullOrEmpty()) return
        prefs.edit().putBoolean(KEY_STORAGE_PROMPTED, true).apply()
        showStoragePermissionDialog()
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
            .setNegativeButton(R.string.storage_permission_later, null)
            .show()
    }

    private fun showStoragePermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.storage_permission_title)
            .setMessage(R.string.storage_permission_message)
            .setPositiveButton(R.string.storage_permission_grant) { _, _ -> requestFolderAccess() }
            .setNegativeButton(R.string.storage_permission_later, null)
            .show()
    }

    private fun requestFolderAccess() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            startActivityForResult(intent, REQ_TREE)
        } catch (_: Exception) {
            status(getString(R.string.status_folder_auth_failed))
        }
    }

    private fun persistTreePermission(uri: Uri): Boolean {
        var granted = false
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            granted = true
        } catch (_: Exception) {
        }
        if (!granted) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                return false
            }
        }
        val canWrite = contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isWritePermission
        }
        if (!canWrite) return false
        val uris = prefs.getStringSet(KEY_TREE_URIS, emptySet())
            ?.toMutableSet() ?: mutableSetOf()
        uris.add(uri.toString())
        prefs.edit().putStringSet(KEY_TREE_URIS, uris).apply()
        return true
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
        status(getString(R.string.status_processing))

        Thread {
            var error: String? = null
            var loadedName = "audio.mp3"
            var loadedFile: File? = null
            var foundRaw: String? = null
            var foundName: String? = null
            var foundUri: Uri? = null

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
            } catch (e: Exception) {
                error = e.message ?: "无法读取文件"
            }

            runOnUiThread {
                setBusy(false)
                if (error != null) {
                    status(getString(R.string.status_open_failed, error))
                } else {
                    applyLesson(
                        loadedFile!!,
                        loadedName,
                        uri,
                        restoring = false,
                        subtitleText = foundRaw,
                        subtitleFileName = foundName,
                        subtitleUri = foundUri
                    )
                    if (foundRaw == null) {
                        pickOriginalSubtitle(auto = true)
                    }
                }
            }
        }.start()
    }

    private fun loadSubtitleFromUri(uri: Uri) {
        setBusy(true)
        status(getString(R.string.status_subtitle_processing))

        Thread {
            var error: String? = null
            var loadedName = "subtitle.srt"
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
                    status(getString(R.string.status_subtitle_failed, error ?: "未知错误"))
                    showSubtitleInvalidDialog()
                    return@runOnUiThread
                }
                if (applySubtitleInternal(text, loadedName, persist = true, uri = uri)) {
                    subtitleFromScratch = false
                    clearSavedSubtitleTarget()
                    prefs.edit()
                        .remove(KEY_CUSTOM_SUBTITLE_NAME)
                        .remove(KEY_CUSTOM_SUBTITLE_TARGET)
                        .apply()
                    status(
                        getString(
                            R.string.status_subtitle_loaded,
                            loadedName,
                            paragraphCount
                        )
                    )
                    refreshUi()
                } else {
                    status(getString(R.string.subtitle_invalid))
                    showSubtitleInvalidDialog()
                }
            }
        }.start()
    }

    private fun loadTranslationSubtitleFromUri(uri: Uri) {
        setBusy(true)
        status(getString(R.string.status_subtitle_processing))

        Thread {
            var error: String? = null
            var loadedName = "translation.srt"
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
                    status(getString(R.string.status_subtitle_failed, error ?: "未知错误"))
                    showSubtitleInvalidDialog()
                    return@runOnUiThread
                }
                if (applyTranslationSubtitleInternal(text, loadedName, persist = true, uri = uri)) {
                    status(
                        getString(
                            R.string.status_translation_subtitle_loaded,
                            loadedName,
                            translationParagraphs.size
                        )
                    )
                    refreshUi()
                } else {
                    status(getString(R.string.subtitle_invalid))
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

    private fun findSiblingSubtitle(uri: Uri, audioName: String): Pair<Uri, String>? {
        val base = baseName(audioName)
        if (base.isBlank()) return null
        try {
            if (uri.scheme == "file") {
                val file = uri.path?.let { File(it) } ?: return null
                val sibling = file.parentFile?.listFiles()?.filter {
                    it.isFile && extensionOf(it.name) in SUBTITLE_EXTENSIONS &&
                        subtitleScore(it.name, base) >= 0
                }?.maxByOrNull {
                    subtitleScore(it.name, base) * 10 + if (extensionOf(it.name) == "srt") 1 else 0
                }
                return sibling?.let { Uri.fromFile(it) to it.name }
            }

            val authority = uri.authority ?: return null
            val documentId = DocumentsContract.getDocumentId(uri)
            val parentId = documentId.substringBeforeLast('/', "")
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
            var bestId: String? = null
            var bestName: String? = null
            var bestScore = -1
            contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    if (name.equals(audioName, ignoreCase = true)) continue
                    val extension = extensionOf(name)
                    if (extension !in SUBTITLE_EXTENSIONS) continue
                    val score = subtitleScore(name, base)
                    if (score < 0) continue
                    val weighted = score * 10 + if (extension == "srt") 1 else 0
                    if (weighted > bestScore) {
                        bestScore = weighted
                        bestId = id
                        bestName = name
                    }
                }
            }
            val id = bestId ?: return null
            val name = bestName ?: return null
            return if (tree != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, id) to name
            } else {
                DocumentsContract.buildDocumentUri(authority, id) to name
            }
        } catch (_: Exception) {
            return null
        }
    }

    private fun subtitleScore(name: String, audioBase: String): Int {
        val candidateBase = baseName(name)
        return if (candidateBase.equals(audioBase, ignoreCase = true)) 10_000 else -1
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

    private fun extensionOf(name: String): String {
        return name.substringAfterLast('.', "").lowercase(Locale.US)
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
        subtitleUri: Uri? = null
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
        completed.clear()
        wholeDone = false
        activeTabs.clear()
        focusMode = false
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
                val cachedTranslationUri = prefs.getString(KEY_LAST_TRANSLATION_SUBTITLE_URI, null)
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
        } else {
            clearTranslationSubtitle()
        }

        if (restoring) {
            val customName = prefs.getString(KEY_CUSTOM_SUBTITLE_NAME, null)
            subtitleFromScratch = loadedSubtitle &&
                customName != null &&
                customName == subtitleName
            if (subtitleFromScratch) {
                restoreSavedSubtitleTarget()
            } else {
                clearSavedSubtitleTarget()
            }
        } else {
            subtitleFromScratch = false
            clearSavedSubtitleTarget()
            prefs.edit()
                .remove(KEY_CUSTOM_SUBTITLE_NAME)
                .remove(KEY_CUSTOM_SUBTITLE_TARGET)
                .apply()
        }

        selectModeInternal(loadedSubtitle)
        if (loadedSubtitle && isParagraphMode) {
            val start = segmentStartMs().toInt()
            player?.seekTo(start)
            seekBar.progress = start
        }

        if (!restoring) {
            prefs.edit()
                .putString(KEY_LAST_NAME, name)
                .putString(KEY_LAST_URI, uri?.toString().orEmpty())
                .apply()
        }

        status(
            if (loadedSubtitle) {
                getString(R.string.status_loaded, paragraphCount, formatTime(durationMs))
            } else {
                getString(R.string.status_loaded_no_subtitle)
            }
        )
        refreshUi()
    }

    private fun applySubtitleInternal(
        raw: String,
        name: String,
        persist: Boolean,
        presetMaterials: List<ParagraphMaterial>? = null,
        uri: Uri? = null
    ): Boolean {
        val paragraphs = SubtitleParser.parse(raw)
        if (paragraphs.isEmpty()) return false
        val wasMissing = subtitleParagraphs.isEmpty()

        if (uri != null) {
            subtitleUri = uri
        }
        subtitleRaw = raw
        subtitleName = name
        subtitleParagraphs = paragraphs
        paragraphCount = paragraphs.size
        currentParagraph = currentParagraph.coerceIn(0, (paragraphCount - 1).coerceAtLeast(0))
        completed.clear()
        wholeDone = false
        activeTabs.clear()

        materials.clear()
        if (!presetMaterials.isNullOrEmpty()) {
            materials.addAll(presetMaterials)
        } else {
            val stored = readStoredMaterials(paragraphCount)
            materials.addAll(stored ?: buildSubtitleMaterials(paragraphs))
        }
        syncParagraphTimingsFromMaterials()
        etSubtitle.setText(name)

        if (persist) {
            cacheSubtitle(raw, name)
            prefs.edit()
                .putString(KEY_LAST_SUBTITLE_URI, subtitleUri?.toString().orEmpty())
                .apply()
        }
        if (wasMissing) {
            selectModeInternal(true)
        }
        return true
    }

    private fun clearSubtitle() {
        subtitleName = ""
        subtitleRaw = ""
        subtitleParagraphs = emptyList()
        paragraphCount = 0
        materials.clear()
        subtitleFromScratch = false
        subtitleUri = null
        clearSavedSubtitleTarget()
        etSubtitle.setText("")
        File(cacheDir, "$CACHE_DIR/$CACHE_SUBTITLE").delete()
        prefs.edit()
            .remove(KEY_LAST_SUBTITLE_NAME)
            .remove(KEY_LAST_SUBTITLE_URI)
            .remove(KEY_CUSTOM_SUBTITLE_NAME)
            .remove(KEY_CUSTOM_SUBTITLE_TARGET)
            .apply()
        clearTranslationSubtitle()
    }

    private fun clearSavedSubtitleTarget() {
        savedSubtitleFile = null
        savedSubtitleUri = null
    }

    private fun restoreSavedSubtitleTarget() {
        clearSavedSubtitleTarget()
        val target = prefs.getString(KEY_CUSTOM_SUBTITLE_TARGET, null) ?: return
        if (target.isBlank()) return
        if (target.startsWith("content://")) {
            savedSubtitleUri = Uri.parse(target)
        } else {
            savedSubtitleFile = File(target)
        }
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
            if (SubtitleParser.parse(raw).isEmpty()) null else raw to name
        } catch (_: Exception) {
            null
        }
    }

    private fun applyTranslationSubtitleInternal(
        raw: String,
        name: String,
        persist: Boolean,
        uri: Uri? = null
    ): Boolean {
        val paragraphs = SubtitleParser.parse(raw)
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
        saveMaterials()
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
            if (SubtitleParser.parse(raw).isEmpty()) null else raw to name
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
            newPlayer.setOnCompletionListener {
                btnPlay.text = getString(R.string.play)
                stopPlaybackService()
                updateTime()
                if (!isParagraphMode) {
                    status(getString(R.string.status_whole_end))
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
        } catch (e: Exception) {
            player = null
            durationMs = 0L
            status(getString(R.string.status_play_failed, e.message ?: "未知错误"))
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

    private fun buildSubtitleMaterials(paragraphs: List<SubtitleParagraph>): MutableList<ParagraphMaterial> {
        return paragraphs.mapTo(ArrayList(paragraphs.size)) { paragraph ->
            ParagraphMaterial(
                paragraph.text,
                "",
                emptyList(),
                paragraph.startMs,
                paragraph.endMs
            )
        }
    }

    private fun syncParagraphTimingsFromMaterials() {
        if (materials.size != subtitleParagraphs.size) return
        subtitleParagraphs = subtitleParagraphs.mapIndexed { index, paragraph ->
            val material = materials[index]
            if (material.startMs >= 0L && material.endMs > material.startMs) {
                paragraph.copy(startMs = material.startMs, endMs = material.endMs)
            } else {
                paragraph
            }
        }
    }

    private fun updateParagraphTiming(index: Int, startMs: Long, endMs: Long) {
        val paragraph = subtitleParagraphs.getOrNull(index) ?: return
        val updated = subtitleParagraphs.toMutableList()
        updated[index] = paragraph.copy(startMs = startMs, endMs = endMs)
        subtitleParagraphs = updated
    }

    private fun updateParagraphContent(index: Int, text: String) {
        val paragraph = subtitleParagraphs.getOrNull(index) ?: return
        val updated = subtitleParagraphs.toMutableList()
        updated[index] = paragraph.copy(text = text)
        subtitleParagraphs = updated
    }

    private fun updateTranslationParagraph(index: Int, text: String, startMs: Long, endMs: Long) {
        val paragraph = translationParagraphs.getOrNull(index) ?: return
        val updated = translationParagraphs.toMutableList()
        updated[index] = paragraph.copy(text = text, startMs = startMs, endMs = endMs)
        translationParagraphs = updated
    }

    private fun writeSubtitleTarget(uri: Uri?, file: File?, content: String): Boolean {
        if (file != null) {
            return try {
                file.writeText(content)
                true
            } catch (_: Exception) {
                false
            }
        }
        val target = uri ?: return false
        if (target.scheme == "file") {
            val targetFile = target.path?.let { File(it) } ?: return false
            return try {
                targetFile.writeText(content)
                true
            } catch (_: Exception) {
                false
            }
        }
        return writeContentToUri(target, content)
    }

    private fun persistOriginalSubtitle(): Boolean {
        if (materials.isEmpty()) return false
        val targetUri = subtitleUri ?: savedSubtitleUri
        val targetFile = if (targetUri == null) savedSubtitleFile else null
        if (targetUri == null && targetFile == null) return false
        val raw = buildOriginalSubtitleSrt()
        if (raw.isBlank()) return false
        if (!writeSubtitleTarget(targetUri, targetFile, raw)) return false
        subtitleRaw = raw
        cacheSubtitle(raw, subtitleName)
        return true
    }

    private fun persistTranslationSubtitle(): Boolean {
        val target = translationSubtitleUri ?: return false
        val raw = buildTranslationSubtitleSrt()
        if (raw.isBlank()) return false
        if (!writeSubtitleTarget(target, null, raw)) return false
        translationSubtitleRaw = raw
        cacheTranslationSubtitle(raw, translationSubtitleName)
        return true
    }

    private fun materialKey(): String {
        return "materials_${sourceName.hashCode()}_${subtitleName.hashCode()}_$durationMs"
    }

    private fun readStoredMaterials(count: Int): MutableList<ParagraphMaterial>? {
        val raw = prefs.getString(materialKey(), null) ?: return null
        return try {
            val array = JSONArray(raw)
            if (array.length() != count) return null
            val list = ArrayList<ParagraphMaterial>(count)
            for (index in 0 until count) {
                val item = array.getJSONObject(index)
                val keywordArray = item.optJSONArray("keywords") ?: JSONArray()
                val keywords = ArrayList<Keyword>()
                for (keywordIndex in 0 until keywordArray.length()) {
                    val keyword = keywordArray.getJSONObject(keywordIndex)
                    keywords.add(
                        Keyword(
                            keyword.optString("term"),
                            keyword.optString("meaning")
                        )
                    )
                }
                list.add(
                    ParagraphMaterial(
                        item.optString("original"),
                        item.optString("translation"),
                        keywords,
                        item.optLong("startMs", -1L),
                        item.optLong("endMs", -1L)
                    )
                )
            }
            list
        } catch (_: Exception) {
            null
        }
    }

    private fun saveMaterials() {
        if (audioFile == null || materials.isEmpty()) return
        val array = JSONArray()
        for (material in materials) {
            val item = JSONObject()
            item.put("original", material.original)
            item.put("translation", material.translation)
            item.put("startMs", material.startMs)
            item.put("endMs", material.endMs)
            val keywords = JSONArray()
            for (keyword in material.keywords) {
                val keywordItem = JSONObject()
                keywordItem.put("term", keyword.term)
                keywordItem.put("meaning", keyword.meaning)
                keywords.put(keywordItem)
            }
            item.put("keywords", keywords)
            array.put(item)
        }
        prefs.edit().putString(materialKey(), array.toString()).apply()
    }

    private fun buildSubtitleSrt(
        items: List<ParagraphMaterial>,
        totalMs: Long,
        translation: Boolean = false
    ): String {
        val entries = if (translation) {
            items.mapIndexedNotNull { index, material ->
                if (material.translation.isNotBlank()) index to material else null
            }
        } else {
            items.mapIndexed { index, material -> index to material }
        }
        if (entries.isEmpty()) return ""
        val layoutCount = items.size.coerceAtLeast(1)
        val duration = totalMs.coerceAtLeast(layoutCount * 200L)
        val segment = duration / layoutCount
        val builder = StringBuilder()
        for (entryIndex in entries.indices) {
            val (index, material) = entries[entryIndex]
            val fallbackStart = index * segment
            val fallbackEnd = if (index == layoutCount - 1) duration else (index + 1) * segment
            val safeStart = (material.startMs.takeIf { it >= 0L } ?: fallbackStart)
                .coerceIn(0L, (duration - 200L).coerceAtLeast(0L))
            val end = (material.endMs.takeIf { it > safeStart } ?: fallbackEnd)
                .coerceIn(
                    safeStart + 200L,
                    duration.coerceAtLeast(safeStart + 200L)
                )
            val text = if (translation) {
                material.translation
            } else {
                material.original.takeIf { it.isNotBlank() }
                    ?: material.translation.takeIf { it.isNotBlank() }
                    ?: getString(R.string.custom_paragraph_placeholder, index + 1)
            }
            builder.append(entryIndex + 1)
            builder.append('\n')
            builder.append(formatSrtTime(safeStart))
            builder.append(" --> ")
            builder.append(formatSrtTime(end))
            builder.append('\n')
            builder.append(text)
            builder.append("\n\n")
            if (entryIndex < entries.lastIndex) {
                builder.append(SubtitleParser.SEGMENT_MARKER)
                builder.append("\n\n")
            }
        }
        return builder.toString()
    }

    private fun buildOriginalSubtitleSrt(): String {
        return buildSubtitleSrt(materials, durationMs, translation = false)
    }

    private fun buildTranslationSubtitleSrt(): String {
        return buildSubtitleSrt(materials, durationMs, translation = true)
    }

    private fun formatSrtTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe / 60_000L) % 60L
        val seconds = (safe / 1_000L) % 60L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    private fun formatEditTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalMinutes = safe / 60_000L
        val seconds = (safe / 1_000L) % 60L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d.%03d", totalMinutes, seconds, millis)
    }

    private fun parseEditTimeInput(raw: String): Long? {
        val text = raw.trim().replace(',', '.')
        if (text.isEmpty()) return null
        val parts = text.split(':')
        if (parts.size != 2) return null
        val minutes = parts[0].toLongOrNull() ?: return null
        val secondParts = parts[1].split('.')
        if (secondParts.size > 2) return null
        val seconds = secondParts[0].toLongOrNull() ?: return null
        val fraction = if (secondParts.size == 2) secondParts[1] else ""
        val millis = when {
            fraction.isEmpty() -> 0L
            fraction.length <= 3 -> (fraction + "000").substring(0, 3).toLongOrNull() ?: return null
            else -> fraction.substring(0, 3).toLongOrNull() ?: return null
        }
        if (minutes < 0L || seconds !in 0L..59L) return null
        return minutes * 60_000L + seconds * 1_000L + millis
    }

    private fun saveSubtitleFile(name: String, content: String): Boolean {
        val uri = saveContentToFile(name, content, pendingSaveTree) ?: return false
        if (uri.scheme == "file") {
            savedSubtitleFile = uri.path?.let { File(it) }
            savedSubtitleUri = null
        } else {
            savedSubtitleUri = uri
            savedSubtitleFile = null
        }
        return true
    }

    private fun saveContentToFile(name: String, content: String, tree: Uri?): Uri? {
        return if (tree != null) {
            saveSubtitleToTree(tree, name, content)
        } else {
            saveSubtitleToAudioFolder(name, content)
        }
    }

    private fun saveSubtitleToTree(tree: Uri, name: String, content: String): Uri? {
        return try {
            val authority = tree.authority ?: return null
            val treeId = DocumentsContract.getTreeDocumentId(tree)
            val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, treeId)
            val existingId = findChildDocumentId(authority, treeId, tree, name)
            val target = if (existingId != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, existingId)
            } else {
                DocumentsContract.createDocument(
                    contentResolver,
                    parentUri,
                    "application/x-subrip",
                    name
                )
            }
            if (target != null && writeContentToUri(target, content)) target else null
        } catch (_: Exception) {
            null
        }
    }

    private fun saveSubtitleToAudioFolder(name: String, content: String): Uri? {
        val uri = audioUri ?: return null
        return try {
            if (uri.scheme == "file") {
                val audio = uri.path?.let { File(it) } ?: return null
                val dir = audio.parentFile ?: return null
                val target = File(dir, name)
                target.writeText(content)
                return Uri.fromFile(target)
            }
            val authority = uri.authority ?: return null
            val documentId = DocumentsContract.getDocumentId(uri)
            val parentId = documentId.substringBeforeLast('/', "")
            if (parentId.isEmpty()) return null
            val tree = findAuthorizedTree(parentId)
            val existingId = findChildDocumentId(authority, parentId, tree, name)
            val parentUri = if (tree != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
            } else {
                DocumentsContract.buildDocumentUri(authority, parentId)
            }
            val target = if (existingId != null) {
                if (tree != null) {
                    DocumentsContract.buildDocumentUriUsingTree(tree, existingId)
                } else {
                    DocumentsContract.buildDocumentUri(authority, existingId)
                }
            } else {
                DocumentsContract.createDocument(
                    contentResolver,
                    parentUri,
                    "application/x-subrip",
                    name
                )
            }
            if (target != null && writeContentToUri(target, content)) target else null
        } catch (_: Exception) {
            null
        }
    }

    private fun findChildDocumentId(
        authority: String,
        parentId: String,
        tree: Uri?,
        name: String
    ): String? {
        try {
            val childrenUri = if (tree != null) {
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            } else {
                DocumentsContract.buildChildDocumentsUri(authority, parentId)
            }
            contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val childName = cursor.getString(1) ?: continue
                    if (childName == name) return id
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun writeContentToUri(uri: Uri, content: String): Boolean {
        val bytes = content.toByteArray(Charsets.UTF_8)
        try {
            contentResolver.openOutputStream(uri, "wt")?.use {
                it.write(bytes)
                it.flush()
                return true
            }
        } catch (_: Exception) {
        }
        return try {
            contentResolver.openOutputStream(uri, "w")?.use {
                it.write(bytes)
                it.flush()
                true
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun treeDisplayName(uri: Uri): String {
        try {
            val treeId = DocumentsContract.getTreeDocumentId(uri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, treeId)
            contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
            val fallback = treeId.substringAfterLast(':')
            if (fallback.isNotBlank()) return fallback
        } catch (_: Exception) {
        }
        return getString(R.string.save_subtitle_path_default)
    }

    private fun refreshCustomSubtitle(preserveState: Boolean) {
        if (!subtitleFromScratch || materials.isEmpty()) return
        val raw = buildSubtitleSrt(materials, durationMs)
        val paragraphs = SubtitleParser.parse(raw)
        if (paragraphs.isEmpty()) return
        subtitleRaw = raw
        subtitleParagraphs = paragraphs
        paragraphCount = paragraphs.size
        currentParagraph = currentParagraph.coerceIn(0, (paragraphCount - 1).coerceAtLeast(0))
        if (!preserveState) {
                activeTabs.clear()
        }
        cacheSubtitle(raw, subtitleName)
        saveMaterials()
        writeSavedSubtitle(raw)
        updateNav()
        renderContent()
        updateControls()
        updateTime()
        updateTabs()
    }

    private fun writeSavedSubtitle(content: String) {
        val uri = savedSubtitleUri
        if (uri != null) {
            writeContentToUri(uri, content)
            return
        }
        val file = savedSubtitleFile ?: return
        try {
            file.writeText(content)
        } catch (_: Exception) {
        }
    }

    private fun syncWholeParagraph(position: Long) {
        if (!hasSubtitle()) return
        val index = paragraphIndexAt(position)
        if (index != currentParagraph) {
            currentParagraph = index
            renderContent()
        }
    }

    private fun togglePlay() {
        val activePlayer = player ?: return
        if (activePlayer.isPlaying) {
            activePlayer.pause()
            stopPlaybackService()
            btnPlay.text = getString(R.string.play)
        } else {
            if (isParagraphMode) {
                if (activePlayer.currentPosition < segmentStartMs() ||
                    activePlayer.currentPosition >= segmentEndMs() - 60L
                ) {
                    activePlayer.seekTo(segmentStartMs().toInt())
                }
            } else if (activePlayer.currentPosition.toLong() >= durationMs - 100L) {
                activePlayer.seekTo(0)
            }
            activePlayer.start()
            startPlaybackService()
            btnPlay.text = getString(R.string.pause)
            if (hasActiveCaption()) {
                focusMode = true
            }
        }
        updateFocusMode()
        updateTime()
    }

    private fun seekRelative(deltaMs: Int) {
        val activePlayer = player ?: return
        val target = if (isParagraphMode) {
            (activePlayer.currentPosition + deltaMs).toLong()
                .coerceIn(segmentStartMs(), segmentEndMs())
        } else {
            (activePlayer.currentPosition + deltaMs).toLong()
                .coerceIn(0L, durationMs)
        }
        activePlayer.seekTo(target.toInt())
        seekBar.progress = target.toInt()
        updateTime()
    }

    private fun restartSegment(play: Boolean) {
        val activePlayer = player ?: return
        activePlayer.seekTo(segmentStartMs().toInt())
        seekBar.progress = segmentStartMs().toInt()
        if (play) {
            activePlayer.start()
            startPlaybackService()
            btnPlay.text = getString(R.string.pause)
            if (hasActiveCaption()) {
                focusMode = true
            }
        } else {
            activePlayer.pause()
            stopPlaybackService()
            btnPlay.text = getString(R.string.play)
        }
        updateFocusMode()
        updateTime()
    }

    private fun toggleLoop() {
        loopSegment = !loopSegment
        btnLoop.text = getString(if (loopSegment) R.string.loop_checked else R.string.loop_unchecked)
        btnLoop.setTextColor(
            getColor(if (loopSegment) R.color.success_text else R.color.text_tertiary)
        )
        status(getString(if (loopSegment) R.string.status_loop_on else R.string.status_loop_off))
    }

    private fun moveParagraph(direction: Int) {
        if (!isParagraphMode || audioFile == null || !hasSubtitle()) return
        val target = currentParagraph + direction
        if (target < 0) {
            status(getString(R.string.status_first_paragraph))
            return
        }
        if (target >= paragraphCount) {
            if (direction > 0 && canAppendParagraph()) {
                appendParagraph()
                return
            }
            status(getString(R.string.status_last_paragraph))
            return
        }
        currentParagraph = target
        restartSegment(true)
        refreshUi()
    }

    private fun canAppendParagraph(): Boolean {
        return subtitleFromScratch && isParagraphMode && hasSubtitle()
    }

    private fun appendParagraph() {
        if (!canAppendParagraph()) return
        val newIndex = paragraphCount
        ensureMaterialSlots(newIndex)
        currentParagraph = newIndex
        refreshCustomSubtitle(preserveState = true)
        val start = segmentStartMs().toInt()
        player?.seekTo(start)
        seekBar.progress = start
        status(getString(R.string.status_paragraph_added, newIndex + 1))
        updateTime()
    }

    private fun ensureMaterialSlots(index: Int) {
        while (materials.size <= index) {
            val previousEnd = materials.lastOrNull()?.endMs?.takeIf { it >= 0L } ?: 0L
            val start = previousEnd.coerceIn(0L, durationMs.coerceAtLeast(0L))
            val end = if (durationMs > start) {
                durationMs
            } else {
                start + 5_000L
            }
            materials.add(ParagraphMaterial("", "", emptyList(), start, end))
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
        if (selected && player?.isPlaying == true) {
            focusMode = true
        }
        if (activeTabs.isEmpty()) {
            focusMode = false
        }
        status(
            getString(
                when (tab) {
                    MaterialTab.ORIGINAL ->
                        if (selected) R.string.status_stage_original else R.string.status_hide_original
                    MaterialTab.TRANSLATION ->
                        if (selected) R.string.status_stage_translation else R.string.status_hide_translation
                    MaterialTab.COMPARE ->
                        if (selected) R.string.status_stage_compare else R.string.status_hide_compare
                }
            )
        )
        refreshUi()
    }

    private fun hasActiveCaption(): Boolean {
        return activeTabs.isNotEmpty()
    }

    private fun hasSubtitle(): Boolean {
        return subtitleParagraphs.isNotEmpty()
    }

    private fun setMode(paragraphMode: Boolean) {
        if (paragraphMode && !hasSubtitle()) {
            selectModeInternal(false)
            status(getString(R.string.status_loaded_no_subtitle))
            return
        }
        if (paragraphMode == isParagraphMode) return
        isParagraphMode = paragraphMode
        if (isParagraphMode && audioFile != null) {
            currentParagraph = paragraphIndexAt(player?.currentPosition?.toLong() ?: 0L)
            val start = segmentStartMs().toInt()
            player?.seekTo(start)
            seekBar.progress = start
        }
        if (audioFile != null) {
            status(
                if (isParagraphMode) {
                    getString(R.string.status_mode_paragraph, currentParagraph + 1)
                } else {
                    getString(R.string.status_mode_whole)
                }
            )
        }
        refreshUi()
    }

    private fun selectModeInternal(paragraphMode: Boolean) {
        suppressModeCallback = true
        rbParagraph.isChecked = paragraphMode
        rbWhole.isChecked = !paragraphMode
        suppressModeCallback = false
        isParagraphMode = paragraphMode
    }

    private fun paragraphIndexAt(position: Long): Int {
        if (subtitleParagraphs.isEmpty()) return 0
        for (index in subtitleParagraphs.indices) {
            if (position < subtitleParagraphs[index].endMs) return index
        }
        return subtitleParagraphs.lastIndex
    }

    private fun segmentStartMs(): Long {
        if (!isParagraphMode) return 0L
        val paragraph = subtitleParagraphs.getOrNull(currentParagraph) ?: return 0L
        return paragraph.startMs.coerceIn(0L, durationMs)
    }

    private fun segmentEndMs(): Long {
        if (!isParagraphMode) return durationMs
        val paragraph = subtitleParagraphs.getOrNull(currentParagraph) ?: return durationMs
        val start = segmentStartMs()
        val upper = durationMs.coerceAtLeast(start)
        return paragraph.endMs.coerceIn(start, upper)
            .coerceAtLeast((start + 200L).coerceAtMost(upper))
    }

    private fun displayEndMs(): Long {
        return if (isParagraphMode && hasSubtitle()) segmentEndMs() else durationMs
    }

    private fun updateFocusMode() {
        llSourceCard.visibility = if (focusMode) View.GONE else View.VISIBLE
        val params = svContent.layoutParams ?: return
        params.height = if (focusMode) {
            focusContentHeightPx()
        } else {
            LinearLayout.LayoutParams.WRAP_CONTENT
        }
        svContent.layoutParams = params
    }

    private fun focusContentHeightPx(): Int {
        val density = resources.displayMetrics.density
        val screenDp = resources.displayMetrics.heightPixels / density
        val heightDp = (screenDp - 400f).coerceAtLeast(220f)
        return (heightDp * density).roundToInt()
    }

    private fun refreshUi() {
        updateControls()
        updateNav()
        updateTabs()
        renderContent()
        updateTime()
        if (!hasActiveCaption()) {
            focusMode = false
        }
        updateFocusMode()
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
        btnLoop.isEnabled = !isBusy && hasAudio
        seekBar.isEnabled = !isBusy && hasPlayer

        btnOriginal.isEnabled = learning
        btnTranslation.isEnabled = learning
        btnCompare.isEnabled = learning
        btnEdit.isEnabled = !isBusy && hasAudio && (hasSubtitle().not() || isParagraphMode)
        rbParagraph.isEnabled = learning
        rbWhole.isEnabled = learning

        progressBar.visibility = if (isBusy) View.VISIBLE else View.GONE
    }

    private fun updateNav() {
        llParagraphNav.visibility = if (isParagraphMode) View.VISIBLE else View.GONE
        if (audioFile == null) {
            tvParagraph.text = getString(R.string.no_file)
            btnPrevParagraph.isEnabled = false
            btnNextParagraph.isEnabled = false
            return
        }

        if (isParagraphMode && hasSubtitle()) {
            tvParagraph.text = if (completed.contains(currentParagraph)) {
                getString(R.string.paragraph_done_label, currentParagraph + 1, paragraphCount)
            } else {
                getString(R.string.paragraph_label, currentParagraph + 1, paragraphCount)
            }
            btnPrevParagraph.isEnabled = !isBusy && currentParagraph > 0
            btnNextParagraph.isEnabled = !isBusy &&
                (currentParagraph < paragraphCount - 1 || canAppendParagraph())
        } else {
            tvParagraph.text = if (wholeDone) {
                getString(R.string.whole_done_label)
            } else {
                getString(R.string.whole_label, formatTime(durationMs))
            }
            btnPrevParagraph.isEnabled = false
            btnNextParagraph.isEnabled = false
        }
    }

    private fun updateTabs() {
        btnOriginal.isSelected = activeTabs.contains(MaterialTab.ORIGINAL)
        btnTranslation.isSelected = activeTabs.contains(MaterialTab.TRANSLATION)
        btnCompare.isSelected = activeTabs.contains(MaterialTab.COMPARE)
    }

    private fun renderContent() {
        if (audioFile == null) {
            tvContent.visibility = View.VISIBLE
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.status_ready)
            svContent.scrollTo(0, 0)
            return
        }

        if (!hasSubtitle()) {
            tvContent.visibility = View.VISIBLE
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.text_no_subtitle)
            svContent.scrollTo(0, 0)
            return
        }

        if (activeTabs.isEmpty()) {
            tvContent.visibility = View.VISIBLE
            tvContent.setTextColor(getColor(R.color.text_secondary))
            tvContent.text = getString(R.string.blind_locked)
            svContent.scrollTo(0, 0)
            return
        }

        tvContent.visibility = View.VISIBLE
        tvContent.setTextColor(getColor(R.color.text_primary))

        if (activeTabs.contains(MaterialTab.COMPARE)) {
            val text = buildBilingualText()
            tvContent.text = text.ifBlank { getString(R.string.empty_material) }
            svContent.scrollTo(0, 0)
            return
        }

        val parts = mutableListOf<String>()
        if (activeTabs.contains(MaterialTab.ORIGINAL)) {
            parts.add(buildOriginalText())
        }
        if (activeTabs.contains(MaterialTab.TRANSLATION)) {
            parts.add(buildTranslationText())
        }
        val text = parts.filter { it.isNotBlank() }.joinToString("\n\n")
        tvContent.text = text.ifBlank { getString(R.string.empty_material) }
        svContent.scrollTo(0, 0)
    }

    private fun buildOriginalText(): String {
        return materials.getOrNull(currentParagraph)?.original.orEmpty()
    }

    private fun buildTranslationText(): String {
        val fromMaterial = materials.getOrNull(currentParagraph)?.translation.orEmpty()
        if (fromMaterial.isNotBlank()) return fromMaterial
        return translationParagraphs.getOrNull(currentParagraph)?.text.orEmpty()
    }

    private fun buildBilingualText(): String {
        val original = buildOriginalText()
        val translation = buildTranslationText()
        if (original.isBlank() && translation.isBlank()) return ""
        return buildString {
            if (original.isNotBlank()) {
                append(getString(R.string.tab_original))
                append("\n")
                append(original)
            }
            if (translation.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(getString(R.string.tab_translation))
                append("\n")
                append(translation)
            }
        }
    }

    private fun showEditMaterial() {
        if (audioFile == null) return
        if (hasSubtitle() && !isParagraphMode) {
            status(getString(R.string.edit_whole_hint))
            return
        }

        var creating = !hasSubtitle()
        var index = currentParagraph.coerceAtLeast(0)
        var baseline = ""
        var pendingExit = false
        var creationSavedViaDialog = false
        var previousEnd: Long? = null
        var playPauseTicker: Runnable? = null

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(2), dp(20), 0)
        }

        fun addLabel(text: String): TextView {
            val label = TextView(this).apply {
                this.text = text
                setTextColor(getColor(R.color.text_secondary))
                textSize = 12f
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            }
            container.addView(
                label,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(4)
                }
            )
            return label
        }

        fun addInput(value: String, hint: String, lines: Int): EditText {
            val input = EditText(this).apply {
                setText(value)
                this.hint = hint
                setTextColor(getColor(R.color.text_primary))
                setHintTextColor(getColor(R.color.text_tertiary))
                textSize = 13f
                gravity = Gravity.TOP or Gravity.START
                setSingleLine(false)
                minLines = lines
                maxLines = lines + 8
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setBackgroundResource(R.drawable.bg_keyword)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            container.addView(
                input,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )
            return input
        }

        fun addTimeRow(label: String, value: Long, withGet: Boolean): Pair<EditText, TextView?> {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val caption = TextView(this).apply {
                text = label
                setTextColor(getColor(R.color.text_primary))
                textSize = 13f
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            }
            row.addView(
                caption,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(10) }
            )
            val input = EditText(this).apply {
                setText(formatEditTime(value))
                setTextColor(getColor(R.color.text_primary))
                textSize = 13f
                setSingleLine(true)
                hint = getString(R.string.edit_time_hint)
                setHintTextColor(getColor(R.color.text_tertiary))
                inputType = android.text.InputType.TYPE_CLASS_TEXT or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setTypeface(Typeface.MONOSPACE)
                setBackgroundResource(R.drawable.bg_keyword)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setTextIsSelectable(true)
            }
            row.addView(
                input,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            val getView = if (withGet) {
                TextView(this).apply {
                    text = getString(R.string.edit_get_previous)
                    setTextColor(getColor(R.color.secondary_text))
                    textSize = 13f
                    setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(7), dp(4), dp(7))
                    isClickable = true
                    isFocusable = true
                }
            } else {
                null
            }
            if (getView != null) {
                row.addView(
                    getView,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { leftMargin = dp(8) }
                )
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )
            return input to getView
        }

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnNavPrev = Button(this, null, 0, R.style.Widget_Hear_Button_Secondary).apply {
            text = getString(R.string.previous_paragraph)
            textSize = 13f
            minHeight = 0
            minimumHeight = 0
        }
        val navLabel = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setTypeface(Typeface.create("monospace", Typeface.NORMAL))
            maxLines = 1
        }
        val btnNavNext = Button(this, null, 0, R.style.Widget_Hear_Button_Secondary).apply {
            text = getString(R.string.next_paragraph)
            textSize = 13f
            minHeight = 0
            minimumHeight = 0
        }
        navRow.addView(
            btnNavPrev,
            LinearLayout.LayoutParams(0, dp(40), 1f)
        )
        navRow.addView(
            navLabel,
            LinearLayout.LayoutParams(0, dp(40), 1.3f)
        )
        navRow.addView(
            btnNavNext,
            LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(8) }
        )
        container.addView(
            navRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        )

        val (etStart, getPrevious) = addTimeRow(getString(R.string.edit_start_time), 0L, true)
        val (etEnd, _) = addTimeRow(getString(R.string.edit_end_time), 0L, false)

        val lbOriginal = addLabel(getString(R.string.edit_original_with_name, subtitleName.ifBlank { "-" }))
        val etOriginal = addInput("", "", 5)
        val lbTranslation = addLabel(getString(R.string.edit_translation_with_name, translationSubtitleName.ifBlank { "-" }))
        val etTranslation = addInput("", "", 5)

        val scroll = ScrollView(this).apply {
            addView(container)
            isFillViewport = false
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.edit_title, index + 1))
            .setView(scroll)
            .setNeutralButton(R.string.play, null)
            .setNegativeButton(R.string.save, null)
            .setPositiveButton(R.string.back, null)
            .create()

        fun previousEndFor(target: Int): Long? {
            if (target <= 0) return null
            return materials.getOrNull(target - 1)?.endMs?.takeIf { it >= 0L }
                ?: subtitleParagraphs.getOrNull(target - 1)?.endMs
        }

        fun defaultStartFor(target: Int): Long {
            val material = materials.getOrNull(target)
            val paragraph = subtitleParagraphs.getOrNull(target)
            return material?.startMs?.takeIf { it >= 0L }
                ?: paragraph?.startMs
                ?: 0L
        }

        fun defaultEndFor(target: Int, start: Long): Long {
            val material = materials.getOrNull(target)
            val paragraph = subtitleParagraphs.getOrNull(target)
            return material?.endMs?.takeIf { it > start }
                ?: paragraph?.endMs?.takeIf { it > start }
                ?: if (durationMs > start) durationMs else start + 5_000L
        }

        fun snapshot(): String {
            return listOf(
                etStart.text.toString().trim(),
                etEnd.text.toString().trim(),
                etOriginal.text.toString().trim(),
                etTranslation.text.toString().trim()
            ).joinToString("\u0000")
        }

        fun updateGetPrevious() {
            val getView = getPrevious ?: return
            val enabled = previousEnd != null &&
                parseEditTimeInput(etStart.text.toString()) != previousEnd
            getView.isEnabled = enabled
            getView.alpha = if (enabled) 1f else 0.4f
        }

        fun refreshFields() {
            val count = maxOf(paragraphCount, materials.size)
            index = index.coerceIn(0, (count - 1).coerceAtLeast(0))
            val material = materials.getOrNull(index) ?: ParagraphMaterial("", "", emptyList())
            val start = defaultStartFor(index)
            val end = defaultEndFor(index, start)
            previousEnd = previousEndFor(index)
            etStart.setText(formatEditTime(start))
            etEnd.setText(formatEditTime(end))
            etOriginal.setText(material.original)
            etTranslation.setText(material.translation)
            lbOriginal.text = getString(
                R.string.edit_original_with_name,
                subtitleName.ifBlank { "-" }
            )
            lbTranslation.text = getString(
                R.string.edit_translation_with_name,
                translationSubtitleName.ifBlank { "-" }
            )
            navRow.visibility = if (creating) View.GONE else View.VISIBLE
            navLabel.text = if (hasSubtitle()) {
                getString(R.string.paragraph_label, index + 1, paragraphCount)
            } else {
                getString(R.string.edit_title, index + 1)
            }
            btnNavPrev.isEnabled = !creating && index > 0
            btnNavNext.isEnabled = !creating && index < paragraphCount - 1
            dialog.setTitle(getString(R.string.edit_title, index + 1))
            baseline = snapshot()
            updateGetPrevious()
        }

        fun handleCreationSaved() {
            creationSavedViaDialog = true
            creating = false
            index = 0
            refreshFields()
            updateNav()
            renderContent()
            if (pendingExit) {
                pendingExit = false
                dialog.dismiss()
            } else {
                status(getString(R.string.status_subtitle_created, subtitleName))
            }
            editCreateSavedCallback = null
            editCreateDismissedCallback = null
        }

        fun handleCreationDismissed() {
            if (!creationSavedViaDialog && !pendingSaveSubtitle && !pendingSaveTranslation) {
                pendingExit = false
                editCreateSavedCallback = null
                editCreateDismissedCallback = null
            }
        }

        fun performSave(): Boolean {
            val startMs = parseEditTimeInput(etStart.text.toString())
            if (startMs == null) {
                etStart.error = getString(R.string.edit_time_invalid)
                pendingExit = false
                return false
            }
            val endMs = parseEditTimeInput(etEnd.text.toString())
            if (endMs == null) {
                etEnd.error = getString(R.string.edit_time_invalid)
                pendingExit = false
                return false
            }
            if (endMs <= startMs) {
                etEnd.error = getString(R.string.edit_time_order)
                pendingExit = false
                return false
            }
            val updated = ParagraphMaterial(
                etOriginal.text.toString().trim(),
                etTranslation.text.toString().trim(),
                materials.getOrNull(index)?.keywords ?: emptyList(),
                startMs,
                endMs
            )
            ensureMaterialSlots(index)
            materials[index] = updated

            if (creating) {
                saveMaterials()
                pendingSaveTree = null
                pendingSaveName = defaultSubtitleName()
                creationSavedViaDialog = false
                val savedCallback: () -> Unit = { handleCreationSaved() }
                val dismissedCallback: () -> Unit = { handleCreationDismissed() }
                editCreateSavedCallback = savedCallback
                editCreateDismissedCallback = dismissedCallback
                showSaveSubtitleDialog(
                    translation = false,
                    onSaved = savedCallback,
                    onDismissed = dismissedCallback
                )
                return false
            }

            updateParagraphTiming(index, startMs, endMs)
            updateParagraphContent(index, updated.original)
            updateTranslationParagraph(index, updated.translation, startMs, endMs)

            val originalSaved = persistOriginalSubtitle()
            var translationSaved = true
            if (translationSubtitleUri != null) {
                translationSaved = persistTranslationSubtitle()
            }
            saveMaterials()
            updateNav()
            renderContent()
            updateControls()
            updateTime()
            updateTabs()
            val needsTranslationFile = updated.translation.isNotBlank() && translationSubtitleUri == null
            if (!originalSaved) {
                status(getString(R.string.status_original_save_failed))
                pendingExit = false
                return false
            }
            if (!translationSaved) {
                status(getString(R.string.status_translation_save_failed))
                pendingExit = false
                return false
            }
            baseline = snapshot()
            status(getString(R.string.status_edit_saved_continue))
            if (needsTranslationFile) {
                pendingSaveTree = null
                pendingSaveName = defaultTranslationSubtitleName()
                showSaveSubtitleDialog(translation = true)
            }
            return true
        }

        fun loadIndex(target: Int) {
            index = target
            currentParagraph = target
            refreshFields()
            updateNav()
            renderContent()
            status(getString(R.string.status_seek_paragraph, target + 1))
        }

        fun requestNavigate(delta: Int) {
            val target = index + delta
            if (target < 0) {
                status(getString(R.string.status_first_paragraph))
                return
            }
            if (target >= paragraphCount) {
                status(getString(R.string.status_last_paragraph))
                return
            }
            if (snapshot() == baseline) {
                loadIndex(target)
                return
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.unsaved_title)
                .setMessage(R.string.unsaved_nav_message)
                .setPositiveButton(R.string.save) { _, _ ->
                    if (performSave()) loadIndex(target)
                }
                .setNeutralButton(R.string.continue_without_save) { _, _ -> loadIndex(target) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        fun handleBack() {
            if (snapshot() == baseline) {
                dialog.dismiss()
                return
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.unsaved_title)
                .setMessage(R.string.unsaved_exit_message)
                .setPositiveButton(R.string.save_and_exit) { _, _ ->
                    pendingExit = true
                    if (performSave()) {
                        pendingExit = false
                        dialog.dismiss()
                    }
                }
                .setNeutralButton(R.string.exit_without_save) { _, _ -> dialog.dismiss() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        etStart.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            }

            override fun afterTextChanged(s: Editable?) {
                updateGetPrevious()
            }
        })
        if (getPrevious != null) {
            val getView = getPrevious
            getView.setOnClickListener {
                val target = previousEnd ?: return@setOnClickListener
                if (!getView.isEnabled) return@setOnClickListener
                etStart.setText(formatEditTime(target))
                etStart.setSelection(etStart.text.length)
                val currentEnd = parseEditTimeInput(etEnd.text.toString())
                if (currentEnd == null || currentEnd <= target) {
                    etEnd.setText(formatEditTime(target + 5_000L))
                    etEnd.setSelection(etEnd.text.length)
                }
            }
        }

        btnNavPrev.setOnClickListener { requestNavigate(-1) }
        btnNavNext.setOnClickListener { requestNavigate(1) }

        dialog.setOnShowListener {
            val playPause = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            fun refreshPlayPause() {
                playPause.text = getString(
                    if (player?.isPlaying == true) R.string.pause else R.string.play
                )
            }
            playPause.setOnClickListener {
                togglePlay()
                refreshPlayPause()
            }
            refreshPlayPause()
            val ticker = object : Runnable {
                override fun run() {
                    refreshPlayPause()
                    uiHandler.postDelayed(this, 250L)
                }
            }
            playPauseTicker = ticker
            uiHandler.post(ticker)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener { performSave() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { handleBack() }
        }
        dialog.setOnDismissListener {
            playPauseTicker?.let { uiHandler.removeCallbacks(it) }
            playPauseTicker = null
            editCreateSavedCallback = null
            editCreateDismissedCallback = null
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                handleBack()
                true
            } else {
                false
            }
        }
        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(false)
        refreshFields()
        dialog.show()
    }

    private fun defaultSubtitleName(): String {
        val base = baseName(sourceName)
        return if (base.isBlank()) "subtitle.srt" else "$base.srt"
    }

    private fun defaultTranslationSubtitleName(): String {
        val base = baseName(sourceName)
        return if (base.isBlank()) "translation_zh.srt" else "${base}_zh.srt"
    }

    private fun normalizeSubtitleName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (extensionOf(trimmed).isBlank()) "$trimmed.srt" else trimmed
    }

    private fun showSaveSubtitleDialog(
        translation: Boolean = false,
        onSaved: (() -> Unit)? = null,
        onDismissed: (() -> Unit)? = null
    ) {
        val savedHandler = onSaved ?: if (!translation) editCreateSavedCallback else null
        val dismissedHandler = onDismissed ?: if (!translation) editCreateDismissedCallback else null
        pendingSaveSubtitle = false
        pendingSaveTranslation = false
        if (!translation && !hasSubtitle() && materials.isEmpty()) {
            materials.add(ParagraphMaterial("", "", emptyList()))
        }
        if (pendingSaveName.isBlank()) {
            pendingSaveName = if (translation) {
                defaultTranslationSubtitleName()
            } else {
                defaultSubtitleName()
            }
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(2), dp(20), 0)
        }

        fun addLabel(text: String) {
            val label = TextView(this).apply {
                this.text = text
                setTextColor(getColor(R.color.text_secondary))
                textSize = 12f
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            }
            container.addView(
                label,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(4)
                }
            )
        }

        addLabel(getString(R.string.save_subtitle_path))
        val pathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_keyword)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val pathText = TextView(this).apply {
            text = pendingSaveTree?.let { treeDisplayName(it) }
                ?: getString(R.string.save_subtitle_path_default)
            setTextColor(getColor(R.color.text_primary))
            textSize = 13f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        val choosePath = TextView(this).apply {
            text = getString(R.string.choose_path)
            setTextColor(getColor(R.color.secondary_text))
            textSize = 12f
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(2), dp(6))
            isClickable = true
            isFocusable = true
        }
        pathRow.addView(
            pathText,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        pathRow.addView(
            choosePath,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        container.addView(
            pathRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        addLabel(getString(R.string.save_subtitle_name))
        val nameInput = EditText(this).apply {
            setText(pendingSaveName)
            hint = getString(R.string.save_subtitle_name_hint)
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_tertiary))
            textSize = 13f
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_keyword)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        container.addView(
            nameInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (translation) R.string.save_translation_title else R.string.save_subtitle_title
            )
            .setView(container)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            choosePath.setOnClickListener {
                pendingSaveName = nameInput.text.toString()
                pendingSaveSubtitle = !translation
                pendingSaveTranslation = translation
                dialog.dismiss()
                requestSaveFolder(translation)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val name = normalizeSubtitleName(nameInput.text.toString())
                if (name.isBlank()) {
                    status(getString(R.string.save_subtitle_name_hint))
                    return@setOnClickListener
                }
                pendingSaveName = name
                val saved = if (translation) {
                    finishCreateTranslation(name)
                } else {
                    finishCreateSubtitle(name)
                }
                if (saved) {
                    savedHandler?.invoke()
                    dialog.dismiss()
                }
            }
        }
        dialog.setOnDismissListener {
            dismissedHandler?.invoke()
        }
        dialog.show()
    }

    private fun requestSaveFolder(translation: Boolean = false) {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
            }
            startActivityForResult(intent, REQ_SAVE_TREE)
        } catch (_: Exception) {
            status(getString(R.string.status_folder_auth_failed))
            showSaveSubtitleDialog(translation)
        }
    }

    private fun finishCreateSubtitle(name: String): Boolean {
        if (materials.isEmpty()) {
            materials.add(ParagraphMaterial("", "", emptyList()))
        }
        val preset = materials.toList()
        val raw = buildSubtitleSrt(preset, durationMs)
        if (!saveSubtitleFile(name, raw)) {
            status(getString(R.string.status_save_failed_generic))
            showSaveFailureDialog()
            return false
        }
        subtitleFromScratch = true
        prefs.edit()
            .putString(KEY_CUSTOM_SUBTITLE_NAME, name)
            .putString(
                KEY_CUSTOM_SUBTITLE_TARGET,
                savedSubtitleUri?.toString() ?: savedSubtitleFile?.absolutePath.orEmpty()
            )
            .apply()
        currentParagraph = 0
        val targetUri = savedSubtitleUri ?: savedSubtitleFile?.let { Uri.fromFile(it) }
        if (!applySubtitleInternal(
                raw,
                name,
                persist = true,
                presetMaterials = preset,
                uri = targetUri
            )
        ) {
            status(getString(R.string.subtitle_invalid))
            return false
        }
        selectModeInternal(true)
        saveMaterials()
        val start = segmentStartMs().toInt()
        player?.seekTo(start)
        seekBar.progress = start
        status(getString(R.string.status_subtitle_created, name))
        refreshUi()
        return true
    }

    private fun finishCreateTranslation(name: String): Boolean {
        val raw = buildTranslationSubtitleSrt()
        if (raw.isBlank()) {
            status(getString(R.string.empty_material))
            return false
        }
        val target = saveContentToFile(name, raw, pendingSaveTree)
        if (target == null) {
            status(getString(R.string.status_translation_save_failed))
            showSaveFailureDialog()
            return false
        }
        translationSubtitleUri = target
        translationSubtitleName = name
        translationSubtitleRaw = raw
        translationParagraphs = SubtitleParser.parse(raw)
        etSubtitleTranslation.setText(name)
        cacheTranslationSubtitle(raw, name)
        prefs.edit()
            .putString(KEY_LAST_TRANSLATION_SUBTITLE_URI, target.toString())
            .apply()
        saveMaterials()
        status(getString(R.string.status_translation_subtitle_saved, name))
        refreshUi()
        return true
    }

    private fun showSaveFailureDialog() {
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.save_permission_title)
        if (audioUri == null) {
            builder.setMessage(R.string.status_save_no_audio_uri)
                .setPositiveButton(R.string.pick_file) { _, _ -> pickFile() }
        } else {
            builder.setMessage(R.string.save_permission_message)
                .setPositiveButton(R.string.storage_permission_grant) { _, _ ->
                    requestFolderAccess()
                }
        }
        builder.setNegativeButton(R.string.cancel, null)
        builder.show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(R.string.about_message)
            .setPositiveButton(R.string.about_ok, null)
            .show()
    }

    private fun showCompletionDialog(title: String, message: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.about_ok, null)
            .show()
    }

    private fun updateTime() {
        val current = player?.currentPosition?.toLong() ?: 0L
        tvTime.text = getString(
            R.string.time_format,
            formatTime(current),
            formatTime(displayEndMs())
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

    private fun status(message: String) {
        tvStatus.text = message
    }

    private fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalTenths = safe / 100
        val tenths = totalTenths % 10
        val totalSeconds = totalTenths / 10
        val seconds = totalSeconds % 60
        val minutes = totalSeconds / 60
        return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).roundToInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}
