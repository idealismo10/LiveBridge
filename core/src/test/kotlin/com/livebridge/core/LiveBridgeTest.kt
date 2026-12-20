package com.livebridge.core

import java.io.File
import java.io.FileOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 用真机样本（core/src/test/resources/samples/，清单见 MANIFEST.json）验证整条链。
 * 不依赖 /sdcard，CI 也能跑。
 */
class LiveBridgeTest {

    private fun samples(): File {
        val url = javaClass.classLoader.getResource("samples") ?: error("samples dir missing")
        return File(url.toURI())
    }

    private fun sample(name: String): File = File(samples(), name).also { assertTrue(it.exists(), "missing $name") }

    private val manifest: List<Map<String, String>> by lazy {
        JsonLiteArray.parse(File(samples(), "MANIFEST.json").readText())
    }

    private fun entry(tag: String): Map<String, String> =
        manifest.first { it["tag"]?.trim('"') == tag }

    private fun num(e: Map<String, String>, k: String): Long =
        e[k]?.trim('"')?.toLongOrNull() ?: error("manifest missing $k")

    // ---------- 识别 ----------

    @Test
    fun probeVivoLiveMask() {
        val e = entry("vivo_live_mask")
        val r = LiveBridge.probe(sample("vivo_live_mask.jpg"), sample("vivo_live_mask.mp4"))
        assertEquals(Flavor.VIVO_LIVE_HDR, r.flavor)
        assertEquals(num(e, "width").toInt(), r.image.width)
        assertEquals(num(e, "height").toInt(), r.image.height)
        assertEquals(e["livephoto_id"]?.trim('"'), r.vivo?.livePhotoId)
        assertEquals(e["maxGain"]?.trim('"')?.toFloat(), r.vivo?.maxGain)
        assertEquals(num(e, "mask_bytes"), r.vivo?.maskBytes)
        assertEquals(num(e, "primary_end"), r.primaryEnd)
        assertNull(r.skip, "should be convertible: ${r.warnings}")
    }

    @Test
    fun probeVivoLiveMinimalTail() {
        val r = LiveBridge.probe(sample("vivo_live_nomask.jpg"), sample("vivo_live_nomask.mp4"))
        assertEquals(Flavor.VIVO_LIVE, r.flavor)
        assertNotNull(r.vivo?.livePhotoId)
        assertNull(r.vivo?.maskBytes)
        assertNull(r.skip)
    }

    @Test
    fun probeVivoHdrNonLive() {
        val r = LiveBridge.probe(sample("vivo_hdr_strong.jpg"))
        assertEquals(Flavor.VIVO_HDR, r.flavor)
        assertEquals(4.5f, r.vivo?.maxGain)
        assertNotNull(r.vivo?.maskBytes)
        assertNull(r.skip)
    }

    @Test
    fun probeEditCopyIsSkipped() {
        val r = LiveBridge.probe(sample("vivo_edit_copy.jpg"))
        assertEquals(SkipReason.EDIT_COPY, r.skip)
    }

