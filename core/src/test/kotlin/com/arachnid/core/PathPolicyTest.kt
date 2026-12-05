package com.arachnid.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PathPolicyTest {

    private fun accepted(path: String): String {
        val result = PathPolicy.sanitize(path)
        assertTrue(result is PathPolicy.Result.Accepted, "expected '$path' to be accepted, got $result")
        return (result as PathPolicy.Result.Accepted).normalized
    }

    private fun rejected(path: String) {
        assertTrue(PathPolicy.sanitize(path) is PathPolicy.Result.Rejected, "expected '$path' to be rejected")
    }

    @Test
    fun `accepts ordinary relative paths`() {
        assertEquals("game/bin/game.exe", accepted("game/bin/game.exe"))
        assertEquals("a.txt", accepted("a.txt"))
        assertEquals("dir with space/file.dat", accepted("dir with space/file.dat"))
    }

    @Test
    fun `normalises windows separators`() {
        assertEquals("game/bin/game.exe", accepted("game\\bin\\game.exe"))
    }

    @Test
    fun `rejects traversal, absolute and drive paths`() {
        listOf("..", "../evil", "a/../../evil", "/etc/passwd", "\\\\server\\share", "C:\\Windows\\evil.dll", "a\\..\\..\\x")
            .forEach(::rejected)
    }

    @Test
    fun `rejects reserved device names`() {
        listOf("CON", "con.txt", "PRN.log", "AUX", "NUL.dat", "COM1", "LPT9.ini").forEach(::rejected)
    }

    @Test
    fun `rejects control characters and odd trailing characters`() {
        rejected("bad\u0001name.txt")
        rejected("trailing./file")
        rejected("trailing /file")
        rejected("a//b")
        rejected("a".repeat(600))
    }

    @Test
    fun `limits component count`() {
        val deep = (1..40).joinToString("/") { "d$it" }
        rejected(deep)
    }

    @Test
    fun `extension helpers behave`() {
        assertEquals("exe", PathPolicy.extensionOf("Game.EXE"))
        assertEquals("", PathPolicy.extensionOf("noextension"))
        assertEquals("", PathPolicy.extensionOf(".hidden"))
        assertTrue(PathPolicy.looksLikeWindowsBinary("Game.EXE"))
        assertFalse(PathPolicy.looksLikeWindowsBinary("readme.txt"))
    }

    @Test
    fun `guesses a primary executable while ignoring installers`() {
        val candidates = listOf(
            "setup.exe" to 5_000_000L,
            "Game.exe" to 12_000_000L,
            "unins000.exe" to 800_000L,
            "readme.txt" to 1_000L,
        )
        assertEquals("Game.exe", PathPolicy.guessPrimaryExecutable(candidates)?.first)
        assertEquals(null, PathPolicy.guessPrimaryExecutable(emptyList()))
    }
}
