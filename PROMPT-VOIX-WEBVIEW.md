# Prompt pour une autre IA — faire parler une appli HTML dans une WebView Android

Copie tout ce texte dans la nouvelle conversation. Adapte seulement le nom du fichier et la langue.

---

## Ta mission

Une application est un fichier HTML unique, ouvert dans une **WebView Android** (APK fabriqué par un « HTML to APK Builder »). Elle a un bouton « lire à voix haute ». Sur PC le son sort. Sur le téléphone, **rien** ne sort : la synthèse vocale ne dit pas un mot et aucune erreur n'apparaît.

Objectif : du son, rapide, sans librairie, sans serveur à toi, avec un débit réglable. Pas d'explication sur « pourquoi une WebView ne peut pas » : la WebView **peut** parler, il faut juste lui donner un chemin.

## Ce qu'il faut savoir avant de toucher au code (vérifié sur le terrain)

1. **`speechSynthesis` existe dans la WebView Android mais n'a aucun moteur.**
   `'speechSynthesis' in window` est `true`, `getVoices()` renvoie `[]`, et `speak()` ne déclenche ni `onstart`, ni `onend`, ni `onerror`. Résultat : silence total, sans exception. C'est la cause n°1 du « ça ne marche pas ».
2. **Un pont Kotlin/Java ne sert à rien si le builder ne compile pas de code natif.**
   Vérifie la liste des actions réellement exposées par le builder (souvent `window.AndroidAPI` ou `window.Android`). Si la liste ne contient aucune méthode `speak`/`tts`, le pont ne sera jamais chargé. Chez ce builder : `httpGet(url, id)` renvoie du **texte** (le MP3 binaire est perdu) et `fetch` reste bloqué par le CORS de la page `file://`.
3. **Les proxys CORS publics sont une fausse piste.** Testés un par un depuis une VM : `api.allorigins.win` 522, `api.codetabs.com` 521, `corsproxy.io` 401, `api.streamelements.com` 401. Ne perds pas de temps dessus.
4. **Le son sort par un objet `Audio`, pas par `speechSynthesis`.** La WebView lit très bien un MP3 venu d'Internet. C'est le seul moteur qu'on peut garantir.

## La solution qui marche

**Voix en ligne : le texte part en MP3 chez Google Traduction, et un élément `Audio` le joue, morceau par morceau.**

Le service utilisé (public, sans clé) :

```
https://translate.googleapis.com/translate_tts?ie=UTF-8&client=gtx&tl=fr&q=<texte>
https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=fr&q=<texte>
```

### Piège fatal : le referer

**Google renvoie `404 text/html` dès que la requête porte un `Referer`, et `200 audio/mpeg` quand elle n'en a pas.** Dans une WebView, l'origine est `file:///android_asset/index.html` : le referer est donc envoyé automatiquement, d'où un échec systématique et un message du genre « voix injoignable » qui accuse à tort la connexion.

Preuve mesurée : avec `Referer: file:///android_asset/index.html` → `404`, `content-type: text/html`. Sans referer → `200`, `content-type: audio/mpeg`, 9 792 octets pour une phrase courte.

Correctif, **une seule ligne dans le `<head>`** :

```html
<meta name="referrer" content="no-referrer" />
```

Elle doit être présente avant tout script. Sans elle, tout le reste est inutile.

### Étape 1 — découper le texte

