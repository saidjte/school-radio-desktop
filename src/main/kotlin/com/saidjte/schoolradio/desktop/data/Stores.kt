package com.saidjte.schoolradio.desktop.data

import java.io.File

/**
 * مخزن سكريبت المذيع: تحميل/حفظ script.json ذريًا مع تعقيم الحقول
 * بعد القراءة (حماية من ملف تالف أو ناقص).
 *
 * v0.57.0 — المجلدات: كل فقرة تقبع داخل مجلد (برنامج). تُحفظ المجلدات في
 * ملف script-folders.json منفصل عن فقرات script.json القديم، فتظل ملفات
 * النسخ القديمة تُقرأ كما هي بلا هجرة (فقرات بلا مجلدات = مجلد افتراضي
 * واحد يضمها). المجلد النشط هو ما تعرضه صفحة السكريبت.
 */
class ScriptStore(private val file: File) {

    private var nextId: Long = 1L
    private var doc: ScriptDoc = load()
    private var foldersDoc: ScriptFolderDoc = loadFolders()

    private fun load(): ScriptDoc {
        val d = Json.load(file, ScriptDoc())
        val safe = d.copy(
            sections = d.sections.mapNotNull { s ->
                if (s.id <= 0L) null else s.copy(title = s.title ?: "", body = s.body ?: "")
            }
        )
        nextId = (safe.sections.maxOfOrNull { it.id } ?: 0L) + 1L
        return safe
    }

    /**
     * تحميل المجلدات: ملف منفصل، وإن لم يوجد (أول تشغيل بعد الترقية) تُبنى
     * المجلدات من الفقرات الحالية — فقرات موجودة تدخل مجلدًا افتراضيًا
     * واحدًا، وسكريبت فارغ يبدأ بلا مجلدات (أول مجلد يُنشئه المستخدم).
     */
    private fun loadFolders(): ScriptFolderDoc {
        val f = File(file.parentFile, "script-folders.json")
        val saved = Json.load(f, ScriptFolderDoc())
        var d = if (saved.folders.isEmpty()) ScriptFolderMath.fromSections(doc.sections)
        else saved
        // تعقيم: هويات فقرات ماتت (حُذفت) تُنزع من المجلدات، والمجلد النشط
        // يجب أن يشير إلى مجلد موجود
        val alive = doc.sections.map { it.id }.toHashSet()
        val cleaned = d.folders.map { fl -> fl.copy(sectionIds = fl.sectionIds.filter { it in alive }) }
            .filter { fl -> fl.id > 0L && fl.name.isNotBlank() }
        d = d.copy(
            folders = cleaned,
            activeFolderId = d.activeFolderId?.takeIf { id -> cleaned.any { it.id == id } }
                ?: cleaned.firstOrNull()?.id,
            nextFolderId = maxOf(d.nextFolderId, (cleaned.maxOfOrNull { it.id } ?: 0L) + 1L)
        )
        return d
    }

    private fun persistFolders() {
        Json.save(File(file.parentFile, "script-folders.json"), foldersDoc)
    }

    // ================= المجلدات (v0.57.0) =================

    fun folders(): List<ScriptFolder> = foldersDoc.folders
    fun activeFolderId(): Long? = foldersDoc.activeFolderId
    fun activeFolder(): ScriptFolder? = foldersDoc.folders.firstOrNull { it.id == foldersDoc.activeFolderId }

    /** فقرات المجلد النشط بالترتيب. */
    fun activeFolderSections(): List<ScriptSection> {
        val active = foldersDoc.activeFolderId ?: return emptyList()
        return ScriptFolderMath.sectionsOf(foldersDoc, doc.sections, active)
    }

    /** فقرات مجلد محدد بالترتيب — لعرض برامج كاملة عند الربط بالجدول. */
    fun folderSections(folderId: Long): List<ScriptSection> =
        ScriptFolderMath.sectionsOf(foldersDoc, doc.sections, folderId)

    fun createFolder(name: String): ScriptFolder? {
        val res = ScriptFolderMath.addFolder(foldersDoc, name) ?: return null
        foldersDoc = res.first
        persistFolders()
        return res.second
    }

    fun renameFolder(id: Long, name: String): Boolean {
        val d = ScriptFolderMath.renameFolder(foldersDoc, id, name) ?: return false
        foldersDoc = d
        persistFolders()
        return true
    }

    /**
     * حذف مجلد وفقراته معًا — يعيد هويات الفقرات المحذوفة (لتنظيف الربط
     * في الجدول إن لزم). آخر مجلد لا يُحذف.
     */
    fun deleteFolder(id: Long): List<Long>? {
        val res = ScriptFolderMath.deleteFolder(foldersDoc, id) ?: return null
        foldersDoc = res.first
        doc = doc.copy(sections = ScriptFolderMath.sectionsWithout(doc.sections, res.second))
        persist()
        persistFolders()
        return res.second
    }

