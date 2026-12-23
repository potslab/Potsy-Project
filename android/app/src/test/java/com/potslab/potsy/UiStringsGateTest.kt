package com.potslab.potsy

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-2 grep-гейт: пользовательский UI (`feature/<module>/src/main`, `app/src/main` кроме `di/`)
 * не содержит служебных/dev-строк (исключений, классов хранилища, локальных адресов,
 * мостовых URL, имён системных сервисов). Читает исходники — ловит новые строки сразу.
 */
class UiStringsGateTest {

    private val forbidden = listOf("NotImplementedError", "SafeStorage", "127.0.0.1", "ws://", "CallScreeningService")

    private fun uiSources(): List<File> {
        val root = File("..").canonicalFile
        val dirs = listOf(File("src/main"), root.resolve("feature"))
        return dirs.flatMap { dir ->
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.path.contains("src/main") }
                .filter {
                    !it.path.contains("/di/") &&
                        (it.name.endsWith("Screen.kt") || it.name.endsWith("Screens.kt") || it.parentFile?.name == "potsy")
                }
                .toList()
        }
    }

    @Test
    fun featureAndAppUiSourcesHaveNoDevStrings() {
        val sources = uiSources()
        assertTrue("sources not found", sources.isNotEmpty())
        val violations =
            sources.flatMap { file ->
                file.readLines().mapIndexedNotNull { idx, line ->
                    val code = line.substringBefore("//").trim()
                    val isComment = code.startsWith("*") || code.startsWith("/*") || code.startsWith("import ")
                    if (!isComment && forbidden.any { code.contains(it) }) {
                        "${file.path}:${idx + 1}: $code"
                    } else {
                        null
                    }
                }
            }
        assertTrue("Dev/служебные строки в UI: $violations", violations.isEmpty())
    }

    @Test
    fun featureAndAppScreensShowHumanLabels() {
        val screens = uiSources().filter { it.name.endsWith("Screens.kt") }
        assertTrue("screens not found", screens.isNotEmpty())
        val violations =
            screens.flatMap { file ->
                file.readLines().mapIndexedNotNull { idx, line ->
                    val code = line.substringBefore("//")
                    val bad =
                        code.contains("TELEPHONY") ||
                            code.contains("CallScreeningService") ||
                            code.contains(".state.name") ||
                            code.contains(".role.name") ||
                            code.contains("allowCloud=") ||
                            code.contains("status.uppercase()")
                    if (bad) "${file.path}:${idx + 1}: ${code.trim()}" else null
                }
            }
        assertTrue("Служебные идентификаторы в UI-строках: $violations", violations.isEmpty())
    }
}
