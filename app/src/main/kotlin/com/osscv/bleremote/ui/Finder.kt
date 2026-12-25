package com.osscv.bleremote.ui

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.Lookup
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.RecordFilter
import com.osscv.bleremote.core.SceneInfo
import com.osscv.bleremote.core.Scenes
import com.osscv.bleremote.core.StartTarget
import com.osscv.bleremote.control.Targets
import com.osscv.bleremote.data.Prefs
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.data.UserStore

/** Everything the app can do, with the words people may use for it, for [SearchActivity]. */
class Finder(private val activity: BaseActivity, private val gate: CommandGate) {

    /** [play] is there for what can be started at once. */
    class Item(val entry: Lookup.Entry, @DrawableRes val icon: Int, val group: Group, val play: ProgramSpec? = null, val open: () -> Unit)

    enum class Group(@StringRes val title: Int) {
        PLAY(R.string.search_play), AI(R.string.search_ai), TOGETHER(R.string.search_together), TRAINING(R.string.search_training),
        PLAN(R.string.search_plan), SAFETY(R.string.search_safety), DEVICE(R.string.search_device), DATA(R.string.search_data), LOOK(R.string.search_look),
        /** Not in the overview, only found by searching. */
        OWN(0),
    }

    val items: List<Item> by lazy { functions() + settings() + own() }

    fun find(query: String): List<Item> = Lookup.find(items.map { it.entry }, query, most = 14).map { items[it] }

    private fun s(@StringRes id: Int) = activity.getString(id)

    private fun screen(type: Class<*>) = activity.startActivity(Intent(activity, type))

    private fun tab(name: String) = activity.startActivity(
        Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(MainActivity.EXTRA_TAB, name),
    )

    private fun item(group: Group, @DrawableRes icon: Int, @StringRes title: Int, words: String, path: String = s(group.title), open: () -> Unit) =
        Item(Lookup.Entry(s(title), path, words), icon, group, open = open)

    /** Something inside [type]: opens the screen and points at the row with that title. */
    private fun inside(group: Group, @DrawableRes icon: Int, @StringRes title: Int, @StringRes where: Int, type: Class<*>, words: String, @StringRes pointAt: Int = title) =
        item(group, icon, title, words, s(where)) { activity.startActivity(ScreenActivity.at(activity, type, pointAt)) }