    fun setActiveFolder(id: Long): Boolean {
        val d = ScriptFolderMath.setActive(foldersDoc, id) ?: return false
        foldersDoc = d
        persistFolders()
        return true
    }

    /** نقل فقرة إلى مجلد (من مجلدها السابق إن كانت في واحد). */
    fun assignSectionToFolder(sectionId: Long, folderId: Long): Boolean {
        val d = ScriptFolderMath.assignSection(foldersDoc, sectionId, folderId) ?: return false
        foldersDoc = d
        persistFolders()
        return true
    }

    fun sections(): List<ScriptSection> = doc.sections

    fun add(title: String, body: String): ScriptSection {
        val s = ScriptSection(nextId++, title.trim(), body.trim())
        doc = doc.copy(sections = doc.sections + s)
        // لا مجلدات بعد (سكريبت قديم بلا مجلد أو بداية نظيفة): الفقرات كلها
        // تُلف في المجلد الافتراضي فورًا — لا فقرة تُضاف خارج المجلدات أبدًا
        // وإلا صارت غير مرئية بعد إنشاء أول مجلد
        foldersDoc = if (foldersDoc.folders.isEmpty()) ScriptFolderMath.fromSections(doc.sections)
        else ScriptFolderMath.appendToActive(foldersDoc, s.id)
        persist()
        persistFolders()
        return s
    }

    /**
     * إضافة فقرات دفعة واحدة (قوالب السكريبت v0.30.0): حفظ واحد في النهاية
     * فلا يُكتب الملف لكل فقرة، والمعرفات تُسند هنا من العداد المتراكم.
     */
    fun addAll(items: List<Pair<String, String>>): List<ScriptSection> {
        if (items.isEmpty()) return emptyList()
        val added = items.map { ScriptSection(nextId++, it.first.trim(), it.second.trim()) }
        doc = doc.copy(sections = doc.sections + added)
        // القوالب: الفقرات المولّدة تدخل المجلد النشط بالترتيب (v0.57.0)
        var fd = foldersDoc
        added.forEach { fd = ScriptFolderMath.appendToActive(fd, it.id) }
        foldersDoc = fd
        persist()
        persistFolders()
        return added
    }

    /** تفريغ السكريبت كاملًا (تطبيق قالب بالاستبدال) — المجلدات تُفرَّغ معه. */
    fun clear() {
        if (doc.sections.isEmpty()) return
        doc = doc.copy(sections = emptyList())
        foldersDoc = foldersDoc.copy(folders = foldersDoc.folders.map { it.copy(sectionIds = emptyList()) })
        persist()
        persistFolders()
    }

    fun update(id: Long, title: String, body: String): Boolean {
        val i = doc.sections.indexOfFirst { it.id == id }
        if (i < 0) return false
        doc = doc.copy(
            sections = doc.sections.mapIndexed { k, s ->
                if (k == i) s.copy(title = title.trim(), body = body.trim()) else s
            }
        )
        persist()
        return true
    }

    fun delete(id: Long): Boolean {
        if (doc.sections.none { it.id == id }) return false
        doc = doc.copy(sections = doc.sections.filter { it.id != id })
        foldersDoc = ScriptFolderMath.removeSection(foldersDoc, id)
        persist()
        persistFolders()
        return true
    }

    fun move(id: Long, delta: Int): Boolean {
        // v0.57.0: الترتيب داخل المجلد — والقائمة الكاملة تُعاد بناءها بترتيب
        // المجلدات كي يظل عقد sections() صادقًا (الترتيب البصري = ترتيب البيانات)
        val d = ScriptFolderMath.moveSection(foldersDoc, id, delta)
        if (d == null) {
            // فقرة غير مصنّفة (بلا مجلد) تحتفظ بالسلوك القديم على القائمة الكاملة
            val i = doc.sections.indexOfFirst { it.id == id }
            if (i < 0) return false
            val moved = ScheduleMath.moved(doc.sections, i, delta)
            if (moved === doc.sections) return false
            doc = doc.copy(sections = moved)
            persist()
            return true
        }
        foldersDoc = d
        rebuildSectionsFromFolders()
        persist()
        persistFolders()
        return true
    }

    /**
     * إعادة بناء القائمة الكاملة بترتيب المجلدات (المجلد النشط أولًا ثم البقية):
     * الفقرة غير المصنّفة (لا تُوجد عادةً) تُلحق بالذيل. هكذا sections() تعكس
     * دومًا ما يراه المستخدم في الواجهة.
     */
    private fun rebuildSectionsFromFolders() {
        val byId = doc.sections.associateBy { it.id }
        val ordered = mutableListOf<ScriptSection>()
        val filed = mutableSetOf<Long>()
        fun appendFolder(ids: List<Long>) {
            ids.forEach { id ->
                byId[id]?.let { ordered.add(it); filed.add(id) }
            }
        }
        foldersDoc.activeFolderId?.let { active ->
            foldersDoc.folders.firstOrNull { it.id == active }?.let { appendFolder(it.sectionIds) }
        }
        foldersDoc.folders.filter { it.id != foldersDoc.activeFolderId }.forEach { appendFolder(it.sectionIds) }
        // غير المصنّفات تُلحق بالذيل (لا تُفقد)
        doc.sections.forEach { if (it.id !in filed) ordered.add(it) }
        doc = doc.copy(sections = ordered)
    }

