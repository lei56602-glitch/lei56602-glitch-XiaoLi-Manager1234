package com.xiaoli.manager

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as D
import java.io.*
import java.util.zip.*

data class Item(val uri: Uri, val name: String, val dir: Boolean, val size: Long = -1, val modified: Long = 0) {
    val file get() = if (uri.scheme == "file") File(requireNotNull(uri.path)) else null
    val id get() = file?.path ?: D.getDocumentId(uri)
    companion object {
        fun local(f: File) = Item(Uri.fromFile(f),f.name,f.isDirectory,if (f.isFile) f.length() else -1,f.lastModified())
    }
}

class Documents(private val cr: ContentResolver) {
    fun root(tree: Uri) = Item(D.buildDocumentUriUsingTree(tree, D.getTreeDocumentId(tree)), "根目录", true)

    fun list(parent: Item): List<Item> {
        parent.file?.let { folder ->
            return checkNotNull(folder.listFiles()) { "目录不可读，请检查权限" }
                .filterNot { java.nio.file.Files.isSymbolicLink(it.toPath()) }
                .map { Item.local(it) }
                .sortedWith(compareBy<Item> { !it.dir }.thenBy { it.name.lowercase() })
        }
        val children = D.buildChildDocumentsUriUsingTree(parent.uri, parent.id)
        val columns = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME,
            D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_SIZE, D.Document.COLUMN_LAST_MODIFIED)
        return checkNotNull(cr.query(children, columns, null, null, null)) { "读取目录失败" }.use { c ->
            val rows = mutableListOf<Item>()
            while (c.moveToNext()) rows.add(Item(D.buildDocumentUriUsingTree(parent.uri, c.getString(0)),
                c.getString(1), c.getString(2) == D.Document.MIME_TYPE_DIR, if (c.isNull(3)) -1 else c.getLong(3),c.getLong(4)))
            rows.sortedWith(compareBy<Item> { !it.dir }.thenBy { it.name.lowercase() })
        }
    }

    fun input(item: Item) = item.file?.inputStream() ?: checkNotNull(cr.openInputStream(item.uri))
    fun output(item: Item) = item.file?.outputStream() ?: checkNotNull(cr.openOutputStream(item.uri, "wt"))
    fun delete(item: Item) {
        val f = item.file
        if (f == null) check(D.deleteDocument(cr,item.uri)) { "删除失败" }
        else java.nio.file.Files.walkFileTree(f.toPath(),object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(path: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                java.nio.file.Files.delete(path)
                return java.nio.file.FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: java.nio.file.Path, exc: IOException?): java.nio.file.FileVisitResult {
                if (exc != null) throw exc
                java.nio.file.Files.delete(dir)
                return java.nio.file.FileVisitResult.CONTINUE
            }
        })
    }

    fun rename(item: Item, name: String) {
        Formats.name(name)
        val f = item.file
        if (f == null) checkNotNull(D.renameDocument(cr,item.uri,name))
        else java.nio.file.Files.move(f.toPath(),File(f.parentFile,name).toPath())
    }

    fun create(parent: Item, name: String, dir: Boolean, freshNames: MutableSet<String>? = null, write: (Item) -> Unit = {}): Item {
        Formats.name(name)
        require(freshNames?.add(name.lowercase()) ?: list(parent).none { it.name.equals(name,true) }) { "已有同名项目" }
        val mime = if (dir) D.Document.MIME_TYPE_DIR else "application/octet-stream"
        val item = parent.file?.let {
            val f = File(it,name)
            check(if (dir) f.mkdir() else f.createNewFile()) { "无法创建，请检查写入权限" }
            Item.local(f)
        } ?: Item(checkNotNull(D.createDocument(cr, parent.uri, mime, name)), name, dir)
        try {
            write(item)
        } catch (e: Exception) {
            runCatching { delete(item) }
            throw e
        }
        return item
    }

    private fun checkTarget(src: Item, dest: Item) {
        if (!src.dir) return
        fun primary(item: Item): String? = item.file?.absolutePath ?:
            if (item.uri.authority == "com.android.externalstorage.documents" && item.id.startsWith("primary:"))
                File(android.os.Environment.getExternalStorageDirectory(),item.id.substringAfter(':')).absolutePath else null
        val from = primary(src)
        val to = primary(dest)
        if (from != null && to != null) {
            require(from != to && !to.startsWith("$from/")) { "不能复制到自身或子目录" }
            return
        }
        if (src.uri.authority != dest.uri.authority) return
        require(src.id != dest.id && !dest.id.startsWith(src.id + "/") &&
            (android.os.Build.VERSION.SDK_INT < 29 || !D.isChildDocument(cr,src.uri,dest.uri))) {
            "请选择源目录外的目标位置"
        }
    }

    fun moveLocal(src: Item, dest: Item) {
        checkTarget(src,dest)
        val from = requireNotNull(src.file)
        val to = File(requireNotNull(dest.file),Formats.name(src.name))
        require(!to.exists()) { "目标已存在" }
        require(android.system.Os.stat(from.path).st_dev == android.system.Os.stat(requireNotNull(dest.file).path).st_dev) { "跨存储请使用复制" }
        check(from.renameTo(to)) { "无法移动，原文件保留" }
    }

    fun treeHash(src: Item): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val out = DataOutputStream(java.security.DigestOutputStream(object : OutputStream() {
            override fun write(value: Int) {}
            override fun write(bytes: ByteArray, off: Int, len: Int) {}
        },md))
        fun add(dir: Item, depth: Int) {
            require(depth < 48) { "目录过深" }
            val children = list(dir).sortedBy { it.name }
            out.writeInt(children.size)
            children.forEach {
                out.writeBoolean(it.dir)
                out.writeUTF(it.name)
                if (it.dir) add(it,depth+1) else out.writeUTF(input(it).use(Formats::digest))
            }
        }
        add(src,0)
        return Formats.hex(md.digest()).replace(" ","")
    }

    fun copy(src: Item, dest: Item, depth: Int = 0, created: Item? = null) {
        require(depth < 48) { "目录过深" }
        if (created == null) checkTarget(src,dest)
        else require(src.uri.authority != created.uri.authority || src.id != created.id) { "不能复制到子目录" }
        create(dest, src.name, src.dir) { result ->
            if (src.dir) list(src).forEach { copy(it, result, depth+1, created ?: result) }
            else input(src).use { source -> output(result).use { source.copyTo(it) } }
        }
    }

    fun pack(src: Item, dest: Item, filename: String, apk: Boolean) {
        checkTarget(src,dest)
        create(dest, filename, false) { result ->
            output(result).use { stream ->
                ZipOutputStream(stream.buffered()).use { zip ->
                    fun add(node: Item, prefix: String, depth: Int) {
                        require(depth < 48 && (result.uri.authority != node.uri.authority || result.id != node.id))
                        val path = prefix + Formats.name(node.name)
                        if (apk && Regex("(?i)META-INF/([^/]+[.](RSA|DSA|EC|SF)|MANIFEST[.]MF)").matches(path)) return
                        if (node.dir) {
                            zip.putNextEntry(ZipEntry("$path/"))
                            zip.closeEntry()
                            list(node).forEach { add(it, "$path/", depth+1) }
                        } else {
                            val entry = ZipEntry(path)
                            if (apk && (path == "resources.arsc" || path.endsWith(".so"))) {
                                val crc = CRC32()
                                val length = input(node).use { source ->
                                    val buffer = ByteArray(65536)
                                    var total = 0L
                                    while (true) {
                                        val n = source.read(buffer)
                                        if (n < 0) break
                                        crc.update(buffer,0,n)
                                        total += n
                                    }
                                    total
                                }
                                entry.method = ZipEntry.STORED
                                entry.size = length
                                entry.compressedSize = length
                                entry.crc = crc.value
                            }
                            zip.putNextEntry(entry)
                            input(node).use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                    if (apk) {
                        val files = list(src)
                        require(files.any { it.name == "AndroidManifest.xml" }) { "缺少 AndroidManifest.xml" }
                        files.forEach { add(it,"",0) }
                    } else add(src,"",0)
                }
            }
        }
    }

    fun unpack(src: Item, dest: Item, folder: String) {
        create(dest, folder, true) { root ->
            val dirs = mutableMapOf("" to root)
            // Each directory is new. Track collisions without rescanning it for each entry.
            val names = mutableMapOf<Uri, MutableSet<String>>()
            fun fresh(parent: Item, name: String, dir: Boolean) =
                create(parent,name,dir,names.getOrPut(parent.uri) { mutableSetOf() })
            input(src).use { source ->
                Formats.extract(source) { path, dir ->
                    var parent = root
                    var key = ""
                    for (part in if (dir) path else path.dropLast(1)) {
                        key += "/$part"
                        parent = dirs.getOrPut(key) { fresh(parent,part,true) }
                    }
                    if (dir) null else output(fresh(parent,path.last(),false))
                }
            }
        }
    }
}
