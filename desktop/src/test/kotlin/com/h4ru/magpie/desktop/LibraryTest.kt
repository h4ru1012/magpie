package com.h4ru.magpie.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.scene.ComposeScenePointer
import com.h4ru.magpie.Convert
import com.h4ru.magpie.Kind
import com.h4ru.magpie.Want
import com.h4ru.magpie.ui.Account
import com.h4ru.magpie.ui.Action
import com.h4ru.magpie.ui.Logins
import com.h4ru.magpie.ui.Got
import com.h4ru.magpie.ui.Host
import com.h4ru.magpie.ui.Item
import com.h4ru.magpie.ui.Kept
import com.h4ru.magpie.ui.Library
import com.h4ru.magpie.ui.Listener
import com.h4ru.magpie.ui.MagpieTheme
import com.h4ru.magpie.ui.Sort
import com.h4ru.magpie.ui.Making
import com.h4ru.magpie.ui.UpdateBanner
import com.h4ru.magpie.ui.Viewer
import com.h4ru.magpie.ui.Shell
import com.h4ru.magpie.ui.convert
import com.h4ru.magpie.ui.itemActions
import com.h4ru.magpie.ui.odd
import com.h4ru.magpie.ui.toJpeg
import com.h4ru.magpie.ui.removeCopies
import com.h4ru.magpie.ui.backup
import com.h4ru.magpie.ui.restoreBackup
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list that both apps share, on a system that has nothing. */
class LibraryTest {
    private open class Fake : Host {
        val kept = mutableMapOf<String, Kept>()
        val asked = AtomicInteger()
        override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        override fun get(key: String): String? = null
        override fun put(key: String, value: String) {}
        override fun readHistory(): String? = null
        override fun writeHistory(text: String) {}
        override suspend fun download(item: Item, listener: Listener) = Got(listOf(file(item.url)), false)
        override suspend fun ask(url: String, options: List<String>): String { asked.incrementAndGet(); delay(50); return """{"title":"t","entries":[{"_type":"url","url":"https://a.com/1"}]}""" }
        override suspend fun askGallery(url: String, options: List<String>) = ""
        override suspend fun ffmpeg(args: List<String>, line: (String) -> Unit) = 0 to ""
        // Its own: whoever asks for it deletes it with all that is in it.
        override fun workDir(): File = Files.createTempDirectory("magpie-test").toFile()
        override suspend fun <T> withPath(file: Kept, block: suspend (String) -> T): T = block(file.at)
        override suspend fun keep(item: Item, file: File, name: String) = file(name)
        override fun look(at: String) = kept.getValue(at)
        override fun exists(file: Kept) = true
        override suspend fun hash(file: Kept): String? = null
        override fun delete(file: Kept) = true
        override fun say(text: String) {}
        override fun open(file: Kept) {}
        override fun browse(url: String) {}
        override fun copy(text: String) {}
        override fun paste(): String? = null
        override fun export(name: String) {}
        override fun import() {}
        override suspend fun picture(file: Kept, size: Int): ImageBitmap? = null
        override suspend fun picture(file: File, size: Int): ImageBitmap? = null
        @Composable override fun Player(file: Kept, modifier: Modifier, play: com.h4ru.magpie.ui.Playback) {}
        override fun actions(items: List<Item>) = emptyList<Action>()
        fun file(name: String) = Kept(name, name, Kind.VIDEO, 1).also { kept[name] = it }
    }

    private fun wait(what: () -> Boolean) { for (i in 1..500) { if (what()) return; Thread.sleep(10) }; error("did not happen") }

    @Test fun questionsAboutOldLinksWaitForEachOther() {
        val lib = Library(Fake())
        lib.add(listOf("https://a.com/1", "https://a.com/2"), Want())
        wait { lib.items.all { !it.running } }
        lib.take(listOf("https://a.com/1"), Want())
        lib.take(listOf("https://a.com/2"), Want())
        lib.take(listOf("https://a.com/2"), Want())
        assertEquals(listOf("https://a.com/1"), lib.again?.first); lib.answered()
        assertEquals(listOf("https://a.com/2"), lib.again?.first); lib.answered()
        assertNull(lib.again)
    }

