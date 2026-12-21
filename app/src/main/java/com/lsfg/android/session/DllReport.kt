package com.lsfg.android.session

import java.io.File

/**
 * What the last imported Lossless.dll contained, as counted by the native extractor.
 *
 * [appVersion] is the Windows application version. The LSFG models are detected from the
 * shaders themselves, because one application version can carry several models.
 */
data class DllReport(
    val appVersion: String?,
    val lsfg31Ready: Boolean,
    val lsfg31Fp16: Boolean,
    val lsfg40Found: Boolean,
    val lsfg40Translated: Boolean,
) {
    companion object {
        private const val LSFG31_COUNT = 48
        private const val LSFG40_COUNT = 32

        /** Null when nothing was imported with a build that writes reports. */
        fun load(cacheDir: File): DllReport? {
            val file = File(cacheDir, "report.txt")
            if (!file.isFile) return null
            val values = runCatching {
                file.readLines().mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
                }.toMap()
            }.getOrNull() ?: return null
            fun count(key: String) = values[key]?.toIntOrNull() ?: 0
            return DllReport(
                appVersion = values["app_version"]?.takeIf { it.isNotBlank() },
                lsfg31Ready = count("lsfg31_dxbc") == LSFG31_COUNT,
                lsfg31Fp16 = count("lsfg31_fp16") == LSFG31_COUNT,
                lsfg40Found = count("lsfg40_dxbc") == LSFG40_COUNT,
                lsfg40Translated = count("lsfg40_translated") == LSFG40_COUNT,
            )
        }
    }
}
