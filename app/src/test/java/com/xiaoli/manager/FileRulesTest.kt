package com.xiaoli.manager

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileRulesTest {
    @Test fun dotFilesAndFolders() {
        for (dir in listOf(true,false)) {
            assertFalse(FileRules(true,"").visible(".cache",dir))
            assertTrue(FileRules(false,"").visible(".cache",dir))
            assertTrue(FileRules(true,"").visible("a.b",dir))
        }
    }

    @Test fun includeAndExclude() {
        val filter = FileRules(true,"*.jpg， *.png, !缩略图*")
        assertTrue(filter.visible("照片.JPG",false))
        assertTrue(filter.visible("图.png",false))
        assertFalse(filter.visible("缩略图9.png",false))
        assertFalse(filter.visible("图.png.tmp",false))
        assertTrue(filter.visible("下载",true))
        assertFalse(filter.visible(".下载",true))
    }

    @Test fun exclusionsAndKeywords() {
        val hidden = FileRules(false,"!*.tmp;!*.bak")
        assertTrue(hidden.visible("文档",false))
        assertFalse(hidden.visible("文档.BAK",false))
        assertTrue(FileRules(true,"合同").visible("重要合同.docx",false))
        assertFalse(FileRules(true,"a*a").visible("a",false))
        assertTrue(FileRules(true,"a*b*c").visible("a-BC",false))
    }

    @Test fun dispatch() {
        assertEquals("application/vnd.android.package-archive",FileRules.type("APK"))
        assertEquals("image/jpeg",FileRules.type("JpG"))
        assertEquals("video/mp4",FileRules.type("mp4"))
        assertEquals("application/pdf",FileRules.type("pdf"))
        assertNull(FileRules.type("unknown"))
    }

    @Test fun onlyAuthorizedDescendants() {
        val base = Files.createTempDirectory("scoped").toFile()
        try {
            assertEquals(File(base,"folder"),SystemPaths.child(base,listOf("folder")))
            for (name in listOf("../escape","..","/data","a/b")) {
                assertThrows(IllegalArgumentException::class.java) { SystemPaths.child(base,listOf(name)) }
            }
            val link = Files.createSymbolicLink(File(base,"link").toPath(),base.toPath().parent)
            try {
                assertThrows(IllegalArgumentException::class.java) { SystemPaths.child(base,listOf("link")) }
            } finally { Files.delete(link) }
        } finally { base.delete() }
    }
}