    @Test fun whatIsHereCanBeDownloadedAgain() {
        var fails = false
        val lib = Library(object : Fake() {
            override suspend fun download(item: Item, listener: Listener): Got { if (fails) throw com.h4ru.magpie.DownloadException("비공개입니다"); return super.download(item, listener) }
        })
        fun button(item: Item, there: Boolean = item.files.isNotEmpty()) = itemActions(lib, Shell(), item, there).singleOrNull { it.label == "다시 다운로드" }
        val want = Want(height = 360, hidden = true)
        lib.add(listOf("https://a.com/1"), want)
        val old = lib.items.single()
        wait { !old.running }
        fails = true
        button(old)!!.run()
        wait { lib.items.size == 2 && lib.items.none { it.running } }
        val new = lib.items.first()
        assertEquals("비공개입니다" to want, new.error to new.want)
        assertEquals(null to 1, old.error to old.files.size) // it does not lose what it has
        assertNull(button(new)) // this one has "다시 시도"
        // Without its file the item itself is downloaded.
        fails = false
        button(old, there = false)!!.run()
        wait { !old.running }
        assertEquals(2, lib.items.size)
        // A file without a link cannot be.
        assertNull(button(Item("file:a", want).apply { files = listOf(Kept("a", "a.mp4", Kind.VIDEO, 1)) }))
    }

    @Test fun whatWasMadeDuringADownloadStays() {
        val go = CompletableDeferred<Unit>()
        val host = object : Fake() { override suspend fun download(item: Item, listener: Listener): Got { go.await(); return super.download(item, listener) } }
        val lib = Library(host)
        lib.add(listOf("https://a.com/1"), Want())
        val item = lib.items.single()
        lib.change(item) { files = files + host.file("gif").copy(made = true) }
        go.complete(Unit)
        wait { !item.running }
        assertEquals(listOf("https://a.com/1", "gif"), item.files.map { it.name })
    }

    @Test fun aBackupIsNotTiedToOtherFiles() {
        val old = Fake()
        val from = Library(old)
        from.add(listOf("https://a.com/1", "https://a.com/2"), Want())
        wait { from.items.all { !it.running } }
        val new = Fake()
        new.kept["https://a.com/1"] = Kept("https://a.com/1", "another.mp4", Kind.VIDEO, 1)
        new.file("https://a.com/2")
        val to = Library(new)
        assertEquals(2, to.restoreBackup(from.backup()))
        assertEquals(listOf(0, 1), to.items.sortedBy { it.url }.map { it.files.size })
    }

    @Test fun twoLooksAskOnce() = runBlocking {
        val host = Fake()
        val lib = Library(host)
        lib.subs.read("""[{"url":"https://a.com/list","seen":["-"]}]""")
        listOf(async { lib.subs.look() }, async { lib.subs.look() }).awaitAll()
        assertEquals(1, host.asked.get())
    }

    @Test fun theListCanBeReadWhileItChanges() {
        val lib = Library(Fake())
        lib.addSaved((1..500).map { Item("https://a.com/$it", Want()) })
        var wrong: Throwable? = null
        val reader = thread { try { repeat(2000) { lib.items.none { it.url == "x" } } } catch (e: Throwable) { wrong = e } }
        while (reader.isAlive) { val i = Item("https://b.com", Want()); lib.addSaved(listOf(i)); lib.remove(i) }
        assertNull(wrong)
        assertTrue(lib.items.size == 500)
    }

