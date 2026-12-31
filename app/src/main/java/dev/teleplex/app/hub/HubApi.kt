package dev.teleplex.app.hub

import android.util.Base64
import dev.teleplex.app.BuildConfig
import dev.teleplex.app.backup.Backup
import dev.teleplex.app.library.LibraryCore
import dev.teleplex.app.library.Title
import dev.teleplex.app.player.IntroMark
import dev.teleplex.app.telegram.AuthState
import dev.teleplex.app.telegram.TeleplexSettings.Key
import dev.teleplex.app.ui.stream.downloadName
import dev.teleplex.app.ui.stream.label
import dev.teleplex.app.update.UpdateState
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What the phone page can see and change: the mode, the sources and the titles. Never messages, and never the keys. */
class HubApi(private val library: LibraryCore, private val hub: Hub) : (HubRequest) -> HubResponse {

    private val switches = mapOf(
        "streaming" to Key.STREAMING,
        "recentOnly" to Key.RECENT_ONLY,
        "onlyPicked" to Key.ONLY_PICKED,
        "autoNext" to Key.AUTO_NEXT,
        "evenSound" to Key.EVEN_SOUND,
        "homeRow" to Key.HOME_ROW,
        "autoUpdate" to Key.AUTO_UPDATE,
        "sharpCovers" to Key.SHARP_COVERS,
        "fitCovers" to Key.FIT_COVERS,
        "widePosters" to Key.WIDE_POSTERS,
        "sharpStills" to Key.SHARP_STILLS,
        "tabSeries" to Key.TAB_SERIES,
        "tabMovies" to Key.TAB_MOVIES,
        "tabFolders" to Key.TAB_FOLDERS,
        "tabDownloads" to Key.TAB_DOWNLOADS,
        "dailyDownload" to Key.DAILY_DOWNLOAD,
        "dailyDelete" to Key.DAILY_DELETE,
    )

    override fun invoke(request: HubRequest): HubResponse = try {
        runBlocking { answer(request) }
    } catch (e: IOException) {
        HubResponse(422, JSONObject().put("error", e.message ?: "That didn't work.").toString())
    } catch (e: JSONException) {
        HubServer.error(400, "Bad request")
    } catch (e: NumberFormatException) {
        HubServer.error(400, "Bad request")
    }

