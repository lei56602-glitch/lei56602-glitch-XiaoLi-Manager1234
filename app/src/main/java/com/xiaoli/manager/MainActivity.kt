package com.xiaoli.manager

import android.app.*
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

    inner class Panel(val index: Int) {
        val view = column()
        val stack = mutableListOf<Item>()
        val current get() = stack.lastOrNull()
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
                if (item.dir) { stack.add(item); refresh() } else actions(item)
            }
            list.setOnItemLongClickListener { _,_,i,_ -> active = index; actions(items[i]); true }
            if (!access()) prefs.getString("$index",null)?.let { stack.add(docs.root(Uri.parse(it))) }
            refresh()
        }

        private fun pick() {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),100+index)
        }

        fun storage() {
            stack.clear()
            val root = android.os.Environment.getExternalStorageDirectory()
            stack.add(Item(Uri.fromFile(root),"内部存储",true))
            refresh()
        }

        fun up() {
            active = index
            if (stack.size > 1) { stack.removeAt(stack.lastIndex); refresh() }
        }

        fun refresh() {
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
                    items = it
                    render()
                }.onFailure {
                    path.text = "无法读取 · 点击重试或返回上级"
                    path.setOnClickListener { refresh() }
                }
            }
        }

        private fun render() {
            val location = if (query.isEmpty()) current?.file?.absolutePath ?: current?.name else "搜索 · $query"
            path.text = getString(R.string.location,location,items.size)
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
            val dir = current ?: return toast("请先选择目录")
            menu(dir.name, listOf(
                "新建文件夹" to { prompt("文件夹名称","") { change { docs.create(dir,it,true) } } },
                "新建文本" to { edit(null,dir,false) },
                "搜索当前目录" to { prompt("文件名包含",query) { key ->
                    val id = ++revision
                    async({ docs.list(dir).filter { it.name.contains(key,true) } }) {
                        if (id == revision) { query = key; items = it; render() }
                    }
                } },
                "刷新全部条目" to { refresh() }
            ))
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
            menu(src.name,options)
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

    private lateinit var grant: TextView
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
        if (allowed == now) return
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
        val root = column()
        root.setBackgroundColor(Color.WHITE)
        root.setOnApplyWindowInsetsListener { view, bars ->
            view.setPadding(bars.systemWindowInsetLeft,bars.systemWindowInsetTop,bars.systemWindowInsetRight,bars.systemWindowInsetBottom)
            bars
        }
        root.addView(label("小李管理器",22f).apply { setTypeface(null,Typeface.BOLD) })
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
        root.addView(label("长按管理文件 · 点「位置」切换存储目录",12f))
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
        panels[active].apply { stack.clear(); stack.add(docs.root(uri)); refresh() }
    }

    override fun onBackPressed() {
        if (panels[active].stack.size > 1) panels[active].up() else super.onBackPressed()
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
}