    /** Updating ends the app, so its button is dead while anything is being made. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun noUpdateWhileConverting() {
        val go = CompletableDeferred<Unit>()
        val host = object : Fake() { override suspend fun ffmpeg(args: List<String>, line: (String) -> Unit): Pair<Int, String> { go.await(); return 1 to "" } }
        val lib = Library(host)
        lib.add(listOf("https://a.com/1"), Want())
        val item = lib.items.single()
        wait { !item.running }
        var clicks = 0
        val scene = ImageComposeScene(400, 80) { MagpieTheme(false) { UpdateBanner("new", "update", lib.idle) { clicks++ } } }
        var now = 0L
        fun click() {
            Snapshot.sendApplyNotifications()
            repeat(3) { now += 16_000_000L; scene.render(now) }
            for (e in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) scene.sendPointerEvent(e, Offset(350f, 40f), timeMillis = now / 1_000_000, button = PointerButton.Primary)
        }
        click(); assertEquals(1, clicks)
        lib.convert(item, item.files.single(), Making(Convert.To.GIF, 0, 3, 0, 320))
        click(); assertEquals(1, clicks)
        go.complete(Unit)
        wait { item.making == null }
        click(); assertEquals(2, clicks)
        scene.close()
    }

    @Test fun anAccountAmongLinksIsAskedAbout() {
        val lib = Library(Fake())
        assertTrue(lib.offer("https://a.com/1\nhttps://x.com/NASA\nhttps://www.youtube.com/@NASA"))
        assertEquals(listOf("https://a.com/1"), lib.items.map { it.url })
        assertEquals(listOf("https://x.com/NASA"), lib.asking); lib.asked()
        assertEquals(listOf("https://www.youtube.com/@NASA"), lib.asking)
    }

    @Test fun aSharedFileStaysUntilTheLastItemGoes() {
        val gone = mutableListOf<String>()
        val host = object : Fake() { override fun delete(file: Kept): Boolean { gone += file.at; return true } }
        val lib = Library(host)
        val (a, b) = listOf("1", "2").map { Item("https://a.com/$it", Want()).apply { files = listOf(host.file("same")) } }
        lib.addSaved(listOf(a, b))
        lib.removeWithFiles(listOf(a)); wait { lib.items == listOf(b) }; assertTrue(gone.isEmpty())
        lib.removeWithFiles(listOf(b)); wait { lib.items.isEmpty() }; assertEquals(listOf("same"), gone)
    }

    @Test fun secretFilesStayInTheList() {
        val host = object : Fake() { override fun secret(file: Kept) = file.at == "secret" }
        val lib = Library(host)
        lib.addSaved(listOf("secret", "open").map { Item("https://a.com/$it", Want()).apply { files = listOf(host.file(it)) } })
        lib.clear()
        assertEquals(listOf("https://a.com/secret"), lib.items.map { it.url })
    }

    @Test fun whatASubscriptionWasGettingGoesOnTheNextTime() {
        var text = ""
        val host = object : Fake() {
            override fun writeHistory(t: String) { text = t }
            override suspend fun download(item: Item, listener: Listener): Got { CompletableDeferred<Unit>().await(); error("") }
        }
        val lib = Library(host)
        lib.add(listOf("https://a.com/1"), Want(), auto = true)
        lib.add(listOf("https://a.com/2"), Want())
        Thread.sleep(100)
        lib.close()
        wait { lib.items.none { it.running } }
        val next = Library(object : Fake() { override fun readHistory() = text })
        next.restore(); next.resume()
        wait { next.items.none { it.running } }
        assertEquals(listOf(null, "받는 중에 앱이 꺼졌습니다. 다시 시도해 주세요"), next.items.sortedBy { it.url }.map { it.error })
    }

    /** Has pieces of what did not end, as the real ones do. */
    private open class Pieces : Fake() {
        val there = mutableMapOf<String, Long>()
        var go = CompletableDeferred<Unit>()
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        override fun pieces(work: String) = there[work] ?: 0
        override fun forget(work: String) { there.remove(work) }
        override suspend fun download(item: Item, listener: Listener): Got { order += item.url; there[item.work!!] = 5; go.await(); return super.download(item, listener) }
    }

    @Test fun aPausedDownloadGoesOnInItsFolder() {
        val host = Pieces()
        val lib = Library(host)
        lib.add(listOf("https://a.com/1"), Want())
        val item = lib.items.single()
        wait { host.there.isNotEmpty() }
        val work = item.work
        lib.pause(item)
        wait { !item.running }
        assertEquals(listOf(null, 5L, work, true), listOf(item.error, item.left, item.work, item.paused))
        assertTrue(!lib.has(item.url))
        lib.start(item)
        host.go.complete(Unit)
        wait { !item.running }
        assertEquals(listOf(null, 0L, null, false), listOf(item.error, item.left, item.work, item.paused))
        assertTrue(host.there.isEmpty())
    }

