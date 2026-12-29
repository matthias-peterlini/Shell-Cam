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

## Come si usa

1. **Tocca la perla.** Shell Cam guarda la scena e sceglie l'inquadratura migliore.
2. **Porta il puntino nel cerchio.** Il riquadro resta agganciato alla scena mentre muovi il telefono.
3. **Scatta.** Quando sei allineato, il telefono vibra e zooma da solo. Se vuoi, scatta anche.

Non ti convince? *Un'altra idea* propone un'inquadratura diversa.

## Cosa c'è dentro

- 🎯 **Coach** – fino a 3 idee per scena, ognuna con il suo perché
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
> È la prima versione: motore e interfaccia hanno test automatici, ma l'app va ancora provata su tanti telefoni diversi.
> Se qualcosa non va, [apri una segnalazione](https://github.com/matthias-peterlini/Shell-Cam/issues) con il modello del telefono.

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
  copre le scene che i modelli non conoscono.
- **Composizione** – ogni inquadratura riceve un punteggio: regola dei terzi, spazio sopra la testa, dimensione del soggetto,
  soggetti tagliati, distrazioni ai bordi, zoom eccessivo.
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
La foto del caffè nelle schermate è di Rachel Michetti (CC0).

Ispirata all'idea di [Pearl Camera](https://pearl.camera/) per iPhone. Progetto indipendente, non affiliato, senza codice né
grafica in comune.
