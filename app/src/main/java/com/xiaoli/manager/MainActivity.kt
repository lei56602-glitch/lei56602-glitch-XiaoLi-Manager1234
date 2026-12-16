package com.xiaoli.manager
import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.*
class MainActivity : Activity() {
 private lateinit var panels: Array<LinearLayout>
 override fun onCreate(state: Bundle?) {
  super.onCreate(state)
  val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16,32,16,16) }
  root.addView(TextView(this).apply { text = "小李管理器 · 开发版"; textSize = 24f })
  val row = LinearLayout(this)
  panels = Array(2) { i -> LinearLayout(this).apply {
   orientation = LinearLayout.VERTICAL
   addView(Button(this@MainActivity).apply { text = "选择目录"; setOnClickListener { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 100+i) } })
   row.addView(this, LinearLayout.LayoutParams(0,-1,1f))
  } }
  root.addView(row, LinearLayout.LayoutParams(-1,0,1f)); setContentView(root)
 }
 override fun onActivityResult(request: Int, result: Int, data: Intent?) {
  super.onActivityResult(request,result,data)
  if(result != RESULT_OK || request !in 100..101) return
  val uri = data?.data ?: return
  val panel = panels[request-100]
  while(panel.childCount>1) panel.removeViewAt(1)
  val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
  val scroll = ScrollView(this).apply { addView(list) }; panel.addView(scroll)
  try {
   val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
   contentResolver.query(children,arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use { c ->
    while(c.moveToNext()) list.addView(TextView(this).apply { text = c.getString(0); textSize = 16f; setPadding(8,12,8,12) })
   }
  } catch(e: Exception) { list.addView(TextView(this).apply { text = "读取失败：" + e.message }) }
 }
}