    @Test fun piecesGoWithTheItemOrWhenAnotherQualityIsWanted() {
        val host = Pieces()
        val lib = Library(host)
        lib.add(listOf("https://a.com/1"), Want())
        val item = lib.items.single()
        wait { host.there.isNotEmpty() }
        item.job!!.cancel()
        wait { !item.running }
        val work = item.work
        lib.add(listOf(item.url), Want(height = 360))
        wait { item.work.let { it != null && it != work && it in host.there } }
        assertTrue(work !in host.there)
        item.job!!.cancel()
        wait { !item.running }
        lib.remove(item)
        assertTrue(host.there.isEmpty())
    }

    @Test fun theQueueCanBeChanged() {
        val host = Pieces()
        val lib = Library(host)
        lib.prefs.parallel = 1
        fun item(n: Int) = lib.items.first { it.url.endsWith("/$n") }
        for (n in 1..4) { lib.add(listOf("https://a.com/$n"), Want()); wait { if (n == 1) host.order.size == 1 else lib.place(item(n)) == n - 1 } }
        lib.move(item(4), true)
        lib.move(item(2), false)
        assertEquals(listOf(0, 3, 2, 1), (1..4).map { lib.place(item(it)) })
        host.go.complete(Unit)
        wait { lib.idle }
        assertEquals(listOf(1, 4, 3, 2).map { "https://a.com/$it" }, host.order)
    }

    @Test fun subscriptionsAreToldAboutOnce() = runBlocking {
        val told = java.util.Collections.synchronizedList(mutableListOf<String>())
        val host = object : Fake() {
            override suspend fun ask(url: String, options: List<String>) = """{"title":"$url","entries":[{"_type":"url","url":"$url/1","title":"cat"},{"_type":"url","url":"$url/2","title":"dog"},{"_type":"url","url":"$url/3","title":"bird"},{"_type":"url","url":"$url/0"}]}"""
            override fun finished(item: Item) { told += item.url }
            override fun gathered(items: List<Item>) { told += Library.gatheredText(items) }
        }
        val lib = Library(host)
        lib.subs.read("""[{"url":"https://a.com/l","seen":["${com.h4ru.magpie.Links.key("https://a.com/l/0")}"]},{"url":"https://b.com/l","sieve":{"without":"dog"},"seen":["${com.h4ru.magpie.Links.key("https://b.com/l/0")}"]}]""")
        lib.subs.look()
        wait { told.isNotEmpty() }
        delay(300)
        assertEquals(listOf("구독 2개에서 새로 5개를 받았습니다"), told)
        assertTrue(lib.items.none { it.url == "https://b.com/l/2" })
    }

    @Test fun theListCanBeSorted() {
        val lib = Library(Fake())
        lib.addSaved(listOf("b" to 1L, "C" to 3L, "a" to 2L).map { (n, size) -> Item("https://a.com/$n", Want()).apply { title = n; files = listOf(Kept(n, n, Kind.VIDEO, size)) } })
        assertEquals(listOf("bCa", "aCb", "Cab", "abC"), Sort.entries.map { s -> s.of(lib.items).joinToString("") { it.shown } })
    }

    @Test fun filesComeBackIntoTheList() {
        fun kept(name: String, bytes: Long = 1, kind: Kind = Kind.VIDEO) = Kept("new/$name", name, kind, bytes)
        val host = object : Fake() { override fun exists(file: Kept) = file.at.startsWith("new/") }
        val lib = Library(host)
        lib.addSaved(listOf(
            Item("https://a.com/1", Want()).apply { lost = listOf(Kept("old/a", "강의.mp4", Kind.VIDEO, 7), Kept("old/b", "강의.mp4", Kind.VIDEO, 8)) },
            Item("https://youtu.be/aqz-KE-bpKQ", Want()),
        ))
        val n = lib.adopt(listOf(kept("강의.mp4", 7), kept("Youtube_aqz-KE-bpKQ_00001.mp4"), kept("I_x_00002.jpg", kind = Kind.PHOTO), kept("I_x_00001.jpg", kind = Kind.PHOTO), kept("노래.m4a", kind = Kind.SOUND), kept("혼자.txt", kind = Kind.TEXT)))
        assertEquals(4, n)
        assertEquals(listOf("강의.mp4", "Youtube_aqz-KE-bpKQ_00001.mp4", "I_x_00001.jpg,I_x_00002.jpg", "노래.m4a"), lib.items.map { i -> i.files.joinToString(",") { it.name } })
        assertEquals(listOf(true, true, false, false), lib.items.map { it.linked })
        assertEquals(listOf(false, false, false, true), lib.items.map { it.sound })
        val again = Library(host).apply { addSaved(read(lib.items())) }
        assertEquals(lib.items.map { it.shown to it.files }, again.items.map { it.shown to it.files })
    }

