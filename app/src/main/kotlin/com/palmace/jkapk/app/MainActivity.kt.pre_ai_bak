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
import com.palmace.jkapk.app.ui.editor.CodeEditorController
import com.palmace.jkapk.engine.BuildDiagnostic
import com.palmace.jkapk.engine.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : Activity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var editorJob: Job? = null
    private var buildJob: Job? = null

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
    private lateinit var etCodeEditor: EditText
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()
        observeEditorState()
        observeBuildState()

        tvProjectsRoot.text = "Directorio: ${app.projectsDirectory.absolutePath}"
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
            ensureStorageAccessAndLoadProjects()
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
        etCodeEditor = findViewById(R.id.etCodeEditor)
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
            val currentText = etCodeEditor.text?.toString().orEmpty()
            val cursorPos = etCodeEditor.selectionStart.coerceAtLeast(0)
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
            val currentText = etCodeEditor.text?.toString().orEmpty()
            val cursorPos = etCodeEditor.selectionStart.coerceAtLeast(0)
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
                    if (etCodeEditor.text?.toString() != activeTab.content) {
                        etCodeEditor.setText(activeTab.content)
                        val safePos = activeTab.cursorIndex.coerceIn(0, etCodeEditor.text?.length ?: 0)
                        etCodeEditor.setSelection(safePos)
                    }
                }

                val jump = state.pendingJump
                if (jump != null) {
                    val currentText = etCodeEditor.text?.toString().orEmpty()
                    val targetOffset = jump.charOffset.coerceIn(0, currentText.length)
                    etCodeEditor.requestFocus()
                    etCodeEditor.setSelection(targetOffset)
                    Toast.makeText(
                        this@MainActivity,
                        "Saltó a ${jump.relativePath}:${jump.line}:${jump.column}",
                        Toast.LENGTH_SHORT
                    ).show()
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
        super.onActivityResult(requestCode, resultCode, data)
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
}