Une seule requête = une phrase courte (le service coupe au-delà d'environ 200 caractères). On découpe sur la ponctuation, puis sur les espaces, avec un maximum de 180 caractères. Le premier mot arrive tout de suite au lieu d'attendre tout le paragraphe.

```js
function speechChunks(text, max) {
  const limit = Math.max(60, Number(max) || 180);
  const clean = String(text || '').replace(/\s+/g, ' ').trim();
  if (!clean) return [];
  const parts = clean.match(/[^.!?…:;]+[.!?…:;]*/g) || [clean];
  const out = [];
  let buf = '';
  const flush = () => { if (buf) { out.push(buf); buf = ''; } };
  parts.forEach(part => {
    let piece = String(part).trim();
    while (piece) {
      let head = piece;
      if (head.length > limit) {
        let cut = head.lastIndexOf(' ', limit);
        if (cut < 40) cut = limit;
        head = head.slice(0, cut).trim();
        piece = piece.slice(cut).trim();
      } else { piece = ''; }
      if (!head) continue;
      if (!buf) buf = head;
      else if ((buf + ' ' + head).length <= limit) buf += ' ' + head;
      else { flush(); buf = head; }
    }
  });
  flush();
  return out;
}
```

Contrôle simple : la concaténation des morceaux doit redonner le texte d'origine (aux espaces près).

### Étape 2 — jouer les morceaux en chaîne, avec un ticket

Chaque nouveau clic invalide la lecture en cours (`ticket`). Un morceau fini lance le suivant depuis `ended`. Une erreur passe à l'hôte de secours, puis au morceau suivant. Un minuteur de 15 s empêche un audio muet de bloquer la suite. Il faut **couper le son en cours avant chaque phrase** (`pause()`, `removeAttribute('src')`, `load()`), sinon deux phrases se chevauchent.

```js
const ONLINE_VOICE_HOSTS = [
  'https://translate.googleapis.com/translate_tts?ie=UTF-8&client=gtx',
  'https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob'
];
const onlineVoice = { el: null, ticket: 0, rate: 1, timer: null, logged: false };

function onlineVoiceReady() { return typeof window.Audio === 'function'; }

function onlineVoiceUrl(text, host) {
  const code = String(speechLang() || 'fr-FR').slice(0, 2).toLowerCase() || 'fr';
  return (host || ONLINE_VOICE_HOSTS[0]) + '&tl=' + encodeURIComponent(code) + '&q=' + encodeURIComponent(text);
}

function onlineVoiceStop() {
  onlineVoice.ticket += 1;
  if (onlineVoice.timer) { clearTimeout(onlineVoice.timer); onlineVoice.timer = null; }
  const el = onlineVoice.el;
  onlineVoice.el = null;
  if (!el) return;
  try { el.onended = null; el.onerror = null; el.pause(); el.removeAttribute('src'); el.load(); } catch (e) {}
}

function onlineVoiceSpeak(text, rate) {
  if (!onlineVoiceReady()) return false;
  const chunks = speechChunks(text, 180);
  if (!chunks.length) return false;
  onlineVoiceStop();
  const ticket = onlineVoice.ticket;
  onlineVoice.rate = Number(rate) > 0 ? Number(rate) : 1;
  // ... état « lecture en cours » de l'application + bouton ...

  const playAt = (index, attempt) => {
    if (ticket !== onlineVoice.ticket) return;
    if (index >= chunks.length) { /* fin de lecture */ return; }
    const tries = attempt || 0;
    const host = ONLINE_VOICE_HOSTS[Math.min(tries, ONLINE_VOICE_HOSTS.length - 1)];
    const el = new Audio(onlineVoiceUrl(chunks[index], host));
    onlineVoice.el = el;
    el.preload = 'auto';
    // Débit : playbackRate entre 1 et 2, la hauteur ne bouge pas.
    try { el.playbackRate = Math.min(2, Math.max(1, onlineVoice.rate)); el.preservesPitch = true; } catch (e) {}

    let done = false;
    const end = error => {
      if (done) return;
      done = true;
      if (onlineVoice.timer) { clearTimeout(onlineVoice.timer); onlineVoice.timer = null; }
      if (ticket !== onlineVoice.ticket) return;
      onlineVoice.el = null;
      if (error && tries + 1 < ONLINE_VOICE_HOSTS.length) { playAt(index, tries + 1); return; }
      if (error && index === 0) {
        const code = (el && el.error && el.error.code) || 0;
        // Message à l'utilisateur + journal : c'est ce code qui dit la vraie cause.
        logAdd('ERREUR', 'Voix', 'voix en ligne', `aucun audio reçu · code ${code}`);
        return;
      }
      playAt(index + 1, 0);   // une erreur au milieu ne coupe pas la phrase
    };

    el.addEventListener('ended', () => end(false));
    el.addEventListener('error', () => end(true));
    onlineVoice.timer = setTimeout(() => end(true), 15000);

    let started = null;
    try { started = el.play(); } catch (e) { end(true); return; }
    if (started && typeof started.catch === 'function') {
      started.catch(err => {
        // Sans geste de l'utilisateur, la WebView refuse le son (autoplay bloqué).
        if (String((err && err.name) || '') === 'NotAllowedError') {
          done = true;
          onlineVoice.el = null;
          // « Touche l'écran puis appuie sur Écouter »
          return;
        }
        end(true);
      });
    }
  };
  playAt(0, 0);
  return true;
}
```

`el.error.code` : `1` abandonné, `2` réseau, `3` décodage, `4` source non lisible (typiquement le 404 causé par le referer). Journalise ce nombre : il évite des heures de devinettes.

### Étape 3 — brancher sur l'ordre de priorité

```
1. pont natif (s'il existe vraiment dans le builder)      → instantané, hors ligne
2. speechSynthesis si getVoices() n'est pas vide          → PC, Chrome Android avec moteur
3. voix en ligne par Audio                                → WebView du téléphone
```

Le test décisif est `getVoices().length === 0` : dans ce cas, **ne pas appeler `speak()` du tout**, passer directement à l'étape 3. C'est ce qui supprime le silence et l'attente de 300 ms.

```js
const bridge = nativeTTS();
if (bridge && nativeBridgeSpeak(bridge, value, speed)) return true;
if (!webSpeechSupported() || !deviceVoices().length) return onlineVoiceSpeak(value, speed);
// ... sinon speechSynthesis classique ...
```

### Étape 4 — interface honnête

Affiche le moteur réellement utilisé (« Voix en ligne (Google) ») et non une liste de voix vide. L'utilisateur comprend alors pourquoi le timbre est un peu robotique : c'est une voix de traduction, pas une voix système.

- Débit : `el.playbackRate = rate` avec `preservesPitch = true` (1× / 1,25× / 1,5×).
- Hauteur : fixe à 1. Elle ne se règle pas sur ce service.
- Arrêt : `onlineVoiceStop()` avant chaque nouvelle phrase et sur le bouton stop.
- Note discrète : « La WebView du téléphone n'a pas de voix. Le texte est lu par une voix en ligne. »

### Étape 5 — vérifier sans téléphone (ce qui est possible)

1. **Le referer, avec `curl`** — le test qui a trouvé la panne :
   ```bash
   # doit renvoyer 404 text/html
   curl -sI -H 'Referer: file:///android_asset/index.html' \
     'https://translate.googleapis.com/translate_tts?ie=UTF-8&client=gtx&tl=fr&q=bonjour'
   # doit renvoyer 200 audio/mpeg
   curl -sI 'https://translate.googleapis.com/translate_tts?ie=UTF-8&client=gtx&tl=fr&q=bonjour'
   ```
   Fais-le **avant** d'écrire du code : si le service refuse la VM, cherche un autre hôte, pas un autre bug.
2. **La logique, avec jsdom + un faux `Audio`** (aucun réseau, aucun navigateur) :
   `speechSynthesis` factice avec `getVoices()` vide, `Audio` factice qui émet `ended`. Vérifie : 1 seul appel à `onlineVoiceSpeak`, 0 appel à `speak()`, nombre de morceaux attendu, `playbackRate` correct, et que `speechChunks` conserve le texte.
3. **La syntaxe** : extraire chaque `<script>` et le passer à `node --check`.
4. Le son réel ne se vérifie que sur le téléphone. Demande alors une seule chose : le journal de l'appli, avec la ligne `aucun audio reçu · code N`.

## Pièges à ne pas répéter

- **Message « injoignable » alors que le réseau va bien** : cause = referer, pas la connexion. Corrige le referer avant d'ajouter des messages d'erreur.
- **`speechSynthesis.cancel()` puis `speak()`** : sur certaines WebView, `cancel()` laisse la synthèse en pause et toutes les phrases suivantes sont muettes. Vérifie `paused` et appelle `resume()`, ou n'utilise pas du tout `speechSynthesis` quand `getVoices()` est vide.
- **Autoplay** : la première phrase doit suivre un vrai geste (`click`/`touchstart`). Sinon `play()` rejette avec `NotAllowedError`, sans bruit.
- **Deux phrases en même temps** : toujours arrêter l'audio précédent (ticket + `pause()` + `src` retiré).
- **Attendre `onend` d'une voix inexistante** : c'est le blocage classique. Un minuteur de secours évite l'interface figée sur « lecture… ».
- **Tester `200` sans lire le `content-type`** : Google peut répondre `200 text/html` (page d'erreur). Vérifie `audio/mpeg`.
- **Proxys CORS publics** : ne les utilise pas, ils tombent ou exigent une clé.
- **Kotlin fourni dans un dossier `android/`** : inutile si le builder ne compile pas. Garde-le comme référence, ne compte pas dessus.

## Livrable attendu

Un fichier HTML unique, sans dépendance, qui :

1. contient `<meta name="referrer" content="no-referrer" />` ;
2. détecte l'absence de voix (`getVoices().length === 0`) et bascule **immédiatement** sur la voix en ligne ;
3. découpe le texte, joue les morceaux en chaîne, coupe la phrase précédente ;
4. règle le débit par `playbackRate` et garde la hauteur à 1 ;
5. journalise `aucun audio reçu · code N` et affiche le nom réel du moteur ;
6. se vérifie par `curl` (referer/200), par jsdom (logique) et sur le téléphone (son).

---

*Résumé d'origine : application SciFlash / dépôt `RxZen-EXP/SciScroll`, fichier `index.html`, version 2.15.0, testé sur Samsung SM-A165F, Android 16, WebView Chrome 143. La voix sort. Le timbre est celui de Google Traduction : un peu robotique, mais supportable.*