    private fun functions() = listOf(
        item(Group.PLAY, R.drawable.ic_library, R.string.scenes_title, "ready made programs patterns presets") { tab(MainActivity.TAB_SCENES) },
        item(Group.PLAY, R.drawable.ic_list, R.string.programs_title, "own saved patterns steps editor create new") { tab(MainActivity.TAB_PROGRAMS) },
        item(Group.PLAY, R.drawable.ic_auto_awesome, R.string.generate_title, "generate new random program length mood invent") { Sheets.generate(activity, gate) { tab(MainActivity.TAB_PROGRAMS) } },
        item(Group.PLAY, R.drawable.ic_pilot, R.string.pilot_title, "auto automatic style algorithm learns like dislike edge surprise") { screen(AutopilotActivity::class.java) },
        item(Group.PLAY, R.drawable.ic_touch, R.string.live_title, "finger touch draw shake movement sound microphone voice real time") { screen(LiveActivity::class.java) },
        item(Group.PLAY, R.drawable.ic_wave, R.string.wave_title, "own pattern manual curve save") { activity.startActivity(WaveActivity.intent(activity)) },
        item(Group.PLAY, R.drawable.ic_movie, R.string.video_title, "film music song audio file beat sync") { screen(VideoActivity::class.java) },
        item(Group.PLAY, R.drawable.ic_wheel, R.string.wheel_title, "spinner random choose luck fortune chance") { screen(WheelActivity::class.java) },
        item(Group.PLAY, R.drawable.ic_game, R.string.games_title, "play game dice memory reaction without device") { screen(GamesActivity::class.java) },

        item(Group.AI, R.drawable.ic_chat, R.string.header_assistant, "assistant ai ask chat describe help question") { tab(MainActivity.TAB_ASSISTANT) },
        item(Group.AI, R.drawable.ic_auto_awesome, R.string.guide_title, "live control camera voice coach talk tasks mood feeling emotion") { screen(GuideActivity::class.java) },
        item(Group.AI, R.drawable.ic_download, R.string.ai_title, "model download byok key api service gemma qwen deepseek glm ollama lm studio computer provider") { screen(AiActivity::class.java) },
        item(Group.AI, R.drawable.ic_person, R.string.persona_title, "name role person personality nova luna rename ai") { PersonaSheet.pick(activity, Prefs(activity).personaId) { Prefs(activity).personaId = it.id } },
        item(Group.AI, R.drawable.ic_skill, R.string.skills_rules, "learn teach skill rule instruction plan file") { activity.startActivity(SkillsActivity.intent(activity)) },
        item(Group.AI, R.drawable.ic_library, R.string.memory_title, "remember habits likes dislikes knows about me forget") { screen(MemoryActivity::class.java) },
        item(Group.AI, R.drawable.ic_chart, R.string.usage_title, "tokens speed cost time how many") { screen(UsageActivity::class.java) },
        item(Group.AI, R.drawable.ic_sync, R.string.mcp_title, "mcp claude chatgpt agent external connect tool") { screen(McpActivity::class.java) },

        item(Group.TOGETHER, R.drawable.ic_group, R.string.connect_title, "partner friends wifi lan remote share control others people browser pc computer invite code pin") { screen(ConnectActivity::class.java) },
        item(Group.TOGETHER, R.drawable.ic_phone, R.string.join_title, "join code partner friend guest link") { screen(JoinActivity::class.java) },
        inside(Group.TOGETHER, R.drawable.ic_shuffle, R.string.party_turns, R.string.connect_title, ConnectActivity::class.java, "queue line several people who next"),
        item(Group.TOGETHER, R.drawable.ic_server, R.string.server_title, "host endpoint relay internet anywhere own url far distance") { screen(ServersActivity::class.java) },
        item(Group.TOGETHER, R.drawable.ic_share, R.string.share_title, "export import file send backup program wave character chat") { tab(MainActivity.TAB_SHARE) },

        item(Group.TRAINING, R.drawable.ic_chart, R.string.header_activity, "records history statistics log training calendar streak goal week") { tab(MainActivity.TAB_ACTIVITY) },
        item(Group.TRAINING, R.drawable.ic_trophy, R.string.report_title, "year month yearly summary card statistics habits") { screen(ReportActivity::class.java) },
        item(Group.TRAINING, R.drawable.ic_search, R.string.find_title, "history trace filter records past which when device") { FindActivity.open(activity, RecordFilter()) },
        item(Group.TRAINING, R.drawable.ic_place, R.string.map_title, "location geography walk distance home work gps where street openstreetmap") { MapActivity.open(activity, null as String?) },
        item(Group.TRAINING, R.drawable.ic_cafe, R.string.where_title, "indoor outdoor inside outside cafe restaurant mall shop park hotel station label tag route track run bike kind statistics analysis") { WhereActivity.open(activity) },

        item(Group.PLAN, R.drawable.ic_calendar, R.string.planner_title, "calendar schedule appointment google outlook plan free time") { screen(PlannerActivity::class.java) },
        inside(Group.PLAN, R.drawable.ic_alarm, R.string.alarms, R.string.auto_title, AutomaticActivity::class.java, "wake up clock morning repeat time"),
        item(Group.PLAN, R.drawable.ic_bolt, R.string.auto_title, "start by itself noise walking movement trigger steps wait") { screen(AutomaticActivity::class.java) },
        item(Group.PLAN, R.drawable.ic_home, R.string.place_title, "place mode outside outdoors work travel home not alone limit") { PlaceSheet.pick(activity) {} },

        item(Group.SAFETY, R.drawable.ic_shield, R.string.guard_title, "call meeting headphones quiet do not disturb prevent block") { screen(GuardActivity::class.java) },
        inside(Group.SAFETY, R.drawable.ic_power, R.string.emergency_title, R.string.guard_title, GuardActivity::class.java, "urgent quick panic off volume face down fast hide"),
        item(Group.SAFETY, R.drawable.ic_hide, R.string.disguise_title, "hide icon app name rename disguise secret recents search") { screen(DisguiseActivity::class.java) },

        item(Group.DEVICE, R.drawable.ic_stat_remote, R.string.search_device_now, "connect bluetooth choose available connected battery scan pair") { DeviceSheet.show(activity, gate) {} },
        item(Group.DEVICE, R.drawable.ic_list, R.string.devices_title, "rename name add several list used") { screen(DevicesActivity::class.java) },
        item(Group.DEVICE, R.drawable.ic_points, R.string.points_title, "two second channel separate both at once") { screen(PointsActivity::class.java) },
        item(Group.DEVICE, R.drawable.ic_tune, R.string.test_title, "check commands packet advanced debug raw") { screen(TestActivity::class.java) },

        item(Group.DATA, R.drawable.ic_library, R.string.data_title, "export import backup delete clear erase storage") { screen(DataActivity::class.java) },
        inside(Group.DATA, R.drawable.ic_sync, R.string.sync_title, R.string.data_title, DataActivity::class.java, "sync synchronise other phone tablet cloud drive"),
        inside(Group.DATA, R.drawable.ic_delete, R.string.data_clear, R.string.data_title, DataActivity::class.java, "delete erase remove day month all records"),
        item(Group.DATA, R.drawable.ic_lock, R.string.privacy_title, "privacy data collected tracking") { LegalActivity.show(activity, LegalActivity.Paper.PRIVACY) },
        item(Group.DATA, R.drawable.ic_check, R.string.terms_title, "agreement legal age law responsible licence") { LegalActivity.show(activity, LegalActivity.Paper.TERMS) },
        item(Group.DATA, R.drawable.ic_warning, R.string.disclaimer_title, "warranty liability responsible medical risk legal") { LegalActivity.show(activity, LegalActivity.Paper.DISCLAIMER) },
        item(Group.LOOK, R.drawable.ic_settings, R.string.settings_title, "options preferences") { screen(SettingsActivity::class.java) },
    )

