package com.wittrplayer.app.rig

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.sqlite.db.SimpleSQLiteQuery
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RigEntryPoint {
    fun database(): WittrPlayerDatabase
    fun settings(): DataStore<Preferences>
}

/**
 * The hook of the workflow tests (docs/WORKFLOW_TESTS.md). It exists only in the "workflow" build, which has an app ID of its own and
 * is never given to users. It only reads: the rig asks for the state of the app over a socket on the device itself and gets it as JSON.
 * Everything the rig does to the app, it does from outside, as a user or as Android would.
 *
 * One line in, one line out: "ping" (is the main thread alive), "ui" (what is on screen), "state" (the database, the settings, the
 * files, and what is on screen).
 */
class RigHook : ContentProvider() {

    override fun onCreate(): Boolean {
        val app = context!!.applicationContext
        thread(isDaemon = true, name = "rig-hook") {
            runCatching {
                // 127.0.0.1 by number: "the loopback address" is the IPv6 one on Android 8, where adb does not look
                ServerSocket(PORT, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).use { server ->
                    while (true) server.accept().use { socket ->
                        runCatching {
                            socket.soTimeout = 10_000
                            val command = socket.getInputStream().bufferedReader().readLine().orEmpty().trim()
                            val answer = runCatching { answer(app, command) }.getOrElse { JSONObject().put("error", it.toString()) }
                            socket.getOutputStream().write((answer.toString() + "\n").toByteArray())
                        }
                    }
                }
            }
        }
        return true
    }

    private fun answer(app: Context, command: String): JSONObject = when (command) {
        "ping" -> JSONObject().put("alive", onMain { true } == true)
        "ui" -> JSONObject().put("ui", ui())
        "state" -> state(app).put("ui", ui())
        else -> JSONObject().put("error", "unknown command")
    }

    // ── The database, the settings and the files ─────────────────────────────

    private fun state(app: Context): JSONObject {
        val entry = EntryPointAccessors.fromApplication(app, RigEntryPoint::class.java)
        val db = entry.database()
        val tables = JSONObject()
        val names = db.query(SimpleSQLiteQuery("SELECT name FROM sqlite_master WHERE type = 'table'")).use { cursor ->
            generateSequence { if (cursor.moveToNext()) cursor.getString(0) else null }.toList()
        }.filter { it != "android_metadata" && it != "room_master_table" && !it.startsWith("sqlite_") && "_fts" !in it }
        for (name in names) tables.put(name, db.query(SimpleSQLiteQuery("SELECT * FROM `$name`")).use(::rows))
        val settings = JSONObject()
        for ((key, value) in runBlocking { entry.settings().data.first() }.asMap()) {
            settings.put(key.name, if (value is Set<*>) JSONArray(value.map { it.toString() }.sorted()) else value)
        }
        val files = JSONArray()
        fun list(root: File?, name: String) {
            root?.walkTopDown()?.filter { it.isFile }?.forEach {
                val path = it.relativeTo(root).invariantSeparatorsPath
                // Android's own and the libraries' files say nothing about episodes
                if (name != "int" || !(path.startsWith("datastore/") || path.startsWith("profile"))) {
                    files.put(JSONObject().put("path", "$name/$path").put("size", it.length()))
                }
            }
        }
        list(app.filesDir, "int")
        list(app.getExternalFilesDir(null), "ext")
        val free = runCatching { StatFs((app.getExternalFilesDir(null) ?: app.filesDir).path).availableBytes }.getOrDefault(-1L)
        return JSONObject().put("tables", tables).put("settings", settings).put("files", files).put("free", free)
            .put("now", System.currentTimeMillis())
    }

