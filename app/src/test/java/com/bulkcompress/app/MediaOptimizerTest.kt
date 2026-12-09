package com.bulkcompress.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MediaOptimizerTest {
    @Test fun stripsJpegExifButKeepsImageScanBytes() {
        val src = File.createTempFile("jpeg-in", ".jpg")
        val dst = File.createTempFile("jpeg-out", ".jpg")
        try {
            val bytes = byteArrayOf(
                0xff.toByte(), 0xd8.toByte(),
                0xff.toByte(), 0xe1.toByte(), 0, 6, 1, 2, 3, 4,
                0xff.toByte(), 0xda.toByte(), 0, 2, 9, 8, 7, 6
            )
            src.writeBytes(bytes)
            assertTrue(MediaOptimizer.optimize(src, dst, "jpg"))
            assertArrayEquals(byteArrayOf(0xff.toByte(),0xd8.toByte(),0xff.toByte(),0xda.toByte(),0,2,9,8,7,6), dst.readBytes())
        } finally { src.delete(); dst.delete() }
    }

    @Test fun removesExifButPreservesJpegIccProfileSegment() {
        val src = File.createTempFile("jpeg-icc-in", ".jpg")
        val dst = File.createTempFile("jpeg-icc-out", ".jpg")
        try {
            val bytes = byteArrayOf(
                0xff.toByte(), 0xd8.toByte(),
                0xff.toByte(), 0xe1.toByte(), 0, 6, 1, 2, 3, 4,
                0xff.toByte(), 0xe2.toByte(), 0, 6, 5, 6, 7, 8,
                0xff.toByte(), 0xda.toByte(), 0, 2, 9, 8, 7, 6
            )
            src.writeBytes(bytes)
            assertTrue(MediaOptimizer.optimize(src, dst, "jpg"))
            val output = dst.readBytes()
            assertFalse(output.toList().windowed(2).any { it == listOf(0xff.toByte(), 0xe1.toByte()) })
            assertTrue(output.toList().windowed(2).any { it == listOf(0xff.toByte(), 0xe2.toByte()) })
            assertTrue(output.takeLast(6).toByteArray().contentEquals(byteArrayOf(0, 2, 9, 8, 7, 6)))
        } finally { src.delete(); dst.delete() }
    }

    @Test fun stripsMp3Id3TagsWithoutChangingMpegFrameBytes() {
        val src = File.createTempFile("mp3-in", ".mp3")
        val dst = File.createTempFile("mp3-out", ".mp3")
        try {
            val frame = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x90.toByte(), 0x64)
            src.writeBytes(byteArrayOf('I'.code.toByte(),'D'.code.toByte(),'3'.code.toByte(),4,0,0,0,0,0,4) + byteArrayOf(1,2,3,4) + frame + ByteArray(128).also { it[0]='T'.code.toByte(); it[1]='A'.code.toByte(); it[2]='G'.code.toByte() })
            assertTrue(MediaOptimizer.optimize(src, dst, "mp3"))
            assertArrayEquals(frame, dst.readBytes())
        } finally { src.delete(); dst.delete() }
    }
}
