package com.saidjte.schoolradio.desktop

import com.saidjte.schoolradio.desktop.audio.VoiceProcessor
import com.saidjte.schoolradio.desktop.data.PlaylistDoc
import com.saidjte.schoolradio.desktop.data.PlaylistMath
import com.saidjte.schoolradio.desktop.data.PlaylistStore
import com.saidjte.schoolradio.desktop.data.NamedPlaylist
import com.saidjte.schoolradio.desktop.data.ScriptFolderDoc
import com.saidjte.schoolradio.desktop.data.ScriptFolderMath
import com.saidjte.schoolradio.desktop.data.ScriptSection
import com.saidjte.schoolradio.desktop.data.ScriptStore
import java.io.File
import java.nio.file.Files
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * عقود إصدار v0.57.0:
 * - القوائم المتعددة: نسخ قائمة إلى أخرى بلا تكرار، ونقل مقطع بين قائمتين
 *   مع تصحيح المؤشرات.
 * - مجلدات السكريبت: الترحيل من وثيقة بلا مجلدات، والإسناد والترتيب داخل
 *   المجلد، وحذف مجلد يحذف فقراته.
 * - بوابة الضجيج المضادة للتقطيع: لا تغلق بين نبضات كلام متقاربة (تماسك
 *   3 كتل)، وتغلق بعد صمت مطول.
 */
class V057Test {

    private fun tmp(): File = Files.createTempDirectory("sr-v057-test").toFile()

    // ================= القوائم المتعددة =================

    @Test
    fun `copyInto appends without duplicates and returns honest count`() {
        val d = PlaylistDoc(
            playlists = listOf(
                NamedPlaylist(id = 1L, name = "أ", paths = listOf("/1.mp3", "/2.mp3")),
                NamedPlaylist(id = 2L, name = "ب", paths = listOf("/2.mp3", "/3.mp3"))
            ),
            activeId = 1L, nextId = 3L
        )
        val res = PlaylistMath.copyInto(d, 1L, 2L)!!
        assertEquals(1, res.first, "المسار /1.mp3 وحده الجديد — /2.mp3 مكرر يُتخطى")
        val target = res.second.playlists.first { it.id == 2L }
        assertEquals(listOf("/2.mp3", "/3.mp3", "/1.mp3"), target.paths)
        // المصدر لم يُمس
        assertEquals(listOf("/1.mp3", "/2.mp3"), res.second.playlists.first { it.id == 1L }.paths)
    }

    @Test
    fun `copyInto same id or missing playlist returns null`() {
        val d = PlaylistDoc(
            playlists = listOf(NamedPlaylist(id = 1L, name = "أ")),
            activeId = 1L, nextId = 2L
        )
        assertNull(PlaylistMath.copyInto(d, 1L, 1L))
        assertNull(PlaylistMath.copyInto(d, 1L, 99L))
        assertNull(PlaylistMath.copyInto(d, 99L, 1L))
    }

    @Test
    fun `moveTrackBetween moves path and fixes source index`() {
        val d = PlaylistDoc(
            playlists = listOf(
                NamedPlaylist(id = 1L, name = "أ", paths = listOf("/1.mp3", "/2.mp3", "/3.mp3"), currentIndex = 1),
                NamedPlaylist(id = 2L, name = "ب", paths = listOf("/9.mp3"))
            ),
            activeId = 1L, nextId = 3L
        )
        val res = PlaylistMath.moveTrackBetween(d, 1L, 2L, "/2.mp3")!!
        val src = res.playlists.first { it.id == 1L }
        val dst = res.playlists.first { it.id == 2L }
        assertEquals(listOf("/1.mp3", "/3.mp3"), src.paths)
        assertEquals(0, src.currentIndex, "المؤشر كان على المنقول (1) فينتقل للموضع السابق (0)")
        assertEquals(listOf("/9.mp3", "/2.mp3"), dst.paths)
    }

    @Test
    fun `moveTrackBetween when path already in target removes from source only`() {
        val d = PlaylistDoc(
            playlists = listOf(
                NamedPlaylist(id = 1L, name = "أ", paths = listOf("/x.mp3")),
                NamedPlaylist(id = 2L, name = "ب", paths = listOf("/x.mp3"))
            ),
            activeId = 1L, nextId = 3L
        )
        val res = PlaylistMath.moveTrackBetween(d, 1L, 2L, "/x.mp3")!!
        assertTrue(res.playlists.first { it.id == 1L }.paths.isEmpty())
        assertEquals(listOf("/x.mp3"), res.playlists.first { it.id == 2L }.paths)
    }

