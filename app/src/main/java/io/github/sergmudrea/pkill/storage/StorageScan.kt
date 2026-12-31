package io.github.sergmudrea.pkill.storage

import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

/** What kind of file it is, by extension. Used for the colours and the "by type" summary. */
enum class Kind(val key: String) {
    IMAGE("st.k_image"), VIDEO("st.k_video"), AUDIO("st.k_audio"), DOC("st.k_doc"),
    ARCHIVE("st.k_archive"), APK("st.k_apk"), OTHER("st.k_other");

    companion object {
        private val map: Map<String, Kind> = buildMap {
            listOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "dng", "raw", "svg").forEach { put(it, IMAGE) }
            listOf("mp4", "mkv", "avi", "mov", "3gp", "webm", "m4v", "ts", "wmv", "flv").forEach { put(it, VIDEO) }
            listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "wma", "mid").forEach { put(it, AUDIO) }
            listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt", "ods", "epub", "fb2", "djvu", "csv", "rtf", "md").forEach { put(it, DOC) }
            listOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "obb").forEach { put(it, ARCHIVE) }
            listOf("apk", "xapk", "apks", "apkm").forEach { put(it, APK) }
        }
        fun of(name: String): Kind = map[name.substringAfterLast('.', "").lowercase()] ?: OTHER
    }
}

/** One file or folder in the size tree. Folders keep their children; [size] of a folder is everything inside. */
class Node(val name: String, val path: String, val isDir: Boolean, var size: Long = 0, val modified: Long = 0) {
    val children = ArrayList<Node>()
    var files = 0
    val kind: Kind get() = if (isDir) Kind.OTHER else Kind.of(name)
    fun sorted(): List<Node> = children.sortedByDescending { it.size }
}

data class FileItem(val path: String, val size: Long, val modified: Long) {
    val name: String get() = path.substringAfterLast('/')
}

data class DupGroup(val size: Long, val files: List<FileItem>) {
    /** Space freed by keeping one copy. */
    val waste: Long get() = size * (files.size - 1)
}

data class StorageReport(
    val root: Node,
    val byKind: Map<Kind, Long>,
    val big: List<FileItem>,
    val all: List<FileItem>,
    val skipped: List<String>,
)

/**
 * Walks shared storage (/sdcard) and builds a size tree, the biggest files and a per-type summary.
 * Needs "All files access" on Android 11+ (Android/data and Android/obb stay closed to apps; adb can list them).
 * Symbolic links are not followed, so nothing is counted twice and the walk cannot loop.
 */
object StorageScan {
    const val BIG_MIN = 50L * 1024 * 1024
    private const val KEEP_MIN = 100L * 1024 // files kept for the duplicate search

    fun scan(rootPath: String, cancelled: () -> Boolean, progress: (Int, String) -> Unit): StorageReport {
        val rootFile = File(rootPath)
        val root = Node(rootFile.name.ifEmpty { rootPath }, rootFile.absolutePath, true)
        val byKind = HashMap<Kind, Long>()
        val all = ArrayList<FileItem>()
        val skipped = ArrayList<String>()
        var count = 0
        fun walk(dir: File, node: Node, depth: Int) {
            if (cancelled() || depth > 64) return
            val list = dir.listFiles()
            if (list == null) {
                skipped += dir.absolutePath
                return
            }
            for (f in list) {
                if (cancelled()) return
                if (isLink(f)) continue
                if (f.isDirectory) {
                    val child = Node(f.name, f.absolutePath, true, modified = f.lastModified())
                    walk(f, child, depth + 1)
                    node.children += child
                    node.size += child.size
                    node.files += child.files
                } else {
                    val len = f.length()
                    val child = Node(f.name, f.absolutePath, false, len, f.lastModified())
                    node.children += child
                    node.size += len
                    node.files++
                    byKind.merge(child.kind, len, Long::plus)
                    if (len >= KEEP_MIN) all += FileItem(child.path, len, child.modified)
                    if (++count % 500 == 0) progress(count, dir.absolutePath)
                }
            }
        }
        walk(rootFile, root, 0)
        progress(count, "")
        val big = all.filter { it.size >= BIG_MIN }.sortedByDescending { it.size }.take(200)
        return StorageReport(root, byKind, big, all, skipped)
    }

    private fun isLink(f: File): Boolean = try {
        java.nio.file.Files.isSymbolicLink(f.toPath()) // Android 8+ and the JVM
    } catch (e: Throwable) {
        runCatching { f.canonicalFile.name != f.name || f.canonicalFile.parent != f.parentFile?.canonicalPath }.getOrDefault(false)
    }

