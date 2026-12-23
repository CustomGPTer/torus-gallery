// SPDX-License-Identifier: GPL-3.0-only
// Torus Gallery – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torusgallery.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import uk.jj.torusgallery.core.Naming
import uk.jj.torusgallery.core.Policy

/** The app's saved settings. Screens redraw by themselves when a value changes. */
object Prefs {
    const val THEME_DARK = "dark"
    const val THEME_LIGHT = "light"
    const val THEME_SYSTEM = "system"

    const val TAB_PHOTOS = "photos"
    const val TAB_ALBUMS = "albums"

    const val NAMING_ORIGINAL = "original"
    const val NAMING_ALBUM = "album"

    const val WHEN_CLOSE = "close"
    const val WHEN_LIVE = "live"

    const val SORT_NEWEST = "newest"
    const val SORT_NAME = "name"
    const val SORT_COUNT = "count"

    const val ITEMS_NEWEST = "newest"
    const val ITEMS_OLDEST = "oldest"
    const val ITEMS_NAME = "name"
    const val ITEMS_SIZE = "size"

    const val SHARE_ASK = "ask"
    const val SHARE_SAFE = "safe"
    const val SHARE_AS_IS = "asis"

    const val MIN_COLUMNS = 2
    const val MAX_COLUMNS = 7

    private lateinit var sp: SharedPreferences
    val ready: Boolean get() = ::sp.isInitialized

    // --- Look ---
    var theme by mutableStateOf(THEME_DARK); private set
    /** Take the colours from the phone's wallpaper instead of Torus Gallery's own. */
    var wallpaperColours by mutableStateOf(false); private set
    var startTab by mutableStateOf(TAB_PHOTOS); private set
    /** Photos across the screen in the photo grid. Pinching changes it. */
    var columns by mutableIntStateOf(4); private set
    var albumColumns by mutableIntStateOf(2); private set
    var showSafePill by mutableStateOf(true); private set
    var introDone by mutableStateOf(false); private set

    // --- Library ---
    var showJunk by mutableStateOf(false); private set
    var albumSort by mutableStateOf(SORT_NEWEST); private set
    var itemSort by mutableStateOf(ITEMS_NEWEST); private set
    /** Folders left out of Torus Gallery altogether (full paths; anything inside them too). */
    var excluded by mutableStateOf<Set<String>>(emptySet()); private set
    var pinned by mutableStateOf<Set<String>>(emptySet()); private set
    /** Album folder -> the photo chosen as its cover. */
    var covers by mutableStateOf<Map<String, String>>(emptyMap()); private set
    /** Albums made in Torus Gallery that may still be empty, so the phone's index does not know them yet. */
    var created by mutableStateOf<Set<String>>(emptySet()); private set

    /** Read the words and things in each photo, on the phone, so they can be searched for. */
    var searchInside by mutableStateOf(true); private set
    /** Find faces and group them into people, on the phone, while it charges. */
    var faces by mutableStateOf(true); private set

    /** Resize and convert: the last size, file type and quality chosen. */
    var convertSide by mutableStateOf(2048); private set
    var convertFormat by mutableStateOf("jpg"); private set
    var convertQuality by mutableStateOf(90); private set

    /** How a video frame is saved: "png" (every dot exactly as decoded) or "jpg" (smaller). */
    var frameFormat by mutableStateOf("png"); private set

    /** Slideshows: seconds per photo, slow zoom on or off, and the music chosen (a file's address, or none). */
    var slideSeconds by mutableStateOf(5); private set
    var slideMotion by mutableStateOf(true); private set
    var slideMusic by mutableStateOf(""); private set
    var slideMusicName by mutableStateOf(""); private set
    /** Also write tags, notes and stars into JPEG files, where other programs can read them. */
    var writeMeta by mutableStateOf(true); private set

    // --- Viewer ---
    var hdr by mutableStateOf(true); private set
    var keepScreenOn by mutableStateOf(true); private set
    var autoPlay by mutableStateOf(true); private set
    var loopVideos by mutableStateOf(false); private set
    var startMuted by mutableStateOf(false); private set

