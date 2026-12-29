package com.wittrplayer.workflow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Which tool of Android the rig asks for an emulator image. */
class SdkTest {

    @get:Rule val sdk = TemporaryFolder()
    private val image = Kind.IMAGES.getValue(11)

    private fun have(vararg tools: String) = tools.forEach { sdk.root.resolve(it).apply { parentFile.mkdirs(); writeText("") } }
    private fun commands(isWindows: Boolean = false) = Sdk.installCommands(sdk.root, image, isWindows).map { command ->
        command.map { it.removePrefix(sdk.root.path).replace('\\', '/') }
    }

    @Test
    fun `older tools have sdkmanager`() {
        have("cmdline-tools/latest/bin/sdkmanager")
        assertEquals(listOf(listOf("/cmdline-tools/latest/bin/sdkmanager", "--install", "system-images;android-30;default;x86_64")), commands())
    }

    @Test
    fun `newer tools have android, which writes the name in another way`() {
        have("cmdline-tools/latest/bin/android.exe")
        val command = commands(isWindows = true).single()
        assertEquals("/cmdline-tools/latest/bin/android.exe", command.first())
        assertEquals(listOf("sdk", "install", "system-images/android-30/default/x86_64"), command.takeLast(3))
    }

    @Test
    fun `with both, android goes first`() {
        have("cmdline-tools/latest/bin/sdkmanager.bat", "cmdline-tools/latest/bin/android.exe")
        assertEquals(listOf("/cmdline-tools/latest/bin/android.exe", "/cmdline-tools/latest/bin/sdkmanager.bat"), commands(isWindows = true).map { it.first() })
    }

    @Test
    fun `tools in a folder with a version number count as well`() {
        have("cmdline-tools/24.0/bin/android")
        assertEquals("/cmdline-tools/24.0/bin/android", commands().single().first())
    }

    @Test
    fun `without any tool, or when it fails, the message names the image and the way through Android Studio`() {
        assertEquals(emptyList<List<String>>(), commands())
        for (android in Kind.IMAGES.keys) {
            val text = Sdk.missing(Kind(android, "phone"), listOf("android.exe said: no route to host"))
            assertTrue(text, Kind.IMAGES.getValue(android) in text)
            assertTrue(text, "Tools > SDK Manager" in text && "Show Package Details" in text && "Android $android " in text)
            assertFalse(text, "--licenses" in text)
        }
    }
}
