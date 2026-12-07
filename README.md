# Lumama

![Lumama icon](icon-master-1024.png)

Black-and-white liquid-glass Android video player (LibVLC) — local files +
network streams, draggable glass tab bar, MX-style player controls.
New purple “L” play logo in v1.7; app interior stays black-and-white.

**Version 1.7** (versionCode 9, package `com.luma.player`)

Created by **Walid Hossain** — Instagram [@phobifez](https://www.instagram.com/phobifez)

## Features

- Strictly black-and-white liquid-glass UI: splash screen, home cards
  (Open URL / Local Videos / Downloads / Favorites), floating glass bottom
  nav (Home / Audio / Settings / Accessibility), Settings, Accessibility and
  quick-panel screens.
- **Draggable liquid-glass tab bar** — tap to slide the glass bubble, or
  tap-hold and drag it across tabs and release to select.
- Local videos + direct HTTP/HTTPS network streams via LibVLC (MKV, HEVC and
  many more formats). Player only: no remote-download feature, no catalog or
  site integration. Downloads lists videos already on the device.
- **Buffer size 5 seconds – 10 minutes**, shown as time (e.g. "2 Minutes"),
  applied as VLC `:network-caching` for each newly opened stream.
- **MX Player-style in-player toolbar**: Customise Items (show/hide/reorder),
  Shuffle, Loop (off/one/all), Mute, Sleep Timer (incl. end of video),
  A-B Repeat, Audio Effect presets + Equalizer band sliders, Speed
  0.25x–3x with fine slider, Screenshot, Background Play (foreground-service
  notification), Screen Rotation, HW/SW decoder button, previous/next queue.
- Plain icon/text playback overlay (no glass circles behind playback
  options); dialogs and menus keep opaque frosted glass with blur/dim behind,
  so background text never mixes with foreground text.
- **Full-display zoom**: pinch zoom with pan and zoom button enlarge the
  video surface beyond the display bounds; edge-to-edge including the
  display cutout; Fill-screen crops to the full display.
- Rotate, fullscreen, double-tap −10s/+10s, swipe seek/brightness/volume,
  audio/subtitle track selection, external `.srt` subtitles, playback info,
  resume position, PiP, lock, night dimming, audio-only, mini-player.
- Animated open/close everywhere; Reduce Motion respected.

## Limitations

- **arm64-v8a native libraries only** — will not run on 32-bit-only or x86
  devices.
- Not fully tested on a real phone; verified statically (compile, signing,
  badging, zipalign).
- Buffer is a VLC network-caching target; actual prebuffering depends on the
  server, stream bitrate and connection.
- VLC supports many formats including MKV, but DRM, damaged files and odd
  servers are not guaranteed.

## Build

The app builds with a manual pipeline (no Gradle): aapt2 + javac + d8 +
zipalign + apksigner. MainActivity is Java; compileSdk/targetSdk 34,
minSdk 23.

Requirements:

- JDK 17 (`~/tools/jdk17` in the original build environment; adjust
  `build/build.sh` paths if yours differ)
- Android SDK platform-34 + build-tools 34.0.0 (`~/android-sdk`)
- LibVLC AAR: download `org.videolan.android:libvlc-all:3.6.0` from Maven
  Central —
  https://repo1.maven.org/maven2/org/videolan/android/libvlc-all/3.6.0/libvlc-all-3.6.0.aar
  — and place it at `build/deps/libvlc-all-3.6.0.aar`. The build script
  unpacks it into `build/deps/aar/` automatically.
- `build/deps/annotation.jar` (AndroidX annotation) and the small AndroidX
  `livedata`/`core` AARs referenced by LibVLC classes, in `build/deps/`.

Signing: the keystore lives at `build/signer/luma.keystore` and is **not**
in this repo. Set the password via environment variable:

```
export LUMA_KEYSTORE_PASS='your-keystore-password'
bash build/build.sh
```

If no keystore exists, the script generates one with that password (a fresh
signer, so the result installs as a different app signature than the
released APK). Output: `lumama.apk`.

## Licence

The Lumama app code in this repository is licensed under the MIT
Licence (see [LICENSE](LICENSE)).

This app uses **LibVLC** by VideoLAN, which is licensed under the GNU Lesser
General Public License v2.1 (LGPL-2.1):
https://www.gnu.org/licenses/old-licenses/lgpl-2.1.en.html
LibVLC source is available from VideoLAN:
https://code.videolan.org/videolan/libvlcjni
The MIT licence above covers only the app code in this repository, not
LibVLC or other third-party components.