    @Test fun loginsThatEndAreToldAboutOnce() {
        val day = 86_400_000L
        val kept = mutableMapOf<String, String>()
        var here = listOf(Account("x.com", "X", 30 * day), Account("reddit.com", "Reddit", null))
        val host = object : Fake() {
            override fun get(key: String) = kept[key]
            override fun put(key: String, value: String) { kept[key] = value }
            override fun logins() = here
        }
        val l = Logins(host)
        l.check(0); assertNull(l.note)
        l.check(28 * day); assertEquals("X 로그인이 2일 뒤 만료됩니다", l.note?.text)
        l.hush(); l.check(28 * day); assertNull(l.note)
        l.failed("https://www.reddit.com/r/a", "Reddit 로그인이 필요합니다. 로그인한 뒤 다시 시도해 주세요")
        assertEquals("Reddit에서 다시 로그인하라고 합니다", l.note?.text)
        l.renew("reddit.com"); l.check(0); assertNull(l.note)
        here = here.drop(1)
        val next = Logins(host)
        next.check(0); assertEquals("X 로그인이 끝났습니다", next.note?.text)
        next.forget("x.com"); assertNull(next.note)
    }

    /** A page is 400 x 400: a square picture, red on the left and blue on the right, and a green one after it. */
    @OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    @Test fun picturesCanBeMadeLarger() {
        fun picture(left: Int, right: Int) = java.awt.image.BufferedImage(200, 200, java.awt.image.BufferedImage.TYPE_INT_RGB).apply { for (x in 0..199) for (y in 0..199) setRGB(x, y, if (x < 100) left else right) }.toComposeImageBitmap()
        val host = object : Fake() { override suspend fun picture(file: Kept, size: Int): ImageBitmap? = if (file.name == "a") picture(0xff0000, 0x0000ff) else picture(0x00ff00, 0x00ff00) }
        val lib = Library(host)
        val item = Item("https://a.com/1", Want()).apply { files = listOf("a", "b").map { Kept(it, it, Kind.PHOTO, 1) } }
        lib.addSaved(listOf(item))
        val scene = ImageComposeScene(400, 460) { MagpieTheme(false) { Viewer(lib, lib.items, item, 0) {} } }
        var now = 0L
        fun render(frames: Int = 40): (Int) -> Int {
            var image: org.jetbrains.skia.Image? = null
            repeat(frames) { Snapshot.sendApplyNotifications(); now += 16_000_000L; image = scene.render(now); Thread.sleep(2) }
            val pixels = image!!.toComposeImageBitmap().toPixelMap()
            return { x -> pixels[x, 300].toArgb() and 0xffffff }
        }
        fun pointer(id: Long, x: Float, down: Boolean) = ComposeScenePointer(PointerId(id), Offset(x, 260f), down, PointerType.Touch)
        fun touch(type: PointerEventType, vararg p: ComposeScenePointer) { now += 16_000_000L; scene.sendPointerEvent(type, p.toList(), timeMillis = now / 1_000_000); render(1) }
        fun swipe(from: Float, to: Float) {
            touch(PointerEventType.Press, pointer(1, from, true))
            for (i in 1..8) touch(PointerEventType.Move, pointer(1, from + (to - from) * i / 8, true))
            touch(PointerEventType.Release, pointer(1, to, false))
        }
        val red = 0xff0000; val blue = 0x0000ff; val green = 0x00ff00
        render().let { assertEquals(listOf(red, red, blue), listOf(20, 180, 380).map(it)) }

        // Two fingers around x = 100, from 40 to 160 apart: four times as large, and what was there stays.
        touch(PointerEventType.Press, pointer(1, 80f, true))
        touch(PointerEventType.Press, pointer(1, 80f, true), pointer(2, 120f, true))
        for (d in 30..80 step 10) touch(PointerEventType.Move, pointer(1, 100f - d, true), pointer(2, 100f + d, true))
        touch(PointerEventType.Release, pointer(1, 20f, false), pointer(2, 180f, true))
        touch(PointerEventType.Release, pointer(2, 180f, false))
        render().let { assertEquals(listOf(red, red, red), listOf(20, 180, 380).map(it)) }

        // Moves inside the large picture and does not turn the page.
        swipe(350f, 20f)
        render().let { assertEquals(listOf(red, blue, blue), listOf(20, 200, 380).map(it)) }

        // The wheel makes it small again, and then a finger turns the page.
        repeat(12) { now += 16_000_000L; scene.sendPointerEvent(PointerEventType.Scroll, Offset(200f, 260f), Offset(0f, 1f), timeMillis = now / 1_000_000) }
        render().let { assertEquals(listOf(red, red, blue), listOf(20, 180, 380).map(it)) }
        swipe(350f, 20f)
        render(80).let { assertEquals(listOf(green, green, green), listOf(20, 180, 380).map(it)) }
        scene.close()
    }