    private fun settings(): List<Item> {
        fun set(group: Group, @DrawableRes icon: Int, @StringRes title: Int, words: String, @StringRes pointAt: Int = title) =
            inside(group, icon, title, R.string.settings_title, SettingsActivity::class.java, words, pointAt)
        return listOf(
            set(Group.SAFETY, R.drawable.ic_timer, R.string.auto_stop, "limit maximum time end by itself how long"),
            set(Group.SAFETY, R.drawable.ic_phone, R.string.shake_to_stop, "movement quick off"),
            set(Group.SAFETY, R.drawable.ic_lock, R.string.stop_on_screen_off, "power button lock"),
            set(Group.SAFETY, R.drawable.ic_lock, R.string.app_lock, "pin fingerprint password protect secure"),
            set(Group.SAFETY, R.drawable.ic_stat_remote, R.string.discreet, "neutral text lock screen private"),
            set(Group.LOOK, R.drawable.ic_star, R.string.look_colours, "theme design violet black green wallpaper style"),
            set(Group.LOOK, R.drawable.ic_chat, R.string.language, "chinese english 中文 简体 translate translation"),
            set(Group.LOOK, R.drawable.ic_moon, R.string.look_brightness, "dark light mode night theme"),
            set(Group.LOOK, R.drawable.ic_edit, R.string.mode_names, "rename mode level label"),
            set(Group.LOOK, R.drawable.ic_bolt, R.string.favourite, "quick settings tile widget home screen one tap start"),
            set(Group.LOOK, R.drawable.ic_voice, R.string.voice_own, "keyword voice command say word speak"),
            set(Group.LOOK, R.drawable.ic_link, R.string.about_repo, "source code github repository version update download"),
            set(Group.DEVICE, R.drawable.ic_key, R.string.device_id, "address hex number", pointAt = R.string.section_device),
            set(Group.DATA, R.drawable.ic_chart, R.string.keep_records, "history off do not save"),
        )
    }

    /** Modes, scenes, own programs, characters and places by their names. */
    private fun own(): List<Item> {
        val prefs = Prefs(activity)
        val modes = (1..Command.MODE_COUNT).map { n ->
            val spec = Targets.resolve(activity, StartTarget.Mode(n))!!
            Item(Lookup.Entry(prefs.modeNames.mode(n), s(R.string.modes_title), "mode $n level $n"), R.drawable.ic_power, Group.OWN, spec) { play(spec, Origin.MODES) }
        }
        val scenes = Scenes.all.map { scene ->
            Item(Lookup.Entry(scene.title, activity.getString(R.string.search_scene, SceneInfo.lengthLabel(scene.spec)), "${scene.category.label} ${scene.description}"), iconFor(scene.spec), Group.OWN, scene.spec) {
                Sheets.scene(activity, gate, scene) {}
            }
        }
        val programs = ProgramStore(activity).all().map { p ->
            Item(Lookup.Entry(p.spec.name, s(R.string.programs_title), "program"), iconFor(p.spec), Group.OWN, p.spec) {
                activity.startActivity(Intent(activity, ProgramEditorActivity::class.java).putExtra(ProgramEditorActivity.EXTRA_PRESET_ID, p.id))
            }
        }
        val store = UserStore.get(activity)
        val places = store.places.value.map { p ->
            Item(Lookup.Entry(p.name, s(R.string.place_title), "place"), R.drawable.ic_place, Group.OWN) { PlaceSheet.pick(activity) {} }
        }
        return modes + scenes + programs + places
    }

    fun play(spec: ProgramSpec, origin: Origin = Origin.PROGRAM) = gate.run(needsBluetooth = true) { RemoteCommands.start(activity, spec, origin) }
}