    @Test
    fun `store copyInto and moveTrackBetween persist across reopen`() {
        val dir = tmp()
        val f = File(dir, "playlist.json")
        val store = PlaylistStore(f)
        store.create("ب")
        store.setPaths(store.activeId(), listOf("/n1.mp3", "/n2.mp3"), 0)
        val idB = store.activeId()
        val idA = store.playlists().first { it.name == "القائمة الرئيسية" }.id
        assertEquals(2, store.copyInto(idB, idA))
        store.setActive(idA)
        store.moveTrackBetween(idA, idB, "/n1.mp3")
        val again = PlaylistStore(f)
        assertEquals(listOf("/n2.mp3"), again.playlists().first { it.id == idA }.paths)
        assertEquals(listOf("/n1.mp3", "/n2.mp3"), again.playlists().first { it.id == idB }.paths)
    }

    // ================= مجلدات السكريبت =================

    @Test
    fun `folder doc migration wraps legacy sections into default folder`() {
        val sections = listOf(
            ScriptSection(1L, "افتتاحية", "نص"),
            ScriptSection(2L, "قرآن", "نص")
        )
        val d = ScriptFolderMath.fromSections(sections)
        assertEquals(1, d.folders.size)
        assertEquals(ScriptFolderMath.DEFAULT_FOLDER_NAME, d.folders[0].name)
        assertEquals(listOf(1L, 2L), d.folders[0].sectionIds)
        assertEquals(1L, d.activeFolderId)
    }

    @Test
    fun `empty sections start with no folders`() {
        val d = ScriptFolderMath.fromSections(emptyList())
        assertTrue(d.folders.isEmpty())
    }

    @Test
    fun `assign moves section between folders without loss`() {
        var d = ScriptFolderDoc(
            folders = listOf(
                com.saidjte.schoolradio.desktop.data.ScriptFolder(1L, "برنامج ١", listOf(1L, 2L)),
                com.saidjte.schoolradio.desktop.data.ScriptFolder(2L, "برنامج ٢", listOf(3L))
            ),
            activeFolderId = 1L, nextFolderId = 3L
        )
        d = ScriptFolderMath.assignSection(d, 2L, 2L)!!
        assertEquals(listOf(1L), d.folders[0].sectionIds)
        assertEquals(listOf(3L, 2L), d.folders[1].sectionIds)
    }

    @Test
    fun `delete folder removes its sections and shifts active`() {
        var d = ScriptFolderDoc(
            folders = listOf(
                com.saidjte.schoolradio.desktop.data.ScriptFolder(1L, "أ", listOf(1L, 2L)),
                com.saidjte.schoolradio.desktop.data.ScriptFolder(2L, "ب", listOf(3L))
            ),
            activeFolderId = 1L, nextFolderId = 3L
        )
        val res = ScriptFolderMath.deleteFolder(d, 1L)!!
        d = res.first
        assertEquals(listOf(1L, 2L), res.second)
        assertEquals(1, d.folders.size)
        assertEquals(2L, d.activeFolderId, "النشط ينتقل للأول المتبقي")
        // حذف آخر مجلد مرفوض
        assertNull(ScriptFolderMath.deleteFolder(d, 2L))
    }

    @Test
    fun `move within folder reorders and refuses crossing`() {
        var d = ScriptFolderDoc(
            folders = listOf(
                com.saidjte.schoolradio.desktop.data.ScriptFolder(1L, "أ", listOf(1L, 2L, 3L)),
                com.saidjte.schoolradio.desktop.data.ScriptFolder(2L, "ب", listOf(9L))
            ),
            activeFolderId = 1L, nextFolderId = 3L
        )
        d = ScriptFolderMath.moveSection(d, 2L, +1)!!
        assertEquals(listOf(1L, 3L, 2L), d.folders[0].sectionIds)
        // الفقرة الأخيرة لا تنزل أكثر — تعيد null فلا حفظ عبثي
        assertNull(ScriptFolderMath.moveSection(d, 2L, +1))
        assertEquals(listOf(9L), d.folders[1].sectionIds, "الترتيب لا يعبر المجلدات")
    }

