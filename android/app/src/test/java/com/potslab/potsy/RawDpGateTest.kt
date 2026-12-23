package com.potslab.potsy

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-4 grep-гейт: UI-код `feature/<module>/src/main` и `app/src/main` не содержит сырых
 * размеров `NN.dp` — только токены `LocalPotsyDimens`/`PotsyShapes` (исключение — `PotsyDimens.kt`).
 */
class RawDpGateTest {

    private val rawDp = Regex("""\d+(\.\d+)?\.dp\b""")

    private fun sources(): List<File> {
        val root = File("..").canonicalFile
        val dirs = listOf(File("src/main"), root.resolve("feature"))
        return dirs.flatMap { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.path.contains("src/main") }
                .filter { it.name != "PotsyDimens.kt" && !it.path.contains("/build/") }
                .toList()
        }
    }

    @Test
    fun featureAndAppMainHaveNoRawDp() {
        val files = sources()
        assertTrue("sources not found", files.isNotEmpty())
        val violations =
            files.flatMap { file ->
                file.readLines().mapIndexedNotNull { idx, line ->
                    val code = line.substringBefore("//").trim()
                    val isComment = code.startsWith("*") || code.startsWith("/*") || code.startsWith("import ")
                    if (!isComment && rawDp.containsMatchIn(code)) "${file.path}:${idx + 1}: $code" else null
                }
            }
        assertTrue("Сырые .dp в UI (используйте токены dimens): $violations", violations.isEmpty())
    }
}