    /**
     * استعادة فقرات محفوظة كما كانت (تراجع/إعادة عام v0.39.0): اللقطة المعادة
     * هي بنية الفقرات نفسها بمعرفاتها، فيصير السكريبت نصًّا كما كان قبل التغيير
     * تمامًا. لقطة فارغة تعيد كون السكريبت فارغًا، والمعرّف التراكمي لا يرجع
     * للخلف أبدًا فلا تصادم معرّفات بعد الاستعادة.
     * v0.57.0: المجلدات تُنظَّف من هويات الفقرات التي لم تعد موجودة.
     */
    fun restoreSections(sections: List<ScriptSection>) {
        val safe = sections
            .filter { it.id > 0L }
            .map { it.copy(title = it.title ?: "", body = it.body ?: "") }
        nextId = maxOf(nextId, (safe.maxOfOrNull { it.id } ?: 0L) + 1L)
        doc = doc.copy(sections = safe)
        val alive = safe.map { it.id }.toHashSet()
        foldersDoc = foldersDoc.copy(
            folders = foldersDoc.folders.map { f -> f.copy(sectionIds = f.sectionIds.filter { it in alive }) }
        )
        persist()
        persistFolders()
    }

    private fun persist() {
        Json.save(file, doc)
    }
}

/**
 * مخزن جدولة الفقرات: تحميل/حفظ schedule.json ذريًا مع تعقيم الأنواع
 * غير المعروفة (enum أجنبي → SPEECH).
 */
class ScheduleStore(private val file: File) {

    private var nextId: Long = 1L
    private var doc: ScheduleDoc = load()

    private fun load(): ScheduleDoc {
        val d = Json.load(file, ScheduleDoc())
        val safe = d.copy(
            items = d.items.mapNotNull { it ->
                if (it.id <= 0L) null
                else it.copy(
                    title = it.title ?: "",
                    kind = it.kind ?: SegmentKind.SPEECH,
                    plannedSeconds = (it.plannedSeconds ?: 0L).coerceAtLeast(0L),
                    mediaPath = it.mediaPath,
                    note = it.note ?: "",
                    scriptSectionId = it.scriptSectionId?.takeIf { id -> id > 0L }
                )
            }
        )
        nextId = (safe.items.maxOfOrNull { it.id } ?: 0L) + 1L
        return safe
    }

    fun items(): List<ScheduleItem> = doc.items
    fun episodeStartMinutes(): Int? = doc.episodeStartMinutes

    fun setEpisodeStart(minutes: Int?) {
        doc = doc.copy(episodeStartMinutes = minutes)
        persist()
    }

    fun add(
        title: String,
        kind: SegmentKind,
        plannedSeconds: Long,
        mediaPath: String?,
        note: String,
        scriptSectionId: Long? = null
    ): ScheduleItem {
        val item = ScheduleItem(
            nextId++, title.trim(), kind,
            plannedSeconds.coerceAtLeast(0L), mediaPath,
            note.trim(), scriptSectionId?.takeIf { it > 0L }
        )
        doc = doc.copy(items = doc.items + item)
        persist()
        return item
    }

    fun update(
        id: Long,
        title: String,
        kind: SegmentKind,
        plannedSeconds: Long,
        mediaPath: String?,
        note: String,
        scriptSectionId: Long? = null
    ): Boolean {
        val i = doc.items.indexOfFirst { it.id == id }
        if (i < 0) return false
        doc = doc.copy(
            items = doc.items.mapIndexed { k, s ->
                if (k == i) s.copy(
                    title = title.trim(),
                    kind = kind,
                    plannedSeconds = plannedSeconds.coerceAtLeast(0L),
                    mediaPath = mediaPath,
                    note = note.trim(),
                    scriptSectionId = scriptSectionId?.takeIf { it > 0L }
                ) else s
            }
        )
        persist()
        return true
    }

    fun delete(id: Long): Boolean {
        if (doc.items.none { it.id == id }) return false
        doc = doc.copy(items = doc.items.filter { it.id != id })
        persist()
        return true
    }

    fun move(id: Long, delta: Int): Boolean {
        val i = doc.items.indexOfFirst { it.id == id }
        if (i < 0) return false
        val moved = ScheduleMath.moved(doc.items, i, delta)
        if (moved === doc.items) return false
        doc = doc.copy(items = moved)
        persist()
        return true
    }

    private fun persist() {
        Json.save(file, doc)
    }
}
