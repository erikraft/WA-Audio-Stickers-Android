package com.erikraft.soundstickers

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.RangeSlider
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.util.Locale

@UnstableApi
class MainActivity : AppCompatActivity() {
    private enum class VisualKind { VIDEO, IMAGE }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var visualUri: Uri? = null
    private var audioUri: Uri? = null
    private var visualName = ""
    private var audioName = ""
    private var visualDurationMs = 0L
    private var audioDurationMs = 0L
    private var sourceFrameRate: Double? = null
    private var visualKind = VisualKind.VIDEO
    private var exportTransformer: Transformer? = null
    private var exportCancelled = false
    private var activeExportFile: File? = null
    private var pendingSaveFile: File? = null
    private var previewPlayer: ExoPlayer? = null
    private var audioPreviewPlayer: ExoPlayer? = null
    private var audioPreviewUri: Uri? = null
    private var syncingTrimControls = false

    private lateinit var content: LinearLayout
    private lateinit var previewPlayerView: PlayerView
    private lateinit var imagePreview: ImageView
    private lateinit var previewPlaceholder: TextView
    private lateinit var playButton: MaterialButton
    private lateinit var visualFileLabel: TextView
    private lateinit var audioFileLabel: TextView
    private lateinit var audioPreviewButton: MaterialButton
    private lateinit var clearAudioButton: MaterialButton
    private lateinit var trimFields: LinearLayout
    private lateinit var startInput: TextInputEditText
    private lateinit var endInput: TextInputEditText
    private lateinit var trimSlider: RangeSlider
    private lateinit var trimRangeLabel: TextView
    private lateinit var imageDurationLabel: TextView
    private lateinit var imageDurationSlider: Slider
    private lateinit var fpsDropdown: AutoCompleteTextView
    private lateinit var audioModeDropdown: AutoCompleteTextView
    private lateinit var createButton: MaterialButton
    private lateinit var cancelExportButton: MaterialButton
    private lateinit var progress: LinearProgressIndicator
    private lateinit var progressLabel: TextView

