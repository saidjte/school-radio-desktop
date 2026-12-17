package com.saidjte.schoolradio.desktop.data

/**
 * سكريبت المذيع: وثيقة من فقرات مرتبة (عنوان + نص).
 * تُحفظ في script.json داخل مجلد بيانات التطبيق.
 */
data class ScriptSection(
    val id: Long,
    val title: String,
    val body: String
)

data class ScriptDoc(val sections: List<ScriptSection> = emptyList())

// ================= مجلدات السكريبت (v0.57.0) =================

/**
 * مجلد سكريبت = برنامج إذاعي كامل: كل فقرة سكريبت تقبع داخل مجلد واحد،
 * والمجلد النشط هو ما تعرضه صفحة السكريبت. الترحيل من الوثيقة القديمة
 * (فقرات بلا مجلدات): كل الفقرات القديمة تدخل مجلدًا افتراضيًا واحدًا
 * باسم «برنامجي الأول» فلا يفقد المستخدم شيئًا.
 */
data class ScriptFolder(
    val id: Long,
    val name: String,
    val sectionIds: List<Long> = emptyList()
)

/**
 * وثيقة السكريبت بالمجلدات: المجلدات + الفقرات + المجلد النشط.
 * الفقرات نفسها (sections) تبقى القائمة الأصلية المرتبة؛ المجلدات تحمل
 * معرفات فقراتها بالترتيب — فقرات خارج كل المجلدات تُعرض في مجلد «غير مصنّف»
 * افتراضيًا عند العرض فقط ولا تُهجر من بياناتها.
 */
data class ScriptFolderDoc(
    val folders: List<ScriptFolder> = emptyList(),
    val activeFolderId: Long? = null,
    val nextFolderId: Long = 1L
)

/** منطق خالص للمجلدات — قابل للاختبار بلا ملفات. */
object ScriptFolderMath {

    const val DEFAULT_FOLDER_NAME = "برنامجي الأول"
    const val UNFILED_NAME = "غير مصنّف"

    /** تهيئة وثيقة مجلدات من فقرات قائمة: مجلد واحد يضمها كلها. */
    fun fromSections(sections: List<ScriptSection>): ScriptFolderDoc =
        if (sections.isEmpty()) ScriptFolderDoc()
        else ScriptFolderDoc(
            folders = listOf(ScriptFolder(id = 1L, name = DEFAULT_FOLDER_NAME, sectionIds = sections.map { it.id })),
            activeFolderId = 1L,
            nextFolderId = 2L
        )

    /** اسم مقبول: غير فارغ وغير مكرر بين المجلدات (exceptId للتسمية). */
    fun nameAcceptable(d: ScriptFolderDoc, name: String, exceptId: Long = -1L): Boolean {
        val clean = name.trim()
        if (clean.isEmpty()) return false
        return d.folders.none { it.id != exceptId && it.name == clean }
    }

    /** إضافة مجلد جديد وتفعيله — يعيد الوثيقة والمجلد المضاف. */
    fun addFolder(d: ScriptFolderDoc, name: String): Pair<ScriptFolderDoc, ScriptFolder>? {
        if (!nameAcceptable(d, name)) return null
        val f = ScriptFolder(id = d.nextFolderId, name = name.trim())
        return d.copy(
            folders = d.folders + f,
            activeFolderId = f.id,
            nextFolderId = d.nextFolderId + 1
        ) to f
    }