    private suspend fun answer(request: HubRequest): HubResponse {
        when (request.method + " " + request.path) {
            "GET state" -> return ok(state())
            "GET chats" -> return locked(request) ?: ok(JSONObject().put("chats", chats()).put("folders", folders()))
            "GET titles" -> return ok(JSONObject().put("titles", JSONArray(library.state.value.all.map(::json))))
            "GET cover" -> {
                val file = library.covers.file(request.query["name"].orEmpty())
                return if (file.isFile) HubResponse(200, if (file.extension == "png") "image/png" else "image/jpeg", file.readBytes()) else HubServer.error(404, "Not found")
            }
            "POST settings" -> {
                val body = request.json()
                if (!body.optBoolean("streaming", true) && library.settings[Key.STREAMING]) locked(request)?.let { return it }
                switches.forEach { (name, key) -> if (body.has(name)) library.settings[key] = body.getBoolean(name) }
                if (body.has("dailyLead")) library.settings.dailyLead = body.getInt("dailyLead")
            }
            "POST sources" -> {
                locked(request)?.let { return it }
                // Ids travel as text: they can be larger than JavaScript's exact numbers.
                val ids = request.json().optJSONArray("chats")
                library.setSources(ids?.let { list -> (0 until list.length()).mapTo(LinkedHashSet()) { list.getString(it).toLong() } })
            }
            "POST daily" -> {
                val keys = request.json().getJSONArray("keys")
                val all = library.state.value.all.associateBy { it.key }
                library.daily.set((0 until keys.length()).mapNotNull { all[keys.getString(it)] })
            }
            "POST showall" -> library.showAll()
            "POST scan" -> library.rescan()
            "POST title" -> {
                val body = request.json()
                library.edit(body.getString("key")) {
                    it.copy(
                        name = if (body.has("name")) body.getString("name").trim().take(200) else it.name,
                        hidden = body.optBoolean("hidden", it.hidden),
                        picked = body.optBoolean("picked", it.picked),
                        cover = if (body.optBoolean("removeCover")) "" else it.cover,
                        logo = if (body.optBoolean("removeLogo")) "" else it.logo,
                    )
                }
            }
            "POST cover" -> {
                val key = request.query["key"]
                if (key != null) {
                    library.setCover(key, request.query["logo"] == "1") { request.body }
                } else {
                    val body = request.json()
                    library.setCover(body.getString("key"), body.optBoolean("logo")) { library.covers.download(body.getString("url").trim()) }
                }
            }
            "POST photo" -> library.setPhoto(request.query["id"].orEmpty(), request.body.takeIf { request.query["remove"] != "1" })
            "POST keys" -> {
                val body = request.json()
                val id = body.getString("id").trim().toIntOrNull()?.takeIf { it > 0 }
                    ?: throw IOException("The API ID is a number, like 1234567.")
                val hash = body.getString("hash").trim().lowercase()
                if (!Regex("[0-9a-f]{32}").matches(hash)) throw IOException("The API hash is 32 letters and digits. Copy all of it.")
                if (hub.client.authState.value !is AuthState.MissingCredentials) throw IOException("This TV already has its keys.")
                hub.client.setKeys(id, hash)
            }
            "POST download" -> {
                val key = request.json().getString("key")
                val title = library.state.value.all.firstOrNull { it.key == key } ?: throw IOException("That title is gone.")
                val files = if (title.isSeries) title.episodes.map { it.files.first() } else listOf(title.files.first())
                library.downloads.add(files.map { it.key to title.downloadName(it) })
            }
            "POST update" -> if (hub.updater.state.value.step == UpdateState.Step.NONE) hub.updater.check() else hub.updater.install()
            "POST speed" -> RemoteLink.speeds.tryEmit(request.json().getDouble("speed").toFloat().coerceIn(0.5f, 2f))
            "POST intro" -> {
                val mark = when (request.json().getString("mark")) {
                    "start" -> IntroMark.START
                    "end" -> IntroMark.END
                    "forget" -> IntroMark.FORGET
                    else -> throw IOException("Unknown mark")
                }
                if (RemoteLink.nowPlaying.value?.intro == null) throw IOException("Play an episode on the TV first.")
                RemoteLink.intros.tryEmit(mark)
            }
            "POST backup" -> {
                locked(request)?.let { return it }
                val password = request.json().getString("password")
                if (password.length < Backup.MIN_PASSWORD) throw IOException("Use a password of ${Backup.MIN_PASSWORD} letters or more.")
                return HubResponse(200, "application/octet-stream", ByteArray(0)).apply { stream = { hub.writeBackup(password, it) } }
            }
            "POST restore" -> {
                locked(request)?.let { return it }
                hub.restore(request.password, request.upload ?: throw IOException("Choose a backup file."))
                return ok(JSONObject())
            }
            "POST done" -> {
                library.settings[Key.SETUP_DONE] = true
                hub.done.tryEmit(Unit)
            }
            "GET playing" -> {
                val now = RemoteLink.nowPlaying.value
                return ok(
                    JSONObject().put("active", now != null).put("title", now?.title ?: "").put("detail", now?.detail ?: "")
                        .put("position", now?.positionMs ?: 0).put("duration", now?.durationMs ?: 0).put("playing", now?.playing == true)
                        .put("speed", (now?.speed ?: 1f).toDouble()).put("intro", now?.intro?.name?.lowercase() ?: "")
                        .put("typing", RemoteLink.textBoxFocused),
                )
            }
            "POST press" -> {
                val body = request.json()
                if (!hub.press(body.getString("button"), body.optInt("times", 1).coerceIn(1, 8), body.optBoolean("hold"))) throw IOException("Open Teleplex on the TV first.")
                return ok(JSONObject())
            }
            "POST off" -> {
                if (!hub.turnOff()) throw IOException("Allow it on the TV first: Settings, Playback, Let Teleplex turn the TV off.")
                return ok(JSONObject())
            }
            "POST seek" -> RemoteLink.seeks.tryEmit(request.json().getLong("to"))
            "POST text" -> {
                val text = request.json().getString("text").take(300)
                if (RemoteLink.textBoxFocused) RemoteLink.typed.tryEmit(text)
                else if (library.settings[Key.STREAMING]) RemoteLink.commands.tryEmit(RemoteLink.Command.Search(text))
                else throw IOException("Select a text box on the TV first.")
            }
            "POST play" -> {
                val key = request.json().getString("key")
                if (!library.settings[Key.STREAMING]) throw IOException("Turn on movies and series first.")
                if (library.visible(library.state.value.all).none { it.key == key }) throw IOException("That title isn't shown on the TV.")
                RemoteLink.commands.tryEmit(RemoteLink.Command.Play(key))
            }
            else -> return HubServer.error(404, "Not found")
        }
        return ok(state())
    }

