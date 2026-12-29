import ir.amirab.downloader.downloaditem.http.PortableHttpIdentity as Identity
fun main() {
    val tag = "\"test\""
    check(Identity.isStrong(tag)); check(!Identity.isStrong("W/$tag")); check(!Identity.isStrong("\"a\"b\"")); check(!Identity.isStrong("\"a b\"")); check(!Identity.isStrong("\"a\nb\""))
    fun valid(code: Int = 206, range: String = "bytes 0-255/1024", encoding: String? = null, length: Long = 256, validator: String = tag) = Identity.validRange(code,range,encoding,length,validator,tag,1024,0,255)
    check(valid()); check(valid(encoding="identity")); check(!valid(code=200)); check(!valid(code=416)); check(!valid(range="bytes 0-254/1024")); check(!valid(range="bytes 0-255/1025")); check(!valid(range="bytes 0-255/1024/1")); check(!valid(encoding="gzip")); check(!valid(length=255)); check(!valid(validator="\"changed\""))
    println("PASS: strong ETag grammar and exact 206, Content-Range, length, encoding and validator checks (15 cases)")
}
