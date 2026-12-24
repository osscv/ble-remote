package com.osscv.bleremote.ui

import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.osscv.bleremote.R
import com.osscv.bleremote.control.RemoteCommands
import com.osscv.bleremote.control.SessionStore
import com.osscv.bleremote.core.AudioMapper
import com.osscv.bleremote.core.Command
import com.osscv.bleremote.core.LevelTrack
import com.osscv.bleremote.core.Origin
import com.osscv.bleremote.core.ProgramSpec
import com.osscv.bleremote.core.SeqStep
import com.osscv.bleremote.core.SessionState
import com.osscv.bleremote.core.SoundStyle
import com.osscv.bleremote.data.ProgramStore
import com.osscv.bleremote.sense.SoundFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays a video or song and turns its sound into levels, in sync. The file is read ahead
 * of time, so quiet and loud are judged over the whole of it.
 */
class VideoActivity : ScreenActivity(R.string.video_title) {

    private val handler = Handler(Looper.getMainLooper())
    private var uri: Uri? = null
    private var title = ""
    private var loudness: FloatArray? = null
    private var track: LevelTrack? = null
    private var player: MediaPlayer? = null
    private var ready = false
    private var job: Job? = null
    private var style = SoundStyle.LOUDNESS
    private var strength = 0
    private var progress: ProgressLine? = null

    /** The session the file plays in; 0 until Play is tapped. */
    private var session = 0L
    private var sent = -1

