package me.rerere.rikkahub.data.themestore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeCatalogParserTest {
    private val finasu = ThemeSource(
        id = "finasu",
        name = "FinaSU",
        urls = listOf("https://folk.mysqil.com/api/themes"),
        kind = ThemeSourceKind.FINASU,
        builtIn = true,
    )

    private val sukisu = ThemeSource(
        id = "sukisu_nova",
        name = "SukiSU Nova",
        urls = listOf("https://themes.oddnexus.top/catalog.json"),
        kind = ThemeSourceKind.SUKISU,
        builtIn = true,
    )

    @Test
    fun `finasu array`() {
        val body = """
            [{"id":374,"name":"Night Sky","author":"Matsuzaka Yuki","version":"1.0",
              "description":"night","type":"phone",
              "download_url":"https://example.com/a.fpt",
              "download_mirrors":["https://example.com/b.fpt"],
              "download_sha256":"abc","preview_url":"https://example.com/p.webp",
              "source":"github"}]
        """.trimIndent()

        val list = ThemeCatalogParser.parse(finasu, body)

        assertEquals(1, list.size)
        val theme = list.first()
        assertEquals("finasu:374", theme.key)
        assertEquals("Night Sky", theme.name)
        assertEquals("https://example.com/a.fpt", theme.downloadUrl)
        assertEquals(listOf("https://example.com/b.fpt"), theme.downloadMirrors)
        assertEquals("abc", theme.sha256)
        assertEquals("phone", theme.type)
        assertFalse(theme.isNsfw)
    }

    @Test
    fun `nsfw tag filtered out of view`() {
        val body = """[{"id":1,"name":"X","download_url":"https://e/x.fpt","tags":["NSFW","dark"]}]"""
        assertTrue(ThemeCatalogParser.parse(finasu, body).first().isNsfw)
    }

    @Test
    fun `sukisu object`() {
        val body = """{"schema":1,"maintenance":false,"themes":[{"id":"t1","name":"T1",
            "downloadUrl":"https://e/t1.sukisu","sha256":"d","size":12}]}"""
        val list = ThemeCatalogParser.parse(sukisu, body)
        assertEquals(1, list.size)
        assertEquals("sukisu_nova:t1", list.first().key)
        assertEquals(12L, list.first().sizeBytes)
    }

    @Test(expected = ThemeCatalogParser.CatalogException::class)
    fun `maintenance refused`() {
        ThemeCatalogParser.parse(sukisu, """{"schema":1,"maintenance":true,"themes":[]}""")
    }

    @Test(expected = ThemeCatalogParser.CatalogException::class)
    fun `empty array refused`() {
        ThemeCatalogParser.parse(finasu, "[]")
    }

    @Test(expected = ThemeCatalogParser.CatalogException::class)
    fun `garbage refused`() {
        ThemeCatalogParser.parse(finasu, "<html>oops</html>")
    }
}