    @Test
    fun `script store keeps folders in sync across add delete and reopen`() {
        val dir = tmp()
        val f = File(dir, "script.json")
        val store = ScriptStore(f)
        // أول فقرة تُنشئ المجلد الافتراضي وتضمها
        val s1 = store.add("افتتاحية", "نص الافتتاحية")
        assertEquals(1, store.folders().size)
        assertEquals(listOf(s1.id), store.folders()[0].sectionIds)
        // مجلد جديد يُفعَّل، والفقرة التالية تدخله
        val f2 = store.createFolder("برنامج الخميس")!!
        val s2 = store.add("فقرة الخميس", "نص")
        assertEquals(listOf(s2.id), store.folderSections(f2.id).map { it.id })
        assertEquals(listOf(s1.id), store.folderSections(store.folders().first { it.name == ScriptFolderMath.DEFAULT_FOLDER_NAME }.id).map { it.id })
        // الحذف ينزع من المجلد
        store.delete(s2.id)
        assertTrue(store.folderSections(f2.id).isEmpty())
        // إعادة الفتح تحافظ على المجلدات والنشط
        val again = ScriptStore(f)
        assertEquals(2, again.folders().size)
        assertEquals(f2.id, again.activeFolderId())
        assertEquals(listOf(s1.id), again.folders().first { it.name == ScriptFolderMath.DEFAULT_FOLDER_NAME }.sectionIds)
    }

    @Test
    fun `store deleteFolder removes folder and its sections together`() {
        val dir = tmp()
        val store = ScriptStore(File(dir, "script.json"))
        // الفقرتان الأولى والثانية تدخلان المجلد الافتراضي
        store.add("ف١", "نص")
        store.add("ف٢", "نص")
        val fa = store.folders().first()
        // مجلد جديد يُفعَّل تلقائيًا، والفقرة الثالثة تدخله
        val fb = store.createFolder("ب")!!
        val s3 = store.add("ف٣", "نص")
        assertEquals(fb.id, store.activeFolderId(), "المجلد الجديد يُفعَّل عند إنشائه")
        val removed = store.deleteFolder(fa.id)
        assertEquals(2, removed?.size)
        assertEquals(listOf(s3.id), store.sections().map { it.id })
        assertEquals(1, store.folders().size)
    }

    // ================= بوابة الضجيج المضادة للتقطيع =================

    private fun speechBlock(vp: VoiceProcessor, amp: Double, n: Int = 2048): ShortArray {
        val s = ShortArray(n)
        for (i in 0 until n) {
            s[i] = (amp * sin(2.0 * Math.PI * 220.0 * i / 44100.0) * 32767.0).toInt().toShort()
        }
        vp.process(s, n, 1f)
        return s
    }

    @Test
    fun `gate stays open across short inter-word pauses`() {
        val vp = VoiceProcessor()
        vp.configure(44100, 1)
        vp.setParams(VoiceProcessor.Params(gateOn = true, gateThresholdDb = -45f, gateReleaseMs = 450f))
        // كلام: كتلة صوت ثم كتلتان خفيضتان (وقف بين كلمات ~100ms) ثم كلام
        speechBlock(vp, 0.30)
        speechBlock(vp, 0.01)
        speechBlock(vp, 0.01)
        // الكتلة الثالثة تحت العتبة ولم تُكمل الثلاث المتتالية بعد — البوابة ما زالت مفتوحة
        assertFalse(vp.gateClosed, "توقف كلمة قصير لا يغلق البوابة (تماسك 3 كتل)")
        speechBlock(vp, 0.30)
        assertFalse(vp.gateClosed, "استئناف الكلام يبقيها مفتوحة")
    }

    @Test
    fun `gate closes after sustained silence`() {
        val vp = VoiceProcessor()
        vp.configure(44100, 1)
        vp.setParams(VoiceProcessor.Params(gateOn = true, gateThresholdDb = -45f, gateReleaseMs = 450f))
        speechBlock(vp, 0.30)
        assertFalse(vp.gateClosed)
        // صمت مطول: 8 كتل صمت (~400ms) — يتجاوز التماسك والإفلات
        repeat(8) { speechBlock(vp, 0.001) }
        assertTrue(vp.gateClosed, "الصمت المطول يغلق البوابة")
    }

    @Test
    fun `gate open is near-instant on speech onset`() {
        val vp = VoiceProcessor()
        vp.configure(44100, 1)
        vp.setParams(VoiceProcessor.Params(gateOn = true, gateThresholdDb = -45f, gateReleaseMs = 450f))
        repeat(8) { speechBlock(vp, 0.001) }
        assertTrue(vp.gateClosed)
        // كتلة كلام واحدة تفتح فورًا — لا تُقص بداية الكلمة
        speechBlock(vp, 0.30)
        assertFalse(vp.gateClosed, "الفتح شبه فوري عند بداية الكلام")
    }
}
