package com.osscv.bleremote.data

import android.content.Context
import androidx.core.content.edit
import com.osscv.bleremote.R
import com.osscv.bleremote.core.AiPlace
import com.osscv.bleremote.core.Alarm
import com.osscv.bleremote.core.Alarms
import com.osscv.bleremote.core.AutoTrigger
import com.osscv.bleremote.core.CloudProvider
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.ComputerServer
import com.osscv.bleremote.core.ControlQueue
import com.osscv.bleremote.core.DeviceId
import com.osscv.bleremote.core.DeviceKind
import com.osscv.bleremote.core.Favourites
import com.osscv.bleremote.core.GuardSettings
import com.osscv.bleremote.core.MapSource
import com.osscv.bleremote.core.PlaceKinds
import com.osscv.bleremote.core.ModeNames
import com.osscv.bleremote.core.ModelJob
import com.osscv.bleremote.core.OwnServer
import com.osscv.bleremote.core.OwnWheel
import com.osscv.bleremote.core.Persona
import com.osscv.bleremote.core.PlaceMode
import com.osscv.bleremote.core.PlayOn
import com.osscv.bleremote.core.PlayStyle
import com.osscv.bleremote.core.Point
import com.osscv.bleremote.core.PointSetting
import com.osscv.bleremote.core.Points
import com.osscv.bleremote.core.RunPlan
import com.osscv.bleremote.core.SessionBrief
import com.osscv.bleremote.core.ShareMode
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.core.Taste
import com.osscv.bleremote.core.VoiceCommands
import com.osscv.bleremote.core.VoiceKeyword
import com.osscv.bleremote.sense.LocationUse

class Prefs(private val context: Context) {

    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var deviceId: DeviceId
        get() = DeviceId.parse(sp.getString(KEY_DEVICE_ID, null)) ?: DeviceId.DEFAULT
        set(value) = sp.edit { putString(KEY_DEVICE_ID, value.hex) }

