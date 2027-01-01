package com.example

import com.example.core.AppDownloadManager
import com.example.core.PendingDownloadPrompt
import com.example.core.WebViewPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BlobDataDownloadTest {

    @Test
    fun `allows https blob and data download urls while keeping network allowlist strictly https`() {
        assertTrue(AppDownloadManager.isBlobDownloadUrl("blob:https://chatgpt.com/550e8400-e29b-41d4-a716-446655440000"))
        assertFalse(AppDownloadManager.isBlobDownloadUrl("blob:http://example.com/550e8400"))
        assertFalse(AppDownloadManager.isBlobDownloadUrl("blob:null/550e8400"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("blob:https://chatgpt.com/550e8400"))

        assertTrue(AppDownloadManager.isDataDownloadUrl("data:text/markdown;base64,IyBIZWxsbw=="))
        assertTrue(AppDownloadManager.isDataDownloadUrl("data:text/plain;charset=utf-8,hello%20world"))
        assertFalse(AppDownloadManager.isDataDownloadUrl("data:invalid"))
        assertFalse(AppDownloadManager.isAllowedDownloadUrl("data:text/plain;base64,aGVsbG8="))

        assertTrue(AppDownloadManager.isSupportedDownloadUrl("https://example.com/file.zip"))
        assertTrue(AppDownloadManager.isSupportedDownloadUrl("blob:https://chatgpt.com/abc-123"))
        assertTrue(AppDownloadManager.isSupportedDownloadUrl("data:text/plain,abc"))
        assertFalse(AppDownloadManager.isSupportedDownloadUrl("http://example.com/file.zip"))
        assertFalse(AppDownloadManager.isSupportedDownloadUrl("file:///etc/passwd"))
        assertFalse(AppDownloadManager.isSupportedDownloadUrl("javascript:alert(1)"))
    }

    @Test
    fun `parses base64 and percent-encoded data download urls safely`() {
        val mdBase64 = "data:text/markdown;base64,IyBTa2lsbCB2MS4yCg=="
        val parsedMd = AppDownloadManager.parseDataDownloadUrl(mdBase64)
        assertNotNull(parsedMd)
        assertEquals("text/markdown", parsedMd?.mimeType)
        assertEquals("# Skill v1.2\n", parsedMd?.bytes?.toString(Charsets.UTF_8))

        val plainText = "data:text/plain;charset=utf-8,Halo%20Raswave%21"
        val parsedPlain = AppDownloadManager.parseDataDownloadUrl(plainText)
        assertNotNull(parsedPlain)
        assertEquals("text/plain", parsedPlain?.mimeType)
        assertEquals("Halo Raswave!", parsedPlain?.bytes?.toString(Charsets.UTF_8))

        assertNull(AppDownloadManager.parseDataDownloadUrl("data:text/plain;base64,!!!invalid!!!"))
        assertNull(AppDownloadManager.parseDataDownloadUrl("data:text/plain;base64,aGVsbG8=", maxBytes = 2L))
    }

    @Test
    fun `guesses clean filenames and markdown mime types for blob and data downloads`() {
        val blobUrl = "blob:https://chatgpt.com/550e8400-e29b-41d4-a716-446655440000"
        val fromHook = AppDownloadManager.guessFileName(
            url = blobUrl,
            contentDisposition = """attachment; filename="skill-v1.2.md"""",
            mimeType = "text/markdown"
        )
        assertEquals("skill-v1.2.md", fromHook)

        val withoutDisposition = AppDownloadManager.guessFileName(
            url = blobUrl,
            contentDisposition = null,
            mimeType = "text/markdown"
        )
        assertFalse(withoutDisposition.contains("550e8400"))
        assertTrue(withoutDisposition.endsWith(".md"))

        val dataName = AppDownloadManager.guessFileName(
            url = "data:text/csv;charset=utf-8,a,b",
            contentDisposition = null,
            mimeType = null
        )
        assertTrue(dataName.endsWith(".csv"))

        assertEquals("text/markdown", AppDownloadManager.resolveMimeForFileName("skill-v1.2.md", "application/octet-stream"))
        assertEquals(
            "data:text/markdown;inline",
            AppDownloadManager.sanitizeInlineDisplayUrl("data:text/markdown;base64,QUJD", "text/markdown")
        )
        assertEquals(
            "data:text/markdown;base64,QUJD".take(0) + blobUrl,
            AppDownloadManager.sanitizeInlineDisplayUrl(blobUrl, "text/markdown")
        )
    }

    @Test
    fun `passive blob download hook caches blobs safely without blocking site handlers`() {
        val js = WebViewPool.BLOB_DOWNLOAD_HOOK_JS
        assertTrue(js.contains("__rwBlobBridge"))
        assertTrue(js.contains("recordDownloadName"))
        assertTrue(js.contains("a[download]"))
        assertTrue(js.contains("HTMLAnchorElement.prototype.click"))
        assertTrue(js.contains("HTMLAnchorElement.prototype.dispatchEvent"))
        assertTrue(js.contains("createObjectURL"))
        assertTrue(js.contains("revokeObjectURL"))
        assertTrue(js.contains("__rwGetCapturedBlob"))
        assertTrue(js.contains("__rwReleaseBlob"))
        assertFalse(js.contains("preventDefault"))
        assertNull(PendingDownloadPrompt("blob:https://chatgpt.com/1", "skill-v1.2.md", null, "text/markdown", 10L).stagedFilePath)
    }

    @Test
    fun `blob fetch script streams cached blob first and reports detailed fallback errors`() {
        val blobUrl = "blob:https://chatgpt.com/550e8400-e29b-41d4-a716-446655440000"
        val script = WebViewPool.buildBlobFetchScript(blobUrl, "tok-1", AppDownloadManager.MAX_BLOB_DOWNLOAD_BYTES)
        assertTrue(script.contains("findCapturedBlob"))
        assertTrue(script.contains("win.frames"))
        assertTrue(script.contains("releaseCapturedBlob"))
        assertTrue(script.contains("FileReader"))
        assertTrue(script.contains("readAsDataURL"))
        assertTrue(script.contains("Blob revoked or blocked"))
        assertTrue(script.contains("var done = false;"))
        // Ensure direct cached blob lookup runs before fetch/XHR fallback.
        assertTrue(script.indexOf("findCapturedBlob(window, url, 0)") < script.indexOf("fetch(url)"))
        assertFalse(script.contains("\"XHR error\""))
    }
}