    @Test fun linksAmongWordsAreChosen() {
        val lib = Library(Fake())
        assertTrue(lib.offer("이거 https://a.com/1 저거 https://b.com/2 요거 https://c.com/3", false))
        assertTrue(lib.items.isEmpty())
        assertEquals(listOf("이거", "저거", "요거"), lib.found?.map { it.words })
        lib.chosen(listOf("https://a.com/1", "https://c.com/3"))
        assertNull(lib.found)
        assertEquals(setOf("https://a.com/1", "https://c.com/3"), lib.items.map { it.url }.toSet())
        assertTrue(lib.offer("하나뿐 https://d.com/4 앱 https://play.google.com/store/apps/x", false))
        assertNull(lib.found)
        assertEquals(3, lib.items.size)
        assertTrue(!lib.offer("없음"))
    }

    @Test fun aSubscriptionWithoutAConnectionIsLookedAtSoonAgain() = runBlocking {
        var said = "ERROR: Unable to download webpage: timed out"
        val lib = Library(object : Fake() {
            override suspend fun ask(url: String, options: List<String>) = if ("/shorts/" in url) """{"title":"s","duration":${if ("long" in url) 90 else 20}}""" else said
            override suspend fun askGallery(url: String, options: List<String>) = "Unsupported URL"
        })
        fun videos(vararg id: String) = """{"title":"c","entries":[${id.joinToString(",") { """{"_type":"url","url":"https://www.youtube.com/shorts/$it","title":"$it"}""" }}]}"""
        lib.subs.read("""[{"url":"https://www.youtube.com/@a","title":"a","seen":["youtube:old00000000"],"looked":5,"sieve":{"least":60,"shorts":true}}]""")
        lib.subs.look()
        assertEquals(5L, lib.subs.all[0].looked)
        assertTrue(lib.subs.all[0].error!!.startsWith("사이트에 연결하지 못했습니다"))
        said = videos("long0000000", "brief000000", "old00000000")
        lib.subs.look()
        assertTrue(lib.subs.all[0].looked > 5)
        assertEquals(listOf("https://www.youtube.com/shorts/long0000000"), lib.items.map { it.url })
    }

    @Test fun copiesThatAndroidAsksAboutAreRemoved() = runBlocking {
        val gone = mutableSetOf<String>()
        var allowed = false
        var asked = 0
        val lib = Library(object : Fake() {
            override fun exists(file: Kept) = file.at !in gone
            override fun delete(file: Kept) = allowed && gone.add(file.at)
            override suspend fun insist(files: List<Kept>): Boolean { asked += files.size; allowed = true; return true }
        })
        val (a, b, c) = listOf("a", "b", "c").map { Kept(it, it, Kind.PHOTO, 1) }
        lib.addSaved(listOf(Item("https://a.com/1", Want()).apply { files = listOf(a) }, Item("https://a.com/2", Want()).apply { files = listOf(b, c) }))
        lib.removeCopies(listOf(listOf(a, b))).join()
        assertEquals(1, asked)
        assertEquals(setOf("b"), gone.toSet())
        assertEquals(listOf(listOf(a), listOf(a, c)), lib.items.map { it.files })
    }

