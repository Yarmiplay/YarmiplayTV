# YarmiplayTV user manual

YarmiplayTV plays videos in sync with friends, wherever they are. It's a Syncplay client with the mpv player
built in, for Google TV and Android TV, Android phones and tablets, and Windows, macOS and Linux. Videos come
from your Jellyfin or Plex servers or from files on your device, and everyone in the room plays, pauses and
seeks together, also with friends who use the desktop Syncplay client.

## Getting started

YarmiplayTV is free. Get it for your device from the [download page](../).

### Google TV and Android TV

1. Install **Downloader** from the Play Store on the TV (or join the [Google Play test](../test/)).
2. Open Downloader and enter `tv.yarmiplay.com/a`. It downloads the YarmiplayTV APK.
3. Allow Downloader to install apps when Android asks, then install YarmiplayTV.

Everything works with the remote: the arrows move, OK selects, Back goes back.

![YarmiplayTV on Google TV](screenshots/tv/01-home_full.png)

### Android phones and tablets

Install it from Google Play, or download the APK from the [download page](../) and open it. The first time,
Android asks you to allow installing apps from your browser.

![YarmiplayTV on a phone](screenshots/phone/01-home_full.png)

### Windows, macOS and Linux

- **Windows:** the Microsoft Store, the installer (`.msi`), `winget install Yarmiplay.YarmiplayTV`, or the
  portable zip (unzip it anywhere and run `YarmiplayTV.exe`; it keeps its settings next to it). Browsers and
  SmartScreen may warn about the `.msi` and the zip because they aren't code signed; choose **Keep** and
  **Run anyway**.
- **macOS:** the disk image (`.dmg`), for Macs with Apple Silicon. It needs mpv from Homebrew: run `brew install mpv` first. The first time,
  right-click YarmiplayTV and choose **Open**.
- **Linux:** the AppImage for Steam Deck / SteamOS and other 64-bit PCs (`chmod +x YarmiplayTV.AppImage`,
  then run it; no `.deb` or writable system folder is needed), the `.deb` for Ubuntu and Debian
  (`sudo apt install ./yarmiplaytv_*.deb`), or Flathub, the Snap Store or the AUR where listed on the
  download page. A standard gamepad or the Deck controller moves focus, confirms, goes back and
  controls playback. If no controller is connected, the app still starts and keyboard and mouse work
  as usual.

![The desktop app playing in a room](../screenshots/2-player-in-room.png)

### In a web browser

Open [tv.yarmiplay.com/watch](../watch/) in Chrome, Edge, Firefox or Safari: nothing to install. The browser
version joins rooms on a YarmiplayServerTV 1.8 or later that has HTTPS set up (its DuckDNS certificate); the host's
**Watch in a browser** link opens the join screen with the server and room filled in. Rooms on `syncplay.pl` and
other Syncplay servers need the app, because browsers can't connect to them.

At home, some routers can't reach their own public address from inside, which the apps work around and a browser
can't. On the computer running YarmiplayServerTV, type `localhost` as the server and allow the browser to reach
apps on this device when it asks. For the other devices at home, the host sets a **LAN name for browsers** in
YarmiplayServerTV's Network settings (a second DuckDNS name) and shares the Watch in a browser link again; publishing
IPv6 there helps too, where the internet connection has it.

It plays files from your device (open one, drop one on the page, or add media folders in Settings > Media) with its
own player: MKV, MP4, AVI, TS and WebM, styled subtitles, and DTS or AC-3 sound. Video is decoded by your graphics
card where the browser can; HEVC needs a browser and computer that support it. Chrome and Edge remember media folders
between visits; other browsers ask for the folder again. The shared playlist, chat, ready, managed rooms, saved and
recent rooms and the themes work as in the app.

Jellyfin and Plex servers are added under **Media servers** (Quick Connect, a password, or a plex.tv/link code) and
play in its player; your own Jellyfin has to be reachable over HTTPS. When the room's host shares their Jellyfin
through YarmiplayServerTV, it's added by itself, through the server, as in the app. The room's entries are looked up on them in the
app's order, then fetched from another viewer through the server's file relay, which asks the host to approve the
browser as a device the first time. The seek bar marks the file's chapters, and the time under the pointer names the chapter, the same as in the app. Openings and endings are skipped as in the app (the file's chapters, the media
server's markers, AniSkip, or listening), and MyAnimeList can stay up to date as you watch, if you choose: MyAnimeList
doesn't accept requests from web pages, so on the MyAnimeList screen (Home or Settings > Anime lists) you pick a YarmiplayServerTV to pass your
MyAnimeList requests on (the room's or a saved room's), confirm that it may, and sign in. Only that server sees
your MyAnimeList sign-in and list; you can change it there. Not in the browser: finding servers on your network, Play next episode from
your MyAnimeList list, and the hardware-decoding switch.

