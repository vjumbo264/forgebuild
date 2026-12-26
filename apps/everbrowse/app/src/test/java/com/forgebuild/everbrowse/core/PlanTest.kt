package com.forgebuild.everbrowse.core

import com.forgebuild.everbrowse.core.download.Category
import com.forgebuild.everbrowse.core.download.DownloadTask
import com.forgebuild.everbrowse.core.download.Plan
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTest {
    @Test fun eachCategory() {
        val cases = mapOf("a.zip" to Category.COMPRESSED, "a.PDF" to Category.DOCUMENTS, "a.mp3" to Category.MUSIC,
            "a.mkv" to Category.VIDEO, "a.png" to Category.IMAGES, "a.apk" to Category.PROGRAMS, "a.qqq" to Category.OTHER)
        cases.forEach { (name, category) -> assertEquals(name, category, Category.of(name)) }
        assertEquals(Category.VIDEO, Category.of("noext", "video/mp4"))
    }

    @Test fun duplicatesAndNumbering() {
        val dir = Files.createTempDirectory("plan").toFile()
        File(dir, "a.zip").writeText("x")
        fun task(url: String, name: String) =
            DownloadTask("id-$name", url, name, "", null, null, null, null, null, dir.absolutePath, 0)
        val tasks = listOf(task("https://h/1", "a (2).zip"), task("https://h/2", "b.zip"))
        assertEquals("a (3).zip", Plan.numbered("a.zip", dir, tasks))
        assertEquals("c.zip", Plan.numbered("c.zip", dir, tasks))
        assertEquals(1, Plan.duplicates(tasks, "https://h/1", "zzz", dir).size)
        assertEquals(1, Plan.duplicates(tasks, "https://h/9", "b.zip", dir).size)
        assertTrue(Plan.duplicates(tasks, "https://h/9", "n.zip", dir).isEmpty())
    }

    @Test fun namesAndFolders() {
        assertTrue(Plan.middle("a-very-long-file-name-that-never-seems-to-end-at-all.tar.gz").endsWith(".tar.gz"))
        assertEquals("short.zip", Plan.middle("short.zip"))
        assertEquals("EverBrowse", Plan.folderName("../.."))
        assertEquals("Mine/Files", Plan.folderName("/Mine//Files/"))
    }
}
