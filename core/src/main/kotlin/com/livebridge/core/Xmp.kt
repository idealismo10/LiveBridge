package com.livebridge.core

import org.w3c.dom.Attr
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** XMP 解析结果（只认命名空间 URI，不认前缀）。 */
internal class ParsedXmp(
    val motionPhoto: Boolean,
    val motionPhotoVersion: Int?,
    val presentationTimestampUs: Long?,
    val hdrgmVersion: String?,
    val container: List<ContainerItem>,
    val vendorNamespaces: List<String>,
    val raw: String?,
)

/** keepVendorXmp 时要带过去的厂商私有属性。 */
internal class VendorAttr(val prefix: String, val uri: String, val name: String, val value: String)

internal object Xmp {

    const val NS_RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    const val NS_X = "adobe:ns:meta/"
    const val NS_GCAMERA = "http://ns.google.com/photos/1.0/camera/"
    const val NS_CONTAINER = "http://ns.google.com/photos/1.0/container/"
    const val NS_ITEM = "http://ns.google.com/photos/1.0/container/item/"
    const val NS_HDRGM = "http://ns.adobe.com/hdr-gain-map/1.0/"

    /** APP1 里的标准 XMP 签名（含结尾 NUL，29 字节）。 */
    const val SIG_STD = "http://ns.adobe.com/xap/1.0/\u0000"

    /** 扩展 XMP 分片签名（含结尾 NUL，35 字节）。 */
    const val SIG_EXT = "http://ns.adobe.com/xmp/extension/\u0000"

    private const val MAX_EXT = 4 * 1024 * 1024

    private class ExtChunk(val full: Int) {
        val data = ByteArray(full)
    }

    private class DomResult(
        var motionPhoto: Boolean = false,
        var version: Int? = null,
        var ts: Long? = null,
        var hdrgm: String? = null,
        val items: MutableList<ContainerItem> = ArrayList(),
    )

    private object SilentHandler : ErrorHandler {
        override fun warning(e: SAXParseException) {}
        override fun error(e: SAXParseException) {
            throw e
        }

        override fun fatalError(e: SAXParseException) {
            throw e
        }
    }

    // ---------- 解析 ----------

    /** 从 JPEG 头部段里取出主 XMP 和扩展 XMP 分片，合并后解析。 */
    fun parse(file: File, layout: JpegLayout): ParsedXmp? {
        var main: String? = null
        val ext = LinkedHashMap<String, ExtChunk>()
        for (s in layout.segments) {
            if (s.marker != 0xE1) continue
            val len = (s.end - s.offset).toInt()
            if (len < 4 + SIG_STD.length) continue
            val head = Io.readAt(file, s.offset + 4, minOf(len - 4, 96))
            if (Io.match(head, 0, SIG_STD)) {
                if (main == null) {
                    val payload = Io.readAt(file, s.offset + 4 + SIG_STD.length, len - 4 - SIG_STD.length)
                    main = String(payload, Charsets.UTF_8)
                }
            } else if (Io.match(head, 0, SIG_EXT)) {
                val need = SIG_EXT.length + 32 + 4 + 4
                if (head.size < need) continue
                val guid = String(head.copyOfRange(SIG_EXT.length, SIG_EXT.length + 32), Charsets.ISO_8859_1)
                val full = Io.u32(head, SIG_EXT.length + 32).toInt()
                val off = Io.u32(head, SIG_EXT.length + 36).toInt()
                val dataLen = len - 4 - need
                if (dataLen <= 0 || full <= 0 || full > MAX_EXT || off < 0 || off + dataLen > full) continue
                val chunk = ext.getOrPut(guid) { ExtChunk(full) }
                if (off + dataLen > chunk.data.size) continue
                val data = Io.readAt(file, s.offset + 4 + need, dataLen)
                System.arraycopy(data, 0, chunk.data, off, minOf(data.size, full - off))
            }
        }
        val texts = ArrayList<String>()
        if (main != null) texts.add(main)
        for (c in ext.values) texts.add(String(c.data, Charsets.UTF_8))
        if (texts.isEmpty()) return null
        var acc: ParsedXmp? = null
        for (t in texts) acc = merge(acc, parseText(t))
        if (acc == null) return null
        return ParsedXmp(
            acc.motionPhoto,
            acc.motionPhotoVersion,
            acc.presentationTimestampUs,
            acc.hdrgmVersion,
            acc.container,
            acc.vendorNamespaces,
            texts.joinToString("\n"),
        )
    }

