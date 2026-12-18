package com.xiaoli.manager

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class StorageServiceTest {
    @get:Rule val tmp = TemporaryFolder()

    // Exercise the reader's actual Binder path format, without requiring a device.
    private fun reader(uid: Int): SystemReader {
        val files = ServiceFiles(tmp.root)
        return SystemReader(object : IStorage {
            override fun entries(path: String) = files.entries(path,uid)
            override fun read(path: String) = error("Unexpected descriptor request")
            override fun destroy() = error("Unexpected service shutdown")
            override fun asBinder() = error("Unexpected binder lookup")
        })
    }

    @Test fun bothPanelsCanOpenDataOnOneConnection() {
        tmp.newFolder("0","Android","data","com.example")
        val pending = PendingServiceActions<SystemReader>()
        val results = mutableMapOf<Int,List<Entry>>()
        for (panel in 0..1) pending.put(panel) { results[panel] = it.list(listOf("Android/data")) }
        pending.dispatch(reader(10123))
        val expected = listOf(Entry("com.example",true))
        assertEquals(expected,results[0])
        assertEquals(expected,results[1])
        assertTrue(pending.isEmpty())
    }

    @Test fun directoryAndFileUseSameCallerProfile() {
        val files = ServiceFiles(tmp.root)
        for ((uid,user) in listOf(10123 to "0", 1010123 to "10")) {
            for (kind in listOf("data","obb")) {
                val dir = tmp.newFolder(user,"Android",kind,"com.example","files")
                val name = "示例 $user.txt"
                File(dir,name).writeText("user $user")
                val path = listOf("Android/$kind","com.example","files")
                assertEquals(listOf(Entry(name,false)),reader(uid).list(path))
                assertEquals("user $user", files.readableFile((path + name).joinToString("/"),uid).readText())
            }
        }
        assertFalse(files.resolve("Android/obb/com.example/files/示例 0.txt",1010123).exists())
    }

    @Test fun noFallbackToAnotherProfileOrOutsideRoot() {
        val files = ServiceFiles(tmp.root)
        tmp.newFolder("0","Android","data","example")
        assertThrows(IllegalStateException::class.java) { files.entries("Android/data",1010123) }
        assertThrows(IllegalArgumentException::class.java) { files.entries("Android/data",-1) }
        for (bad in listOf("/storage/emulated/0/Android/data","Android/media","Android/obb/..",
            "Android/data/../../10","Android/data//test","Android/data/./test","Android/data/aa\\bb")) {
            assertThrows(IllegalArgumentException::class.java) { files.resolve(bad,10123) }
        }
    }

    @Test fun refusesSymlinksEvenAtDataRoot() {
        val file = tmp.newFile("outside")
        val android = tmp.newFolder("0","Android")
        val obb = tmp.newFolder("0","Android","obb")
        Files.createSymbolicLink(File(android,"data").toPath(),obb.toPath())
        Files.createSymbolicLink(File(obb,"redirect").toPath(),file.toPath())
        val files = ServiceFiles(tmp.root)
        assertThrows(IllegalArgumentException::class.java) { files.entries("Android/data",10123) }
        assertTrue(files.entries("Android/obb",10123).isEmpty())
        assertThrows(IllegalArgumentException::class.java) { files.readableFile("Android/obb/redirect",10123) }
    }

    @Test fun latestTapPerPanelAndCancelAreIndependent() {
        val pending = PendingServiceActions<Unit>()
        val events = mutableListOf<String>()
        pending.put(0) { events.add("stale") }
        pending.put(1) { events.add("other") }
        pending.put(0) { events.add("updated") }
        pending.dispatch(Unit)
        pending.dispatch(Unit)
        assertEquals(listOf("updated","other"),events)
        pending.put(0) { events.add("left") }
        pending.put(1) { events.add("right") }
        pending.cancel(0)
        pending.dispatch(Unit)
        assertEquals(listOf("updated","other","right"),events)
        pending.put(0) { fail("Canceled request") }
        pending.clear()
        pending.dispatch(Unit)
    }
}
