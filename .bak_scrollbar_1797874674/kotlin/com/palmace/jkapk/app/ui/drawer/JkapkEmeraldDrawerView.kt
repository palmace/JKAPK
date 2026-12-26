package com.palmace.jkapk.app.ui.drawer

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.palmace.jkapk.app.R

class JkapkEmeraldDrawerView(
    context: Context,
    private val appVersionName: String,
    private val onOpenAiChat: () -> Unit,
    private val onOpenApiSettings: () -> Unit,
    private val onOpenSignedOutputs: () -> Unit,
    private val onOpenBuildDiagnostics: () -> Unit,
    private val onClearTempCache: () -> Unit,
    private val onOpenAbout: () -> Unit
) : ScrollView(context) {

    private val colorTextPrimary = Color.parseColor("#ECF6F2")
    private val colorTextSecondary = Color.parseColor("#A9C7BD")
    private val colorAccentMint = Color.parseColor("#7FD1B9")
    private val colorDivider = Color.parseColor("#2B88B8A8")

    private lateinit var tvProviderBadge: TextView
    private lateinit var tvChatSubtitleBadge: TextView

    init {
        setBackgroundResource(R.drawable.bg_emerald_drawer_gradient)
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        buildContent()
    }

    fun updateActiveProvider(providerDisplayName: String) {
        tvProviderBadge.text = providerDisplayName
        tvChatSubtitleBadge.text = "Proveedor activo: $providerDisplayName"
    }

    private fun buildContent() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(22), dp(16), dp(24))
        }

        // Tarjeta cabecera
        val headerCard = createSectionCard().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvTitle = TextView(context).apply {
            text = "JKAPK"
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvProviderBadge = TextView(context).apply {
            text = "Gemini"
            setTextColor(colorAccentMint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_emerald_chip)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        titleRow.addView(tvTitle)
        titleRow.addView(tvProviderBadge)

        val tvVersion = TextView(context).apply {
            text = "Motor Android sin AGP · v$appVersionName"
            setTextColor(colorTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6), 0, 0)
        }
        headerCard.addView(titleRow)
        headerCard.addView(tvVersion)
        root.addView(headerCard)

        // Sección 1: Asistente IA
        root.addView(createSectionLabel("ASISTENTE IA"))
        val aiCard = createSectionCard()
        val chatItem = createActionRow(
            title = "Chat Gemini y DeepSeek",
            subtitle = "Proveedor activo: Gemini",
            onClick = onOpenAiChat
        )
        tvChatSubtitleBadge = chatItem.second
        aiCard.addView(chatItem.first)
        aiCard.addView(createDivider())
        aiCard.addView(
            createActionRow(
                title = "APIs y modelos",
                subtitle = "Configurar claves de Gemini y DeepSeek",
                onClick = onOpenApiSettings
            ).first
        )
        root.addView(aiCard)

        // Sección 2: Otras utilidades
        root.addView(createSectionLabel("OTRAS UTILIDADES"))
        val toolsCard = createSectionCard()
        toolsCard.addView(
            createActionRow(
                title = "APKs firmados",
                subtitle = "Ver ruta de salida del proyecto activo",
                onClick = onOpenSignedOutputs
            ).first
        )
        toolsCard.addView(createDivider())
        toolsCard.addView(
            createActionRow(
                title = "Diagnóstico de etapas",
                subtitle = "Resumen de compilación Kotlin, D8 y AAPT2",
                onClick = onOpenBuildDiagnostics
            ).first
        )
        toolsCard.addView(createDivider())
        toolsCard.addView(
            createActionRow(
                title = "Limpiar caché temporal",
                subtitle = "Depurar archivos intermedios de build",
                onClick = onClearTempCache
            ).first
        )
        root.addView(toolsCard)

        // Sección 3: Información
        root.addView(createSectionLabel("INFORMACIÓN"))
        val aboutCard = createSectionCard()
        aboutCard.addView(
            createActionRow(
                title = "Acerca de JKAPK",
                subtitle = "Arquitectura, pipeline y notas de versión",
                onClick = onOpenAbout
            ).first
        )
        root.addView(aboutCard)

        addView(root)
    }

    private fun createSectionLabel(label: String): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(colorAccentMint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), dp(16), dp(4), dp(6))
        }
    }

    private fun createSectionCard(): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_emerald_card)
        }
    }

    private fun createActionRow(
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): Pair<LinearLayout, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(12), dp(14), dp(12))
            val outValue = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
            setBackgroundResource(outValue.resourceId)
            setOnClickListener { onClick() }
        }
        val tvTitle = TextView(context).apply {
            text = title
            setTextColor(colorTextPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
        }
        val tvSub = TextView(context).apply {
            text = subtitle
            setTextColor(colorTextSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, 0)
        }
        row.addView(tvTitle)
        row.addView(tvSub)
        return row to tvSub
    }

    private fun createDivider(): View {
        return View(context).apply {
            setBackgroundColor(colorDivider)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
