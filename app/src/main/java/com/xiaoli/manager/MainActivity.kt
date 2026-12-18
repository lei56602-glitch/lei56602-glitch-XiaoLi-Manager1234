package com.xiaoli.manager

import android.app.*
import rikka.shizuku.Shizuku
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import java.io.*
import java.util.concurrent.Executors
import org.xmlpull.v1.XmlPullParser

class MainActivity : Activity() {
    private val docs by lazy { Documents(contentResolver) }
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("trees",0) }
    private lateinit var panels: Array<Panel>
    private lateinit var progress: ProgressBar
    private var pending = 0
    private var active = 0
    private fun <T> temporary(src: Item, max: Long, action: (File) -> T): T {
        val file = File.createTempFile("source",".bin",cacheDir)
        try {
            docs.input(src).use { input ->
                file.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var size = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        size += n
                        require(size <= max) { "文件超出处理上限" }
                        out.write(buffer,0,n)
                    }
                }
            }
            return action(file)
        } finally { file.delete() }
    }
    private val ink = Color.rgb(24,48,64)
    private val teal = Color.rgb(0,105,96)
    private fun dp(n: Int) = (resources.displayMetrics.density*n).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun label(s: String, size: Float = 14f) = TextView(this).apply {
        text = s; textSize = size; setTextColor(ink); setPadding(dp(10),dp(10),dp(10),dp(10))
    }
    private fun button(s: String, action: () -> Unit) = label(s).apply {
        setPadding(dp(2),0,dp(2),0); gravity = Gravity.CENTER; minHeight = dp(48); setTextColor(teal)
        setBackgroundColor(0xffe2f4f0.toInt()); setOnClickListener { action() }
    }
    private fun LinearLayout.cell(view: View) = addView(view, LinearLayout.LayoutParams(0,-1,1f))
    private fun LinearLayout.fill(view: View) = addView(view, LinearLayout.LayoutParams(-1,0,1f))
    private fun toast(s: String) = Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun <T> async(job: () -> T, done: (T) -> Unit) {
        pending++
        progress.visibility = View.VISIBLE
        worker.execute {
            val result = runCatching(job)
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    if (--pending == 0) progress.visibility = View.INVISIBLE
                    result.onSuccess(done).onFailure { toast("操作失败 · " + (it.message ?: it.javaClass.simpleName)) }
                }
            }
        }
    }

    private fun change(job: () -> Unit) = async(job) {
        toast("操作完成")
        panels.forEach { it.refresh() }
    }

    private fun prompt(title: String, initial: String, action: (String) -> Unit) {
        val field = EditText(this).apply { setSingleLine(); setText(initial); selectAll() }
        AlertDialog.Builder(this).setTitle(title).setView(field).setNegativeButton("取消",null)
            .setPositiveButton("确定") { _,_ -> action(field.text.toString()) }.show()
    }

    private fun menu(title: String, entries: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(this).setTitle(title).setItems(entries.map { it.first }.toTypedArray()) { _,i ->
            entries[i].second()
        }.show()
    }

    private fun saved(key: String) = prefs.getStringSet(key,emptySet()).orEmpty()
    private fun toggle(key: String, item: Item) {
        val values = saved(key).toMutableSet()
        val uri = item.uri.toString()
        if (!values.add(uri)) values.remove(uri)
        prefs.edit().putStringSet(key,values).apply()
        panels.forEach { it.refresh() }
    }

    private fun settings() {
        val box = column().apply { setPadding(dp(18),dp(6),dp(18),0) }
        val dots = CheckBox(this).apply {
            text = "隐藏以点开头的文件和文件夹"
            isChecked = prefs.getBoolean("dots",true)
        }
        val reveal = CheckBox(this).apply {
            text = "显示手动隐藏的项目"
            isChecked = prefs.getBoolean("reveal",false)
        }
        val filter = EditText(this).apply {
            hint = "*.jpg,*.png 或 !*.tmp"
            setText(prefs.getString("filter",""))
            setSingleLine()
        }
        box.addView(dots)
        box.addView(reveal)
        box.addView(label("文件过滤 · 多条用逗号分隔",16f))
        box.addView(filter)
        box.addView(label("输入名称关键词或 *.pdf，前加 ! 排除。留空显示全部类型，文件夹始终可进入。仅影响列表，复制或分享文件夹时仍包含隐藏内容。",13f))
        box.addView(button("清空过滤条件") { filter.setText("") })
        AlertDialog.Builder(this).setTitle("显示与过滤").setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("取消",null).setPositiveButton("保存") { _,_ ->
                prefs.edit().putBoolean("dots",dots.isChecked).putBoolean("reveal",reveal.isChecked)
                    .putString("filter",filter.text.toString().trim()).apply()
                panels.forEach { it.refresh() }
            }.show()
    }

    private fun visible(rows: List<Item>): List<Item> {
        val rules = FileRules(prefs.getBoolean("dots",true),prefs.getString("filter","").orEmpty())
        val hidden = if (prefs.getBoolean("reveal",false)) emptySet() else saved("hidden")
        val pinned = saved("pinned")
        return rows.filter { rules.visible(it.name,it.dir) && it.uri.toString() !in hidden }
            .sortedByDescending { it.uri.toString() in pinned }
    }

    private var installPending: Item? = null

    private fun launch(item: Item, choose: Boolean = false, share: Boolean = false) {
        val ext = item.name.substringAfterLast('.',"").lowercase()
        val mime = FileRules.type(ext) ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: runCatching { contentResolver.getType(item.uri) }.getOrNull() ?: "*/*"
        if (!share && !choose && mime == FileRules.APK && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this).setTitle("允许安装应用")
                .setMessage("请在系统设置中允许来自小李管理器的安装请求。返回后由系统安装器确认安装。")
                .setNegativeButton("取消",null).setPositiveButton("去设置") { _,_ ->
                    installPending = item
                    runCatching {
                        startActivityForResult(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")),90)
                    }.onFailure { installPending = null; toast("请在系统设置中允许安装未知应用") }
                }.show()
            return
        }
        runCatching {
            val uri = item.file?.let {
                androidx.core.content.FileProvider.getUriForFile(this,"$packageName.files",it)
            } ?: item.uri
            val intent = if (share) Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM,uri)
            } else Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime)
            intent.clipData = ClipData.newRawUri(item.name,uri)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(if (share || choose) Intent.createChooser(intent,if (share) "分享到" else "打开方式") else intent)
        }.onFailure { toast("未找到可用应用或文件不可读，可长按选择其他工具") }
    }

    private fun exportZip(src: Item) {
        async({
            val base = File(cacheDir,"exports").apply { mkdirs() }
            base.listFiles()?.filter { System.currentTimeMillis()-it.lastModified() > 86400000 }
                ?.forEach { it.deleteRecursively() }
            val tmp = java.nio.file.Files.createTempDirectory(base.toPath(),"zip").toFile()
            val name = src.name+".zip"
            docs.pack(src,Item.local(tmp),name,false)
            Item.local(File(tmp,name))
        }) { launch(it,share=true) }
    }

    private fun details(src: Item) {
        val where = src.file?.path ?: src.uri.toString()
        async({
            val info = if (src.dir) {
                val entries = docs.list(src)
                "子文件夹 ${entries.count { it.dir }} · 文件 ${entries.count { !it.dir }}"
            } else if (src.size >= 0) "${src.size} 字节" else "大小未知"
            val date = if (src.modified > 0) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(src.modified)) else "未知"
            "$where\n\n$info\n修改时间 $date"
        }) { value -> AlertDialog.Builder(this).setTitle(src.name).setMessage(value)
            .setPositiveButton("关闭",null).show() }
    }

    private fun copyText(value: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("路径",value))
        toast("已复制")
    }

    inner class Panel(val index: Int) {
        val view = column()
        val stack = mutableListOf<Item>()
        private var restrictedPath: List<String>? = null
        val restrictedActive get() = restrictedPath != null
        val current get() = if (restrictedActive) null else stack.lastOrNull()
        fun leaveRestricted() {
            shPending.cancel(index)
            restrictedPath = null
            revision++
        }
        private val path = label("")
        private val list = ListView(this@MainActivity)
        private var items = emptyList<Item>()
        private var query = ""
        private var revision = 0
        init {
            val bar = LinearLayout(this@MainActivity)
            bar.cell(button("位置") {
                menu("切换位置",listOf(
                    "手机内部存储" to { if (access()) storage() else authorize() },
                    "Android/data" to { enterRestricted("Android/data") },
                    "Android/obb" to { enterRestricted("Android/obb") },
                    "书签" to { bookmarks() },
                    "选择其他目录" to { pick() }
                ))
            })
            bar.cell(button("上级") { up() })
            bar.cell(button("更多") { more() })
            view.addView(bar, -1, dp(48))
            path.maxLines = 3
            view.addView(path)
            view.fill(list)
            list.setOnItemClickListener { _,_,i,_ ->
                active = index
                val item = items[i]
                val restricted = restrictedPath
                val root = item.file?.let { RestrictedPaths.rootFor(it,android.os.Environment.getExternalStorageDirectory()) }
                when {
                    restricted != null -> {
                        if (item.dir) { restrictedPath = restricted + item.name; refresh() }
                        else restrictedFile(item,false)
                    }
                    !item.dir -> launch(item)
                    root != null && android.os.Build.VERSION.SDK_INT >= 30 -> enterRestricted(root)
                    else -> { stack.add(item); refresh() }
                }
            }
            list.setOnItemLongClickListener { _,_,i,_ -> active = index; if (restrictedActive) restrictedActions(items[i]) else actions(items[i]); true }

        }

        private fun pick() {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),100+index)
        }

        private fun remember() {
            val dir = current ?: return
            val file = dir.file
            val edit = prefs.edit()
            if (file != null) edit.putString("local$index",file.path).remove("trail$index").remove("$index")
            else {
                val trail = org.json.JSONArray()
                stack.drop(1).forEach {
                    trail.put(org.json.JSONArray().put(it.uri.toString()).put(it.name))
                }
                edit.putString("trail$index",trail.toString()).remove("local$index")
            }
            edit.apply()
        }

        fun restore() {
            leaveRestricted()
            val tree = prefs.getString("$index",null)
            if (tree != null && contentResolver.persistedUriPermissions.any { it.uri.toString() == tree && it.isReadPermission }) {
                stack.clear()
                stack.add(docs.root(Uri.parse(tree)))
                runCatching {
                    val entries = org.json.JSONArray(prefs.getString("trail$index","[]"))
                    for (i in 0 until entries.length()) {
                        val pair = entries.getJSONArray(i)
                        stack.add(Item(Uri.parse(pair.getString(0)),pair.getString(1),true))
                    }
                }
                refresh()
            } else if (access()) {
                val root = android.os.Environment.getExternalStorageDirectory()
                val saved = prefs.getString("local$index",null)
                if (saved == null) storage()
                else {
                    val ticket = ++revision
                    async({ History.ancestors(root,File(saved)) }) { dirs ->
                        if (revision == ticket) {
                            stack.clear()
                            dirs.forEach { stack.add(Item(Uri.fromFile(it),if (it == root) "内部存储" else it.name,true)) }
                            refresh()
                        }
                    }
                }
            } else refresh()
        }

        fun storage() {
            leaveRestricted()
            stack.clear()
            val root = android.os.Environment.getExternalStorageDirectory()
            stack.add(Item(Uri.fromFile(root),"内部存储",true))
            refresh()
        }

        fun up() {
            active = index
            val restricted = restrictedPath
            if (restricted != null) {
                if (restricted.size > 1) restrictedPath = restricted.dropLast(1) else leaveRestricted()
                refresh()
                return
            }
            if (stack.size > 1) { stack.removeAt(stack.lastIndex); refresh() }
        }

        fun refresh() {
            if (restrictedActive) { refreshRestricted(); return }
            query = ""
            val id = ++revision
            list.adapter = null
            val dir = current ?: run {
                path.text = "或点此仅选择一个目录"
                path.setOnClickListener { pick() }
                return
            }
            path.setOnClickListener(null)
            path.text = "正在读取…"
            async({ runCatching { docs.list(dir) } }) { result ->
                if (revision == id) result.onSuccess {
                    remember()
                    items = visible(it)
                    render()
                }.onFailure {
                    if (stack.size > 1) {
                        stack.removeAt(stack.lastIndex)
                        toast("目录不可用，已返回上级")
                        refresh()
                        return@onFailure
                    }
                    path.text = "无法读取 · 点击重试或返回上级"
                    path.setOnClickListener { refresh() }
                }
            }
        }

        private fun render() {
            val location = restrictedPath?.let { "/"+it.joinToString("/")+" · 只读" }
                ?: if (query.isEmpty()) current?.file?.absolutePath ?: current?.name else "搜索 · $query"
            path.text = getString(R.string.location,location,items.size)
            if (items.isEmpty()) {
                path.text = if (restrictedActive) "$location · 无可见项目" else "无可见项目 · 点此检查过滤"
                path.setOnClickListener { if (restrictedActive) refresh() else settings() }
            }
            list.adapter = object : BaseAdapter() {
                override fun getCount() = items.size
                override fun getItem(position: Int) = items[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                    val item = items[position]
                    val row = recycled as? LinearLayout ?: LinearLayout(this@MainActivity).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(6),dp(5),dp(4),dp(5))
                        minimumHeight = dp(53)
                        addView(ImageView(context),dp(26),dp(26))
                        val info = column().apply {
                            setPadding(dp(6),0,0,0)
                            addView(label("",14f).apply {
                                setPadding(0,0,0,0); maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                            })
                            addView(label("",11f).apply {
                                setPadding(0,0,0,0); setTextColor(Color.DKGRAY)
                            })
                        }
                        addView(info,LinearLayout.LayoutParams(0,-2,1f))
                    }
                    (row.getChildAt(0) as ImageView).apply {
                        setImageResource(if (item.dir) R.drawable.folder else R.drawable.document)
                    }
                    val info = row.getChildAt(1) as LinearLayout
                    (info.getChildAt(0) as TextView).text = item.name
                    val details = mutableListOf<String>()
                    if (item.modified > 0) details.add(android.text.format.DateFormat.format("MM-dd HH:mm",item.modified).toString())
                    if (!item.dir && item.size >= 0) details.add(android.text.format.Formatter.formatShortFileSize(row.context,item.size))
                    (info.getChildAt(1) as TextView).text = details.joinToString("  ")
                    return row
                }
            }
        }

        private fun more() {
            if (restrictedActive) {
                menu("授权目录 · 只读", listOf(
                    "重新连接或刷新" to { connectRestricted() },
                    "返回普通文件浏览" to { leaveRestricted(); refresh() }
                ))
                return
            }
            val dir = current ?: return toast("请先选择目录")
            menu(dir.name, listOf(
                "AI 分类整理 · 本机" to {
                    val target = panels[1-index].current
                    if (target == null) toast("请先选择对栏目录") else organize(dir,target)
                },
                "网络文件 · WebDAV" to { webLogin(dir) },
                "Shizuku · 只读导出" to { connectShizuku(dir) },
                "Root · 只读导出" to { browse(SystemReader(null),dir,"Root · 只读") },
                "新建文件夹" to { prompt("文件夹名称","") { change { docs.create(dir,it,true) } } },
                "新建文本" to { edit(null,dir,false) },
                "搜索当前目录" to { prompt("文件名包含",query) { key ->
                    val id = ++revision
                    async({ docs.list(dir).filter { it.name.contains(key,true) } }) {
                        if (id == revision) { query = key; items = visible(it); render() }
                    }
                } },
                "刷新全部条目" to { refresh() }
            ))
        }

        private fun enterRestricted(root: String) {
            require(root in RestrictedPaths.roots)
            active = index
            restrictedPath = listOf(root)
            if (authorizedService() == null) refreshRestricted()
            connectRestricted()
        }

        private fun connectRestricted() {
            withShizuku(index) { if (restrictedActive) refreshRestricted() }
        }

        private fun refreshRestricted() {
            val here = restrictedPath ?: return
            val ticket = ++revision
            query = ""
            items = emptyList()
            list.adapter = null
            val location = "/"+here.joinToString("/")
            val service = authorizedService()
            if (service == null) {
                path.text = getString(R.string.shizuku_connect, location)
                path.setOnClickListener { connectRestricted() }
                return
            }
            path.text = getString(R.string.shizuku_loading, location)
            path.setOnClickListener(null)
            async({ runCatching { SystemReader(service).list(here) } }) { result ->
                if (revision != ticket || restrictedPath != here) return@async
                result.onSuccess { rows ->
                    items = visible(rows.sortedWith(compareBy<Entry> { !it.directory }.thenBy { it.name.lowercase() }).map {
                        Item(Uri.parse("xiaoli-readonly:"+Uri.encode((here+it.name).joinToString("/"))),it.name,it.directory)
                    })
                    render()
                }.onFailure {
                    val reason = it.message ?: it.javaClass.simpleName
                    path.text = getString(R.string.shizuku_failure, location, reason)
                    path.setOnClickListener { connectRestricted() }
                }
            }
        }

        private fun restrictedFile(item: Item, choose: Boolean) {
            val here = restrictedPath ?: return
            val source = here + item.name
            withShizuku { service ->
                async({
                    val base = File(cacheDir,"exports").apply { mkdirs() }
                    base.listFiles()?.filter { System.currentTimeMillis()-it.lastModified() > 86400000 }
                        ?.forEach { it.deleteRecursively() }
                    val tmp = java.nio.file.Files.createTempDirectory(base.toPath(),"view").toFile()
                    try {
                        val file = File(tmp,Formats.name(item.name))
                        file.outputStream().use { SystemReader(service).download(source,it) }
                        Item.local(file)
                    } catch (e: Exception) { tmp.deleteRecursively(); throw e }
                }) { launch(it,choose=choose) }
            }
        }

        private fun restrictedActions(item: Item) {
            val here = restrictedPath ?: return
            val source = here+item.name
            val options = mutableListOf<Pair<String,()->Unit>>()
            if (item.dir) options.add("打开目录" to { restrictedPath = source; refresh() })
            else {
                options.add("打开方式" to { restrictedFile(item,true) })
                val target = panels[1-index].current
                if (target != null) options.add("另存到对栏" to {
                    prompt("另存至 "+target.name,item.name) { name ->
                        withShizuku { service ->
                            change { docs.create(target,name,false) { dst ->
                                docs.output(dst).use { SystemReader(service).download(source,it) }
                            } }
                        }
                    }
                })
            }
            options.add("复制路径" to { copyText("/"+source.joinToString("/")) })
            menu(item.name+" · 只读",options)
        }

        private fun bookmarks() {
            val keys = saved("marks")
            if (keys.isEmpty()) return toast("长按文件夹添加书签")
            menu("书签",keys.map { raw ->
                val uri = Uri.parse(raw)
                (uri.lastPathSegment ?: raw) to {
                    val folder = Item(uri,uri.lastPathSegment?.substringAfterLast('/') ?: "书签",true)
                    menu(folder.name,listOf(
                        "打开" to {
                            val file = folder.file
                            if (file != null && !access()) authorize()
                            else if (file != null) {
                                prefs.edit().putString("local$index",file.path).remove("$index").apply()
                                restore()
                            } else {
                                val tree = android.provider.DocumentsContract.buildTreeDocumentUri(
                                    requireNotNull(uri.authority),android.provider.DocumentsContract.getTreeDocumentId(uri))
                                prefs.edit().putString("$index",tree.toString()).apply()
                                leaveRestricted()
                                stack.clear()
                                stack.add(docs.root(tree))
                                if (stack.last().id != folder.id) stack.add(folder)
                                refresh()
                            }
                        },
                        "移除书签" to { toggle("marks",folder) }
                    ))
                }
            })
        }

        private fun sheet(src: Item, other: Item?, parent: Item, entries: List<Pair<String,()->Unit>>) {
            val key = src.uri.toString()
            val location = src.file?.path ?: key
            val canMove = other?.file != null && src.file != null && parent.uri != other.uri
            fun runEntry(title: String) = entries.first { it.first == title }.second()
            val tools = listOf(
                Tool("复制 →","copy",other != null && other.uri != parent.uri) { runEntry("复制到对栏") },
                Tool("移动 →","move",canMove) {
                    AlertDialog.Builder(this@MainActivity).setTitle("移动到对栏？")
                        .setMessage(src.name+"\n→ "+other?.file?.path).setNegativeButton("取消",null)
                        .setPositiveButton("移动") { _,_ -> change { docs.moveLocal(src,requireNotNull(other)) } }.show()
                },
                Tool("重命名","edit") { runEntry("重命名") },
                Tool("删除","delete") { runEntry("删除") },
                Tool(if (src.dir) "分享 ZIP" else "分享","share") {
                    if (src.dir) AlertDialog.Builder(this@MainActivity).setTitle("打包并分享？")
                        .setMessage("ZIP 将包含目录内的隐藏文件和过滤项目。")
                        .setNegativeButton("取消",null).setPositiveButton("继续") { _,_ -> exportZip(src) }.show()
                    else launch(src,share=true)
                },
                Tool("打开方式","open",!src.dir) { launch(src,choose=true) },
                Tool("压缩","zip") {
                    prompt("压缩为 ZIP",src.name+".zip") { change { docs.pack(src,other ?: parent,it,false) } }
                },
                Tool(if (key in saved("marks")) "移除书签" else "书签","star",src.dir) { toggle("marks",src) },
                Tool(if (key in saved("pinned")) "取消置顶" else "置顶","pin") { toggle("pinned",src) },
                Tool("属性","info") { details(src) },
                Tool("路径助手","cmd") { menu(src.name,listOf("复制完整路径" to { copyText(location) },"复制名称" to { copyText(src.name) })) },
                Tool("校验和","hash") {
                    if (!src.dir) runEntry("SHA-256 校验")
                    else async({ docs.treeHash(src) }) { hash ->
                        AlertDialog.Builder(this@MainActivity).setTitle("目录 SHA-256").setMessage(hash)
                            .setPositiveButton("复制") { _,_ -> copyText(hash) }.show()
                    }
                },
                Tool(if (key in saved("hidden")) "取消隐藏" else "隐藏","hide") { toggle("hidden",src) },
                Tool("更多工具","more") { menu(src.name,entries) }
            )
            showTools(src.name,tools)
        }

        private fun actions(src: Item) {
            val other = panels[1-index].current
            val options = mutableListOf<Pair<String, () -> Unit>>()
            val here = stack.last()
            val suffix = src.name.substringAfterLast('.',"").lowercase()
            if (src.dir) options.add("编译同层 Smali 为新 DEX" to {
                prompt("仅包含目录第一层的 Smali",src.name+".dex") { filename ->
                    change {
                        val files = docs.list(src).filter { !it.dir && it.name.endsWith(".smali",true) }
                        require(files.size in 1..100) { "请选择包含 1 至 100 个 Smali 文件的目录" }
                        val tmp = java.nio.file.Files.createTempDirectory(cacheDir.toPath(),"asm").toFile()
                        try {
                            var size = 0L
                            files.forEachIndexed { i, item ->
                                temporary(item,2097152) { file ->
                                    size += file.length()
                                    require(size <= 8388608) { "源码总量超过 8 MiB" }
                                    file.copyTo(File(tmp,"$i.smali"))
                                }
                            }
                            val dex = File(tmp,"output.dex")
                            Packages.assemble(tmp,dex)
                            docs.create(here,filename,false) { target ->
                                docs.output(target).use { out -> dex.inputStream().use { it.copyTo(out) } }
                            }
                        } finally { tmp.deleteRecursively() }
                    }
                }
            })
            if (!src.dir && suffix == "apk") {
                options.add("本机签名并验签" to {
                    AlertDialog.Builder(this@MainActivity).setTitle("使用本机密钥签名？")
                        .setMessage("仅用于有权处理的 APK。卸载管理器会删除密钥，无法覆盖不同签名的已安装应用。结果另存至当前目录。")
                        .setNegativeButton("取消",null).setPositiveButton("签名") { _,_ ->
                            change {
                                temporary(src,512L*1024*1024) { file ->
                                    val result = File.createTempFile("signed",".apk",cacheDir)
                                    try {
                                        Packages.sign(file,result)
                                        docs.create(here,src.name.dropLast(4)+"-signed.apk",false) { target ->
                                            docs.output(target).use { out -> result.inputStream().use { it.copyTo(out) } }
                                        }
                                    } finally { result.delete() }
                                }
                            }
                        }.show()
                })
            }
            if (!src.dir && suffix == "dex") options.add("导出 Smali 到当前目录" to {
                prompt("类名包含（最多 100 个类）","") { filter ->
                    prompt("输出目录",src.name+"-smali") { folder ->
                        change {
                            temporary(src,32L*1024*1024) { file ->
                                docs.create(here,folder,true) { dir ->
                                    Packages.smali(file,filter) { name, write ->
                                        docs.create(dir,name,false) { target ->
                                            docs.output(target).bufferedWriter().use(write)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            })
            if (!src.dir && suffix in listOf("arsc","xml")) options.add("二进制资源字符串" to {
                prompt("筛选全局字符串（前 100 条）","") { query ->
                    async({
                        temporary(src,16L*1024*1024) { file -> ResourcePool(file.readBytes()).search(query) }
                    }) { values ->
                        if (values.isEmpty()) toast("未找到字符串")
                        else menu("选择等长替换的原文",values.map { old ->
                            old.take(120) to {
                                prompt("替换所有完全匹配项",old) { value ->
                                    prompt("另存为","副本-"+src.name) { name ->
                                        change {
                                            temporary(src,16L*1024*1024) { file ->
                                                val bytes = ResourcePool(file.readBytes()).replace(old,value)
                                                docs.create(here,name,false) { item -> docs.output(item).use { it.write(bytes) } }
                                            }
                                        }
                                    }
                                }
                            }
                        })
                    }
                }
            })
            if (!src.dir) {
                options.add("文本 / XML 编辑" to { edit(src,stack.last(),false) })
                options.add("HEX 编辑" to { edit(src,stack.last(),true) })
                options.add("SHA-256 校验" to {
                    async({ docs.input(src).use(Formats::digest) }) { hash ->
                        AlertDialog.Builder(this@MainActivity).setTitle("SHA-256").setMessage(hash)
                            .setPositiveButton("复制") { _,_ ->
                                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SHA-256", hash))
                            }.show()
                    }
                })
            }
            if (other != null) {
                options.add("复制到对栏" to { change { docs.copy(src,other) } })
                options.add("压缩备份到对栏" to { prompt("ZIP 文件名",src.name+".zip") { change { docs.pack(src,other,it,false) } } })
                if (src.dir) options.add("重打包到对栏（未签名 APK）" to {
                    prompt("未签名 APK 文件名",src.name+"-unsigned.apk") { change { docs.pack(src,other,it,true) } }
                }) else options.add("解压 / 还原到对栏" to {
                    prompt("新目录名称",src.name.substringBeforeLast('.')+"-解包") { change { docs.unpack(src,other,it) } }
                })
            }
            val parent = stack.last()
            options.add("重命名" to { prompt("重命名",src.name) { name ->
                change {
                    require(docs.list(parent).none { it.id != src.id && it.name.equals(name,true) }) { "名称已存在" }
                    docs.rename(src,name)
                }
            } })
            options.add("删除" to {
                AlertDialog.Builder(this@MainActivity).setTitle("永久删除？")
                    .setMessage(src.name + if (src.dir) " 及全部子项目" else "")
                    .setNegativeButton("取消",null).setPositiveButton("删除") { _,_ -> change { docs.delete(src) } }.show()
            })
            sheet(src,other,parent,options)
        }
    }

    private fun edit(src: Item?, parent: Item, hex: Boolean) {
        async({
            if (src == null) "" else docs.input(src).use { input ->
                val limit = if (hex) 65536 else 524288
                val bytes = ByteArray(limit+1)
                var count = 0
                while (count <= limit) {
                    val n = input.read(bytes,count,bytes.size-count)
                    if (n < 0) break
                    count += n
                }
                require(count <= limit) { "编辑上限为 ${limit/1024} KiB" }
                if (hex) Formats.hex(bytes.copyOf(count)) else
                    Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes,0,count)).toString()
            }
        }) { initial ->
            val editor = EditText(this).apply {
                typeface = Typeface.MONOSPACE; gravity = Gravity.TOP; textSize = 14f
                setText(initial); minLines = 8; maxLines = 18
            }
            AlertDialog.Builder(this).setTitle(src?.name ?: "新建文本").setView(editor)
                .setNegativeButton("取消",null).setPositiveButton("另存为",null).show().apply {
                    getButton(-1).setOnClickListener {
                        prompt("保存副本",src?.let { "副本-"+it.name } ?: "新文件.txt") { name ->
                            val value = editor.text.toString()
                            async({
                                val data = if (hex) Formats.decode(value) else value.toByteArray()
                                if (!hex && name.endsWith(".xml",true)) {
                                    val parser = android.util.Xml.newPullParser()
                                    parser.setInput(StringReader(value))
                                    while (parser.next() != XmlPullParser.END_DOCUMENT) {}
                                }
                                docs.create(parent,name,false) { item -> docs.output(item).use { it.write(data) } }
                            }) { dismiss(); panels.forEach { it.refresh() } }
                        }
                    }
                }
        }
    }

    private val organizer by lazy { Organizer() }
    private fun organize(source: Item, target: Item) {
        async({
            val files = docs.list(source).filterNot { it.dir }
            require(files.isNotEmpty()) { "当前目录没有文件" }
            files.groupBy { organizer.predict(it.name) }
        }) { groups ->
            val preview = groups.entries.joinToString("\n") { (category,files) ->
                "$category · ${files.size} 个\n" + files.take(3).joinToString("、") { it.name.take(35) }
            }
            AlertDialog.Builder(this).setTitle("本机 AI 分类预览")
                .setMessage("仅分析当前层文件名，分类可能有误。复制到对栏新目录，保留原件。\n\n$preview")
                .setNegativeButton("取消",null).setPositiveButton("复制分类结果") { _,_ ->
                    prompt("对栏新目录","分类整理") { name ->
                        change {
                            docs.create(target,name,true) { folder ->
                                groups.forEach { (category,files) ->
                                    docs.create(folder,category,true) { dest ->
                                        files.forEach { docs.copy(it,dest) }
                                    }
                                }
                            }
                        }
                    }
                }.show()
        }
    }

    private fun webLogin(target: Item) {
        val fields = column()
        fun field(title: String) = EditText(this).apply {
            hint = title
            setSingleLine()
            fields.addView(this)
        }
        val address = field("https://主机/目录/")
        val user = field("用户名（可选）")
        val password = field("密码（仅本次连接）")
        password.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        AlertDialog.Builder(this).setTitle("连接 HTTPS WebDAV").setView(fields)
            .setNegativeButton("取消",null).setPositiveButton("连接") { _,_ ->
                val url = address.text.toString()
                val account = user.text.toString()
                val secret = password.text.toString()
                password.text.clear()
                async({ WebDav(url,account,secret) }) { browse(it,target,"WebDAV · "+it.url(emptyList(),true).host) }
            }.show()
    }

    private fun browse(reader: Reader, target: Item, title: String, path: List<String> = emptyList()) {
        fun again() = browse(reader,target,title,path)
        fun update(job: () -> Unit) = async(job) { toast("操作完成"); again() }
        async({ reader.list(path).sortedWith(compareBy<Entry> { !it.directory }.thenBy { it.name.lowercase() }) }) { rows ->
            val options = mutableListOf<Pair<String, () -> Unit>>()
            if (path.isNotEmpty() && path != listOf("Android/data")) options.add("↑ 返回上级" to { browse(reader,target,title,path.dropLast(1)) })
            options.add("刷新目录" to { again() })
            if (reader is WebDav) {
                options.add("＋ 新建远程文件夹" to { prompt("远程目录名","") { update { reader.mkdir(path+it) } } })
                options.add("↑ 从当前栏上传文件" to {
                    async({ docs.list(target).filterNot { it.dir } }) { files ->
                        if (files.isEmpty()) toast("当前栏没有文件")
                        else menu("选择一个文件",files.map { file ->
                            file.name to {
                                AlertDialog.Builder(this).setTitle("确认发送文件？")
                                    .setMessage(file.name+"\n→ "+reader.url(path,true))
                                    .setNegativeButton("取消",null).setPositiveButton("上传") { _,_ ->
                                        update { reader.upload(path+file.name) { docs.input(file) } }
                                    }.show()
                            }
                        })
                    }
                })
            }

            val rules = FileRules(prefs.getBoolean("dots",true),prefs.getString("filter","").orEmpty())
            val shown = rows.filter { rules.visible(it.name,it.directory) }
            if (shown.isEmpty()) options.add("未找到可见文件 · 检查过滤或权限" to { settings() })
            for (row in shown) {
                val next = path + row.name
                options.add((if (row.directory) "▸  " else "    ")+row.name to {
                    val actions = mutableListOf<Pair<String, () -> Unit>>()
                    if (reader is SystemReader && !row.directory) actions.add("用对应应用打开" to {
                        async({
                            val base = File(cacheDir,"exports").apply { mkdirs() }
                            val tmp = java.nio.file.Files.createTempDirectory(base.toPath(),"view").toFile()
                            val file = File(tmp,Formats.name(row.name))
                            file.outputStream().use { reader.download(next,it) }
                            Item.local(file)
                        }) { launch(it) }
                    })
                    if (row.directory) actions.add("打开目录" to { browse(reader,target,title,next) })
                    else actions.add("保存至当前栏" to {
                        prompt("另存至 "+target.name,row.name) { name ->
                            change { docs.create(target,name,false) { dst -> docs.output(dst).use { reader.download(next,it) } } }
                        }
                    })
                    if (reader is WebDav) {
                        actions.add("远程重命名" to { prompt("新名称",row.name) { update { reader.rename(next,it,row.directory) } } })
                        if (!row.directory) actions.add("删除远程文件" to {
                            AlertDialog.Builder(this).setTitle("确认永久删除远程文件？")
                                .setMessage(reader.url(next,false).toString())
                                .setNegativeButton("取消",null).setPositiveButton("删除") { _,_ -> update { reader.deleteFile(next) } }.show()
                        })
                    }
                    actions.add("返回列表" to { again() })
                    if (row.directory && reader !is WebDav) browse(reader,target,title,next)
                    else menu(row.name,actions)
                })
            }
            menu(title+"\n/"+path.joinToString("/"),options)
        }
    }

    private var shService: IStorage? = null
    private val shPending = PendingServiceActions<IStorage>()
    private var shPermissionPending = false
    private var shBinding = false
    private val serviceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(this,StorageService::class.java))
            .daemon(false).processNameSuffix("storage").version(BuildConfig.VERSION_CODE)
    }
    private var bound = false

    private fun authorizedService(): IStorage? = runCatching {
        shService?.takeIf { Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            it.asBinder().isBinderAlive }
    }.getOrNull()

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: android.os.IBinder) {
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                shBinding = false
                shService = IStorage.Stub.asInterface(binder)
                val service = authorizedService()
                if (service == null) {
                    shPending.clear()
                    toast("Shizuku 服务未授权或不可用")
                } else shPending.dispatch(service)
            }
        }
        override fun onServiceDisconnected(name: ComponentName) {
            runOnUiThread {
                shService = null
                shBinding = false
                shPending.clear()
                if (!isDestroyed && ::panels.isInitialized) panels.filter { it.restrictedActive }.forEach { it.refresh() }
            }
        }
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code,result ->
        if (code == 77) runOnUiThread {
            shPermissionPending = false
            if (result == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                if (!shPending.isEmpty()) requestShizuku()
            } else {
                shPending.clear()
                toast("Shizuku 未获授权，请在 Shizuku 中允许小李管理器")
            }
        }
    }

    private fun withShizuku(panel: Int? = null, action: (IStorage) -> Unit) {
        shPending.put(panel, action)
        requestShizuku()
    }

    private fun requestShizuku() {
        val existing = authorizedService()
        if (existing != null) { shPending.dispatch(existing); return }
        runCatching {
            check(Shizuku.pingBinder()) { "请先安装并启动 Shizuku 服务，再点击连接" }
            if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                if (!shPermissionPending) {
                    shPermissionPending = true
                    Shizuku.requestPermission(77)
                }
            } else if (!shBinding) {
                if (bound) {
                    Shizuku.unbindUserService(serviceArgs,connection,true)
                    bound = false
                }
                shBinding = true
                Shizuku.bindUserService(serviceArgs,connection)
                bound = true
            }
        }.onFailure {
            shPending.clear()
            shBinding = false
            shPermissionPending = false
            toast(it.message ?: "无法连接 Shizuku")
        }
    }

    private fun connectShizuku(target: Item) {
        withShizuku { browse(SystemReader(it),target,"Shizuku · 只读") }
    }

    private lateinit var grant: TextView
    private var initialized = false
    private var allowed = false
    private fun access() = if (android.os.Build.VERSION.SDK_INT >= 30)
        android.os.Environment.isExternalStorageManager()
    else checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun authorize() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")))
            } catch (_: ActivityNotFoundException) {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    .onFailure { toast("请在系统设置中开启所有文件访问权限") }
            }
        } else requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE,
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 55)
    }

    private fun syncStorage() {
        val now = access()
        grant.visibility = if (now) View.GONE else View.VISIBLE
        if (!initialized) {
            initialized = true
            allowed = now
            panels.forEach { it.restore() }
            return
        }
        if (allowed == now) {
            panels.forEach { it.refresh() }
            return
        }
        allowed = now
        panels.forEach { panel ->
            if (now) panel.storage()
            else if (panel.current?.file != null) {
                panel.stack.clear()
                panel.refresh()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        syncStorage()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,permissions,results)
        if (code == 55) syncStorage()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Shizuku.addRequestPermissionResultListener(permissionListener)
        val root = column()
        root.setBackgroundColor(Color.WHITE)
        root.setOnApplyWindowInsetsListener { view, bars ->
            view.setPadding(bars.systemWindowInsetLeft,bars.systemWindowInsetTop,bars.systemWindowInsetRight,bars.systemWindowInsetBottom)
            bars
        }
        root.addView(LinearLayout(this).apply {
            addView(label("小李管理器",22f).apply { setTypeface(null,Typeface.BOLD) },
                LinearLayout.LayoutParams(0,-2,1f))
            addView(button("设置") { settings() },dp(76),dp(48))
        })
        grant = button("授权读取手机存储 · 两栏自动显示文件") { authorize() }
        root.addView(grant)
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true; visibility = View.INVISIBLE
        }
        root.addView(progress,-1,dp(4))
        val row = LinearLayout(this)
        panels = Array(2) { i ->
            if (i == 1) row.addView(View(this).apply { setBackgroundColor(0xffdee7ea.toInt()) },dp(1),-1)
            Panel(i).also { row.cell(it.view) }
        }
        root.fill(row)
        root.addView(label("点按打开 · 长按管理 · 设置中筛选文件",12f))
        setContentView(root)
        if (!access() && !prefs.getBoolean("explained",false)) {
            prefs.edit().putBoolean("explained",true).apply()
            AlertDialog.Builder(this).setTitle("在两栏显示手机文件")
                .setMessage("允许管理所有文件后，左右两栏将自动打开内部存储，可浏览、编辑和删除共享文件。也可以只选择一个目录。")
                .setPositiveButton("去授权") { _,_ -> authorize() }
                .setNegativeButton("暂不授权",null).show()
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request,result,data)
        if (request == 90) {
            val item = installPending
            installPending = null
            if (item != null && packageManager.canRequestPackageInstalls()) launch(item)
            else toast("安装权限未开启")
            return
        }
        if (result != RESULT_OK || request !in 100..101) return
        val uri = data?.data ?: return
        active = request-100
        runCatching {
            val mode = if (data.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            else Intent.FLAG_GRANT_READ_URI_PERMISSION
            contentResolver.takePersistableUriPermission(uri,mode)
            prefs.edit().putString("$active",uri.toString()).apply()
        }.onFailure { toast("仅本次访问有效") }
        panels[active].apply { leaveRestricted(); stack.clear(); stack.add(docs.root(uri)); refresh() }
    }

    override fun onBackPressed() {
        if (panels[active].restrictedActive || panels[active].stack.size > 1) panels[active].up() else super.onBackPressed()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        shPending.clear()
        shService = null
        if (bound) runCatching { Shizuku.unbindUserService(serviceArgs,connection,true) }
        worker.shutdown()
        super.onDestroy()
    }
}
