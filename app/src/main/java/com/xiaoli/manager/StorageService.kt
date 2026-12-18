package com.xiaoli.manager

import android.os.Binder
import android.os.ParcelFileDescriptor
import java.io.*
import java.nio.file.Files

object SystemPaths {
    val roots = listOf("system","vendor","product")
    fun resolve(parts: List<String>): File {
        require(parts.firstOrNull() in roots)
        parts.forEach { Formats.name(it) }
        val root = File("/"+parts.first()).canonicalFile
        return child(root,parts.drop(1))
    }
    fun child(base: File, parts: List<String>): File {
        val root = base.canonicalFile
        val file = parts.fold(root) { parent, name -> File(parent,Formats.name(name)) }
        require(file.canonicalFile == file && root.path != "/") { "不支持符号链接" }
        return file
    }
}

object RestrictedPaths {
    val roots = listOf("Android/data","Android/obb")
    fun rootFor(file: File, shared: File): String? = roots.firstOrNull { File(shared,it).absolutePath == file.absolutePath }
    fun parse(parts: List<String>): Pair<String,List<String>>? {
        val root = parts.take(2).joinToString("/")
        if (root !in roots) return null
        val children = parts.drop(2).map { Formats.name(it) }
        return root to children
    }
}

// The user service has a different process UID from the app. Environment's volume
// query can reject that package/UID combination. Resolve relative paths for the
// Binder caller's Android profile without requesting a volume list in the service.
internal class ServiceFiles(private val emulated: File = File("/storage/emulated")) {
    private companion object {
        // Android UserHandle.PER_USER_RANGE (not exported by the public SDK).
        const val UIDS_PER_USER = 100_000
    }

    fun resolve(path: String, callingUid: Int): File {
        require(callingUid >= 0) { "无法识别调用用户" }
        val parts = path.split('/')
        val restricted = RestrictedPaths.parse(parts) ?: return SystemPaths.resolve(parts)
        val profile = (callingUid / UIDS_PER_USER).toString()
        return SystemPaths.child(emulated, listOf(profile) + restricted.first.split('/') + restricted.second)
    }

    fun entries(path: String, callingUid: Int): Array<String> {
        val files = checkNotNull(resolve(path, callingUid).listFiles()) { "目录不存在或系统未允许读取" }
        val rows = files.filter { !Files.isSymbolicLink(it.toPath()) && (it.isFile || it.isDirectory) }
            .map { it.name + if (it.isDirectory) "/" else "" }
        require(rows.sumOf { it.length+8 } < 200000) { "目录过大" }
        return rows.toTypedArray()
    }
    fun readableFile(path: String, callingUid: Int): File {
        val file = resolve(path, callingUid)
        require(file.isFile) { "文件不存在或系统未允许读取" }
        return file
    }
}

// Instantiated by Shizuku in a separate process. No write or command interface.
class StorageService : IStorage.Stub() {
    private val files = ServiceFiles()

    override fun entries(path: String) = files.entries(path, Binder.getCallingUid())

    override fun read(path: String): ParcelFileDescriptor {
        val file = files.readableFile(path, Binder.getCallingUid())
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun destroy() = kotlin.system.exitProcess(0)
}

// Accessed on the UI thread. Repeated taps replace only that panel's request.
internal class PendingServiceActions<T> {
    private val actions = linkedMapOf<Int?, (T) -> Unit>()

    fun put(panel: Int?, action: (T) -> Unit) { actions[panel] = action }
    fun cancel(panel: Int) { actions.remove(panel) }
    fun clear() = actions.clear()
    fun isEmpty() = actions.isEmpty()

    fun dispatch(service: T) {
        val ready = actions.values.toList()
        clear()
        ready.forEach { it(service) }
    }
}

class SystemReader(private val service: IStorage?) : Reader {
    private fun root(path: List<String>, list: Boolean, out: OutputStream) {
        val file = SystemPaths.resolve(path)
        require(if (list) file.isDirectory else file.isFile) { "此路径不可用" }
        val quoted = "'" + file.path.replace("'","'\\''") + "'"
        val command = if (list) "/system/bin/ls -1Ap $quoted" else "/system/bin/cat $quoted"
        val process = ProcessBuilder("su","-c",command).redirectError(File("/dev/null")).start()
        try {
            process.outputStream.close()
            process.inputStream.use { it.copyTo(out) }
            check(process.waitFor() == 0) { "Root 未授权或读取失败" }
        } finally { process.destroy() }
    }
    override fun list(path: List<String>): List<Entry> {
        if (path.isEmpty()) return SystemPaths.roots.map { Entry(it,true) }
        if (path.first() in RestrictedPaths.roots) requireNotNull(service) { "此目录需要已授权的 Shizuku" }
        val rows = service?.entries(path.joinToString("/"))?.asList() ?: ByteArrayOutputStream().let {
            root(path,true,it)
            it.toString("UTF-8").lines().filter { line -> line.isNotEmpty() }
        }
        return rows.map { Entry(Formats.name(it.removeSuffix("/")),it.endsWith('/')) }
    }
    override fun download(path: List<String>, out: OutputStream) {
        if (service == null) root(path,false,out)
        else ParcelFileDescriptor.AutoCloseInputStream(service.read(path.joinToString("/"))).use { it.copyTo(out) }
    }
}
