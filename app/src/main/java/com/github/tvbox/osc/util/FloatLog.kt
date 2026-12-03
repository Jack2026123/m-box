package com.github.tvbox.osc.util

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.DocumentsContract
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import com.github.tvbox.osc.ui.floatlog.FloatLogView
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 悬浮日志：内存环形缓冲 + 宿主挂载管理。
 *
 * 日志来源在各门面处单点接入（DebugLogStore / SpiderDebug / LOG），
 * 统一 append 到这里；面板 FloatLogView 只读这里的快照。
 * 关闭时 append 只做一次 volatile 判断，不进锁、不攒数据。
 *
 * 3.75：落盘改为批量刷盘——append 只把格式化好的行推进待写队列，
 * 由一条后台刷盘线程攒 50 条或 500ms 刷一次（取先到者），不再每次
 * append 都开关一次文件；关掉时把余下的刷干净（清空时丢弃待写行）。
 * 落盘文件超过 2MB 自动截断，保留最新约 1MB（按行截）。
 */
object FloatLog {

    const val KEY_ENABLED = "float_log_enabled"

    private const val MAX_ENTRIES = 1500
    private const val MAX_BYTES = 512 * 1024

    /** 落盘文件：日志开着就不丢（重启不截断、条数/字节数不顶掉）；只有显式 clear() 才删。 */
    private const val PERSIST_FILE_NAME = "avbox_floatlog.txt"

    // 3.75：批量刷盘参数——攒 50 条或 500ms 刷一次（取先到者）。
    private const val FLUSH_BATCH_SIZE = 50
    private const val FLUSH_DELAY_MS = 500L
    // 3.75：待写队列安全上限（刷盘线程万一挂了也不让队列无限涨；超了丢最旧的）。
    private const val MAX_PENDING_LINES = 1000
    // 3.75：落盘文件上限——超过 2MB 自动截断，保留最新约 1MB（按行截）。
    private const val PERSIST_MAX_BYTES = 2L * 1024 * 1024
    private const val PERSIST_KEEP_BYTES = 1L * 1024 * 1024
    // 3.75：导出上限——文件超过 5MB 只导最新的 5MB 部分。
    private const val EXPORT_MAX_BYTES = 5L * 1024 * 1024

    class Entry(
        val seq: Long,
        val timeMillis: Long,
        val thread: String,
        val source: String,
        val tag: String?,
        val text: String,
    ) {
        /** 搜索匹配面：来源 + 标签 + 全文（含多行 JSON）。 */
        val searchText: String by lazy(LazyThreadSafetyMode.NONE) {
            val sb = StringBuilder(text.length + 32)
            sb.append(source)
            if (!tag.isNullOrEmpty()) sb.append(' ').append(tag)
            sb.append('\n').append(text)
            sb.toString().lowercase()
        }

        fun matches(lowerQuery: String): Boolean = searchText.contains(lowerQuery)
    }

    private val lock = Any()
    private val deque = ArrayDeque<Entry>()
    private var totalBytes = 0
    private var seqCounter = 0L

    /** 缓冲被清空时递增，面板据此整页重渲染。 */
    @Volatile
    var clearGeneration = 0L
        private set

    @Volatile
    private var enabled = false

    private var appRef: Application? = null
    private var hostRegistered = false

    // 3.75：批量刷盘状态。pendingLines 只存格式化好的行；persistLock 管队列
    // 与世代，persistWriteLock 管“写文件 / 删文件”互斥，两把锁不嵌套反向，
    // 不会死锁。persistGeneration 在 clear() 时递增，让已经取出但还没写的
    // 旧批次作废（不让清空后又把旧行写回来）。
    private val persistLock = Any()
    private val persistWriteLock = Any()
    private val pendingLines = ArrayDeque<String>()
    @Volatile
    private var persistGeneration = 0L
    @Volatile
    private var persistThread: HandlerThread? = null
    @Volatile
    private var persistHandler: Handler? = null
    // 是否已有一次刷盘在排队（只在 persistLock 内读写）。
    private var flushPending = false

    // 跨 Activity 保留的 UI 状态（球位置 / 是否展开 / 搜索词 / 面板位置）
    var uiExpanded = false

    /** 页签面板当前页签（0 控制台 / 1 接口 / 2 系统 / 3 Logcat），跨 Activity 复用；默认接口（与录像打开态一致）。 */
    var debugLogTab = 1
    var uiQuery: String? = null
    var ballOnLeft = false
    var ballTopPx = -1

