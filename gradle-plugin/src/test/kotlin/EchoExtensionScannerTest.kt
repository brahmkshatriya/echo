package dev.brahmkshatriya.echo.gradle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EchoExtensionScannerTest {

    @Test
    fun resolvesSameFileTopLevelConstValDeclaredBeforeAndAfterExtension() {
        val src = """
            package com.example.ext

            import dev.brahmkshatriya.echo.Extension
            import dev.brahmkshatriya.echo.dsl.extension

            private const val FIRST_ID = "first_ext"

            @Extension(FIRST_ID)
            val first = extension {}

            @Extension(id = SECOND_ID)
            fun second() = extension {}

            internal const val SECOND_ID: String = "second_ext"
        """.trimIndent()

        val found = EchoExtensionScanner.scanSource(src, "Sample.kt")
        assertEquals(2, found.size)
        assertEquals("first_ext", found[0].id)
        assertEquals("second_ext", found[1].id)
    }

    @Test
    fun computeRuntimeIdMatchesCanonicalFormat() {
        val manifest = "mod-a\tmod-a.wasm\nmod-b\tmod-b.wasm\n"
        val modules = mapOf(
            "mod-a.wasm" to byteArrayOf(0, 97, 115, 109, 1, 0, 0, 0, 1),
            "mod-b.wasm" to byteArrayOf(0, 97, 115, 109, 1, 0, 0, 0, 2),
        )
        val id = computeRuntimeIdFromLines(manifest) { modules[it] }
        assertNotNull(id)
        assertTrue(id.startsWith("rt-"))
        assertEquals(19, id.length)
        assertEquals(id, computeRuntimeIdFromLines(manifest) { modules[it] })
    }
}
