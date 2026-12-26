package com.palmace.jkapk.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.os.IBinder
import android.content.res.ColorStateList
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.palmace.jkapk.app.build.BuildService
import com.palmace.jkapk.app.data.ProjectLibsDownloader
import com.palmace.jkapk.app.domain.LibraryMode
import com.palmace.jkapk.app.domain.ProjectLanguage
import com.palmace.jkapk.engine.BuildMode
import com.palmace.jkapk.app.domain.ProjectWorkspace
import com.palmace.hiai.HiaiCodeVesselView
import com.palmace.flai.FlaiBridge
import com.palmace.flai.FlaiEdge
import com.palmace.flai.FlaiFileBlueprint
import com.palmace.flai.FlaiGraph
import com.palmace.flai.FlaiHostPanel
import com.palmace.flai.FlaiNode
import com.palmace.flai.FlaiNodeKind
import android.widget.FrameLayout
import android.view.Gravity
import android.view.View

import com.palmace.jkapk.app.ui.editor.CodeEditorController
import android.view.ViewGroup
import android.widget.ScrollView
import android.util.Base64
import com.palmace.jkapk.app.ai.AiAttachment
import com.palmace.jkapk.app.ai.AiChatController
import com.palmace.jkapk.app.ai.AiChatDialogs
import com.palmace.jkapk.app.ai.AiConfigStore
import com.palmace.jkapk.app.ui.drawer.JkapkEmeraldDrawerView
import com.palmace.jkapk.engine.BuildDiagnostic
import com.palmace.jkapk.engine.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

fun createNewFileInProject(baseDir: java.io.File, fileName: String, initialContent: String = ""): java.io.File? {
    val clean = fileName.trim().removePrefix("/")
    if (clean.isEmpty() || clean.contains("..")) return null
    val outFile = java.io.File(baseDir, clean)
    outFile.parentFile?.mkdirs()
    if (!outFile.exists()) {
        outFile.writeText(initialContent, Charsets.UTF_8)
    }
    return outFile
}

fun renameFileInProject(targetFile: java.io.File, newName: String): java.io.File? {
    val clean = newName.trim().replace("/", "_")
    if (clean.isEmpty() || !targetFile.exists()) return null
    val dest = java.io.File(targetFile.parentFile, clean)
    return if (targetFile.renameTo(dest)) dest else null
}

