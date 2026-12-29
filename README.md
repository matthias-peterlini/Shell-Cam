<div align="center">

<img src="docs/logo.svg" width="112" alt="Logo di Shell Cam">

# Shell Cam

**La fotocamera Android che ti dice dove puntare.**

Tocca la perla, segui il riquadro, scatta la foto migliore della scena.<br>
Libera, gratuita, completamente offline.

[![Release](https://img.shields.io/github/v/release/matthias-peterlini/Shell-Cam?color=F3C9B5&label=release)](https://github.com/matthias-peterlini/Shell-Cam/releases/latest)
[![Build](https://github.com/matthias-peterlini/Shell-Cam/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/matthias-peterlini/Shell-Cam/actions/workflows/build.yml)
[![Licenza](https://img.shields.io/badge/licenza-Apache%202.0-blue)](LICENSE)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)

### [⬇ Scarica l'APK](https://github.com/matthias-peterlini/Shell-Cam/releases/latest)

[English](README.en.md)

</div>

| Segui il riquadro | Agganciato! | Scegli uno stile | Rifinisci |
| :---: | :---: | :---: | :---: |
| <img src="docs/mira.jpg" width="200" alt="Il coach mostra il riquadro da raggiungere e dice: Spostati a destra"> | <img src="docs/aggancio.jpg" width="200" alt="Inquadratura raggiunta e zoom applicato"> | <img src="docs/stili.jpg" width="200" alt="Stile bianco e nero visibile dal vivo"> | <img src="docs/modifica.jpg" width="200" alt="Foto con cornice istantanea e data"> |

<div align="center">

**AI grading: prima e dopo**

<img src="docs/grading.jpg" width="720" alt="Due foto prima e dopo AI grading">

</div>

## Come si usa

1. **Tocca la perla.** Shell Cam guarda la scena e sceglie l'inquadratura migliore.
2. **Porta il puntino nel cerchio.** Il riquadro resta agganciato alla scena mentre muovi il telefono.
3. **Scatta.** Quando sei allineato, il telefono vibra e zooma da solo. Se vuoi, scatta anche.

Vuoi decidere tu? **Tocca il soggetto** nel mirino: il coach compone attorno a quello, qualunque cosa sia.
Non ti convince? *Un'altra idea* propone un'inquadratura diversa. Tieni premuto per mettere solo a fuoco.

## Cosa c'è dentro

- 🎯 **Coach** – fino a 3 idee per scena: classica, primo piano o soggetto che respira, ognuna con il suo perché
- 🔭 **Zoom preciso** – per i soggetti lontani ti avvicina in due tempi, fino a 10×, e mette a fuoco il soggetto
- 💬 **Dice cosa vede** – "Tazza di caffè al bar", "Capra nel bosco". Se non è sicura, tace
- 👆 **Tocca il soggetto** – un fiore, una statua, un cucchiaino: scegli tu attorno a cosa comporre
- 🧠 **Modello aggiuntivo** – facoltativo, per riconoscere meglio qualsiasi soggetto
- 🎨 **AI grading** – il color grading lo fa l'app: riconosce che foto è (ritratto, cibo, tramonto, notte…) e ne regola luce,
  contrasto e colori, senza rovinare la pelle
- 🎞️ **10 stili** – intensità regolabile, visibili dal vivo prima di scattare
- 🖼️ **Cornici e data** – bianca, scura, istantanea
- ♻️ **Originale intatto** – cambi stile e cornice quando vuoi
- ⏱️ **Serie** – da 2 a 20 foto, una ogni 1–10 secondi
- 📐 **Griglia e livella**, flash, zoom, fotocamera frontale, tasti volume per scattare
- 🔒 **Privacy vera** – niente account, pubblicità o statistiche. L'app non ha nemmeno il permesso di usare Internet

## Installazione

Dalla [pagina della release](https://github.com/matthias-peterlini/Shell-Cam/releases/latest) scarica il file adatto,
aprilo sul telefono e consenti l'installazione da questa origine.

| File | Per chi |
| --- | --- |
| `arm64-v8a` | Quasi tutti i telefoni recenti |
| `armeabi-v7a` | Telefoni più vecchi a 32 bit |
| `universal` | Se non sai quale scegliere (più pesante) |

> [!NOTE]
> Shell Cam è giovane: motore e interfaccia hanno test automatici, ma l'app va ancora provata su tanti telefoni diversi.
> Se qualcosa non va, [apri una segnalazione](https://github.com/matthias-peterlini/Shell-Cam/issues) con il modello del telefono.

## Modello aggiuntivo

L'app riconosce da sola volti, persone, animali e gli oggetti più comuni. Per tutto il resto puoi installare un modello che
trova il soggetto principale di qualsiasi scena:

1. In **Impostazioni → Modello aggiuntivo per il soggetto** tocca *Scarica*: il file lo scarica il browser, perché Shell Cam non usa Internet.
2. Torna nell'app, tocca *Installa da file* e scegli il file. Shell Cam lo prova e lo attiva solo se funziona.

| Modello | Peso | Quando |
| --- | --- | --- |
| [U²-Net piccolo](https://huggingface.co/wasi-master/u2netp-tflite) | 4,6 MB | Consigliato |
| [U²-Net completo](https://huggingface.co/litert-community/U-2-Net) | 88 MB | Più preciso ma più lento, per telefoni potenti |

Vanno bene anche altri modelli `.tflite` di *salient object detection*: un'immagine RGB `float32` in ingresso (normalizzazione
ImageNet, da 64 a 1024 pixel per lato) e una mappa del soggetto della stessa dimensione in uscita.

## Come funziona

```mermaid
flowchart LR
    A[Fotogramma] --> B[Volti, persone,<br>animali, cibo, oggetti]
    A --> C[Mappa di ciò che<br>attira l'occhio]
    B --> D[Centinaia di<br>inquadrature a punteggio]
    C --> D
    D --> E[Riquadro agganciato<br>alla scena]
    E --> F[Zoom e scatto]
```

- **Rilevamento** – BlazeFace ed EfficientDet-Lite0 girano sul telefono tramite MediaPipe. Una mappa di salienza classica
  copre le scene che i modelli non conoscono. Quando tocchi il soggetto, MagicTouch ne ricava il contorno.
- **Composizione** – ogni inquadratura riceve un punteggio: regola dei terzi, spazio sopra la testa, dimensione del soggetto,
  soggetti tagliati, distrazioni ai bordi, zoom eccessivo.
- **Descrizione** – TinyCLIP confronta l'immagine con circa 290 soggetti e 60 luoghi scelti da noi. Per aggiungere parole
  basta modificare [`tools/subjects.tsv`](tools/subjects.tsv) o [`tools/scenes.tsv`](tools/scenes.tsv) e rilanciare
  [`tools/build_describer.py`](tools/build_describer.py).
- **AI grading** – lo stesso modello sceglie fra 9 tipi di foto ([`tools/moods.tsv`](tools/moods.tsv)); esposizione, contrasto e
  dominante sono misurati sulla singola foto. Ne nasce una tabella colore 3D su misura, che il mirino anticipa dal vivo.
- **Mira** – ogni fotogramma è confrontato con quello analizzato all'inizio, così il riquadro non va alla deriva.

## Compilare

Servono JDK 17 o successivo e l'SDK Android 36.

```sh
git clone https://github.com/matthias-peterlini/Shell-Cam.git
cd Shell-Cam
./gradlew :app:assembleDebug                      # APK in app/build/outputs/apk/debug
./gradlew :core:test :app:testDebugUnitTest       # test
```

| Modulo | Contenuto |
| --- | --- |
| [`core`](core) | Motore in Kotlin puro, senza Android: composizione, tracciamento, stili |
| [`app`](app) | App Android: CameraX, MediaPipe, Jetpack Compose |

Per firmare la release crea `keystore.properties` con `storeFile`, `alias` e `password`: è già escluso da Git.

## Prossimi passi

- [ ] Coach anche con il telefono in orizzontale
- [ ] Modello estetico addestrato al posto delle sole regole
- [ ] Riquadro stabile anche ruotando molto il telefono

Idee e pull request sono benvenute.

## Licenza e crediti

[Apache 2.0](LICENSE) © 2026 Matthias Peterlini. I modelli in `app/src/main/assets` sono di Google MediaPipe (Apache 2.0).
Le descrizioni usano [TinyCLIP](https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M) di Microsoft (MIT).
U²-Net, scaricabile a parte, è di Xuebin Qin e altri (Apache 2.0). La foto del caffè nelle schermate è di Rachel Michetti (CC0), razzo di SpaceX (CC0).

Ispirata all'idea di [Pearl Camera](https://pearl.camera/) per iPhone. Progetto indipendente, non affiliato, senza codice né
grafica in comune.
