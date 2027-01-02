package com.h4ru.magpie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommunityTest {
    private val id = "UgkxPRAHGc7miNv4kCa9GpkiIfAG9EDDBCxV"
    private fun image(n: Int) = """"image":{"thumbnails":[{"url":"https://yt3.ggpht.com/p$n=s288-c-fcrop64=1,00002000ffffdfff-nd-v1","width":288},{"url":"https://yt3.ggpht.com/p$n=s1200-c-fcrop64=1,00002000ffffdfff-rw-nd-v1","width":1200}]}"""
    private fun post(id: String, media: String) = """{"backstagePostRenderer":{"postId":"$id","authorText":{"runs":[{"text":"까치"}]},"authorThumbnail":{"thumbnails":[{"url":"//yt3.ggpht.com/me=s32"}]},"contentText":{"runs":[{"text":"첫 줄\n둘째 "},{"text":"#줄"}]}$media}}"""
    private fun page(vararg posts: String) = """<script>var ytInitialData = {"contents":[${posts.joinToString(",")}]};</script><script>var other = {"a":1};</script>"""
    private fun read(media: String) = Community.read(page(post("UgkxOTHER0000", ""","backstageAttachment":{"backstageImageRenderer":{${image(9)}}}"""), post(id, media)), id)!!

    @Test fun links() {
        for (u in listOf("https://youtube.com/post/$id?surface=shorts&data=AfvN&si=ish4", "https://www.youtube.com/post/$id", "https://m.youtube.com/post/$id/", "https://www.youtube.com/channel/UCabc/community?lb=$id", "https://www.youtube.com/@a.b/posts?x=1&lb=$id&y=2")) {
            assertEquals(u, id, Community.id(u)); assertEquals("youtube:$id", Links.key(u)); assertEquals(true, Posts.isHere(u)); assertEquals(false, Links.isList(u))
        }
        for (u in listOf("https://www.youtube.com/@a/posts", "https://www.youtube.com/watch?v=jNQXAC9IVRw", "https://a.com/post/$id")) assertNull(u, Community.id(u))
        for (n in listOf("Youtube_${id}_photo2.jpg", "Youtube_${id}_00001.mp4")) assertEquals("https://www.youtube.com/post/$id", postOf(n))
    }

    @Test fun pictures() {
        val one = read(""","backstageAttachment":{"backstageImageRenderer":{${image(1)}}}""")
        assertEquals(listOf("https://yt3.ggpht.com/p1=s0"), one.photos)
        assertEquals(Info("Youtube", id, "첫 줄", "까치", "", "첫 줄\n둘째 #줄", "https://www.youtube.com/post/$id"), one.info)
        val both = listOf("https://yt3.ggpht.com/p1=s0", "https://yt3.ggpht.com/p2=s0")
        assertEquals(both, read(""","backstageAttachment":{"postMultiImageRenderer":{"images":[{"backstageImageRenderer":{${image(1)}}},{"backstageImageRenderer":{${image(2)}}}]}}""").photos)
        assertEquals(both, read(""","backstageAttachment":{"pollRenderer":{"choices":[{${image(1)}},{${image(2)}}]}}""").photos)
    }

    @Test fun others() {
        val film = read(""","backstageAttachment":{"videoRenderer":{"videoId":"sdqmf-ZuWJ4","thumbnail":{"thumbnails":[]},"owner":{${image(3)}}}}""")
        assertEquals(listOf("https://www.youtube.com/watch?v=sdqmf-ZuWJ4") to emptyList<String>(), film.videos to film.photos)
        assertEquals(0, read("").let { it.photos.size + it.videos.size })
        val shared = """{"sharedPostRenderer":{"postId":"$id","originalPost":${post("UgkxFIRST00000", ""","backstageAttachment":{"backstageImageRenderer":{${image(4)}}}""")}}}"""
        assertEquals(listOf("https://yt3.ggpht.com/p4=s0"), Community.read(page(shared), id)!!.photos)
        assertNull(Community.read(page(), id)); assertNull(Community.read("<html></html>", id)); assertNull(Community.read("ytInitialData = {broken", id))
    }

    @Test fun allPostsOfAChannel() {
        for (u in listOf("https://www.youtube.com/@NASA/posts", "https://youtube.com/@NASA/community/", "https://m.youtube.com/channel/UCabc/posts?x=1")) assertEquals(u, true to true, Links.isList(u) to Community.isTab(u))
        assertEquals("https://www.youtube.com/@NASA/posts", Community.tab("https://www.youtube.com/@NASA/videos?a=1"))
        assertNull(Community.tab("https://www.youtube.com/post/$id")); assertNull(Community.tab("https://www.youtube.com/watch?v=jNQXAC9IVRw"))
        fun thread(id: String, media: String) = """{"backstagePostThreadRenderer":{"post":${post(id, media)}}}"""
        fun next(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""
        val all = linkedMapOf<String, Listing.Entry>()
        val o = org.json.JSONObject("""{"a":[${thread("UgkxAAAAAAAAAA", ""","backstageAttachment":{"backstageImageRenderer":{${image(1)}}}""")},${thread("UgkxWORDSONLY0", "")},${thread("UgkxBBBBBBBBBB", ""","backstageAttachment":{"videoRenderer":{"videoId":"sdqmf-ZuWJ4"}}""")},${next("right")}],"header":[${next("wrong")}]}""")
        assertEquals("right", Community.page(o, all))
        assertEquals(listOf("https://www.youtube.com/post/UgkxAAAAAAAAAA" to "[사진] 첫 줄", "https://www.youtube.com/post/UgkxBBBBBBBBBB" to "[영상] 첫 줄"), all.values.map { it.url to it.title })
        // Pages of nothing but words are read over, but not for ever.
        fun answer(post: String, token: String?) = """{"a":[${listOfNotNull(post, token?.let(::next)).joinToString(",")}]}"""
        var n = 0
        Community.follow("1", all, 300) { n++; if (it == "3") answer(thread("UgkxCCCCCCCCCC", ""","backstageAttachment":{"backstageImageRenderer":{${image(2)}}}"""), null) else answer(thread("UgkxWORDS0000$it", ""), "${it.toInt() + 1}") }
        assertEquals(3 to 3, n to all.size)
        n = 0
        Community.follow("1", all, 300) { n++; answer(thread("UgkxWORDS0000$it", ""), "${it.toInt() + 1}") }
        assertEquals(10, n)
    }
}
