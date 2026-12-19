package app.calm.notes.editor

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import app.calm.notes.core.AssetCache
import app.calm.notes.core.RowPatch
import app.calm.notes.core.jsonOf
import app.calm.notes.core.parseObject
import app.calm.notes.core.str
import app.calm.notes.data.Bookmarks
import app.calm.notes.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.ByteArrayInputStream

/*
 * Hosting the shared editor (Calm Notes/editor, built to one script) in a WebView.
 *
 * Why a WebView: the block editor is a large piece of TypeScript (ProseMirror,
 * slash menu, Markdown paste, Mermaid …) that the Mac uses too. Writing it a
 * second time in Compose would mean two editors that slowly disagree about the
 * same documents. The native app keeps everything around it (tree, databases,
 * toolbar, sync) and talks to the editor with small JSON messages (spec §12):
 *
 *   Kotlin → editor   window.calmEditor.receive(json)   init, applyRemote, setTheme, command, response …
 *   editor → Kotlin   window.CalmBridge.post(json)      ready, mutations, openPage, selection, request …
 *
 * Files are served from https://appassets.androidplatform.net (WebViewAssetLoader):
 *   /assets/editor/…        the bundle in the APK (assets/editor, copied in by Gradle)
 *   /notes-assets/{sha256}  pictures: the phone's asset cache, fetched from the server once
 * so the page has an ordinary https origin and nothing loads from the internet.
 */

const val APP_ORIGIN = "https://appassets.androidplatform.net"
const val ASSET_URL_TEMPLATE = "$APP_ORIGIN/notes-assets/{sha256}"

/** What the toolbar shows: the caret's block and what it may do (the editor's `selection` message). */
data class EditorSelection(
    val blockId: String? = null,
    val blockType: String = "title",
    val canIndent: Boolean = false,
    val canOutdent: Boolean = false,
    val canMoveUp: Boolean = false,
    val canMoveDown: Boolean = false,
    /** The inline marks on at the caret ("b", "i", "u", "s", "c"). */
    val marks: Set<String> = emptySet(),
)

object NotesWebViews {
    /** Serves the bundle and the asset cache to a WebView (both editor and views pages). */
    fun assetLoader(context: Context, repo: Repository): WebViewAssetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .addPathHandler("/notes-assets/") { path ->
            // Called on a WebView background thread, so a (one-time) download may block here.
            val sha = path.substringBefore('?')
            val bytes = if (AssetCache.isSha256(sha)) repo.assetBytes(sha) else null
            if (bytes == null) WebResourceResponse("text/plain", "utf-8", 404, "Not cached", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            else WebResourceResponse(repo.assetMime(sha), null, ByteArrayInputStream(bytes))
        }
        .build()

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView, loader: WebViewAssetLoader) {
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = false
        // Nothing but our own origin: no file:// and no content:// access.
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // A tapped link in a note opens in the browser, never inside the editor.
                if (request.url.host != "appassets.androidplatform.net") {
                    runCatching {
                        view.context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, request.url)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    return true
                }
                return false
            }
        }
    }

    /** A JSON string as a JavaScript string literal (JSON strings are valid JS strings). */
    fun jsString(json: String): String = JsonPrimitive(json).toString()
}

/**
 * One page's editor: the bridge between a WebView running the editor bundle and
 * the repository. Owned by the page screen; [destroy] it when the page closes.
 */