    /** تسمية مجلد. */
    fun renameFolder(d: ScriptFolderDoc, id: Long, name: String): ScriptFolderDoc? {
        if (!nameAcceptable(d, name, exceptId = id)) return null
        if (d.folders.none { it.id == id }) return null
        return d.copy(folders = d.folders.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    /**
     * حذف مجلد: فقراته تُحذف معه من السكريبت (ids) — يعيد الوثيقة والهويات
     * المحذوفة. يرفض حذف آخر مجلد (يبقى واحد على الأقل دائمًا).
     */
    fun deleteFolder(d: ScriptFolderDoc, id: Long): Pair<ScriptFolderDoc, List<Long>>? {
        if (d.folders.size <= 1) return null
        val f = d.folders.firstOrNull { it.id == id } ?: return null
        val rest = d.folders.filter { it.id != id }
        val newActive = if (d.activeFolderId == id) rest.first().id else d.activeFolderId
        return d.copy(folders = rest, activeFolderId = newActive) to f.sectionIds
    }

    /** تفعيل مجلد. */
    fun setActive(d: ScriptFolderDoc, id: Long): ScriptFolderDoc? {
        if (d.folders.none { it.id == id }) return null
        return d.copy(activeFolderId = id)
    }

    /** فقرات المجلد بالترتيب من قائمة الفقرات الكاملة. */
    fun sectionsOf(d: ScriptFolderDoc, sections: List<ScriptSection>, folderId: Long): List<ScriptSection> {
        val f = d.folders.firstOrNull { it.id == folderId } ?: return emptyList()
        val byId = sections.associateBy { it.id }
        return f.sectionIds.mapNotNull { byId[it] }
    }

    /** إسناد فقرة إلى مجلد (تُنقل من مجلدها السابق إن كانت في واحد). */
    fun assignSection(d: ScriptFolderDoc, sectionId: Long, folderId: Long): ScriptFolderDoc? {
        if (d.folders.none { it.id == folderId }) return null
        val cleaned = d.folders.map { f ->
            if (f.sectionIds.contains(sectionId)) f.copy(sectionIds = f.sectionIds - sectionId) else f
        }
        return d.copy(folders = cleaned.map { f ->
            if (f.id == folderId) f.copy(sectionIds = f.sectionIds + sectionId) else f
        })
    }

    /**
     * إلحاق فقرة جديدة بذيل المجلد النشط — تُستدعى بعد إضافة فقرة للسكريبت.
     * الفقرة خارج المجلدات كلها تبقى مرئية في «غير مصنّف» فلا تُفقد أبدًا.
     */
    fun appendToActive(d: ScriptFolderDoc, sectionId: Long): ScriptFolderDoc {
        val active = d.activeFolderId ?: return d
        if (d.folders.none { it.id == active }) return d
        return d.copy(folders = d.folders.map { f ->
            if (f.id == active && sectionId !in f.sectionIds) f.copy(sectionIds = f.sectionIds + sectionId) else f
        })
    }

    /** حذف هوية فقرة من مجلدها إن وُجدت (عند حذف فقرة من السكريبت). */
    fun removeSection(d: ScriptFolderDoc, sectionId: Long): ScriptFolderDoc =
        d.copy(folders = d.folders.map { f ->
            if (sectionId in f.sectionIds) f.copy(sectionIds = f.sectionIds - sectionId) else f
        })

    /**
     * ترتيب فقرة داخل مجلدها (delta ±1) — يعيد null إن لم يتحرك شيء.
     */
    fun moveSection(d: ScriptFolderDoc, sectionId: Long, delta: Int): ScriptFolderDoc? {
        val fi = d.folders.indexOfFirst { sectionId in it.sectionIds }
        if (fi < 0) return null
        val f = d.folders[fi]
        val si = f.sectionIds.indexOf(sectionId)
        val moved = ScheduleMath.moved(f.sectionIds, si, delta)
        if (moved === f.sectionIds) return null
        return d.copy(folders = d.folders.mapIndexed { k, fl ->
            if (k == fi) fl.copy(sectionIds = moved) else fl
        })
    }

    /** حذف فقرات مجلد من قائمة الفقرات الكاملة (عند حذف مجلد). */
    fun sectionsWithout(sections: List<ScriptSection>, ids: List<Long>): List<ScriptSection> {
        val set = ids.toHashSet()
        return sections.filter { it.id !in set }
    }

    /** فهرس الفقرة داخل مجلدها — لعرض الترقيم في الواجهة. */
    fun indexOfSection(d: ScriptFolderDoc, folderId: Long, sectionId: Long): Int =
        d.folders.firstOrNull { it.id == folderId }?.sectionIds?.indexOf(sectionId) ?: -1
}


/** حسابات نصية خالصة (قابلة للاختبار): عدد الكلمات وزمن القراءة التقديري. */
object ScriptStats {

    /** متوسط سرعة قراءة مذيّع بالعربية على الهواء (كلمة/دقيقة). */
    const val WORDS_PER_MINUTE = 130

    fun wordCount(text: String): Int =
        text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

    /** الزمن التقديري لقراءة النص بالثواني (تقريب لأعلى). */
    fun secondsFor(text: String): Long {
        val words = wordCount(text)
        if (words == 0) return 0L
        return (words * 60L + WORDS_PER_MINUTE - 1) / WORDS_PER_MINUTE
    }

    fun totalSeconds(sections: List<ScriptSection>): Long =
        sections.sumOf { secondsFor(it.body) }

    fun totalWords(sections: List<ScriptSection>): Int =
        sections.sumOf { wordCount(it.body) }
}
