package com.klisee.reloaded

import android.annotation.SuppressLint
import android.app.NativeActivity
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.klisee.reloaded.gmk.AppSettings

private const val TAG = "ReloadedIme"

class GameActivity : NativeActivity() {
    private val settings by lazy { AppSettings(filesDir) }
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var focusRequest: AudioFocusRequest? = null
    private var focusRetries = 0
    private var resumed = false
    private var imeAnchor: EditText? = null
    private var loadingOverlay: LoadingOverlay? = null
    private val loadingGate = LoadingOverlayGate()
    private val loadingTimeout = Runnable { dismissLoadingOverlay() }

    @Volatile
    private var gameReadySignaled = false

    private val focusRetry = object : Runnable {
        override fun run() {
            if (!resumed || isFinishing || isDestroyed || focusRequest != null) return
            // Never fight an app that is still playing. Once it pauses/abandons focus,
            // ask again so our AAudio stream can resume.
            if (!audioManager.isMusicActive) {
                requestAudioFocus()
                if (focusRequest != null) {
                    focusRetries = 0
                    return
                }
            }
            if (++focusRetries <= 15) mainHandler.postDelayed(this, 1000)
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Permanent loss: release the request, then retry when the other app stops.
                nativeAudioFocus(true)
                abandonAudioFocus()
                focusRetries = 0
                mainHandler.removeCallbacks(focusRetry)
                mainHandler.postDelayed(focusRetry, 1000)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> nativeAudioFocus(true)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> nativeAudioFocus(false)
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> {
                focusRetries = 0
                mainHandler.removeCallbacks(focusRetry)
                nativeAudioFocus(false)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        focusRetries = 0
        window.decorView.post { requestAudioFocus() }
    }

    private fun requestAudioFocus() {
        if (!resumed || focusRequest != null) return
        runCatching {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAcceptsDelayedFocusGain(true)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            val result = audioManager.requestAudioFocus(request)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
            ) {
                focusRequest = request
            }
        }
    }

    private fun abandonAudioFocus() {
        runCatching { focusRequest?.let { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    override fun onPause() {
        resumed = false
        mainHandler.removeCallbacks(focusRetry)
        abandonAudioFocus()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        loadingHost = this
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attrs = window.attributes
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = attrs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val rate = when (settings.fpsMode) {
                "60" -> 60f
                "120", "uncapped" -> detectedRefreshRate()
                else -> 0f
            }
            if (rate > 0f) {
                val attrs = window.attributes
                attrs.preferredRefreshRate = rate
                window.attributes = attrs
            }
        }
        super.onCreate(savedInstanceState)
        instance = this
        installLoadingOverlay()
        if (settings.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        installImeAnchor()
        watchImeHeight()
        hideSystemBars()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(loadingTimeout)
        loadingGate.destroy()
        loadingOverlay?.destroy()
        loadingOverlay = null
        if (loadingHost === this) loadingHost = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun installLoadingOverlay() {
        if (isFinishing || isDestroyed) return
        if (gameReadySignaled) {
            loadingGate.finish()
            return
        }
        if (!loadingGate.show()) return
        val overlay = LoadingOverlay(this)
        loadingOverlay = overlay
        overlay.show()
        mainHandler.postDelayed(loadingTimeout, LoadingOverlayGate.MAX_WAIT_MILLIS)
    }

    private fun dismissLoadingOverlay() {
        mainHandler.removeCallbacks(loadingTimeout)
        if (!loadingGate.finish()) return
        val overlay = loadingOverlay ?: return
        loadingOverlay = null
        if (isFinishing || isDestroyed) overlay.destroy() else overlay.dismiss()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun detectedRefreshRate(): Float =
        runCatching { windowManager.defaultDisplay.refreshRate }.getOrDefault(60f)

    private fun installImeAnchor() {
        val anchor = object : EditText(this) {
            override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
                outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                outAttrs.imeOptions = EditorInfo.IME_ACTION_DONE or
                    EditorInfo.IME_FLAG_NO_EXTRACT_UI or
                    EditorInfo.IME_FLAG_NO_FULLSCREEN
                return ForwardingInputConnection(this)
            }
        }
        anchor.isFocusable = true
        anchor.isFocusableInTouchMode = true
        anchor.alpha = 0f
        addContentView(anchor, ViewGroup.LayoutParams(1, 1))
        imeAnchor = anchor
    }

    private inner class ForwardingInputConnection(target: View) : BaseInputConnection(target, false) {
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (!text.isNullOrEmpty()) nativeCommitText(text.toString())
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength) { nativeBackspace() }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> {
                    nativeBackspace()
                    return true
                }
                KeyEvent.KEYCODE_ENTER -> {
                    nativeEnter()
                    return true
                }
            }
            return super.sendKeyEvent(event)
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            nativeEnter()
            return true
        }
    }

    private fun watchImeHeight() {
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
            reportImeHeight(insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            insets
        }
    }

    private fun currentImeHeight(): Int =
        ViewCompat.getRootWindowInsets(window.decorView)
            ?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0

    private fun reportImeHeight(bottom: Int) {
        Log.i(TAG, "altura del teclado = $bottom")
        nativeImeInset(bottom)
    }

    private fun applyImeVisible(visible: Boolean) {
        val anchor = imeAnchor ?: return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (visible) {
            anchor.requestFocus()
            imm.showSoftInput(anchor, 0)
            anchor.postDelayed({
                if (currentImeHeight() == 0) imm.showSoftInput(anchor, 0)
                reportImeHeight(currentImeHeight())
            }, 400)
        } else {
            imm.hideSoftInputFromWindow(anchor.windowToken, 0)
            anchor.clearFocus()
        }
    }

    external fun nativeAudioFocus(lost: Boolean)
    external fun nativeCommitText(text: String)
    external fun nativeBackspace()
    external fun nativeEnter()
    external fun nativeImeInset(height: Int)

    companion object {
        @JvmStatic
        fun touchControlPressed() {
            val activity = instance ?: return
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed && activity.hasWindowFocus()) {
                    activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                }
            }
        }

        @JvmStatic
        fun showTouchHint() {
            val activity = instance ?: return
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                Toast.makeText(activity, "Toca una pieza y pulsa Girar para rotarla.", Toast.LENGTH_LONG).show()
            }
        }