class EditorHost(
    private val web: WebView,
    private val repo: Repository,
    private val pageId: String,
    private var theme: String,
    private val onOpenPage: (String) -> Unit,
    private val onSelection: (EditorSelection) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var ready = false

    /** Called by the editor's JavaScript, on a WebView binder thread. */
    @JavascriptInterface
    fun post(json: String) {
        val msg = runCatching { parseObject(json) }.getOrNull() ?: return
        main.post { handle(msg) }
    }

    @SuppressLint("JavascriptInterface")
    fun attach() {
        web.addJavascriptInterface(this, "CalmBridge")
        web.loadUrl("$APP_ORIGIN/assets/editor/index.html")
    }

    private fun send(message: JsonObject) {
        if (!ready && message.str("type") != "init") return
        web.evaluateJavascript("window.calmEditor && window.calmEditor.receive(${NotesWebViews.jsString(message.toString())})", null)
    }

    private fun handle(msg: JsonObject) {
        when (msg.str("type")) {
            "ready" -> scope.launch { init() }
            "mutations" -> {
                val patches = (msg["mutations"] as? JsonArray ?: return).mapNotNull { e ->
                    val o = e as? JsonObject ?: return@mapNotNull null
                    RowPatch(o.str("table") ?: return@mapNotNull null, o.str("row_id") ?: return@mapNotNull null, o.str("op") ?: "upsert", o["fields"] as? JsonObject ?: JsonObject(emptyMap()))
                }
                // Saved to Room right away (row + outbox, one transaction).
                repo.applyEditorPatches(patches)
            }
            "openPage" -> msg.str("id")?.let(onOpenPage)
            "selection" -> onSelection(
                EditorSelection(
                    blockId = msg.str("blockId"), blockType = msg.str("blockType") ?: "title",
                    canIndent = flag(msg, "canIndent"), canOutdent = flag(msg, "canOutdent"),
                    canMoveUp = flag(msg, "canMoveUp"), canMoveDown = flag(msg, "canMoveDown"),
                    marks = (msg["marks"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet() ?: emptySet(),
                ),
            )
            "request" -> scope.launch { answer(msg) }
        }
    }

    private fun flag(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull == true

    private suspend fun init() {
        val page = repo.page(pageId) ?: return
        val blocks = repo.blocks(pageId)
        val pages = repo.pageSummaries()
        ready = true
        send(jsonOf("type" to "init", "page" to page, "blocks" to blocks, "theme" to theme, "assetUrlTemplate" to ASSET_URL_TEMPLATE, "pages" to pages))
    }

    /** `request` messages: uploadFile, searchPages, fetchBookmark — each answered with a `response`. */
    private suspend fun answer(msg: JsonObject) {
        val id = msg["requestId"] ?: return
        val args = msg["args"] as? JsonObject ?: JsonObject(emptyMap())
        val result: Result<JsonElement> = withContext(Dispatchers.IO) {
            runCatching {
                when (msg.str("method")) {
                    "uploadFile" -> {
                        val bytes = Base64.decode(args.str("base64") ?: "", Base64.DEFAULT)
                        val img = repo.importBytes(bytes, args.str("mime") ?: "application/octet-stream", args.str("name") ?: "file")
                        repo.addAssetRow(img).getOrThrow()
                        jsonOf("sha256" to img.sha256, "width" to img.width, "height" to img.height)
                    }
                    "searchPages" -> JsonArray(repo.search(args.str("query") ?: "").take(12).map { jsonOf("id" to it.pageId, "title" to it.title, "icon" to it.icon) })
                    "fetchBookmark" -> Bookmarks.fetch(args.str("url") ?: "") ?: JsonNull
                    else -> error("unknown method ${msg.str("method")}")
                }
            }
        }
        result.onFailure { Log.w("CalmEditor", "request failed", it) }
        send(
            if (result.isSuccess) jsonOf("type" to "response", "requestId" to id, "result" to result.getOrThrow())
            else jsonOf("type" to "response", "requestId" to id, "error" to (result.exceptionOrNull()?.message ?: "failed")),
        )
    }

    // ---- Kotlin → editor

    /** Server rows for this page arrived: the editor merges them (never under the caret). */
    fun applyRemote(rows: List<JsonObject>) = send(jsonOf("type" to "applyRemote", "rows" to rows))

    fun setTheme(t: String) { theme = t; send(jsonOf("type" to "setTheme", "theme" to t)) }

    /** A toolbar button: see the editor's src/bridge-commands.ts. */
    fun command(name: String, blockType: String? = null, data: JsonObject? = null) =
        send(jsonOf("type" to "command", "name" to name, "blockType" to blockType, "data" to data))

    /** Bold / italic / underline / strike / code on or off ("b", "i", "u", "s", "c"). */
    fun toggleMark(mark: String) = send(jsonOf("type" to "command", "name" to "toggleMark", "mark" to mark))

    /** Type `text` at the caret as the keyboard would ("@" opens the page menu, "/" the block menu). */
    fun insertText(text: String) = send(jsonOf("type" to "command", "name" to "insertText", "text" to text))

    fun flush() = send(jsonOf("type" to "flush"))

    /** Refresh titles used by mentions and page links. */
    suspend fun refreshTitles() = send(jsonOf("type" to "pages", "pages" to repo.pageSummaries()))

    fun destroy() {
        // Send pending edits before the page goes away (the editor flushes on destroy).
        send(jsonOf("type" to "destroy"))
        scope.cancel()
    }
}