    @Test
    fun probeCameraOriginalWithVersion2200IsNotEditCopy() {
        val dir = java.nio.file.Files.createTempDirectory("lb-v2200").toFile()
        try {
            val jpg = File(dir, "IMG_20261220_185839.jpg")
            sample("plain.jpg").copyTo(jpg)
            appendVivoTail(
                jpg,
                """{"com.android.camera.livephoto":"1797764319399208363b00000000","version":2200,"com.vivo.xdr.maxGain":0.95027614}""",
            )
            val full = LiveBridge.probe(jpg, null)
            assertEquals(Flavor.VIVO_LIVE_HDR, full.flavor)
            assertEquals(2200, full.vivo?.version)
            assertNull(full.vivo?.editSource)
            assertNull(full.skip)
            val quick = LiveBridge.scanItem(jpg, null)
            assertEquals(Flavor.VIVO_LIVE_HDR, quick.flavor)
            assertEquals(0.95027614f, quick.maxGain)
            assertNull(quick.skip)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun probeGalleryEditWithVersion2200IsStillSkipped() {
        val dir = java.nio.file.Files.createTempDirectory("lb-v2200-edit").toFile()
        try {
            val jpg = File(dir, "IMG_20260129_224047_edit_34621.jpg")
            sample("plain.jpg").copyTo(jpg)
            appendVivoTail(
                jpg,
                """{"com.vivo.gallery.close.livephoto":"17696976476222e48d3100000000","version":2200}""",
            )
            assertEquals(SkipReason.EDIT_COPY, LiveBridge.probe(jpg, null).skip)
            assertEquals(SkipReason.EDIT_COPY, LiveBridge.scanItem(jpg, null).skip)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun probeStandardUltraHdrMotion() {
        val e = entry("std_hdr_motion")
        val r = LiveBridge.probe(sample("std_hdr_motion.jpg"))
        assertEquals(Flavor.ULTRA_HDR_MOTION, r.flavor)
        assertEquals(SkipReason.ALREADY_STANDARD, r.skip)
        assertEquals(num(e, "primary_end"), r.primaryEnd)
        val container = r.xmp?.container?.associate { it.semantic to it.length } ?: error("no container")
        assertEquals(num(e, "c_gain"), container["GainMap"])
        assertEquals(num(e, "c_motion"), container["MotionPhoto"])
        // 长度链闭合
        assertEquals(r.fileSize, r.primaryEnd + (container["GainMap"] ?: 0) + (container["MotionPhoto"] ?: 0))
        // MPF 偏移与 Container 一致
        assertEquals(2, r.mpf.size)
        assertEquals(r.primaryEnd, r.mpf[0].size)
    }

    @Test
    fun extractVideoToFile() {
        val src = sample("std_hdr_motion_small.jpg")
        val expected = LiveBridge.extractVideo(src)
        assertNotNull(expected)
        val out = File(System.getProperty("java.io.tmpdir"), "lb-extract-${System.nanoTime()}.mp4")
        try {
            assertTrue(LiveBridge.extractVideoTo(src, out))
            assertTrue(out.length() == expected.size.toLong())
            assertTrue(out.readBytes().contentEquals(expected))
        } finally {
            out.delete()
            File(out.absoluteFile.parentFile, out.name + ".part").delete()
        }
    }

    @Test
    fun probeStandardSmallAndHdrOnly() {
        assertEquals(Flavor.ULTRA_HDR_MOTION, LiveBridge.probe(sample("std_hdr_motion_small.jpg")).flavor)
        assertEquals(Flavor.ULTRA_HDR, LiveBridge.probe(sample("std_hdr_only.jpg")).flavor)
    }

    @Test
    fun probePlain() {
        val r = LiveBridge.probe(sample("plain.jpg"))
        assertEquals(Flavor.PLAIN, r.flavor)
        assertNull(r.vivo)
        assertNull(r.xmp)
    }

    // ---------- 增益图合成 ----------

    @Test
    fun gainMapIsDecodableGrayJpeg() {
        val base = RasterImage(64, 48, IntArray(64 * 48) { 0xFF808080.toInt() })
        val mask = RasterImage(64, 48, IntArray(64 * 48) { i -> if (i % 7 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() })
        val g = LiveBridge.synthesizeGainMap(base, mask, 4.5f, HdrParams())
        val img = ImageIO.read(g.jpeg.inputStream())
        assertNotNull(img, "gain map must decode")
        assertEquals(64, img.width)
        assertEquals(48, img.height)
        assertTrue(g.jpeg.size > 100 && g.jpeg.size < 64 * 48 * 2, "gray jpeg size: ${g.jpeg.size}")
        assertEquals(kotlin.math.ln(5.5).toFloat() / kotlin.math.ln(2f), g.spec.gainMapMax, 0.01f)
        assertTrue(g.stats.coverage > 0.1f && g.stats.coverage < 0.2f)
    }

    @Test
    fun gainMapZeroWhenMaxGainZero() {
        val base = RasterImage(32, 32, IntArray(32 * 32) { 0xFFFFFFFF.toInt() })
        val g = LiveBridge.synthesizeGainMap(base, null, 0f, HdrParams())
        val img = ImageIO.read(g.jpeg.inputStream())
        for (y in 0 until img.height) for (x in 0 until img.width) assertEquals(0, img.getRGB(x, y) and 0xFF)
        assertEquals(0f, g.spec.gainMapMax)
    }

    /** 蒙版为 0 的地方不提亮，哪怕主图是纯白（否则白色水印条会被满幅提亮）。 */
    @Test
    fun gainMapFollowsZeroMaskOnWhiteBase() {
        val white = RasterImage(48, 32, IntArray(48 * 32) { 0xFFFFFFFF.toInt() })
        val black = RasterImage(48, 32, IntArray(48 * 32) { 0xFF000000.toInt() })
        // 有蒙版且全 0：增益图全 0
        val masked = LiveBridge.synthesizeGainMap(white, black, 4.5f, HdrParams())
        val img = ImageIO.read(masked.jpeg.inputStream())
        var max = 0
        for (y in 0 until img.height) for (x in 0 until img.width) max = maxOf(max, img.getRGB(x, y) and 0xFF)
        assertEquals(0, max, "mask = 0 must mean no gain")
        assertEquals(0f, masked.stats.coverage)
        assertTrue(masked.stats.usedMask)
        // 同一张纯白主图、没有蒙版：退回亮度启发式，高光拿满增益
        val heuristic = LiveBridge.synthesizeGainMap(white, null, 4.5f, HdrParams())
        val img2 = ImageIO.read(heuristic.jpeg.inputStream())
        assertTrue((img2.getRGB(10, 10) and 0xFF) >= 250, "white base without mask should get full gain")
        assertFalse(heuristic.stats.usedMask)
    }

    // ---------- 转换：vivo → Motion Photo ----------

    @Test
    fun convertLiveToMotionPhoto() {
        val item = scanItem(sample("vivo_live_mask.jpg"), sample("vivo_live_mask.mp4"))
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = LiveBridge.convert(item, out, ConvertOptions(Target.MOTION_PHOTO, verify = VerifyLevel.FULL))
            assertTrue(r.ok, "convert failed: ${r.message} / ${r.checks}")
            val f = r.outputs.single()
            assertTrue(f.name.endsWith("MP.jpg"))
            // 回读：识别为标准 Motion Photo（skip=ALREADY_STANDARD 是对标准格式的正常标注）
            val back = LiveBridge.probe(f)
            assertEquals(Flavor.MOTION_PHOTO, back.flavor)
            assertEquals(SkipReason.ALREADY_STANDARD, back.skip)
            assertEquals(item.video!!.length(), back.xmp?.container?.first { it.semantic == "MotionPhoto" }?.length)
            // 主图像素数据逐字节相同
            val srcLayout = Jpeg.scan(item.file)
            val outLayout = Jpeg.scan(f)
            assertTrue(Io.compareRange(item.file, srcLayout.firstSos, f, outLayout.firstSos, srcLayout.eoiEnd - srcLayout.firstSos))
            // 视频字节与原 MP4 相同
            val videoStart = outLayout.eoiEnd
            assertTrue(Io.compareRange(item.video!!, 0L, f, videoStart, item.video!!.length()))
            // 四关都过
            assertEquals(4, r.checks.size)
            assertTrue(r.checks.all { it.passed }, "${r.checks}")
        } finally {
            Io.deleteRecursively(out)
        }
    }

    // ---------- 转换：vivo → Ultra HDR ----------

    @Test
    fun convertHdrToUltraHdr() {
        val item = scanItem(sample("vivo_hdr_strong.jpg"), null)
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = LiveBridge.convert(item, out, ConvertOptions(Target.ULTRA_HDR, verify = VerifyLevel.FULL), imageIoDecoder())
            assertTrue(r.ok, "convert failed: ${r.message} / ${r.checks}")
            val f = r.outputs.single()
            val back = LiveBridge.probe(f)
            assertEquals(Flavor.ULTRA_HDR, back.flavor)
            assertEquals(2, back.mpf.size)
            assertEquals(back.primaryEnd, back.mpf[0].size)
            // MPF 的 offset 相对 TIFF 头：tiffOffset + offset == 增益图起点（== 主图结束）
            val outLayout = Jpeg.scan(f)
            val mpfInfo = Mpf.parse(f, outLayout)!!
            assertEquals(back.primaryEnd, mpfInfo.tiffOffset + back.mpf[1].offset)
            assertEquals(back.primaryEnd, back.mpf[1].offset + mpfInfo.tiffOffset)
            assertEquals("1.0", back.xmp?.hdrgmVersion)
            assertNotNull(back.xmp?.container?.first { it.semantic == "GainMap" })
            // 增益图能解
            val gm = LiveBridge.extractGainMap(f)
            assertNotNull(gm)
            assertNotNull(ImageIO.read(gm.inputStream()))
            assertTrue(r.checks.all { it.passed }, "${r.checks}")
            assertEquals(4, r.checks.size)
        } finally {
            Io.deleteRecursively(out)
        }
    }

    @Test
    fun convertHdrMotionCombo() {
        val item = scanItem(sample("vivo_live_mask.jpg"), sample("vivo_live_mask.mp4"))
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = LiveBridge.convert(item, out, ConvertOptions(Target.ULTRA_HDR_MOTION, verify = VerifyLevel.FULL), imageIoDecoder())
            assertTrue(r.ok, "convert failed: ${r.message} / ${r.checks}")
            val back = LiveBridge.probe(r.outputs.single())
            assertEquals(Flavor.ULTRA_HDR_MOTION, back.flavor)
            assertEquals(SkipReason.ALREADY_STANDARD, back.skip)
            // 顺序：Primary → GainMap → MotionPhoto，视频到文件尾
            val c = back.xmp!!.container.map { it.semantic }
            assertEquals(listOf("Primary", "GainMap", "MotionPhoto"), c)
            val len = back.xmp!!.container.associate { it.semantic to it.length }
            assertEquals(r.outputs.single().length(), back.primaryEnd + len.getValue("GainMap") + len.getValue("MotionPhoto"))
            assertTrue(r.checks.all { it.passed }, "${r.checks}")
        } finally {
            Io.deleteRecursively(out)
        }
    }

    @Test
    fun convertVivoLiveHdrToVivoPairUltraHdr() {
        val jpgSrc = sample("vivo_live_mask.jpg")
        val mp4Src = sample("vivo_live_mask.mp4")
        val item = scanItem(jpgSrc, mp4Src)
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            assertEquals(Target.VIVO_PAIR_ULTRA_HDR, item.vivoLiveUltraHdrTarget(hasHdr = true))
            val r = LiveBridge.convert(
                item, out, ConvertOptions(Target.VIVO_PAIR_ULTRA_HDR, verify = VerifyLevel.FULL), imageIoDecoder(),
            )
            assertTrue(r.ok, "convert failed: ${r.message} / ${r.checks}")
            assertEquals(2, r.outputs.size)
            val jpg = r.outputs.first { it.extension == "jpg" }
            val mp4 = r.outputs.first { it.extension == "mp4" }
            assertEquals(jpgSrc.nameWithoutExtension + "_HDR_LIVE.jpg", jpg.name)
            assertEquals(mp4Src.nameWithoutExtension + "_HDR_LIVE.mp4", mp4.name)

            // 配对 MP4 原样保留（逐字节），ID 不变
            assertEquals(mp4Src.length(), mp4.length())
            assertTrue(Io.compareRange(mp4Src, 0L, mp4, 0L, mp4Src.length()))
            val mp4Id = Mp4.parse(mp4).livePhotoId
            assertNotNull(mp4Id)

            // JPG：标准 Ultra HDR（Primary + GainMap）+ vivo 实况尾块
            val back = LiveBridge.probe(jpg, mp4)
            assertEquals(Flavor.ULTRA_HDR, back.flavor, "${back.warnings}")
            assertEquals(SkipReason.ALREADY_STANDARD, back.skip)
            assertEquals("1.0", back.xmp?.hdrgmVersion)
            assertEquals(listOf("Primary", "GainMap"), back.xmp?.container?.map { it.semantic })
            assertNotNull(back.xmp?.container?.first { it.semantic == "GainMap" })
            // vivo 尾块里的 ID 与 MP4 一致
            assertEquals(mp4Id, back.vivo?.livePhotoId)

            // 主图像素数据不变；增益图能解码；MPF 偏移指向增益图起点
            val srcLayout = Jpeg.scan(jpgSrc)
            val outLayout = Jpeg.scan(jpg)
            assertTrue(Io.compareRange(jpgSrc, srcLayout.firstSos, jpg, outLayout.firstSos, srcLayout.eoiEnd - srcLayout.firstSos))
            val outMpf = Mpf.parse(jpg, outLayout)!!
            assertEquals(2, back.mpf.size)
            assertEquals(outLayout.eoiEnd, outMpf.tiffOffset + back.mpf[1].offset)
            val gm = LiveBridge.extractGainMap(jpg)
            assertNotNull(gm)
            assertNotNull(ImageIO.read(gm.inputStream()))
            // 增益图之后紧跟 vivo 最简实况尾块：长度链 = 主图 + 增益图 + 尾块
            val tailLen = jpg.length() - outLayout.eoiEnd - back.mpf[1].size
            assertTrue(tailLen > 0)
            assertEquals(mp4Id, VivoTail.parse(jpg, outLayout.eoiEnd)?.cameralbumId)

            assertTrue(r.checks.all { it.passed }, "${r.checks}")
            assertEquals(6, r.checks.size)
        } finally {
            Io.deleteRecursively(out)
        }
    }

    @Test
    fun vivoPairUltraHdrRequiresHdrAndVideo() {
        val noHdr = scanItem(sample("vivo_live_nomask.jpg"), sample("vivo_live_nomask.mp4"))
        assertNull(noHdr.vivoLiveUltraHdrTarget(hasHdr = false))
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = LiveBridge.convert(
                noHdr, out, ConvertOptions(Target.VIVO_PAIR_ULTRA_HDR, verify = VerifyLevel.FAST), imageIoDecoder(),
            )
            assertFalse(r.ok)
            assertEquals(SkipReason.NO_HDR, r.skip)
            assertTrue(out.listFiles().isNullOrEmpty())
            val noVideo = scanItem(sample("vivo_live_mask.jpg"), null)
            assertNull(noVideo.vivoLiveUltraHdrTarget(hasHdr = true))
        } finally {
            Io.deleteRecursively(out)
        }
    }

