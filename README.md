# WindaPhone - a Windows Phone 8.1 Launcher for Android

> **This is a fork.** The launcher was created by [Gorjan Jovanovski](https://github.com/jovanovski)
> in [jovanovski/windowsphonelauncher](https://github.com/jovanovski/windowsphonelauncher);
> all credit for the original shell, apps and design goes to him. This fork adds a lot on top of it. See [What changed compared to the original](#what-changed-compared-to-the-original)
> for everything new, and [the project page](landing_page/index.html) for a tour.

If you enjoy WindaPhone, you can support its development: [!["Buy Me A Coffee"](https://www.buymeacoffee.com/assets/img/custom_images/orange_img.png)](https://buymeacoffee.com/yzqhrmn)

![Windows Launcher Preview](https://i.imgur.com/v9LR4vI.jpeg)

This is a Windows Phone 8.1 inspired launcher for Android 10+, which tries to faithfully recreate the Metro shell - the wall of live tiles, the app list, the three keys along the bottom - on modern phones. Feel free to grab a pre-compiled APK from the Releases tab (the `arm64-v8a` one fits nearly every phone; `armeabi-v7a` is for older 32-bit ones) or download and build the project yourself.

It is the sibling of [Windows Launcher](https://github.com/jovanovski/windowslauncher), which does the desktop era - 95, 98, 2000/ME, XP and Vista. Windows Phone started life as a theme inside that app and is its own app now, with its own application id, so the two can be installed side by side. If the desktop launcher is still on the phone, this one imports your Start screen from it on first run - tiles and their order, sizes, colours, the accent, the background and any icons you picked by hand. Both builds have to be signed with the same key for that to work.

<!-- TODO: drop a preview GIF and a couple of screenshots in here -->

## Features

### Start screen
- A vertically scrolling wall of live tiles. Hold one to enter edit mode and drag it in the same gesture, exactly as the phone did; every tile then shows an unpin button and a resize chevron.
- Three footprints and then some: small, medium and wide, plus one-row strips two to four cells across and two-column blocks three or four rows deep.
- Live tiles the shell provides: clock, calendar, weather, air quality, news, your camera roll turning over one picture at a time, a mosaic of your contacts' faces, and System Info - CPU, RAM, temperature and storage, refreshed every two seconds.
- App tiles carry notification counts and the latest line the app posted, if you give the launcher notification access.
- A colour per tile or one accent for all of them, folders made by holding one tile over another, and a hidden set for the tiles you want off the wall but not off the phone.
- Third-party apps get a flat white glyph where they ship a themed (monochrome) icon or a notification silhouette, and their own artwork where they don't - which is what a real WP8.1 Start screen looked like.
- Swipe sideways across the News tile for the next story; the tile turns all the way over to show it, however short the swipe.
- Unpinning, hiding, taking a tile out of a folder or moving one puts up a band you can tap to undo it.
- Folder tiles can show a denser 3x3 grid of smaller squares instead of the default one.
- Tiles turnstile off the screen when an app opens and swing back when you return, hinged on the left edge, the tapped tile going last.
- Tap the resize chevron to cycle sizes; the tile grows or shrinks smoothly and its neighbours slide out of the way.
- Folders can be made "static": their squares stop turning and keep exactly the order you set. Closed and open folders show the same order, and each square shows the app's real tile colour.
- Mini tiles, tappable folder squares, and a Start menu on a long press of the Start key.

### Getting around
- Back, Start and search along the bottom, as the capacitive keys were. Holding Start opens the shell's own commands: settings, hidden tiles, refresh app list, about.
- Swipe left from Start for the alphabetical app list, with the letter jump grid behind the section headers. Search from the list, and a query that matches nothing installed is handed on to the web.
- Swipe down at the top of Start pulls the notification shade down; push up at the bottom to land in app search.
- The app list sorts by name, by date (newest installed first) or by category, and any app can be added to a folder from it. The launcher's own apps are listed as "Metro Files", "Metro Photos" and so on, so they are easy to find.
- App search also finds contacts, messages, settings pages and files.
- Hidden apps can be locked behind a password, fingerprint or face.
- Every action has its own feel through the vibration motor: a light click as lists scroll (like a spinning wheel), a firm pulse when a page lands, a rising buzz for success, a double buzz for an error, a heavy thud for a deletion, and distinct pick-up and drop feels for dragging tiles. Off when touch feedback is off on the phone.

### Look
- Twenty accent colours, or any colour from the spectrum picker, and the dark/light background, all live settings.
- Settings has its own search: press the search key in settings and type to jump to a row.
- Command strips belong to their page in Phone, Alarms, Weather, Battery and Files, sliding in and out with it.
- A photo behind the tiles: 32 Lumia wallpapers are bundled, or pick your own, with optional blur and a slow drift that follows how the phone is being held.
- An animation speed slider for the page turns and the turnstile, from slow and deliberate to brisk.

### Apps, all written from scratch on the shell's own furniture
- **People** - the address book: everybody, their cards, and the editor that writes one. Read from and written back to the phone's own contacts, so nothing lives only inside the launcher.
- **Phone** - favourites, dialer, history and contacts as one panorama; a contact's card opens inside Phone. The dialer finds contacts by the letters on the keys, holding 1-9 speed-dials, and "history" shows a red count of missed calls until you look. History can be narrowed to missed, incoming or outgoing calls. Make it the phone's default dialler and it gets the in-call screen too - over the lock screen, with hold, audio routing and "can't talk now" replies - and reports its own missed calls.
- **Messaging** - the text conversations, drawn as the two columns of bubbles the phone had. Make it the default messaging app and every text on the device is delivered, written down and announced here.
- **Music** - Zune, laid out as the six-section panorama the phone had. Plays whatever MediaStore knows about, keeps playlists, and shows up as a browsable source in Android Auto.
- **Internet Explorer** - the phone's browser: the page gets the whole screen and everything else is on one dark strip at the bottom. Tabs restored between sessions, favourites, downloads, history. Can be made the phone's default browser so links open here.
- **Weather** - current conditions, the day, the week and other places, on one panorama. Fed by [Open-Meteo](https://open-meteo.com/); the Start tile, the app and the forecast panel all read the same fetch.
- **News** - the tile's stories opened out, a section per outlet. BBC, The Guardian, NPR, Al Jazeera, Deutsche Welle, Sky News, The Verge and Ars Technica, each one switchable in settings.
- **Alarms** - alarms, stopwatch and countdown on one panorama. Alarms survive a reboot and ring over the lock screen.
- **Photos** - every picture newest first, favourites and albums, read straight from MediaStore. Grid, list or large layouts, pinch to change the columns, sort by date or name, and a select mode where you swipe across pictures to pick many at once. Open a picture and swipe for the next or previous one; pinch or double-tap to zoom, and drag a zoomed picture past its edge to move on.
- **Files** - the plain file list WP8.1 finally got in 2014, with recents, a select mode, new folders and a clipboard that survives closing the app.
- **Notepad** - notes and an archive as two sections of one panorama, with pictures from the camera or the gallery. The same notes the desktop launcher keeps, in the same place.
- **Calculator**, **Minesweeper** and **Solitaire** - the phone versions: no window, no chrome, the field or the keypad *is* the page.
- **Welcome** - what changed, fetched from the GitHub releases, and the nearest thing here to an about box.

### Keyboard
A full Windows Phone keyboard, and an input method for the whole phone rather than just for this app - turn it on in system settings and it comes up in every text box on the device.

- 22 layouts, Latin, Greek and Cyrillic. English ships with a word list, so it corrects and predicts out of the box; the other languages type perfectly well and simply make no suggestions yet.
- Suggestions and autocorrect from a trie speller, bigrams and the words it learns from you, with symbols on hold, an emoji panel and a clipboard.
- GIF search, which needs [your own GIPHY key](https://developers.giphy.com/dashboard/) pasted into the keyboard's settings - one key baked into a public repo would be one key answering for every install.
- Dictation that never leaves the phone, via Vosk: about 40 MB of model fetched on demand (Swedish is 303 MB and says so first), for the twelve languages Vosk publishes a small model for. Everything else falls back to the phone's own recogniser.
- A raised keyboard gets a strip along its top: the globe on the left changes language, the microphone and a hide key sit on the right.
- The cursor joystick sits on the left, by &123, or on the right, between "." and enter. The letters can be set lighter or bolder.
- Remembers the language you last used in each app.
- Undo, up to 30 steps back through what was typed, pasted or corrected.
- The ">" at the end of the suggestion bar opens a row of tools - undo, clipboard, emoji, resize, settings, voice. Hold one and drag it to reorder the row.
- Hold a suggestion to teach the keyboard: drop it on the book to add it to the dictionary, or on the bin to make it forget the word. A dictionary page in the keyboard's settings lists, searches and edits the words you added.
- A correction you undo, or retype the original over straight away, teaches it that the word was right.

### Housekeeping
- The Action Center: pull it down a second time to bring out the rest of the quick toggles. Eye comfort and dark mode open their own system pages, since Android lets only system apps switch them.
- Save, load and share your settings. "Everything" is a full backup; a "Start style" carries only the look - tiles, sizes, colours, accent, background and hand-picked icons - to swap between. The keyboard's settings and learned words save and load the same way from its own settings.
- Checks GitHub releases for a newer APK and offers to download it.
- New and removed apps are picked up as they are installed.
- The shell's own clicks, chimes and keypad tones stay quiet when the ringer is on silent or vibrate.
- Overlays (context menus, the colour picker, input dialogs, edit strips) always sit above the navigation bar, even when it auto-hides.

## Credits

- **Gorjan Jovanovski** - created the Windows Phone launcher this fork is built on: the Start screen, live tiles, the Metro apps, the keyboard, and the [Windows Launcher](https://github.com/jovanovski/windowslauncher) it grew out of. Original repository: [jovanovski/windowsphonelauncher](https://github.com/jovanovski/windowsphonelauncher).
- [SongRec](https://github.com/marin-m/SongRec) by marin-m - the song recogniser Cortana's "name a song" is ported from.
- [Vosk](https://alphacephei.com/vosk/) and [whisper.cpp](https://github.com/ggerganov/whisper.cpp) - on-device dictation.
- [Open-Meteo](https://open-meteo.com/) - weather data.
- Fonts, wallpapers, icons and word lists belong to their owners, most of them Microsoft; see [NOTICE](NOTICE).

## What changed compared to the original

The original launcher by Gorjan Jovanovski ([jovanovski/windowsphonelauncher](https://github.com/jovanovski/windowsphonelauncher), commit `f5a14c9`) is the base. Everything below was added in this fork.

**Start screen and folders**
- Tap-to-cycle tile sizes with a smooth resize animation; mini tiles; tappable folder squares; a Start menu on holding Start.
- Folder tiles: denser 3x3 preview option, "live" on/off so a folder keeps the exact order you set, real tile colours in both the closed and the open folder, and the closed preview now follows the same row order as the open folder.
- Undo band for unpin, hide, remove-from-folder and tile moves.
- Painted tiles keep their colour over the wallpaper; a full-spectrum colour picker for tiles and the accent.
- The News tile swipes to the next story with a full flip; smoother turnstile.

**App list and search**
- Sort by name, date or category; "Add to folder" from an app's menu.
- The launcher's built-in apps carry a "Metro" prefix in the app list.
- App search reaches contacts, messages, settings and files.
- Password / biometric lock for hidden apps.

**Apps**
- New **Photos** app with layouts, pinch-to-zoom grid, favourites, albums and swipe selecting.
- The picture viewer (Photos and Files) swipes between pictures, with pinch and double-tap zoom.
- New **System Info** live tile: CPU, RAM, temperature and storage on the tile itself.
- **Phone** merges favourites, dialer, history and contacts in one panorama: T9 name search, speed dial, missed-call badge, history filters and per-call times.
- **Files** opens faster: the photos page and its picture work are skipped.
- **Messaging** text stays readable on any accent.
- Command strips slide with their pages in Phone, Alarms, Weather, Battery and Files.

**Keyboard**
- Azerbaijani layout and dictionaries, Russian dictionary, Turkic casing rules.
- On-device Whisper dictation (whisper.cpp) alongside Vosk.
- Language flick on the space bar, folded/unfolded sizes with drag resize, clipboard history with pins, smiley key.
- Raised strip (globe, mic, hide), joystick side, letter weight, 30-step undo, a reorderable tools row, a dictionary page, learning from reverted corrections, per-app language memory, and settings backup.
- A fix for "n/b/m" typed right after a space being taken as a second space.

**Shell and settings**
- Settings as WP8.1 pivots with search, a stylised icons page, a permissions page with a first-run prompt, save/load/share of all settings or just a Start style, and an animation speed slider.
- Action Center with toggles, sliders, media controls and drag reorder; a second pull shows every toggle.
- About page for this fork, with credit to the original author and a donate row in settings.
- Screen recorder, navigation bar over other apps, task switcher, voice ask, rotation per screen, wallpaper modes and EXIF-aware backgrounds.
- A full haptics vocabulary (see "Getting around").
- Overlays always clear the navigation bar.

**Speed, size and fixes**
- Parsed SVG icons are cached; the live-tile tick pauses in the background; no package-manager polling on the main thread.
- Release builds are shrunk with R8 (minify + resource shrinking), and unused libraries (ConstraintLayout, Navigation) and about 370 lines of dead code were removed. The release APK went from about 70 MB to about 44 MB, and is now split per processor, so the 64-bit APK most phones need is smaller still.
- Fixed a keyboard crash on Android 10 (window metrics API), a startup crash in settings search, and charge sounds playing on silent.

## Special Permissions
Most of what the launcher does needs nothing special. A few things do, and Android restricts them by default - especially for side-loaded apps:

All of them are listed in one place, Settings → permissions, each with what it is for and what it unlocks. On first launch the launcher offers to ask for the missing ones in one go.


- **Notification access** - the counts and lines on the tiles.
- **All files access** - the Files app.
- **Default phone / messaging app** - Phone's call screen, and Messaging's conversations. Offered as a prompt inside each of them; declining leaves the call history and the read-only side of your texts working, and leaves People a perfectly good address book either way.
- **Default browser** - links opening in Internet Explorer instead of leaving the launcher.

Notification access is the one Android hides behind Restricted Settings on a side-loaded build. Two ways around it:

### Option 1 - Install via ADB
Apps installed with adb install aren't treated as the "untrusted sideload" case, so Restricted Settings doesn't trigger.
Just: `adb install -r app-release.apk`
Then go to Settings → Notification access and you should be able to toggle the service without the "Restricted setting" dialog.

### Option 2 - Allow restricted settings
1. Settings → Apps → See all apps → WindaPhone
2. Tap the ⋮ three-dot menu (top right)
3. Tap "Allow restricted settings", unlock with PIN if asked
4. Now go to Notification access and enable the service.

## Building
Open the project in Android Studio and run it, or `./gradlew assembleDebug` from the command line. `./gradlew assembleRelease` builds the smaller, R8-shrunk APKs, one per processor, in `app/build/outputs/apk/release/` (sign them with your own key). minSdk 29 (Android 10), targetSdk 36, Java 11. Nothing else is needed - there are no keys or services to configure, apart from the GIPHY one above if you want GIFs on the keyboard.

## Notes
1) Claude Code was used to create most of this as a fun side-project of mine. Do **NOT** expect super clean code or great organization, it was never the goal. Feel free to refactor things that need refactoring, and submit a PR if something is bothering you.
2) I claim **NO** copyright over any of the assets used in this project. Most of them belong to Microsoft, and there is no goal to do anything illegal with them. This is just a nostalgia project for all us old Windows fans. The code is GPL-3.0; see [LICENSE](LICENSE), and [NOTICE](NOTICE) for what the fonts, wallpapers, icons and word lists are and who they belong to.
3) This used to be MIT. It went GPL-3.0 when Cortana learned to name a song: the recogniser is a port of [SongRec](https://github.com/marin-m/SongRec), which is GPL, and Shazam's signature format is only written down inside it. That seemed a fair trade for work somebody else did first and published. [NOTICE](NOTICE) explains it in full.
