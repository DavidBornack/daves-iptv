# Dave's IPTV

An Android TV live-TV app for Fire Stick and other Android TV devices, built with Jetpack Compose and VLC.

**Status:** Beta 0.2

## Features

- **Playlists and guide:** Loads M3U playlists and XMLTV program guides.
- **Multiple sources:** Add sources such as Main and Hot, each with its own playlist and guide. Switch between them from the left menu.
- **Auto-update:** Refreshes the guide on launch if it is more than an hour old, then every 3 hours while the app is open.
- **Live TV:** Browse channels by group, with Recent and Favorites categories and search.
- **TV guide:** Grid view with now and next programs, program descriptions, and a mini guide overlay.
- **Playback:** VLC engine with audio track, subtitle, quality, and aspect ratio controls, fullscreen controls, and a stats overlay.
- **Buffering:** Low latency, Balanced, or Large presets, plus a VLC network cache setting.
- **Connection retries:** Set the number of retries and the wait between them.
- **Hidden channels:** Hide individual channels or whole groups, and show them again.
- **Sleep timer:** Pauses playback when it ends.
- **Themes:** Accent colors Pink, Plex yellow, Blue, and Green.
- **Quick launch:** Opens YouTube or Plex on the device, or their websites if the apps aren't installed.

## Setup

1. Install the app on your Android TV or Fire Stick.
2. Open Settings and add your playlist (M3U) and guide (XMLTV) URLs.
3. Select **Save and update**.

You supply your own playlist and guide URLs in Settings. None are included in the code, so access tokens stay out of the source.

## Building

Open the project in Android Studio and run it on a device or emulator.
