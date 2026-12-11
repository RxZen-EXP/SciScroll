package com.sciflash.app // adapte au nom de ton paquet

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.webkit.JavascriptInterface
import android.webkit.WebView
import java.util.Locale

/**
 * Pont JavaScript <-> Android pour la synthèse vocale.
 * Côté page : AndroidTTS.speak(texte, vitesse, hauteur), AndroidTTS.stop(),
 * AndroidTTS.listVoices(), AndroidTTS.setVoice(nom), AndroidTTS.isReady().
 *
 * Débit par défaut : 1,25 (plage conseillée 1,2 à 1,5). Hauteur : 1,0.
 * Chaque appel à speak() coupe d'abord l'énoncé précédent (QUEUE_FLUSH).
 */
class AndroidTTS(context: Context, private val webView: WebView? = null) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var voiceName = ""
    private val main = Handler(Looper.getMainLooper())

    var rate = 1.25f
    var pitch = 1.0f

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    /** Appelé par Android quand le moteur est prêt (ou non). */
    override fun onInit(status: Int) {
        val engine = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            return
        }
        try {
            val result = pickFrenchVoice(engine)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                // Pas de français installé : on ne plante pas, on tente la langue du téléphone.
                val fallback = engine.setLanguage(Locale.getDefault())
                if (fallback == TextToSpeech.LANG_MISSING_DATA || fallback == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ready = false
                    return
                }
            }
            engine.setSpeechRate(rate)
            engine.setPitch(pitch)
            voiceName = engine.voice?.name ?: engine.defaultVoice?.name ?: ""
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { notifyDone() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { notifyDone() }
                override fun onError(utteranceId: String?, errorCode: Int) { notifyDone() }
            })
            ready = true
        } catch (e: Exception) {
            ready = false
        }
    }

    /** Choisit la meilleure voix française installée : locale d'abord, qualité ensuite. */
    private fun pickFrenchVoice(engine: TextToSpeech): Int {
        val voices: List<Voice> = try { engine.voices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        val french = voices.filter { it.locale.language == "fr" }.sortedWith(
            compareByDescending<Voice> { !it.isNetworkConnectionRequired } // voix locale = démarrage immédiat
                .thenByDescending { it.quality }                           // VERY_HIGH > HIGH > NORMAL
                .thenByDescending { it.locale == Locale.FRANCE }           // fr-FR avant fr-CA
                .thenBy { it.name }
        )
        val status = engine.setLanguage(if (french.isEmpty()) Locale.FRENCH else french.first().locale)
        if (status == TextToSpeech.LANG_MISSING_DATA || status == TextToSpeech.LANG_NOT_SUPPORTED) return status
        // setLanguage peut changer la voix : on remet la meilleure après.
        french.firstOrNull()?.let { try { engine.voice = it } catch (e: Exception) {} }
        return status
    }

    /** Lit un texte. Renvoie false si le moteur n'est pas prêt : la page passe à la WebView. */
    @JavascriptInterface
    fun speak(text: String?, rateArg: String?, pitchArg: String?): Boolean {
        val engine = tts ?: return false
        if (!ready) return false
        val value = (text ?: "").trim()
        if (value.isEmpty()) return false
        return try {
            val r = rateArg?.toFloatOrNull() ?: rate
            val p = pitchArg?.toFloatOrNull() ?: pitch
            engine.stop()                                            // coupe l'énoncé en cours
            engine.setSpeechRate(r.coerceIn(0.5f, 2.5f))
            engine.setPitch(p.coerceIn(0.5f, 2f))
            engine.speak(value, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID) == TextToSpeech.SUCCESS
        } catch (e: Exception) {
            false
        }
    }

    @JavascriptInterface
    fun stop() { try { tts?.stop() } catch (e: Exception) {} }

    @JavascriptInterface
    fun isReady(): Boolean = ready

    @JavascriptInterface
    fun voiceName(): String = voiceName

    @JavascriptInterface
    fun setRate(value: String?) {
        value?.toFloatOrNull()?.let {
            rate = it.coerceIn(0.5f, 2.5f)
            try { tts?.setSpeechRate(rate) } catch (e: Exception) {}
        }
    }

    @JavascriptInterface
    fun setPitch(value: String?) {
        value?.toFloatOrNull()?.let {
            pitch = it.coerceIn(0.5f, 2f)
            try { tts?.setPitch(pitch) } catch (e: Exception) {}
        }
    }

    /** Voix françaises installées, au format attendu par la page. */
    @JavascriptInterface
    fun listVoices(): String {
        val engine = tts ?: return "[]"
        val voices: List<Voice> = try { engine.voices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        val french = voices.filter { it.locale.language == "fr" }.sortedWith(
            compareByDescending<Voice> { !it.isNetworkConnectionRequired }
                .thenByDescending { it.quality }
                .thenByDescending { it.locale == Locale.FRANCE }
                .thenBy { it.name }
        )
        return french.joinToString(",", "[", "]") { v ->
            val label = v.name.replace("\\", "").replace("\"", "")
            "{\"name\":\"$label\",\"label\":\"$label\",\"lang\":\"${v.locale.toLanguageTag()}\"}"
        }
    }

    @JavascriptInterface
    fun setVoice(name: String?): Boolean {
        val engine = tts ?: return false
        if (name.isNullOrBlank()) return false
        return try {
            val voice = engine.voices?.firstOrNull { it.name == name } ?: return false
            engine.voice = voice
            voiceName = voice.name
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Fin d'énoncé : la page réarme son bouton haut-parleur. */
    private fun notifyDone() {
        val view = webView ?: return
        main.post {
            try { view.evaluateJavascript("window.sciflashNativeDone && window.sciflashNativeDone()", null) } catch (e: Exception) {}
        }
    }

    fun shutdown() {
        try { tts?.stop(); tts?.shutdown() } catch (e: Exception) {}
        tts = null
        ready = false
    }

    companion object {
        private const val UTTERANCE_ID = "sciflash"
    }
}
