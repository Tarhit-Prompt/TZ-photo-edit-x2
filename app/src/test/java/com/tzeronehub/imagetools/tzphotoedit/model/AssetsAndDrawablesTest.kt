package com.tzeronehub.imagetools.tzphotoedit.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AssetsAndDrawablesTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull { File(it, "src/main/assets/fonts/list").exists() }
            ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    @Test
    fun poppinsFontsAreCompletelyBundledAndListed() {
        val appDir = resolveAppDir()
        val listFile = File(appDir, "src/main/assets/fonts/list")
        val categories = listFile.readText().split(";").map { it.trim() }.filter { it.isNotEmpty() }
        assertTrue("Poppins must be listed in fonts/list", categories.contains("Poppins"))

        val poppinsDir = File(appDir, "src/main/assets/fonts/Poppins")
        assertTrue("Poppins asset folder must exist", poppinsDir.isDirectory)

        val bundled = poppinsDir.listFiles()?.map { it.name }?.sorted().orEmpty()
        assertEquals("All 22 Poppins font files must be bundled", 22, bundled.size)

        val sourcePoppinsDir = File(appDir.parentFile ?: File(".."), "poppins")
        if (sourcePoppinsDir.isDirectory) {
            val expected = sourcePoppinsDir.listFiles()
                ?.filter { it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true) }
                ?.map { it.name }
                ?.sorted()
                .orEmpty()
            assertEquals(expected, bundled)
        }
    }

    @Test
    fun upgradedVectorIconsAreValidAndMaskFree() {
        val appDir = resolveAppDir()
        val drawablesDir = File(appDir, "src/main/res/drawable")
        val required = listOf(
            "ic_themes.xml",
            "ic_bezier.xml",
            "ic_effects.xml",
            "ic_stickers.xml",
            "ic_hdr_save.xml",
            "ic_image_size.xml",
            "ic_advance_image_size.xml"
        )
        for (name in required) {
            val f = File(drawablesDir, name)
            assertTrue("$name must exist", f.isFile)
            val xml = f.readText()
            assertTrue("$name must be an Android vector drawable", xml.contains("<vector") && xml.contains("android:pathData="))
            assertTrue("$name must not rely on unsupported SVG masks", !xml.contains("<mask"))
        }

        val controllerFile = File(appDir, "src/main/java/com/tzeronehub/imagetools/tzphotoedit/ui/BottomStripController.kt")
        val controllerSrc = controllerFile.readText()
        assertTrue(
            "image size must keep R.drawable.ic_image_size",
            controllerSrc.contains("\"bg_image_size\" -> addStripAction(R.drawable.ic_image_size, entry.label)")
        )
        assertTrue(
            "advance size must use R.drawable.ic_advance_image_size",
            controllerSrc.contains("\"bg_advance_size\" -> addStripAction(R.drawable.ic_advance_image_size, entry.label)")
        )
        val bgTools = ToolsModifierStore.defaultToolsFor(ToolArea.BACKGROUND)
        assertEquals("image size", bgTools.first { it.id == "bg_image_size" }.label)
        assertEquals("advance size", bgTools.first { it.id == "bg_advance_size" }.label)
    }

    @Test
    fun fontDisplayName_formatsAndDisambiguatesExtensions() {
        assertEquals("Poppins Regular (TTF)", AssetRepository.buildFontDisplayName("Poppins-Regular.ttf", true))
        assertEquals("Poppins Regular (OTF)", AssetRepository.buildFontDisplayName("Poppins-Regular.otf", true))
        assertEquals("Poppins SemiBold", AssetRepository.buildFontDisplayName("Poppins-SemiBold.ttf", false))
        assertEquals("Poppins BlackItalic", AssetRepository.buildFontDisplayName("Poppins-BlackItalic.ttf", false))
    }
}