    /** 解析一段 XMP 文本（主 XMP 或扩展 XMP 分片）。 */
    fun parseText(text: String): ParsedXmp {
        val vendor = vendorNamespaces(text)
        val dom = try {
            parseDom(text)
        } catch (t: Throwable) {
            null
        }
        val r = dom ?: parseRegex(text)
        return ParsedXmp(r.motionPhoto, r.version, r.ts, r.hdrgm, r.items, vendor, text)
    }

    private fun merge(a: ParsedXmp?, b: ParsedXmp): ParsedXmp {
        if (a == null) return b
        val items = ArrayList<ContainerItem>(a.container)
        for (it2 in b.container) {
            if (items.none { it.semantic == it2.semantic && it.length == it2.length }) items.add(it2)
        }
        return ParsedXmp(
            a.motionPhoto || b.motionPhoto,
            a.motionPhotoVersion ?: b.motionPhotoVersion,
            a.presentationTimestampUs ?: b.presentationTimestampUs,
            a.hdrgmVersion ?: b.hdrgmVersion,
            items,
            (a.vendorNamespaces + b.vendorNamespaces).distinct(),
            a.raw ?: b.raw,
        )
    }

    private fun parseDom(text: String): DomResult? {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        trySetFeature(f, "http://apache.org/xml/features/disallow-doctype-decl", true)
        trySetFeature(f, "http://xml.org/sax/features/external-general-entities", false)
        trySetFeature(f, "http://xml.org/sax/features/external-parameter-entities", false)
        f.isExpandEntityReferences = false
        val db = f.newDocumentBuilder()
        db.setErrorHandler(SilentHandler)
        val doc = db.parse(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))
        val root = doc.documentElement ?: return null
        val r = DomResult()
        walk(root, r)
        return r
    }

    private fun trySetFeature(f: DocumentBuilderFactory, name: String, value: Boolean) {
        try {
            f.setFeature(name, value)
        } catch (t: Throwable) {
            // 个别解析器不支持，忽略
        }
    }

    private fun walk(el: Element, r: DomResult) {
        val attrs = el.attributes
        var semantic: String? = null
        var mime: String? = null
        var length = 0L
        var padding = 0L
        var hasItemAttrs = false
        for (i in 0 until attrs.length) {
            val a = attrs.item(i) as? Attr ?: continue
            val ns = a.namespaceURI
            val ln = a.localName ?: a.name.substringAfter(':')
            val v = a.value.trim()
            when {
                ns == NS_GCAMERA && ln == "MotionPhoto" -> r.motionPhoto = v == "1" || v.equals("true", true)
                ns == NS_GCAMERA && ln == "MotionPhotoVersion" -> r.version = v.toIntOrNull()
                ns == NS_GCAMERA && ln == "MotionPhotoPresentationTimestampUs" -> r.ts = v.toLongOrNull()
                ns == NS_HDRGM && ln == "Version" -> r.hdrgm = v
                ns == NS_ITEM && ln == "Semantic" -> { semantic = v; hasItemAttrs = true }
                ns == NS_ITEM && ln == "Mime" -> { mime = v; hasItemAttrs = true }
                ns == NS_ITEM && ln == "Length" -> { length = v.toLongOrNull() ?: 0L; hasItemAttrs = true }
                ns == NS_ITEM && ln == "Padding" -> { padding = v.toLongOrNull() ?: 0L; hasItemAttrs = true }
            }
        }
        val local = el.localName
        if (hasItemAttrs && ((el.namespaceURI == NS_CONTAINER && local == "Item") || local == "li")) {
            r.items.add(ContainerItem(semantic ?: "", mime ?: "", length, padding))
        }
        val kids = el.childNodes
        for (i in 0 until kids.length) {
            val c = kids.item(i)
            if (c is Element) walk(c, r)
        }
    }

    /** DOM 解析失败（截断 / 非法 XML）时的兜底：正则 + 前缀→URI 映射。 */
    private fun parseRegex(text: String): DomResult {
        val prefixToUri = HashMap<String, String>()
        val decl = Regex("""xmlns:([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)""")
        for (m in decl.findAll(text)) prefixToUri[m.groupValues[1]] = m.groupValues[2]
        val attr = Regex("""([A-Za-z0-9_.-]+):([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)""")
        val r = DomResult()
        for (m in attr.findAll(text)) {
            val uri = prefixToUri[m.groupValues[1]] ?: continue
            val ln = m.groupValues[2]
            val v = m.groupValues[3]
            when {
                uri == NS_GCAMERA && ln == "MotionPhoto" -> r.motionPhoto = v == "1" || v.equals("true", true)
                uri == NS_GCAMERA && ln == "MotionPhotoVersion" -> r.version = v.toIntOrNull()
                uri == NS_GCAMERA && ln == "MotionPhotoPresentationTimestampUs" -> r.ts = v.toLongOrNull()
                uri == NS_HDRGM && ln == "Version" -> r.hdrgm = v
            }
        }
        val itemRe = Regex("""<([A-Za-z0-9_.-]+):Item\b([^>]*?)/?>""")
        for (m in itemRe.findAll(text)) {
            if (prefixToUri[m.groupValues[1]] != NS_CONTAINER) continue
            var semantic = ""
            var mime = ""
            var length = 0L
            var padding = 0L
            for (a in attr.findAll(m.groupValues[2])) {
                if (prefixToUri[a.groupValues[1]] != NS_ITEM) continue
                when (a.groupValues[2]) {
                    "Semantic" -> semantic = a.groupValues[3]
                    "Mime" -> mime = a.groupValues[3]
                    "Length" -> length = a.groupValues[3].toLongOrNull() ?: 0L
                    "Padding" -> padding = a.groupValues[3].toLongOrNull() ?: 0L
                }
            }
            r.items.add(ContainerItem(semantic, mime, length, padding))
        }
        return r
    }

    private fun vendorNamespaces(text: String): List<String> {
        val known = setOf(
            NS_RDF, NS_X, NS_GCAMERA, NS_CONTAINER, NS_ITEM, NS_HDRGM,
            "http://ns.adobe.com/xap/1.0/", "http://ns.adobe.com/xap/1.0/mm/",
            "http://ns.adobe.com/xmp/note/", "http://ns.adobe.com/xmp/extension/",
        )
        val out = ArrayList<String>()
        val decl = Regex("""xmlns:([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)""")
        for (m in decl.findAll(text)) {
            val uri = m.groupValues[2]
            if (uri !in known && uri !in out) out.add(uri)
        }
        return out
    }

    /** 从原 XMP 里挑出厂商私有命名空间的属性（keepVendorXmp 用）。 */
    fun vendorAttrs(text: String?, vendorNs: List<String>): List<VendorAttr> {
        if (text == null || vendorNs.isEmpty()) return emptyList()
        val prefixToUri = HashMap<String, String>()
        val decl = Regex("""xmlns:([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)""")
        for (m in decl.findAll(text)) prefixToUri[m.groupValues[1]] = m.groupValues[2]
        val out = ArrayList<VendorAttr>()
        val attr = Regex("""\s([A-Za-z0-9_.-]+):([A-Za-z0-9_.-]+)\s*=\s*"([^"]*)""")
        for (m in attr.findAll(text)) {
            val p = m.groupValues[1]
            val uri = prefixToUri[p] ?: continue
            if (uri !in vendorNs) continue
            out.add(VendorAttr(p, uri, m.groupValues[2], unescape(m.groupValues[3])))
        }
        return out
    }

    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun unescape(s: String): String {
        if (!s.contains('&')) return s
        return s.replace("&quot;", "\"")
            .replace("&gt;", ">")
            .replace("&lt;", "<")
            .replace("&amp;", "&")
    }

    // ---------- 生成 ----------

    /** APP1 段（FF E1 + 长度 + 标准 XMP 签名 + XML）。 */
    fun app1Segment(xml: String): ByteArray {
        val payload = SIG_STD.toByteArray(Charsets.ISO_8859_1) + xml.toByteArray(Charsets.UTF_8)
        return segment(0xE1, payload)
    }

    fun segment(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        require(len <= 0xFFFF) { "segment too large: $len" }
        val out = ByteArray(payload.size + 4)
        out[0] = 0xFF.toByte()
        out[1] = marker.toByte()
        out[2] = (len shr 8).toByte()
        out[3] = len.toByte()
        System.arraycopy(payload, 0, out, 4, payload.size)
        return out
    }

    /** 主图 XMP：最小集合（GCamera + Container + 可选 hdrgm）。 */
    fun buildMain(
        motion: Boolean,
        timestampUs: Long,
        gainMapLength: Long,
        videoLength: Long,
        hdr: Boolean,
        vendor: List<VendorAttr> = emptyList(),
    ): String {
        val sb = StringBuilder()
        sb.append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
        sb.append("<x:xmpmeta xmlns:x=\"").append(NS_X).append("\">\n")
        sb.append("<rdf:RDF xmlns:rdf=\"").append(NS_RDF).append("\">\n")
        sb.append("<rdf:Description rdf:about=\"\"")
        sb.append(" xmlns:GCamera=\"").append(NS_GCAMERA).append("\"")
        sb.append(" xmlns:Container=\"").append(NS_CONTAINER).append("\"")
        sb.append(" xmlns:Item=\"").append(NS_ITEM).append("\"")
        if (hdr) sb.append(" xmlns:hdrgm=\"").append(NS_HDRGM).append("\"")
        for (v in vendor) sb.append(" xmlns:").append(v.prefix).append("=\"").append(escape(v.uri)).append("\"")
        val attrs = ArrayList<String>()
        if (hdr) attrs.add("hdrgm:Version=\"1.0\"")
        if (motion) {
            attrs.add("GCamera:MotionPhoto=\"1\"")
            attrs.add("GCamera:MotionPhotoVersion=\"1\"")
            attrs.add("GCamera:MotionPhotoPresentationTimestampUs=\"" + timestampUs + "\"")
        }
        for (v in vendor) attrs.add(v.prefix + ":" + v.name + "=\"" + escape(v.value) + "\"")
        for (a in attrs) sb.append("\n    ").append(a)
        sb.append(">\n")
        sb.append("<Container:Directory><rdf:Seq>\n")
        sb.append(item("image/jpeg", "Primary", 0L))
        if (gainMapLength > 0) sb.append(item("image/jpeg", "GainMap", gainMapLength))
        if (videoLength > 0) sb.append(item("video/mp4", "MotionPhoto", videoLength))
        sb.append("</rdf:Seq></Container:Directory>\n")
        sb.append("</rdf:Description>\n</rdf:RDF>\n</x:xmpmeta>\n<?xpacket end=\"w\"?>")
        return sb.toString()
    }

    private fun item(mime: String, semantic: String, length: Long): String =
        "<rdf:li rdf:parseType=\"Resource\"><Container:Item Item:Mime=\"" + mime +
            "\" Item:Semantic=\"" + semantic + "\" Item:Length=\"" + length +
            "\" Item:Padding=\"0\"/></rdf:li>\n"

    /** 增益图自带 XMP（hdrgm 参数）。 */
    fun buildGainMap(spec: GainMapSpec): String {
        val sb = StringBuilder()
        sb.append("<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n")
        sb.append("<x:xmpmeta xmlns:x=\"").append(NS_X).append("\">\n")
        sb.append("<rdf:RDF xmlns:rdf=\"").append(NS_RDF).append("\">\n")
        sb.append("<rdf:Description rdf:about=\"\" xmlns:hdrgm=\"").append(NS_HDRGM).append("\"\n")
        sb.append("    hdrgm:Version=\"1.0\"\n")
        sb.append("    hdrgm:GainMapMin=\"").append(fmt(spec.gainMapMin)).append("\"\n")
        sb.append("    hdrgm:GainMapMax=\"").append(fmt(spec.gainMapMax)).append("\"\n")
        sb.append("    hdrgm:Gamma=\"").append(fmt(spec.gamma)).append("\"\n")
        sb.append("    hdrgm:OffsetSDR=\"").append(fmt(spec.offsetSdr)).append("\"\n")
        sb.append("    hdrgm:OffsetHDR=\"").append(fmt(spec.offsetHdr)).append("\"\n")
        sb.append("    hdrgm:HDRCapacityMin=\"").append(fmt(spec.hdrCapacityMin)).append("\"\n")
        sb.append("    hdrgm:HDRCapacityMax=\"").append(fmt(spec.hdrCapacityMax)).append("\"\n")
        sb.append("    hdrgm:BaseRenditionIsHDR=\"").append(if (spec.baseRenditionIsHdr) "True" else "False").append("\">\n")
        sb.append("</rdf:Description>\n</rdf:RDF>\n</x:xmpmeta>\n<?xpacket end=\"w\"?>")
        return sb.toString()
    }

    /** 浮点写法定死（与 Locale 无关，最多 6 位小数，去掉多余的 0）。 */
    fun fmt(v: Float): String {
        var s = String.format(Locale.US, "%.6f", v)
        if (s.contains('.')) {
            s = s.trimEnd('0')
            if (s.endsWith(".")) s = s.substring(0, s.length - 1)
        }
        if (s == "-0") s = "0"
        return s
    }
}