    // --- Privacy: what may stay in a photo that is made safe or shared safe ---
    var allowLocation by mutableStateOf(false); private set
    var allowDate by mutableStateOf(false); private set
    var allowDevice by mutableStateOf(false); private set
    var allowSettings by mutableStateOf(false); private set
    var allowThumbnail by mutableStateOf(false); private set
    var allowSamsung by mutableStateOf(false); private set
    var allowMotion by mutableStateOf(false); private set
    var keepRotation by mutableStateOf(true); private set
    var keepColour by mutableStateOf(true); private set
    /** Also set the file's own date to a fixed day, so not even that says when. */
    var resetFileDate by mutableStateOf(false); private set
    /** "Make safe" leaves the original alone and puts a clean copy beside it. */
    var keepOriginal by mutableStateOf(false); private set
    /** What the Share button does: ask each time, always share safe, or always share as it is. */
    var shareMode by mutableStateOf(SHARE_ASK); private set

    // --- Camera ---
    /** Take the hidden information out of every shot taken through Shoot. */
    var cleanShots by mutableStateOf(false); private set
    /** Albums whose shots are cleaned even when the switch above is off. */
    var cleanAlbums by mutableStateOf<Set<String>>(emptySet()); private set
    var autoStampTime by mutableStateOf(false); private set
    var autoStampCoords by mutableStateOf(false); private set
    var naming by mutableStateOf(NAMING_ORIGINAL); private set
    var includeVideo by mutableStateOf(true); private set
    var fileWhen by mutableStateOf(WHEN_CLOSE); private set
    /** The album Shoot last filed into. Empty means the phone's own Camera album. */
    var lastShootDir by mutableStateOf(""); private set
    var recentShootDirs by mutableStateOf<List<String>>(emptyList()); private set

    // --- App lock ---
    var lockOn by mutableStateOf(false); private set
    /** Seconds away from Torus Gallery before it asks again. 0 = every time. */
    var lockAfter by mutableIntStateOf(0); private set
    /** Keep Torus Gallery's screens out of screenshots and the recent-apps list. */
    var secureScreen by mutableStateOf(false); private set

    /** Bumped whenever photos change, so open screens reload. */
    var changeTick by mutableIntStateOf(0); private set

    val policy: Policy
        get() = Policy(
            location = allowLocation,
            date = allowDate,
            device = allowDevice,
            settings = allowSettings,
            thumbnail = allowThumbnail,
            samsung = allowSamsung,
            motion = allowMotion,
            rotation = keepRotation,
            colour = keepColour,
        )

    fun init(ctx: Context) {
        if (::sp.isInitialized) return
        sp = ctx.applicationContext.getSharedPreferences("torusgallery", Context.MODE_PRIVATE)
        repair()
        load()
    }

    /** Settings a backup leaves out: the app lock (a backup should never lock anyone out), and this phone's own state. */
    private fun personal(key: String): Boolean =
        key == "lockOn" || key == "lockAfter" || key == "secureScreen" || key == "introDone" || key.startsWith("session") || key.startsWith("dangling")