    private val visualPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) onVisualSelected(uri)
        }

    private val audioPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) onAudioSelected(uri)
        }

    private val saveClipLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { target ->
            val source = pendingSaveFile
            pendingSaveFile = null
            if (target == null || source == null) return@registerForActivityResult
            saveClipCopy(source, target)
        }

    private val progressTicker = object : Runnable {
        override fun run() {
            val transformer = exportTransformer ?: return
            val holder = ProgressHolder()
            val state = transformer.getProgress(holder)
            if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                progress.isIndeterminate = false
                progress.setProgressCompat(holder.progress, true)
                progressLabel.text = "Renderizando… ${holder.progress}%"
            }
            mainHandler.postDelayed(this, 250)
        }
    }

    private val loopTicker = object : Runnable {
        override fun run() {
            val player = previewPlayer ?: return
            if (visualKind == VisualKind.VIDEO && player.isPlaying) {
                if (player.currentPosition >= (currentEndSeconds() * 1000.0).toLong()) {
                    player.seekTo((currentStartSeconds() * 1000.0).toLong())
                }
                mainHandler.postDelayed(this, 100)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        previewPlayer = ExoPlayer.Builder(this).build().apply {
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (::playButton.isInitialized) playButton.text = if (isPlaying) "❚❚" else "▶"
                    if (isPlaying) scheduleLoopTick()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && ::playButton.isInitialized) {
                        playButton.text = "▶"
                    }
                }
            })
        }
        audioPreviewPlayer = ExoPlayer.Builder(this).build().apply {
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (::audioPreviewButton.isInitialized) {
                        audioPreviewButton.text = if (isPlaying) "Parar" else "Ouvir"
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED && ::audioPreviewButton.isInitialized) {
                        audioPreviewButton.text = "Ouvir"
                    }
                }
            })
        }
        ClipFiles.cleanupExpired(this, CACHE_TTL_MS)
        buildNativeInterface()
        installBackNavigationGuard()
        updateCreateButton()
    }

    // ---------------------------------------------------------------- interface

    private fun buildNativeInterface() {
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            setBackgroundColor(BACKGROUND)
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(32))
        }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(scroll)

        buildHeader()
        buildMediaCard()
        buildAudioCard()
        buildTrimCard()
        buildDeliveryCard()
        content.addView(spacer(dp(24)))
        addText("PROCESSAMENTO LOCAL", 10f, MUTED, bold = true, letterSpacing = 0.12f)
        addText(
            "Seus arquivos são processados no aparelho. Nada é enviado para servidores e o app não usa a internet.",
            12f,
            MUTED,
            top = dp(7),
            lineSpacing = 1.15f
        )
    }

    private fun buildHeader() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val mark = TextView(this).apply {
            text = "♫"
            textSize = 27f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedDrawable(GREEN, dp(16).toFloat())
        }
        header.addView(mark, LinearLayout.LayoutParams(dp(52), dp(52)))

        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brand.addView(label("ErikrafT", 17f, TEXT, bold = true))
        brand.addView(label("SOUND STICKERS", 9f, MUTED, bold = true).apply {
            letterSpacing = 0.16f
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val localChip = TextView(this).apply {
            text = "●  LOCAL"
            textSize = 9f
            setTextColor(GREEN_LIGHT)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedStrokeDrawable(Color.TRANSPARENT, STROKE, dp(50).toFloat())
        }
        header.addView(localChip)
        content.addView(header)

        content.addView(spacer(dp(26)))
        addText("SEU ESTÚDIO", 10f, GREEN_LIGHT, bold = true, letterSpacing = 0.18f)
        addText("Crie clipes\ncom identidade sonora.", 31f, TEXT, bold = true, top = dp(10))
        addText(
            "Recorte um trecho, escolha a trilha e envie com som para o WhatsApp ou WhatsApp Business.",
            14f,
            MUTED,
            top = dp(10),
            lineSpacing = 1.18f
        )
        content.addView(spacer(dp(24)))
    }

    private fun buildMediaCard() {
        val card = sectionCard("01", "Mídia visual", "Escolha um vídeo ou uma imagem para compor o clipe.")
        val choose = button("Selecionar vídeo ou imagem", filled = false) {
            visualPicker.launch(arrayOf("video/*", "image/*"))
        }
        card.addView(choose, matchWrap().apply { topMargin = dp(16) })

        val preview = FrameLayout(this).apply {
            background = roundedDrawable(PREVIEW, dp(16).toFloat())
        }
        previewPlayerView = PlayerView(this).apply {
            player = previewPlayer
            useController = true
            controllerAutoShow = false
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
        }
        imagePreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
            contentDescription = "Pré-visualização da imagem"
        }
        previewPlaceholder = label(
            "♫\n\nSua prévia aparece aqui",
            13f,
            MUTED,
            gravity = Gravity.CENTER
        )
        playButton = MaterialButton(this).apply {
            text = "▶"
            isAllCaps = false
            textSize = 15f
            insetTop = 0
            insetBottom = 0
            insetLeft = 0
            insetRight = 0
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            cornerRadius = dp(24)
            backgroundTintList = ColorStateList.valueOf(GREEN)
            setTextColor(DARK_TEXT)
            visibility = View.GONE
            setOnClickListener { togglePreviewPlayback() }
        }
        preview.addView(previewPlayerView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        preview.addView(imagePreview, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        preview.addView(previewPlaceholder, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        preview.addView(playButton, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(12), dp(12))
        })
        card.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(220)
        ).apply { topMargin = dp(14) })

        visualFileLabel = label("Nenhum arquivo selecionado", 12f, MUTED, top = dp(10))
        card.addView(visualFileLabel)
    }

    private fun buildAudioCard() {
        val card = sectionCard("02", "Faixa de áudio", "Use o som do vídeo ou adicione uma faixa própria.")
        val choose = button("Selecionar áudio (opcional)", filled = false) {
            audioPicker.launch(arrayOf("audio/*"))
        }
        card.addView(choose, matchWrap().apply { topMargin = dp(14) })
        audioFileLabel = label("Nenhum áudio externo selecionado", 12f, MUTED, top = dp(10))
        card.addView(audioFileLabel)

        val audioActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        audioPreviewButton = button("Ouvir", filled = false) { toggleAudioPreview() }.apply {
            visibility = View.GONE
        }
        clearAudioButton = button("Remover", filled = false) { clearSelectedAudio() }.apply {
            visibility = View.GONE
        }
        audioActions.addView(audioPreviewButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        audioActions.addView(spacer(dp(10)))
        audioActions.addView(clearAudioButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(audioActions, matchWrap().apply { topMargin = dp(10) })

        addTextTo(card, "COMO USAR O ÁUDIO", 9f, MUTED, bold = true, top = dp(18))
        audioModeDropdown = dropdown(
            listOf("Manter áudio original", "Substituir pelo áudio escolhido", "Misturar os dois áudios")
        )
        card.addView(audioModeDropdown, matchWrap().apply { topMargin = dp(7) })
        audioModeDropdown.setText("Manter áudio original", false)
        audioModeDropdown.setOnItemClickListener { _, _, position, _ ->
            if (position > 0 && audioUri == null) {
                audioModeDropdown.setText("Manter áudio original", false)
                showMessage("Selecione uma faixa de áudio primeiro.")
            }
            updateCreateButton()
        }
    }

    private fun buildTrimCard() {
        val card = sectionCard("03", "Ajuste do clipe", "Arraste os marcadores ou digite os segundos. Máximo de 10 s.")

        trimSlider = RangeSlider(this).apply {
            valueFrom = 0f
            valueTo = 10f
            stepSize = 0f
            values = listOf(0f, 5f)
            visibility = View.GONE
            setLabelFormatter { value -> formatSecondsLabel(value.toDouble()) }
        }
        trimSlider.addOnChangeListener { slider, _, _ ->
            if (syncingTrimControls) return@addOnChangeListener
            syncingTrimControls = true
            val values = slider.values
            if (values.size >= 2) {
                updateTrimFields(values.first().toDouble(), values.last().toDouble())
            }
            syncingTrimControls = false
        }
        trimSlider.addOnSliderTouchListener(object : RangeSlider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: RangeSlider) {
                pausePreview()
            }

            override fun onStopTrackingTouch(slider: RangeSlider) {
                clampTrimAfterEdit()
            }
        })
        card.addView(trimSlider, matchWrap().apply { topMargin = dp(14) })

        trimRangeLabel = label("Trecho: —", 12f, GREEN_LIGHT, top = dp(4))
        card.addView(trimRangeLabel)

        imageDurationSlider = Slider(this).apply {
            valueFrom = NativeExportRules.MIN_IMAGE_SECONDS.toFloat()
            valueTo = NativeExportRules.MAX_IMAGE_SECONDS.toFloat()
            stepSize = 0f
            value = 5f
            visibility = View.GONE
        }
        imageDurationSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                imageDurationLabel.text = "Duração do clipe: ${formatSecondsLabel(value.toDouble())}"
                updateCreateButton()
            }
        }
        card.addView(imageDurationSlider, matchWrap().apply { topMargin = dp(14) })
        imageDurationLabel = label("Duração do clipe: 5,0 s", 12f, GREEN_LIGHT, top = dp(4))
        imageDurationLabel.visibility = View.GONE
        card.addView(imageDurationLabel)

        val trimRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val startField = textInput("Início (s)", "0.0")
        startInput = startField.second
        val endField = textInput("Final (s)", "5.0")
        endInput = endField.second
        trimFields = trimRow
        trimRow.addView(startField.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        trimRow.addView(spacer(dp(10)))
        trimRow.addView(endField.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(trimRow, matchWrap().apply { topMargin = dp(14) })

        val applyTrimListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) clampTrimAfterEdit()
        }
        startInput.onFocusChangeListener = applyTrimListener
        endInput.onFocusChangeListener = applyTrimListener

        addTextTo(card, "FPS MÁXIMO DE SAÍDA", 9f, MUTED, bold = true, top = dp(16))
        fpsDropdown = dropdown(listOf(
            "Automático — recomendado",
            "30 FPS", "25 FPS", "20 FPS", "15 FPS", "12 FPS", "10 FPS", "8 FPS", "6 FPS", "5 FPS"
        ))
        card.addView(fpsDropdown, matchWrap().apply { topMargin = dp(7) })
        fpsDropdown.setText("Automático — recomendado", false)

        addTextTo(
            card,
            "O modo automático usa a taxa anunciada pela faixa de vídeo (limitada a 30 FPS). Imagens estáticas usam 5 FPS.",
            11f,
            MUTED,
            top = dp(9),
            lineSpacing = 1.12f
        )
    }

    private fun buildDeliveryCard() {
        val card = sectionCard("04", "Enviar", "Gere um MP4 com o recorte e a faixa escolhidos.")
        createButton = button("Criar clipe com som", filled = true) {
            startExport()
        }.apply { isEnabled = false }
        card.addView(createButton, matchWrap().apply { topMargin = dp(14) })

        cancelExportButton = button("Cancelar exportação", filled = false) {
            confirmCancelExport()
        }.apply { visibility = View.GONE }
        card.addView(cancelExportButton, matchWrap().apply { topMargin = dp(8) })

        progress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            visibility = View.GONE
            trackColor = STROKE
            setIndicatorColor(GREEN)
        }
        card.addView(progress, matchWrap().apply { topMargin = dp(14) })
        progressLabel = label("", 11f, MUTED, top = dp(8)).apply { visibility = View.GONE }
        card.addView(progressLabel)

        addTextTo(
            card,
            "O envio abre o compartilhamento do WhatsApp com um vídeo MP4 e o áudio escolhido. O WhatsApp não permite que apps de terceiros instalem figurinhas sonoras no Android; este app entrega o clipe com som.",
            11f,
            WARNING,
            top = dp(14),
            lineSpacing = 1.12f
        )
    }

    // ---------------------------------------------------------------- selection

    private fun onVisualSelected(uri: Uri) {
        retainReadPermission(uri)
        val mime = contentResolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()
        val kind = when {
            mime.startsWith("video/") -> VisualKind.VIDEO
            mime.startsWith("image/") -> VisualKind.IMAGE
            else -> {
                showMessage("Escolha um arquivo de vídeo ou imagem compatível.")
                return
            }
        }
        val size = MediaProbe.sizeBytes(this, uri)
        if (size != null && size > MAX_SOURCE_BYTES) {
            showMessage("O arquivo visual ultrapassa 150 MB.")
            return
        }

        val duration = if (kind == VisualKind.VIDEO) MediaProbe.durationMs(this, uri) else null
        if (kind == VisualKind.VIDEO && (duration == null || duration <= 0L)) {
            showMessage("Não foi possível ler a duração deste vídeo.")
            return
        }
        if (kind == VisualKind.VIDEO && duration != null &&
            duration / 1000.0 < NativeExportRules.MIN_CLIP_SECONDS
        ) {
            showMessage("Este vídeo é curto demais: o clipe precisa ter pelo menos 0,1 segundo.")
            return
        }

        visualUri = uri
        visualKind = kind
        visualName = MediaProbe.displayName(this, uri).ifBlank {
            if (kind == VisualKind.VIDEO) "video" else "imagem"
        }
        visualDurationMs = duration ?: (NativeExportRules.DEFAULT_IMAGE_DURATION_MS)
        sourceFrameRate = if (kind == VisualKind.VIDEO) MediaProbe.videoFrameRate(this, uri) else null

        if (kind == VisualKind.VIDEO) {
            showVideoPreview(uri)
            configureVideoTrim(duration ?: 0L)
        } else {
            showImagePreview(uri)
            configureImageTrim()
        }

        visualFileLabel.text = visualName + if (kind == VisualKind.VIDEO) {
            " · vídeo · " + formatDuration(visualDurationMs)
        } else {
            " · imagem"
        }
        updateCreateButton()
    }

    private fun showVideoPreview(uri: Uri) {
        imagePreview.setImageDrawable(null)
        imagePreview.visibility = View.GONE
        previewPlaceholder.visibility = View.GONE
        previewPlayerView.visibility = View.VISIBLE
        playButton.visibility = View.VISIBLE
        previewPlayer?.apply {
            stop()
            clearMediaItems()
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = false
        }
    }

    private fun showImagePreview(uri: Uri) {
        previewPlayer?.stop()
        previewPlayerView.visibility = View.GONE
        playButton.visibility = View.GONE
        previewPlaceholder.text = "Carregando imagem…"
        previewPlaceholder.visibility = View.VISIBLE
        imagePreview.visibility = View.GONE
        Thread {
            val bitmap = MediaProbe.decodePreview(this, uri, IMAGE_PREVIEW_MAX_PX)
            runOnUiThread {
                if (bitmap == null) {
                    previewPlaceholder.text = "Não foi possível mostrar esta imagem."
                    showMessage("Não foi possível mostrar esta imagem, mas o clipe ainda pode ser gerado.")
                } else {
                    previewPlaceholder.visibility = View.GONE
                    imagePreview.setImageBitmap(bitmap)
                    imagePreview.visibility = View.VISIBLE
                }
            }
        }.start()
    }

    private fun configureVideoTrim(durationMs: Long) {
        val durationSeconds = durationMs / 1000.0
        trimFields.visibility = View.VISIBLE
        trimSlider.visibility = View.VISIBLE
        trimRangeLabel.visibility = View.VISIBLE
        imageDurationSlider.visibility = View.GONE
        imageDurationLabel.visibility = View.GONE

        // Shrink the current handles before the upper bound changes so the slider never holds a
        // value outside its range while a shorter video is loaded.
        syncingTrimControls = true
        trimSlider.valueFrom = 0f
        trimSlider.values = listOf(0f, minOf(0.1f, trimSlider.valueTo))
        trimSlider.valueTo = durationSeconds.toFloat().coerceAtLeast(0.2f)
        syncingTrimControls = false
        val end = NativeExportRules.snapSeconds(minOf(durationSeconds, NativeExportRules.MAX_CLIP_SECONDS))
        setTrimControls(0.0, maxOf(NativeExportRules.MIN_CLIP_SECONDS, end))
        seekPreviewToStart()
    }

    private fun configureImageTrim() {
        trimFields.visibility = View.GONE
        trimSlider.visibility = View.GONE
        trimRangeLabel.visibility = View.GONE
        imageDurationSlider.visibility = View.VISIBLE
        imageDurationLabel.visibility = View.VISIBLE
        imageDurationSlider.value = 5f
        imageDurationLabel.text = "Duração do clipe: 5,0 s"
    }

    private fun onAudioSelected(uri: Uri) {
        retainReadPermission(uri)
        val mime = contentResolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()
        if (!mime.startsWith("audio/")) {
            showMessage("Escolha um arquivo de áudio compatível.")
            return
        }
        val size = MediaProbe.sizeBytes(this, uri)
        if (size != null && size > MAX_SOURCE_BYTES) {
            showMessage("O arquivo de áudio ultrapassa 150 MB.")
            return
        }
        val duration = MediaProbe.durationMs(this, uri)
        if (duration == null || duration <= 0L) {
            showMessage("Não foi possível ler a duração do áudio.")
            return
        }
        audioUri = uri
        audioDurationMs = duration
        audioName = MediaProbe.displayName(this, uri).ifBlank { "audio" }
        audioFileLabel.text = audioName + " · " + formatDuration(duration)
        audioPreviewButton.visibility = View.VISIBLE
        clearAudioButton.visibility = View.VISIBLE
        audioPreviewPlayer?.stop()
        audioPreviewUri = null
        audioPreviewButton.text = "Ouvir"
        if (audioModeDropdown.text.isNullOrBlank() ||
            audioModeDropdown.text.toString().startsWith("Manter")
        ) {
            audioModeDropdown.setText("Substituir pelo áudio escolhido", false)
        }
        updateCreateButton()
    }

    private fun clearSelectedAudio() {
        audioPreviewPlayer?.stop()
        audioPreviewUri = null
        audioUri = null
        audioDurationMs = 0L
        audioName = ""
        audioFileLabel.text = "Nenhum áudio externo selecionado"
        audioPreviewButton.visibility = View.GONE
        audioPreviewButton.text = "Ouvir"
        clearAudioButton.visibility = View.GONE
        audioModeDropdown.setText("Manter áudio original", false)
        updateCreateButton()
    }

    private fun toggleAudioPreview() {
        val player = audioPreviewPlayer ?: return
        val uri = audioUri ?: return
        if (player.isPlaying) {
            player.pause()
            return
        }
        if (audioPreviewUri != uri) {
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            audioPreviewUri = uri
        }
        player.seekTo(0)
        player.play()
    }

    // -------------------------------------------------------------------- trim

    private fun currentStartSeconds(): Double =
        if (visualKind == VisualKind.IMAGE) 0.0
        else trimSlider.values.firstOrNull()?.toDouble() ?: 0.0

    private fun currentEndSeconds(): Double =
        if (visualKind == VisualKind.IMAGE) imageDurationSlider.value.toDouble()
        else trimSlider.values.lastOrNull()?.toDouble() ?: 0.0

    private fun setTrimControls(startSeconds: Double, endSeconds: Double) {
        syncingTrimControls = true
        trimSlider.values = listOf(startSeconds.toFloat(), endSeconds.toFloat())
        updateTrimFields(startSeconds, endSeconds)
        syncingTrimControls = false
    }

    private fun updateTrimFields(startSeconds: Double, endSeconds: Double) {
        startInput.setText(String.format(Locale.US, "%.1f", startSeconds))
        endInput.setText(String.format(Locale.US, "%.1f", endSeconds))
        trimRangeLabel.text = "Trecho: " + formatSecondsLabel(startSeconds) + " → " +
            formatSecondsLabel(endSeconds) + " · " +
            formatSecondsLabel(endSeconds - startSeconds)
    }

    private fun clampTrimAfterEdit() {
        if (visualKind != VisualKind.VIDEO || visualUri == null) return
        val durationSeconds = visualDurationMs / 1000.0
        val typedStart = parseSeconds(startInput.text) ?: currentStartSeconds()
        val typedEnd = parseSeconds(endInput.text) ?: currentEndSeconds()
        val (start, end) = NativeExportRules.clampClipRange(typedStart, typedEnd, durationSeconds)
        setTrimControls(start, end)
        seekPreviewToStart()
        updateCreateButton()
    }

    private fun parseSeconds(value: CharSequence?): Double? =
        value?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull()

    private fun resolveClipRange(): Pair<Double, Double>? {
        if (visualKind == VisualKind.IMAGE) {
            return 0.0 to NativeExportRules.clampImageDuration(imageDurationSlider.value.toDouble())
        }
        val durationSeconds = visualDurationMs / 1000.0
        val (start, end) = NativeExportRules.clampClipRange(
            parseSeconds(startInput.text) ?: currentStartSeconds(),
            parseSeconds(endInput.text) ?: currentEndSeconds(),
            durationSeconds
        )
        setTrimControls(start, end)
        if (!NativeExportRules.isValidClip(start, end, durationSeconds)) {
            showMessage("O trecho deve ficar dentro do vídeo e ter entre 0,1 e 10 segundos.")
            return null
        }
        return start to end
    }

    // ----------------------------------------------------------------- preview

    private fun togglePreviewPlayback() {
        val player = previewPlayer ?: return
        if (visualKind != VisualKind.VIDEO || visualUri == null) return
        if (player.isPlaying) {
            player.pause()
            return
        }
        val startMs = (currentStartSeconds() * 1000.0).toLong()
        val endMs = (currentEndSeconds() * 1000.0).toLong()
        if (player.currentPosition < startMs || player.currentPosition >= endMs) {
            player.seekTo(startMs)
        }
        player.play()
    }

    private fun pausePreview() {
        previewPlayer?.pause()
        if (::playButton.isInitialized) playButton.text = "▶"
    }

    private fun seekPreviewToStart() {
        if (visualKind != VisualKind.VIDEO || visualUri == null) return
        pausePreview()
        previewPlayer?.seekTo((currentStartSeconds() * 1000.0).toLong())
    }

    private fun scheduleLoopTick() {
        mainHandler.removeCallbacks(loopTicker)
        mainHandler.postDelayed(loopTicker, 100)
    }

    // ------------------------------------------------------------------ export

    private fun startExport() {
        val visual = visualUri ?: return
        if (exportTransformer != null) return
        val range = resolveClipRange() ?: return
        val startSeconds = range.first
        val endSeconds = range.second
        if (visualKind == VisualKind.IMAGE && startSeconds != 0.0) {
            showMessage("Para uma imagem estática, o início do clipe deve ser 0.")
            return
        }

        val modeIndex = when (audioModeDropdown.text?.toString()) {
            "Substituir pelo áudio escolhido" -> 1
            "Misturar os dois áudios" -> 2
            else -> 0
        }
        val customAudio = audioUri
        val useCustomAudio = customAudio != null && modeIndex != 0
        if (visualKind == VisualKind.IMAGE && !useCustomAudio) {
            showMessage("Para criar um clipe a partir de uma imagem, selecione uma faixa de áudio.")
            return
        }

        val fpsSelection = fpsSelectionValue()
        val fps = NativeExportRules.resolveFps(
            fpsSelection,
            sourceFrameRate,
            visualKind == VisualKind.IMAGE
        ) ?: run {
            showMessage("Selecione um FPS válido.")
            return
        }

        val clipStartMs = (startSeconds * 1000.0).toLong()
        val clipEndMs = (endSeconds * 1000.0).toLong()
        val clipDurationMs = clipEndMs - clipStartMs

        val visualItemBuilder = MediaItem.Builder().setUri(visual)
        if (visualKind == VisualKind.VIDEO) {
            visualItemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clipStartMs)
                    .setEndPositionMs(clipEndMs)
                    .build()
            )
        } else {
            visualItemBuilder.setImageDurationMs(clipDurationMs)
        }

        val replaceAudio = useCustomAudio && (modeIndex == 1 || visualKind == VisualKind.IMAGE)
        val editedVisualBuilder = EditedMediaItem.Builder(visualItemBuilder.build())
            .setFrameRate(fps)
        if (replaceAudio && visualKind == VisualKind.VIDEO) {
            editedVisualBuilder.setRemoveAudio(true)
        }
        val editedVisual = editedVisualBuilder.build()

        val visualSequence = if (visualKind == VisualKind.VIDEO && !replaceAudio) {
            EditedMediaItemSequence.withAudioAndVideoFrom(listOf(editedVisual))
        } else {
            EditedMediaItemSequence.withVideoFrom(listOf(editedVisual))
        }

        val composition = try {
            if (useCustomAudio) {
                val audioClipEndMs = minOf(audioDurationMs, clipDurationMs)
                if (audioClipEndMs <= 0L) throw IllegalStateException("A faixa de áudio está vazia.")
                val audioItem = MediaItem.Builder()
                    .setUri(customAudio)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder()
                            .setStartPositionMs(0L)
                            .setEndPositionMs(audioClipEndMs)
                            .build()
                    )
                    .build()
                val audioSequence = EditedMediaItemSequence
                    .withAudioFrom(listOf(EditedMediaItem.Builder(audioItem).build()))
                    .buildUpon()
                    .setIsLooping(audioDurationMs < clipDurationMs)
                    .build()
                Composition.Builder(visualSequence, audioSequence).build()
            } else {
                Composition.Builder(visualSequence).build()
            }
        } catch (error: Exception) {
            showMessage(error.message ?: "Não foi possível preparar a composição.")
            return
        }

        pausePreview()
        audioPreviewPlayer?.pause()
        val outputFile = runCatching { ClipFiles.newClipFile(this, visualName) }.getOrElse { error ->
            showMessage(error.message ?: "Não foi possível preparar o armazenamento temporário.")
            return
        }
        exportCancelled = false
        activeExportFile = outputFile
        setExportBusy(true)
        progressLabel.text = "Renderizando MP4 a $fps FPS…"

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                exportTransformer = null
                activeExportFile = null
                mainHandler.removeCallbacks(progressTicker)
                setExportBusy(false)
                if (!outputFile.isFile || outputFile.length() <= 0L) {
                    outputFile.delete()
                    showMessage("A exportação terminou sem gerar um arquivo válido.")
                    return
                }
                showResultDialog(outputFile, endSeconds - startSeconds, fps)
            }

            override fun onError(
                composition: Composition,
                result: ExportResult,
                exception: ExportException
            ) {
                exportTransformer = null
                activeExportFile = null
                mainHandler.removeCallbacks(progressTicker)
                setExportBusy(false)
                outputFile.delete()
                if (exportCancelled) {
                    exportCancelled = false
                } else {
                    showExportError(ExportErrors.describe(exception))
                }
            }
        }

        try {
            exportTransformer = Transformer.Builder(this)
                .addListener(listener)
                .build()
            exportTransformer?.start(composition, outputFile.absolutePath)
            progress.isIndeterminate = true
            progress.setProgressCompat(0, false)
            mainHandler.post(progressTicker)
        } catch (error: Exception) {
            exportTransformer = null
            activeExportFile = null
            outputFile.delete()
            setExportBusy(false)
            showMessage(error.message ?: "Não foi possível iniciar a exportação.")
        }
    }

    private fun fpsSelectionValue(): String = when (fpsDropdown.text?.toString()) {
        "30 FPS" -> "30"
        "25 FPS" -> "25"
        "20 FPS" -> "20"
        "15 FPS" -> "15"
        "12 FPS" -> "12"
        "10 FPS" -> "10"
        "8 FPS" -> "8"
        "6 FPS" -> "6"
        "5 FPS" -> "5"
        else -> "auto"
    }

    private fun confirmCancelExport() {
        if (exportTransformer == null) return
        AlertDialog.Builder(this)
            .setTitle("Cancelar exportação?")
            .setMessage("O clipe em renderização será descartado.")
            .setPositiveButton("Cancelar exportação") { _, _ ->
                exportCancelled = true
                val transformer = exportTransformer
                exportTransformer = null
                mainHandler.removeCallbacks(progressTicker)
                runCatching { transformer?.cancel() }
                activeExportFile?.delete()
                activeExportFile = null
                setExportBusy(false)
                showMessage("Exportação cancelada.")
            }
            .setNegativeButton("Continuar renderizando", null)
            .show()
    }

    private fun showExportError(message: String) {
        AlertDialog.Builder(this)
            .setTitle("Não foi possível gerar o clipe")
            .setMessage(message)
            .setPositiveButton("Entendi", null)
            .show()
    }

    private fun setExportBusy(busy: Boolean) {
        createButton.isEnabled = !busy && visualUri != null &&
            (visualKind == VisualKind.VIDEO || audioUri != null)
        createButton.text = if (busy) "Renderizando…" else "Criar clipe com som"
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        progressLabel.visibility = if (busy) View.VISIBLE else View.GONE
        cancelExportButton.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateCreateButton() {
        if (!::createButton.isInitialized || exportTransformer != null) return
        val validVisual = visualUri != null
        val validAudio = visualKind == VisualKind.VIDEO || audioUri != null
        createButton.isEnabled = validVisual && validAudio
    }

    // ------------------------------------------------------------------ result

    private fun showResultDialog(file: File, clipSeconds: Double, fps: Int) {
        val sizeLabel = String.format(Locale.getDefault(), "%.1f MB", file.length() / (1024.0 * 1024.0))
        val message = "Duração: ${formatSecondsLabel(clipSeconds)}\nFPS: $fps\nTamanho: $sizeLabel\n\n" +
            "Envie como vídeo com som ou salve uma cópia em qualquer pasta do aparelho."
        AlertDialog.Builder(this)
            .setTitle("Clipe pronto")
            .setMessage(message)
            .setPositiveButton("Enviar ao WhatsApp") { _, _ -> openWhatsAppSelector(file) }
            .setNeutralButton("Salvar cópia") { _, _ ->
                pendingSaveFile = file
                saveClipLauncher.launch(ClipFiles.suggestedFileName(visualName))
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun saveClipCopy(source: File, target: Uri) {
        showMessage("Salvando cópia…")
        Thread {
            val result = runCatching {
                contentResolver.openOutputStream(target)?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("Destino indisponível.")
            }
            runOnUiThread {
                if (result.isSuccess) {
                    showMessage("Cópia salva no local escolhido.")
                } else {
                    showMessage("Não foi possível salvar a cópia.")
                }
            }
        }.start()
    }

    private fun openWhatsAppSelector(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.shared", file)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, file.name)
            clipData = ClipData.newUri(contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val targets = listOf(
            "WhatsApp" to "com.whatsapp",
            "WhatsApp Business" to "com.whatsapp.w4b"
        ).filter { (_, packageName) ->
            packageManager.getLaunchIntentForPackage(packageName) != null
        }

        when (targets.size) {
            0 -> {
                showMessage("WhatsApp não encontrado. Abrindo o compartilhamento do Android.")
                openGeneralShareChooser(sendIntent)
            }
            1 -> launchShareTarget(sendIntent, targets.first().second)
            else -> AlertDialog.Builder(this)
                .setTitle("Enviar clipe")
                .setItems(targets.map { it.first }.toTypedArray()) { _, index ->
                    targets.getOrNull(index)?.second?.let { launchShareTarget(sendIntent, it) }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun launchShareTarget(sendIntent: Intent, targetPackage: String) {
        try {
            startActivity(Intent(sendIntent).setPackage(targetPackage))
        } catch (_: ActivityNotFoundException) {
            showMessage("Não foi possível abrir o WhatsApp escolhido.")
            openGeneralShareChooser(sendIntent)
        }
    }

    private fun openGeneralShareChooser(sendIntent: Intent) {
        sendIntent.setPackage(null)
        try {
            startActivity(Intent.createChooser(sendIntent, "Compartilhar clipe"))
        } catch (_: ActivityNotFoundException) {
            showMessage("Nenhum aplicativo compatível foi encontrado.")
        }
    }

    // -------------------------------------------------------------- lifecycle

    private fun installBackNavigationGuard() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (exportTransformer != null) {
                    confirmCancelExport()
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    override fun onPause() {
        pausePreview()
        audioPreviewPlayer?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        exportTransformer?.let { transformer -> runCatching { transformer.cancel() } }
        exportTransformer = null
        activeExportFile = null
        previewPlayer?.release()
        previewPlayer = null
        audioPreviewPlayer?.release()
        audioPreviewPlayer = null
        super.onDestroy()
    }

    // ----------------------------------------------------------------- helpers

    private fun retainReadPermission(uri: Uri) {
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = durationMs / 1000L
        return String.format(Locale.ROOT, "%d:%02d", totalSeconds / 60L, totalSeconds % 60L)
    }

    private fun formatSecondsLabel(seconds: Double): String =
        String.format(Locale.getDefault(), "%.1f s", seconds)

    private fun sectionCard(number: String, title: String, description: String): LinearLayout {
        val card = MaterialCardView(this).apply {
            radius = dp(22).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(SURFACE)
            strokeWidth = dp(1)
            setStrokeColor(ColorStateList.valueOf(STROKE))
            setContentPadding(dp(18), dp(18), dp(18), dp(18))
        }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(this).apply {
            text = number
            textSize = 10f
            setTextColor(GREEN_LIGHT)
            gravity = Gravity.CENTER
            background = roundedDrawable(GREEN_TINT, dp(9).toFloat())
        }
        heading.addView(badge, LinearLayout.LayoutParams(dp(34), dp(34)))
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, 0, 0)
        }
        titleBlock.addView(label(title, 15f, TEXT, bold = true))
        titleBlock.addView(label(description, 11f, MUTED, top = dp(3)))
        heading.addView(titleBlock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inner.addView(heading)
        card.addView(inner)
        content.addView(card, matchWrap().apply {
            topMargin = dp(11)
        })
        return inner
    }

    private fun textInput(hintText: String, initial: String): Pair<TextInputLayout, TextInputEditText> {
        val layout = TextInputLayout(this).apply {
            hint = hintText
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            boxStrokeColor = GREEN
            setBoxCornerRadii(dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat())
        }
        val input = TextInputEditText(this).apply {
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            setTextSize(15f)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            setText(initial)
        }
        layout.addView(input, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        return layout to input
    }

    private fun dropdown(options: List<String>): AutoCompleteTextView =
        AutoCompleteTextView(this).apply {
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            setTextSize(14f)
            inputType = InputType.TYPE_NULL
            keyListener = null
            threshold = 0
            setPadding(dp(14), 0, dp(14), 0)
            background = roundedStrokeDrawable(SURFACE_HIGH, STROKE, dp(12).toFloat())
            setDropDownBackgroundDrawable(roundedDrawable(SURFACE_HIGH, dp(12).toFloat()))
            setAdapter(ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_list_item_1,
                options
            ))
            setOnClickListener { showDropDown() }
        }

    private fun button(text: String, filled: Boolean, action: () -> Unit): MaterialButton {
        return MaterialButton(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 13f
            cornerRadius = dp(14)
            insetTop = 0
            insetBottom = 0
            minHeight = dp(52)
            setOnClickListener { action() }
            backgroundTintList = ColorStateList.valueOf(if (filled) GREEN else SURFACE_HIGH)
            setTextColor(if (filled) DARK_TEXT else GREEN_LIGHT)
            strokeWidth = if (filled) 0 else dp(1)
            strokeColor = ColorStateList.valueOf(STROKE)
        }
    }

    private fun addText(
        text: String,
        size: Float,
        color: Int,
        bold: Boolean = false,
        top: Int = 0,
        gravity: Int = Gravity.START,
        letterSpacing: Float = 0f,
        lineSpacing: Float = 1f
    ): TextView {
        val view = label(text, size, color, bold, gravity, top, letterSpacing, lineSpacing)
        content.addView(view)
        return view
    }

    private fun addTextTo(
        parent: LinearLayout,
        text: String,
        size: Float,
        color: Int,
        bold: Boolean = false,
        top: Int = 0,
        lineSpacing: Float = 1f
    ): TextView {
        val view = label(text, size, color, bold, Gravity.START, top, lineSpacing = lineSpacing)
        parent.addView(view)
        return view
    }

    private fun label(
        text: String,
        size: Float,
        color: Int,
        bold: Boolean = false,
        gravity: Int = Gravity.START,
        top: Int = 0,
        letterSpacing: Float = 0f,
        lineSpacing: Float = 1f
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        this.gravity = gravity
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        this.letterSpacing = letterSpacing
        setLineSpacing(dp(3).toFloat(), lineSpacing)
        if (top > 0) setPadding(0, top, 0, 0)
    }

    private fun roundedDrawable(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun roundedStrokeDrawable(color: Int, stroke: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            setStroke(dp(1), stroke)
        }

    private fun spacer(height: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, height)
    }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun showMessage(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private companion object {
        const val GREEN = 0xFF25D366.toInt()
        const val GREEN_LIGHT = 0xFF9AF2B9.toInt()
        const val GREEN_TINT = 0x1F25D366
        const val BACKGROUND = 0xFF101019.toInt()
        const val SURFACE = 0xFF1B1C27.toInt()
        const val SURFACE_HIGH = 0xFF252736.toInt()
        const val PREVIEW = 0xFF0B0C12.toInt()
        const val STROKE = 0xFF343646.toInt()
        const val TEXT = 0xFFF4F5F7.toInt()
        const val MUTED = 0xFFA5A9B8.toInt()
        const val WARNING = 0xFFFFD18A.toInt()
        const val DARK_TEXT = 0xFF07180D.toInt()
        const val MAX_SOURCE_BYTES = 150L * 1024L * 1024L
        const val IMAGE_PREVIEW_MAX_PX = 1080
        const val CACHE_TTL_MS = 24L * 60L * 60L * 1000L
    }
}
