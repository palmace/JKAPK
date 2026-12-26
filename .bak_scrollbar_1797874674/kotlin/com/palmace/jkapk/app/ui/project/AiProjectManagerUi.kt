package com.palmace.jkapk.app.ui.project

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.palmace.jkapk.app.data.AiStagingParser
import com.palmace.jkapk.app.data.ProjectScanner
import com.palmace.jkapk.app.data.ProjectTreeClassifier
import com.palmace.jkapk.app.data.SmartPlacementResolver
import com.palmace.jkapk.app.data.StagingBatchApplier
import com.palmace.jkapk.app.domain.AiStagingBundle
import com.palmace.jkapk.app.domain.AiStagingFileItem
import com.palmace.jkapk.app.domain.ProjectLanguage
import com.palmace.jkapk.app.domain.ProjectWorkspace
import com.palmace.jkapk.app.domain.StagingRole
import java.io.File

class AiProjectManagerUi(
    private val context: Context,
    private val scanner: ProjectScanner,
    private val onOpenFile: (ProjectWorkspace, File) -> Unit,
    private val onWorkspaceUpdated: (ProjectWorkspace) -> Unit,
    private val onLogMessage: (String) -> Unit
) {
    private val parser = AiStagingParser()
    private val smartResolver = SmartPlacementResolver()
    private val batchApplier = StagingBatchApplier()
    private val classifier = ProjectTreeClassifier()

    fun showTreeAndAiDialog(workspace: ProjectWorkspace, technicalMode: Boolean = false) {
        val entries = scanner.listSourceAndResFiles(workspace)
        val tree = classifier.classify(workspace, entries)

        val scroll = ScrollView(context)
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }

        val modeLabel = if (technicalMode) "MODO TÉCNICO (rutas reales)" else "MODO SIMPLE (sin rutas)"
        val tvHeader = TextView(context).apply {
            text = "[$modeLabel]\nPropósito: ${tree.purposeSummary}\nToca un grupo para pedir/pegar IA o un archivo para abrirlo:"
            textSize = 13f
            setPadding(0, 0, 0, 20)
        }
        container.addView(tvHeader)

        var dialogRef: AlertDialog? = null

        for (group in tree.groups) {
            val tvGroup = TextView(context).apply {
                text = if (technicalMode) {
                    "${group.icon} ${group.title} · ${group.defaultTargetPath}"
                } else {
                    "${group.icon} ${group.title}"
                }
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(8, 18, 8, 8)
                setOnClickListener {
                    dialogRef?.dismiss()
                    showGroupActionsDialog(workspace, group.title, group.defaultTargetPath, technicalMode)
                }
            }
            container.addView(tvGroup)

            for (item in group.items) {
                val rowText = if (technicalMode) {
                    "   • ${item.entry.relativePath}"
                } else {
                    "   • ${item.friendlyTitle}"
                }
                val tvItem = TextView(context).apply {
                    text = rowText
                    textSize = 14f
                    setPadding(24, 12, 8, 12)
                    setOnClickListener {
                        dialogRef?.dismiss()
                        onOpenFile(workspace, item.entry.file)
                    }
                }
                container.addView(tvItem)
            }
        }

        scroll.addView(container)

        val builder = AlertDialog.Builder(context)
            .setTitle("${workspace.name} · Árbol")
            .setView(scroll)
            .setPositiveButton("Centro de Acopio IA") { d, _ ->
                d.dismiss()
                showStagingAreaDialog(workspace, "")
            }
            .setNeutralButton(if (technicalMode) "Vista simple" else "Vista técnica") { d, _ ->
                d.dismiss()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    showTreeAndAiDialog(workspace, !technicalMode)
                }
            }

        if (batchApplier.hasUndoSnapshot(workspace)) {
            builder.setNegativeButton("Deshacer lote IA") { d, _ ->
                d.dismiss()
                val restored = batchApplier.undoLastBatch(workspace)
                onLogMessage("[AI-Tree] Deshecho último lote de IA: $restored archivo(s) restaurados")
                Toast.makeText(context, "Restaurados $restored archivo(s)", Toast.LENGTH_SHORT).show()
                onWorkspaceUpdated(workspace)
            }
        } else {
            builder.setNegativeButton("Propósito / Prompt") { d, _ ->
                d.dismiss()
                showPurposeAndPromptDialog(workspace, entries.map { it.relativePath })
            }
        }

        dialogRef = builder.create()
        dialogRef.show()
    }

    private fun showGroupActionsDialog(
        workspace: ProjectWorkspace,
        groupTitle: String,
        defaultTargetPath: String,
        technicalMode: Boolean
    ) {
        val options = arrayOf(
            "Copiar prompt para pedir pieza en: $groupTitle",
            "Pegar código de IA en Centro de Acopio",
            "Volver al árbol completo"
        )
        AlertDialog.Builder(context)
            .setTitle(groupTitle)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val goal = "Crea o actualiza un archivo para '$groupTitle' (ruta sugerida: $defaultTargetPath)."
                        val prompt = workspace.buildAiContextPrompt(goal)
                        copyToClipboard("Prompt JKAPK", prompt)
                        Toast.makeText(context, "Prompt copiado al portapapeles", Toast.LENGTH_SHORT).show()
                    }
                    1 -> showStagingAreaDialog(workspace, "")
                    2 -> showTreeAndAiDialog(workspace, technicalMode)
                }
            }
            .show()
    }

    fun showPurposeAndPromptDialog(workspace: ProjectWorkspace, existingFiles: List<String>) {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etPurpose = EditText(context).apply {
            hint = "Propósito del proyecto (ej. Control de inventario)"
            setText(workspace.purpose)
        }
        val etRequest = EditText(context).apply {
            hint = "¿Qué quieres pedirle ahora a la IA?"
            minLines = 2
        }
        container.addView(etPurpose)
        container.addView(etRequest)

        AlertDialog.Builder(context)
            .setTitle("Propósito y Prompt Guía para IA")
            .setView(container)
            .setPositiveButton("Guardar y copiar Prompt") { _, _ ->
                val updated = workspace.copy(purpose = etPurpose.text?.toString()?.trim().orEmpty())
                updated.saveMetadata()
                onWorkspaceUpdated(updated)
                val prompt = updated.buildAiContextPrompt(
                    userRequest = etRequest.text?.toString()?.trim().orEmpty(),
                    existingFiles = existingFiles
                )
                copyToClipboard("Prompt Guía JKAPK", prompt)
                Toast.makeText(context, "Propósito guardado y prompt copiado", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Solo guardar propósito") { _, _ ->
                val updated = workspace.copy(purpose = etPurpose.text?.toString()?.trim().orEmpty())
                updated.saveMetadata()
                onWorkspaceUpdated(updated)
                Toast.makeText(context, "Propósito actualizado", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    fun showStagingAreaDialog(workspace: ProjectWorkspace, initialText: String) {
        val scroll = ScrollView(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 16)
        }

        val tvInfo = TextView(context).apply {
            text = "Pega aquí la respuesta de la IA. Elige cómo ubicar cada ficha:\n" +
                "• Automático: usa rutas marcadas por la IA\n" +
                "• Smart Script: deduce carpeta y corrige paquete\n" +
                "• Manual por iconos: asigna cada ficha visualmente"
            setPadding(0, 0, 0, 16)
        }

        val etPaste = EditText(context).apply {
            hint = "Pega aquí el código o respuesta completa de la IA..."
            setText(initialText)
            minLines = 6
            maxLines = 10
        }

        val rowModes = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 8)
        }
        val btnAuto = MaterialButton(context).apply {
            text = "1. Auto"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSmart = MaterialButton(context).apply {
            text = "2. Smart"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnManual = MaterialButton(context).apply {
            text = "3. Iconos"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        rowModes.addView(btnAuto)
        rowModes.addView(btnSmart)
        rowModes.addView(btnManual)

        root.addView(tvInfo)
        root.addView(etPaste)
        root.addView(rowModes)
        scroll.addView(root)

        val dialog = AlertDialog.Builder(context)
            .setTitle("Centro de Acopio IA · ${workspace.name}")
            .setView(scroll)
            .setNegativeButton("Cancelar", null)
            .create()

        fun prepareBundle(useSmartScript: Boolean): AiStagingBundle? {
            val raw = etPaste.text?.toString().orEmpty()
            if (raw.isBlank()) {
                Toast.makeText(context, "Pega primero el texto o código de la IA", Toast.LENGTH_SHORT).show()
                return null
            }
            val parsed = parser.parse(raw)
            return if (useSmartScript) {
                smartResolver.resolveAll(parsed, workspace, forceRealignPackageAndPath = true)
            } else {
                smartResolver.resolveAll(parsed, workspace, forceRealignPackageAndPath = false)
            }
        }

        btnAuto.setOnClickListener {
            val bundle = prepareBundle(useSmartScript = false) ?: return@setOnClickListener
            dialog.dismiss()
            showReviewAndApplyDialog(workspace, bundle, "Modo 1: Automático")
        }

        btnSmart.setOnClickListener {
            val bundle = prepareBundle(useSmartScript = true) ?: return@setOnClickListener
            dialog.dismiss()
            showReviewAndApplyDialog(workspace, bundle, "Modo 2: Smart Script")
        }

        btnManual.setOnClickListener {
            val bundle = prepareBundle(useSmartScript = true) ?: return@setOnClickListener
            dialog.dismiss()
            showManualIconAssignDialog(workspace, bundle, 0)
        }

        dialog.show()
    }

    private fun showManualIconAssignDialog(
        workspace: ProjectWorkspace,
        bundle: AiStagingBundle,
        index: Int
    ) {
        if (index >= bundle.items.size) {
            showReviewAndApplyDialog(workspace, bundle, "Modo 3: Reparto manual por iconos")
            return
        }
        val item = bundle.items[index]
        val pkgPath = workspace.packageName.replace('.', '/')
        val ext = if (workspace.language == ProjectLanguage.KOTLIN) "kt" else "java"
        val srcDir = if (workspace.language == ProjectLanguage.KOTLIN) "src/main/kotlin/$pkgPath" else "src/main/java/$pkgPath"
        val baseName = item.title.substringBeforeLast('.').ifBlank { "Pantalla${index + 1}" }

        val destinations = listOf(
            StagingRole.MAIN_FLOW to "$srcDir/${baseName.replaceFirstChar { it.uppercase() }}.$ext",
            StagingRole.SCREEN_UI to "src/main/res/layout/pantalla_${baseName.lowercase()}.xml",
            StagingRole.TEXTS_AND_DATA to "src/main/res/values/strings.xml",
            StagingRole.CONFIG_AND_LIBS to "src/main/AndroidManifest.xml"
        )
        val optionLabels = destinations.map { (role, path) ->
            "${role.icon} ${role.label} → $path"
        }.toTypedArray()

        AlertDialog.Builder(context)
            .setTitle("Ubicar ficha (${index + 1}/${bundle.items.size}): ${item.title}")
            .setMessage("Actual: ${item.effectivePath ?: "Sin ruta"}")
            .setItems(optionLabels) { _, which ->
                val (chosenRole, chosenPath) = destinations[which]
                val updatedItem = item.copy(role = chosenRole, assignedPath = chosenPath)
                val nextItems = bundle.items.toMutableList().apply { this[index] = updatedItem }
                showManualIconAssignDialog(workspace, bundle.copy(items = nextItems), index + 1)
            }
            .setPositiveButton("Listo, revisar") { _, _ ->
                showReviewAndApplyDialog(workspace, bundle, "Modo 3: Reparto manual por iconos")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showReviewAndApplyDialog(
        workspace: ProjectWorkspace,
        bundle: AiStagingBundle,
        modeTitle: String
    ) {
        val summaryLines = bundle.items.map { item ->
            val status = if (item.existsInProject) "Actualiza" else "Nuevo"
            "${item.role.icon} ${item.effectivePath ?: item.title} [$status]"
        }
        val depsNote = if (bundle.suggestedDependencies.isNotEmpty()) {
            "\n\nLibrerías sugeridas: ${bundle.suggestedDependencies.joinToString(", ")}"
        } else ""

        AlertDialog.Builder(context)
            .setTitle("$modeTitle (${bundle.items.size} ficha(s))")
            .setMessage(summaryLines.joinToString("\n") + depsNote)
            .setPositiveButton("Aplicar al proyecto") { _, _ ->
                val result = batchApplier.applyBundle(bundle, workspace)
                val refreshed = ProjectWorkspace.loadFromDir(workspace.rootDir) ?: workspace
                onWorkspaceUpdated(refreshed)
                onLogMessage("[AI-Staging] Aplicados ${result.writtenFiles.size} archivo(s), +${result.addedDependencies.size} dep(s)")
                Toast.makeText(
                    context,
                    "Aplicados ${result.writtenFiles.size} archivo(s)",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Volver a editar") { _, _ ->
                val rawRebuilt = bundle.items.joinToString("\n\n") { it: AiStagingFileItem ->
                    val p = it.effectivePath ?: it.title
                    "=== JKAPK_FILE: $p ===\n[ROLE: ${it.role.label}]\n${it.content.trimEnd()}\n=== END_JKAPK_FILE ==="
                }
                showStagingAreaDialog(workspace, rawRebuilt)
            }
            .show()
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}
