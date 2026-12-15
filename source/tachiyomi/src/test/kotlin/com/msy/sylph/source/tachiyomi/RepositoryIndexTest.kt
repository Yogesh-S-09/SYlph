package com.msy.sylph.source.tachiyomi

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryIndexTest {
    @Test
    fun repositoryAddresses() {
        assertEquals("https://x.example/repo/", TachiyomiExtensions.normalize("https://x.example/repo/index.min.json"))
        assertEquals("https://x.example/repo/", TachiyomiExtensions.normalize("x.example/repo"))
        assertEquals("https://x.example/repo/", TachiyomiExtensions.normalize("https://x.example/repo/repo.json"))
    }

    @Test
    fun libraryVersions() {
        assertEquals(1.6, LibraryVersion.of("1.6.7")!!, 0.0)
        assertTrue(1.4 in LibraryVersion.SUPPORTED && 1.6 in LibraryVersion.SUPPORTED)
        assertFalse(1.3 in LibraryVersion.SUPPORTED)
        assertNull(LibraryVersion.of("x"))
    }

    @Test
    fun olderIndex() {
        val array = JSONArray(
            """[{"name":"Tachiyomi: Demo","pkg":"eu.kanade.tachiyomi.extension.en.demo","apk":"demo-v1.4.3.apk","lang":"en","code":3,"version":"1.4.3","nsfw":1,
               "sources":[{"name":"Demo","lang":"en","id":"1"}]},
               {"name":"Old","pkg":"eu.kanade.tachiyomi.extension.en.old","apk":"old-v1.2.1.apk","lang":"en","code":1,"version":"1.2.1","nsfw":0},
               {"name":"Bad","pkg":"../evil","apk":"x.apk","version":"1.4.1"}]""",
        )
        val list = RepositoryIndex.parse(array, "https://r.example/")
        assertEquals(listOf("Demo"), list.map { it.name })
        assertEquals("https://r.example/apk/demo-v1.4.3.apk", list[0].apkUrl)
        assertTrue(list[0].nsfw)
    }

    @Test
    fun currentIndex() {
        val o = JSONObject(
            """{"name":"Repo","signingKey":"abc123","extensionList":{"extensions":[
                {"name":"MangaDex","packageName":"eu.kanade.tachiyomi.extension.all.mangadex",
                 "resources":{"apkUrl":"https://cdn.example/mangadex-v1.6.7.apk","iconUrl":"https://cdn.example/icon.png"},
                 "extensionLib":"1.6","versionCode":"106007","versionName":"1.6.7","contentWarning":"CONTENT_WARNING_MIXED",
                 "sources":[{"id":"1","name":"MangaDex","language":"en"},{"id":"2","name":"MangaDex","language":"fr"}]},
                {"name":"Adult","packageName":"eu.kanade.tachiyomi.extension.en.adult",
                 "resources":{"apkUrl":"http://insecure.example/a.apk"},"versionCode":"1","versionName":"1.6.1","contentWarning":"CONTENT_WARNING_NSFW",
                 "sources":[{"id":"3","name":"Adult","language":"en"}]}]}}""",
        )
        val repo = RepositoryIndex.parseV2(o, "https://r.example/")
        assertEquals("abc123", repo.signingKey)
        // Only https downloads are taken.
        assertEquals(listOf("MangaDex"), repo.extensions.map { it.name })
        val e = repo.extensions[0]
        assertEquals(106007L, e.code)
        assertEquals("all", e.lang)
        assertFalse(e.nsfw)
        // Kept and read back the same.
        assertEquals(repo.extensions, RepositoryIndex.fromJson(RepositoryIndex.toJson(repo.extensions), "https://r.example/"))
    }
}
