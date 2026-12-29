package ir.amirab.downloader.downloaditem.http

/** RFC 9110 entity-tag grammar: DQUOTE *(etagc) DQUOTE, no weak prefix. */
object PortableHttpIdentity {
    fun isStrong(tag: String?): Boolean = tag != null && tag.length in 2..4096 && tag.first() == '"' && tag.last() == '"' &&
        tag.substring(1,tag.lastIndex).all { it.code == 0x21 || it.code in 0x23..0x7e || it.code in 0x80..0xff }
    fun validRange(status: Int, rawRange: String?, encoding: String?, length: Long?, etag: String?, expectedTag: String?, total: Long, from: Long, to: Long): Boolean {
        if(status != 206 || !isStrong(expectedTag) || expectedTag != etag || total <= 0 || from !in 0 until total || to !in from until total || length != to-from+1 || !(encoding.isNullOrBlank() || encoding.equals("identity",true))) return false
        return rawRange == "bytes $from-$to/$total"
    }
}
