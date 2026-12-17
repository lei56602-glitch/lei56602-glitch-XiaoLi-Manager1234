package com.xiaoli.manager

import android.app.Activity
import android.app.Dialog
import android.graphics.*
import android.graphics.drawable.*
import android.view.*
import android.widget.*
import androidx.core.graphics.PathParser

data class Tool(val title: String, val icon: String, val enabled: Boolean = true, val run: () -> Unit)

private val shapes = mapOf(
    "copy" to "M14 3H4V17 M8 7H20V22H8Z",
    "move" to "M9 6A3 3 0 1 1 3 6A3 3 0 1 1 9 6M9 18A3 3 0 1 1 3 18A3 3 0 1 1 9 18M8 8L21 21M8 16L21 3",
    "edit" to "M3 21L4 16L17 3L21 7L8 20ZM14 6L18 10",
    "delete" to "M3 6H21M9 3H15M6 6V21H18V6M10 10V17M14 10V17",
    "share" to "M8 11L16 6M8 13L16 18M8 12A3 3 0 1 1 2 12A3 3 0 1 1 8 12M22 5A3 3 0 1 1 16 5A3 3 0 1 1 22 5M22 19A3 3 0 1 1 16 19A3 3 0 1 1 22 19",
    "open" to "M10 4H3V21H20V14M10 14L21 3M13 3H21V11",
    "zip" to "M3 10H21M3 14H21M12 2V7M9 5L12 8L15 5M12 22V17M9 19L12 16L15 19",
    "star" to "M5 3H19V21L12 16L5 21Z",
    "pin" to "M6 3H18M8 3V10L5 14H19L16 10V3M12 14V22",
    "info" to "M22 12A10 10 0 1 1 2 12A10 10 0 1 1 22 12M12 11V17M12 7V7.5",
    "cmd" to "M2 4H22V20H2ZM6 9L9 12L6 15M12 15H17",
    "hash" to "M10 3L6 21M18 3L14 21M4 9H21M3 15H20",
    "hide" to "M3 3L21 21M4 8L1 12Q6 20 15 18M9 6Q17 4 23 12L20 16M10 10Q8 16 14 14",
    "more" to "M4 6H20M4 12H20M4 18H20"
)

fun Activity.showTools(name: String, actions: List<Tool>) {
    val dialog = Dialog(this)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    fun dp(n: Int) = (n*resources.displayMetrics.density).toInt()
    fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    fun icon(key: String) = object : Drawable() {
        val path = PathParser.createPathFromPathData(shapes.getValue(key))!!
        val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff505d88.toInt(); style = Paint.Style.STROKE
            strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
            canvas.scale(bounds.width()/24f,bounds.height()/24f)
            canvas.drawPath(path,brush)
            canvas.restore()
        }
        override fun setAlpha(value: Int) { brush.alpha = value }
        override fun setColorFilter(filter: ColorFilter?) { brush.colorFilter = filter }
        @Deprecated("Android drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }.apply { setBounds(0,0,dp(24),dp(24)) }

    val body = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12),dp(8),dp(12),dp(16))
    }
    val edit = actions.first { it.icon == "edit" }
    body.addView(TextView(this).apply {
        text = name; textSize = 19f; setTextColor(0xff20212b.toInt())
        setTypeface(null,Typeface.BOLD); gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12),dp(14),dp(14),dp(16)); maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        setCompoundDrawables(null,null,icon("edit"),null)
        setOnClickListener { dialog.dismiss(); edit.run() }
    })
    actions.chunked(2).forEach { pair ->
        val row = LinearLayout(this).apply { weightSum = 2f }
        pair.forEach { item ->
            val tile = TextView(this).apply {
                text = item.title; textSize = 15f; gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(54); setTextColor(0xff222331.toInt())
                setPadding(dp(12),dp(8),dp(5),dp(8))
                setCompoundDrawables(icon(item.icon),null,null,null)
                compoundDrawablePadding = dp(9)
                background = RippleDrawable(android.content.res.ColorStateList.valueOf(0x24505d88),
                    round(0xfff1f1fb.toInt(),15),null)
                if (item.enabled) setOnClickListener { dialog.dismiss(); item.run() }
                else { isEnabled = false; alpha = 0.36f }
            }
            row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply {
                setMargins(dp(5),dp(5),dp(5),dp(5))
            })
        }
        body.addView(row)
    }
    dialog.setContentView(ScrollView(this).apply { addView(body) })
    dialog.window?.apply {
        setBackgroundDrawable(round(0xffe7e7f3.toInt(),28))
        setGravity(Gravity.BOTTOM)
        setLayout(minOf(resources.displayMetrics.widthPixels-dp(8),dp(540)),WindowManager.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()
}
