package com.bulkcompress.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ArchivePathTest {
    @Test fun acceptsNormalRelativePaths() {
        assertEquals("folder/file.bin", safeArchivePath("folder/file.bin"))
    }

    @Test fun normalizesWindowsSeparators() {
        assertEquals("folder/file.bin", safeArchivePath("folder\\file.bin"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsParentTraversal() { safeArchivePath("../outside.txt") }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAbsolutePaths() { safeArchivePath("/root/secret.txt") }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDrivePaths() { safeArchivePath("C:/root/secret.txt") }
}


class ContainerSignatureTest {
    @Test fun recognizesZipLocalHeader() {
        assertEquals(true, isZipContainerSignature(byteArrayOf(0x50, 0x4b, 0x03, 0x04)))
    }
    @Test fun recognizesEmptyZipEndRecord() {
        assertEquals(true, isZipContainerSignature(byteArrayOf(0x50, 0x4b, 0x05, 0x06)))
    }
    @Test fun rejectsNonZipXclPayload() {
        assertEquals(false, isZipContainerSignature("XCL!".toByteArray()))
    }
    @Test fun rejectsShortHeader() {
        assertEquals(false, isZipContainerSignature(byteArrayOf(0x50, 0x4b, 0x03)))
    }
}
