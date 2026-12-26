/*
 * HIAI (Human Intelligence - Artificial Intelligence)
 * Copyright (C) 2026 palmace (https://github.com/palmace)
 *
 * Licensed under the GNU General Public License v3.0 or later.
 * See <https://www.gnu.org/licenses/>.
 */
package com.palmace.hiai

enum class HiaiViewMode {
    SIMPLE,
    TECHNICAL
}

enum class HiaiExpandableTarget {
    CODE_VESSEL,
    AI_CHAT
}

enum class HiaiWrapperKind {
    TRY_CATCH,
    IF_NON_NULL,
    DEBUG_LOG
}

data class HiaiCodeBlock(
    val id: String,
    val title: String,
    val kind: String,
    val startLine: Int,
    val endLine: Int,
    val code: String,
    val depth: Int = 1,
    val diagnosticCount: Int = 0
)

data class HiaiSnapshot(
    val id: Long,
    val label: String,
    val content: String
)

data class HiaiBlockPatch(
    val targetBlock: HiaiCodeBlock,
    val proposedCode: String,
    val rationale: String
)

fun interface HiaiAiPatchProvider {
    fun requestBlockPatch(
        block: HiaiCodeBlock,
        instruction: String,
        diagnosticSummary: String?,
        onResult: (Result<HiaiBlockPatch>) -> Unit
    )
}
