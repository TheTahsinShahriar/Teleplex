<img src="app/src/main/assets/icon-512.png" width="96" alt="">

# Teleplex

Teleplex is a Telegram app for Android TV. Plex mode turns the movies and series
in your chats into a streaming home. Tele mode shows the whole account, with
chats, photos and files. You choose the mode in Settings.

The app has no ads or analytics. It connects only to Telegram, to GitHub for
updates, and to the sites of any cover images you link.

Teleplex is unofficial and has nothing to do with Telegram or Plex.

## What it does

**Plex mode.** Finds movies and series by file name and caption, in your whole account
or only the chats you choose, and groups seasons, episodes and copies. You can
continue where you stopped, search, sort by latest, name or year, hide titles, or
show only the ones you pick. The next episode can start by itself.

Home has three rows: Today's shows, Continue watching and Latest. Settings, Display can hide any of them. The selected title fills
the top of the screen. OK plays it, and holding OK opens its page with episodes and
downloads. The sidebar starts with Home, Series, Search and Settings; Movies,
Folders and Downloads can be switched on in Settings, under Display.

Card pictures are taken from the videos, because Telegram's own are small. That
downloads a few MB for each new one; Settings, Display turns it off.

Names that differ a little ("Anupama" and "Anupamaa", "Dune Hindi Dubbed" and
"Dune") count as one title. Files older than 15 days are left out unless you
downloaded or started them; turn that off in Settings, under Library.

**Profiles.** Plex mode can have several: kids, parents, movie night. Each has its own sidebar,
Home rows, titles, Today's shows and place in every episode. Add them in Settings, under
Profiles. One of them can open by default, and its shows fill the row on the TV's own home
screen; without a default, Teleplex asks who's watching. A profile can have a PIN,
and a photo, which you add on the phone page under Setup.

**Locking the chats.** Settings, Mode can lock Plex mode with a PIN of its own. Tele mode and the
list of your chats then need it, on the TV and on the phone page, and Tele mode closes when
you leave the app. A profile can also keep Settings behind this PIN. If you forget it, sign out
under Account and sign in again, which resets the app.

**Today's shows.** Pick the series you watch every day and put them in order. They
sit at the top of Home, and one press plays the newest episode, or resumes the one
you left halfway. Shows you've caught up with move to the end. Episodes
stream from Telegram. If you turn on downloading in Settings, the TV keeps the
first show you haven't watched ready, gets the next one shortly before the current
one ends, and deletes each episode once it's watched.

**Player.** Streams from Telegram, a stretch at a time, so a movie can be bigger
than the TV's free space. It resumes where you stopped, skips 10 seconds, and
changes speed (0.5× to 2×), audio track and subtitles. When a video was posted in several
qualities, or Telegram made smaller versions of it, it starts with the best one
and lists the rest under Quality. For a series, Episodes opens a list of all of them,
newest first, including those older than 15 days. Hold OK there to mark one as watched.
It remembers the speed for each show, and the audio and subtitle language you last picked.
The volume is evened out, so quiet videos get louder and sudden loud parts softer.

The sleep timer is on Auto: after three hours without a button press it asks if you're
still watching, and stops when nobody answers. It can also stop after a set time or at the
end of the video, or be off. With your permission (Settings, Playback) it turns the TV off too.

To skip a show's opening, press the Intro button in the player, or use the phone page, where it
starts and where it ends. Every episode then gets a skip button, or skips it by itself.

Today's shows also appear on the TV's own home screen, and Teleplex looks for new episodes
every two hours. On Google TV the row is called Teleplex and starts near the bottom. The older
Android TV home screen calls it Today's shows, and has them under Play Next too. (Google TV's
Continue watching row is only for apps that Google has certified.)

**Downloads.** Nothing downloads by itself unless you turn that on. You can keep a movie, an episode or a whole season on the TV to watch
without a connection. Downloads run while the app is alive and carry on the next
time you open it.

**Phone and laptop page.** Scan the code on the TV once, and a browser on the
same Wi-Fi can control the app, type on the TV, seek and change speed. You also
use the page to pick chats and titles, fix names, and add covers from a link or a file. Covers are
resized and stored on the TV.

**Tele mode.** Shows your folders and chats with their full history, plus photos, audio,
files and links. Settings, Chats changes the message size, bubble width, corners, spacing and
color, and the order of your folders. You can send text. It can't place calls, send media, or open secret
chats.