    /** 1.43 球两者合一：松手停留的左边缘（-1 表示未保存过，走默认右边缘；左右半隐藏时可为负或超右界，至少露 16dp）；与 ballTopPx 一起跨 Activity 复用（纵向恒全露）。 */
    var ballLeftPx = -1

    /** 球贴边半隐藏（只露约 1/3）；仅左右边缘，上下不半隐藏。 */
    var ballHalfHidden = false
    var panelLeftPx = -1
    var panelTopPx = -1

    /** 「只看新增」锚点：只显示 seq 大于此值的条目；-1 表示看全部。 */
    var uiAnchorSeq = -1L

    private val overlays = HashMap<Activity, WeakReference<FloatLogView>>()

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (enabled) {
                attach(activity)
                scheduleRecheck(activity)
            }
        }

        // 不在 pause 时摘除：窗口还活着，摘它没道理；且摘除后恢复只剩 resume 里
        // 单发一次的 attach，瞬时 pause/resume 抖动（如首页内点分类 tab）一旦让
        // 那次 attach 落空，悬浮层就永久回不来。摘除只发生在 Activity 销毁时
        // （或功能被关掉走 detachAll）。
        override fun onActivityPaused(activity: Activity) {}

        override fun onActivityDestroyed(activity: Activity) {
            detach(activity)
            overlays.remove(activity)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    }

    fun init(app: Application) {
        appRef = app
        enabled = KV.get(KEY_ENABLED, false)
        if (enabled) registerHost()
    }

    fun isEnabled(): Boolean = enabled

    fun setEnabled(value: Boolean) {
        if (enabled == value && appRef != null) {
            if (value) attachToCurrent()
            return
        }
        enabled = value
        KV.put(KEY_ENABLED, value)
        if (value) {
            registerHost()
            attachToCurrent()
        } else {
            unregisterHost()
            detachAll()
            // 3.75：关掉时把待写行刷干净（后台线程还在，会执行这次刷盘）。
            flushPersistNow()
        }
    }

    private fun registerHost() {
        val app = appRef ?: return
        if (hostRegistered) return
        hostRegistered = true
        app.registerActivityLifecycleCallbacks(callbacks)
    }

    private fun unregisterHost() {
        val app = appRef ?: return
        if (!hostRegistered) return
        hostRegistered = false
        try {
            app.unregisterActivityLifecycleCallbacks(callbacks)
        } catch (ignored: Throwable) {
        }
    }

    private fun attachToCurrent() {
        try {
            val activity = AppManager.getInstance().currentActivity()
            if (activity != null && !activity.isFinishing) {
                attach(activity)
                scheduleRecheck(activity)
            }
        } catch (ignored: Throwable) {
        }
    }

    @Synchronized
    private fun attach(activity: Activity) {
        try {
            if (!enabled) return
            val decor = activity.window?.decorView as? ViewGroup ?: return
            val existing = overlays[activity]?.get()
            if (existing != null && existing.parent === decor) return
            val view = FloatLogView(activity)
            decor.addView(
                view,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            overlays[activity] = WeakReference(view)
        } catch (ignored: Throwable) {
            // 挂载失败不许抛进生命周期回调；scheduleRecheck 会再补一次
        }
    }

    /**
     * attach 自愈：resume 时的那次 attach 若因 decor 未就绪/异常落空，
     * 等 decor 贴上窗口后再复检一次——该 Activity 的 decor 里没有活着的
     * FloatLogView 就补挂。全程自吞异常，不进生命周期回调的异常通道。
     */
    private fun scheduleRecheck(activity: Activity) {
        try {
            val decor = activity.window?.decorView as? ViewGroup ?: return
            decor.post {
                try {
                    if (!enabled || activity.isFinishing) return@post
                    val current = activity.window?.decorView as? ViewGroup ?: return@post
                    val existing = overlays[activity]?.get()
                    if (existing == null || existing.parent !== current) attach(activity)
                } catch (ignored: Throwable) {
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    @Synchronized
    private fun detach(activity: Activity) {
        val view = overlays[activity]?.get() ?: return
        (view.parent as? ViewGroup)?.removeView(view)
    }

    @Synchronized
    private fun detachAll() {
        for ((_, ref) in overlays) {
            val view = ref.get() ?: continue
            (view.parent as? ViewGroup)?.removeView(view)
        }
        overlays.clear()
    }

    /** 仅在 synchronized(lock) 内使用：SimpleDateFormat 非线程安全。 */
    private val persistDateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.getDefault())

    private fun persistFile(): File? {
        return try {
            val app = appRef ?: return null
            File(app.filesDir, PERSIST_FILE_NAME)
        } catch (ignored: Throwable) {
            null
        }
    }

    /** 仅在 synchronized(lock) 内调用：把一条记录格式化成落盘行（只拼字符串，不碰文件）。 */
    private fun formatPersistLine(entry: Entry): String {
        val sb = StringBuilder()
        sb.append(persistDateFormat.format(java.util.Date(entry.timeMillis)))
        sb.append(" [").append(entry.source).append("]")
        if (!entry.tag.isNullOrEmpty()) sb.append(" ").append(entry.tag)
        sb.append(" ").append(entry.text).append("\n")
        return sb.toString()
    }

    // 3.75：批量刷盘。append 只把行推进队列就返回，文件 I/O 全在后台线程做。

    /** 刷盘线程（懒创建；创建失败返回 null，调用方直接丢行，不阻塞 append）。 */
    private fun ensurePersistHandler(): Handler? {
        persistHandler?.let { return it }
        synchronized(persistLock) {
            persistHandler?.let { return it }
            return try {
                val thread = HandlerThread("FloatLogPersist")
                thread.start()
                val handler = Handler(thread.looper)
                persistThread = thread
                persistHandler = handler
                handler
            } catch (ignored: Throwable) {
                null
            }
        }
    }

    private val flushRunnable = Runnable {
        synchronized(persistLock) { flushPending = false }
        flushPersistBatch()
    }

    /** 有待写行时确保一次刷盘在排队（500ms 后）；已在排队就不重复发。 */
    private fun schedulePersistFlush() {
        val handler = ensurePersistHandler() ?: return
        synchronized(persistLock) {
            if (flushPending) return
            flushPending = true
            handler.postDelayed(flushRunnable, FLUSH_DELAY_MS)
        }
    }

    /** 立即刷一次（关掉时用；已有排队时取消延时、改成立即执行）。 */
    private fun flushPersistNow() {
        val handler = persistHandler ?: return
        synchronized(persistLock) {
            if (pendingLines.isEmpty()) return
            handler.removeCallbacks(flushRunnable)
            flushPending = true
            handler.post(flushRunnable)
        }
    }

    /** 把一行推进待写队列；攒够 50 条立即刷，否则 500ms 后刷。 */
    private fun enqueuePersistLine(line: String) {
        val handler = ensurePersistHandler() ?: return // 刷盘线程建不起来就丢行，不阻塞
        var size = 0
        synchronized(persistLock) {
            pendingLines.addLast(line)
            while (pendingLines.size > MAX_PENDING_LINES) pendingLines.pollFirst()
            size = pendingLines.size
        }
        if (size >= FLUSH_BATCH_SIZE) flushPersistNow() else schedulePersistFlush()
    }

    /**
     * 3.75：后台刷盘（只在刷盘线程跑）。先把队列整批取出，再一次性写文件，
     * 写完顺手检查文件上限。失败静默（丢了就丢了），绝不抛回调用方。
     * 锁顺序：persistLock（取队列）→ persistWriteLock（写文件），
     * 写前再核对世代——clear() 若在取队之后跑过，本批直接作废。
     */
    private fun flushPersistBatch() {
        val batch: ArrayList<String>
        val gen: Long
        synchronized(persistLock) {
            if (pendingLines.isEmpty()) return
            batch = ArrayList(pendingLines)
            pendingLines.clear()
            gen = persistGeneration
        }
        synchronized(persistWriteLock) {
            if (gen != persistGeneration) return // 取队后被 clear() 过，旧行作废
            try {
                val file = persistFile() ?: return
                val sb = StringBuilder()
                for (line in batch) sb.append(line)
                java.io.FileOutputStream(file, true).use { it.write(sb.toString().toByteArray(Charsets.UTF_8)) }
                maybeTruncatePersistFile(file)
            } catch (ignored: Throwable) {
            }
        }
    }

    /**
     * 3.75：落盘文件超过 2MB 时截断，保留最新约 1MB（按行截，不截半行），
     * 文件头写一行截断说明。调用方须持有 persistWriteLock（与写盘/删文件互斥）。
     */
    private fun maybeTruncatePersistFile(file: File) {
        try {
            if (!file.exists() || file.length() <= PERSIST_MAX_BYTES) return
            val raf = RandomAccessFile(file, "r")
            try {
                raf.seek(file.length() - PERSIST_KEEP_BYTES)
                var b: Int
                do {
                    b = raf.read()
                } while (b != -1 && b != '\n'.code)
                val remaining = (raf.length() - raf.filePointer).toInt()
                val tail = ByteArray(remaining)
                if (remaining > 0) raf.readFully(tail)
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())
                    .format(Date(System.currentTimeMillis()))
                val note = stamp + " [system] 日志文件已截断，仅保留最新约 1MB\n"
                java.io.FileOutputStream(file, false).use { out ->
                    out.write(note.toByteArray(Charsets.UTF_8))
                    if (remaining > 0) out.write(tail)
                }
            } finally {
                try {
                    raf.close()
                } catch (ignored: Throwable) {
                }
            }
        } catch (ignored: Throwable) {
        }
    }

    /** append / appendDiag 共用：进内存环形缓冲 + 格式化后推进待写队列（不做文件 I/O）。 */
    private fun addEntry(source: String, tag: String?, body: String) {
        val line: String
        synchronized(lock) {
            val entry = Entry(++seqCounter, System.currentTimeMillis(), Thread.currentThread().name, source, tag, body)
            deque.addLast(entry)
            totalBytes += body.length + (tag?.length ?: 0) + 48
            while (deque.size > MAX_ENTRIES || totalBytes > MAX_BYTES) {
                val old = deque.pollFirst() ?: break
                totalBytes -= old.text.length + (old.tag?.length ?: 0) + 48
            }
            line = formatPersistLine(entry)
        }
        enqueuePersistLine(line)
    }

    @JvmStatic
    fun append(source: String, tag: String?, text: String?) {
        if (!enabled) return
        val body = text ?: return
        addEntry(source, tag, body)
    }

    /**
     * 诊断日志专用：不看 enabled 开关，永远记。给 DiagLog 用——
     * release 下 R8 会删掉 LOG / android.util.Log 调用，诊断日志走这里
     * 才能进悬浮日志面板和 avbox_floatlog.txt。内容和 append 完全一样，
     * 只是不判断开关。（3.75：同样走批量刷盘通道。）
     */
    @JvmStatic
    fun appendDiag(source: String, tag: String?, text: String?) {
        val body = text ?: return
        addEntry(source, tag, body)
    }

    fun clear() {
        synchronized(lock) {
            deque.clear()
            totalBytes = 0
            clearGeneration++
        }
        // 3.75：丢弃待写队列的旧行并递增世代（已取出但还没写的旧批作废）；
        // 再与刷盘写互斥地删文件，避免删完又被旧批写回来。
        synchronized(persistLock) {
            pendingLines.clear()
            persistGeneration++
        }
        synchronized(persistWriteLock) {
            try {
                persistFile()?.delete()
            } catch (ignored: Throwable) {
            }
        }
    }

    fun snapshot(): List<Entry> {
        synchronized(lock) {
            return ArrayList(deque)
        }
    }

    fun exportText(): String {
        val file = try {
            persistFile()
        } catch (ignored: Throwable) {
            null
        }
        if (file != null && file.exists() && file.length() > 0L) {
            try {
                val (text, count, partial) = readPersistFileForExport(file)
                if (count > 0) {
                    val sb = StringBuilder()
                    sb.append("AVBox运行日志，共").append(count).append("条")
                    if (partial) sb.append("（仅导出最新部分）")
                    sb.append("\n").append(text)
                    return sb.toString()
                }
            } catch (ignored: Throwable) {
            }
        }
        val entries = snapshot()
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.getDefault())
        val sb = StringBuilder()
        sb.append("AVBox运行日志，共").append(entries.size).append("条\n")
        for (entry in entries) {
            sb.append(format.format(java.util.Date(entry.timeMillis)))
            sb.append(" [").append(entry.source).append("]")
            if (!entry.tag.isNullOrEmpty()) sb.append(" ").append(entry.tag)
            sb.append(" ").append(entry.text).append("\n")
        }
        return sb.toString()
    }

    /**
     * 3.75：流式读落盘文件（不整文件读进内存）。文件超过 5MB 时只读最新
     * 的 5MB（按行对齐），返回（文本，带时间戳的行数，是否只导了部分）。
     */
    private fun readPersistFileForExport(file: File): Triple<String, Int, Boolean> {
        val partial = file.length() > EXPORT_MAX_BYTES
        val sb = StringBuilder()
        var count = 0
        val stamp = Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3} ")
        if (!partial) {
            BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (stamp.containsMatchIn(line)) count++
                    sb.append(line).append('\n')
                    line = reader.readLine()
                }
            }
        } else {
            FileInputStream(file).use { fis ->
                var toSkip = file.length() - EXPORT_MAX_BYTES
                while (toSkip > 0) {
                    val skipped = fis.skip(toSkip)
                    if (skipped <= 0) break
                    toSkip -= skipped
                }
                // 跳过不完整的首行（按字节找换行；UTF-8 里换行字节不会出现在多字节字符内）。
                var b = fis.read()
                while (b != -1 && b != '\n'.code) {
                    b = fis.read()
                }
                BufferedReader(InputStreamReader(fis, Charsets.UTF_8)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        if (stamp.containsMatchIn(line)) count++
                        sb.append(line).append('\n')
                        line = reader.readLine()
                    }
                }
            }
        }
        return Triple(sb.toString(), count, partial)
    }

    fun currentSeq(): Long = synchronized(lock) { seqCounter }

    // 1.76：日志下载路径自选——文件夹图标选目录，下载按钮存到该目录。
    const val REQ_PICK_LOG_FOLDER = 9001
    private const val KEY_LOG_FOLDER_URI = "float_log_folder_uri"

    fun logFolderUriString(): String = KV.get(KEY_LOG_FOLDER_URI, "") ?: ""

    fun logFolderDisplayName(context: android.content.Context): String {
        val uriStr = logFolderUriString()
        if (uriStr.isEmpty()) return "默认（应用日志目录）"
        return try {
            val uri = Uri.parse(uriStr)
            DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').ifEmpty { uriStr }
        } catch (e: Throwable) {
            uriStr
        }
    }

    fun pickLogFolder(activity: Activity) {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                )
            }
            activity.startActivityForResult(intent, REQ_PICK_LOG_FOLDER)
        } catch (e: Throwable) {
            Toast.makeText(activity, "打不开文件夹选择器", Toast.LENGTH_SHORT).show()
        }
    }

    // BaseActivity.onActivityResult 转发到这里；返回 true 表示已处理。
    fun onFolderPickResult(requestCode: Int, resultCode: Int, data: Intent?, context: android.content.Context): Boolean {
        if (requestCode != REQ_PICK_LOG_FOLDER) return false
        if (resultCode != Activity.RESULT_OK) return true
        val uri = data?.data ?: return true
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            KV.put(KEY_LOG_FOLDER_URI, uri.toString())
            Toast.makeText(context, "日志下载目录已设为：" + logFolderDisplayName(context), Toast.LENGTH_LONG).show()
        } catch (e: Throwable) {
            Toast.makeText(context, "设置下载目录失败", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    // 把日志文本存到自选目录（SAF）或默认目录，返回给用户看的路径说明，失败返回 null。
    fun saveLogText(context: android.content.Context, text: String): String? {
        val name = "avbox_log_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date()) + ".txt"
        // 先试自选目录（SAF）。
        val uriStr = logFolderUriString()
        if (uriStr.isNotEmpty()) {
            try {
                val treeUri = Uri.parse(uriStr)
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri),
                )
                val docUri = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentUri,
                    "text/plain",
                    name,
                )
                if (docUri != null) {
                    context.contentResolver.openOutputStream(docUri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    }
                    return logFolderDisplayName(context) + "/" + name
                }
            } catch (e: Throwable) {
                // 权限丢了就清掉自选目录，落到默认目录。
                KV.delete(KEY_LOG_FOLDER_URI)
            }
        }
        // 默认目录：应用外部文件 logs/。
        return try {
            val base = context.getExternalFilesDir(null) ?: return null
            val dir = File(base, "logs")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, name)
            out.writeText(text, Charsets.UTF_8)
            out.absolutePath
        } catch (e: Throwable) {
            null
        }
    }

    /** 落盘文件字节数（页签面板底部“共 N 条 · M B”里的 M）；文件不存在时为 0。 */
    fun persistBytes(): Long {
        return try {
            val f = persistFile()
            if (f != null && f.exists()) f.length() else 0L
        } catch (ignored: Throwable) {
            0L
        }
    }

    /** 内存缓冲字节数（落盘文件不存在时的回退）。 */
    fun memoryBytes(): Long = synchronized(lock) { totalBytes.toLong() }

    /**
     * 从外部（设置“日志调试”入口）打开页签式日志面板。
     * 已挂载时直接展开；未挂载时先挂载（新建视图按 uiExpanded=true 直接展开）。
     */
    fun openPanel() {
        uiExpanded = true
        try {
            val activity = AppManager.getInstance().currentActivity() ?: return
            if (activity.isFinishing) return
            val view = overlays[activity]?.get()
            if (view != null && view.parent != null) {
                view.showPanel()
            } else {
                attach(activity)
            }
        } catch (ignored: Throwable) {
        }
    }
}
