# Pont Android natif pour la voix (AndroidTTS)

La page utilise la voix du téléphone si l'APK expose `window.AndroidTTS`.
Sinon elle utilise la synthèse de la WebView. Rien d'autre à faire côté HTML.

## 1. Où coller le code Android

1. Copie `AndroidTTS.kt` dans le dossier de ton paquet Kotlin,
   par exemple `app/src/main/java/com/sciflash/app/AndroidTTS.kt`.
   Change la première ligne (`package ...`) si ton paquet a un autre nom.
2. Ouvre ton activité qui contient la WebView et branche le pont **avant**
   `loadUrl` :

```kotlin
class MainActivity : AppCompatActivity() {
    private lateinit var tts: AndroidTTS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)          // ta mise en page

        val webView = findViewById<WebView>(R.id.webView) // ta WebView

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false

        tts = AndroidTTS(this, webView)                 // l'écran, pour signaler la fin
        webView.addJavascriptInterface(tts, "AndroidTTS")

        WebView.setWebContentsDebuggingEnabled(true)     // utile pour vérifier
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onDestroy() {
        tts.shutdown()
        super.onDestroy()
    }
}
```

3. Android 11 et plus : dis au système que tu cherches un moteur vocal,
   dans `AndroidManifest.xml`, à l'intérieur de `<manifest>` :

```xml
<queries>
    <intent>
        <action android:name="android.intent.action.TTS_SERVICE" />
    </intent>
</queries>
```

Aucune permission n'est nécessaire. Les voix « réseau » ont besoin d'Internet,
ce que l'appli demande déjà.

## 2. Version Java (si ton projet est en Java)

```java
public class AndroidTTS implements TextToSpeech.OnInitListener {
    private final TextToSpeech tts;
    private boolean ready = false;

    public AndroidTTS(Context c) { tts = new TextToSpeech(c.getApplicationContext(), this); }

    @Override public void onInit(int status) {
        if (status != TextToSpeech.SUCCESS) return;
        int r = tts.setLanguage(Locale.FRENCH);
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            r = tts.setLanguage(Locale.getDefault());
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) return;
        }
        tts.setSpeechRate(1.25f);
        tts.setPitch(1.0f);
        ready = true;
    }

    @JavascriptInterface public boolean speak(String text, String rate, String pitch) {
        if (!ready || text == null) return false;
        try {
            tts.stop();                                            // QUEUE_FLUSH : coupe l'ancien
            float r = rate == null ? 1.25f : Float.parseFloat(rate);
            float p = pitch == null ? 1.0f : Float.parseFloat(pitch);
            tts.setSpeechRate(r);
            tts.setPitch(p);
            return tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sciflash") == TextToSpeech.SUCCESS;
        } catch (Exception e) { return false; }
    }

    @JavascriptInterface public void stop() { tts.stop(); }
    @JavascriptInterface public boolean isReady() { return ready; }
    public void shutdown() { tts.stop(); tts.shutdown(); }
}
```

Le pont Java ne fournit pas `listVoices()` ni `setVoice()` : la page cache
alors la liste des voix et garde la voix choisie automatiquement par Android.

## 3. Brancher la page

Rien à copier : `index.html` (version 2.13.0) teste `window.AndroidTTS` en
premier, puis l'ancien pont `SciFlashTTS`, puis `speechSynthesis`.

- Bouton haut-parleur d'une carte : lit / arrête.
- Réglages → Lecture automatique : vitesse 1× / 1,25× / 1,5×, liste des voix
  Android, bouton « Tester la voix ».
- Chaque nouvelle lecture appelle `stop()` : aucun chevauchement.

## 4. Vérifier sur l'APK

1. Installe l'APK, ouvre l'appli.
2. Réglages → Lecture automatique. La note doit afficher
   « Voix du téléphone (Android) : … » et la liste doit contenir tes voix françaises.
3. Touche « Tester la voix » : la phrase doit partir tout de suite.
4. Ordinateur branché en USB : ouvre `chrome://inspect` dans Chrome, inspecte la WebView,
   puis dans la console :

```js
typeof AndroidTTS          // "object"
AndroidTTS.isReady()       // true
AndroidTTS.voiceName()     // par exemple "fr-fr-x-fra-local"
AndroidTTS.listVoices()    // JSON des voix françaises
AndroidTTS.speak("Bonjour", "1.25", "1")
AndroidTTS.stop()
```

5. Si `typeof AndroidTTS` vaut `"undefined"` : `addJavascriptInterface` est appelé
   après `loadUrl`, ou l'annotation `@JavascriptInterface` manque.
6. Si `isReady()` reste `false` : aucune voix française n'est installée.
   Android → Paramètres → Synthèse vocale → installer les données de langue.
   L'appli ne plante pas : elle lit avec la voix de la WebView.