    private fun rows(cursor: Cursor): JSONArray {
        val rows = JSONArray()
        while (cursor.moveToNext()) {
            val row = JSONObject()
            for (i in 0 until cursor.columnCount) when (cursor.getType(i)) {
                Cursor.FIELD_TYPE_INTEGER -> row.put(cursor.getColumnName(i), cursor.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> row.put(cursor.getColumnName(i), cursor.getDouble(i))
                Cursor.FIELD_TYPE_STRING -> row.put(cursor.getColumnName(i), cursor.getString(i).take(300))
                else -> {}   // null and blobs are left out
            }
            rows.put(row)
        }
        return rows
    }

    // ── What is on screen ────────────────────────────────────────────────────

    private fun <T> onMain(what: () -> T): T? {
        var result: T? = null
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { result = runCatching(what).getOrNull(); done.countDown() }
        return if (done.await(8, TimeUnit.SECONDS)) result else null
    }

    /** Every window of the app with its Compose nodes, or "frozen" when the main thread did not answer in time. */
    private fun ui(): JSONObject = onMain {
        val windows = JSONArray()
        for (root in roots()) {
            val nodes = JSONArray()
            val at = IntArray(2)
            val inWindow = IntArray(2)
            fun find(view: View) {
                if (view is ViewRootForTest) {
                    view.getLocationOnScreen(at)
                    // Compose counts from the window, and so has the shift already with which Android 8 lifts a dialog above the keyboard
                    view.getLocationInWindow(inWindow)
                    for (i in 0..1) at[i] -= inWindow[i]
                    add(view.semanticsOwner.unmergedRootSemanticsNode, -1, at[0], at[1], nodes)
                } else if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))
            }
            find(root)
            root.getLocationOnScreen(at)
            windows.put(
                JSONObject().put("focus", root.hasWindowFocus()).put("x", at[0]).put("y", at[1]).put("w", root.width).put("h", root.height)
                    .put("nodes", nodes)
            )
        }
        JSONObject().put("windows", windows)
    } ?: JSONObject().put("frozen", true)

    @Suppress("UNCHECKED_CAST")
    private fun roots(): List<View> =
        if (Build.VERSION.SDK_INT >= 29) WindowInspector.getGlobalWindowViews()
        else runCatching {
            val global = Class.forName("android.view.WindowManagerGlobal")
            val instance = global.getMethod("getInstance").invoke(null)
            (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        }.getOrDefault(emptyList())

    private fun add(node: SemanticsNode, parent: Int, x: Int, y: Int, into: JSONArray) {
        // Not placed: laid out for later, such as a panel that is closed. It is not on screen
        if (!node.layoutInfo.isPlaced) return
        val config = node.config
        val bounds = node.boundsInWindow
        val json = JSONObject().put("p", parent)
            .put("b", JSONArray(listOf(bounds.left.toInt() + x, bounds.top.toInt() + y, bounds.right.toInt() + x, bounds.bottom.toInt() + y)))
        config.getOrNull(SemanticsProperties.Text)?.let { texts -> json.put("text", texts.joinToString("\n") { it.text }) }
        config.getOrNull(SemanticsProperties.EditableText)?.let { json.put("text", it.text).put("edit", true) }
        config.getOrNull(SemanticsProperties.ContentDescription)?.let { json.put("desc", it.joinToString("\n")) }
        config.getOrNull(SemanticsProperties.TestTag)?.let { json.put("tag", it) }
        config.getOrNull(SemanticsProperties.Role)?.let { json.put("role", it.toString()) }
        config.getOrNull(SemanticsProperties.ToggleableState)?.let { json.put("toggle", it.toString()) }
        config.getOrNull(SemanticsProperties.Selected)?.let { json.put("selected", it) }
        config.getOrNull(SemanticsProperties.StateDescription)?.let { json.put("stateText", it) }
        config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.let { json.put("progress", it.current.toDouble()) }
        if (config.contains(SemanticsProperties.Disabled)) json.put("off", true)
        if (config.contains(SemanticsProperties.IsDialog)) json.put("dialog", true)
        if (config.contains(SemanticsProperties.IsPopup)) json.put("popup", true)
        if (config.contains(SemanticsActions.OnClick)) json.put("click", true)
        if (config.contains(SemanticsActions.OnLongClick)) json.put("long", true)
        if (config.isMergingSemanticsOfDescendants) json.put("merge", true)
        config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let {
            json.put("scroll", JSONArray(listOf(it.value().toDouble(), it.maxValue().toDouble())))
        }
        config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)?.let {
            json.put("scrollX", JSONArray(listOf(it.value().toDouble(), it.maxValue().toDouble())))
        }
        if (bounds.width > 0 && bounds.height > 0 && !json.has("edit")) broken(node)?.let { json.put("broken", it) }
        val index = into.length()
        into.put(json)
        for (child in node.children) add(child, index, x, y, into)
    }

    /**
     * A word that goes on at the next line, such as "Download" and "s": a line ends with a letter or digit and the next one starts with
     * one. The same test as `brokenWords` of the device tests. A word of 20 letters or more fits on no line of a narrow phone.
     */
    private fun broken(node: SemanticsNode): String? {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        for (layout in layouts) {
            val text = layout.layoutInput.text.text
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line)
                if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) {
                    val start = text.take(end).indexOfLast { !it.isLetterOrDigit() } + 1
                    val stop = (end until text.length).firstOrNull { !text[it].isLetterOrDigit() } ?: text.length
                    if (stop - start < 20) return "\"${text.take(120)}\" breaks after \"${text.substring(layout.getLineStart(line), end).takeLast(40)}\""
                }
            }
        }
        return null
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    companion object {
        /** On the device itself only. The rig reaches it with `adb forward`. */
        const val PORT = 47836
    }
}