    /** What to answer instead when this needs the Plex mode PIN and the right one didn't come with it. */
    private suspend fun locked(request: HubRequest): HubResponse? {
        val lock = library.settings.modeLock
        if (!lock.isSet) return null
        if (request.pin.isNotEmpty() && withContext(Dispatchers.Default) { lock.check(request.pin) }) return null
        val wait = lock.waitMs()
        val why = when {
            wait > 0 -> "Too many tries. Wait ${(wait + 999) / 1000} seconds."
            request.pin.isEmpty() -> ""
            else -> "That PIN isn't right."
        }
        return HubResponse(423, JSONObject().put("error", why.ifEmpty { "This needs the Plex mode PIN." }).put("why", why).put("pin", true).toString())
    }

    private fun HubRequest.json() = JSONObject(String(body))

    private fun ok(body: JSONObject) = HubResponse(200, body.toString())

    private fun state(): JSONObject {
        val now = library.state.value
        return JSONObject().apply {
            switches.forEach { (name, key) -> put(name, library.settings[key]) }
            put("profile", library.settings.profiles.takeIf { it.size > 1 }?.let { library.settings.profile.label } ?: "")
            put("people", JSONArray(library.settings.profiles.map { JSONObject().put("id", it.id).put("name", it.label).put("photo", it.photo) }))
            put("scanning", now.scanning)
            put(
                "account",
                when (val auth = hub.client.authState.value) {
                    is AuthState.MissingCredentials -> if (auth.rejected) "rejected" else "keys"
                    is AuthState.Ready -> "ready"
                    is AuthState.Starting -> "starting"
                    else -> "signin"
                }.let { if (hub.preview) "ready" else it },
            )
            put("problem", now.problem ?: "")
            put("titles", now.all.size)
            put("dailyLead", library.settings.dailyLead)
            put("version", BuildConfig.VERSION_NAME)
            val update = hub.updater.state.value
            put(
                "update",
                JSONObject().put("step", update.step.name.lowercase()).put("version", update.release?.version ?: "").put("notes", update.release?.notes ?: "")
                    .put("progress", update.progress.toDouble()).put("problem", update.problem ?: "").put("checked", update.checked),
            )
            put(
                "daily",
                JSONArray(library.settings.daily.mapNotNull { pick -> now.all.firstOrNull { it.isSeries && pick in it.detected }?.key }.distinct()),
            )
            put("sources", now.sources?.let { ids -> JSONArray(ids.map(Long::toString)) } ?: JSONObject.NULL)
        }
    }

    private fun folders() = JSONArray(
        library.folders.value.map { JSONObject().put("name", it.name).put("chats", JSONArray(it.chats.map(Long::toString))) },
    )

    private suspend fun chats() = JSONArray(
        library.chats().map {
            JSONObject().put("id", it.id.toString()).put("title", it.title).put("kind", it.kind.name.lowercase()).put("videos", it.videos)
        },
    )

    private fun json(title: Title) = JSONObject().apply {
        put("key", title.key)
        put("name", title.name)
        put("year", title.year)
        put("kind", if (title.isSeries) "series" else if (title.other) "other" else "movie")
        put("episodes", title.episodes.size)
        put("added", title.addedSec)
        put("hidden", title.hidden)
        put("picked", title.picked)
        put("cover", title.cover)
        put("logo", title.logo)
        (title.art?.mini ?: title.still.mini)?.let { put("mini", Base64.encodeToString(it.bytes, Base64.NO_WRAP)) }
    }
}