    @Test fun aProgramThatDoesNotEndIsNotWaitedFor() {
        val p = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-version").start()
        assertTrue(Ffmpeg.output(p) != null)
        val hangs = if (Paths.windows) ProcessBuilder("ping", "-n", "30", "127.0.0.1") else ProcessBuilder("sleep", "30")
        val began = System.nanoTime()
        assertNull(Ffmpeg.output(hangs.start(), 1))
        assertTrue(System.nanoTime() - began < 5_000_000_000L)
    }

    @Test fun whatWaitsForItsTime() {
        var charging = false
        var waited = 0
        val busy = mutableListOf<Boolean>()
        val host = object : Fake() {
            override fun charging() = charging
            override fun waiting() { waited++ }
            override fun busy(on: Boolean) { synchronized(busy) { busy += on } }
        }
        val lib = Library(host)
        lib.prefs.start = com.h4ru.magpie.ui.Start.POWER
        lib.add(listOf("https://a.com/1", "https://a.com/2"), Want())
        wait { lib.items.all { it.asleep } }
        assertTrue(lib.idle && waited == 2 && !busy.last())
        // Goes on waiting after the app was ended.
        val next = Library(host).apply { prefs.start = com.h4ru.magpie.ui.Start.POWER; addSaved(read(lib.items())); resume() }
        wait { next.items.all { it.asleep } }
        next.items.forEach { it.job!!.cancel() }
        lib.items[0].now = true
        wait { lib.items[0].files.isNotEmpty() && !lib.items[0].running }
        assertTrue(lib.items[1].asleep)
        charging = true
        wait { lib.items[1].files.isNotEmpty() && !lib.items[1].running }
        assertTrue(lib.items.none { it.waits })
        assertEquals(listOf(false, true, true, false), listOf(0, 1, 6, 7).map(Library::night))
    }

    @Test fun whatWaitedGoesOnAfterTheAppWasEnded() {
        var charging = false
        val go = CompletableDeferred<Unit>()
        var history = ""
        fun host(until: CompletableDeferred<Unit>) = object : Fake() {
            override fun charging() = charging
            override fun writeHistory(text: String) { history = text }
            override suspend fun download(item: Item, listener: Listener): Got { until.await(); return super.download(item, listener) }
        }
        val lib = Library(host(go))
        lib.prefs.start = com.h4ru.magpie.ui.Start.POWER
        lib.prefs.parallel = 1
        lib.add(listOf("https://a.com/1", "https://a.com/2"), Want())
        wait { lib.items.all { it.asleep } }
        charging = true
        wait { lib.items.none { it.asleep } && lib.items.any { lib.place(it) == 1 } }
        // Ended while one is being downloaded and the other is in the queue.
        lib.save()
        val done = CompletableDeferred(Unit)
        val next = Library(host(done)).apply { prefs.start = com.h4ru.magpie.ui.Start.POWER; addSaved(read(org.json.JSONArray(history))); resume() }
        wait { next.items.size == 2 && next.items.all { it.files.isNotEmpty() && !it.running } }
        assertTrue(next.items.none { it.waits })
        // The charger goes: the one in the queue does not begin.
        charging = false
        go.complete(Unit)
        wait { lib.items.any { it.files.isNotEmpty() && !it.running } && lib.items.any { it.asleep } }
        assertEquals(1, lib.items.count { it.files.isEmpty() })
        lib.items.forEach { it.job!!.cancel() }
    }

    @Test fun aBroadcastDoesNotWaitForTheCharger() {
        val off = object : Fake() { override fun charging() = false }
        val lib = Library(off)
        // Saved while it waited for its beginning.
        val item = Item("https://a.com/1", Want(live = true)).apply { waits = true; airs = true; running = true }
        lib.addSaved(listOf(item))
        val next = Library(off).apply { prefs.start = com.h4ru.magpie.ui.Start.POWER; addSaved(read(lib.items())); resume() }
        wait { next.items.single().files.isNotEmpty() && !next.items.single().running }
        assertTrue(!next.items.single().airs)
    }