**Backup.** On the phone page, under Setup, Backup, you can save everything to one file and restore it on this TV or
another: settings, profiles, watch history, covers, downloads and the Telegram sign-in. The file is locked with a
password you choose.

## Install

Get the APK from the Releases page and install it on the TV. The first start asks
for your own Telegram API ID and hash. You enter them on your phone, tablet or
laptop, and the page walks you through getting them (free, about two minutes).

Android 6 or newer on ARM.

### Updates

The app checks its GitHub releases when it opens and every six hours, and downloads
a new version while nothing is playing. The first time, Android asks you to let Teleplex
install apps. On Android 12 and newer, later versions install by themselves after you
leave the app; older versions ask each time. Settings, Updates and about turns this off
or checks right away. Version 1.0.0 can't update itself, so install the next one by hand.

### Remote

| Where | Buttons |
|---|---|
| Everywhere | OK opens, Back goes up one level |
| Movies and series | OK plays, hold OK for episodes, downloads and more |
| Episodes | Hold OK to download one, or to remove it |
| Player | OK pauses, Left/Right skip 10 s (hold to go faster), Up/Down show the controls, Back hides them |
| Photos | Left/Right change photo, OK hides the caption, Down opens details |

On the phone page the remote is a touchpad: swipe to move, keep your finger down after a swipe
to keep moving, tap for OK, and hold for a long OK. It vibrates on Android phones; iPhones don't
let web pages do that. The button above it switches to arrow buttons. On a laptop, the arrow keys,
Enter, Esc, Space, + and - work too. The power button needs the same permission as the sleep
timer, and can only turn the TV off.

### Privacy

Your API keys, library, covers and downloads stay on the TV; signing out deletes
all of that except the keys. The phone page is served by the TV over plain HTTP
while the app is open, so use it on Wi-Fi you trust. Only devices that have entered
the code from the TV can use it, and Settings, Library can disconnect them all.

## Build

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To skip the key setup in debug builds, put your keys in
`~/.gradle/gradle.properties` (never in this repository). Release builds always
ignore them:

```properties
TELEGRAM_API_ID=12345
TELEGRAM_API_HASH=0123456789abcdef
```

To look at the screens without an account (debug builds only):

```bash
adb shell am start -n dev.teleplex.app/.MainActivity --ez preview true --ez streaming true
```

Use `--ez setup true` for the first-run screen, or `--es section media` without
`streaming` for Tele mode.

### TDLib

The TDLib files in this repository come from the **Build TDLib** workflow, which
compiles Telegram's source at a fixed commit with TDLib's own Android scripts and
OpenSSL 3.5. It prints a SHA-256 checksum for each file. To update TDLib, change the
commit in `.github/workflows/tdlib.yml`, then copy `libs` from the results into
`app/libs` and `java` into `app/src/main/java`.

## Releases

In the Actions tab, run **Release** with a version such as `1.2.0`, or push the
tag `v1.2.0`. The workflow tests, builds the signed APK, and publishes a release
with the tag, your notes and a checksum. TVs show the notes with the update.

The workflow needs a signing key, which you set up once. Make one (it asks for a
password), then store it in the repository's secrets:

```bash
keytool -genkeypair -keystore teleplex.jks -alias teleplex -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Teleplex"
base64 -w0 teleplex.jks | gh secret set KEYSTORE_BASE64
gh secret set KEYSTORE_PASSWORD
```

Keep `teleplex.jks` and its password somewhere safe and out of the repository.
Without them, updates can't install over earlier versions.

## Code

- `app/src/main/java/dev/teleplex/app/telegram`: TDLib client, chat and file stores, view models
- `app/src/main/java/dev/teleplex/app/library`: title detection, scanning, covers, downloads
- `app/src/main/java/dev/teleplex/app/hub`: web server and API behind the phone page
- `app/src/main/assets/hub.html`: the phone page
- `app/src/main/java/dev/teleplex/app/player`: player and the data source that reads files while they download
- `app/src/main/java/dev/teleplex/app/ui`: Compose for TV screens
- `app/src/main/java/org/drinkless/tdlib`, `app/libs`: TDLib 1.8.46, its Java binding and native libraries
- `tools/build_fonts.py`: builds the app font from its three sources

## License

GPL v3, see [LICENSE](LICENSE). TDLib is under the Boost Software License 1.0 and
OpenSSL under the Apache License 2.0. The font combines Google Sans Flex, Hind
Siliguri and Noto Serif Bengali, all under the SIL Open Font License. Their licenses
are in [docs/licenses](docs/licenses).