    @Test
    fun maxGainBelowThresholdIsRejected() {
        val item = scanItem(sample("vivo_live_nomask.jpg"), sample("vivo_live_nomask.mp4"))
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = LiveBridge.convert(item, out, ConvertOptions(Target.ULTRA_HDR), imageIoDecoder())
            assertFalse(r.ok)
            assertEquals(SkipReason.NO_HDR, r.skip)
            assertTrue(out.listFiles().isNullOrEmpty())
        } finally {
            Io.deleteRecursively(out)
        }
    }

    @Test
    fun hdrThresholdParamIsApplied() {
        val item = scanItem(sample("vivo_live_mask.jpg"), sample("vivo_live_mask.mp4"))
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val options = ConvertOptions(
                target = Target.ULTRA_HDR_MOTION,
                hdr = HdrParams(minMaxGain = 1.1f),
                verify = VerifyLevel.FAST,
            )
            val r = LiveBridge.convert(item, out, options, imageIoDecoder())
            assertFalse(r.ok)
            assertEquals(SkipReason.NO_HDR, r.skip)
            assertFalse(HdrModel.hasVisibleHdr(0f, HdrParams(minMaxGain = 0f)), "maxGain=0 永远不算 HDR")
        } finally {
            Io.deleteRecursively(out)
        }
    }

    // ---------- 反向：Motion Photo → vivo 双文件 ----------

    @Test
    fun reverseHdrMotionPhotoToVivoPairKeepsUltraHdr() {
        val src = sample("std_hdr_motion_small.jpg")
        val item = scanItem(src, null)
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val r = LiveBridge.convert(item, out, ConvertOptions(Target.VIVO_PAIR))
            assertTrue(r.ok, r.message)
            assertEquals(2, r.outputs.size)
            val jpg = r.outputs.first { it.extension == "jpg" }
            val mp4 = r.outputs.first { it.extension == "mp4" }
            // JPG：主图 + 原公版 Ultra HDR 增益图 + vivo 实况尾块，仍是符合标准的 Ultra HDR
            val back = LiveBridge.probe(jpg, mp4)
            assertEquals(Flavor.ULTRA_HDR, back.flavor, "${back.warnings}")
            assertEquals(SkipReason.ALREADY_STANDARD, back.skip)
            assertEquals("1.0", back.xmp?.hdrgmVersion)
            assertEquals(
                listOf("Primary", "GainMap"),
                back.xmp?.container?.map { it.semantic },
            )
            assertNotNull(back.vivo?.livePhotoId)
            assertEquals(28, back.vivo!!.livePhotoId!!.length)
            // MPF 的增益图偏移与容器长度一致
            val srcLayout = Jpeg.scan(src)
            val srcXmp = Xmp.parse(src, srcLayout)
            val srcLoc = Probe.locate(srcLayout.eoiEnd, srcXmp, Mpf.parse(src, srcLayout), src.length())
            val outLayout = Jpeg.scan(jpg)
            val outXmp = Xmp.parse(jpg, outLayout)
            val outMpf = Mpf.parse(jpg, outLayout)!!
            val outLoc = Probe.locate(outLayout.eoiEnd, outXmp, outMpf, jpg.length())
            assertTrue(outLoc.gainMapLength == srcLoc.gainMapLength)
            assertEquals(outLoc.gainMapStart, outMpf.tiffOffset + back.mpf[1].offset)
            assertEquals(back.primaryEnd, outLoc.gainMapStart)
            // 原公版增益图逐字节保留
            assertTrue(Io.compareRange(src, srcLoc.gainMapStart, jpg, outLoc.gainMapStart, srcLoc.gainMapLength))
            // 主图像素数据不变
            assertTrue(Io.compareRange(src, srcLayout.firstSos, jpg, outLayout.firstSos, srcLayout.eoiEnd - srcLayout.firstSos))
            // MP4：原视频字节原样在前，后面追加 vivo 的 uuid box
            assertTrue(srcLoc.videoOk)
            assertEquals(srcLoc.videoLength + 168L, mp4.length(), "video + vivo uuid box")
            assertTrue(Io.compareRange(src, srcLoc.videoStart, mp4, 0L, srcLoc.videoLength))
            // uuid box 里的 ID 与 JPG 一致
            assertEquals(back.vivo?.livePhotoId, Mp4.parse(mp4).livePhotoId)
            assertTrue(r.checks.all { it.passed }, "${r.checks}")
        } finally {
            Io.deleteRecursively(out)
        }
    }

    @Test
    fun reversePlainMotionPhotoToVivoPairStillWorks() {
        val live = scanItem(sample("vivo_live_nomask.jpg"), sample("vivo_live_nomask.mp4"))
        val middle = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        val out = File(System.getProperty("java.io.tmpdir"), "lb-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val m = LiveBridge.convert(live, middle, ConvertOptions(Target.MOTION_PHOTO, verify = VerifyLevel.FAST))
            assertTrue(m.ok, m.message)
            val std = LiveBridge.scanItem(m.outputs.single(), null)
            assertEquals(Flavor.MOTION_PHOTO, std.flavor)
            assertEquals(Target.VIVO_PAIR, std.reverseTarget())
            val r = LiveBridge.convert(std, out, ConvertOptions(Target.VIVO_PAIR))
            assertTrue(r.ok, r.message)
            val jpg = r.outputs.first { it.extension == "jpg" }
            val mp4 = r.outputs.first { it.extension == "mp4" }
            val back = LiveBridge.probe(jpg, mp4)
            assertEquals(Flavor.VIVO_LIVE, back.flavor, "${back.warnings}")
            assertNull(back.xmp, "non-HDR reverse output should drop standard XMP")
            assertNotNull(back.vivo?.livePhotoId)
            assertEquals(28, back.vivo!!.livePhotoId!!.length)
            assertEquals(back.vivo?.livePhotoId, Mp4.parse(mp4).livePhotoId)
            assertTrue(r.checks.all { it.passed }, "${r.checks}")
        } finally {
            Io.deleteRecursively(middle)
            Io.deleteRecursively(out)
        }
    }

    // ---------- 扫描 ----------

    /** 两个方向各自的目标：实况看有没有配对视频和 HDR，反向只有带视频的标准格式能转。 */
    @Test
    fun targetsFollowDirection() {
        val live = scanItem(sample("vivo_live_mask.jpg"), sample("vivo_live_mask.mp4"))
        assertEquals(Target.ULTRA_HDR_MOTION, live.forwardTarget(hasHdr = true))
        assertEquals(Target.MOTION_PHOTO, live.forwardTarget(hasHdr = false))
        assertNull(live.reverseTarget())
        assertEquals(Target.VIVO_PAIR_ULTRA_HDR, live.vivoLiveUltraHdrTarget(hasHdr = true))
        assertNull(live.vivoLiveUltraHdrTarget(hasHdr = false))
        // 实况但没给配对视频：只转 HDR
        val noVideo = scanItem(sample("vivo_live_mask.jpg"), null)
        assertEquals(Target.ULTRA_HDR, noVideo.forwardTarget(hasHdr = true))
        assertNull(noVideo.vivoLiveUltraHdrTarget(hasHdr = true))
        val hdr = scanItem(sample("vivo_hdr_strong.jpg"), null)
        assertEquals(Target.ULTRA_HDR, hdr.forwardTarget(hasHdr = true))
        assertNull(hdr.forwardTarget(hasHdr = false))
        assertNull(hdr.vivoLiveUltraHdrTarget(hasHdr = true))
        val std = scanItem(sample("std_hdr_motion_small.jpg"), null)
        assertNull(std.forwardTarget(hasHdr = true))
        assertEquals(Target.VIVO_PAIR, std.reverseTarget())
        // 标准 Ultra HDR（无视频）：HDR 只能单向
        assertNull(scanItem(sample("std_hdr_only.jpg"), null).reverseTarget())
        assertNull(scanItem(sample("plain.jpg"), null).forwardTarget(hasHdr = true))
    }

    /** 轻量扫描（只读头尾）的识别结果必须和完整解析一致：形态、跳过原因、蒙版、maxGain、尺寸、实况 ID。 */
    @Test
    fun quickScanAgreesWithFullProbe() {
        val dir = samples()
        val jpgs = dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".jpg") }!!.sortedBy { it.name }
        assertTrue(jpgs.size >= 10)
        for (jpg in jpgs) {
            val mp4 = File(dir, jpg.nameWithoutExtension + ".mp4").takeIf { it.isFile }
            val full = LiveBridge.probe(jpg, mp4)
            val quick = LiveBridge.scanItem(jpg, mp4)
            val tag = jpg.name
            assertEquals(full.flavor, quick.flavor, "$tag flavor")
            assertEquals(full.skip, quick.skip, "$tag skip")
            assertEquals(full.image.width, quick.width, "$tag width")
            assertEquals(full.image.height, quick.height, "$tag height")
            assertEquals(full.vivo?.livePhotoId, quick.livePhotoId, "$tag livePhotoId")
            assertEquals(full.vivo?.maxGain, quick.maxGain, "$tag maxGain")
            assertEquals(full.vivo?.maskBytes != null, quick.hasMask, "$tag hasMask")
            assertEquals(full.videoInfo?.durationMs, quick.videoDurationMs, "$tag duration")
        }
    }

    @Test
    fun scanPairsByStem() {
        val items = LiveBridge.scan(samples())
        val live = items.first { it.file.name == "vivo_live_mask.jpg" }
        assertNotNull(live.video)
        assertEquals(Flavor.VIVO_LIVE_HDR, live.flavor)
        assertTrue(live.canConvert)
        val edit = items.first { it.file.name == "vivo_edit_copy.jpg" }
        assertEquals(SkipReason.EDIT_COPY, edit.skip)
        // 孤立 MP4 不进结果
        assertTrue(items.none { it.file.extension == "mp4" })
    }

    // ---------- helpers ----------

    /** 在 JPEG 末尾追加 vivo 尾块（只写 JSON，最小的探测路径不需要 cameralbum）。 */
    private fun appendVivoTail(jpg: File, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        FileOutputStream(jpg, true).use { out ->
            out.write("vivo".toByteArray(Charsets.US_ASCII))
            out.write(bytes)
            out.write(
                byteArrayOf(
                    (bytes.size ushr 24).toByte(),
                    (bytes.size ushr 16).toByte(),
                    (bytes.size ushr 8).toByte(),
                    bytes.size.toByte(),
                ),
            )
        }
    }

    private fun scanItem(jpg: File, video: File?): ScanItem {
        val r = LiveBridge.probe(jpg, video)
        return ScanItem(
            jpg, video, r.flavor, r.image.width, r.image.height, jpg.length(), jpg.lastModified(),
            r.vivo?.livePhotoId, r.vivo?.maxGain, r.vivo?.maskBytes != null,
            r.videoInfo?.durationMs, r.videoInfo?.codec, r.videoInfo?.fullRange, r.skip,
        )
    }

    /** 测试用的像素解码器：ImageIO + 子采样，不套 EXIF 旋转。 */
    private fun imageIoDecoder(): PixelDecoder = PixelDecoder { file, maxEdge ->
        val img = ImageIO.read(file) ?: return@PixelDecoder null
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(img.width, img.height))
        val w = maxOf(1, Math.round(img.width * scale))
        val h = maxOf(1, Math.round(img.height * scale))
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        val base = RasterImage(img.width, img.height, px)
        val scaled = if (w == img.width && h == img.height) base else RasterOps.scale(base, w, h)
        scaled
    }
}

/** 极简 JSON 数组解析：拆出每个对象，交给 JsonLite.parseObject（值全部是字符串）。 */
internal object JsonLiteArray {
    fun parse(text: String): List<Map<String, String>> {
        val items = ArrayList<Map<String, String>>()
        var i = text.indexOf('[')
        if (i < 0) return items
        i++
        while (i < text.length) {
            while (i < text.length && text[i] != '{' && text[i] != ']') i++
            if (i >= text.length || text[i] == ']') break
            val start = i
            var depth = 0
            var inStr = false
            var esc = false
            while (i < text.length) {
                val c = text[i]
                if (inStr) {
                    if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                } else when (c) {
                    '"' -> inStr = true
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) { i++; break } }
                }
                i++
            }
            items.add(JsonLite.parseObject(text.substring(start, i)))
        }
        return items
    }
}