    @Test fun oneFileWithTwoAddressesIsNotDeleted() = runBlocking {
        val gone = mutableSetOf<String>()
        val lib = Library(object : Fake() {
            override fun id(file: Kept) = file.at.substringAfter(':')
            override fun exists(file: Kept) = id(file) !in gone
            override fun delete(file: Kept) = gone.add(id(file))
        })
        val (a, same, copy) = listOf("media:1", "tree:1", "media:2").map { Kept(it, "a.mp4", Kind.VIDEO, 1) }
        lib.addSaved(listOf(Item("https://a.com/1", Want()).apply { files = listOf(a) }, Item("https://a.com/2", Want()).apply { files = listOf(same) }, Item("https://a.com/3", Want()).apply { files = listOf(copy) }))
        lib.removeCopies(listOf(listOf(a, same, copy))).join()
        assertEquals(setOf("2"), gone.toSet())
        assertEquals(listOf(a, same, a), lib.items.map { it.files.single() })
        // Nor with one of the two items.
        lib.removeWithFiles(listOf(lib.items[1])).join()
        assertEquals(setOf("2"), gone.toSet())
        assertEquals(2, lib.items.size)
    }

    @Test fun backupsAreWrittenOnceAWeek() = runBlocking {
        val kept = mutableMapOf<String, String>()
        val written = mutableListOf<String>()
        var works = true
        val lib = Library(object : Fake() {
            override fun get(key: String) = kept[key]
            override fun put(key: String, value: String) { kept[key] = value }
            override val backupFolder = "b"
            override suspend fun writeBackup(name: String, text: String): Boolean { if (works) written += name; return works }
        })
        val day = 86_400_000L
        val t = 1_800_000_000_000L
        lib.autoBackup(t); lib.autoBackup(t + 6 * day); assertEquals(1, written.size)
        works = false; lib.autoBackup(t + 7 * day); works = true
        lib.autoBackup(t + 7 * day + 1000); assertEquals(1, written.size)
        lib.autoBackup(t + 8 * day); assertEquals(2, written.size)
        assertTrue(written.all(Library.BACKUP::matches))
        // Another folder: at once, and coming back to the app does not make a second one.
        val job = lib.backupNow(); job.join(); lib.autoBackup(); assertEquals(3, written.size)
    }

    @Test fun placesInLongFilesAreKept() {
        val kept = mutableMapOf<String, String>()
        val host = object : Fake() { override fun get(key: String) = kept[key]; override fun put(key: String, value: String) { kept[key] = value } }
        val file = Kept("a", "a.mp4", Kind.VIDEO, 1)
        fun at() = com.h4ru.magpie.ui.Positions(host).of(file)
        val p = com.h4ru.magpie.ui.Positions(host)
        p.put(file, 90.0, 600.0); assertEquals(90, at())
        p.put(file, 595.0, 600.0); assertEquals(0, at()) // nearly over
        p.put(file, 90.0, 600.0); p.put(file, 3.0, 600.0); assertEquals(0, at())
        p.put(file, 30.0, 40.0); assertEquals(0, at()) // short
        repeat(400) { p.put(Kept("f$it", "f", Kind.VIDEO, 1), 90.0, 600.0) }
        assertEquals(300, org.json.JSONObject(kept.getValue("positions")).length())
    }

    @Test fun partsArePlayedAgain() {
        val p = com.h4ru.magpie.ui.Playback(0.0, 1f) {}
        p.at = 9.0; assertNull(p.jump()); assertNull(p.whole)
        p.loops = true; assertEquals(0.0, p.whole!!, 0.0)
        p.a = 3.0; p.b = 9.0; assertEquals(3.0, p.jump()!!, 0.0); assertEquals(3.0, p.at, 0.0); assertNull(p.jump())
        p.b = null; assertEquals(3.0, p.whole!!, 0.0)
    }

    @Test fun picturesBecomeJpg() {
        val host = object : Fake() {
            override suspend fun jpeg(input: String, out: File): Boolean { out.writeText("x"); return true }
            override suspend fun keep(item: Item, file: File, name: String) = Kept("new/$name", name, Kind.PHOTO, 1)
        }
        val lib = Library(host)
        val item = Item("https://a.com/1", Want()).apply { files = listOf("a.webp", "b.jpg", "c.HEIC").map { Kept(it, it, Kind.PHOTO, 1) } }
        lib.addSaved(listOf(item))
        repeat(2) { lib.toJpeg(item, item.odd().filter { !it.made }); wait { item.making == null } }
        assertEquals(listOf("a.webp", "b.jpg", "c.HEIC", "a.jpg", "c.jpg"), item.files.map { it.name })
    }
}