    var runMinutes: Int
        get() = sp.getInt(KEY_RUN, DEFAULT_RUN).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_RUN, value) }

    var pauseMinutes: Int
        get() = sp.getInt(KEY_PAUSE, 0).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_PAUSE, value) }

    val runPlan: RunPlan get() = RunPlan(runMinutes, pauseMinutes)

    var askedForAdvertise: Boolean
        get() = sp.getBoolean(KEY_ASKED_ADVERTISE, false)
        set(value) = sp.edit { putBoolean(KEY_ASKED_ADVERTISE, value) }

    /** For the first steps on Home: something has played, and STOP was used. */
    var playedOnce: Boolean
        get() = sp.getBoolean(KEY_PLAYED_ONCE, false)
        set(value) = sp.edit { putBoolean(KEY_PLAYED_ONCE, value) }

    var stoppedOnce: Boolean
        get() = sp.getBoolean(KEY_STOPPED_ONCE, false)
        set(value) = sp.edit { putBoolean(KEY_STOPPED_ONCE, value) }

    /** The first steps on the main screen are done or were skipped. */
    var introDismissed: Boolean
        get() = sp.getBoolean(KEY_INTRO_DISMISSED, false)
        set(value) = sp.edit { putBoolean(KEY_INTRO_DISMISSED, value) }

    var askedForNotifications: Boolean
        get() = sp.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        set(value) = sp.edit { putBoolean(KEY_ASKED_NOTIFICATIONS, value) }

    // --- Mode names ---

    fun modeName(mode: Int): String = sp.getString(KEY_MODE_NAME + mode, "").orEmpty()

    fun setModeName(mode: Int, name: String) =
        sp.edit {
            putString(KEY_MODE_NAME + mode, name.trim().take(ModeNames.MAX_LENGTH))
            putLong(KEY_MODE_NAMES_AT, System.currentTimeMillis())
        }

    /** When a mode was last renamed, for syncing. */
    var modeNamesAt: Long
        get() = sp.getLong(KEY_MODE_NAMES_AT, 0)
        set(value) = sp.edit { putLong(KEY_MODE_NAMES_AT, value) }

    val modeNames: ModeNames
        get() = ModeNames((1..Command.MODE_COUNT).associateWith { modeName(it) })

    // --- One-tap controls ---

    var favourite: StartTarget
        get() = StartTarget.decode(sp.getString(KEY_FAVOURITE, null)) ?: StartTarget.DEFAULT
        set(value) = sp.edit { putString(KEY_FAVOURITE, value.encode()) }

    /** What is on Home to play with one tap, in this order. */
    var favourites: List<StartTarget>
        get() = Favourites.decode(sp.getString(KEY_FAVOURITES, "").orEmpty().split('\n'))
        set(value) = sp.edit {
            putString(KEY_FAVOURITES, Favourites.encode(value).joinToString("\n"))
            putLong(KEY_FAVOURITES_AT, System.currentTimeMillis())
        }

    /** When the favourites were last changed, for syncing. */
    var favouritesAt: Long
        get() = sp.getLong(KEY_FAVOURITES_AT, 0)
        set(value) = sp.edit { putLong(KEY_FAVOURITES_AT, value) }

    // --- Safety and privacy ---

    /** Hard limit for any session in minutes; 0 = off. */
    var maxSessionMinutes: Int
        get() = sp.getInt(KEY_MAX_SESSION, DEFAULT_MAX_SESSION).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_MAX_SESSION, value) }

    var discreetNotifications: Boolean
        get() = sp.getBoolean(KEY_DISCREET, true)
        set(value) = sp.edit { putBoolean(KEY_DISCREET, value) }

    var appLockEnabled: Boolean
        get() = sp.getBoolean(KEY_APP_LOCK, false)
        set(value) = sp.edit { putBoolean(KEY_APP_LOCK, value) }

    // --- Where it plays, and whether the device was seen to respond ---

    var playOn: PlayOn
        get() = PlayOn.entries.firstOrNull { it.name == sp.getString(KEY_PLAY_ON, null) } ?: PlayOn.DEVICE
        set(value) = sp.edit { putString(KEY_PLAY_ON, value.name) }

    var deviceKind: DeviceKind
        get() = DeviceKind.entries.firstOrNull { it.name == sp.getString(KEY_DEVICE_KIND, null) } ?: DeviceKind.BROADCAST
        set(value) = sp.edit { putString(KEY_DEVICE_KIND, value.name) }

    /** The connectable device to use, or null. */
    var linkedAddress: String?
        get() = sp.getString(KEY_LINKED_ADDRESS, null)
        set(value) = sp.edit { putString(KEY_LINKED_ADDRESS, value) }

    var linkedName: String?
        get() = sp.getString(KEY_LINKED_NAME, null)
        set(value) = sp.edit { putString(KEY_LINKED_NAME, value) }

    /** A second, connectable device that plays along, or null. */
    var secondAddress: String?
        get() = sp.getString(KEY_SECOND_ADDRESS, null)
        set(value) = sp.edit { putString(KEY_SECOND_ADDRESS, value) }

    var secondName: String?
        get() = sp.getString(KEY_SECOND_NAME, null)
        set(value) = sp.edit { putString(KEY_SECOND_NAME, value) }

    /** The two channels of a broadcast device, or the two parts of a connected one, get their own level. */
    var splitFirst: Boolean
        get() = sp.getBoolean(KEY_SPLIT_FIRST, false)
        set(value) = sp.edit { putBoolean(KEY_SPLIT_FIRST, value) }

    var splitSecond: Boolean
        get() = sp.getBoolean(KEY_SPLIT_SECOND, false)
        set(value) = sp.edit { putBoolean(KEY_SPLIT_SECOND, value) }

    /** What each point makes of the level that plays. */
    var points: Map<Point, PointSetting>
        get() = Points.decode(sp.getString(KEY_POINTS, null))
        set(value) = sp.edit { putString(KEY_POINTS, Points.encode(value)) }

    /** Wall-clock time of the last "Check device" that worked, or 0. */
    var deviceConfirmedAt: Long
        get() = sp.getLong(KEY_DEVICE_CONFIRMED, 0)
        set(value) = sp.edit { putLong(KEY_DEVICE_CONFIRMED, value) }

    // --- Records ---

    var keepRecords: Boolean
        get() = sp.getBoolean(KEY_KEEP_RECORDS, true)
        set(value) = sp.edit { putBoolean(KEY_KEEP_RECORDS, value) }

    /** Weekly goal in active minutes; 0 = none. */
    var weeklyGoalMinutes: Int
        get() = sp.getInt(KEY_WEEKLY_GOAL, 0).coerceIn(0, 7 * RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_WEEKLY_GOAL, value) }

    /** Best score per game (0 = not played). */
    fun bestScore(game: String): Int = sp.getInt(KEY_BEST + game, 0)

    fun setBestScore(game: String, score: Int) = sp.edit { putInt(KEY_BEST + game, score) }

    // --- Wi-Fi guests ---

    /** The address of another phone typed last on "Control another phone". */
    var joinAddress: String
        get() = sp.getString(KEY_JOIN_ADDRESS, null) ?: ""
        set(value) = sp.edit { putString(KEY_JOIN_ADDRESS, value) }

    /** The highest mode guests may use. */
    var shareMaxLevel: Int
        get() = sp.getInt(KEY_SHARE_MAX, 6).coerceIn(1, Command.MODE_COUNT)
        set(value) = sp.edit { putInt(KEY_SHARE_MAX, value) }

    /** People on the same Wi-Fi can join. */
    var shareWifi: Boolean
        get() = sp.getBoolean(KEY_SHARE_WIFI, true)
        set(value) = sp.edit { putBoolean(KEY_SHARE_WIFI, value) }

    /** The person's own servers. */
    var servers: List<OwnServer>
        get() = OwnServer.decode(sp.getString(KEY_SERVERS, null))
        set(value) = sp.edit { putString(KEY_SERVERS, OwnServer.encode(value)) }

    /** The server people can join through from anywhere, or null for none. */
    var shareServerId: String?
        get() = sp.getString(KEY_SHARE_SERVER, null)
        set(value) = sp.edit { putString(KEY_SHARE_SERVER, value) }

    val shareServer: OwnServer? get() = shareServerId?.let { id -> servers.firstOrNull { it.id == id } }

    var shareMode: ShareMode
        get() = ShareMode.entries.firstOrNull { it.name == sp.getString(KEY_SHARE_MODE, null) } ?: ShareMode.CONTROL
        set(value) = sp.edit { putString(KEY_SHARE_MODE, value.name) }

    var shareTurns: Boolean
        get() = sp.getBoolean(KEY_SHARE_TURNS, false)
        set(value) = sp.edit { putBoolean(KEY_SHARE_TURNS, value) }

    var turnSeconds: Int
        get() = sp.getInt(KEY_TURN_SECONDS, 120).coerceIn(ControlQueue.MIN_TURN, ControlQueue.MAX_TURN)
        set(value) = sp.edit { putInt(KEY_TURN_SECONDS, value) }

    /** The highest level this phone plays along with in two-way sync. */
    var followMaxLevel: Int
        get() = sp.getInt(KEY_FOLLOW_MAX, 5).coerceIn(1, Command.MODE_COUNT)
        set(value) = sp.edit { putInt(KEY_FOLLOW_MAX, value) }

    // --- Another AI (MCP) ---

    var mcpOn: Boolean
        get() = sp.getBoolean(KEY_MCP, false)
        set(value) = sp.edit { putBoolean(KEY_MCP, value) }

    var mcpMaxLevel: Int
        get() = sp.getInt(KEY_MCP_LEVEL, 5).coerceIn(1, Command.MODE_COUNT)
        set(value) = sp.edit { putInt(KEY_MCP_LEVEL, value) }

    var mcpMaxMinutes: Int
        get() = sp.getInt(KEY_MCP_MINUTES, 30).coerceIn(1, 240)
        set(value) = sp.edit { putInt(KEY_MCP_MINUTES, value) }

    var mcpAskFirst: Boolean
        get() = sp.getBoolean(KEY_MCP_ASK, true)
        set(value) = sp.edit { putBoolean(KEY_MCP_ASK, value) }

    var mcpHistory: Boolean
        get() = sp.getBoolean(KEY_MCP_HISTORY, false)
        set(value) = sp.edit { putBoolean(KEY_MCP_HISTORY, value) }

    // --- Automatic starts (noise, walking) ---

    var autoTrigger: AutoTrigger
        get() = AutoTrigger.entries.firstOrNull { it.name == sp.getString(KEY_AUTO_TRIGGER, null) } ?: AutoTrigger.NOISE
        set(value) = sp.edit { putString(KEY_AUTO_TRIGGER, value.name) }

    var autoTarget: StartTarget
        get() = StartTarget.decode(sp.getString(KEY_AUTO_TARGET, null)) ?: StartTarget.DEFAULT
        set(value) = sp.edit { putString(KEY_AUTO_TARGET, value.encode()) }

    /** 0..100 */
    var autoNoiseSensitivity: Int
        get() = sp.getInt(KEY_AUTO_SENSITIVITY, 50).coerceIn(0, 100)
        set(value) = sp.edit { putInt(KEY_AUTO_SENSITIVITY, value) }

    /** Seconds of quiet (or standing still) before it stops again. */
    var autoQuietSeconds: Int
        get() = sp.getInt(KEY_AUTO_QUIET, 15).coerceIn(3, 600)
        set(value) = sp.edit { putInt(KEY_AUTO_QUIET, value) }

    /** While walking, the level follows the pace instead of playing the target. */
    var autoFollowPace: Boolean
        get() = sp.getBoolean(KEY_AUTO_PACE, true)
        set(value) = sp.edit { putBoolean(KEY_AUTO_PACE, value) }

    /** How long to wait before giving up, in minutes. */
    var autoMinutes: Int
        get() = sp.getInt(KEY_AUTO_MINUTES, 60).coerceIn(1, 12 * 60)
        set(value) = sp.edit { putInt(KEY_AUTO_MINUTES, value) }

    // --- Voice ---

    var voiceKeywords: List<VoiceKeyword>
        get() = VoiceCommands.decode(sp.getString(KEY_VOICE_KEYWORDS, null))
        set(value) = sp.edit { putString(KEY_VOICE_KEYWORDS, VoiceCommands.encode(value)) }

    // --- Guide senses (each off until switched on) ---

    var guideVoice: Boolean
        get() = sp.getBoolean(KEY_GUIDE_VOICE, false)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_VOICE, value) }

    var guideCamera: Boolean
        get() = sp.getBoolean(KEY_GUIDE_CAMERA, false)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_CAMERA, value) }

    var guideMotion: Boolean
        get() = sp.getBoolean(KEY_GUIDE_MOTION, false)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_MOTION, value) }

    /** The guide says its lines aloud. */
    var guideSpeaks: Boolean
        get() = sp.getBoolean(KEY_GUIDE_SPEAKS, false)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_SPEAKS, value) }

    /** Words to mark sessions with; the person's own come after the first ones. */
    var recordLabels: List<String>
        get() = sp.getString(KEY_LABELS, null)?.split('\n')?.filter { it.isNotBlank() } ?: context.resources.getStringArray(R.array.training_labels).toList()
        set(value) = sp.edit { putString(KEY_LABELS, value.joinToString("\n")) }

    /** The last session the person did not want to note anything about. */
    var checkInSkipped: String?
        get() = sp.getString(KEY_CHECK_IN, null)
        set(value) = sp.edit { putString(KEY_CHECK_IN, value) }

    var look: Look
        get() = sp.getString(KEY_LOOK, null)?.let { name -> Look.entries.firstOrNull { it.name == name } } ?: Look.VIOLET
        set(value) = sp.edit { putString(KEY_LOOK, value.name) }

    var brightness: Brightness
        get() = sp.getString(KEY_BRIGHTNESS, null)?.let { name -> Brightness.entries.firstOrNull { it.name == name } } ?: Brightness.SYSTEM
        set(value) = sp.edit { putString(KEY_BRIGHTNESS, value.name) }

    // --- What stops it, and being discreet ---

    var guard: GuardSettings
        get() = GuardSettings.decode(sp.getString(KEY_GUARD, null))
        set(value) = sp.edit { putString(KEY_GUARD, GuardSettings.encode(value)) }

    /** When something stops it that way, the app is closed as well. */
    var guardCloses: Boolean
        get() = sp.getBoolean(KEY_GUARD_CLOSES, false)
        set(value) = sp.edit { putBoolean(KEY_GUARD_CLOSES, value) }

    /** Until then (epoch ms) nothing starts by itself or by others; set by "Emergency off". */
    var quietUntil: Long
        get() = sp.getLong(KEY_QUIET_UNTIL, 0)
        set(value) = sp.edit { putLong(KEY_QUIET_UNTIL, value) }

    /** The app does not show among the recent apps. */
    var hideFromRecents: Boolean
        get() = sp.getBoolean(KEY_HIDE_RECENTS, false)
        set(value) = sp.edit { putBoolean(KEY_HIDE_RECENTS, value) }

    /** The person's own name for the app, used inside it. */
    var ownAppName: String?
        get() = sp.getString(KEY_OWN_NAME, null)
        set(value) = sp.edit { putString(KEY_OWN_NAME, value) }

    // --- Where it is used ---

    var locationUse: LocationUse
        get() = LocationUse.entries.firstOrNull { it.name == sp.getString(KEY_LOCATION_USE, null) } ?: LocationUse.OFF
        set(value) = sp.edit { putString(KEY_LOCATION_USE, value.name) }

    /** Street pictures behind the spots and walks. Loaded only while a map is open. */
    var streets: Boolean
        get() = sp.getBoolean(KEY_STREETS, true)
        set(value) = sp.edit { putBoolean(KEY_STREETS, value) }

    /** Works out what sort of place a spot is, with map data of the area. Only together with [streets]. */
    var placeKinds: Boolean
        get() = sp.getBoolean(KEY_PLACE_KINDS, true)
        set(value) = sp.edit { putBoolean(KEY_PLACE_KINDS, value) }

    /** Where that data comes from. */
    var placeServer: String
        get() = sp.getString(KEY_PLACE_SERVER, null)?.let(MapSource::parse) ?: PlaceKinds.OPEN_STREET_MAP
        set(value) = sp.edit { putString(KEY_PLACE_SERVER, value) }

    /** Where they come from; OpenStreetMap unless the person chose another server. */
    var mapServer: String
        get() = sp.getString(KEY_MAP_SERVER, null)?.let(MapSource::parse) ?: MapSource.OPEN_STREET_MAP
        set(value) = sp.edit { putString(KEY_MAP_SERVER, value) }

    /** Switches the place by itself when the app is opened there. */
    var placeByLocation: Boolean
        get() = sp.getBoolean(KEY_PLACE_BY_LOCATION, false)
        set(value) = sp.edit { putBoolean(KEY_PLACE_BY_LOCATION, value) }

    /** Times taken from the phone's calendar for plans and suggestions. */
    var useCalendar: Boolean
        get() = sp.getBoolean(KEY_USE_CALENDAR, false)
        set(value) = sp.edit { putBoolean(KEY_USE_CALENDAR, value) }

    // --- Autopilot ---

    var pilotStyle: PlayStyle
        get() = PlayStyle.entries.firstOrNull { it.name == sp.getString(KEY_PILOT_STYLE, null) } ?: PlayStyle.WAVES
        set(value) = sp.edit { putString(KEY_PILOT_STYLE, value.name) }

    /** 0 = until STOP. */
    var pilotMinutes: Int
        get() = sp.getInt(KEY_PILOT_MINUTES, 15).coerceIn(0, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_PILOT_MINUTES, value) }

    var pilotMax: Int
        get() = sp.getInt(KEY_PILOT_MAX, 7).coerceIn(1, Command.MODE_COUNT)
        set(value) = sp.edit { putInt(KEY_PILOT_MAX, value) }

    /** What the autopilot learned. */
    var taste: Taste
        get() = sp.getString(KEY_TASTE, null)?.let { runCatching { kotlinx.serialization.json.Json.decodeFromString(Taste.serializer(), it) }.getOrNull() } ?: Taste()
        set(value) = sp.edit { putString(KEY_TASTE, kotlinx.serialization.json.Json.encodeToString(Taste.serializer(), value)) }

    /** Wheels the person made. */
    var wheels: List<OwnWheel>
        get() = OwnWheel.decode(sp.getString(KEY_WHEELS, null))
        set(value) = sp.edit { putString(KEY_WHEELS, OwnWheel.encode(value)) }

    /** How many seconds a wheel spins. */
    var wheelSeconds: Int
        get() = sp.getInt(KEY_WHEEL_SECONDS, 4).coerceIn(1, 10)
        set(value) = sp.edit { putInt(KEY_WHEEL_SECONDS, value) }

    // --- Environment ---

    var shakeToStop: Boolean
        get() = sp.getBoolean(KEY_SHAKE, true)
        set(value) = sp.edit { putBoolean(KEY_SHAKE, value) }

    var stopOnScreenOff: Boolean
        get() = sp.getBoolean(KEY_SCREEN_OFF, false)
        set(value) = sp.edit { putBoolean(KEY_SCREEN_OFF, value) }

    // --- Live control ---

    var liveHoldToRun: Boolean
        get() = sp.getBoolean(KEY_HOLD_TO_RUN, true)
        set(value) = sp.edit { putBoolean(KEY_HOLD_TO_RUN, value) }

    /** 0..100 */
    var liveSoundSensitivity: Int
        get() = sp.getInt(KEY_SOUND_SENSITIVITY, 50).coerceIn(0, 100)
        set(value) = sp.edit { putInt(KEY_SOUND_SENSITIVITY, value) }

    var liveSource: String
        get() = sp.getString(KEY_LIVE_SOURCE, "touch").orEmpty()
        set(value) = sp.edit { putString(KEY_LIVE_SOURCE, value) }

    // --- Creating scenes (last choices) ---

    var generateStyle: String
        get() = sp.getString(KEY_GEN_STYLE, "MIXED").orEmpty()
        set(value) = sp.edit { putString(KEY_GEN_STYLE, value) }

    var generateMinutes: Int
        get() = sp.getInt(KEY_GEN_MINUTES, 15).coerceIn(1, RunPlan.MAX_MINUTES)
        set(value) = sp.edit { putInt(KEY_GEN_MINUTES, value) }

    var generateVariety: Float
        get() = sp.getFloat(KEY_GEN_VARIETY, 0.5f).coerceIn(0f, 1f)
        set(value) = sp.edit { putFloat(KEY_GEN_VARIETY, value) }

    var generateUseAi: Boolean
        get() = sp.getBoolean(KEY_GEN_USE_AI, true)
        set(value) = sp.edit { putBoolean(KEY_GEN_USE_AI, value) }

    /** Guided live sessions: let the on-device model decide (when one is installed). */
    var guideUseAi: Boolean
        get() = sp.getBoolean(KEY_GUIDE_USE_AI, true)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_USE_AI, value) }

    // --- On-device AI ---

    /** The models on this phone, see ModelShelf. */
    var aiModels: String?
        get() = sp.getString(KEY_AI_MODELS, null)
        set(value) = sp.edit { putString(KEY_AI_MODELS, value) }

    /** Name of the only model earlier versions could hold; null once it was taken over. */
    var oldAiModelName: String?
        get() = sp.getString(KEY_AI_MODEL, null)
        set(value) = sp.edit { putString(KEY_AI_MODEL, value) }

    /** The model chosen for a job; null = the best one is picked. */
    fun modelFor(job: ModelJob): String? = sp.getString(KEY_AI_JOB + job.name, null)

    fun setModelFor(job: ModelJob, id: String?) = sp.edit { putString(KEY_AI_JOB + job.name, id) }

    /** Hugging Face access token for licence-gated models (stored only on this phone). */
    var hfToken: String?
        get() = sp.getString(KEY_HF_TOKEN, null)
        set(value) = sp.edit { putString(KEY_HF_TOKEN, value?.trim()) }

    /** Catalog id of a partially downloaded model, so the download can resume. */
    var aiPartialId: String?
        get() = sp.getString(KEY_AI_PARTIAL, null)
        set(value) = sp.edit { putString(KEY_AI_PARTIAL, value) }

    /** Where the AI runs: this phone, the person's computer, or a service with their own key. */
    var aiPlace: AiPlace
        get() = AiPlace.entries.firstOrNull { it.name == sp.getString(KEY_AI_PLACE, null) }
            ?: if (sp.getBoolean(KEY_AI_CLOUD, false)) AiPlace.SERVICE else AiPlace.PHONE
        set(value) = sp.edit { putString(KEY_AI_PLACE, value.name) }

    var computerServer: ComputerServer
        get() = ComputerServer.entries.firstOrNull { it.name == sp.getString(KEY_PC_SERVER, null) } ?: ComputerServer.OLLAMA
        set(value) = sp.edit { putString(KEY_PC_SERVER, value.name) }

    /** The computer's address as typed. */
    var computerAddress: String?
        get() = sp.getString(KEY_PC_ADDRESS, null)
        set(value) = sp.edit { putString(KEY_PC_ADDRESS, value) }

    var computerModel: String?
        get() = sp.getString(KEY_PC_MODEL, null)
        set(value) = sp.edit { putString(KEY_PC_MODEL, value) }

    // --- Who the AI is and what it may know ---

    /** The character for new chats and sessions. */
    var personaId: String
        get() = sp.getString(KEY_PERSONA, null) ?: Persona.BUILT_IN.first().id
        set(value) = sp.edit { putString(KEY_PERSONA, value) }

    var memoryOn: Boolean
        get() = sp.getBoolean(KEY_MEMORY, true)
        set(value) = sp.edit { putBoolean(KEY_MEMORY, value) }

    /** Memory and habits may also go to a service on the internet, as part of a question. */
    var memoryToService: Boolean
        get() = sp.getBoolean(KEY_MEMORY_SERVICE, false)
        set(value) = sp.edit { putBoolean(KEY_MEMORY_SERVICE, value) }

    /** The plan for a guided session in the person's own words, as written last. */
    var guidePlan: String
        get() = sp.getString(KEY_GUIDE_PLAN, "").orEmpty()
        set(value) = sp.edit { putString(KEY_GUIDE_PLAN, value.take(SessionBrief.MAX_WORDS)) }

    var guideTasks: Boolean
        get() = sp.getBoolean(KEY_GUIDE_TASKS, false)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_TASKS, value) }

    /** The guide reads the mood from how things are said. */
    var guideMood: Boolean
        get() = sp.getBoolean(KEY_GUIDE_MOOD, true)
        set(value) = sp.edit { putBoolean(KEY_GUIDE_MOOD, value) }

    // --- Where the person is ---

    var placeId: String
        get() = sp.getString(KEY_PLACE, null) ?: PlaceMode.HOME.id
        set(value) = sp.edit { putString(KEY_PLACE, value) }

    // --- Backup and sync ---

    /** A random name for this installation, so counts from two devices are told apart. */
    val installId: String
        get() = sp.getString(KEY_INSTALL, null) ?: java.util.UUID.randomUUID().toString().take(8).also { id -> sp.edit { putString(KEY_INSTALL, id) } }

    /** The file all of the person's devices keep in step with; null = sync is off. */
    var syncFile: String?
        get() = sp.getString(KEY_SYNC_FILE, null)
        set(value) = sp.edit { putString(KEY_SYNC_FILE, value) }

    var syncedAt: Long
        get() = sp.getLong(KEY_SYNCED_AT, 0)
        set(value) = sp.edit { putLong(KEY_SYNCED_AT, value) }

    /** The version of the terms the person agreed to; 0 = none yet. */
    var termsAccepted: Int
        get() = sp.getInt(KEY_TERMS, 0)
        set(value) = sp.edit { putInt(KEY_TERMS, value) }

    var cloudProvider: CloudProvider?
        get() = CloudProvider.entries.firstOrNull { it.name == sp.getString(KEY_CLOUD_PROVIDER, null) }
        set(value) = sp.edit { putString(KEY_CLOUD_PROVIDER, value?.name) }

    /** Address for "Other or own server". */
    var cloudUrl: String?
        get() = sp.getString(KEY_CLOUD_URL, null)
        set(value) = sp.edit { putString(KEY_CLOUD_URL, value) }

    var cloudModel: String?
        get() = sp.getString(KEY_CLOUD_MODEL, null)
        set(value) = sp.edit { putString(KEY_CLOUD_MODEL, value) }

    // --- Scheduled start ---

    /** All alarms. The single scheduled start of earlier versions becomes the first one. */
    var alarms: List<Alarm>
        get() = sp.getString(KEY_ALARMS, null)?.let(Alarms::decode) ?: oldSchedule()
        set(value) = sp.edit { putString(KEY_ALARMS, Alarms.encode(value)) }

    private fun oldSchedule(): List<Alarm> {
        if (!sp.contains("schedule_hour") && !sp.getBoolean("schedule_enabled", false)) return emptyList()
        val target = sp.getString("schedule_target", null)?.takeIf { StartTarget.decode(it) != null } ?: StartTarget.DEFAULT.encode()
        return listOf(
            Alarm(
                id = 1,
                hour = sp.getInt("schedule_hour", 7).coerceIn(0, 23),
                minute = sp.getInt("schedule_minute", 0).coerceIn(0, 59),
                repeats = sp.getBoolean("schedule_repeat", false),
                enabled = sp.getBoolean("schedule_enabled", false),
                target = target,
            ),
        )
    }

    /** Wall-clock time (epoch ms) an alarm was last armed for, to notice one that was missed. */
    fun alarmDue(id: Int): Long = sp.getLong(KEY_ALARM_DUE + id, 0)

    fun setAlarmDue(id: Int, epochMs: Long) = sp.edit { putLong(KEY_ALARM_DUE + id, epochMs) }

    /** The device a session is open on now. Still set when the app starts: it ended without sending STOP. */
    var openDevice: String?
        get() = sp.getString(KEY_OPEN_DEVICE, null)
        set(value) = sp.edit { putString(KEY_OPEN_DEVICE, value) }

    /** Message shown on the schedule screen, e.g. a missed start. */
    var scheduleNotice: String?
        get() = sp.getString(KEY_SCHEDULE_NOTICE, null)
        set(value) = sp.edit { putString(KEY_SCHEDULE_NOTICE, value) }

    // --- Presets ---

    var presetsJson: String?
        get() = sp.getString(KEY_PRESETS, null)
        set(value) = sp.edit { putString(KEY_PRESETS, value) }

    companion object {
        private const val KEY_GUARD = "guard"
        private const val KEY_OPEN_DEVICE = "open_device"
        private const val KEY_GUARD_CLOSES = "guard_closes"
        private const val KEY_QUIET_UNTIL = "quiet_until"
        private const val KEY_HIDE_RECENTS = "hide_recents"
        private const val KEY_OWN_NAME = "own_app_name"
        private const val KEY_LOCATION_USE = "location_use"
        private const val KEY_PLACE_BY_LOCATION = "place_by_location"
        private const val KEY_USE_CALENDAR = "use_calendar"
        private const val KEY_PILOT_STYLE = "pilot_style"
        private const val KEY_PILOT_MINUTES = "pilot_minutes"
        private const val KEY_PILOT_MAX = "pilot_max"
        private const val KEY_TASTE = "taste"
        private const val KEY_WHEELS = "wheels"
        private const val KEY_WHEEL_SECONDS = "wheel_seconds"
        const val DEFAULT_MAX_SESSION = 60

        /** A mode stops by itself after this many minutes unless the timer says otherwise. */
        const val DEFAULT_RUN = 15

        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_RUN = "run_minutes"
        private const val KEY_PAUSE = "pause_minutes"
        private const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
        private const val KEY_ASKED_ADVERTISE = "asked_advertise"
        private const val KEY_INTRO_DISMISSED = "intro_dismissed"
        private const val KEY_MODE_NAME = "mode_name_"
        private const val KEY_FAVOURITE = "favourite"
        private const val KEY_FAVOURITES = "favourites"
        private const val KEY_FAVOURITES_AT = "favourites_at"
        private const val KEY_PLAYED_ONCE = "played_once"
        private const val KEY_STOPPED_ONCE = "stopped_once"
        private const val KEY_MAX_SESSION = "max_session_minutes"
        private const val KEY_DISCREET = "discreet_notifications"
        private const val KEY_APP_LOCK = "app_lock"
        private const val KEY_SCHEDULE_NOTICE = "schedule_notice"
        private const val KEY_PRESETS = "presets"
        private const val KEY_ALARMS = "alarms"
        private const val KEY_ALARM_DUE = "alarm_due_"
        private const val KEY_DEVICE_KIND = "device_kind"
        private const val KEY_LINKED_ADDRESS = "linked_address"
        private const val KEY_LINKED_NAME = "linked_name"
        private const val KEY_SECOND_ADDRESS = "second_address"
        private const val KEY_SECOND_NAME = "second_name"
        private const val KEY_SPLIT_FIRST = "split_first"
        private const val KEY_SPLIT_SECOND = "split_second"
        private const val KEY_POINTS = "points"
        private const val KEY_AI_CLOUD = "ai_use_cloud"
        private const val KEY_CLOUD_PROVIDER = "cloud_provider"
        private const val KEY_CLOUD_URL = "cloud_url"
        private const val KEY_CLOUD_MODEL = "cloud_model"
        private const val KEY_PLAY_ON = "play_on"
        private const val KEY_DEVICE_CONFIRMED = "device_confirmed_at"
        private const val KEY_KEEP_RECORDS = "keep_records"
        private const val KEY_WEEKLY_GOAL = "weekly_goal"
        private const val KEY_BEST = "best_"
        private const val KEY_SHARE_MAX = "share_max_level"
        private const val KEY_SHARE_WIFI = "share_wifi"
        private const val KEY_SERVERS = "servers"
        private const val KEY_SHARE_SERVER = "share_server"
        private const val KEY_SHARE_MODE = "share_mode"
        private const val KEY_SHARE_TURNS = "share_turns"
        private const val KEY_TURN_SECONDS = "turn_seconds"
        private const val KEY_FOLLOW_MAX = "follow_max_level"
        private const val KEY_MCP = "mcp_on"
        private const val KEY_MCP_LEVEL = "mcp_max_level"
        private const val KEY_MCP_MINUTES = "mcp_max_minutes"
        private const val KEY_MCP_ASK = "mcp_ask_first"
        private const val KEY_MCP_HISTORY = "mcp_history"
        private const val KEY_JOIN_ADDRESS = "join_address"
        private const val KEY_AUTO_TRIGGER = "auto_trigger"
        private const val KEY_AUTO_TARGET = "auto_target"
        private const val KEY_AUTO_SENSITIVITY = "auto_sensitivity"
        private const val KEY_AUTO_QUIET = "auto_quiet"
        private const val KEY_AUTO_PACE = "auto_pace"
        private const val KEY_AUTO_MINUTES = "auto_minutes"
        private const val KEY_VOICE_KEYWORDS = "voice_keywords"
        private const val KEY_GUIDE_VOICE = "guide_voice"
        private const val KEY_GUIDE_CAMERA = "guide_camera"
        private const val KEY_GUIDE_MOTION = "guide_motion"
        private const val KEY_GUIDE_SPEAKS = "guide_speaks"
        private const val KEY_LOOK = "look"
        private const val KEY_LABELS = "record_labels"
        private const val KEY_CHECK_IN = "check_in_skipped"
        private const val KEY_BRIGHTNESS = "brightness"
        private const val KEY_SHAKE = "shake_to_stop"
        private const val KEY_SCREEN_OFF = "stop_on_screen_off"
        private const val KEY_HOLD_TO_RUN = "live_hold_to_run"
        private const val KEY_SOUND_SENSITIVITY = "live_sound_sensitivity"
        private const val KEY_LIVE_SOURCE = "live_source"
        private const val KEY_GEN_STYLE = "generate_style"
        private const val KEY_GEN_MINUTES = "generate_minutes"
        private const val KEY_GEN_VARIETY = "generate_variety"
        private const val KEY_GEN_USE_AI = "generate_use_ai"
        private const val KEY_GUIDE_USE_AI = "guide_use_ai"
        private const val KEY_AI_MODEL = "ai_model_name"
        private const val KEY_AI_MODELS = "ai_models"
        private const val KEY_AI_JOB = "ai_model_for_"
        private const val KEY_AI_PLACE = "ai_place"
        private const val KEY_PC_SERVER = "computer_server"
        private const val KEY_PC_ADDRESS = "computer_address"
        private const val KEY_PC_MODEL = "computer_model"
        private const val KEY_PERSONA = "persona"
        private const val KEY_MEMORY = "memory_on"
        private const val KEY_MEMORY_SERVICE = "memory_to_service"
        private const val KEY_GUIDE_PLAN = "guide_plan"
        private const val KEY_GUIDE_TASKS = "guide_tasks"
        private const val KEY_GUIDE_MOOD = "guide_mood"
        private const val KEY_PLACE = "place"
        private const val KEY_INSTALL = "install_id"
        private const val KEY_SYNC_FILE = "sync_file"
        private const val KEY_SYNCED_AT = "synced_at"
        private const val KEY_STREETS = "map_streets"
        private const val KEY_MAP_SERVER = "map_server"
        private const val KEY_PLACE_KINDS = "place_kinds"
        private const val KEY_PLACE_SERVER = "place_server"
        private const val KEY_TERMS = "terms_accepted"
        private const val KEY_MODE_NAMES_AT = "mode_names_at"
        private const val KEY_HF_TOKEN = "hf_token"
        private const val KEY_AI_PARTIAL = "ai_partial_id"
    }
}
