package app.calm.notes.data

import app.calm.notes.core.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Link cards are read from the page's Open Graph tags, else its <title>. */
class BookmarksTest {
    @Test
    fun openGraphTagsWin() {
        val html = """<html><head><title>Plain</title>
            <meta property="og:title" content="Roses &amp; more">
            <meta name="description" content="How to grow them">
            <meta property="og:image" content="https://example.com/r.jpg"></head></html>"""
        val b = Bookmarks.parse("https://www.example.com/roses", html)
        assertEquals("Roses & more", b.str("title"))
        assertEquals("How to grow them", b.str("description"))
        assertEquals("https://example.com/r.jpg", b.str("image_url"))
        assertEquals("example.com", b.str("site"))
    }

    @Test
    fun titleTagIsTheFallback() {
        val b = Bookmarks.parse("https://example.com", "<title> Hello </title>")
        assertEquals("Hello", b.str("title"))
        assertNull(b.str("description"))
    }
}
