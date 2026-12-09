# Floating Dock

A tiny floating app launcher for Android: **MIUI QuickBall × Sidebar**.

A small glass ball floats above every app. Drag it anywhere, tap it, and a
narrow dock slides in from the screen edge with your favourite apps. The dock
sweeps around the bottom corner of the screen — from the middle of the bottom
edge up to the middle of the side — the natural arc of a thumb, and scrolls like
an endless carousel. No labels, no clutter — just icons.

<p align="center">
  <img src="docs/dock.jpg" width="260" alt="The dock over the home screen" />
  <img src="docs/settings.jpg" width="260" alt="Settings" />
  <img src="docs/picker.jpg" width="260" alt="App picker" />
</p>

## Features

- **QuickBall-style bubble** — draggable, snaps to the nearest edge, remembers its position.
- **Corner arc dock** — icons ride a quarter-circle from the middle of the
  bottom edge to the middle of the side. Change the arc radius, how much of the
  sweep is visible, and where that segment sits.
- **Endless carousel** — flick along the arc and the list wraps around forever,
  with a fling and a snap.
- **Folders** — group apps into folders instead of one long list; tap a folder
  for a compact popup grid.
- **Home button** — optionally add a home tile at the end of the dock to jump
  straight back to your launcher.
- **Sort by usage** — optionally put the apps you open most at the front; the
  order follows your launches and keeps your chosen order for ties.
- **Keyboard aware** — the ball fades out while a keyboard is on screen and
  becomes untouchable, so it never sits on top of your typing.
- **Works above everything** — home screen, games, browsers, any app.
- **Left or right hand** — dock side can follow the ball or be pinned left/right.
- **Configurable** — pick, reorder and group apps, bubble size, bubble/dock
  opacity, arc radius, dock length and position, home button, usage sorting,
  edge snapping, start on boot.
- **Smooth by design** — the ball fades away with the dock and only comes back
  after it is gone, so nothing blinks when the dock closes.
- **Tiny and quiet** — no ads, no analytics, **no internet permission**, no
  wake locks.
- **Native Kotlin, zero dependencies** — Android framework only (no AndroidX,
  no Compose). The R8-minified release APK is about **125 KB**.

## Requirements

- Android 10 or newer (API 29+); the keyboard-aware ball needs Android 11+
- Tested on Android 14/15; made for devices like the Redmi Note 13 Pro+

## Install

1. Download `FloatingDock-1.3.0.apk` from the [Releases](../../releases) page.
2. Open the APK and allow installing from unknown sources.
3. Open **Floating Dock**, grant the requested permissions, add a few apps and
   flip the switch.

The release APK is development-signed with the standard Android debug key — it
is meant for personal sideloading, not for the Play Store.

## Setup on HyperOS / MIUI

MIUI and HyperOS are aggressive about killing background services. If the ball
disappears, do this once:

1. **Display over other apps** — allow it from the app's Permissions card.
2. **Battery saver** — set to **No restrictions**.
3. **Autostart** — Security → Permissions → Autostart → allow Floating Dock.
4. **Notifications** — allow them. The app posts a silent, minimum-importance
   notification because Android requires a notification for foreground services.
5. Optional: swipe down the notification shade, long-press Floating Dock and
   lock it, so the task cleaner leaves it alone.

## How to use

- **Tap** the ball: open/close the dock.
- **Drag** the ball: move it; it snaps to the closest left/right edge (optional).
- **Long-press** the ball: open this settings screen.
- **Flick along the dock**: scroll the carousel; it snaps to an icon.
- **Tap an icon**: launch the app.
- **Tap a folder**: open a popup grid with the folder's apps.
- **Tap the home tile**: return to the home screen (enable it in Appearance).
- **Tap outside the dock**: close it (or close the folder popup).
- Open **Dock apps → Edit** to select apps and reorder them with the arrows.
- Open **Dock apps → Folders** to group apps into folders; tap a folder to
  rename it, change its apps, reorder it or delete it.
- Turn on **Sort apps by usage** to have the dock reorder itself around how
  often you launch each app.

## Build

You need JDK 17+ and Android SDK 35 (build-tools 36).

```bash
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/app-release.apk`.

## How it stays small and light

- One foreground service (`specialUse`) hosts the overlay.
- The bubble is a single custom `View` that draws itself on a `Canvas` — no
  layout inflation involved.
- The dock is built only while it is open and released immediately after use.
- App icons are rendered to small bitmaps and cached in a 3 MB LRU cache.
- The app list comes from the launcher intent query (`<queries>`), not
  `QUERY_ALL_PACKAGES`.
- The only recurring work is a cheap display-inset check (every 300 ms while
  the screen is on, every 2 s when it is off) used to spot a keyboard and hide
  the ball. No app scanning, no wake locks.
- No libraries, no AndroidX, no Compose. R8 + resource shrinking do the rest.
- No network code, no ads, no analytics.

## Project layout

```
app/src/main/java/com/avdeyking/floatingdock/
  DockService.kt       foreground service, overlay windows, dock lifecycle
  ArcDockView.kt       corner-arc icon carousel, scrolling, fling and snap
  FolderPopupView.kt   custom-drawn folder grid popup
  DockItem.kt          dock slot model: app, folder or home
  BubbleView.kt        the custom-drawn floating ball
  MainActivity.kt      permissions, appearance and behaviour settings
  AppPickerActivity.kt app selection, ordering and folder management
  AppRepository.kt     launcher app discovery
  IconLoader.kt        small-bitmap icon cache
  Prefs.kt             SharedPreferences
  BootReceiver.kt      restores the dock after reboot/update
```

## License

MIT © 2026 Alexander Avdeykin
