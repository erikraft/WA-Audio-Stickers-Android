package com.erikraft.soundstickers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipFilesTest {
    @Test
    fun stripsAccentsSpacesAndUnsafeCharacters() {
        assertEquals(
            "audio-do-ze-praia",
            ClipFiles.sanitizedBaseName("Áudio do Zé (praia).mp4")
        )
    }

    @Test
    fun keepsOnlyAsciiLettersDigitsAndSeparators() {
        val name = ClipFiles.sanitizedBaseName("../../etc/passwd\u0000.mp4")
        assertFalse(name.contains("/"))
        assertFalse(name.contains(".."))
        assertTrue(name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' })
    }

    @Test
    fun fallsBackWhenNothingUsableRemains() {
        assertEquals("erikraft-sound-clip", ClipFiles.sanitizedBaseName("🎵🎵.mp4"))
        assertEquals("erikraft-sound-clip", ClipFiles.sanitizedBaseName(""))
    }

    @Test
    fun suggestedNameIsAlwaysAnMp4File() {
        assertEquals("musica-com-som.mp4", ClipFiles.suggestedFileName("Música.mov"))
    }
}
