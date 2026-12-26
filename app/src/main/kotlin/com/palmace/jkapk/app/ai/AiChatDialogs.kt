package com.palmace.jkapk.app.ai

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.palmace.hiai.HiaiExpandableTarget
import com.palmace.hiai.HiaiWindowExpandController
import com.palmace.jkapk.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class AiChatDialogs(
    private val context: Context,
    private val uiScope: CoroutineScope,
    private val configStore: AiConfigStore,
    private val chatController: AiChatController,
    private val onPickImage: (() -> Unit)? = null,
    private val onPickFile: (() -> Unit)? = null
) {
    private val colorBgDark = Color.parseColor("#0C201B")
    private val colorSurfaceCard = Color.parseColor("#14332B")
    private val colorUserBubble = Color.parseColor("#1F5243")
    private val colorAssistantBubble = Color.parseColor("#112922")
    private val colorCodeBg = Color.parseColor("#071411")
    private val colorCodeHeader = Color.parseColor("#0E2620")
    private val colorCodeBorder = Color.parseColor("#3B7867")
    private val colorTextPrimary = Color.parseColor("#ECF6F2")
    private val colorTextSecondary = Color.parseColor("#A6C5BA")
    private val colorAccentMint = Color.parseColor("#7FD1B9")
    private val colorError = Color.parseColor("#FF8A80")

    private sealed class MessageSegment {
        data class PlainText(val text: String) : MessageSegment()
        data class CodeBlock(val language: String, val code: String) : MessageSegment()
    }

    fun showChatDialog() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBgDark)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val tvHeader = TextView(context).apply {
            text = "Chat IA"
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6)
            }
        }

        fun makeHeaderBtn(label: String, highlight: Boolean = false, onClick: () -> Unit): Button =
            Button(context).apply {
                text = label
                textSize = 10.5f
                maxLines = 1
                setTextColor(if (highlight) colorBgDark else colorTextPrimary)
                setBackgroundColor(if (highlight) colorAccentMint else colorSurfaceCard)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = dp(4)
                }
                setPadding(dp(7), dp(5), dp(7), dp(5))
                setOnClickListener { onClick() }
            }

        val btnRecap = makeHeaderBtn("Record") { chatController.requestRecap() }
        val btnTransfer = makeHeaderBtn("Exp/Imp") { showExportImportDialog() }
        val btnSettings = makeHeaderBtn("APIs", highlight = true) { showApiSettingsDialog() }
        val btnRegen = makeHeaderBtn("Regen") { chatController.regenerateLastResponse() }
        val btnClear = makeHeaderBtn("Limpiar") {
            AlertDialog.Builder(context)
                .setTitle("Limpiar chat")
                .setMessage("¿Deseas conservar el respaldo externo en Download/JKAPK/ai-backup.json por si reinstalas la app?")
                .setPositiveButton("Conservar") { _, _ -> chatController.clearChat(keepExternalBackup = true) }
                .setNegativeButton("Borrar todo") { _, _ -> chatController.clearChat(keepExternalBackup = false) }
                .setNeutralButton("Cancelar", null)
                .show()
        }
        var isChatMaximized = false
        val btnMaximize = makeHeaderBtn("⛶") {}

        headerRow.addView(tvHeader)
        headerRow.addView(btnRecap)
        headerRow.addView(btnTransfer)
        headerRow.addView(btnSettings)
        headerRow.addView(btnRegen)
        headerRow.addView(btnClear)
        headerRow.addView(btnMaximize)
        root.addView(headerRow)

        val providerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val btnGemini = Button(context).apply {
            text = "Gemini"
            textSize = 12f
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(4)
            }
            setOnClickListener { chatController.selectProvider(AiProvider.GEMINI) }
        }
        val btnDeepSeek = Button(context).apply {
            text = "DeepSeek"
            textSize = 12f
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(4)
            }
            setOnClickListener { chatController.selectProvider(AiProvider.DEEPSEEK) }
        }
        val btnOllama = Button(context).apply {
            text = "OLLAMA"
            textSize = 12f
            isAllCaps = false
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(4)
            }
            setOnClickListener { chatController.selectProvider(AiProvider.OLLAMA) }
        }
        providerRow.addView(btnGemini)
        providerRow.addView(btnDeepSeek)
        providerRow.addView(btnOllama)
        root.addView(providerRow)

        val tvStatus = TextView(context).apply {
            setTextColor(colorTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(2), 0, dp(4))
        }
        root.addView(tvStatus)

        val tvRecapBanner = TextView(context).apply {
            setTextColor(colorAccentMint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setBackgroundColor(colorSurfaceCard)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            maxLines = 4
            visibility = View.GONE
        }
        root.addView(tvRecapBanner)

        val scrollMessages = ScrollView(context).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar fading disabled removed
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(250)
            )
            setBackgroundResource(R.drawable.bg_emerald_card)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val messagesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollMessages.addView(messagesContainer)
        root.addView(scrollMessages)

        val attachRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val btnPickImg = Button(context).apply {
            text = "+ Imagen"
            textSize = 11f
            setTextColor(colorTextPrimary)
            setBackgroundColor(colorSurfaceCard)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(9), dp(5), dp(9), dp(5))
            setOnClickListener {
                onPickImage?.invoke() ?: Toast.makeText(
                    context,
                    "Selector de imagen no disponible",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        val btnPickDoc = Button(context).apply {
            text = "+ Archivo"
            textSize = 11f
            setTextColor(colorTextPrimary)
            setBackgroundColor(colorSurfaceCard)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(9), dp(5), dp(9), dp(5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(6)
            }
            setOnClickListener {
                onPickFile?.invoke() ?: Toast.makeText(
                    context,
                    "Selector de archivo no disponible",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        val pbAttach = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6)
            ).apply {
                bottomMargin = dp(4)
            }
        }
        val tvAttachments = TextView(context).apply {
            setTextColor(colorAccentMint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            visibility = View.GONE
        }
        val btnClearAttach = Button(context).apply {
            text = "✕"
            textSize = 11f
            setTextColor(colorError)
            setBackgroundColor(colorSurfaceCard)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(8), dp(4), dp(8), dp(4))
            visibility = View.GONE
            setOnClickListener { chatController.clearAttachments() }
        }
        attachRow.addView(btnPickImg)
        attachRow.addView(btnPickDoc)
        attachRow.addView(tvAttachments)
        attachRow.addView(btnClearAttach)
        root.addView(attachRow)
        root.addView(pbAttach)

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val etPrompt = EditText(context, null, android.R.attr.editTextStyle).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            hint = "Escribe tu mensaje..."
            setHintTextColor(colorTextSecondary)
            setTextColor(colorTextPrimary)
            setBackgroundColor(colorSurfaceCard)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            textSize = 13f
            minLines = 1
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6)
            }
        }
        val btnSend = Button(context).apply {
            text = "Enviar"
            textSize = 12f
            minHeight = 0
            minimumHeight = 0
            setTextColor(colorBgDark)
            setBackgroundColor(colorAccentMint)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                val text = etPrompt.text?.toString()?.trim().orEmpty()
                val hasAttach = chatController.uiState.value.pendingAttachments.isNotEmpty()
                if (text.isNotEmpty() || hasAttach) {
                    etPrompt.setText("")
                    chatController.sendMessage(overridePrompt = text.ifEmpty { null })
                }
            }
        }
        inputRow.addView(etPrompt)
        inputRow.addView(btnSend)
        root.addView(inputRow)

        val dialog = AlertDialog.Builder(context)
            .setView(root)
            .setNegativeButton("Cerrar", null)
            .create()

        lateinit var applyChatMaximizeState: () -> Unit
        val expandController = HiaiWindowExpandController { target ->
            if (target == HiaiExpandableTarget.AI_CHAT) {
                isChatMaximized = !isChatMaximized
                applyChatMaximizeState()
            }
        }
        btnMaximize.setOnClickListener {
            isChatMaximized = !isChatMaximized
            applyChatMaximizeState()
        }
        expandController.attachHeaderGesture(headerRow, HiaiExpandableTarget.AI_CHAT)

        applyChatMaximizeState = {
            btnMaximize.text = if (isChatMaximized) "🗗" else "⛶"
            val targetRootHeight = if (isChatMaximized) {
                ViewGroup.LayoutParams.MATCH_PARENT
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            }
            val currentRootLp = root.layoutParams
            if (currentRootLp != null) {
                currentRootLp.width = ViewGroup.LayoutParams.MATCH_PARENT
                currentRootLp.height = targetRootHeight
                root.requestLayout()
            }
            if (isChatMaximized) {
                scrollMessages.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                dialog.window?.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            } else {
                scrollMessages.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(240)
                )
                dialog.window?.setLayout(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
        }

        var observerJob: Job? = null
        dialog.setOnShowListener {
            applyChatMaximizeState()
            observerJob = uiScope.launch(Dispatchers.Main) {
                chatController.uiState.collect { state ->
                    tvHeader.text = "IA · ${state.activeProvider.displayName}"
                    btnGemini.setBackgroundColor(
                        if (state.activeProvider == AiProvider.GEMINI) colorAccentMint else colorSurfaceCard
                    )
                    btnGemini.setTextColor(
                        if (state.activeProvider == AiProvider.GEMINI) colorBgDark else colorTextPrimary
                    )
                    btnDeepSeek.setBackgroundColor(
                        if (state.activeProvider == AiProvider.DEEPSEEK) colorAccentMint else colorSurfaceCard
                    )
                btnDeepSeek.setTextColor(
                    if (state.activeProvider == AiProvider.DEEPSEEK) colorBgDark else colorTextPrimary
                )
                btnOllama.setBackgroundColor(
                    if (state.activeProvider == AiProvider.OLLAMA) colorAccentMint else colorSurfaceCard
                )
                btnOllama.setTextColor(
                    if (state.activeProvider == AiProvider.OLLAMA) colorBgDark else colorTextPrimary
                )
                btnOllama.setBackgroundColor(
                    if (state.activeProvider == AiProvider.OLLAMA) colorAccentMint else colorSurfaceCard
                )
                btnDeepSeek.setTextColor(
                    if (state.activeProvider == AiProvider.DEEPSEEK) colorBgDark else colorTextPrimary
                )
                btnOllama.setBackgroundColor(
                    if (state.activeProvider == AiProvider.OLLAMA) colorAccentMint else colorSurfaceCard
                )
                btnOllama.setTextColor(
                    if (state.activeProvider == AiProvider.OLLAMA) colorBgDark else colorTextPrimary
                )


                    tvStatus.text = when {
                        !state.errorMessage.isNullOrBlank() -> {
                            tvStatus.setTextColor(colorError)
                            state.errorMessage
                        }
                        !state.hasApiKeyConfigured -> {
                            tvStatus.setTextColor(colorError)
                            "Falta API key de ${state.activeProvider.displayName}. Pulsa 'APIs'."
                        }
                        state.isSending -> {
                            tvStatus.setTextColor(colorAccentMint)
                            "Consultando a ${state.activeProvider.displayName} (${state.activeModel})..."
                        }
                        else -> {
                            tvStatus.setTextColor(colorTextSecondary)
                            "Modelo: ${state.activeModel} · Guardados: ${state.messages.size}"
                        }
                    }

                    if (!state.recapSummary.isNullOrBlank() && state.messages.isNotEmpty()) {
                        tvRecapBanner.visibility = View.VISIBLE
                        tvRecapBanner.text = state.recapSummary
                    } else {
                        tvRecapBanner.visibility = View.GONE
                    }

                    val busy = state.isSending || state.isLoadingAttachment
                    val canRegen = !busy && state.messages.any { it.role == AiMessageRole.USER }
                    btnRegen.isEnabled = canRegen
                    btnRegen.alpha = if (canRegen) 1f else 0.4f
                    btnSend.isEnabled = !busy
                    btnSend.isClickable = !busy
                    btnSend.alpha = if (busy) 0.4f else 1f
                    btnSend.text = when {
                        state.isSending -> "..."
                        state.isLoadingAttachment -> "Esperando adjunto..."
                        else -> "Enviar"
                    }
                    if (state.isLoadingAttachment) {
                        pbAttach.visibility = View.VISIBLE
                        tvAttachments.visibility = View.VISIBLE
                        btnClearAttach.visibility = View.GONE
                        tvAttachments.text = "Subiendo adjunto..."
                    } else if (state.pendingAttachments.isNotEmpty()) {
                        pbAttach.visibility = View.GONE
                        tvAttachments.visibility = View.VISIBLE
                        btnClearAttach.visibility = View.VISIBLE
                        tvAttachments.text = "✓ Adjunto verificado: " + state.pendingAttachments.joinToString(", ") { it.displayName }
                    } else {
                        pbAttach.visibility = View.GONE
                        tvAttachments.visibility = View.GONE
                        btnClearAttach.visibility = View.GONE
                    }

                    renderMessages(messagesContainer, scrollMessages, state.messages)
                }
            }
        }
        dialog.setOnDismissListener {
            observerJob?.cancel()
        }
        if (chatController.uiState.value.messages.isEmpty() && chatController.hasExternalBackup()) {
            AlertDialog.Builder(context)
                .setTitle("Respaldo encontrado")
                .setMessage("Se encontró un historial previo en Download/JKAPK/ai-backup.json. ¿Deseas mantenerlo para esta instalación o borrarlo?")
                .setPositiveButton("Mantener / Restaurar") { _, _ ->
                    if (chatController.restoreExternalBackup()) {
                        Toast.makeText(context, "Historial restaurado", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Borrar") { _, _ ->
                    chatController.discardExternalBackup()
                    Toast.makeText(context, "Respaldo eliminado", Toast.LENGTH_SHORT).show()
                }
                .show()
        }
        dialog.show()
    }

    fun showApiSettingsDialog() {
        val current = configStore.currentConfig()
        var selectedProvider = current.activeProvider
        var geminiKey = current.geminiConfig.apiKey
        var geminiModel = current.geminiConfig.model
        var deepSeekKey = current.deepSeekConfig.apiKey
        var deepSeekModel = current.deepSeekConfig.model
        var ollamaBaseUrl = current.ollamaConfig.baseUrl.ifBlank { "http://127.0.0.1:11434" }
        var ollamaModel = current.ollamaConfig.model.ifBlank { AiProvider.OLLAMA.defaultModel }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colorBgDark)
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }

        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        val tabGemini = Button(context).apply {
            text = "Gemini"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabDeepSeek = Button(context).apply {
            text = "DeepSeek"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabOllama = Button(context).apply {
            text = "Ollama"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tabsRow.addView(tabGemini)
        tabsRow.addView(tabDeepSeek)
        tabsRow.addView(tabOllama)
        container.addView(tabsRow)

        val etBaseUrl = EditText(context, null, android.R.attr.editTextStyle).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            hint = "Base URL Ollama (ej. http://127.0.0.1:11434)"
            setHintTextColor(colorTextSecondary)
            setTextColor(colorTextPrimary)
            setBackgroundColor(colorSurfaceCard)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val etApiKey = EditText(context, null, android.R.attr.editTextStyle).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            hint = "Pega aquí tu API Key"
            setHintTextColor(colorTextSecondary)
            setTextColor(colorTextPrimary)
            setBackgroundColor(colorSurfaceCard)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etModel = EditText(context, null, android.R.attr.editTextStyle).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            hint = "Nombre del modelo"
            setHintTextColor(colorTextSecondary)
            setTextColor(colorTextPrimary)
            setBackgroundColor(colorSurfaceCard)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val cbShowKey = CheckBox(context).apply {
            text = "Mostrar API Key"
            setTextColor(colorTextPrimary)
            setOnCheckedChangeListener { _, checked ->
                etApiKey.inputType = if (checked) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                etApiKey.setSelection(etApiKey.text.length)
            }
        }
        val cbContext = CheckBox(context).apply {
            text = "Incluir contexto del proyecto activo"
            setTextColor(colorTextPrimary)
            isChecked = current.includeProjectContext
        }

        fun styleTab(btn: Button, active: Boolean) {
            btn.setBackgroundColor(if (active) colorAccentMint else colorSurfaceCard)
            btn.setTextColor(if (active) colorBgDark else colorTextPrimary)
        }

        fun syncFieldsToState() {
            when (selectedProvider) {
                AiProvider.GEMINI -> {
                    geminiKey = etApiKey.text.toString()
                    geminiModel = etModel.text.toString()
                }
                AiProvider.DEEPSEEK -> {
                    deepSeekKey = etApiKey.text.toString()
                    deepSeekModel = etModel.text.toString()
                }
                AiProvider.OLLAMA -> {
                    ollamaBaseUrl = etBaseUrl.text.toString()
                    ollamaModel = etModel.text.toString()
                }
            }
        }

        fun loadStateToFields() {
            styleTab(tabGemini, selectedProvider == AiProvider.GEMINI)
            styleTab(tabDeepSeek, selectedProvider == AiProvider.DEEPSEEK)
            styleTab(tabOllama, selectedProvider == AiProvider.OLLAMA)

            val isOllama = selectedProvider == AiProvider.OLLAMA
            etBaseUrl.visibility = if (isOllama) View.VISIBLE else View.GONE
            etApiKey.visibility = if (isOllama) View.GONE else View.VISIBLE
            cbShowKey.visibility = if (isOllama) View.GONE else View.VISIBLE

            when (selectedProvider) {
                AiProvider.GEMINI -> {
                    etApiKey.setText(geminiKey)
                    etModel.setText(geminiModel)
                }
                AiProvider.DEEPSEEK -> {
                    etApiKey.setText(deepSeekKey)
                    etModel.setText(deepSeekModel)
                }
                AiProvider.OLLAMA -> {
                    etBaseUrl.setText(ollamaBaseUrl)
                    etModel.setText(ollamaModel)
                }
            }
        }

        tabGemini.setOnClickListener {
            syncFieldsToState()
            selectedProvider = AiProvider.GEMINI
            loadStateToFields()
        }
        tabDeepSeek.setOnClickListener {
            syncFieldsToState()
            selectedProvider = AiProvider.DEEPSEEK
            loadStateToFields()
        }
        tabOllama.setOnClickListener {
            syncFieldsToState()
            selectedProvider = AiProvider.OLLAMA
            loadStateToFields()
        }

        container.addView(etBaseUrl)
        container.addView(spaceView(8))
        container.addView(etApiKey)
        container.addView(spaceView(8))
        container.addView(etModel)
        container.addView(spaceView(6))
        container.addView(cbShowKey)
        container.addView(cbContext)
        loadStateToFields()

        android.app.Dialog(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar).apply {
         requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
         val wrapper = LinearLayout(context).apply {
             orientation = LinearLayout.VERTICAL
             setBackgroundColor(colorBgDark)
             addView(container)
             val actions = LinearLayout(context).apply {
                 orientation = LinearLayout.HORIZONTAL
                 gravity = android.view.Gravity.END
                 setPadding(dp(12), dp(4), dp(12), dp(12))
             }
             val btnCancel = Button(context).apply {
                 text = "Cancelar"
                 setOnClickListener { dismiss() }
             }
             val btnSave = Button(context).apply {
                 text = "Guardar"
                 setOnClickListener {
                     syncFieldsToState()
                     val updated = current.copy(
                         activeProvider = selectedProvider,
                         geminiConfig = current.geminiConfig.copy(
                             apiKey = geminiKey.trim(),
                             model = geminiModel.trim().ifEmpty { AiProvider.GEMINI.defaultModel }
                         ),
                         deepSeekConfig = current.deepSeekConfig.copy(
                             apiKey = deepSeekKey.trim(),
                             model = deepSeekModel.trim().ifEmpty { AiProvider.DEEPSEEK.defaultModel }
                         ),
                         ollamaConfig = current.ollamaConfig.copy(
                             baseUrl = ollamaBaseUrl.trim().ifEmpty { "http://127.0.0.1:11434" },
                             model = ollamaModel.trim().ifEmpty { AiProvider.OLLAMA.defaultModel }
                         ),
                         includeProjectContext = cbContext.isChecked
                     )
                     chatController.saveConfig(updated)
                     Toast.makeText(context, "Configuración de IA guardada", Toast.LENGTH_SHORT).show()
                     dismiss()
                 }
             }
             actions.addView(btnCancel)
             actions.addView(btnSave)
             addView(actions)
         }
         container.overScrollMode = android.view.View.OVER_SCROLL_NEVER
         wrapper.overScrollMode = android.view.View.OVER_SCROLL_NEVER
         setContentView(wrapper)
         window?.setLayout(
             android.view.ViewGroup.LayoutParams.MATCH_PARENT,
             android.view.ViewGroup.LayoutParams.WRAP_CONTENT
         )
         show()
    }
    }

    private fun renderMessages(
        container: LinearLayout,
        scrollView: ScrollView,
        messages: List<AiChatMessage>
    ) {
        container.removeAllViews()
        if (messages.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "Pregunta sobre tu proyecto activo en JKAPK, errores de compilación o el prototipo 3DPrinter."
                setTextColor(colorTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(dp(8), dp(20), dp(8), dp(20))
            }
            container.addView(emptyTv)
            return
        }

        for (msg in messages) {
            val isUser = msg.role == AiMessageRole.USER
            val bubbleBg = GradientDrawable().apply {
                setColor(if (isUser) colorUserBubble else colorAssistantBubble)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), colorCodeBorder)
            }

            val bubble = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = bubbleBg
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(10)
                    marginStart = if (isUser) dp(24) else 0
                    marginEnd = if (isUser) 0 else dp(12)
                }
            }

            val topBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val senderLabel = when {
                isUser -> "Tú"
                msg.provider != null -> "${msg.provider.displayName} · ${msg.model.orEmpty()}"
                else -> "Asistente"
            }
            val tvHeader = TextView(context).apply {
                text = senderLabel
                setTextColor(colorAccentMint)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvCopyAll = TextView(context).apply {
                text = "Copiar todo"
                setTextColor(colorTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(dp(8), dp(2), dp(4), dp(2))
                setOnClickListener {
                    copyToClipboard("JKAPK AI", msg.content, "Respuesta completa copiada")
                }
            }
            topBar.addView(tvHeader)
            topBar.addView(tvCopyAll)
            bubble.addView(topBar)

            if (msg.attachments.isNotEmpty()) {
                val tvAtts = TextView(context).apply {
                    text = msg.attachments.joinToString(" · ") {
                        if (it.isImage) "🖼 ${it.displayName}" else "📄 ${it.displayName}"
                    }
                    setTextColor(colorAccentMint)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, dp(4), 0, dp(2))
                }
                bubble.addView(tvAtts)
            }

            val cleanReasoning = msg.reasoningContent?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            if (cleanReasoning != null) {
                val tvReason = TextView(context).apply {
                    text = "Razonamiento:\n$cleanReasoning"
                    setTextColor(colorTextSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(6), 0, dp(4))
                }
                bubble.addView(tvReason)
            }

            val segments = parseMessageSegments(msg.content)
            for (segment in segments) {
                when (segment) {
                    is MessageSegment.PlainText -> {
                        val tvBody = TextView(context).apply {
                            text = segment.text
                            setTextColor(colorTextPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                            setPadding(0, dp(6), 0, dp(2))
                            setTextIsSelectable(true)
                        }
                        bubble.addView(tvBody)
                    }
                    is MessageSegment.CodeBlock -> {
                        bubble.addView(createCodeContainer(segment))
                    }
                }
            }

            if (msg.role == AiMessageRole.ASSISTANT) {
                bubble.tag = "ASSISTANT_BUBBLE"
            }
            container.addView(bubble)
        }

        val lastMsg = messages.lastOrNull()
        val lastAssistantChild = (container.childCount - 1 downTo 0)
            .map { container.getChildAt(it) }
            .firstOrNull { it.tag == "ASSISTANT_BUBBLE" }
        scrollView.post {
            if (lastMsg?.role == AiMessageRole.ASSISTANT && lastAssistantChild != null) {
                val targetY = (lastAssistantChild.top - dp(8)).coerceAtLeast(0)
                scrollView.smoothScrollTo(0, targetY)
            } else {
                scrollView.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    private fun createCodeContainer(block: MessageSegment.CodeBlock): LinearLayout {
        val outerBg = GradientDrawable().apply {
            setColor(colorCodeBg)
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), colorCodeBorder)
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = outerBg
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(6)
            }
        }

        val headerBg = GradientDrawable().apply {
            setColor(colorCodeHeader)
            cornerRadii = floatArrayOf(
                dp(10).toFloat(), dp(10).toFloat(),
                dp(10).toFloat(), dp(10).toFloat(),
                0f, 0f, 0f, 0f
            )
        }

        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = headerBg
            setPadding(dp(10), dp(6), dp(8), dp(6))
        }

        val langLabel = block.language.ifBlank { "código" }.uppercase()
        val tvLang = TextView(context).apply {
            text = langLabel
            setTextColor(colorAccentMint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val copyChipBg = GradientDrawable().apply {
            setColor(Color.parseColor("#1D4B3E"))
            cornerRadius = dp(6).toFloat()
            setStroke(dp(1), colorAccentMint)
        }

        val tvCopyCode = TextView(context).apply {
            text = "Copiar"
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            background = copyChipBg
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                copyToClipboard("JKAPK Code ($langLabel)", block.code, "Código $langLabel copiado")
            }
        }

        headerBar.addView(tvLang)
        headerBar.addView(tvCopyCode)
        card.addView(headerBar)

        val hScroll = HorizontalScrollView(context, null, android.R.attr.horizontalScrollViewStyle).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar fading disabled removed
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }

        val tvCode = TextView(context).apply {
            text = block.code
            setTextColor(Color.parseColor("#D9F2E9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }

        hScroll.addView(tvCode)
        card.addView(hScroll)
        return card
    }

    private fun parseMessageSegments(raw: String): List<MessageSegment> {
        val result = mutableListOf<MessageSegment>()
        val lines = raw.lines()
        val textBuffer = StringBuilder()
        val codeBuffer = StringBuilder()
        var inCodeBlock = false
        var currentLang = ""

        fun flushText() {
            val txt = textBuffer.toString().trim()
            if (txt.isNotEmpty()) {
                result.add(MessageSegment.PlainText(txt))
            }
            textBuffer.clear()
        }

        fun flushCode() {
            val code = codeBuffer.toString().trimEnd('\n', '\r')
            if (code.isNotEmpty()) {
                result.add(MessageSegment.CodeBlock(currentLang, code))
            }
            codeBuffer.clear()
            currentLang = ""
        }

        for (line in lines) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith("```")) {
                if (!inCodeBlock) {
                    flushText()
                    inCodeBlock = true
                    currentLang = trimmed.removePrefix("```").trim()
                } else {
                    flushCode()
                    inCodeBlock = false
                }
            } else if (inCodeBlock) {
                if (codeBuffer.isNotEmpty()) codeBuffer.append("\n")
                codeBuffer.append(line)
            } else {
                if (textBuffer.isNotEmpty()) textBuffer.append("\n")
                textBuffer.append(line)
            }
        }

        if (inCodeBlock) {
            flushCode()
        } else {
            flushText()
        }

        return result.ifEmpty { listOf(MessageSegment.PlainText(raw)) }
    }

    private fun showExportImportDialog() {
        val options = arrayOf(
            "Exportar historial actual a JSON",
            "Pegar o importar transcripción / chat"
        )
        AlertDialog.Builder(context)
            .setTitle("Historial · Exportar / Importar")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val exported = chatController.exportCurrentChat()
                        if (exported != null) {
                            AiBackupManager.mirrorExportFile(exported)
                            Toast.makeText(
                                context,
                                "Exportado en Download/JKAPK: ${exported.name}",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                "No se pudo exportar el historial",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    1 -> {
                        val input = EditText(context, null, android.R.attr.editTextStyle).apply {
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
            isScrollContainer = false
// scrollbar disabled removed
// scrollbar disabled removed
// scrollbar fading disabled removed
                            hint = "Pega aquí un JSON exportado o texto de chat (ej. de DeepSeek)..."
                            setHintTextColor(colorTextSecondary)
                            setTextColor(colorTextPrimary)
                            setBackgroundColor(colorSurfaceCard)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            minLines = 5
                            maxLines = 10
                        }
                        AlertDialog.Builder(context)
                            .setTitle("Importar conversación")
                            .setView(input)
                            .setPositiveButton("Importar") { _, _ ->
                                val importedCount = chatController.importTranscriptText(
                                    input.text?.toString().orEmpty(),
                                    sourceLabel = "pegado"
                                )
                                val msg = if (importedCount > 0) {
                                    "Importados $importedCount mensajes al historial"
                                } else {
                                    "No se detectó contenido válido para importar"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                    2 -> {
                        val extraDir = runCatching {
                            val f = chatController.javaClass.getDeclaredField("historyDir")
                            f.isAccessible = true
                            f.get(chatController) as? java.io.File
                        }.getOrNull()
                        val candidates = AiBackupManager.listCandidateJsonFiles(extraDir)
                        if (candidates.isEmpty()) {
                            Toast.makeText(
                                context,
                                "No hay archivos .json en Download/JKAPK",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            val labels = candidates.map { "${it.name} (${it.parentFile?.name ?: ""})" }.toTypedArray()
                            AlertDialog.Builder(context)
                                .setTitle("Seleccionar JSON")
                                .setItems(labels) { _, idx ->
                                    val chosen = candidates[idx]
                                    val raw = AiBackupManager.readJsonFile(chosen).orEmpty()
                                    val importedCount = chatController.importTranscriptText(
                                        raw,
                                        sourceLabel = chosen.name
                                    )
                                    val msg = if (importedCount > 0) {
                                        "Importados $importedCount mensajes desde ${chosen.name}"
                                    } else {
                                        "No se pudo importar ${chosen.name}"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                                .setNegativeButton("Cancelar", null)
                                .show()
                        }
                    }
                }
            }
            .show()
    }

    private fun copyToClipboard(label: String, text: String, toastMessage: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    private fun spaceView(heightDp: Int): View {
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(heightDp)
            )
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