class MainActivity : Activity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var editorJob: Job? = null
    private var buildJob: Job? = null
    private var activeChatController: AiChatController? = null

    private val app: JkapkApplication
        get() = application as JkapkApplication

    private val editorController = CodeEditorController()
    private var activeWorkspace: ProjectWorkspace? = null
    private var selectedBuildMode: BuildMode = BuildMode.RECENT_CHANGES
    private var boundService: BuildService? = null
    private var isBound: Boolean = false
    private var awaitingStoragePermission: Boolean = false


    private lateinit var tvProjectsRoot: TextView
    private lateinit var etProjectName: EditText
    private lateinit var etPackageName: EditText
    private lateinit var etProjectPurpose: EditText
    private lateinit var btnCreateKotlin: Button
    private lateinit var btnCreateJava: Button
    private lateinit var tvActiveProject: TextView
    private lateinit var btnPickProject: Button
    private lateinit var btnPickFile: Button
    private lateinit var btnSaveFile: Button
    private lateinit var btnImportAndroidJar: Button
    private lateinit var btnLibraryDosageMode: Button
    private lateinit var btnBuildMode: Button
    private lateinit var tvActiveFile: TextView
    private lateinit var hiaiCodeVessel: HiaiCodeVesselView
    private var flaiHostPanel: FlaiHostPanel? = null
    private var flaiToggleTab: android.widget.TextView? = null
    private var isCodeVesselMaximized: Boolean = false
    private var storagePermissionPrompted = false
    private var isAiChatDialogOpen: Boolean = false
    private val REQ_HIAI_EDITOR = 4091
    private var returningFromIndependentEditor = false
    private lateinit var btnBuild: Button
    private lateinit var btnCancel: Button
    private lateinit var btnCleanBuild: Button
    private lateinit var btnInstallApk: Button
    private lateinit var tvBuildStatus: TextView
    private lateinit var progressBuild: ProgressBar
    private lateinit var containerDiagnostics: LinearLayout
    private lateinit var btnCopyLogs: Button
    private lateinit var tvLogs: TextView

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundService = null
            isBound = false
        }
    }

    private fun saveSessionState() {
        val prefs = getSharedPreferences("jkapk_session", MODE_PRIVATE)
        val tab = editorController.uiState.value.activeTab
        val cursor = tab?.cursorIndex?.coerceAtLeast(0) ?: 0
        val text = tab?.content.orEmpty()
        val line = if (cursor in 0..text.length) {
            text.substring(0, cursor).count { it == '\n' } + 1
        } else {
            1
        }
        prefs.edit()
            .putString("last_project_dir", activeWorkspace?.rootDir?.absolutePath ?: "")
            .putString("last_file_path", tab?.file?.absolutePath ?: "")
            .putInt("last_cursor_pos", cursor)
            .putInt("last_line_num", line)
            .putBoolean("last_maximized", isCodeVesselMaximized)
            .putBoolean("chat_dialog_open", isAiChatDialogOpen)
            .apply()
    }

    private fun restoreSessionState() {
        val prefs = getSharedPreferences("jkapk_session", MODE_PRIVATE)
        val savedFilePath = prefs.getString("last_file_path", "").orEmpty()
        val savedLine = prefs.getInt("last_line_num", 1).coerceAtLeast(1)
        val savedMax = prefs.getBoolean("last_maximized", false)
        val ws = activeWorkspace
        if (ws != null && savedFilePath.isNotEmpty()) {
            val f = java.io.File(savedFilePath)
            if (f.exists() && f.isFile) {
                editorController.openFile(ws, f)
                if (::hiaiCodeVessel.isInitialized && savedLine > 1) {
                    hiaiCodeVessel.post { hiaiCodeVessel.jumpToLine(savedLine) }
                }
            }
        }
        if (savedMax && ::hiaiCodeVessel.isInitialized) {
            isCodeVesselMaximized = true
            hiaiCodeVessel.setMaximizedState(true)
            applyVesselMax90(true)
        }
    }

    override fun onPause() {
        saveSessionState()
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        saveSessionState()
        if (::hiaiCodeVessel.isInitialized && isCodeVesselMaximized) {
            isCodeVesselMaximized = false
            hiaiCodeVessel.setMaximizedState(false)
            applyVesselMax90(false)
            applyMaximizedComfortMode(false)
            return
        }
        super.onBackPressed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        com.palmace.jkapk.app.ai.OllamaCrashDump.install(this) { window?.decorView }


        hardenScrollbars(findViewById(android.R.id.content))
        bindViews()
        setupListeners()
        observeEditorState()
        observeBuildState()

        tvProjectsRoot.text = "Directorio: ${app.projectsDirectory.absolutePath}"
        setupEmeraldDrawerAndAiChat()
        setupFlaiDrawerOverlay()
        wireFlaiHostPanelCallbacks()
        ensureStorageAccessAndLoadProjects()
    }

    override fun onStart() {
        super.onStart()
        Intent(this, BuildService::class.java).also { intent ->
            bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    override fun onResume() {
        super.onResume()
        if (awaitingStoragePermission) {
            awaitingStoragePermission = false
            window.decorView.postDelayed({
                if (hasAllFilesAccess()) {
                    ensureStorageAccessAndLoadProjects()
                } else {
                    tvBuildStatus.text = "Estado: Permiso pendiente (reintenta desde Ajustes si hace falta)"
                }
            }, 350L)
        }
    }

    private fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    private fun ensureStorageAccessAndLoadProjects() {
        if (!hasAllFilesAccess() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            awaitingStoragePermission = true
            tvBuildStatus.text = "Estado: Concede permiso 'Acceso a todos los archivos' en Ajustes"
            Toast.makeText(
                this,
                "Activa 'Permitir acceso a todos los archivos' para leer Jkapkprojects",
                Toast.LENGTH_LONG
            ).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching {
                startActivity(intent)
            }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
            return
        }

        runCatching {
            val existing = app.projectScanner.discoverProjects(app.projectsDirectory).firstOrNull()
            if (existing != null) {
                selectProject(existing)
            }
        }.onFailure { err ->
            tvBuildStatus.text = "Estado: Error de acceso a proyectos (${err.message})"
        }
    }

    override fun onStop() {
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        editorJob?.cancel()
        buildJob?.cancel()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        tvProjectsRoot = findViewById(R.id.tvProjectsRoot)
        etProjectName = findViewById(R.id.etProjectName)
        etPackageName = findViewById(R.id.etPackageName)
        etProjectPurpose = findViewById(R.id.etProjectPurpose)
        btnCreateKotlin = findViewById(R.id.btnCreateKotlin)
        btnCreateJava = findViewById(R.id.btnCreateJava)
        tvActiveProject = findViewById(R.id.tvActiveProject)
        btnPickProject = findViewById(R.id.btnPickProject)
        btnPickFile = findViewById(R.id.btnPickFile)
        btnSaveFile = findViewById(R.id.btnSaveFile)
        tvActiveFile = findViewById(R.id.tvActiveFile)
        hiaiCodeVessel = findViewById(R.id.hiaiCodeVessel)
        hiaiCodeVessel.setCallbacks(
            onSourceChanged = { updatedText, cursorPos ->
                editorController.onTextChanged(updatedText, cursorPos)
            },
            onToggleMaximize = {
                val nextMax = !isCodeVesselMaximized
                isCodeVesselMaximized = nextMax
                hiaiCodeVessel.setMaximizedState(nextMax)
                applyVesselMax90(nextMax)
            },
            aiPatchProvider = com.palmace.hiai.HiaiAiPatchProvider { block, instruction, diagnosticSummary, onResult ->
                uiScope.launch(Dispatchers.IO) {
                    val cfg = com.palmace.jkapk.app.ai.AiConfigStore(applicationContext).currentConfig()
                    val client = com.palmace.jkapk.app.ai.UnifiedAiChatClient()
                    val prompt = buildString {
                        appendLine("Genera únicamente el código Kotlin/XML corregido para reemplazar este bloque.")
                        appendLine("Bloque: ${block.title} (${block.kind}) líneas ${block.startLine}..${block.endLine}")
                        if (!diagnosticSummary.isNullOrBlank()) {
                            appendLine("Diagnóstico: $diagnosticSummary")
                        }
                        appendLine("Instrucción: $instruction")
                        appendLine("Código actual:")
                        appendLine("```")
                        appendLine(block.code)
                        appendLine("```")
                    }
                    val res = client.sendMessage(
                        config = cfg,
                        history = emptyList<com.palmace.jkapk.app.ai.AiChatMessage>(),
                        userPrompt = prompt,
                        currentAttachments = emptyList(),
                        extraContext = null
                    )
                    when (res) {
                        is com.palmace.jkapk.app.ai.AiChatResult.Success -> {
                            val cleanCode = res.text
                                .replace(Regex("^```[a-zA-Z0-9_-]*\\n?"), "")
                                .replace(Regex("\\n?```$"), "")
                                .trim()
                            onResult(
                                Result.success(
                                    com.palmace.hiai.HiaiBlockPatch(
                                        targetBlock = block,
                                        proposedCode = cleanCode.ifEmpty { block.code },
                                        rationale = "Propuesta de ${res.provider.displayName} (${res.model})"
                                    )
                                )
                            )
                        }
                        is com.palmace.jkapk.app.ai.AiChatResult.Error -> {
                            onResult(Result.failure(IllegalStateException(res.message)))
                        }
                    }
                }
            }
        )
        btnBuild = findViewById(R.id.btnBuild)
        btnCancel = findViewById(R.id.btnCancel)
        btnCleanBuild = Button(this).apply {
            text = "Clean Build"
        }
        (btnCancel.parent as? LinearLayout)?.let { parentLayout ->
            val idx = parentLayout.indexOfChild(btnCancel)
            if (idx >= 0) {
                parentLayout.addView(btnCleanBuild, idx + 1)
            } else {
                parentLayout.addView(btnCleanBuild)
            }
        }

        btnInstallApk = findViewById(R.id.btnInstallApk)
        tvBuildStatus = findViewById(R.id.tvBuildStatus)
        progressBuild = findViewById(R.id.progressBuild)
        containerDiagnostics = findViewById(R.id.containerDiagnostics)
        btnCopyLogs = findViewById(R.id.btnCopyLogs)
        tvLogs = findViewById(R.id.tvLogs)
    }

    private fun setupListeners() {
        btnCreateKotlin.setOnClickListener { createNewProject(ProjectLanguage.KOTLIN) }
        btnCreateJava.setOnClickListener { createNewProject(ProjectLanguage.JAVA) }
        btnCopyLogs.setOnClickListener { copyBuildLogsToClipboard() }

        btnPickProject.setOnClickListener {
            showProjectsDialog()
        }
        btnImportAndroidJar = findViewById(R.id.btnImportAndroidJar)
        btnLibraryDosageMode = findViewById(R.id.btnLibraryDosageMode)
        btnBuildMode = findViewById(R.id.btnBuildMode)
        applyVioletGradientStyle(btnLibraryDosageMode)
        applyVioletGradientStyle(btnBuildMode)
        refreshModeButtons()

        btnImportAndroidJar.setOnClickListener {
            importAndroidJar()
        }


        btnPickFile.setOnClickListener {
            val ws = activeWorkspace
            if (ws == null) {
                Toast.makeText(this, "Selecciona o crea un proyecto primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showProjectFilesDialog(ws)
        }

        btnSaveFile.setOnClickListener {
            val ws = activeWorkspace ?: return@setOnClickListener
            val activeTab = editorController.uiState.value.activeTab
            val currentText = activeTab?.content.orEmpty()
            val cursorPos = activeTab?.cursorIndex?.coerceAtLeast(0) ?: 0
            editorController.onTextChanged(currentText, cursorPos)
            editorController.saveActiveTab(ws)
            Toast.makeText(this, "Archivo guardado", Toast.LENGTH_SHORT).show()
        }

        btnBuild.setOnClickListener {
            val ws = activeWorkspace
            if (ws == null) {
                Toast.makeText(this, "Crea o selecciona un proyecto primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val activeTab = editorController.uiState.value.activeTab
            val currentText = activeTab?.content.orEmpty()
            val cursorPos = activeTab?.cursorIndex?.coerceAtLeast(0) ?: 0
            editorController.onTextChanged(currentText, cursorPos)
            editorController.saveActiveTab(ws)

            val serviceIntent = Intent(this, BuildService::class.java).apply {
                action = BuildService.ACTION_START_BUILD
                putExtra(BuildService.EXTRA_PROJECT_NAME, ws.name)
            }
            getSharedPreferences("jkapk_prefs", MODE_PRIVATE)
                .edit()
                .putString("build_mode", selectedBuildMode.name)
                .apply()
            serviceIntent.putExtra("extra_build_mode", selectedBuildMode.name)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        }

        btnLibraryDosageMode.setOnClickListener {
            val ws = activeWorkspace
            if (ws == null) {
                Toast.makeText(this, "Crea o selecciona un proyecto primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val nextMode = if (ws.libraryMode == LibraryMode.LOCAL_LIBS) {
                LibraryMode.MAVEN_DOSIFIED
            } else {
                LibraryMode.LOCAL_LIBS
            }
            val updated = ws.copy(libraryMode = nextMode).apply { saveMetadata() }
            activeWorkspace = updated
            refreshModeButtons()

            if (nextMode == LibraryMode.MAVEN_DOSIFIED) {
                Toast.makeText(
                    this,
                    "Modo: ${nextMode.displayName} (${updated.dependencies.size} dep(s) en jkapk.json)",
                    Toast.LENGTH_SHORT
                ).show()
            } else if (updated.dependencies.isNotEmpty()) {
                AlertDialog.Builder(this)
                    .setTitle("Descargar librerías a libs/")
                    .setMessage(
                        "Se detectaron ${updated.dependencies.size} dependencia(s) en el proyecto. " +
                            "¿Descargarlas directamente en ${updated.libsDir.name}/ para usar modo local?"
                    )
                    .setPositiveButton("Descargar a libs/") { _, _ ->
                        Toast.makeText(
                            this,
                            "Descargando ${updated.dependencies.size} librería(s) a ${updated.libsDir.name}/...",
                            Toast.LENGTH_SHORT
                        ).show()
                        uiScope.launch(Dispatchers.IO) {
                            val summary = ProjectLibsDownloader.downloadDependenciesToLibs(
                                workspace = updated,
                                cacheRoots = listOf(cacheDir, File(cacheDir, "dosified-maven"))
                            )
                            runOnUiThread {
                                val msg = "Listo: ${summary.downloaded.size} bajada(s), " +
                                    "${summary.skippedExisting.size} ya en libs/, " +
                                    "${summary.failed.size} sin resolver"
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton("Solo cambiar modo") { _, _ ->
                        Toast.makeText(
                            this,
                            "Modo de librerías: ${nextMode.displayName}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .show()
            } else {
                Toast.makeText(
                    this,
                    "Modo de librerías: ${nextMode.displayName}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        btnBuildMode.setOnClickListener {
            selectedBuildMode = if (selectedBuildMode == BuildMode.RECENT_CHANGES) {
                BuildMode.FULL_REBUILD
            } else {
                BuildMode.RECENT_CHANGES
            }
            getSharedPreferences("jkapk_prefs", MODE_PRIVATE)
                .edit()
                .putString("build_mode", selectedBuildMode.name)
                .apply()
            refreshModeButtons()
            val label = if (selectedBuildMode == BuildMode.RECENT_CHANGES) {
                "Solo cambios recientes"
            } else {
                "Completa desde cero"
            }
            Toast.makeText(this, "Modo de compilación: $label", Toast.LENGTH_SHORT).show()
        }

        btnCleanBuild.setOnClickListener {
            val ws = activeWorkspace
            if (ws == null) {
                Toast.makeText(this, "Selecciona o crea un proyecto primero", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val baseDir: File = ws.rootDir
            tvBuildStatus.text = "Estado: Limpiando carpeta build..."
            uiScope.launch {
                val targets = listOf<File>(
                    File(baseDir, "build"),
                    File(baseDir, ".jkapk"),
                    File(baseDir, "work")
                )
                var deletedDirs = 0
                targets.forEach { dir ->
                    if (dir.exists()) {
                        dir.deleteRecursively()
                        deletedDirs++
                    }
                }
                baseDir.listFiles()?.filter { f -> f.isDirectory && f.name.startsWith("build") }?.forEach { extra ->
                    extra.deleteRecursively()
                    deletedDirs++
                }
                val finalCount = deletedDirs
                runOnUiThread {
                    tvBuildStatus.text = "Estado: Clean Build listo ($finalCount carpeta(s) eliminada(s))"
                    Toast.makeText(this@MainActivity, "Clean Build completado", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnCancel.setOnClickListener {
            app.buildSessionController.cancelBuild()
        }

        btnInstallApk.setOnClickListener {
            val apkFile = app.buildSessionController.uiState.value.outputApk
            if (apkFile == null || !apkFile.exists()) {
                Toast.makeText(this, "No hay un APK compilado disponible", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            runCatching {
                val installIntent = app.createInstallApkIntent(this, apkFile)
                startActivity(installIntent)
            }.onFailure { err ->
                Toast.makeText(
                    this,
                    "Error al preparar instalación: ${err.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun animateCopyButtonFeedback(copiedOk: Boolean) {
        val originalTint = btnCopyLogs.backgroundTintList
        val feedbackColor = if (copiedOk) 0xFF2E7D32.toInt() else 0xFFC62828.toInt()
        val originalText = btnCopyLogs.text

        btnCopyLogs.animate().cancel()
        btnCopyLogs.scaleX = 0.95f
        btnCopyLogs.scaleY = 0.95f
        btnCopyLogs.backgroundTintList = android.content.res.ColorStateList.valueOf(feedbackColor)
        btnCopyLogs.text = if (copiedOk) "Copiado" else "Sin log"

        btnCopyLogs.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .setDuration(180L)
            .start()

        btnCopyLogs.postDelayed({
            btnCopyLogs.backgroundTintList = originalTint
            btnCopyLogs.text = originalText
        }, 800L)
    }


    private fun applyVesselMax90(maximized: Boolean) {
        if (!::hiaiCodeVessel.isInitialized) return
        val lp = hiaiCodeVessel.layoutParams ?: return
        val metrics = resources.displayMetrics
        lp.height = if (maximized) {
            (metrics.heightPixels * 0.90f).toInt().coerceAtLeast(360)
        } else {
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        }
        hiaiCodeVessel.minimumHeight = 0
        hiaiCodeVessel.layoutParams = lp
        isCodeVesselMaximized = maximized
        var parentView = hiaiCodeVessel.parent
        while (parentView != null) {
            parentView.requestDisallowInterceptTouchEvent(maximized)
            parentView = parentView.parent
        }
        hiaiCodeVessel.post { hiaiCodeVessel.requestLayout() }
    }


    private fun openIndependentEditor(targetLine: Int, nodeId: String? = null) {
        val activeTab = editorController.uiState.value.activeTab
        val filePath = activeTab?.file?.absolutePath
            ?: activeWorkspace?.rootDir?.walkTopDown()?.firstOrNull { it.isFile && it.extension in setOf("kt", "java", "xml", "gradle", "kts") }?.absolutePath
            ?: run {
                android.widget.Toast.makeText(this, "FLAI: sin archivo activo para editor aislado", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        val intent = com.palmace.hiai.HiaiEditorActivity.newIntent(
            context = this,
            filePath = filePath,
            targetLine = targetLine.coerceAtLeast(1),
            nodeId = nodeId
        )
        runCatching {
            startActivityForResult(intent, REQ_HIAI_EDITOR)
        }.onFailure {
            if (::hiaiCodeVessel.isInitialized) {
                hiaiCodeVessel.post { hiaiCodeVessel.jumpToLine(targetLine) }
            }
        }
    }

    private fun scrollToLogsWithoutBlur() {
        currentFocus?.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        if (!::tvLogs.isInitialized) return
        val scroll = findScrollParent(tvLogs) ?: findScrollParent(hiaiCodeVessel)
        tvLogs.post {
            if (scroll != null) {
                val targetY = (tvLogs.top - (scroll.height * 0.25f).toInt()).coerceAtLeast(0)
                scroll.smoothScrollTo(0, targetY)
            }
        }
    }

    private fun copyBuildLogsToClipboard() {
        val logText = tvLogs.text?.toString().orEmpty()
        if (logText.isBlank()) {
            animateCopyButtonFeedback(copiedOk = false)
            Toast.makeText(this, "No hay logs para copiar", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("JKAPK Build Log", logText))
        animateCopyButtonFeedback(copiedOk = true)
        Toast.makeText(this, "Log copiado al portapapeles", Toast.LENGTH_SHORT).show()
    }

    private fun showProjectsDialog() {
        val projects = app.projectScanner.discoverProjects(app.projectsDirectory)
        if (projects.isEmpty()) {
            Toast.makeText(
                this,
                "No se encontraron proyectos en ${app.projectsDirectory.name}",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val labels = projects.map { "${it.name} (${it.packageName})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Seleccionar proyecto")
            .setItems(labels) { _, which ->
                val chosen = projects.getOrNull(which) ?: return@setItems
                selectProject(chosen)
            }
            .show()
    }

    private fun createNewProject(language: ProjectLanguage) {
        val rawName = etProjectName.text?.toString()?.trim().orEmpty().ifEmpty { "DemoApp" }
        val rawPkg = etPackageName.text?.toString()?.trim().orEmpty().ifEmpty { "com.palmace.demo" }

        runCatching {
            val rawPurpose = etProjectPurpose.text?.toString()?.trim().orEmpty()
            val workspace = app.templateGenerator.createProject(
                parentDir = app.projectsDirectory,
                projectName = rawName,
                packageName = rawPkg,
                language = language,
                purpose = rawPurpose
            )
            selectProject(workspace)
            Toast.makeText(
                this,
                "Proyecto '${workspace.name}' creado en ${app.projectsDirectory.name}",
                Toast.LENGTH_SHORT
            ).show()
        }.onFailure { err ->
            Toast.makeText(
                this,
                err.message ?: "No se pudo crear el proyecto",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun selectProject(workspace: ProjectWorkspace) {
        activeWorkspace = workspace
        tvActiveProject.text = "Proyecto activo: ${workspace.name} (${workspace.packageName})"
        refreshModeButtons()
        val entries = app.projectScanner.listSourceAndResFiles(workspace)
        val defaultEntry = entries.firstOrNull { it.extension == "kt" || it.extension == "java" }
            ?: entries.firstOrNull()
        if (defaultEntry != null) {
            editorController.openFile(workspace, defaultEntry.file)
        }
    }

    private fun showProjectFilesDialog(workspace: ProjectWorkspace) {
        val managerUi = com.palmace.jkapk.app.ui.project.AiProjectManagerUi(
            context = this,
            scanner = app.projectScanner,
            onOpenFile = { ws, file -> editorController.openFile(ws, file) },
            onWorkspaceUpdated = { updatedWs ->
                activeWorkspace = updatedWs
                tvActiveProject.text = "Proyecto activo: ${updatedWs.name} (${updatedWs.packageName})"
                refreshModeButtons()
            },
            onLogMessage = { msg -> android.util.Log.i("JKAPK-AI", msg); runOnUiThread { tvLogs.append("\n$msg") } }
        )
        managerUi.showTreeAndAiDialog(workspace, technicalMode = false)
    }


    private fun observeEditorState() {
        editorJob?.cancel()
        editorJob = uiScope.launch {
            editorController.uiState.collect { state ->
                runOnUiThread {
                val activeTab = state.activeTab
                if (activeTab == null) {
                    tvActiveFile.text = "Archivo: ninguno"
                    btnSaveFile.isEnabled = false
                } else {
                    val dirtyMark = if (activeTab.isDirty) " *" else ""
                    tvActiveFile.text = "Archivo: ${activeTab.relativePath}$dirtyMark"
                    btnSaveFile.isEnabled = activeTab.isDirty
                    val diagLines = state.activeMarkers.map { it.line }.toSet()
                    val diagSummary = state.activeMarkers.firstOrNull()?.let { m ->
                        "L${m.line}:${m.column} ${m.message}"
                    }
                    hiaiCodeVessel.bindFile(
                        fileName = activeTab.title,
                        source = activeTab.content,
                        cursorIndex = activeTab.cursorIndex,
                        diagnosticLines = diagLines,
                        diagnosticSummary = diagSummary
                    )
                }
                val jump = state.pendingJump
                if (jump != null) {
                    hiaiCodeVessel.jumpToLine(jump.line)
                    editorController.consumePendingJump()
                }
                }
            }
        }
    }

    private fun observeBuildState() {
        buildJob?.cancel()
        buildJob = uiScope.launch {
            app.buildSessionController.uiState.collect { state ->
                runOnUiThread {
                tvBuildStatus.text = "Estado: ${state.statusBanner}"
                progressBuild.max = state.totalStages.coerceAtLeast(1)
                progressBuild.progress = state.stageIndex.coerceAtLeast(0)

                btnBuild.isEnabled = !state.isBuilding
                btnCancel.isEnabled = state.isBuilding

                val apk = state.outputApk
                btnInstallApk.isEnabled = !state.isBuilding && apk != null && apk.exists()

                val ws = activeWorkspace
                if (ws != null) {
                    editorController.applyDiagnostics(ws, state.diagnostics)
                }

                renderDiagnosticsList(state.diagnostics)
                tvLogs.text = state.logs.takeLast(35).joinToString("\n")
                }
            }
        }
    }

    private fun renderDiagnosticsList(diagnostics: List<BuildDiagnostic>) {
        containerDiagnostics.removeAllViews()
        if (diagnostics.isEmpty()) {
            val emptyView = TextView(this).apply {
                text = "Sin diagnósticos"
            }
            containerDiagnostics.addView(emptyView)
            return
        }

        for (diag in diagnostics) {
            val sev = when (diag.severity) {
                Severity.ERROR -> "ERROR"
                Severity.WARNING -> "WARN"
                Severity.INFO -> "INFO"
            }
            val src = diag.source
            val loc = if (src != null) {
                "${src.relativePath}:${src.line ?: 1}:${src.column ?: 1}"
            } else {
                diag.stage.name
            }
            val itemView = TextView(this).apply {
                text = "[$sev] $loc — ${diag.message}"
                setPadding(0, 6, 0, 6)
                setOnClickListener {
                    val ws = activeWorkspace ?: return@setOnClickListener
                    editorController.jumpToDiagnostic(ws, diag)
                }
            }
            containerDiagnostics.addView(itemView)
        }
    }



    companion object {
        private const val REQUEST_PICK_CHAT_IMAGE = 9002
        private const val REQUEST_PICK_CHAT_FILE = 9003
        private const val REQUEST_IMPORT_ANDROID_JAR = 1001
    }

    private fun importAndroidJar() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQUEST_IMPORT_ANDROID_JAR)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_HIAI_EDITOR && resultCode == RESULT_OK && data != null) {
            val lastLine = data.getIntExtra(com.palmace.hiai.HiaiEditorActivity.RESULT_LAST_LINE, 1).coerceAtLeast(1)
            val modified = data.getBooleanExtra(com.palmace.hiai.HiaiEditorActivity.RESULT_MODIFIED, false)
            if (modified) {
                activeWorkspace?.let { ws ->
                    val path = editorController.uiState.value.activeTab?.file?.absolutePath
                    if (!path.isNullOrBlank()) {
                        runCatching { editorController.openFile(ws, java.io.File(path)) }
                    }
                }
            }
            returningFromIndependentEditor = true
            flaiHostPanel?.highlightLine(lastLine)
            window.decorView.postDelayed({ returningFromIndependentEditor = false }, 350L)
            return
        }

        super.onActivityResult(requestCode, resultCode, data)
        if ((requestCode == REQUEST_PICK_CHAT_IMAGE || requestCode == REQUEST_PICK_CHAT_FILE) && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            val isImg = requestCode == REQUEST_PICK_CHAT_IMAGE
            runOnUiThread { activeChatController?.setLoadingAttachment(true) }
            uiScope.launch(Dispatchers.IO) {
                try {
                runCatching {
                    val mime = contentResolver.getType(uri) ?: if (isImg) "image/jpeg" else "text/plain"
                    val queriedName = contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) cursor.getString(idx) else null
                        } else {
                            null
                        }
                    }
                    val name = queriedName?.takeIf { it.isNotBlank() }
                        ?: uri.lastPathSegment?.substringAfterLast("/")?.substringAfterLast(":")
                        ?: if (isImg) "imagen.jpg" else "archivo.txt"
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: contentResolver.openAssetFileDescriptor(uri, "r")?.createInputStream()?.use { it.readBytes() }
                            ?: ByteArray(0)
                        if (bytes.isEmpty()) {
                            throw IllegalStateException("El archivo o imagen está vacío o no se pudo leer")
                        }
                    val attachment = if (isImg) {
                        val safeImgBytes = if (bytes.size > 1_200_000) bytes.take(1_200_000).toByteArray() else bytes
                        val b64 = Base64.encodeToString(safeImgBytes, Base64.NO_WRAP)
                        AiAttachment(
                            id = java.util.UUID.randomUUID().toString(),
                            displayName = name,
                            mimeType = mime,
                            isImage = true,
                            base64Data = b64,
                            sizeBytes = bytes.size.toLong()
                        )
                    } else {
                        val textContent = String(bytes.take(40_000).toByteArray(), Charsets.UTF_8)
                        AiAttachment(
                            id = java.util.UUID.randomUUID().toString(),
                            displayName = name,
                            mimeType = mime,
                            isImage = false,
                            textPreview = if (com.palmace.jkapk.app.ai.isZipAttachment(name, mime)) {
                                com.palmace.jkapk.app.ai.extractZipSummaryForAi(bytes, name)
                            } else {
                                textContent
                            },
                            sizeBytes = bytes.size.toLong()
                        )
                    }
                    runOnUiThread {
                        activeChatController?.addAttachment(attachment)
                        Toast.makeText(this@MainActivity, "✓ Archivo subido por completo: $name", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure { err ->
                    runOnUiThread {
                        activeChatController?.setLoadingAttachment(false)
                        Toast.makeText(this@MainActivity, "No se pudo adjuntar: ${err.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                } finally {
                    runOnUiThread { activeChatController?.setLoadingAttachment(false) }
                }
            }
            return
        }
        if (requestCode == REQUEST_IMPORT_ANDROID_JAR && resultCode == RESULT_OK) {
            data?.data?.let { uri ->
                uiScope.launch(Dispatchers.IO) {
                    try {
                        val targetDir = File(filesDir, "android-sdk/platforms/android-34")
                        targetDir.mkdirs()
                        val targetFile = File(targetDir, "android.jar")
                        contentResolver.openInputStream(uri)?.use { input ->
                            targetFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "android.jar importado correctamente", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "Error importando android.jar: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }


    private fun applyVioletGradientStyle(button: Button) {
        button.setBackgroundResource(R.drawable.bg_violet_gradient)
        if (button is com.google.android.material.button.MaterialButton) {
            button.backgroundTintList = null
        } else {
            button.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
        }
    }

    private fun refreshModeButtons() {
        val libMode = activeWorkspace?.libraryMode ?: LibraryMode.LOCAL_LIBS
        btnLibraryDosageMode.text = "Librerías: ${libMode.displayName}"
        val buildLabel = if (selectedBuildMode == BuildMode.RECENT_CHANGES) {
            "Solo cambios recientes"
        } else {
            "Completa desde cero"
        }
        btnBuildMode.text = "Build: $buildLabel"
    }



    private fun applyMaximizedComfortMode(maximized: Boolean) {
        val scroll = findScrollParent(hiaiCodeVessel) ?: return
        val container = scroll.getChildAt(0) as? android.view.ViewGroup ?: return
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            val containsVessel = containsView(child, hiaiCodeVessel)
            if (!containsVessel) {
                child.visibility = if (maximized) android.view.View.GONE else android.view.View.VISIBLE
            }
        }
        findVesselEditText(hiaiCodeVessel)?.let { enableHorizontalScrollOnEditor(it) }
    }

    private fun containsView(root: android.view.View, target: android.view.View): Boolean {
        if (root === target) return true
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                if (containsView(root.getChildAt(i), target)) return true
            }
        }
        return false
    }

    private fun setupFlaiDrawerOverlay() {
        val rootFrame = findViewById<View>(R.id.drawerLayout) as? FrameLayout ?: return
        if (flaiHostPanel != null) return

        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val panelWidth = (resources.displayMetrics.widthPixels * 0.80f).toInt().coerceAtLeast(dp(260))

        val panel = FlaiHostPanel(this).apply {
            visibility = View.GONE
            elevation = dp(12).toFloat()
            setBridge(object : FlaiBridge {
                override fun onNodeSelected(node: FlaiNode) {
                    canvasView.highlightNodeById(node.id)
                    runCatching {
                        applyAccurateFlaiRangeHighlight(node.startLine, node.endLine, scrollTop = true)
                    }
                    android.widget.Toast.makeText(
                        this@MainActivity,
                        "L${node.startLine}..${node.endLine}",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }

                override fun onNodeLongPress(node: FlaiNode) {
                    canvasView.clearActiveHighlight()
                    runCatching {
                        applyAccurateFlaiRangeHighlight(node.startLine, node.endLine, scrollTop = true)
                    }
                    resetXrayAlpha()
                    visibility = View.GONE
                }

                override fun onActiveLineChanged(line: Int) {
                    highlightLine(line)
                }

                override fun onRequestAiFill(graph: FlaiGraph) {
                    val summary = buildString {
                        appendLine("Mapa FLAI de ${graph.filePath.ifBlank { "archivo actual" }}:")
                        appendLine("Balance llaves: ${graph.braceSummary}")
                        graph.nodes.take(25).forEach { n ->
                            appendLine("- [${n.kind.name}] ${n.label} (L${n.startLine}..${n.endLine})")
                        }
                    }
                    dispatchFlaiGraphToAi(summary)
                }
            })
            onCloseRequested = { visibility = View.GONE }
        }

        val panelLp = FrameLayout.LayoutParams(panelWidth, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END)
        rootFrame.addView(panel, panelLp)
        flaiHostPanel = panel
        panel.onLineJumpRequested = { targetLine ->
            if (targetLine > 0 && !returningFromIndependentEditor) {
                openIndependentEditor(targetLine)
            }
        }

        val tab = android.widget.TextView(this).apply {
            text = "FLAI"
            textSize = 11f
            setTextColor(android.graphics.Color.parseColor("#ECF6F2"))
            setBackgroundColor(android.graphics.Color.parseColor("#1F5243"))
            setPadding(dp(8), dp(14), dp(8), dp(14))
            elevation = dp(10).toFloat()
            setOnClickListener {
                val willShow = panel.visibility != View.VISIBLE
                panel.visibility = if (willShow) View.VISIBLE else View.GONE
                if (willShow) {
                    populateFlaiFileTree()
                    wireFlaiHostPanelCallbacks()
                    runCatching { populateFlaiFileTree() }
                    syncFlaiFromCurrentEditor()
                }
            }
        }
        val tabLp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL)
        rootFrame.addView(tab, tabLp)
        flaiToggleTab = tab
    }


    private fun findVesselEditText(view: android.view.View): android.widget.EditText? {
        if (view is android.widget.EditText) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findVesselEditText(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }


    private fun dpToPx(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun findScrollParent(view: android.view.View?): android.widget.ScrollView? {
        var cur = view?.parent
        while (cur != null) {
            if (cur is android.widget.ScrollView) return cur
            cur = cur.parent
        }
        return null
    }


    private var stickyHighlightActive = false
    private var lastScrollX = Int.MIN_VALUE
    private var lastScrollY = Int.MIN_VALUE

    private fun clearStickyEditorHighlight() {
        if (!stickyHighlightActive) return
        stickyHighlightActive = false
        val editor = findVesselEditText(hiaiCodeVessel) ?: return
        val pos = editor.selectionStart.coerceIn(0, editor.text?.length ?: 0)
        editor.setSelection(pos, pos)
    }

    private fun attachScrollClearListener(editor: android.widget.EditText) {
        if (editor.getTag(0x5F484C31) == true) return
        editor.setTag(0x5F484C31, true)
        lastScrollX = editor.scrollX
        lastScrollY = editor.scrollY

        editor.setOnScrollChangeListener { _, scrollX, scrollY, oldScrollX, oldScrollY ->
            if (scrollX != oldScrollX || scrollY != oldScrollY) {
                clearStickyEditorHighlight()
            }
        }
        val parent = editor.parent
        if (parent is android.view.View) {
            parent.setOnScrollChangeListener { _, scrollX, scrollY, oldScrollX, oldScrollY ->
                if (scrollX != oldScrollX || scrollY != oldScrollY) {
                    clearStickyEditorHighlight()
                }
            }
        }
        val scrollParent = findScrollParent(editor)
        if (scrollParent != null && scrollParent !== parent) {
            scrollParent.setOnScrollChangeListener { _, scrollX, scrollY, oldScrollX, oldScrollY ->
                if (scrollX != oldScrollX || scrollY != oldScrollY) {
                    clearStickyEditorHighlight()
                }
            }
        }
    }

    private var flaiLineDelta: Int = 0
    private var flaiSpan: android.text.style.BackgroundColorSpan? = null

    private fun computeLineRangeOffsets(text: String, startLine: Int, endLine: Int): Pair<Int, Int> {
        if (text.isEmpty()) return 0 to 0
        val lineStarts = ArrayList<Int>(256)
        val lineEnds = ArrayList<Int>(256)
        var i = 0
        var lineStart = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\n') {
                val lineEnd = if (i > lineStart && text[i - 1] == '\r') i - 1 else i
                lineStarts.add(lineStart)
                lineEnds.add(lineEnd)
                lineStart = i + 1
            }
            i++
        }
        lineStarts.add(lineStart)
        lineEnds.add(text.length)

        val totalLines = lineStarts.size
        val adjStart = (startLine + flaiLineDelta).coerceIn(1, totalLines)
        val rawEnd = if (endLine >= startLine) endLine else startLine
        val adjEnd = (rawEnd + flaiLineDelta).coerceIn(adjStart, totalLines)

        val sOff = lineStarts[adjStart - 1].coerceIn(0, text.length)
        val eOff = lineEnds[adjEnd - 1].coerceIn(sOff, text.length)
        return sOff to eOff
    }

    private fun applyAccurateFlaiRangeHighlight(startLine: Int, endLine: Int, scrollTop: Boolean) {
        val editor = findVesselEditText(hiaiCodeVessel) ?: return
        val editable = editor.text as? android.text.Editable ?: return
        val text = editable.toString()
        if (text.isEmpty()) return

        val (sOff, eOff) = computeLineRangeOffsets(text, startLine, endLine)

        flaiSpan?.let { editable.removeSpan(it) }
        val span = android.text.style.BackgroundColorSpan(
            android.graphics.Color.parseColor("#6600FF9D")
        )
        if (eOff > sOff) {
            editable.setSpan(span, sOff, eOff, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            editable.setSpan(span, sOff, (sOff + 1).coerceAtMost(text.length), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        flaiSpan = span

        editor.post {
            val safeStart = sOff.coerceIn(0, editable.length)
            val safeEnd = eOff.coerceIn(safeStart, editable.length)
            editor.setSelection(safeStart, safeEnd)
            val layout = editor.layout ?: return@post
            val lineIdx = layout.getLineForOffset(safeStart).coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
            val topY = (layout.getLineTop(lineIdx) + editor.compoundPaddingTop).coerceAtLeast(0)
            if (scrollTop) {
                val hScroll = editor.parent as? android.widget.HorizontalScrollView
                hScroll?.scrollTo(hScroll.scrollX, topY)
                editor.scrollTo(editor.scrollX, topY)
            }
        }
    }

    private fun selectVesselLineRange(startLine: Int, endLine: Int) {
        val editor = findVesselEditText(hiaiCodeVessel) ?: return
        val text = editor.text?.toString().orEmpty()
        if (text.isEmpty()) return
        val lines = text.lines()
        val sIdx = (startLine - 1).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val eIdx = (endLine - 1).coerceIn(sIdx, (lines.size - 1).coerceAtLeast(0))
        val startOffset = lines.take(sIdx).sumOf { it.length + 1 }.coerceIn(0, text.length)
        val endOffset = (lines.take(eIdx + 1).sumOf { it.length + 1 } - 1).coerceIn(startOffset, text.length)
        editor.post {
            attachScrollClearListener(editor)
            stickyHighlightActive = true
            editor.requestFocus()
            editor.setSelection(startOffset, endOffset)
        }
    }

    private fun clearVesselLineSelection(startLine: Int) {
        stickyHighlightActive = false
        val editor = findVesselEditText(hiaiCodeVessel) ?: return
        val text = editor.text?.toString().orEmpty()
        if (text.isEmpty()) return
        val lines = text.lines()
        val sIdx = (startLine - 1).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val startOffset = lines.take(sIdx).sumOf { it.length + 1 }.coerceIn(0, text.length)
        editor.post {
            editor.requestFocus()
            editor.setSelection(startOffset, startOffset)
        }
    }

    private fun jumpVesselToLine(lineNumber: Int) {
        val editor = findVesselEditText(hiaiCodeVessel) ?: return
        val text = editor.text?.toString().orEmpty()
        if (text.isEmpty()) return

        val lines = text.lines()
        val safeLine = (lineNumber - 1).coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val offset = lines.take(safeLine).sumOf { it.length + 1 }.coerceIn(0, text.length)

        editor.post {
            enableHorizontalScrollOnEditor(editor)
            val layout = editor.layout ?: return@post
            val lineIdx = layout.getLineForOffset(offset).coerceIn(0, (layout.lineCount - 1).coerceAtLeast(0))
            val lineCenter = ((layout.getLineTop(lineIdx) + layout.getLineBottom(lineIdx)) / 2) + editor.compoundPaddingTop
            val visibleH = editor.height.takeIf { it > 0 } ?: dpToPx(240)
            val targetY = (lineCenter - (visibleH / 2)).coerceAtLeast(0)

            val parentScroll = findScrollParent(editor)
            if (parentScroll != null && parentScroll !== editor.parent) {
                val editorTopInScroll = editor.top.coerceAtLeast(0)
                parentScroll.smoothScrollTo(0, (editorTopInScroll + targetY - (parentScroll.height / 3)).coerceAtLeast(0))
            } else {
                editor.scrollTo(0, targetY)
            }
        }
    }


    private fun enableHorizontalScrollOnEditor(editor: android.widget.EditText) {
        editor.setHorizontallyScrolling(true)
        editor.isHorizontalScrollBarEnabled = true
        val hScroll = editor.parent as? android.widget.HorizontalScrollView
        if (hScroll != null) {
            hScroll.isHorizontalScrollBarEnabled = true
            hScroll.isFillViewport = false
            val maxLineWidth = runCatching {
                val lines = editor.text?.toString().orEmpty().lines()
                val longest = lines.maxByOrNull { it.length }.orEmpty()
                editor.paint.measureText(longest) + dpToPx(64)
            }.getOrDefault(0f)
            val targetW = maxLineWidth.toInt().coerceAtLeast(hScroll.width)
            if (targetW > hScroll.width && hScroll.width > 0) {
                editor.minimumWidth = targetW
            }
        }
        attachEmeraldGutterBand(editor)
    }

    private fun attachEmeraldGutterBand(editor: android.widget.EditText) {
        runCatching {
            val host = (hiaiCodeVessel as? android.view.ViewGroup)
                ?: ((editor.parent as? android.widget.HorizontalScrollView)?.parent as? android.view.ViewGroup)
                ?: return
            if (host is android.widget.HorizontalScrollView) return

            val existing = host.findViewWithTag<android.view.View>("hiai_emerald_band")
            val band = existing ?: android.view.View(this).apply {
                tag = "hiai_emerald_band"
                isClickable = false
                isFocusable = false
            }
            band.setBackgroundColor(android.graphics.Color.argb(255, 0, 255, 157))
            band.elevation = dpToPx(12).toFloat()
            band.alpha = 1f

            if (existing == null) {
                val lp = when (host) {
                    is android.widget.FrameLayout -> android.widget.FrameLayout.LayoutParams(
                        dpToPx(10),
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.view.Gravity.START
                    )
                    is android.widget.RelativeLayout -> android.widget.RelativeLayout.LayoutParams(
                        dpToPx(10),
                        android.widget.RelativeLayout.LayoutParams.MATCH_PARENT
                    ).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_START) }
                    is android.widget.LinearLayout -> android.widget.LinearLayout.LayoutParams(
                        dpToPx(10),
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT
                    )
                    else -> null
                }
                if (lp != null) {
                    if (host is android.widget.LinearLayout && host.orientation == android.widget.LinearLayout.HORIZONTAL) {
                        host.addView(band, 0, lp)
                    } else if (host is android.widget.FrameLayout || host is android.widget.RelativeLayout) {
                        host.addView(band, lp)
                    }
                }
            }
            band.bringToFront()
        }
    }





    private fun dispatchFlaiGraphToAi(summary: String) {
        runCatching {
            val clip = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clip.setPrimaryClip(android.content.ClipData.newPlainText("FLAI Graph", summary))
        }
        android.widget.Toast.makeText(
            this,
            "Ve y pega en tu chat IA preferido el árbol de nodos generado",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    private fun populateFlaiFileTree() {
        val panel = flaiHostPanel ?: return
        val workspaceDir: java.io.File? = runCatching {
            val active: Any? = activeWorkspace
            when (active) {
                null -> null
                is java.io.File -> active
                else -> {
                    val field = active.javaClass.declaredFields.firstOrNull {
                        it.name in setOf("rootDir", "directory", "dir", "root")
                    } ?: active.javaClass.superclass?.declaredFields?.firstOrNull {
                        it.name in setOf("rootDir", "directory", "dir", "root")
                    }
                    field?.isAccessible = true
                    field?.get(active) as? java.io.File
                }
            }
        }.getOrNull()

        val candidates = listOfNotNull(
            workspaceDir,
            runCatching { app.projectsDirectory }.getOrNull(),
            java.io.File("/data/data/com.termux/files/home/download/CodeAssistProjects/JKAPK/app/src")
        )
        val rootDir = candidates.firstOrNull { it.exists() && it.isDirectory } ?: return

        val exts = setOf("kt", "java", "xml", "kts")
        val blueprints = rootDir.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in exts }
            .take(120)
            .map { file ->
                val rel = file.relativeTo(rootDir).invariantSeparatorsPath
                com.palmace.flai.FlaiFileBlueprint(
                    relativePath = rel,
                    nodeIds = emptyList<String>(),
                    summary = "${file.length()} B"
                )
            }
            .toList()

        panel.setBlueprints(blueprints)
        android.widget.Toast.makeText(this, "Árbol FLAI: ${blueprints.size} archivos", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun syncFlaiFromCurrentEditor(lineHint: Int? = null) {
        val panel = flaiHostPanel ?: return
        val code = runCatching { findVesselEditText(hiaiCodeVessel)?.text?.toString().orEmpty() }.getOrDefault("")
        val path = runCatching { tvActiveFile.text?.toString().orEmpty() }.getOrDefault("")
        if (code.isNotBlank()) {
            panel.analyzeAndRender(code, path)
            lineHint?.let { panel.highlightLine(it) }
        }
    }

    private fun setupEmeraldDrawerAndAiChat() {
        val drawerContainer = findViewById<ViewGroup>(R.id.drawerLayout) ?: return
        val btnOpenDrawer = findViewById<Button>(R.id.btnOpenDrawer)

        val backdrop = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.parseColor("#99040D0A"))
            visibility = View.GONE
            isClickable = true
        }

        val drawerWidthPx = (resources.displayMetrics.widthPixels * 0.82f)
            .toInt()
            .coerceAtMost(dpToPxInt(320))

        val versionName = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0)).versionName
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0).versionName
            }
        }.getOrNull() ?: "dev"

        val configStore = AiConfigStore(applicationContext)
        val chatController = AiChatController(
            scope = uiScope,
            configStore = configStore,
            projectContextProvider = {
                val proj = activeWorkspace?.toString() ?: "ninguno"
                val file = "activo" ?: "ninguno"
                val status = tvBuildStatus.text?.toString() ?: ""
                "Proyecto activo: $proj | Archivo: $file | $status"
            },
            appContext = applicationContext
        )
        activeChatController = chatController
        val aiDialogs = AiChatDialogs(
            context = this,
            uiScope = uiScope,
            configStore = configStore,
            chatController = chatController,
            onPickImage = {
                val pickImg = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                }
                startActivityForResult(pickImg, REQUEST_PICK_CHAT_IMAGE)
            },
            onPickFile = {
                val pickDoc = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(pickDoc, REQUEST_PICK_CHAT_FILE)
            }
        )

        lateinit var drawerView: JkapkEmeraldDrawerView

        fun closeDrawer() {
            if (drawerView.visibility != View.VISIBLE) return
            drawerView.animate()
                .translationX(-drawerWidthPx.toFloat())
                .setDuration(180L)
                .withEndAction {
                    drawerView.visibility = View.GONE
                    backdrop.visibility = View.GONE
                }
                .start()
        }

        fun openDrawer() {
            backdrop.bringToFront()
            drawerView.bringToFront()
            flaiHostPanel?.visibility = View.GONE
            backdrop.visibility = View.VISIBLE
            drawerView.elevation = 20f
            backdrop.elevation = 18f
            backdrop.bringToFront()
            drawerView.bringToFront()
            drawerView.visibility = View.VISIBLE
            drawerView.translationX = -drawerWidthPx.toFloat()
            drawerView.animate()
                .translationX(0f)
                .setDuration(200L)
                .start()
        }

        backdrop.setOnClickListener { closeDrawer() }

        drawerView = JkapkEmeraldDrawerView(
            context = this,
            appVersionName = versionName,
            onOpenAiChat = {
                closeDrawer()
                aiDialogs.showChatDialog()
            },
            onOpenApiSettings = {
                closeDrawer()
                aiDialogs.showApiSettingsDialog()
            },
            onOpenSignedOutputs = {
                closeDrawer()
                Toast.makeText(this, "Directorio proyectos: ${app.projectsDirectory.absolutePath}", Toast.LENGTH_LONG).show()
            },
            onOpenBuildDiagnostics = {
                closeDrawer()
                val mainScroll = drawerContainer.getChildAt(0) as? ScrollView
                mainScroll?.post { mainScroll.fullScroll(View.FOCUS_DOWN) }
                Toast.makeText(this, "Mostrando diagnósticos y logs", Toast.LENGTH_SHORT).show()
            },
            onClearTempCache = {
                closeDrawer()
                val deleted = runCatching {
                    app.cacheDir.listFiles()?.sumOf { f ->
                        if (f.deleteRecursively()) 1 else 0
                    } ?: 0
                }.getOrDefault(0)
                Toast.makeText(this, "Caché temporal limpiada ($deleted elementos)", Toast.LENGTH_SHORT).show()
            },
            onOpenAbout = {
                closeDrawer()
                AlertDialog.Builder(this)
                    .setTitle("Acerca de JKAPK")
                    .setMessage(
                        "JKAPK v$versionName\n" +
                        "Compilación Android sin AGP con :kotlin_compiler, heartbeat y deduplicación DEX.\n" +
                        "Soporte integrado para Gemini y DeepSeek."
                    )
                    .setPositiveButton("Aceptar", null)
                    .show()
            }
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                drawerWidthPx,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START
            )
            translationX = -drawerWidthPx.toFloat()
            visibility = View.GONE
            updateActiveProvider(configStore.currentConfig().activeProvider.displayName)
        }

        drawerContainer.addView(backdrop)
        drawerContainer.addView(drawerView)

        uiScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            configStore.config.collect { cfg ->
                drawerView.updateActiveProvider(cfg.activeProvider.displayName)
            }
        }

        btnOpenDrawer?.setOnClickListener {
            if (drawerView.visibility == View.VISIBLE) closeDrawer() else openDrawer()
        }
    }

    private fun dpToPxInt(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()


    private fun hardenScrollbars(root: android.view.View?) {
        if (root == null) return
        try {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            val transparent = android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                if (root !is android.widget.ScrollView && root !is android.widget.HorizontalScrollView) {
                    root.isVerticalScrollBarEnabled = false
                    root.isHorizontalScrollBarEnabled = false
                }
            }
        } catch (_: Throwable) {}
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                hardenScrollbars(root.getChildAt(i))
            }
        }
    }


    private fun wireFlaiHostPanelCallbacks() {
        flaiHostPanel?.onTreeRequested = {
            runCatching { populateFlaiFileTree() }
            syncFlaiFromCurrentEditor()
        }
        flaiHostPanel?.exportCallbacks = object : com.palmace.flai.FlaiExportCallbacks {
            override fun onExportTreePng() {
                android.widget.Toast.makeText(this@MainActivity, "Exportando PNG Árbol...", android.widget.Toast.LENGTH_SHORT).show()
                exportFlaiTreePngDirect()
            }
            override fun onExportFlowPng() {
                android.widget.Toast.makeText(this@MainActivity, "Exportando PNG Flujo...", android.widget.Toast.LENGTH_SHORT).show()
                exportFlaiFlowPngDirect()
            }
        }
    }
    private fun currentFileTitle(): String {
        val raw = runCatching { tvActiveFile.text?.toString().orEmpty() }.getOrDefault("")
            .removePrefix("Archivo:")
            .trim()
            .substringBefore(" *")
            .substringBefore(" •")
            .trim()
        val fallback = raw.ifBlank {
            intent?.getStringExtra("file_name")
                ?: title?.toString()
                ?: "codigo"
        }
        return fallback.substringAfterLast('/').substringAfterLast('\\').ifBlank { "codigo" }
    }

    fun exportFlaiTreePngDirect() {
        val candidates = listOfNotNull(
            runCatching { app.projectsDirectory }.getOrNull(),
            java.io.File("/data/data/com.termux/files/home/download/CodeAssistProjects/JKAPK/app/src")
        )
        val rootDir = candidates.firstOrNull { it.exists() && it.isDirectory }
        val label = currentFileTitle().ifBlank { "arbol" }
        try {
            val entries = if (rootDir != null) {
                rootDir.walkTopDown()
                    .filter { it.isFile && it.extension.lowercase() in setOf("kt", "java", "xml", "kts") }
                    .take(50)
                    .map { it.relativeTo(rootDir).invariantSeparatorsPath }
                    .toList()
            } else {
                listOf("(sin archivos)")
            }

            val width = 1080
            val height = (150 + entries.size * 30).coerceAtLeast(360)
            val bmp = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            canvas.drawColor(android.graphics.Color.parseColor("#0B1F1A"))

            val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.parseColor("#34D399")
                textSize = 34f
                isFakeBoldText = true
            }
            val itemPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.parseColor("#E5E7EB")
                textSize = 22f
            }

            canvas.drawText("FLAI FILE TREE — $label (${entries.size})", 36f, 68f, titlePaint)
            entries.forEachIndexed { idx, rel ->
                canvas.drawText("├── $rel", 52f, 124f + idx * 30f, itemPaint)
            }

            val outDir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "jkapk-exports").apply { mkdirs() }
            val safeLabel = label.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val outFile = java.io.File(outDir, "flai_tree_${safeLabel}_${System.currentTimeMillis()}.png")
            java.io.FileOutputStream(outFile).use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            android.widget.Toast.makeText(this, "Árbol PNG: ${outFile.name}", android.widget.Toast.LENGTH_LONG).show()
        } catch (e: Throwable) {
            android.widget.Toast.makeText(this, "Error Árbol PNG: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun exportFlaiFlowPngDirect() {
        val textSrc = findVesselEditText(hiaiCodeVessel)?.text?.toString().orEmpty()
        if (textSrc.isBlank()) {
            android.widget.Toast.makeText(this, "No hay código para exportar Flujo PNG", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val label = currentFileTitle().ifBlank { "codigo" }
        try {
            val raw: Any? = com.palmace.flai.FlaiFlowchartPngExporter.exportFromSource(this, label, textSrc)
            runCatching { com.palmace.flai.FlaiFlowchartPngExporter.exportFormalFlowchart(this, label, textSrc) }
            when (raw) {
                is Result<*> -> {
                    val value = raw.getOrNull()
                    val err = raw.exceptionOrNull()
                    if (err != null) {
                        android.widget.Toast.makeText(this, "Error Flujo PNG: ${err.message}", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        val name = (value as? java.io.File)?.name ?: value?.toString() ?: "ok.png"
                        android.widget.Toast.makeText(this, "Flujo PNG: $name", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                is java.io.File -> android.widget.Toast.makeText(this, "Flujo PNG: ${raw.name}", android.widget.Toast.LENGTH_LONG).show()
                else -> android.widget.Toast.makeText(this, "Flujo PNG exportado", android.widget.Toast.LENGTH_SHORT).show()
            }
        } catch (e: Throwable) {
            android.widget.Toast.makeText(this, "Error Flujo PNG: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

}