## The home screen

Home has a card for each way to watch:

- **Join a Syncplay room** (or the room you're in, with how many are watching and ready).
- **Now playing**, while something plays.
- **Media servers**: your Jellyfin and Plex servers in one place, to add one or sign out of it.
- **Network shares**: play videos from a computer, NAS or router over SMB or FTP.
- **Files on this device** (phones, tablets and desktop): open a video or add media folders.
- **Anime lists**: MyAnimeList and AniList side by side, to sign in to either or open its list.

Below them are your libraries, "Continue watching" for each server, and recently added videos. On a phone or
tablet the bar is Home, Library, Room and Settings; on a computer those sit in the side list (Playlist and Chat join it while you're in a room, unless Merge Room sidebar is on). While something
is playing, a bar above the tabs (along the bottom of the page on a computer) shows the title and a play and
pause button. Tap it to open the player. On a computer, Player starts in the side list, with Search above Exit. Settings > Appearance > Show Player tab turns that Player entry off or back on.

## Joining a Syncplay room

Everyone who watches together joins the same **room** on the same **server**. Open **Join a Syncplay room**
and fill in:

- **Server** and **Port**: the public servers are `syncplay.pl` on ports 8995 to 8999; tap one of the public
  server buttons to fill them in. Your friends' Syncplay shows the server they use.
- **TLS** encrypts the connection when the server supports it. Leave it on. If the server doesn't set it up,
  the app asks before connecting without encryption; **Never ask** (or Settings > Syncing > Connect without
  encryption when a Syncplay server doesn't offer it) stops the question.
- **Your name**, as the others will see it.
- **Room**: any name. Anyone who knows it can join it on that server, so pick one that's hard to guess, or use
  a server of your own with a password (**More options > Server password**).

Then choose **Join room**. The first time, the app shows the community rules: agree to them to join. The rules
are also at [tv.yarmiplay.com/terms](../terms/).

### Recent and saved rooms

Every room you join is listed under **Recent rooms** on the join screen, with its server and your name. Tap
one (or **Rejoin**) to join it again without typing anything. On TV, each saved or recent room chip shows the
room name and the server, so the same room name on two servers stays easy to tell apart.

Rooms you come back to often can be **saved**: tap the star next to a room, give it a name if you like (for
example "Anime night"), and it moves to **Saved rooms** at the top. Saved rooms stay until you remove them;
recent rooms keep the last 15. The **⋮** menu renames a saved room, removes it from the saved ones or forgets
it. **Save this room** on the join form saves a room you type in as soon as you're in it. While you're in a
room, the star next to its name saves it too.

When you're disconnected, the home screen's room card offers to rejoin the last room.

### Found on your network

If someone on your Wi-Fi or Ethernet hosts a room with YarmiplayServerTV, the join screen lists it under
**Found on your network**: pick it to fill in the server. The app only looks on Wi-Fi or Ethernet, never on
mobile data. Ordinary Syncplay servers aren't found this way; type them in.

### In the room

Until you're in a room, Room is the join form. Playlist and Chat stay hidden until then.

On a phone or tablet, once you're in a room, Room has three tabs and opens on **Playlist**:

- **Playlist**: everyone in the room sees and edits the same list.
- **Chat**: messages from the others, and yours. **Hide chat** hides it; tap a name to block it (until you
  leave the room). Timestamps in messages (`M:SS`, `MM:SS`, `H:MM:SS`, or `@MM:SS`) are clickable to seek the
  room to that moment (on TV, D-pad **Jump to** buttons appear under the message), and the timestamp button next
  to the message field inserts your current playback position. New messages stay in the chat; turn on
  **Settings > Syncing > Chat on the video** to have them pop up over the video as they arrive too.
- **Room**: who's in the room, who's ready, what each one is playing, and warnings when someone's copy of the
  file differs from yours (a different size or name; playback still syncs). Also **Switching rooms**, managed
  rooms, **Edit connection** and **Disconnect**.

On a computer the side list shows **Playlist**, **Chat** and **Room** as separate items while you're in a room.
**Settings > Appearance > Merge Room sidebar** folds those three back into one Room item; that combined view
puts the playlist, the chat and the room side by side. Leaving the room hides Playlist and Chat again and
returns you to Room.

On TV the Room screen still lists users, the playlist and chat as its own tabs.

**Skip openings and endings**: in the room panel. On a YarmiplayServerTV server it's the room's setting, the
same for everyone, and says who changed it last; in a managed room only operators can change it. On other
servers it's your choice on this device, and when you skip, the room jumps with you. A saved room you had it on
in turns it on again when you join it.

**Ready**: everyone marks themselves ready before the video starts. By default you're ready when a playlist
entry has loaded; Settings > Syncing changes when you're ready and what happens when you unpause.

### Syncplay-style windows (computers)

If you're used to Syncplay, pick **Syncplay style** or **Playlist column** in **Settings > Appearance > Window
layout** (**One window** is the default). The app then works like Syncplay with mpv, in its own colours:

- It starts on a **Join a room** screen: the server address (`syncplay.pl:8999`, or pick one from its list), a
  server password if there is one, your name and the room, plus **Auto-join** (join that room as soon as the app
  starts, skipping this screen) and a video to play once you've joined. **Show more settings** puts the settings
  categories beside it; **Enable shared playlists** is at the bottom.
- In a room, the window shows the chat, who's playing what (each person's ready state, file size, length and file
  name; right-click someone to block them, mute their voice or, as an operator, mark them ready), the shared
  playlist, switching rooms, and **I'm ready to watch!**. **Syncplay style** has the chat on the left and the
  people above the playlist on the right. **Playlist column** has the people above the chat on the left and the
  playlist down the whole right side; **View > Playlist column** switches between the two. Drag the gaps between
  panels to resize them (double-click a gap to put it back); the sizes are kept for each layout. Dropping videos
  on this window adds them to the playlist.
- The join screen's room list keeps your saved and recent rooms: the star saves or renames one, the cross forgets
  it. **Create managed room** is beside **Join room**.
- The player opens in a window of its own, without the room, chat and playlist buttons (they're in the room
  window). Dropping a video on it plays it. Closing it pauses and hides it; **Playback > Show the player window**
  (or playing anything) brings it back.
- The menus along the top open files, the library and search, control playback, turn skipping openings and
  endings on or off, open **Room details, voice and managed rooms** (voice volumes, operator passwords, creating a
  managed room) and the settings. **View > Enable shared playlists** (on by default) is the shared-playlist switch
  in the Classic themes, and **View > Switch to the regular view** goes back to the usual layout. The
  library, search and settings open inside the room window, with a way back to the room.
- Minimizing the player window while a video plays opens picture-in-picture, as in the regular view.
- Ready and Join / Leave voice stay on this room window. Settings > Appearance can also put them on the player.

## The shared playlist

Add videos from your library, your files or a link. Each entry shows its whole file name, on as many lines as it
takes. When someone selects an entry, every viewer's app finds that file by its name, in this order:

1. Your media folders.
2. A media server with exactly that file name (Settings > Preferred server decides when several have it).
3. A looser match: punctuation and case ignored, then a title search.

While one entry plays, the next one is already looked up, so moving on starts at once. **Queue next episode**
and **Queue rest of season** (available from any episode's action sheet or the shared playlist panel while
watching an episode; on a computer the playlist's **Next episode** and **Rest of season** buttons) append either
the next unqueued episode or all remaining episodes of that season in a single undoable edit. They work for an
episode from a Jellyfin or Plex server, your media folders, or the room server's own libraries; for the last, the
server adds the episodes, as **Add to room playlist** does there. Under **Settings > Media**, **Pre-download playlist**
(on by default for Wi-Fi / Ethernet, off by default for mobile data) quietly downloads upcoming playlist entries
in the background into a temporary cache while always pausing whenever the currently playing video is loading,
seeking, buffering, or downloading. The player's previous
and next buttons move the whole room to the neighbouring entry. If the file isn't anywhere you have it, the
player says so and lets you pick a file by hand.

Each room's playlist is remembered and put back when you rejoin a room whose playlist is empty (Settings >
Remember room playlists).

## Media servers and files

### Jellyfin

Choose **Media servers** on the home screen, then **Add Jellyfin server**. Servers on your network are listed; otherwise type the address (for
example `http://192.168.1.10:8096`). Sign in with **Quick Connect** (enter the code in another Jellyfin app
under your profile > Quick Connect) or with your user name and password.

If an address you gave as `https://` only answers over plain HTTP, the app asks before using HTTP, since your
password and sign-in would travel unencrypted. If a server's certificate can't be verified when a video starts,
the app asks before playing it anyway. Each answer holds until you close the app.

### Plex

Choose **Media servers**, then **Add Plex server**, and go to `plex.tv/link` on your phone or computer and enter the code shown. Pick the server
to use. You can add several Jellyfin and Plex servers; their libraries show side by side and searches cover
all of them. **Media servers** (on Home, and in Settings) adds or signs out of each one.

While you watch, the app tells your servers how far you got and marks a video watched at 90%. It never jumps
to a server's saved position, because the room decides where everyone is. Settings > Report progress to your
media servers turns this off.

### Files on this device

On phones, tablets and computers you can open a single video, use **Open with** from a file manager, or add
**media folders**. Videos in media folders are found automatically when a room plays them, like the desktop
Syncplay client's media directories. On a computer you can also drop files on the window.

### Network shares

**Network shares** (on Home, and in Settings > Media) plays videos straight from a shared folder on a computer,
NAS or router, on every device including TV. Choose **Add a network share**, pick **SMB** (Windows file sharing,
which most NAS boxes offer) or **FTP**, and enter the server's address, the share name for SMB, and a username
and password (leave them empty for a guest or anonymous sign-in). **Test connection** checks it before you save.
Open a share to browse its folders; a video plays on its own, or for the room when you're in one, and subtitle
files beside it are loaded with it. The password stays in the app's settings on that device.

## The player

Tap or move the mouse to show the controls: play and pause, back and forward (double-tap the left or right side
of the video on a phone), the previous and next playlist entry, the seek bar and the volume. The buttons at the
bottom open the shared playlist, the room, the chat, audio tracks, subtitles and MyAnimeList (on a TV, the
**Menus** button opens them). Dragging along the
seek bar, or holding the mouse over it, shows the time there and a picture of that moment. When the file has chapters, each one is marked on the bar on a computer, a phone, a tablet and a TV. Holding the mouse over the bar, or dragging it, names that chapter; on a TV the name sits with the time while the controls are open, including after a skip along the bar. A file without chapters has no marks. The picture is a frame
from the video, including one Jellyfin or Plex stored for the seek bar, or the keyframe at that time when the
server has none. A poster is never used.

**Phones held upright:** the video sits at the top with nothing over it, taller for a portrait video, up to half
the screen. Back, picture-in-picture and full screen are on the title card under it, and the other controls are in
the cards below. Full screen fills the upright screen with a portrait video, with the controls on the video as in
landscape; **Back** or the button leaves it again. Any other video turns the phone to landscape instead.

**Openings and endings:** the app finds where an episode's opening and ending are, for each from the first that
knows: the file's own chapters (named "Opening", "OP", "Ending", "Credits" and the like), your Jellyfin or Plex
server's markers (Jellyfin 10.10's media segments, from a plugin such as Intro Skipper; Plex's intro and credits
markers), AniSkip's times for the anime episode MyAnimeList says it is (no MyAnimeList account needed), or, when
none of those knows, by listening: the app compares the sound of the start and end of the episode with the episodes
before and after it in the same season, and the song they share is the opening or the ending. The first episode
of a season takes a little while (often until after its opening); what's learned is kept, so the next ones are
ready at once. Episodes from Jellyfin or Plex are only listened to on Wi-Fi or Ethernet, as it downloads part of
each; **Also listen on mobile data** in Settings > Playback allows it there too, and **Find openings and endings
by listening** turns listening off. The seek bar marks them in amber. As one starts, a **Skip opening**
or **Skip ending** button shows for 3 seconds: tap or click it, press **Y** on a computer, or **OK** on a TV
remote. In a room the whole room jumps, as when anyone seeks. To skip them by themselves instead, turn on **Skip
openings and endings** in the room (see [In the room](#in-the-room)), or, watching alone, in Settings > Playback.
Settings > Playback can also stop showing the button.

- **Audio and subtitles:** pick a track in the player. Subtitle files beside a video (`.srt`, `.ass`, `.ssa`, `.vtt`,
  the same name or that name plus language and flag tags, like `Episode.en.ass` or `Episode.eng.forced.srt`) are
  loaded too, including files beside an FTP or SMB video and files beside a video opened from a folder on the
  device, and so are the sidecar files Jellyfin and Plex already know. **Settings > Playback** has **Override
  ASS/SSA styles** (ASS override) on a phone, a TV, and a computer. Off keeps the file's own position and style. **Open subtitle file** in the subtitles menu picks one on a computer, a phone, or
  in the browser. On a computer you can also drop a subtitle onto the window: it attaches to the video that's
  playing, or to a video dropped with it, and it is not added to the shared playlist. A file you open or drop is
  selected. One found automatically is selected only when nothing else is, preferring the languages in
  Settings > Playback. Each device loads its own file; it is not sent to the room. The subtitles menu also makes
  the text smaller or larger (remembered), shifts its timing, and can show a second subtitle. Turn on **Online
  subtitles search** in **Settings > Playback** (off by default, with a preferred language setting defaulting to
  English) to show **Search online subtitles…** in the Subtitles menu (OpenSubtitles.com and Subdl) and attach
  matching subtitles directly. The video menu has
  speed, aspect, picture adjustments, chapters, and **Reset**, which puts those adjustments back. Settings >
  Playback sets the languages chosen automatically. A TV gets the automatic loads and online subtitle search, without a local file picker.
- **Screenshots:** the camera button in the player's bottom bar saves the current frame, subtitles included, to
  Pictures/YarmiplayTV (or a folder you pick in Settings > Media). On a computer **s** or **F5** does the same, and
  **S** or **F6** saves the frame without the subtitles. On a phone or TV the picture always includes the subtitles.
  Screenshots are PNG files, exactly the picture; Settings > Media > **Screenshot format** switches to smaller JPEGs.
- **Hardware decoding** is on by default; turn it off in Settings > Playback if a video doesn't play right.
- **Renderer** (Windows): Direct3D stutters the mouse while a focused window is moved when G-SYNC is on.
  **OpenGL** does not, and it is the default. **Direct3D** is the other choice. The choice applies to every
  window after a restart; **Restart now** does that when this install can start itself again.

### The remote on a TV

- **OK** or **↓**: show the controls; **↓** past their buttons or **Back** hides them again.
- **←** / **→**: back or forward, while the controls are hidden
- **↑**, or the **Menus** button in the controls: open the menu you used last (the room the first time). Its tabs
  at the top switch to the shared playlist, the room, the chat, audio, subtitles, video or MyAnimeList as you move along
  them, and **OK** on a tab goes into that menu. **Back** or **Menu** closes it, straight back to the video.
- **Play/pause**, **fast-forward**, **rewind**, **next** and **previous** keys work at any time; the captions key
  switches subtitles.

### Keys on a computer

These match mpv. A keyboard on a phone uses the same keys; on a TV the arrows, OK, and Menu stay the remote's controls.

- **Space**, **p**, or **K**: play or pause
- **←** / **→**: back or forward 5 seconds; **Shift** makes that 1 second, exactly
- **↑** / **↓**: forward or back 1 minute; **Shift** makes that 5 seconds, exactly
- **Page Up** / **Page Down**: next or previous chapter, or the next or previous playlist entry when the file has no further chapter. **Page Down** returns to the start of the current chapter once you are more than 5 seconds into it
- **Home**: the start. **Shift+Page Up** / **Shift+Page Down**: 10 minutes
- **9** / **0** or the scroll wheel: volume, 2% a step; **M**: mute
- **Enter**, **>**, **N**, or media next: next playlist entry. **<**, **Shift+N**, or media previous: the previous one
- **f** or **F11**: full screen; **Esc**: leave full screen or go back
- **s** or **F5**: screenshot; **S** or **F6**: screenshot without the subtitles
- **Y**: skip the opening or ending while its Skip button shows
- **G**: larger subtitles. **Shift+F**: smaller. **z** / **Z**: subtitle timing, 100 ms a step
- **[** / **]**: slower or faster, while watching alone. **Backspace** returns to normal speed
- **l**: set or clear an A-B loop, while watching alone. **L**: loop the file
- **Ctrl+Backspace**: reset speed, subtitles, audio delay, zoom, and picture adjustments
- **H**: hide or show the controls
- **F12**: picture-in-picture
- **C**: open the chat
- **P** or **o**: show the playback time

The video, audio, and subtitle menus have the same adjustments, for a remote or a touch screen.

On a computer, the player's playlist, room and chat buttons open a side panel. In its playlist you can add
videos, folders or links, drag to reorder, select several with Ctrl or Shift, remove with Delete and undo with
Ctrl+Z.

**Sort A to Z** (on every device, in the shared playlist) puts the playlist in alphabetical order for everyone in
the room, with numbers in number order (episode 2 before episode 10). The room stays on the entry it's playing,
and **Undo** puts the old order back.

### Picture-in-picture

- **Android phones, tablets and TVs:** leaving the app while a video plays keeps it playing, in sync, in a small
  window over other apps (Settings > Playback can turn this off). The picture-in-picture button does it too.
- **Computers:** **F12**, or minimizing the app while a video plays (Settings >
  Picture-in-picture when minimized) moves the video to a small window that stays on top while you use the rest
  of the app. The picture-in-picture button is off until Settings > Playback > **Show picture-in-picture button**.
  Hover over it for play, pause, seeking, the volume, the way back and close. Drag it to move it,
  drag its corner to resize it, and double-click it or press **Esc** to go back.

## Managed rooms

In a managed room only its **operators** play, pause, seek or change the playlist; everyone else follows them.
Managed rooms work on the official Syncplay servers and on YarmiplayServerTV.

- **Create managed room** (on the join screen, or in the room while connected) makes one from the room name and
  makes you its operator. You get its full name (such as `+movie night:D6A85289CDB5`) and an **operator
  password**, each with a copy button.
- Share the full name with everyone who should join, and the password only with those who should be operators
  too. They type the password on the join screen or under **Operator password** in the room.
- Operators can mark others ready or not ready. Passwords are remembered, so you're an operator again whenever
  you rejoin.

## MyAnimeList and AniList

YarmiplayTV can keep your **MyAnimeList** and/or **AniList** lists up to date as you watch (they work
independently, so you can use either or both at the same time). AniList connects directly to
`graphql.anilist.co` on every platform (including the web app, without routing your account through a Syncplay
server) and also supplies AniSkip IDs when MyAnimeList is not signed in.

### Signing in

Choose **Anime lists** on the home screen (or in Settings), then **MyAnimeList** (or **AniList**). You sign in on MyAnimeList's own page: in your browser on
computers, or in a page inside the app on phones, tablets and TV (on a TV, the arrows move a pointer over the page
and OK clicks where it is, which brings up the keyboard in a text field). YarmiplayTV never sees your password. Once
you're signed in, the same entry opens the **MyAnimeList screen**: your account, what's playing, your list
(watching, plan to watch, completed), the shows you matched by hand, the shows you don't track, and updates
waiting to be sent.

**Find a show** searches MyAnimeList for any show, in your library or not. Each one found says where it is on your
list: add it (as watching, plan to watch, and so on), or change its status, score and episodes watched, or take it
off your list (**⋮** > **Remove from your list**; on TV, **Remove from list**). The same search is in the player's
MyAnimeList panel, under the episode you're watching.

When your media servers or media folders have the next episode of a show on your list, its entry has **Play**
(for everyone, in a room) and **Add to playlist** for it. **Episodes** lists every episode of the show you have,
watched ones too, to play or add any of them. The app finds them by the show's titles and counts an episode only
when MyAnimeList matching is sure it's that entry's.

### Automatic updates

When you've watched 90% of an episode, the app updates your list: the episodes you've watched (never fewer than
before), **Watching** when you start a show, **Completed** with the date at the last episode, and **Rewatching**
when you watch a completed show again. A short note in the corner shows what changed for two seconds, with
**Undo** (also in the player's MyAnimeList panel until the next update). If you prefer, **Ask before each update**
on the MyAnimeList screen asks first every time, and **Update my list as I watch** turns it off.

### Seasons, parts and episode numbers

MyAnimeList has a separate entry for each season, and sometimes for each part of a season. Your library may
number episodes per season or from the start of the show. The app works this out by itself, by following the
show's seasons on MyAnimeList in order (each entry's prequel and sequel):

- **Season and episode:** season 2 episode 5 is the second season's entry, episode 5.
- **Episodes counted from the start:** episode 27 of a show whose first two seasons have 12 episodes each is
  season 3, episode 3.
- **Seasons in parts:** when MyAnimeList splits a season into parts (Attack on Titan's "Season 3" and
  "Season 3 Part 2"), the parts count as one season, so season 3 episode 15 is "Season 3 Part 2" episode 3.
- Movies, OVAs, specials and recaps don't count.

Only when it can't tell does the app ask **Which MyAnimeList entry is this?**: pick the entry and which of its
episodes this is. Your choice is remembered for the show, so the next episodes go by themselves. **Wrong
entry?** in the player's MyAnimeList panel fixes a match, and **Don't track this show** stops tracking it.

### In the player

The player's MyAnimeList button shows the entry for the episode you're watching: its episode, your status and
score. Change the episodes watched, the status or the score there, mark the episode watched, or undo the last
update. Under it, **Find a show** searches MyAnimeList for any other show to add or change. Shows in your library
have the same options under **MyAnimeList…**.

Everything YarmiplayTV keeps for MyAnimeList stays on your device, and **Sign out** deletes it all. See the
[privacy policy](../privacy/).

## YarmiplayServerTV

A room hosted with [YarmiplayServerTV](https://servertv.yarmiplay.com/) offers more than a plain Syncplay
server. On other servers YarmiplayTV works as a normal Syncplay client.

- **Device access:** the host approves each device once (compare the code both screens show); after that it
  joins without the server password. Settings > Device name sets the name the host sees.
- **File relay:** when only someone else in the room has the playlist's file, you can watch it streamed from
  their copy through the server, or downloaded first when your connection is slow. The next entry's start is
  fetched ahead so it begins at once. Relayed files are kept for at most a day and deleted when you leave the
  room. Settings > Share my files with the room stops your device from offering its files.
- **Shared Jellyfin:** a Jellyfin server the host shares is added for you as "name (via server)". Shared on the
  Syncplay port, it's reached the way your Syncplay connection is, so it works at home too.
- **At home:** a server with a certificate (for example `myname.duckdns.org`) works with TLS at home even when
  your router can't reach its own address from inside; the room shows "Connected at home via …".

## Updates

**Settings > Updates > Check for updates** looks for a new version on every device, and installs it the way
your copy was installed:

- **Google Play:** updates through Google Play, from the app. **Open Google Play** shows the app's page in the
  Play Store, on a TV too.
- **The APK from the download page** (phones, tablets, TVs): downloads the new APK, showing how far along it
  is, then hands it to Android (that step has its own progress) and asks to confirm. The first time, allow
  YarmiplayTV to install apps when Android asks.
- **Windows installer:** downloads the new version, showing how far along it is, then installs it with a
  progress bar and restarts the app. With **Automatic updates** on, it updates before the app opens, with a
  small window you can skip.
- **Windows portable zip, macOS and the Linux `.deb`:** download the new version and replace this one, then
  restart (Linux asks for your password).
- **Linux AppImage:** downloads the new AppImage and replaces the file you launched, then restarts.
- If an update doesn't finish, the home screen says which step failed and the error from that step (a copy
  button copies the details). When the installer closes the app first, the same message is there the next time
  it opens.
- **Microsoft Store:** asks the Store, so a new version shows once it is out there, which can be later than on
  this site. **Update** opens the app's Store page.
- **Flatpak, Snap and the AUR:** shows the command that updates it, to copy, and opens your software center.

The home screen also says when there's a new version: the app looks when it starts and every few hours while it
runs (a Google Play or Microsoft Store copy asks its store; on a TV, its notice opens the app's Play Store page). Turn off **Check for updates when the app starts** in the same section
to only check when you ask. After an
update, the home screen shows once what's new for that device; **Settings > About > What's new** has it any time, and the
[patch notes](../changelog/) page has every version's.

## Settings

Settings are grouped in categories: on a phone, a list where each opens its own page (Back returns to the list); on
a computer, a wide tablet or a TV, the categories are on the left and the chosen one's settings beside them:

- **Media:** media servers, media folders, network shares, the preferred server, reporting progress, shared servers, sharing
  your files with the room, and where saved files and screenshots go (and whether screenshots are PNG or JPEG).
- **MyAnimeList:** opens the MyAnimeList screen.
- **Syncing:** when you unpause, catching up and slowing down, when you're ready, remembering playlists, the
  chat and whether new messages show over the video, and your device's name.
- **Playback:** hardware decoding, the renderer on Windows, picture-in-picture when leaving or minimizing,
  skipping openings and endings when watching alone, the Skip button and finding them by listening, the seek
  step and the audio and subtitle languages.
- **Appearance:** **Themes** opens its own page. The theme: **Dark** (night blue, the app's own look), **Noire** (dark purple),
  **Monochrome** (true black and white, darkest on OLED screens), **Light**, **Ember** (warm black and copper),
  **Snow** (dark slate and pale ice), **Grass** (leaf green), **Sky** (bright blue), **Classic (Syncplay-style)**
  and **Classic Dark (Syncplay-style)** (computers only: the Syncplay desktop client's windows, colours and controls,
  in its light look or its dark look; YarmiplayTV is not Syncplay; phones and TVs do not offer either), or **Match the system**
  (light or dark as your device is set, changing with it). Everything takes the new colours at once, the player's panels and
  sheets included; what's written straight on the video (its title, the times, hints) stays white on see-through
  black, so it reads on a bright picture too. Classic Dark uses a dark title bar on every desktop window.
  On Windows the window's title bar follows; on a Mac it does after restarting the app.
  **Advanced mode** starts off: rewind, forward, screenshot, download, picture-in-picture and the names under icons stay
  hidden. Turning it on shows those extras together; turning it off hides them again. Each extra also has its
  own switch, and changing one leaves the others as they are. **Previous and next buttons** start on for
  Android TV, phones and tablets, and off on a computer, and stay independent of Advanced mode.
  **Show seek buttons**, **Show screenshot button**, **Show download button** and **Show picture-in-picture button** (where the device
  supports it) start off. The download button saves a copy of a file playing through the room's file relay.
  On a computer, **Show Hide (H) button** starts off; the keyboard still seeks, skips,
  takes screenshots, hides the controls and opens picture-in-picture. **Labels under icons** starts off.
  **Show room status**, **Clock and status background** and **Show playback details** start off.
  **Compact playlist** (on to start with) puts each shared playlist entry on one short line,
  so more fit; off shows the whole name, and the thumbnail on a computer. On a computer, **Window layout**
  is here too (see Syncplay-style windows). Syncplay style keeps Ready and Voice on the room window;
  **Show Ready on the player** and **Show Voice on the player** start off.
- **Updates:** checking for and installing new versions.
- **About:** the version, what's new, this manual, the website, privacy, the community rules, the source code,
  reporting a problem, and open-source licenses. On a TV, these links show a QR code to open on your phone.
  **Report a problem** opens a new issue on GitHub (you need a GitHub account) with the app's version, your device
  and the last playback error filled in; server and file names are left out, and nothing is sent until you post it.

## Troubleshooting

### A video doesn't open

**Try again** on the message opens it once more, which is enough after a dropped connection or a server that was
still starting. In a room, the app also looks the file up on your servers again.

### The mouse lags when the window is focused (Windows)

G-SYNC does this while the window is focused, including over empty space, on the player, home and classic view.
It stops when the window is in the background or G-SYNC is turned off. **Settings > Playback > Renderer**
switches the window's graphics. **OpenGL** is the default and does not stutter. **Direct3D** is the other
choice. Restart to apply it. A `SKIKO_RENDER_API` environment variable, if one is set, overrides this setting.

### I can't connect to the server

- Check the server name and port with your friends. The public servers are `syncplay.pl`, ports 8995 to 8999.
- A server with a password needs it under **More options**.
- The join screen says why it can't connect, and keeps trying while it reconnects. **Cancel** stops it.

### "The server's TLS certificate isn't valid"

The server's certificate doesn't match the name you typed. Use the name the certificate is for (often the
server's DuckDNS or domain name, not its IP address), or turn TLS off for that server.

### The playlist says a file wasn't found

The file has to be on one of your media servers or in a media folder, with the same file name the others have.
Add the folder or server, or choose a file by hand from the message in the player. On a YarmiplayServerTV, a
file someone else has can be relayed to you.

### The video stays on its first frame, or the receiver gets no surround sound

On Android TV the app sends Dolby and DTS audio to an HDMI receiver as it is when the TV says it can. Some TVs
accept that and then play nothing, which used to hold the picture on its first frame. Now, when playback doesn't
move for a few seconds, the app decodes the audio itself instead (and if that doesn't help, mixes it to stereo,
sends it as 16-bit sound, plays it through Android's other audio output, then decodes the video differently)
and says so on the video. If you see that message every time, turn off **HDMI audio passthrough** in
Settings > Playback.

If it still doesn't play, turn on **Debug mode** in Settings > Playback (Android) and play the file again. A
panel over the video shows what the player is doing, this device's audio outputs and the app's log (what
`adb logcat` would show), with no computer needed. In debug mode, when nothing else helped, the app also turns
the sound off to see whether the picture moves without it. Then choose **Save debug report** in
Settings > Playback: it writes a text file to Download/YarmiplayTV (on Android 9 and older, to
Android/data/com.yarmiplaytv/files/debug) that you can attach to an issue. Keys and tokens in links are
removed from it.

### We're out of sync

The app catches up by itself: it slows down a little or jumps back when you're ahead (Settings > Syncing). If
someone's file is different (the room list warns about it), the same moment can show different pictures; use
the same file.

### MyAnimeList asks which entry an episode is

It asks only when it can't tell, for example when the show's name in your library is very different from
MyAnimeList's. Pick the entry once; the app remembers it for the show. If it picked the wrong one, choose
**Wrong entry?** in the player's MyAnimeList panel.

## Privacy and links

YarmiplayTV collects no data: no accounts, analytics or ads. It connects only to the servers you choose.

- [Privacy policy](../privacy/)
- [Community rules](../terms/)
- [Patch notes](../changelog/)
- [Download page](../)
- [Source code and issue reports on GitHub](https://github.com/Yarmiplay/YarmiplayTV)
- [YarmiplayServerTV](https://servertv.yarmiplay.com/), to host your own rooms
