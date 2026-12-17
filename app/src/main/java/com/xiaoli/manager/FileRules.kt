package com.xiaoli.manager

class FileRules(val hideDots: Boolean, expression: String) {
    private val tokens = expression.split(',', '，',';','；').map { it.trim() }.filter { it.isNotEmpty() && it != "!" }
    private val includes = tokens.filterNot { it.startsWith('!') }
    private val excludes = tokens.filter { it.startsWith('!') }.map { it.drop(1) }

    private fun matches(name: String, token: String): Boolean {
        if ('*' !in token) return name.contains(token,true)
        val parts = token.split('*')
        var pos = 0
        for ((i,p) in parts.withIndex()) {
            if (p.isEmpty()) continue
            if (i == parts.lastIndex) return name.endsWith(p,true) && name.length-p.length >= pos
            val at = name.indexOf(p,pos,true)
            if (at < 0 || (i == 0 && at != 0)) return false
            pos = at+p.length
        }
        return true
    }

    fun visible(name: String, directory: Boolean): Boolean {
        if (hideDots && name.startsWith('.')) return false
        if (directory) return true
        return excludes.none { matches(name,it) } && (includes.isEmpty() || includes.any { matches(name,it) })
    }

    companion object {
        const val APK = "application/vnd.android.package-archive"
        fun type(extension: String): String? = when (extension.lowercase()) {
            "apk" -> APK
            "jpg","jpeg" -> "image/jpeg"
            "png","gif","webp","avif","heic","bmp" -> "image/"+extension.lowercase()
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mp3" -> "audio/mpeg"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "txt","log","kt","java","smali","md","ini","conf" -> "text/plain"
            else -> null
        }
    }
}
