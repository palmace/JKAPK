package com.palmace.jkapk.app.ai

import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object AiBackupManager {
    fun backupFile(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloads, "JKAPK")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "ai-backup.json")
    }

    fun hasBackup(): Boolean {
        val f = backupFile()
        return f.exists() && f.length() > 0L
    }

    fun deleteBackup(): Boolean {
        val f = backupFile()
        return if (f.exists()) f.delete() else true
    }

    fun saveAllProviders(
        loader: (AiProvider) -> List<AiChatMessage>,
        serialize: (List<AiChatMessage>) -> JSONArray
    ) {
        try {
            val providersObj = JSONObject()
            for (provider in AiProvider.entries) {
                providersObj.put(provider.name, serialize(loader(provider)))
            }
            val root = JSONObject()
                .put("version", 1)
                .put("updatedAtMs", System.currentTimeMillis())
                .put("providers", providersObj)

            val file = backupFile()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Exception) {
        }
    }

    fun loadAllProviders(
        deserialize: (JSONArray, AiProvider) -> List<AiChatMessage>
    ): Map<AiProvider, List<AiChatMessage>> {
        val out = mutableMapOf<AiProvider, List<AiChatMessage>>()
        val file = backupFile()
        if (!file.exists()) return out
        try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val providersObj = root.optJSONObject("providers") ?: return out
            for (provider in AiProvider.entries) {
                val arr = providersObj.optJSONArray(provider.name) ?: continue
                out[provider] = deserialize(arr, provider)
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun backupDirectory(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(downloads, "JKAPK")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun mirrorExportFile(exported: File?) {
        if (exported == null || !exported.exists()) return
        try {
            val target = File(backupDirectory(), exported.name)
            exported.copyTo(target, overwrite = true)
        } catch (_: Exception) {
        }
    }

    fun listCandidateJsonFiles(extraDir: File? = null): List<File> {
        val files = mutableListOf<File>()
        val pubDir = backupDirectory()
        if (pubDir.exists()) {
            pubDir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
                ?.let { files.addAll(it) }
        }
        if (extraDir != null && extraDir.exists()) {
            extraDir.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
                ?.let { files.addAll(it) }
        }
        return files.distinctBy { it.absolutePath }.sortedByDescending { it.lastModified() }
    }

    fun readJsonFile(file: File): String? = runCatching {
        if (file.exists() && file.canRead()) file.readText(Charsets.UTF_8) else null
    }.getOrNull()
}
