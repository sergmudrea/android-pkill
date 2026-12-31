package io.github.sergmudrea.pkill

import io.github.sergmudrea.pkill.storage.FileItem
import io.github.sergmudrea.pkill.storage.Kind
import io.github.sergmudrea.pkill.storage.Node
import io.github.sergmudrea.pkill.storage.StorageScan
import io.github.sergmudrea.pkill.storage.Treemap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class StorageTest {
    @Test fun treemapAreasMatchSizes() {
        val sizes = listOf(256.0, 130.0, 60.0, 30.0, 10.0, 5.0)
        val r = Treemap.layout(sizes, 400f, 200f)
        val total = sizes.sum()
        r.forEachIndexed { i, x ->
            val want = sizes[i] / total * 400 * 200
            assertTrue("tile $i area ${x.w * x.h} vs $want", abs(x.w * x.h - want) < want * 0.01 + 1)
            assertTrue(x.x >= -0.01f && x.y >= -0.01f && x.x + x.w <= 400.01f && x.y + x.h <= 200.01f)
        }
    }

    @Test fun treemapEmptyAndZero() {
        assertEquals(0, Treemap.layout(emptyList(), 100f, 100f).size)
        val r = Treemap.layout(listOf(0.0, 5.0), 100f, 100f)
        assertEquals(0f, r[0].w * r[0].h)
    }

    @Test fun kinds() {
        assertEquals(Kind.IMAGE, Kind.of("IMG_1.JPG"))
        assertEquals(Kind.VIDEO, Kind.of("a.mp4"))
        assertEquals(Kind.APK, Kind.of("x.apk"))
        assertEquals(Kind.OTHER, Kind.of("noext"))
    }

    @Test fun scanAndDuplicates() {
        val root = File(System.getProperty("java.io.tmpdir"), "pkill-st-" + System.nanoTime()).apply { mkdirs() }
        val data = ByteArray(2 * 1024 * 1024) { (it % 251).toByte() }
        File(root, "a").mkdirs(); File(root, "b").mkdirs()
        File(root, "a/one.bin").writeBytes(data)
        File(root, "b/two.bin").writeBytes(data)
        File(root, "b/other.bin").writeBytes(data.copyOf().also { it[it.size - 1] = 7 })
        File(root, "small.txt").writeText("hi")
        val rep = StorageScan.scan(root.absolutePath, { false }) { _, _ -> }
        assertEquals(4, rep.root.files)
        assertEquals(3L * data.size + 2, rep.root.size)
        assertEquals("b", rep.root.sorted().first().name)
        val d = StorageScan.duplicates(rep.all, cancelled = { false }) { _, _ -> }
        assertEquals(1, d.size)
        assertEquals(2, d[0].files.size)
        StorageScan.removeFromTree(rep.root, File(root, "b/two.bin").absolutePath)
        assertEquals(2L * data.size + 2, rep.root.size)
        assertTrue(StorageScan.deletable(File(root, "a/one.bin").absolutePath, root.absolutePath))
        assertFalse(StorageScan.deletable(root.absolutePath, root.absolutePath))
        assertFalse(StorageScan.deletable(root.parentFile!!.absolutePath, root.absolutePath))
        root.deleteRecursively()
    }

    @Test fun keeperPrefersCamera() {
        val g = io.github.sergmudrea.pkill.storage.DupGroup(10, listOf(FileItem("/s/Download/x.jpg", 10, 1), FileItem("/s/DCIM/Camera/x.jpg", 10, 5)))
        assertEquals("/s/DCIM/Camera/x.jpg", StorageScan.keeper(g).path)
        assertEquals(10L, g.waste)
        Node("x", "/x", true)
    }
}