    /** Every setting, for the backup file. */
    fun exportAll(): org.json.JSONArray {
        val out = org.json.JSONArray()
        for ((key, v) in sp.all.toSortedMap()) {
            if (personal(key) || v == null) continue
            val o = JSONObject().put("k", key)
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is String -> o.put("t", "s").put("v", v)
                is Set<*> -> o.put("t", "ss").put("v", org.json.JSONArray(v.map { it.toString() }.sorted()))
                else -> continue
            }
            out.put(o)
        }
        return out
    }

    /** Every setting there is, the kind of value it holds, and which values make sense. Anything else in a file is not a setting of ours. */
    private val KNOWN: Map<String, (Any) -> Boolean> = HashMap<String, (Any) -> Boolean>().apply {
        val yesNo: (Any) -> Boolean = { it is Boolean }
        for (k in listOf(
            "wallpaperColours", "showSafePill", "introDone", "showJunk", "searchInside", "faces", "slideMotion", "writeMeta", "hdr", "keepScreenOn",
            "autoPlay", "loopVideos", "startMuted", "allowLocation", "allowDate", "allowDevice", "allowSettings", "allowThumbnail", "allowSamsung",
            "allowMotion", "keepRotation", "keepColour", "resetFileDate", "keepOriginal", "cleanShots", "autoStampTime", "autoStampCoords",
            "includeVideo", "lockOn", "secureScreen",
        )) put(k, yesNo)
        fun oneOf(vararg v: String): (Any) -> Boolean = { it is String && it in v }
        put("theme", oneOf(THEME_DARK, THEME_LIGHT, THEME_SYSTEM))
        put("startTab", { it is String && it.length < 40 })
        put("albumSort", oneOf(SORT_NEWEST, SORT_NAME, SORT_COUNT))
        put("itemSort", oneOf(ITEMS_NEWEST, ITEMS_OLDEST, ITEMS_NAME, ITEMS_SIZE))
        put("shareMode", oneOf(SHARE_ASK, SHARE_SAFE, SHARE_AS_IS))
        put("naming", oneOf(NAMING_ORIGINAL, NAMING_ALBUM))
        put("fileWhen", oneOf(WHEN_CLOSE, WHEN_LIVE))
        put("frameFormat", oneOf("png", "jpg"))
        put("convertFormat", { it is String && it.length < 10 })
        fun whole(r: IntRange): (Any) -> Boolean = { it is Int && it in r }
        put("columns", whole(MIN_COLUMNS..MAX_COLUMNS)); put("albumColumns", whole(2..3))
        put("convertSide", whole(0..100_000)); put("convertQuality", whole(1..100)); put("slideSeconds", whole(1..600)); put("lockAfter", whole(0..86_400))
        put("shareSeq", whole(0..Int.MAX_VALUE))
        for (k in listOf("slideMusic", "slideMusicName", "covers", "lastShootDir", "recentShootDirs")) put(k) { it is String }
        for (k in listOf("excluded", "pinned", "created", "cleanAlbums")) put(k) { v -> v is Set<*> && v.all { it is String } }
    }

    private fun fits(key: String, v: Any): Boolean? = if (key.startsWith("seq:")) v is Int && v >= 0 else KNOWN[key]?.invoke(v)

    /** A saved value of the wrong kind (put there by a damaged backup in an older version) would stop the app opening. It goes back to the usual. */
    private fun repair() {
        val bad = sp.all.filter { (k, v) -> v != null && KNOWN.containsKey(k) && fits(k, v) == false }.keys
        if (bad.isNotEmpty()) sp.edit().apply { bad.forEach { remove(it) } }.commit()
    }

    /** The settings in a backup file, checked. Null when any of them is damaged, so that half a set is never used. */
    private fun checked(list: org.json.JSONArray): Map<String, Any>? {
        val out = LinkedHashMap<String, Any>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: return null
            val key = o.optString("k")
            if (key.isEmpty()) return null
            if (personal(key) || (!KNOWN.containsKey(key) && !key.startsWith("seq:"))) continue
            val raw = o.opt("v") ?: return null
            val v: Any = when (o.optString("t")) {
                "b" -> raw as? Boolean
                "i" -> raw as? Int
                "s" -> raw as? String
                "ss" -> (raw as? org.json.JSONArray)?.let { a -> (0 until a.length()).map { a.opt(it) as? String ?: return null }.toHashSet() }
                else -> null
            } ?: return null
            if (fits(key, v) != true || out.put(key, v) != null) return null
        }
        return out
    }

    /** The value a backup file gives for one on-or-off setting, if it has a sound one. */
    fun inBackup(list: org.json.JSONArray?, key: String): Boolean? {
        for (i in 0 until (list?.length() ?: 0)) { val o = list!!.optJSONObject(i) ?: continue; if (o.optString("k") == key) return o.opt("v") as? Boolean }
        return null
    }

    /** Puts settings from a backup file in place and starts using them. Returns how many were set, or -1 when they are damaged and none were. */
    fun importAll(list: org.json.JSONArray): Int {
        val all = checked(list) ?: return -1
        val e = sp.edit()
        for ((key, v) in all) {
            when (v) {
                is Boolean -> e.putBoolean(key, v)
                is Int -> e.putInt(key, v)
                is String -> e.putString(key, v)
                is Set<*> -> e.putStringSet(key, v.mapTo(HashSet()) { it as String })
            }
        }
        e.commit()
        load()
        bump()
        return all.size
    }

    private fun load() {
        theme = sp.getString("theme", THEME_DARK) ?: THEME_DARK
        wallpaperColours = sp.getBoolean("wallpaperColours", false)
        startTab = sp.getString("startTab", TAB_PHOTOS) ?: TAB_PHOTOS
        columns = sp.getInt("columns", 4).coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        albumColumns = sp.getInt("albumColumns", 2).coerceIn(2, 3)
        showSafePill = sp.getBoolean("showSafePill", true)
        introDone = sp.getBoolean("introDone", false)
        showJunk = sp.getBoolean("showJunk", false)
        albumSort = sp.getString("albumSort", SORT_NEWEST) ?: SORT_NEWEST
        itemSort = sp.getString("itemSort", ITEMS_NEWEST) ?: ITEMS_NEWEST
        excluded = sp.getStringSet("excluded", emptySet())?.toSet() ?: emptySet()
        pinned = sp.getStringSet("pinned", emptySet())?.toSet() ?: emptySet()
        created = sp.getStringSet("created", emptySet())?.toSet() ?: emptySet()
        covers = readMap(sp.getString("covers", null))
        searchInside = sp.getBoolean("searchInside", true)
        faces = sp.getBoolean("faces", true)
        convertSide = sp.getInt("convertSide", 2048)
        convertFormat = sp.getString("convertFormat", "jpg") ?: "jpg"
        convertQuality = sp.getInt("convertQuality", 90)
        frameFormat = sp.getString("frameFormat", "png") ?: "png"
        slideSeconds = sp.getInt("slideSeconds", 5)
        slideMotion = sp.getBoolean("slideMotion", true)
        slideMusic = sp.getString("slideMusic", "") ?: ""
        slideMusicName = sp.getString("slideMusicName", "") ?: ""
        writeMeta = sp.getBoolean("writeMeta", true)
        hdr = sp.getBoolean("hdr", true)
        keepScreenOn = sp.getBoolean("keepScreenOn", true)
        autoPlay = sp.getBoolean("autoPlay", true)
        loopVideos = sp.getBoolean("loopVideos", false)
        startMuted = sp.getBoolean("startMuted", false)
        allowLocation = sp.getBoolean("allowLocation", false)
        allowDate = sp.getBoolean("allowDate", false)
        allowDevice = sp.getBoolean("allowDevice", false)
        allowSettings = sp.getBoolean("allowSettings", false)
        allowThumbnail = sp.getBoolean("allowThumbnail", false)
        allowSamsung = sp.getBoolean("allowSamsung", false)
        allowMotion = sp.getBoolean("allowMotion", false)
        keepRotation = sp.getBoolean("keepRotation", true)
        keepColour = sp.getBoolean("keepColour", true)
        resetFileDate = sp.getBoolean("resetFileDate", false)
        keepOriginal = sp.getBoolean("keepOriginal", false)
        shareMode = sp.getString("shareMode", SHARE_ASK) ?: SHARE_ASK
        cleanShots = sp.getBoolean("cleanShots", false)
        cleanAlbums = sp.getStringSet("cleanAlbums", emptySet())?.toSet() ?: emptySet()
        autoStampTime = sp.getBoolean("autoStampTime", false)
        autoStampCoords = sp.getBoolean("autoStampCoords", false)
        naming = sp.getString("naming", NAMING_ORIGINAL) ?: NAMING_ORIGINAL
        includeVideo = sp.getBoolean("includeVideo", true)
        fileWhen = sp.getString("fileWhen", WHEN_CLOSE) ?: WHEN_CLOSE
        lastShootDir = sp.getString("lastShootDir", "") ?: ""
        recentShootDirs = (sp.getString("recentShootDirs", "") ?: "").split('\n').filter { it.isNotEmpty() }
        lockOn = sp.getBoolean("lockOn", false)
        lockAfter = sp.getInt("lockAfter", 0)
        secureScreen = sp.getBoolean("secureScreen", false)
    }

    private fun readMap(json: String?): Map<String, String> {
        if (json.isNullOrEmpty()) return emptyMap()
        return try {
            val o = JSONObject(json)
            val out = HashMap<String, String>()
            for (k in o.keys()) out[k] = o.getString(k)
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun put(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()
    private fun put(key: String, v: String) = sp.edit().putString(key, v).apply()
    private fun put(key: String, v: Int) = sp.edit().putInt(key, v).apply()
    private fun put(key: String, v: Set<String>) = sp.edit().putStringSet(key, HashSet(v)).apply()

    fun bump() {
        changeTick++
    }

    fun updateTheme(v: String) { theme = v; put("theme", v) }
    fun updateWallpaperColours(v: Boolean) { wallpaperColours = v; put("wallpaperColours", v) }
    fun updateStartTab(v: String) { startTab = v; put("startTab", v) }
    fun updateColumns(v: Int) { val c = v.coerceIn(MIN_COLUMNS, MAX_COLUMNS); columns = c; put("columns", c) }
    fun updateAlbumColumns(v: Int) { val c = v.coerceIn(2, 3); albumColumns = c; put("albumColumns", c) }
    fun updateShowSafePill(v: Boolean) { showSafePill = v; put("showSafePill", v) }
    fun updateIntroDone(v: Boolean) { introDone = v; put("introDone", v) }
    fun updateShowJunk(v: Boolean) { showJunk = v; put("showJunk", v) }
    fun updateAlbumSort(v: String) { albumSort = v; put("albumSort", v) }
    fun updateItemSort(v: String) { itemSort = v; put("itemSort", v) }
    fun updateSearchInside(v: Boolean) { searchInside = v; put("searchInside", v) }
    fun updateFaces(v: Boolean) { faces = v; put("faces", v) }
    fun updateConvert(side: Int, format: String, quality: Int) {
        convertSide = side; convertFormat = format; convertQuality = quality
        put("convertSide", side); put("convertFormat", format); put("convertQuality", quality)
    }
    fun updateFrameFormat(v: String) { frameFormat = v; put("frameFormat", v) }
    fun updateSlides(seconds: Int, motion: Boolean) {
        slideSeconds = seconds; slideMotion = motion
        put("slideSeconds", seconds); put("slideMotion", motion)
    }
    fun updateSlideMusic(uri: String, name: String) {
        slideMusic = uri; slideMusicName = name
        put("slideMusic", uri); put("slideMusicName", name)
    }
    fun updateWriteMeta(v: Boolean) { writeMeta = v; put("writeMeta", v) }
    fun updateHdr(v: Boolean) { hdr = v; put("hdr", v) }
    fun updateKeepScreenOn(v: Boolean) { keepScreenOn = v; put("keepScreenOn", v) }
    fun updateAutoPlay(v: Boolean) { autoPlay = v; put("autoPlay", v) }
    fun updateLoopVideos(v: Boolean) { loopVideos = v; put("loopVideos", v) }
    fun updateStartMuted(v: Boolean) { startMuted = v; put("startMuted", v) }
    fun updateAllowLocation(v: Boolean) { allowLocation = v; put("allowLocation", v) }
    fun updateAllowDate(v: Boolean) { allowDate = v; put("allowDate", v) }
    fun updateAllowDevice(v: Boolean) { allowDevice = v; put("allowDevice", v) }
    fun updateAllowSettings(v: Boolean) { allowSettings = v; put("allowSettings", v) }
    fun updateAllowThumbnail(v: Boolean) { allowThumbnail = v; put("allowThumbnail", v) }
    fun updateAllowSamsung(v: Boolean) { allowSamsung = v; put("allowSamsung", v) }
    fun updateAllowMotion(v: Boolean) { allowMotion = v; put("allowMotion", v) }
    fun updateKeepRotation(v: Boolean) { keepRotation = v; put("keepRotation", v) }
    fun updateKeepColour(v: Boolean) { keepColour = v; put("keepColour", v) }
    fun updateResetFileDate(v: Boolean) { resetFileDate = v; put("resetFileDate", v) }
    fun updateKeepOriginal(v: Boolean) { keepOriginal = v; put("keepOriginal", v) }
    fun updateShareMode(v: String) { shareMode = v; put("shareMode", v) }
    fun updateCleanShots(v: Boolean) { cleanShots = v; put("cleanShots", v) }
    fun updateAutoStampTime(v: Boolean) { autoStampTime = v; put("autoStampTime", v) }
    fun updateAutoStampCoords(v: Boolean) { autoStampCoords = v; put("autoStampCoords", v) }
    fun updateNaming(v: String) { naming = v; put("naming", v) }
    fun updateIncludeVideo(v: Boolean) { includeVideo = v; put("includeVideo", v) }
    fun updateFileWhen(v: String) { fileWhen = v; put("fileWhen", v) }
    fun updateLockOn(v: Boolean) { lockOn = v; put("lockOn", v) }
    fun updateLockAfter(v: Int) { lockAfter = v; put("lockAfter", v) }
    fun updateSecureScreen(v: Boolean) { secureScreen = v; put("secureScreen", v) }

    fun setExcluded(dir: String, on: Boolean) {
        excluded = if (on) excluded + dir else excluded - dir
        put("excluded", excluded)
    }

    fun setPinned(dir: String, on: Boolean) {
        pinned = if (on) pinned + dir else pinned - dir
        put("pinned", pinned)
    }

    fun setCleanAlbum(dir: String, on: Boolean) {
        cleanAlbums = if (on) cleanAlbums + dir else cleanAlbums - dir
        put("cleanAlbums", cleanAlbums)
    }

    fun setCover(dir: String, path: String?) {
        covers = if (path == null) covers - dir else covers + (dir to path)
        put("covers", JSONObject(covers).toString())
    }

    fun setCreated(dir: String, on: Boolean) {
        created = if (on) created + dir else created - dir
        put("created", created)
    }

    /** True when shots filed into [dir] have their hidden information taken out. */
    fun cleansInto(dir: String): Boolean = cleanShots || dir in cleanAlbums

    /** Remembers the album Shoot was last pointed at, and the few before it. */
    fun useShootDir(dir: String) {
        lastShootDir = dir
        recentShootDirs = (listOf(dir) + recentShootDirs.filter { it != dir }).filter { it.isNotEmpty() }.take(6)
        sp.edit().putString("lastShootDir", dir).putString("recentShootDirs", recentShootDirs.joinToString("\n")).apply()
    }

    /** Every setting that names a folder follows it when the folder is renamed or moved. */
    fun folderMoved(old: String, new: String) {
        fun Set<String>.moved(): Set<String> = map { Naming.rebase(it, old, new) }.toSet()
        excluded = excluded.moved(); put("excluded", excluded)
        pinned = pinned.moved(); put("pinned", pinned)
        created = created.moved(); put("created", created)
        cleanAlbums = cleanAlbums.moved(); put("cleanAlbums", cleanAlbums)
        covers = covers.entries.associate { Naming.rebase(it.key, old, new) to Naming.rebase(it.value, old, new) }
        put("covers", JSONObject(covers).toString())
        recentShootDirs = recentShootDirs.map { Naming.rebase(it, old, new) }
        lastShootDir = Naming.rebase(lastShootDir, old, new)
        sp.edit().putString("lastShootDir", lastShootDir)
            .putString("recentShootDirs", recentShootDirs.joinToString("\n")).apply()
    }

    fun folderGone(dir: String) {
        fun Set<String>.without(): Set<String> = filter { !Naming.isInside(it, dir) }.toSet()
        pinned = pinned.without(); put("pinned", pinned)
        created = created.without(); put("created", created)
        cleanAlbums = cleanAlbums.without(); put("cleanAlbums", cleanAlbums)
        covers = covers.filterKeys { !Naming.isInside(it, dir) }
        put("covers", JSONObject(covers).toString())
        recentShootDirs = recentShootDirs.filter { !Naming.isInside(it, dir) }
        if (Naming.isInside(lastShootDir, dir)) lastShootDir = ""
        sp.edit().putString("lastShootDir", lastShootDir)
            .putString("recentShootDirs", recentShootDirs.joinToString("\n")).apply()
    }

    /** The next number for an album-style file name, kept per album. */
    @Synchronized
    fun nextSeq(dir: String): Int {
        val key = "seq:$dir"
        val n = sp.getInt(key, 0) + 1
        sp.edit().putInt(key, n).apply()
        return n
    }

    /** The next number for a copy made by Share safe. */
    @Synchronized
    fun nextShareSeq(): Int {
        val n = sp.getInt("shareSeq", 0) + 1
        sp.edit().putInt("shareSeq", n).apply()
        return n
    }

    // --- A session the phone may cut short ---

    /**
     * One shot the session has taken on: where the camera put it, the album it is meant for, and how it looked.
     * [moved] is set once it is being moved. [tried] is true for one that could not be filed.
     */
    class Shot(val dir: String, val name: String, val target: String, val size: Long, val mtime: Long, val moved: String = "", val tried: Boolean = false)

    /** [shots] is null for a session from a version that did not keep the list. [ended]: it finished, but could not file these. */
    class Dangling(val start: Long, val lastSeen: Long, val dir: String, val shots: List<Shot>?, val ended: Boolean)

    fun sessionBegan(start: Long, dir: String) {
        sp.edit().putLong("sessionStart", start).putLong("sessionSeen", start).putString("sessionDir", dir).putBoolean("sessionOver", false).apply()
    }

    fun sessionBeat(now: Long, dir: String) {
        sp.edit().putLong("sessionSeen", now).putString("sessionDir", dir).apply()
    }

    /** The shots not yet dealt with, written down each time that changes, so a session cut short can be finished shot by shot. */
    fun sessionShots(list: List<Shot>) {
        val a = org.json.JSONArray()
        for (s in list) a.put(
            JSONObject().put("d", s.dir).put("n", s.name).put("t", s.target).put("s", s.size).put("m", s.mtime).put("to", s.moved).put("x", s.tried),
        )
        sp.edit().putString("sessionShots", a.toString()).commit()
    }

    fun sessionEnded() {
        sp.edit().remove("sessionStart").remove("sessionSeen").remove("sessionDir").remove("sessionShots").remove("sessionOver").apply()
    }

    /** The session is over, but [left] are still in the camera's folder. They are offered again next time the app is opened. */
    fun sessionLeft(left: List<Shot>) {
        if (left.isEmpty()) return sessionEnded()
        sessionShots(left)
        sp.edit().putBoolean("sessionOver", true).apply()
    }

    /** A session that began but never finished, if there is one. */
    fun danglingSession(): Dangling? {
        val start = sp.getLong("sessionStart", 0L)
        if (start == 0L) return null
        val shots = try {
            sp.getString("sessionShots", null)?.let { t ->
                val a = org.json.JSONArray(t)
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    Shot(o.getString("d"), o.getString("n"), o.getString("t"), o.getLong("s"), o.getLong("m"), o.optString("to"), o.optBoolean("x"))
                }
            }
        } catch (_: Exception) {
            null
        }
        return Dangling(start, sp.getLong("sessionSeen", start), sp.getString("sessionDir", "") ?: "", shots, sp.getBoolean("sessionOver", false))
    }

    /** Filed shots whose hidden details should have come out and did not. */
    var unclean: List<String>
        get() = (sp.getString("sessionUnclean", "") ?: "").split('\n').filter { it.isNotEmpty() }
        set(v) { sp.edit().putString("sessionUnclean", v.distinct().joinToString("\n")).apply() }
}
