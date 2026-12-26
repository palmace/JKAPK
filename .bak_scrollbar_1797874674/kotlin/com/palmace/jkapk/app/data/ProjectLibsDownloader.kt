package com.palmace.jkapk.app.data

import com.palmace.jkapk.app.domain.ProjectWorkspace
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object ProjectLibsDownloader {

    data class DownloadSummary(
        val downloaded: List<String>,
        val skippedExisting: List<String>,
        val failed: List<String>
    )

    fun downloadDependenciesToLibs(
        workspace: ProjectWorkspace,
        cacheRoots: List<File> = emptyList()
    ): DownloadSummary {
        val libsDir = workspace.libsDir.apply { mkdirs() }
        val downloaded = mutableListOf<String>()
        val skippedExisting = mutableListOf<String>()
        val failed = mutableListOf<String>()

        val bases = listOf(
            "https://dl.google.com/dl/android/maven2",
            "https://repo1.maven.org/maven2"
        )
        val extensions = listOf("aar", "jar")

        for (coord in workspace.dependencies.distinct()) {
            val parts = coord.split(":")
            if (parts.size < 3) {
                failed.add("$coord (formato inválido)")
                continue
            }
            val group = parts[0].trim()
            val artifact = parts[1].trim()
            val version = parts[2].trim()
            if (group.isEmpty() || artifact.isEmpty() || version.isEmpty()) {
                failed.add("$coord (coordenada incompleta)")
                continue
            }

            val candidateNames = extensions.map { "${artifact}-${version}.$it" }
            val alreadyInLibs = candidateNames.any { name ->
                val f = File(libsDir, name)
                f.exists() && f.length() > 0L
            }
            if (alreadyInLibs) {
                skippedExisting.add(coord)
                continue
            }

            val localCached = cacheRoots.asSequence()
                .filter { it.exists() }
                .flatMap { root -> root.walkTopDown().filter { it.isFile && it.name in candidateNames && it.length() > 0L } }
                .firstOrNull()

            if (localCached != null) {
                val dst = File(libsDir, localCached.name)
                localCached.copyTo(dst, overwrite = true)
                downloaded.add("${localCached.name} (caché)")
                continue
            }

            val groupPath = group.replace('.', '/')
            var savedFile: File? = null
            for (base in bases) {
                for (ext in extensions) {
                    val fileName = "${artifact}-${version}.$ext"
                    val urlStr = "$base/$groupPath/$artifact/$version/$fileName"
                    val outFile = File(libsDir, fileName)
                    val ok = try {
                        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8_000
                            readTimeout = 15_000
                            requestMethod = "GET"
                            setRequestProperty("User-Agent", "JKAPK-LibsDownloader/1.0")
                        }
                        try {
                            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                                conn.inputStream.use { inp ->
                                    FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                                }
                                outFile.exists() && outFile.length() > 0L
                            } else {
                                false
                            }
                        } finally {
                            conn.disconnect()
                        }
                    } catch (_: Throwable) {
                        false
                    }

                    if (ok) {
                        savedFile = outFile
                        break
                    } else if (outFile.exists()) {
                        outFile.delete()
                    }
                }
                if (savedFile != null) break
            }

            if (savedFile != null) {
                downloaded.add(savedFile.name)
            } else {
                failed.add(coord)
            }
        }

        return DownloadSummary(downloaded, skippedExisting, failed)
    }
}