    /**
     * Same size → same first and last 64 KB → same full SHA-256. Only the last step reads whole files,
     * and only for files that already matched twice.
     */
    fun duplicates(files: List<FileItem>, minSize: Long = 1024 * 1024, cancelled: () -> Boolean, progress: (Int, Int) -> Unit): List<DupGroup> {
        val bySize = files.filter { it.size >= minSize }.groupBy { it.size }.values.filter { it.size > 1 }
        val total = bySize.sumOf { it.size }
        var done = 0
        val out = ArrayList<DupGroup>()
        for (group in bySize) {
            if (cancelled()) break
            val byQuick = group.groupBy { runCatching { quickHash(it.path, it.size) }.getOrNull() }
                .filterKeys { it != null }.values.filter { it.size > 1 }
            for (g in byQuick) {
                val byFull = g.groupBy { runCatching { fullHash(it.path) }.getOrNull() }
                    .filterKeys { it != null }.values.filter { it.size > 1 }
                byFull.forEach { out += DupGroup(it.first().size, it.sortedBy { f -> f.modified }) }
            }
            done += group.size
            progress(done, total)
        }
        return out.sortedByDescending { it.waste }
    }

    private fun quickHash(path: String, size: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(path, "r").use { f ->
            val buf = ByteArray(64 * 1024)
            val n = f.read(buf)
            if (n > 0) md.update(buf, 0, n)
            if (size > buf.size * 2) {
                f.seek(size - buf.size)
                val m = f.read(buf)
                if (m > 0) md.update(buf, 0, m)
            }
        }
        return hex(md.digest())
    }

    private fun fullHash(path: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(path).use { s ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = s.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Which copy to keep by default: the one in DCIM/Camera, else the oldest. */
    fun keeper(g: DupGroup): FileItem =
        g.files.firstOrNull { "/DCIM/" in it.path } ?: g.files.minBy { it.modified }

    /** Removes a node from the tree after deletion, fixing the sizes of every folder above it. */
    fun removeFromTree(root: Node, path: String) {
        fun go(n: Node): Long? {
            val i = n.children.indexOfFirst { it.path == path }
            if (i >= 0) {
                val gone = n.children.removeAt(i)
                n.size -= gone.size
                return gone.size
            }
            for (c in n.children) if (c.isDir && path.startsWith(c.path + "/")) {
                val s = go(c) ?: return null
                n.size -= s
                return s
            }
            return null
        }
        go(root)
    }

    /** Only paths inside shared storage are ever deleted. */
    fun deletable(path: String, root: String): Boolean {
        val canon = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        val r = runCatching { File(root).canonicalPath }.getOrNull() ?: return false
        return canon.startsWith("$r/") && canon != r && !canon.contains("/../")
    }

    fun delete(path: String): Boolean {
        val f = File(path)
        return if (f.isDirectory) f.deleteRecursively() else f.delete()
    }
}

/** Squarified treemap: rectangles with areas proportional to sizes, as close to squares as possible. */
object Treemap {
    data class R(val x: Float, val y: Float, val w: Float, val h: Float)

    fun layout(sizes: List<Double>, w: Float, h: Float): List<R> {
        val out = MutableList(sizes.size) { R(0f, 0f, 0f, 0f) }
        val total = sizes.sum()
        if (total <= 0 || w <= 0 || h <= 0) return out
        val scale = (w.toDouble() * h) / total
        val idx = sizes.indices.filter { sizes[it] > 0 }.sortedByDescending { sizes[it] }
        var x = 0.0; var y = 0.0; var rw = w.toDouble(); var rh = h.toDouble()
        var i = 0
        while (i < idx.size) {
            val side = minOf(rw, rh)
            val row = ArrayList<Int>()
            var rowSum = 0.0
            fun worst(sum: Double, items: List<Int>): Double {
                if (items.isEmpty()) return Double.MAX_VALUE
                val s2 = sum * sum
                val mx = items.maxOf { sizes[it] * scale }
                val mn = items.minOf { sizes[it] * scale }
                return maxOf(side * side * mx / s2, s2 / (side * side * mn))
            }
            while (i < idx.size) {
                val a = sizes[idx[i]] * scale
                val nr = row + idx[i]
                if (row.isEmpty() || worst(rowSum + a, nr) <= worst(rowSum, row)) {
                    row += idx[i]; rowSum += a; i++
                } else break
            }
            val thick = rowSum / side
            var off = 0.0
            for (k in row) {
                val len = sizes[k] * scale / thick
                out[k] = if (rw >= rh) R(x.toFloat(), (y + off).toFloat(), thick.toFloat(), len.toFloat())
                else R((x + off).toFloat(), y.toFloat(), len.toFloat(), thick.toFloat())
                off += len
            }
            if (rw >= rh) { x += thick; rw -= thick } else { y += thick; rh -= thick }
        }
        return out
    }
}