        init {
            System.loadLibrary("gm8emulator")
        }

        @Volatile
        private var instance: GameActivity? = null

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var loadingHost: GameActivity? = null

        @JvmStatic
        fun gameReady() {
            val activity = loadingHost ?: instance ?: return
            activity.gameReadySignaled = true
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.dismissLoadingOverlay()
                }
            }
        }

        /** 7.3.26: ventana con el estilo de la app para show_message(0), show_question(1), get_integer(2) y get_string(3).
         *  7.3.30: tipo 4 = lista con buscador (lineas "id|nombre|etiqueta"); devuelve el id elegido.
         *  7.3.37: tipo 5 = entrada del probador: Pokémon + ataque (dos listas separadas por U+001F) y "Empezar"; devuelve "idPokemon,idAtaque". */
        @JvmStatic
        fun njDialog(kind: Int, text: String, default: String): String {
            val activity = instance ?: return default
            if (Looper.myLooper() == Looper.getMainLooper()) return default
            val latch = java.util.concurrent.CountDownLatch(1)
            val cancellable = kind >= 10
            val k = kind % 10
            var answer = default
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) {
                    latch.countDown()
                    return@runOnUiThread
                }
                runCatching {
                    val dp = activity.resources.displayMetrics.density
                    fun px(v: Float): Int = (v * dp + 0.5f).toInt()
                    val bold: android.graphics.Typeface = runCatching {
                        val id = activity.resources.getIdentifier("inter_bold", "font", activity.packageName)
                        if (id != 0) androidx.core.content.res.ResourcesCompat.getFont(activity, id) else null
                    }.getOrNull() ?: android.graphics.Typeface.DEFAULT_BOLD
                    val title = text.substringBefore("||", "Herramientas")
                    val isList = k == 4
                    val body = if (isList || k == 5) "" else text.substringAfter("||").replace("#", "\n")
                    val question = body.substringBefore("\n")
                    val hint = body.substringAfter("\n", "")

                    val dialog = android.app.Dialog(activity)
                    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
                    dialog.setCancelable(false)

                    val card = android.widget.LinearLayout(activity)
                    card.orientation = android.widget.LinearLayout.VERTICAL
                    card.setPadding(px(22f), px(16f), px(22f), px(14f))
                    val cardBg = android.graphics.drawable.GradientDrawable()
                    cardBg.setColor(0xFF161D33.toInt())
                    cardBg.cornerRadius = 22f * dp
                    cardBg.setStroke(px(1f), 0x40FFFFFF)
                    card.background = cardBg

                    fun label(value: String, size: Float, color: Int, strong: Boolean): android.widget.TextView {
                        val view = android.widget.TextView(activity)
                        view.text = value
                        view.textSize = size
                        view.setTextColor(color)
                        if (strong) view.typeface = bold
                        return view
                    }

                    card.addView(label(title, 20f, 0xFFFDE047.toInt(), true))
                    if (question.isNotBlank()) {
                        val questionView = label(question, 15f, 0xFFE8EDF8.toInt(), false)
                        questionView.setPadding(0, px(6f), 0, 0)
                        card.addView(questionView)
                    }
                    if (hint.isNotBlank()) {
                        val hintView = label(hint, 12f, 0xFF9AA6BF.toInt(), false)
                        hintView.setPadding(0, px(2f), 0, 0)
                        card.addView(hintView)
                    }

                    var input: EditText? = null
                    if (k == 2 || k == 3) {
                        val field = EditText(activity)
                        field.setSingleLine(true)
                        if (k == 2) field.inputType = InputType.TYPE_CLASS_NUMBER
                        field.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                        field.setText(default)
                        field.setSelection(field.text.length)
                        field.setTextColor(0xFFFFFFFF.toInt())
                        field.textSize = 20f
                        field.typeface = bold
                        val fieldBg = android.graphics.drawable.GradientDrawable()
                        fieldBg.setColor(0xFF04121F.toInt())
                        fieldBg.cornerRadius = 14f * dp
                        fieldBg.setStroke(px(2f), 0xFF7FE3FF.toInt())
                        field.background = fieldBg
                        field.setPadding(px(14f), px(8f), px(14f), px(8f))
                        val fieldParams = android.widget.LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        fieldParams.topMargin = px(10f)
                        card.addView(field, fieldParams)
                        input = field
                    }

                    if (isList) {
                        val ids = ArrayList<String>()
                        val labels = ArrayList<String>()
                        for (line in text.substringAfter("||").split("\n")) {
                            val parts = line.split("|")
                            if (parts.size < 2 || parts[0].isBlank()) continue
                            ids.add(parts[0].trim())
                            val tag = if (parts.size > 2 && parts[2].isNotBlank()) "   [" + parts[2].trim() + "]" else ""
                            labels.add(parts[0].trim() + " · " + parts[1] + tag)
                        }
                        val shown = ArrayList<Int>()
                        val adapter = object : android.widget.BaseAdapter() {
                            override fun getCount(): Int = shown.size
                            override fun getItem(position: Int): Any = labels[shown[position]]
                            override fun getItemId(position: Int): Long = position.toLong()
                            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                                val row = (convertView as? android.widget.TextView) ?: label("", 16f, 0xFFE8EDF8.toInt(), false)
                                row.setPadding(px(12f), px(9f), px(12f), px(9f))
                                val value = labels[shown[position]]
                                row.text = value
                                row.setTextColor(if (value.endsWith("]")) 0xFFFDE047.toInt() else 0xFFE8EDF8.toInt())
                                return row
                            }
                        }
                        fun refill(query: String) {
                            shown.clear()
                            val wanted = query.trim().lowercase()
                            for (index in labels.indices) {
                                if (wanted.isEmpty() || labels[index].lowercase().contains(wanted)) shown.add(index)
                            }
                            adapter.notifyDataSetChanged()
                        }
                        val search = EditText(activity)
                        search.setSingleLine(true)
                        search.hint = "nombre o número"
                        search.setHintTextColor(0xFF7D889E.toInt())
                        search.setTextColor(0xFFFFFFFF.toInt())
                        search.textSize = 17f
                        search.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                        val searchBg = android.graphics.drawable.GradientDrawable()
                        searchBg.setColor(0xFF04121F.toInt())
                        searchBg.cornerRadius = 14f * dp
                        searchBg.setStroke(px(2f), 0xFF7FE3FF.toInt())
                        search.background = searchBg
                        search.setPadding(px(14f), px(7f), px(14f), px(7f))
                        search.addTextChangedListener(object : android.text.TextWatcher {
                            override fun afterTextChanged(s: android.text.Editable?) {
                                refill(s?.toString() ?: "")
                            }
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        })
                        val searchParams = android.widget.LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        searchParams.topMargin = px(8f)
                        card.addView(search, searchParams)
                        val list = android.widget.ListView(activity)
                        list.adapter = adapter
                        list.divider = android.graphics.drawable.ColorDrawable(0x22FFFFFF)
                        list.dividerHeight = px(1f)
                        list.setOnItemClickListener { _, _, position, _ ->
                            if (position >= 0 && position < shown.size) answer = ids[shown[position]]
                            dialog.dismiss()
                        }
                        val listHeight = (activity.resources.displayMetrics.heightPixels * 0.42f).toInt()
                        val listParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight)
                        listParams.topMargin = px(8f)
                        card.addView(list, listParams)
                        answer = ""
                        refill("")
                    }

                    var pickedPoke = ""
                    var pickedAttack = ""
                    if (k == 5) {
                        val both = text.substringAfter("||").split("\u001F")
                        val pokeLines = if (both.isNotEmpty()) both[0] else ""
                        val attackLines = if (both.size > 1) both[1] else ""
                        fun pickFrom(heading: String, lines: String, onPick: (String, String) -> Unit) {
                            val picker = android.app.Dialog(activity)
                            picker.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
                            val box = android.widget.LinearLayout(activity)
                            box.orientation = android.widget.LinearLayout.VERTICAL
                            box.setPadding(px(20f), px(14f), px(20f), px(12f))
                            val boxBg = android.graphics.drawable.GradientDrawable()
                            boxBg.setColor(0xFF161D33.toInt())
                            boxBg.cornerRadius = 22f * dp
                            boxBg.setStroke(px(1f), 0x40FFFFFF)
                            box.background = boxBg
                            box.addView(label(heading, 19f, 0xFFFDE047.toInt(), true))
                            val ids = ArrayList<String>()
                            val names = ArrayList<String>()
                            val labels = ArrayList<String>()
                            for (line in lines.split("\n")) {
                                val parts = line.split("|")
                                if (parts.size < 2 || parts[0].isBlank()) continue
                                ids.add(parts[0].trim())
                                names.add(parts[1])
                                val tag = if (parts.size > 2 && parts[2].isNotBlank()) "   [" + parts[2].trim() + "]" else ""
                                labels.add(parts[0].trim() + " · " + parts[1] + tag)
                            }
                            val shown = ArrayList<Int>()
                            val adapter = object : android.widget.BaseAdapter() {
                                override fun getCount(): Int = shown.size
                                override fun getItem(position: Int): Any = labels[shown[position]]
                                override fun getItemId(position: Int): Long = position.toLong()
                                override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                                    val row = (convertView as? android.widget.TextView) ?: label("", 16f, 0xFFE8EDF8.toInt(), false)
                                    row.setPadding(px(12f), px(9f), px(12f), px(9f))
                                    val value = labels[shown[position]]
                                    row.text = value
                                    row.setTextColor(if (value.endsWith("]")) 0xFFFDE047.toInt() else 0xFFE8EDF8.toInt())
                                    return row
                                }
                            }
                            fun refill(query: String) {
                                shown.clear()
                                val wanted = query.trim().lowercase()
                                for (index in labels.indices) {
                                    if (wanted.isEmpty() || labels[index].lowercase().contains(wanted)) shown.add(index)
                                }
                                adapter.notifyDataSetChanged()
                            }
                            val search = EditText(activity)
                            search.setSingleLine(true)
                            search.hint = "nombre o número"
                            search.setHintTextColor(0xFF7D889E.toInt())
                            search.setTextColor(0xFFFFFFFF.toInt())
                            search.textSize = 17f
                            search.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
                            val searchBg = android.graphics.drawable.GradientDrawable()
                            searchBg.setColor(0xFF04121F.toInt())
                            searchBg.cornerRadius = 14f * dp
                            searchBg.setStroke(px(2f), 0xFF7FE3FF.toInt())
                            search.background = searchBg
                            search.setPadding(px(14f), px(7f), px(14f), px(7f))
                            search.addTextChangedListener(object : android.text.TextWatcher {
                                override fun afterTextChanged(s: android.text.Editable?) {
                                    refill(s?.toString() ?: "")
                                }
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                            })
                            val searchParams = android.widget.LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            searchParams.topMargin = px(8f)
                            box.addView(search, searchParams)
                            val list = android.widget.ListView(activity)
                            list.adapter = adapter
                            list.divider = android.graphics.drawable.ColorDrawable(0x22FFFFFF)
                            list.dividerHeight = px(1f)
                            list.setOnItemClickListener { _, _, position, _ ->
                                if (position >= 0 && position < shown.size) {
                                    val index = shown[position]
                                    onPick(ids[index], names[index])
                                }
                                picker.dismiss()
                            }
                            val listParams = android.widget.LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                (activity.resources.displayMetrics.heightPixels * 0.5f).toInt(),
                            )
                            listParams.topMargin = px(8f)
                            box.addView(list, listParams)
                            refill("")
                            picker.setContentView(box)
                            picker.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
                            picker.show()
                            picker.window?.setLayout(
                                minOf(px(480f), (activity.resources.displayMetrics.widthPixels * 0.9f).toInt()),
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                        }
                        fun field(caption: String, hintText: String): android.widget.TextView {
                            val small = label(caption, 12f, 0xFF9AA6BF.toInt(), false)
                            small.setPadding(0, px(10f), 0, px(3f))
                            card.addView(small)
                            val view = label(hintText, 18f, 0xFFFFFFFF.toInt(), true)
                            val bg = android.graphics.drawable.GradientDrawable()
                            bg.setColor(0xFF04121F.toInt())
                            bg.cornerRadius = 14f * dp
                            bg.setStroke(px(2f), 0xFF7FE3FF.toInt())
                            view.background = bg
                            view.setPadding(px(14f), px(10f), px(14f), px(10f))
                            view.isClickable = true
                            card.addView(
                                view,
                                android.widget.LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                ),
                            )
                            return view
                        }
                        val pokeField = field("Tu Pokémon", "Toca para elegir")
                        val attackField = field("Tu ataque", "Toca para elegir")
                        pokeField.setOnClickListener {
                            pickFrom("Tu Pokémon", pokeLines) { id, name ->
                                pickedPoke = id
                                pokeField.text = name
                            }
                        }
                        attackField.setOnClickListener {
                            pickFrom("Tu ataque", attackLines) { id, name ->
                                pickedAttack = id
                                attackField.text = name
                            }
                        }
                        answer = ""
                    }

                    fun button(value: String, primary: Boolean, onTap: () -> Unit): android.widget.TextView {
                        val view = label(value, 15f, if (primary) 0xFF161D33.toInt() else 0xFFAEB8CC.toInt(), true)
                        val bg = android.graphics.drawable.GradientDrawable()
                        bg.cornerRadius = 16f * dp
                        if (primary) {
                            bg.setColor(0xFFFDE047.toInt())
                        } else {
                            bg.setColor(0x00000000)
                            bg.setStroke(px(1f), 0x55FFFFFF)
                        }
                        view.background = bg
                        view.gravity = android.view.Gravity.CENTER
                        view.setPadding(px(22f), px(9f), px(22f), px(9f))
                        view.isClickable = true
                        view.setOnClickListener { onTap() }
                        return view
                    }

                    val typed = input
                    val accept: () -> Unit = {
                        answer = if (k == 1) "1" else (typed?.text?.toString() ?: default)
                        dialog.dismiss()
                    }
                    val row = android.widget.LinearLayout(activity)
                    row.orientation = android.widget.LinearLayout.HORIZONTAL
                    row.gravity = android.view.Gravity.END
                    val gap = android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    gap.rightMargin = px(10f)
                    if (isList) {
                        row.addView(button("Cancelar", false) { answer = ""; dialog.dismiss() })
                    } else if (k == 5) {
                        row.addView(button("Cancelar", false) { answer = ""; dialog.dismiss() }, gap)
                        row.addView(
                            button("Empezar", true) {
                                if (pickedPoke.isNotEmpty() && pickedAttack.isNotEmpty()) {
                                    answer = pickedPoke + "," + pickedAttack
                                    dialog.dismiss()
                                } else {
                                    Toast.makeText(activity, "Elige tu Pokémon y tu ataque.", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    } else {
                        if (k == 1) {
                            row.addView(button("No", false) { answer = "0"; dialog.dismiss() }, gap)
                        } else if (cancellable) {
                            row.addView(button("Cancelar", false) { answer = ""; dialog.dismiss() }, gap)
                        }
                        row.addView(button(if (k == 1) "Sí" else "Aceptar", true, accept))
                    }
                    val rowParams = android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    rowParams.topMargin = px(14f)
                    card.addView(row, rowParams)
                    typed?.setOnEditorActionListener { _, _, _ ->
                        accept()
                        true
                    }

                    dialog.setContentView(card)
                    dialog.setOnDismissListener { latch.countDown() }
                    val width = minOf(px(if (isList) 480f else 420f), (activity.resources.displayMetrics.widthPixels * 0.9f).toInt())
                    dialog.window?.let { window ->
                        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x00000000))
                        if (k == 2 || k == 3) {
                            window.setGravity(android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL)
                            val attrs = window.attributes
                            attrs.y = px(12f)
                            window.attributes = attrs
                            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
                        }
                    }
                    dialog.show()
                    dialog.window?.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
                    typed?.requestFocus()
                }.onFailure { latch.countDown() }
            }
            runCatching { latch.await(120, java.util.concurrent.TimeUnit.SECONDS) }
            return answer
        }

        @JvmStatic
        fun setImeVisible(visible: Boolean) {
            val activity = instance ?: return
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) activity.applyImeVisible(visible)
            }
        }

        @JvmStatic
        fun refreshImeHeight() {
            val activity = instance ?: return
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    activity.reportImeHeight(activity.currentImeHeight())
                }
            }
        }

        @JvmStatic
        fun onGameRoute(@Suppress("UNUSED_PARAMETER") roomId: Int, @Suppress("UNUSED_PARAMETER") route: String?) = Unit

        @JvmStatic
        fun onGameCharacter(
            @Suppress("UNUSED_PARAMETER") prota: Int,
            @Suppress("UNUSED_PARAMETER") outfit: Int,
            @Suppress("UNUSED_PARAMETER") char2: Int,
        ) = Unit

        @JvmStatic
        fun onGamePlayerName(@Suppress("UNUSED_PARAMETER") name: String?) = Unit

        @JvmStatic
        fun onGameBattle(
            @Suppress("UNUSED_PARAMETER") inBattle: Boolean,
            @Suppress("UNUSED_PARAMETER") trainer: String?,
            @Suppress("UNUSED_PARAMETER") species: Int,
        ) = Unit
    }
}
