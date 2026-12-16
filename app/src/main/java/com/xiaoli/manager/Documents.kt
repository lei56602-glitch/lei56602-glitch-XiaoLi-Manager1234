package com.xiaoli.manager

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as D
import java.io.*
import java.util.zip.*

data class Item(val uri: Uri, val name: String, val dir: Boolean, val size: Long = -1) {
    val id get() = D.getDocumentId(uri)
}

class Documents(private val cr: ContentResolver) {
    fun root(tree: Uri) = Item(D.buildDocumentUriUsingTree(tree, D.getTreeDocumentId(tree)), "根目录", true)

    fun list(parent: Item): List<Item> {
        val children = D.buildChildDocumentsUriUsingTree(parent.uri, parent.id)
        val columns = arrayOf(D.Document.COLUMN_DOCUMENT_ID, D.Document.COLUMN_DISPLAY_NAME,
            D.Document.COLUMN_MIME_TYPE, D.Document.COLUMN_SIZE)
        return checkNotNull(cr.query(children, columns, null, null, null)) { "读取目录失败" }.use { c ->
            val rows = mutableListOf<Item>()
            while (c.moveToNext()) rows.add(Item(D.buildDocumentUriUsingTree(parent.uri, c.getString(0)),
                c.getString(1), c.getString(2) == D.Document.MIME_TYPE_DIR, if (c.isNull(3)) -1 else c.getLong(3)))
            rows.sortedWith(compareBy<Item> { !it.dir }.thenBy { it.name.lowercase() })
        }
    }

    fun input(item: Item) = checkNotNull(cr.openInputStream(item.uri))
    fun output(item: Item) = checkNotNull(cr.openOutputStream(item.uri, "wt"))
    fun delete(item: Item) = check(D.deleteDocument(cr, item.uri)) { "删除失败" }
    fun rename(item: Item, name: String) = checkNotNull(D.renameDocument(cr, item.uri, Formats.name(name)))

    fun create(parent: Item, name: String, dir: Boolean, freshNames: MutableSet<String>? = null, write: (Item) -> Unit = {}): Item {
        Formats.name(name)
        require(freshNames?.add(name.lowercase()) ?: list(parent).none { it.name.equals(name,true) }) { "已有同名项目" }
        val mime = if (dir) D.Document.MIME_TYPE_DIR else "application/octet-stream"
        val item = Item(checkNotNull(D.createDocument(cr, parent.uri, mime, name)), name, dir)
        try {
            write(item)
        } catch (e: Exception) {
            runCatching { delete(item) }
            throw e
        }
        return item
    }

    private fun checkTarget(src: Item, dest: Item) {
        if (!src.dir || src.uri.authority != dest.uri.authority) return
        require(src.id != dest.id && !dest.id.startsWith(src.id + "/") &&
            (android.os.Build.VERSION.SDK_INT < 29 || !D.isChildDocument(cr,src.uri,dest.uri))) {
            "请选择源目录外的目标位置"
        }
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
