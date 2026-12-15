package com.saidjte.schoolradio.desktop

import com.saidjte.schoolradio.desktop.data.LibraryDefaults
import com.saidjte.schoolradio.desktop.data.MusicLibraryStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * عقد مسح المكتبة وإعادة الربط الجماعي (v0.56.0 — طلب: «في تبويب الموسيقى
 * أضف إمكانية مسح محتويات المكتبة الصوتية وإعادة الربط الجماعي للمكتبة»):
 *
 * المسح يفرّغ الفهرس كله ويحفظ التصنيفات (الافتراضية والمخصصة) ولا يعيد
 * الهويات، وإعادة الربط الجماعي تعيد المفقود كلها دفعة واحدة بمطابقة
 * أسماء الملفات داخل مجلد — مطابقة حرفية أولًا فمطابقة تجاهل حالة الأحرف،
 * ولا ملف واحد يُستهلك مرتين، والنتيجة صادقة: كم أُعيد وكم بقي.
 */
class LibraryMaintenanceV56Test {

    private fun tmp(): File = Files.createTempDirectory("sr-lib-v56").toFile()

    private fun fakeAudio(dir: File, name: String): File =
        File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3)) }

    // ================= المسح الجماعي =================

    @Test
    fun `clear empties entries keeps categories and persists`() {
        val dir = tmp()
        val store = MusicLibraryStore(File(dir, "library.json"))
        store.addCategory("فقرات الطلاب")
        store.addFiles((1..3).map { fakeAudio(dir, "f$it.mp3") }, "الأناشيد المدرسية")
        assertEquals(3, store.entries().size)

        assertTrue(store.clear())
        assertTrue(store.entries().isEmpty())
        // التصنيفات كلها باقية: الافتراضية السبع + المخصصة
        assertEquals(LibraryDefaults.CATEGORIES + listOf("فقرات الطلاب"), store.categories())
        // الفهرس المفرَّغ يُحفظ — إعادة الفتح تجد مكتبة فارغة وتصنيفات سليمة
        val reloaded = MusicLibraryStore(File(dir, "library.json"))
        assertTrue(reloaded.entries().isEmpty())
        assertEquals(store.categories(), reloaded.categories())
        // عدّاد التصنيفات صفر بعد المسح
        assertTrue(reloaded.countByCategory().isEmpty())
        // ملفات القرص نفسها لم تُمس
        assertTrue(File(dir, "f1.mp3").isFile)
        // مسح مكتبة فارغة: لا شيء يحدث (false — لا نجاح كاذب)
        assertFalse(store.clear())
    }

    @Test
    fun `clear keeps nextId ascending so old references never collide`() {
        val dir = tmp()
        val store = MusicLibraryStore(File(dir, "library.json"))
        val first = store.addFiles(listOf(fakeAudio(dir, "a.mp3")), "فقرات متنوعة").added.first()
        store.clear()
        val second = store.addFiles(listOf(fakeAudio(dir, "b.mp3")), "فقرات متنوعة").added.first()
        // الهوية لا تُعاد بعد المسح — مرجع قديم لهوية أولى لا يلتقط مقطعًا جديدًا
        assertTrue(second.id > first.id)
    }

    // ================= إعادة الربط الجماعي =================

    @Test
    fun `relink all matches missing by filename in folder`() {
        val oldDir = tmp()   // المجلد القديم الذي حُذفت ملفاته
        val newDir = tmp()   // المجلد الجديد فيه النسخ
        val store = MusicLibraryStore(File(oldDir, "library.json"))
        val olds = (1..3).map { fakeAudio(oldDir, "nashid$it.mp3") }
        store.addFiles(olds, "الأناشيد المدرسية")
        // المجلد القديم ضاع (قرص خارجي فُصل مثلًا) والنسخ في مجلد جديد
        olds.forEach { it.delete() }
        val news = (1..3).map { fakeAudio(newDir, "nashid$it.mp3") }

        val r = store.relinkAllFromFolder(newDir)
        assertEquals(3, r.relinked)
        assertEquals(0, r.stillMissing)
        assertTrue(store.missingPaths().isEmpty())
        // كل مقطع صار يشير إلى النسخة الجديدة الصحيحة — لا خلط بين الملفات
        val entries = store.entries()
        assertEquals(news[0].path, entries.first { it.title == "nashid1" }.path)
        assertEquals(news[1].path, entries.first { it.title == "nashid2" }.path)
        assertEquals(news[2].path, entries.first { it.title == "nashid3" }.path)
        // العناوين والتصنيفات لم تتغير — المسار وحده استُبدل
        assertEquals("الأناشيد المدرسية", entries.first().category)
        // الفهرس المعاد ربطه يُحفظ — إعادة الفتح تجده سليمًا بلا مفقود
        val reloaded = MusicLibraryStore(File(oldDir, "library.json"))
        assertTrue(reloaded.missingPaths().isEmpty())
    }

    @Test
    fun `relink all is case-insensitive fallback and never double-consumes`() {
        val oldDir = tmp()
        val newDir = tmp()
        val store = MusicLibraryStore(File(oldDir, "library.json"))
        val f1 = fakeAudio(oldDir, "Morning.mp3")     // حالة أحرف مختلفة في النسخة
        val f2 = fakeAudio(oldDir, "evening.WAV")      // امتداد مختلف كليًا
        store.addFiles(listOf(f1, f2), "فقرات متنوعة")
        f1.delete()
        f2.delete()
        val c1 = fakeAudio(newDir, "morning.mp3")
        val c2 = fakeAudio(newDir, "evening.wav")

        val r = store.relinkAllFromFolder(newDir)
        assertEquals(2, r.relinked)
        assertEquals(0, r.stillMissing)
        assertEquals(c1.path, store.entries().first { it.title == "Morning" }.path)
        assertEquals(c2.path, store.entries().first { it.title == "evening" }.path)
    }

    @Test
    fun `relink all honest result when folder matches nothing`() {
        val dir = tmp()
        val store = MusicLibraryStore(File(dir, "library.json"))
        val f = fakeAudio(dir, "lost.mp3")
        store.addFiles(listOf(f), "فقرات متنوعة")
        f.delete()
        // مجلد بأسماء لا تطابق شيئًا: صفر معاد ربطه وبقي المفقود — لا نجاح صامت
        val elsewhere = tmp()
        fakeAudio(elsewhere, "unrelated.mp3")
        val r = store.relinkAllFromFolder(elsewhere)
        assertEquals(0, r.relinked)
        assertEquals(1, r.stillMissing)
        assertEquals(setOf(f.path), store.missingPaths())
        // مجلد غير موجود: نتيجة صادقة فورًا بلا استثناء
        val r2 = store.relinkAllFromFolder(File(dir, "ghost-dir"))
        assertEquals(0, r2.relinked)
        assertEquals(1, r2.stillMissing)
    }

    @Test
    fun `relink all partial match reports both counts`() {
        val oldDir = tmp()
        val newDir = tmp()
        val store = MusicLibraryStore(File(oldDir, "library.json"))
        val olds = (1..3).map { fakeAudio(oldDir, "s$it.mp3") }
        store.addFiles(olds, "المؤثرات الصوتية")
        olds.forEach { it.delete() }
        // نسخ اثنين فقط — الثالث بقي مفقودًا والرسالة تعدّ الاثنين بصدق
        fakeAudio(newDir, "s1.mp3")
        fakeAudio(newDir, "s2.mp3")

        val r = store.relinkAllFromFolder(newDir)
        assertEquals(2, r.relinked)
        assertEquals(1, r.stillMissing)
        assertEquals(1, store.missingPaths().size)
    }

    @Test
    fun `relink all skips healthy entries and never double-links one file`() {
        val dir = tmp()
        val store = MusicLibraryStore(File(dir, "library.json"))
        val healthy = fakeAudio(dir, "keep.mp3")
        val missing = fakeAudio(dir, "gone.mp3")
        store.addFiles(listOf(healthy, missing), "فقرات متنوعة")
        missing.delete()
        // المجلد فيه نسخة واحدة فقط — لا تُمنح لمقطعين
        val newDir = tmp()
        val copy = fakeAudio(newDir, "gone.mp3")
        fakeAudio(newDir, "keep.mp3")

        val r = store.relinkAllFromFolder(newDir)
        assertEquals(1, r.relinked)
        assertEquals(0, r.stillMissing)
        // السليم بقي على مساره الأصلي ولم يُستبدل بنسخة المجلد
        assertEquals(healthy.path, store.entries().first { it.title == "keep" }.path)
        assertEquals(copy.path, store.entries().first { it.title == "gone" }.path)
    }

    @Test
    fun `relink all no-op when nothing missing`() {
        val dir = tmp()
        val store = MusicLibraryStore(File(dir, "library.json"))
        val f = fakeAudio(dir, "fine.mp3")
        store.addFiles(listOf(f), "فقرات متنوعة")
        val newDir = tmp()
        fakeAudio(newDir, "fine.mp3")
        val r = store.relinkAllFromFolder(newDir)
        assertEquals(0, r.relinked)
        assertEquals(0, r.stillMissing)
        // لا شيء تغيّر — السليم لم يُستبدل
        assertEquals(f.path, store.entries().first().path)
    }
}