    private var playButton: MaterialButton? = null
    private var seek: Slider? = null
    private var clock: TextView? = null
    private var preview: TimelineView? = null
    private var dragging = false

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked -> picked?.let(::open) }

    private val ticker = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (!ready || !p.isPlaying) return
            follow(p)
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("uri")?.let { open(Uri.parse(it)) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("uri", uri?.toString())
    }

    override fun onStop() {
        stopPlaying()
        super.onStop()
    }

    override fun onDestroy() {
        job?.cancel()
        player?.release()
        player = null
        super.onDestroy()
    }

    override fun render() {
        if (content.childCount == 0) build()
    }

    // --- Choosing and reading ---

    private fun open(picked: Uri) {
        stopPlaying()
        player?.release()
        player = null
        ready = false
        uri = picked
        track = null
        loudness = null
        title = nameOf(picked)
        build()
        job?.cancel()
        job = lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                val scope = this
                runCatching {
                    SoundFile.loudness(
                        applicationContext, picked,
                        onProgress = { handler.post { progress?.fraction = it } },
                        cancelled = { !scope.isActive },
                    )
                }
            }
            if (picked != uri) return@launch
            result.onSuccess {
                loudness = it
                map()
                build()
            }.onFailure { e ->
                uri = null
                build()
                Toast.makeText(this@VideoActivity, if (e is SoundFile.NoSound) getString(R.string.video_no_sound) else e.message ?: getString(R.string.video_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun nameOf(picked: Uri): String = runCatching {
        contentResolver.query(picked, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.substringBeforeLast('.')?.take(ProgramSpec.MAX_NAME) ?: getString(R.string.video_untitled)

    private fun map() {
        track = loudness?.let { AudioMapper.map(it, style, strength) }
        preview?.setTimeline(outline())
    }

    /** The whole file as a short drawing. */
    private fun outline() = ProgramSpec.Custom("x", (track?.outline(60) ?: listOf(0)).map { SeqStep(it, 1) }).timeline()

    // --- Layout ---

    private fun build() {
        content.removeAllViews()
        playButton = null
        seek = null
        clock = null
        preview = null
        progress = null
        val file = uri
        if (file == null) {
            content.card(top = 8, padding = 20) {
                addView(badge(R.drawable.ic_movie, size = 56))
                text(getString(R.string.video_intro_title), M.attr.textAppearanceHeadlineSmall, top = 14)
                soft(getString(R.string.video_intro_text), top = 6)
                button(getString(R.string.video_pick), R.drawable.ic_movie, top = 18) { pick.launch(arrayOf("video/*", "audio/*")) }
            }
            content.card(top = 10) { row(R.drawable.ic_mic, getString(R.string.video_other), getString(R.string.video_other_text)) { startActivity(android.content.Intent(this@VideoActivity, LiveActivity::class.java)) } }
            return
        }
        if (track == null) {
            content.card(top = 8, padding = 20) {
                text(title, M.attr.textAppearanceTitleLarge)
                soft(getString(R.string.video_reading), top = 4)
                progress = ProgressLine(context).also { add(it, top = 14, height = dp(8)) }
            }
            return
        }
        val surface = SurfaceView(this)
        val stage = FrameLayout(this).apply {
            visibility = View.GONE
            addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        content.add(stage, top = 8, height = dp(210))
        prepare(file, surface, stage)
        content.card(top = 8, padding = 16) {
            text(title, M.attr.textAppearanceTitleLarge)
            preview = TimelineView(context).also {
                it.setTimeline(outline())
                add(it, top = 10, height = dp(72))
            }
            seek = slider(0f, 1f, 0f, 0f, getString(R.string.video_position)) {}.also { s ->
                s.labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
                s.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
                    override fun onStartTrackingTouch(slider: Slider) { dragging = true }
                    override fun onStopTrackingTouch(slider: Slider) {
                        dragging = false
                        player?.takeIf { ready }?.let { it.seekTo((slider.value * it.duration).toInt()) }
                    }
                })
            }
            clock = soft("", top = 0)
            playButton = makeButton(getString(R.string.video_play), R.drawable.ic_play) { toggle() }
            buttons(makeButton(getString(R.string.video_other_file), kind = Kind.OUTLINED) { pick.launch(arrayOf("video/*", "audio/*")) }, playButton!!, top = 8)
        }
        content.card(top = 10) {
            text(getString(R.string.video_style), M.attr.textAppearanceTitleMedium)
            val help = TextView(context)
            choice(SoundStyle.entries.map { it.label to it }, style) {
                style = it
                help.text = it.help
                map()
            }
            help.text = style.help
            help.setTextColor(color(M.attr.colorOnSurfaceVariant))
            add(help)
            text(getString(R.string.scene_strength), M.attr.textAppearanceTitleMedium, top = 14)
            slider(-2f, 2f, 1f, strength.toFloat(), getString(R.string.scene_strength)) {
                strength = it.toInt()
                map()
            }
            button(getString(R.string.scene_save_program), R.drawable.ic_star, Kind.TONAL) { save() }
        }
    }

    private fun prepare(file: Uri, surface: SurfaceView, stage: View) {
        player?.release()
        ready = false
        val p = MediaPlayer()
        player = p
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { if (player === p) p.setDisplay(holder) }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) { if (player === p) p.setDisplay(null) }
        })
        p.setOnPreparedListener {
            ready = true
            if (p.videoWidth > 0 && p.videoHeight > 0) {
                val width = content.width - content.paddingLeft - content.paddingRight
                stage.layoutParams = stage.layoutParams.apply { height = (width.toLong() * p.videoHeight / p.videoWidth).toInt().coerceIn(dp(120), dp(360)) }
                stage.visibility = View.VISIBLE
            }
            showTime(0, p.duration)
        }
        p.setOnCompletionListener { stopPlaying() }
        p.setOnErrorListener { _, _, _ ->
            stopPlaying()
            ready = false
            Toast.makeText(this, R.string.video_failed, Toast.LENGTH_LONG).show()
            true
        }
        runCatching {
            p.setDataSource(this, file)
            p.prepareAsync()
        }.onFailure { Toast.makeText(this, R.string.video_failed, Toast.LENGTH_LONG).show() }
    }

    // --- Playing ---

    private fun toggle() {
        val p = player?.takeIf { ready } ?: return
        if (p.isPlaying) {
            p.pause()
            if (session != 0L) send(0)
            renderPlaying(false)
            return
        }
        gate.run(needsBluetooth = true) {
            if (!SessionStore.gate.mayContinue(session)) {
                sent = 0
                session = RemoteCommands.open(this, ProgramSpec.Live(0, title), Origin.VIDEO)
                if (session == 0L) return@run
            }
            p.start()
            renderPlaying(true)
            ticker.run()
        }
    }

    private fun follow(p: MediaPlayer) {
        val at = p.currentPosition
        // The device needs a moment to react, so it is told a little ahead of the sound.
        send(track?.levelAt(at + LEAD_MS) ?: 0)
        if (!dragging) seek?.value = (at.toFloat() / p.duration.coerceAtLeast(1)).coerceIn(0f, 1f)
        showTime(at, p.duration)
    }

    private fun showTime(at: Int, of: Int) {
        clock?.text = getString(R.string.video_time, Dialogs.clock(at / 1000), Dialogs.clock(of / 1000))
    }

    private fun send(level: Int) {
        if (level == sent) return
        val program = ProgramSpec.Live(if (level == 0) 0 else Command.mode(level).code, title)
        if (RemoteCommands.update(this, program, session)) sent = level else silence()
    }

    private fun stopPlaying() {
        val mine = SessionStore.gate.mayContinue(session)
        silence()
        if (mine) RemoteCommands.stop(this)
    }

    /** The session is over: the file stops too and nothing more is sent. */
    private fun silence() {
        session = 0
        sent = -1
        handler.removeCallbacks(ticker)
        player?.takeIf { ready && it.isPlaying }?.pause()
        renderPlaying(false)
    }

    override fun onSession(state: SessionState) {
        if (session != 0L && !SessionStore.gate.mayContinue(session)) silence()
    }

    private fun renderPlaying(on: Boolean) {
        playButton?.setText(if (on) R.string.guide_pause else R.string.video_play)
        playButton?.setIconResource(if (on) R.drawable.ic_pause else R.drawable.ic_play)
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun save() {
        val steps = track?.steps().orEmpty()
        if (steps.none { !it.isPause }) {
            Toast.makeText(this, R.string.video_no_sound, Toast.LENGTH_LONG).show()
            return
        }
        Dialogs.text(this, getString(R.string.scene_save_program), title, getString(R.string.program_name)) { name ->
            val spec = ProgramSpec.Custom(name.ifBlank { title }, steps, repeat = 1)
            if (spec.validate() == null) {
                ProgramStore(this).save(null, spec)
                Toast.makeText(this, getString(R.string.scene_saved, spec.name), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private companion object {
        const val TICK_MS = 80L
        const val LEAD_MS = 180L
    }
}
