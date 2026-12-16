package com.xiaoli.manager

import java.io.File
import kotlin.math.ln

/** Multinomial Naive Bayes over filename character pairs and extensions. */
class Organizer {
    private val training = mapOf(
        "图片" to "相机照片.jpg 截屏.png 截图.jpeg 相册.heic 海报.webp 动图.gif 图片.bmp 壁纸.avif screenshot.png IMG.jpg",
        "视频" to "电影.mkv 录屏.mp4 视频.avi 短片.mov 录像.webm 剪辑.m4v movie.mp4",
        "音频" to "音乐.mp3 歌曲.flac 录音.wav 语音.m4a 铃声.ogg 音频.aac 节目.opus",
        "文档" to "工作报告.docx 会议记录.doc 发票.pdf 合同.pdf 表格.xlsx 统计.xls 文档.txt 笔记.md 演示.pptx 清单.csv",
        "应用" to "安装包.apk 应用.apks 更新.xapk 应用.aab",
        "压缩包" to "存档.zip 备份.rar 压缩包.7z backup.tar 归档.gz 数据.tgz",
        "代码" to "源码.kt 示例.java 代码.py 布局.xml 配置.json 脚本.js 脚本.sh 页面.html 样式.css 源码.cpp 类.smali"
    )
    private fun features(name: String): List<String> {
        val value = name.lowercase()
        val ext = value.substringAfterLast('.',"")
        return value.substringBeforeLast('.').take(128).windowed(2) +
            if (ext.isEmpty()) emptyList() else List(5) { ".$ext" }
    }
    private val model = training.mapValues { (_,examples) ->
        examples.split(' ').flatMap(::features).groupingBy { it }.eachCount()
    }
    private val vocabulary = model.values.flatMap { it.keys }.toSet()
    fun predict(name: String): String {
        val tokens = features(name).filter { it in vocabulary }
        if (tokens.isEmpty()) return "其他"
        return model.maxBy { (_,counts) ->
            val size = counts.values.sum()+vocabulary.size
            tokens.sumOf { ln(((counts[it] ?: 0)+1.0)/size) }
        }.key
    }
}

object History {
    fun ancestors(root: File, saved: File): List<File> {
        val result = mutableListOf(root)
        if (!saved.toPath().startsWith(root.toPath())) return result
        for (part in root.toPath().relativize(saved.toPath())) {
            if (part.toString() in listOf("",".","..")) break
            val next = File(result.last(),part.toString())
            if (!next.isDirectory || !next.canRead() || java.nio.file.Files.isSymbolicLink(next.toPath())) break
            result.add(next)
        }
        return result
    }
}
