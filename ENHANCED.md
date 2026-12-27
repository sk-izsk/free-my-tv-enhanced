# Free My TV Enhanced

A fork of [Free My TV](https://github.com/simbasjungles/free-my-tv) by simbasjungles, with extra home screen features
for Google TV and Android TV, by iZsk. Everything the original does still works the same way. The package stays
`io.freemytv`, so it installs over a Free My TV build signed with the same key. Only the Google TV / Android TV app
has the additions (the LG and Samsung web app is the original's).

**Version:** Enhanced has its own numbers, starting at **1.0.0**. Settings shows *Free My TV Enhanced <version> · based
on Free My TV*.

## What's new compared with Free My TV

| Area | Free My TV | Enhanced adds |
|---|---|---|
| **Picks (cards at the top)** | Trending titles on your services | Up to 7 cards per tab; a *Highlight* focus (the card pops up inside a ring with a gap, dark on the light look and white at night; Picks → Card focus); badges on each card: runtime or seasons, TMDB rating, and the year (a show's span, always short: *1997–02*, *2022–26*; a genre badge that would reach the year is shortened or dropped); the streaming service's logo under the length, from TMDB's own data on who carries the title (so a Continue Watching card played by Nuvio shows Disney+ or Prime, never Nuvio, and a service you switched off or don't have still shows; the TV's app icon, Nuvio's for a Nuvio card, only when TMDB has no logo) and the genre at the bottom right. Under the focused card, *Because you loved …* is a thumb and the loved title; a title too long for the card scrolls, rests, and scrolls again while the card has focus |
| **Card focus: Grow** | The focused card widens over its photo | The poster unfolds into a wide card where it stands, after Stremio Origin's *Unfold*: the photo on the left melts into its own colours, and on the right are the title's logo, rating, year, length, genre and story (from TMDB). The whole card before it and the one after stay in sight, and the genre rows use the same cards. With the focus elsewhere the row is plain posters. The width passes from one card to the next while the row scrolls. Picks → Card focus → *Grow* |
| **Movement** | Items grow and fade in place | One highlight travels from item to item (Settings, TV Status, My Photos, the quick panel, the drawer, the tabs, the top buttons, the menus), lists glide, Settings' pages slide in, and a held arrow moves one step at a time so it stops where you let go. The timings follow [Stremio Origin](https://github.com/stremio-origin/androidtv); no code from it |
| **Glass with colour** | Greyer glass | The shelf, the top buttons and the drawer keep the background photo's colours, richer and under a thinner tint. By day the background is less white too, so about as much of the photo shows as at night, with darker grey text to keep it easy to read |
| **Suggestions** | Trending only | *Your taste*: TMDB recommendations from the genres and titles you like. *Love it* / *Not for me* are on a card's title page (OK on it; with *Title page* off, hold OK on the card). *Love it* keeps the card where it is; the *Because you loved …* picks come with the next refresh (every 6 hours, or when the time of day changes). *Not for me* takes the card off at once |
| **Title page** | OK opens the service's app | OK on a pick or a genre row's card opens its page: the photo, logo, rating, years, genres and story, *Play* (asks which app, as *Open picks with* says), *Trailer* (which app: *Open trailers with* below), *Reviews* (TMDB's, many titles have none), *Love it*, *Not for me*, the cast and *More like this*, whose titles open their own page. OK on a face in the cast opens that person's page: photo, age, birthplace, story (*Read more* opens all of it) and the titles they're known for, *Movies* or *Shows* only if you like; OK on one opens its page, Back goes back one page at a time. One request to TMDB per title or person (one more where the story exists only in English). Hold OK on the card plays it without the page. What's selected takes its colour from the photo: a strong shade on the button and round a poster, a pale one under a review or an app, a hint on the rest; a photo without colour keeps white. Picks → *Title page* turns it off: OK plays again and hold OK rates |
| **Open picks with** | The service's app | Any app on the TV that opens Nuvio's title links (`nuvio://tmdb/...`) or Stremio's (`stremio:///detail/...`), such as Nuvio Arc and Stremio Origin; a new one shows up at the top of the list once it's installed. Any other app can be added too; it opens at its own home. With two or more, *Play* on the title page (or hold OK on the card) asks which one; with one, they list every app that can open the title, that one first. A *Continue Watching* card asks the same way: its own app first, then these apps. With no TMDB match for the title there is no title link: the chooser is headed *Open with (search manually)* and the other apps open at their home, so you search the title there |
| **Open trailers with** | — | The same list for the title page's *Trailer* (a YouTube link): the apps that play YouTube links (YouTube, SmartTube, TizenTube) come first, any other app can be added and opens at its own home. One ticked opens at once, two or more ask, none (*Automatic*) offers every app that plays YouTube links |
| **Rows under the shelf** | – | *Continue Watching* as its own row, with the picks' badges (length, rating, year) and the app's icon on each card (on top it uses the picks' tall cards); YouTube videos (Z-Tube, SmartTube) show their length and open at once in their app; up to three *genre rows* (popular titles of a genre on your services) |
| **Title line** | – | The time and the weather (icon colored by the conditions) next to the picks' title, laid out on the time's height: the icon and degrees on the middle line (the Wi-Fi icon's), the condition starting at the top of the digits, the day's high and low on their baseline in the unselected tabs' grey |
| **Screensaver** | A slow zoom and pan; with *Watch from the screensaver* on, OK opens the title in its app | A stronger zoom (28%) on every picture, always zooming in, with the pan corners alternating evenly; the day's high and low under the weather in the corner (the clock moves down a line to make room). With *Watch from the screensaver* on and two or more apps in *Open picks with*, OK on a Nuvio pick asks which app first (the same chooser); Back or Cancel returns to the pictures. Off, nothing changes |
| **Hisense wake** | – | The remote-button service is only restarted two minutes after the home screen opens: Hisense's firmware blocks starting a third-party service for about a minute after the TV wakes, and Android then force-stopped the app (the Play Store showed at power-on) |
| **All Apps** | Open, Move, shelf | Hold OK for a menu: Move, Add to / Remove from shelf (also on an app inside a folder, and on apps ticked there), **Add to folder**, **Select several**, App info. A shelf or folder change can be taken back for 30 s: the next hold-OK menu starts with **Undo**. The first three times All Apps opens, a toast says *Hold OK on an app for more* (never again once you have). An app installed in the last 24 hours has a small blue dot |
| **Folders** | – | Apple TV style folders with a 2×2 preview; rename, delete, put a folder on the shelf, move apps between folders, and reorder the apps inside one (open it, hold OK on an app → *Move*; the tile's preview follows the first four) |
| **Select several** | – | Tick apps with OK, then put them all in a folder or on the shelf at once (inside a folder: remove or move them), or uninstall them together. A ticked card gets a blue wash and ring and springs up a little, so it is easy to find |
| **Uninstall** | – | *Uninstall* in the app menu (All Apps, a folder, or Select several) for apps you installed yourself, never system apps or this app. A confirm window names the apps (Cancel is selected first); then the TV's own ADB runs `pm uninstall`. An app that saved a Wi-Fi network stays, as for a turn off. It is the only place the app removes an app, and only after your OK on the TV. Where the app has no ADB (*Original* mode, a Fire TV), Android's own screen asks and removes it, one app at a time |
| **App options** | A system list dialog, on a held app | Home Settings → Home screen → *App options* (Off by default; *In All Apps*, or *In All Apps and on the shelf*): a held app's menu, in All Apps and in a folder, gets *App options*, a second glass menu with *Force stop*, *Clear cache* and *Clear data…*. Clear data is only for apps you installed, asks first with Cancel selected, and never touches an app that saved a Wi-Fi network. On the shelf, holding OK then opens *Move*, *Remove from the shelf* and *App options* instead of lifting the app. An app behind App lock asks for the PIN first. Free My TV mode only (it runs through the TV's own ADB) |
| **Folder open and close** | The panel grows out of the tile | The same, with a livelier spring (a soft overshoot) and the apps popping in one after another, a little smaller and lower, then leaving the same way when it closes |
| **Folders, back history** | Back from an app opens the home screen | Back from an app opened in All Apps or in a folder returns to All Apps, with that folder open on the same app; Home still starts from the top. A folder always shows its installed apps (an app removed and installed again no longer leaves it looking empty: an uninstalled app leaves its folder, so the new install shows in All Apps and goes into a folder only when you put it there), and a folder's menu has *App info* too |
| **TV Status** | – | A glass panel over the home screen *or over any app*, drawn like Weatherglass TV's: memory, storage and CPU with blue bars, uptime, network signal; **Storage details**, **Apps using memory**, **Clear caches**, **Close background apps**, **Restart home screen**, **Reboot TV** and **Performance mode** as rows. Each row says how it really went: the TV's answer is checked, so a refusal or a timeout says so (*The TV refused*, *Still working*), and *Clear caches* says what it freed or *Already small*. *Storage details* lists the apps with the most cache (Android's own record); OK on one opens its App info, where *Clear cache* is (Android 14 TVs that have `pm clear --cache-only` clear it right there). *Apps using memory* lists the 8 processes holding the most memory now (`dumpsys meminfo`'s summary, read once per opening, since it's heavy); OK on one opens its App info, where *Force stop* is. In every language |
| **Remote buttons in apps** | – | Home Settings → Remote buttons (with *TV Status button*) → *Remote buttons in apps* Off: the remote-button service stays off, so a held key repeats at once in every app (holding Delete on the on-screen keyboard keeps deleting, as on the stock home screen), and every key press costs a little less. The remote's app buttons (and the *TV Status button*'s double press) then work only on Free My TV's home screen. On Hisense the Input key no longer needs the service at all: Free My TV answers the TV's own *show inputs* request in its mode, and *Original* hands it back |
| **Opening TV Status** | – | Drawer → Shortcuts, a top button, a remote button (Remote Buttons → *TV Status*), or **two quick presses** of a remote button you choose (Home Settings → *TV Status button*) |
| **Drawer shortcuts** | Fixed list | Home Settings → *Shortcuts*: show or hide each one and change their order |
| **Top buttons** | Settings, Recent Apps… | Also All Apps, TV Settings, TV Status and Search |
| **Clear all in Recent Apps** | ▲ closes one app at a time | ▼ on a card goes to **Clear all**, and OK closes every app ▲ could (the keyboard, accessibility apps and what the TV's inputs need stay). ▲ goes back to the cards; ▼ again or Back leaves |
| **Performance mode** | – | **Auto**, **Full** or **Light** (TV Status, or Picks → last row). Light: flat panels instead of glass, no blurred shadows, no folder animation, no copy of the screen behind dialogs, Settings, TV Status or Recent Apps (a dark veil instead), and genre rows load their pictures only when shown. Auto picks Light only where Android marks the TV low on memory (`ro.config.low_ram`, as 1 GB TCL models), Full everywhere else, and says which (*Auto (Full)*). A TV that had the old switch on starts in Light |
| **High contrast** | – | Home Settings → Look & feel → *High contrast* (off by default): the home screen's grey text (dates, card details, the names in All Apps) is drawn most of the way to white, or to black on the light theme |
| **Thick focus frame** | A second, white frame with a black edge | Home Settings → Look & feel → *Thick focus frame* (off by default): Enhanced's own focus ring, more than twice as wide, on every card, shelf app and All Apps card |
| **Accent color** | – | Home Settings → Look & feel → *Accent color* (Off by default: the look stays as it was): one of ten gradients (Nebula, Electric, Aurora, Lagoon, Hologram, Dusk, Magma, Peach, Candy, Neon), *Random* (another one each time the TV turns on, from standby too) or *From the poster* (the pick you are on; the last one stays on the shelf and in the folders). It colors the focus ring, the selected tab, button and row, and the Continue Watching progress bars. *Accent tint* (Off, Light, Medium, Strong) puts a little of it in the glass: shelf, drawer, menus, folders, All Apps, Settings and TV Status. Each selection gets one short, faint streak of light with a hint of the same colors, never in Settings or TV Status, nor in Performance mode Light. Title and cast pages keep the photo's color behind, with your gradient on what is selected (`Gradients`, `AccentPaint`) |
| **Sounds** | One soft tock, on or off | Home Settings → Look & feel → *Sounds*: Off or one of ten (Tock, the default, Chime, Crystal, Glass, Bubble, Wood, Harp, Felt, Keys, Retro), each with its own sound for moving, OK and Back; the list plays each one as you move over it, and OK keeps it. *Sound volume* (Low, Medium, High) shows under it while a sound is on; Medium is as loud as the old tock. A held arrow is quieter, and one key makes one sound. Only on this app's own screens; Settings, My Photos and Recent Apps stay silent. Sounds that were off stay off |
| **Bedtime** | – | Sleep Timer → *Bedtime* (Off by default; ← → set it in 15-minute steps, starting at 22:00): every day at that time, if the TV is on, the sleep timer starts for one minute, with its pill and a toast, so it can still be stopped in Sleep Timer. One alarm that never turns anything on; a TV that was off hears it late and does nothing. Free My TV mode only, as the timer |
| **Import photos from the phone** | The same page | My Photos → *Import photos* (the first button): a QR code opens a page on the phone where you choose photos. Free My TV 2.1's page took the place of Enhanced's own: the phone makes each photo smaller and leaves its location out, and the page stays open 30 minutes. Enhanced keeps one check: no photo is taken when the TV has under 200 MB free (the page counts it as not arrived) |
| **Guest Wi-Fi** | – | Home Settings → Home screen → *Guest Wi-Fi*: type a network's name and password once, and the drawer gets a *Guest Wi-Fi* tile that shows the QR code phones join with (and the password, for what can't scan). Kept in a private file, never in Export settings or sync-settings.sh; the TV's own Wi-Fi isn't read or changed. *Remove* takes it and the tile away |
| **Remote button codes** | – | Settings → *About*: press any remote button and its Android name, key code, scan code and the remote's vendor:product show there, as `RemoteKeys` needs them for a new brand (global keys the TV keeps for itself never reach it) |
| **Usual app first** | – | Home Settings → Home screen → *Usual app first* (off by default): Home puts the focus on the shelf app you open most at this time of day (8 parts of 3 hours, after 3 openings), not the first one. It counts only apps opened from this home screen, in its own private file (no usage access, nothing exported or synced); turning it off forgets it |
| **App lock** | – | Home Settings → Home screen → *App lock*: a PIN (4 to 8 digits), then All Apps → hold OK on an app → *Lock*. Opening a locked app from the shelf, All Apps, a folder or a pick asks for the PIN (5 wrong tries wait 30 s); *Unlock* asks for it too; with the PIN, the row changes it or turns the lock off. A lock on this home screen for children, not security: TV Settings, voice and remote buttons still open apps. The PIN is kept salted and hashed in a private file (never exported or synced). Forgotten PIN: Settings → Apps → Free My TV → Clear data (this resets Home Settings too) |
| **Settings search** | – | A round Search button at the top right of Settings and of every Home Settings page: ▲ from the first row, and it opens to its name. OK opens the search page: our keyboard at the left (or your phone), at the right every setting with where it is and what it's set to, fewer as you type. It finds pages (Shelf, Top Buttons), what's inside Picks, the coins, the remote's buttons, a row by one of its choices (*dark mode* finds Theme) and words with a typo (*volme*). OK goes to that setting |
| **Several TVs** | Export and import a settings file | Also copies one TV's on-screen settings, folders and remote buttons straight to others: `./sync-settings.sh FROM_IP TO_IP` (both on 1.3.0 or newer). From 1.4.0 it never copies the keys typed on the TV, Now Playing, Home Assistant, the Live TV button or a running sleep timer; Remote Buttons only go to the same remote; a bad file changes nothing |
| **Measuring** | – | `./perf-check.sh <IP>`: the home screen's frame times, memory, how fast Home comes back from an app and its idle CPU; `./perf-check.sh compare` flags a worse number |
| **Remote buttons after standby** | Fixed on the next Home press | When the TV kills the app (Hisense at standby, TCL's TGuard), the remote's button helper comes back by itself about 2 minutes later, without pressing Home (after CleanYourTV's *GuardRevival* and *ServiceRepair*) |
| **Dialogs like TV Status** | Changed | The menu that opens on OK or a long OK on a pick or card (Open with, hide, rate, app menus) is drawn like TV Status: dark glass panel, white focus row with a soft shadow |
| **Font** | New | Home Settings → *Font*: Default (Inter), Comic Neue (handwritten look) or JetBrains Mono (code). Bundled in the app (about 1 MB), no download; it changes this app's own text only, never other apps' |
| **Home Settings in groups** | Changed | The rows are eight groups (Look & feel, Home screen, Photos & screensaver, Picks & watching, Widgets, Remote & TV, Keys, Backup). OK opens a group, Back returns to the list; every row works as before. What's about updates is in *About* |
| **Lists for every choice** | OK steps to the next value | A setting with three values or more opens them as a list on OK, with a check on the one in use: Theme, Accent color and tint, Background blur, Clock, Small clock, Temperature, Sound volume, Top of the screen, App options, Recent Apps, TV Status button, Live TV button, At power-on, Picks per tab, Performance mode and a coin that can be in dollars. ◀ ▶ still change the value on the row. Settings with two values switch on OK, and times (Dark from, Bedtime) keep ◀ ▶ |
| **Search** | – | The fourth tab, beside Shows; passing over it does nothing, OK opens it. A keyboard at the left, cards at the right with their kind, rating, year and genre, from TMDB as you type (Search on the keyboard goes to them). Over the cards, the names it may become, from the first letter (*tita*: Titanic, Titans): ▶ from the keyboard goes to them, OK searches for that one. A typo is fine (*brekin bad*): when TMDB finds little, shorter pieces are asked for and the nearest names kept. A person's name brings their titles; under the results, *More like this*. Empty, it shows the suggestions; the last six searches stay under the keyboard, on this TV only (not in Export settings or sync-settings.sh). A card works as a suggestion on the home screen: OK opens the title's page, holding OK asks which app to play it in. Settings → Top Buttons can add *Search* (off by default), for a home screen without the tabs. Needs the TMDB key |
| **One keyboard** | The TV's keyboard in a dialog | Search, folder names, the city, Settings' search, Guest Wi-Fi and the TMDB and Watchmode keys are typed on our own (Z-Tube's): letters in order, six across, with Space, Delete and Shift beside them. OK held on a letter: ← delete, → space, ↑ capital, ↓ numbers and symbols; held on Delete, everything goes. Shift twice is caps lock. Beside the text: the TV's own keyboard (other languages) and a QR code, whose page on a phone types here letter by letter. PINs keep their number pad |
| **Buttons that open to their name** | Tabs with names, round buttons with a tip under them | Explore, Movies, Shows, Search and the top buttons are icons; the focused one opens to its icon and name and closes when left. Only the focused one is ever open: the chosen tab is its icon on a pill the rest of the time |
| **Settings as a glass panel** | Changed | Settings is a fixed-size translucent panel on the right, over the home screen (blurred inside the panel when opened from the gear or a shelf item; the look of Weatherglass TV's settings and of TV Status): a symbol on every row, the groups and their rows with their own symbols, a thin scroll bar on long lists, and *About* at the bottom (name, author, version, the comparison, picks status and notices that sat under the rows) |
| **Glass everywhere** | Changed | TV Status is the same size and place as Settings, with a symbol on every section and row, the soft shadow and the home screen blurred behind it when opened on the home screen, from a button or the remote (plain glass over another app). The card dialogs (where to open a pick, held-OK menus) blur the screen behind them the same way. All Apps shows the screen it was opened from, blurred, and an open folder's panel shows All Apps blurred (the dark sheet and solid panel when there was nothing to copy, such as All Apps asked for from inside another app the first time). A folder opens the Apple TV way: All Apps blurs as the panel grows from the tile, and the preview's four apps fly to their places |
| **Folder animation switch** | – | Home Settings → Look & feel → *Folder animation* (on by default). On, folders open as above. Off, the screen switches to the folder's apps under its name, as in Free My TV 2.0, and nothing moves; the menus, Select several and Back work the same |
| **Free My TV 2.0** | Its own folders, behind *Folders in All Apps* | Everything else in 2.0 is here, in the grouped Home Settings: Fire TV, Plex sign-in, My Photos, inputs on the shelf, Bluetooth audio, Small clock, the *Schedule* theme, Background blur, Burn-in protection, a coin in dollars, Sleep Timer on a remote button, and a new **Backup** group with *Export settings* and *Import settings* (which also carry Enhanced's choices and folders). Folders stay Enhanced's, so yours are kept |
| **Free My TV 2.1** | – | All of it, in Enhanced's look: *Background blur* → *Off* (the photo itself; it counts as Low in Performance mode Light), *What's new* in *About* (the notes of Enhanced's latest release, with a blue dot until read), *Quotes widget* on its own page with its coins, the weather beside the *Small clock*, *At power-on* → an HDMI input, SmartTube's History in Continue Watching, a Bluetooth headphones list on Android 8 to 11 where the TV has no such screen, and the fixes for single TV brands |
| **Home after TV Settings (Fire TV)** | A Home press in the first seconds after opening TV Settings was ignored, and later ones too | Where TV Settings is its own window, Home works as soon as it shows, and it is never covered on its own |
| **Updates** | Checks Free My TV's releases | Checks Enhanced's releases, and says when a newer Free My TV is out. A check **every 4 hours** (switch, on by default) and an **orange dot** on the Settings button, the *About* row and the *Updates* row when something newer is out. All of it is in Settings → *About*: Updates, the switch and What's new, above what was there |

![Home screen with badges](screenshots/home-badges.jpg)

| Settings | TV Status | Folders |
|---|---|---|
| ![Settings](screenshots/settings-panel.jpg) | ![TV Status](screenshots/tv-status.jpg) | ![Folders](screenshots/all-apps-folders.jpg) |
| **Select several** | **App menu** | **Font** |
| ![Select several](screenshots/select-several.jpg) | ![App menu](screenshots/app-menu.jpg) | ![Font](screenshots/font.jpg) |
| **Home Settings** | **Picks** | **All Apps** |
| ![Home Settings](screenshots/home-settings.jpg) | ![Picks settings](screenshots/picks-settings.jpg) | ![All Apps](screenshots/all-apps.jpg) |

Every change to an original file carries a `[custom]` comment, so merging the original's updates stays easy.

## Setting it up

You need a computer (macOS, Linux, or Windows with Git Bash), the TV's IP address, and about 20 minutes.

1. **Tools:** a JDK 17+, the Android SDK command-line tools (build-tools 34, platform android-34) and adb.
   On macOS: `brew install --cask temurin android-commandlinetools android-platform-tools`, then
   `sdkmanager "build-tools;34.0.0" "platforms;android-34"`.
2. **Get the code:** `git clone https://github.com/sk-izsk/free-my-tv-enhanced.git && cd free-my-tv-enhanced`
3. **Settings:** run `./build.sh` once. It copies [`config.example.properties`](config.example.properties) to
   `config.properties`. Fill in your city (`latitude`, `longitude`, `city`), `tmdb_region` (your country) and,
   optionally, the keys below. `config.properties` is yours: never commit it.
4. **Build:** `./build.sh` again. It must end with `Built FreeMyTV.apk`. The first build makes `freemytv.keystore`;
   keep it, because every update must be signed with the same key.
5. **On the TV:** turn on Developer options (Settings → System → About → press *Android TV OS build* 7 times), then
   *USB debugging*.
6. **Install:** `adb connect <TV IP>:5555` (accept *Allow USB debugging?* on the TV and tick *Always allow*), then
   `adb install -r FreeMyTV.apk`. If it hangs, Google Play Protect is asking on the TV: *More details* → *Install
   anyway*.
7. **Switch:** on the TV, open *Free My TV Enhanced* → *Home Screen* → *Free My TV Enhanced*. *Original* brings
   the TV's own home screen back at any time.

Free My TV's [own guide](https://github.com/simbasjungles/free-my-tv#readme) has more on each TV brand, the screensaver
and the optional servers (Plex, Immich, Home Assistant, Trakt).

## The keys, and what works without them

Both keys are free and optional. They go in `config.properties`, or are typed on the TV (Home Settings → *TMDB key*
or *Watchmode key*, with a QR code for your phone).

| Without… | What you lose | What still works |
|---|---|---|
| **TMDB key** (themoviedb.org → Settings → API) | The picks at the top, their badges, *Your taste*, the genre rows, *Open picks with*, and the picks' pictures on the screensaver | Everything else: the shelf, All Apps, folders, Select several, TV Status, Performance mode, the Continue Watching row (it comes from the TV), the weather, the clock, remote buttons, the screensaver with your own photos, settings sync |
| **Watchmode key** (watchmode.com) | A pick opens its streaming app's home instead of the title's own page | Everything else |

## Versions and keeping up with Free My TV

- Enhanced's version (`versionName` in `app/AndroidManifest.xml`) is its own: 1.0.0, then 1.0.1 for fixes, 1.1.0
  for new features. `versionCode` starts at 100 and goes up by one with every release. `Updates.BASED_ON` notes the
  Free My TV release last merged (never shown; it only tells when the original has a newer one).
- *Settings → About → Updates* (and a check every 4 hours, switchable there) checks this repository's releases (tag `v1.0.0` and so on), and also says when Free My TV
  has a newer release than the one merged.
- A weekly GitHub workflow (`.github/workflows/upstream-watch.yml`) fails, and GitHub emails
  the owner, when Free My TV publishes a release newer than `BASED_ON`, so its updates aren't missed.
- To bring in the original's changes:
  ```bash
  git remote add upstream https://github.com/simbasjungles/free-my-tv.git   # once
  git fetch upstream
  git merge upstream/main          # merge, never reset: keeps the [custom] changes
  ./build.sh                       # then raise the version and BASED_ON, and install
  git rm -r --ignore-unmatch docs .github/workflows/pages.yml tools/homebrew_repo.py  # the original's website
  ```
  Conflicts only happen where a `[custom]` change and an original change touch the same lines; keep both.
  Then run [*Testing Enhanced after a change or an upstream merge*](#testing-enhanced-after-a-change-or-an-upstream-merge):
  the checks, the on-TV checklist and the performance comparison. The language files conflict on every merge: re-run
  `python3 tools/translate.py --check` and fill what it lists.

## Testing Enhanced after a change or an upstream merge

Free My TV doesn't know about these features, so nothing upstream tests them. After you add a feature, and **after
every merge of Free My TV** (`git merge upstream/main`), run all of this. A merge can compile and still quietly break
one of them.

**1. Automatic** (the same checks CI runs on a pull request):
```bash
tools/check.sh                           # build, remote-button tests, translations, LG and Samsung packages
python3 tools/translate.py --check       # every language has every string
```
New or renamed on-screen text makes the second one fail. Fill the gaps with `python3 tools/translate.py --fill --prune`
(needs an Anthropic API key, and `--lang pt` and so on for the hand-translated languages), or add the strings to every
`app/assets/i18n/<lang>.json` yourself: hand translations for the languages that have them (de, es, pt, ru, th, tr), the
English text for the rest (the app already shows English for a missing key).

**2. On a TV** (install with `adb install -r FreeMyTV.apk`, then look at each line):

| Feature | Do this | Expected |
|---|---|---|
| Picks, badges | Home screen, move across the cards | Each card shows length (top left), the app's icon under it, rating (top right), year (bottom left), genre (bottom right; not on genre rows); a show's span like *2022–25*. Focused card from *Your taste*: a thumb and the loved title under it, scrolling when too long |
| Card focus | Move the focus onto a card, a shelf tile, an All Apps card or a folder's app | It pops up with a deeper shadow and a ring around it with a gap (dark on the light look, white at night and in All Apps) |
| Card focus: Grow | Picks → Card focus → *Grow*; move along the picks, then hold ▶ and let go | With the focus on the shelf every card is a poster. The poster you land on opens to the right in one movement while the last one closes, and the edges hold still; the logo, rating · year · length · genre and up to 6 lines of story come in last; the whole card before it and the one after stay in sight; the photo is never stretched; text stays readable on a bright photo |
| Movement | Settings (rows, a long list, in and out of a group), TV Status, My Photos, the drawer, the tabs, the top buttons | One white highlight travels between items; lists glide and push back a little at the end; a page comes from the right going in, from the left with Back; a held arrow stops where you let go |
| Glass with colour | The shelf, top buttons and drawer over a colourful pick, by day and at night | The photo's colours show through; symbols and text stay easy to read |
| Open picks with Stremio Origin | Picks → Open picks with: tick *Stremio Origin*; hold OK on a pick and on a genre row's card | It's in the list by itself; the title's own page opens there (a genre card may take a second the first time) |
| Weather | Look at the top line | Icon colored by the conditions; the text in the time's color; the condition at the top of the time's digits and the day's high and low (*H:12°  L:5°*) on their baseline, in the grey of the unselected tabs; the drawer's weather card unchanged |
| Title page | OK on a pick and on a genre row's card; then ▶ along the buttons, *Trailer*, *Reviews* (OK on one, ▼), ▼ to the cast, OK on a face, *Read more*, *Movies*, *Shows*, OK on a title, Back; ▼ to *More like this*, OK on one, Back until home; close *Reviews* and press Back again at once | The page grows out of the card; the photo fades in; Reviews slide in on glass at the right, the whole text scrolls; *No reviews yet* where TMDB has none; Back from the trailer comes back to the page, and Back on the page to the same card. A face opens the person's page: best known titles first, no talk shows; Back returns to the same face; no story or photo, that part is left out; a quick second Back never shows another title's reviews. Home closes it. The selected button, poster ring and review have the photo's colour, their text easy to read; a black and white photo keeps white |
| Genre rows | Picks → Genre rows: pick two; ▼ from the shelf | The same cards as the picks, same size, same unfold; no row touches the next, with and without Continue Watching above |
| Love it / Not for me | On a pick's title page; again with *Title page* off, hold OK (Suggestions: Your taste) | *Love it*: a toast, and the card stays in the list. *Not for me*: the card goes at once |
| Open trailers with | Picks → Open trailers with: tick one app, then two; *Trailer* on a title page each time | One ticked: the trailer opens there at once; two: a panel asks; none (*Automatic*): every app that plays YouTube links. An app that doesn't take YouTube links opens at its home |
| Open picks with | Hold OK on a pick; *Play* on its page | A panel: the apps from Picks → Open picks with, then Cancel |
| Continue Watching row | Down from the shelf, move across | Cards with the same three badges (where TMDB knows the title) and the app's icon under the length; a YouTube video (Z-Tube, SmartTube) has its own length above the icon, and no rating or year |
| Continue Watching on top | Home Settings → Top of the screen → Continue Watching | Tall cards, the size of the picks' cards, five across, with the poster and the same badges; the row under the shelf is hidden |
| Continue Watching Open with | OK on a card | Its own app first, then the Open picks with apps, then Cancel; a title TMDB doesn't know says *Open with (search manually)*; a YouTube video (Z-Tube, SmartTube) opens at once in its own app |
| Folders, Select several | All Apps, hold OK on an app | The menu has *Add to folder* and *Select several*; folders open and rename. Ticked cards have a blue ring and spring up |
| Add to the shelf from a folder | Open a folder, hold OK on an app, *Add to the shelf*; hold OK on it again; tick two with *Select several*, *Add to the shelf* | The app goes to the end of the shelf and the menu then says *Remove from the shelf*; the app stays in its folder; the ticked ones are added too |
| Folder after reinstall | Uninstall an app of a folder, install it again, open All Apps | The folder shows no empty square; the app is back in All Apps, outside the folder, until you add it |
| Folder open and close | OK on a folder, then Back | The panel springs out of the tile and the apps pop in one by one; closing runs it backward, no flicker |
| New app while All Apps is open | Open an app from All Apps, install another app in it (or uninstall and reinstall one), press Back | All Apps lists the new app without closing and opening it again; no jitter after the install |
| Remote buttons in apps Off | Home Settings → Remote buttons → Remote buttons in apps → Off; open SmartTube's search, type a word, hold OK on the keyboard's Delete | Delete keeps deleting while held, as on the stock home screen; the remote's YouTube or Prime button does nothing inside another app but works on Free My TV's home screen; On again brings them back everywhere |
| Hisense Input key | In Free My TV mode, press Input in any app (with Remote buttons in apps On, then Off) | The drawer opens on the inputs both times; after *Original*, Input opens the TV's own inputs panel again, with no choice between two |
| Folder Move | Open a folder with 2 or more apps, hold OK on an app → Move; arrows; OK. Again, then Back | The app looks lifted and trades places as you move it; OK keeps the new order (close and open the folder: it stays, and the tile's preview shows the new first four); Back puts it back where it was |
| Folder App info | Open a folder, hold OK on an app | *App info* opens the app's page in the TV's settings |
| Back to the folder | Open an app from a folder (or All Apps), press Back | All Apps with that folder open (or All Apps as it was); Home starts at the top |
| Home from an open folder | Open a folder and press Home; also open an app from a folder, Back, then Home; then move with the arrows | The home screen, and the arrows move at once (before 1.3.2 the hidden folder took every key until Back) |
| Uninstall | Hold OK on an app you installed, *Uninstall*; also from Select several | A window names the app and says its data goes; Cancel is selected; *Uninstall* removes it and the folder lets go of it. System apps have no *Uninstall* row |
| TV Status | Drawer → Shortcuts → TV Status | The panel opens, dark at night and grey glass by day; ▲ ▼ move through the seven rows; *Clear caches* shows MB freed or *Already small*; *Close background apps* shows the memory free after it; with USB debugging off, those rows say *Unavailable* and OK says why; *Reboot TV* asks for a second OK; *Performance mode* says On or Off; opened with the remote on the home screen, it is blurred the same as from the on-screen button |
| Performance mode | Picks → Performance mode, ◀ ▶ | Auto (Full) → Full → Light; in Light the panels are flat and a folder opens without moving; TV Status' row shows the same value and OK steps it |
| High contrast | Home Settings → Look & feel → High contrast → On | The date, the card details and the names in All Apps are clearly brighter; Off brings the old grey back |
| Undo | All Apps: hold OK on an app → Add to the shelf; then hold OK on any app | The toast offers Undo; the menu's first row is *Undo*, and it takes the app off the shelf again (after 30 s the row is gone) |
| Hold OK hint | A TV that never held OK: open All Apps | *Hold OK on an app for more* shows; after a hold-OK it never shows again |
| New-app dot | Install an app, open All Apps | A small blue dot on its card for 24 hours; none while Select several shows ticks |
| Settings search | Settings: ▲ from the first row, OK; type *wifi*, *dark mode*, *volme*, *shelf*, *genre*, *bitcoin*, *update*; ▶ to a result, OK; Back. The same from Home Settings and from a group; hold ▲ from the bottom of a list | The button opens to *Search* and closes on ▼; Guest Wi-Fi, Theme, Sound volume, Shelf, Genre rows, Bitcoin and Updates come first; OK lands on that row of its page (Shelf opens), Back goes on from there; a word with no match says so; a held ▲ stops on the first row |
| Apps using memory | TV Status → Apps using memory | Up to 8 processes with their MB, the largest first; an app's second process shows as *App · name*; *system* does nothing on OK; OK on an app opens its App info; Back returns to TV Status |
| Bedtime | Sleep Timer → Bedtime → ▶ until a minute or two from now; wait | Off → 22:00 → 22:15…; at the time a toast and the pill say a minute; the TV goes to standby a minute later; ◀ from 0:00 or ▶ from 23:45 turns it Off; with the TV in standby at the time, nothing happens |
| Import photos | My Photos → Import photos → OK; scan the code; choose 3 photos | The phone counts them as they go, then says how many were sent; the TV says *Arrived: 3* and the grid shows them; Back closes the code; the page stays open 30 minutes |
| App options | Home Settings → Home screen → App options → In All Apps and on the shelf; hold OK on an app you can spare in All Apps, in a folder and on the shelf | *App options* opens a second menu; *Force stop* and *Clear cache* end in a toast; *Clear data…* asks first with Cancel selected, and isn't there for a system app; on the shelf *Move* lifts the app, an input still lifts at once; with App lock on, a locked app asks for the PIN; Off brings the old holds back |
| Thick focus frame | Home Settings → Look & feel → Thick focus frame → On; move over the shelf, picks, a genre row, Continue Watching and All Apps, by day and at night | The same ring, clearly wider, never cut at an edge |
| Accent color | Home Settings → Look & feel → Accent color: each choice with ◀ ▶; then move over picks (Card focus Highlight and Grow), a genre row, Continue Watching, the shelf, a folder, All Apps, the drawer, the top buttons, a hold-OK menu, a title page and its cast, by day and at night | The Settings row changes color at once; rings, pills and progress bars show the gradient and their text stays readable; one streak of light per selection, none in Settings or TV Status; *Accent tint* Off leaves the glass plain; *Random* changes after standby and after a restart; *From the poster* follows the pick and stays on the shelf; *Off* looks exactly as before |
| Sounds | Home Settings → Look & feel → Sounds: OK, move over each one, pick one with OK; Back out of the list; Sound volume with ◀ ▶; then on the home screen move, hold an arrow, press OK and Back in the drawer, All Apps, a folder, a hold-OK menu, a title page and TV Status; Off; open another app | Each one is heard as the focus lands on it, and Back keeps the old choice; a volume is heard at once; moving, OK and Back sound different, one sound per press; a held arrow is quieter; Back is heard to its end as a page closes; Off is silent and hides *Sound volume*; nothing sounds inside other apps |
| Lists for every choice | Home Settings: OK on Theme, Accent color, Top of the screen, At power-on, Live TV button; Picks → Performance mode; Widgets → Quotes widget → Bitcoin; also from *Search*; in each, pick another value, then open it again and press Back | The list opens on the value in use, checked; OK applies the one picked and lands back on the row; Back changes nothing; *Schedule* brings its two time rows, *Continue Watching* asks for its permission on leaving the row; ◀ ▶ still work on the row; an on/off row still switches with one OK |
| Buttons that open | Move along the tabs and the top buttons, slowly and with an arrow held; then down to the picks | Each opens to its name and closes behind; none jumps or overlaps the clock; the chosen tab is only its icon, on its pill, as soon as the focus leaves it (another button, the picks) |
| Search | Tabs → Search: pass over it, then OK. Type *brekin bad*, *shah rukh khan*, *dune* with Search on the keyboard; OK on a card; Back; hold OK on a card, then Back; hold again and pick an app; pick a recent search; Back | Passing over it opens nothing. Breaking Bad; that actor's titles; Dune's with *More like this* under them. OK opens only the title's page, and Back brings the results as they were. Holding shows *Open with* over them, letting go picks nothing, and an app picked there opens the title. Nothing is lost when an app opened from it is left with Back; Home goes home |
| Suggested names | In Search, type *tita* slowly; ▶ to the names, along them, OK on one; ▲ from the first row of cards; then a typo (*titanc*), a word nothing has, and Clear; with a name selected, go on typing on the phone, and delete there | Names that begin with it show at once, those with such a word after them, never what's typed already; the cards don't move; OK puts the name in the box and goes to its cards; ▲ from the cards goes to the names; none after Clear |
| One keyboard | In Search: hold OK on a letter, then each arrow; hold Delete; Shift twice; !#?; the keyboard button; the QR button, then type on a phone and press Search there. Then a new folder's name, City, Settings' Search, Guest Wi-Fi | Delete, space, capital and the numbers' pad; all cleared; caps lock; symbols; the TV's keyboard types in the same box and Back closes only it; letters show as the phone types, results beside them, and it can search again. Each place takes what was typed, and Back changes nothing |
| New 2.1 rows | Home Settings: Background blur to Off and back; Widgets → Quotes widget (OK); Search → type *bitcoin*; Small clock → On, with the weather; Remote & TV → At power-on; About → What's new, once a check found notes | Off shows the photo itself and text stays readable; the coins are on the Quotes page and Search finds it; Back lands on the row it came from; What's new scrolls inside the panel |
| Guest Wi-Fi | Home Settings → Home screen → Guest Wi-Fi → a name and an 8+ character password | The row shows the name; the drawer has a Guest Wi-Fi tile; its QR code joins a phone to that network; a 5-character password is refused; Remove takes the tile away; Export settings has no Wi-Fi in it |
| Remote button codes | Settings → About; press Netflix (or any app button) | *Last button:* shows its KEYCODE name, code, scan code and vendor:product; the arrows still scroll About |
| Usual app first | Home Settings → Usual app first → On; open the same shelf app 3 times from the shelf; go to another app; press Home | The focus lands on that app, not the first one; at another time of day (or with it Off) Home starts on the first app; Off and On again starts from nothing |
| App lock | Home Settings → App lock → a PIN; All Apps → hold OK on an app → Lock; open it from All Apps and from the shelf | It asks for the PIN each time; a wrong PIN says so, five wrong ones say to wait 30 s; Unlock asks for the PIN; App lock with the PIN → Turn off opens everything again; Export settings has no PIN in it |
| Light without screen copies | Performance mode → Light; open Settings, TV Status, a hold-OK menu and Recent Apps | Each opens on a dark veil, with no blurred copy of the screen behind |
| Clear all | Open two or three apps, then Recent Apps; ▼, then OK | Every card that can be closed rises away and *No apps are open.* shows (or only the ones that must stay); ▲ from Clear all returns to the cards, ▼ again or Back leaves |
| Storage details | TV Status → Storage details | Up to 8 apps with the most cache, each with its size; OK opens that app's App info (Clear cache is there); Back returns to TV Status; in another language every row is translated |
| Settings sync | `./sync-settings.sh A B` between two TVs, one with a TMDB key typed on the TV | B keeps its own TMDB key and Now Playing; a different remote's buttons stay as they were (the script says *kept*); the copy in `settings-sync/` is readable only by you |
| All Apps glass | Open All Apps from the top button, open a folder, move about; open an app from the folder and press Back | All Apps shows the home screen blurred, the folder's panel shows All Apps blurred, titles stay readable by day and night; opening a folder blurs All Apps gradually and the tile's four small apps fly to their places and grow; Back sends them into the tile again with no jump at the end; after Back both are still blurred. `./perf-check.sh <IP>` the same before and after |
| Home Settings | Open it | Language, Top of the screen, Picks, Continue Watching apps and the rest are all there and change values |
| Screensaver | Home Settings → Screensaver → Preview | Each picture slowly zooms in and pans; the next one fades in; in the corner the date, the weather and under it *H:12°  L:5°* in grey, then the clock |
| Screensaver chooser | Home Settings → *Watch from the screensaver* On, start the screensaver (*Preview*), press OK | The chooser opens over the picture (the Open picks with apps, then Cancel); Up/Down move, OK opens, Back closes it and the pictures go on. With the setting Off, OK just wakes the TV |
| Wake from standby (Hisense) | Standby for 4 minutes, then turn on | The home screen is in front. Not the Play Store: `adb logcat -d \| grep "start failure"` must print nothing |
| Status icons | Home Settings → Status icons On | The Wi-Fi (or Ethernet) icon shows after the time; off, no icon (it is off by default) |
| Remote buttons after a kill | `adb shell am force-stop io.freemytv`, press nothing, wait 2 minutes | `adb shell dumpsys accessibility` lists the helper under *Bound services*, none under *Crashed services*; the TV Status double press works |
| Moving a shelf app | Hold OK on a shelf app, then press Back (or OK) | The apps stop wiggling and the *← → to move* banner fades out at once, not seconds later |
| Pick and card dialogs | Press OK, then hold OK, on a pick, a Continue Watching card and a genre card | The dialog is dark glass with a white focus row, in light and dark mode; hide is red; Back closes it |
| Font | Home Settings → *Font*, OK opens a list (Default, Comic Neue, JetBrains Mono), OK picks one, Back returns; go Home | The home screen, settings and TV Status redraw in the new font; *Default* brings Inter back; no text is cut off in a card title or the shelf (JetBrains Mono is wide). `./perf-check.sh <IP>` the same before and after |
| Home Settings groups | Open Home Settings, open each group, change one row in each (a toggle, Font, City, a key screen), Back out | The list shows eight groups; every row of every group is where the table above says; coming back from a picker or a key screen lands on the same group and row |
| Update check and dot | With something newer out, go Home; open Settings, About; ▼ to *Check every 4 hours*, OK twice; ▼ past the last row, then ▲ back | An orange dot on the Settings button, the *About* row and *Updates*; the page scrolls once the rows end, and comes back up before the focus moves; none when everything is current. `adb shell dumpsys jobscheduler io.freemytv` lists job 2900 with a 4 h period while the switch is on, and not while it's off |
| Settings panel | Open Settings; go down to *About* and open it; open Home Settings and a long group; Back out of each | The panel keeps its size on every page; each row has a symbol; a list longer than the window shows a scroll bar and moves it; About shows the name, version, comparison, picks and notices; the home screen's perf is unchanged (`./perf-check.sh <IP>` before and after). The glass looks the same in both themes and with burn-in protection; `./perf-panels.sh <IP>` shows Settings smooth (the glass is drawn once, then copied) |
| Settings survive | Install over the old build | Folders, shelf order and Home Settings are still there |
| Folder animation off | Home Settings → Look & feel → *Folder animation* Off; All Apps, OK on a folder; hold OK on an app; Back | The folder's apps show at once under its name, with the same menu and Select several; Back returns to All Apps. On again, the animation is back |
| New 2.0 rows | Home Settings: *Theme* to Schedule and back; Background blur; Small clock; Burn-in protection; Bluetooth audio | *Dark from* and *Dark until* show only with Schedule; every row has its own label, value, symbol and hint; Bluetooth audio says *Unavailable* below Android 14 |
| Fire TV: Home after TV Settings | On a Fire TV in Free My TV mode: open TV Settings from our home screen, press Home after 2 s; open it again, go into sub-menus, Back, then Home | Home brings our screen back each time; TV Settings stays open until Home |
| Export and import | Backup → *Export settings*, change the font and a folder, *Import settings* | The font and the folders come back as exported; no key is in the file (`python3 tools/settings.py <IP> pull`) |
| My Photos | Home Settings → Photos & screensaver → *My Photos*, OK (with photos sent) | The grid opens over the blurred home screen, in the app's font; Back returns to the same row |

**3. Performance** (`perf-check.sh`): a feature must not make the home screen slower. If it does, find the reason (the same run with the feature on and off, then the code it adds to the draw path), then offer an alternative that keeps the numbers the same or better, and measure that too: a slower build is not shipped. It presses the same keys every run
(across the picks, the shelf and the Continue Watching row) and prints the janky-frame percentage, the 50th, 90th,
95th and 99th percentile frame times, the home process's memory, the median time back to Home from TV Settings and
the home screen's idle CPU. It saves them in `perf/<label>-<IP>.txt`, and `./perf-check.sh compare before.txt
after.txt` marks each number that got worse past its limit (janky +3 points, 90th percentile +2 ms, memory +2 MB, back
to Home +10% and +10 ms, idle CPU +0.5 point):
```bash
./perf-check.sh <TV IP> after        # the build you want to judge
./perf-panels.sh <TV IP> after       # All Apps, a folder opening and closing, the Settings panel, TV Status
```
`perf-panels.sh` opens those screens with a broadcast that only adb may send (the home screen listens while it's in
front), so it sends no OK key; it saves one `perf/<label>-<part>-<IP>.txt` per screen, for the same `compare`. The
folder part needs a folder on that TV (`./perf-panels.sh <TV IP> after folder` runs that part only).
Compare it with the build before the change, on the same TV, with the TV otherwise idle, and run each twice (one run
varies by a few points):
```bash
git worktree add ../baseline dev     # the code before the change (or a release tag)
cp config.properties freemytv.keystore ../baseline/ && (cd ../baseline && ./build.sh)
adb install -r -d ../baseline/FreeMyTV.apk && ./perf-check.sh <TV IP> before     # -d allows the lower version
adb install -r FreeMyTV.apk && ./perf-check.sh <TV IP> after
git worktree remove --force ../baseline
```
"Not slower" means the janky percentage and the 90th and 99th percentile frame times are within noise of *before*
(about 3 points of janky frames), and the memory (PSS) has not grown by more than a few MB. A slow TV (the bedroom
Hisense has 1.8 GB of RAM) can be janky either way; only the difference counts. At 60 fps a frame has 16 ms.
The screensaver is not part of `perf-check.sh`: start it (*Screensaver → Preview*) and read
`adb shell dumpsys meminfo io.freemytv` (total PSS) before and after.

**Adding a feature:** mark every change to an original file with `[custom]`; add a row to *What's new* above and to
the checklist in step 2; add a line to the README's list; add its strings to every language; raise the version; and
run steps 1 to 3 before you open the pull request.

## Reference projects

Look here first for new feature ideas and optimizations. Check their current code when you start a change;
[IMPROVEMENT_PLAN.md](IMPROVEMENT_PLAN.md) lists what was taken from each and what was turned down.

| Project | What it is | Worth studying |
|---|---|---|
| [simbasjungles/free-my-tv](https://github.com/simbasjungles/free-my-tv) | The original (MIT) | Rendering fixes and new firmware support to merge |
| [Gathin23/cleanyourtv](https://github.com/Gathin23/cleanyourtv) | A small TV launcher plus computer tools (MIT) | `MemoryTrimPolicy`, `TileRefresh`, its perf A/B workflow, tile menu, themes pushed without a rebuild, module cards |
| [wingedpanther/cleanmytv](https://github.com/wingedpanther/cleanmytv) | A desktop app plus a TV launcher, CleanMyTV Home (MIT) | Storage view, settings search, Undo, first-use hints, new-app badge, photos from a phone by QR, guest Wi-Fi QR, bedtime, app lock |
| [man15h/tellyscope](https://github.com/man15h/tellyscope) | An Android phone app that manages the TV over ADB (**GPL-3.0**: ideas only, unless the licence changes) | Checked shell results, cache clearing with before/after storage, per-app CPU/memory/network, change history with undo |

## Credits

- [Free My TV](https://github.com/simbasjungles/free-my-tv) by simbasjungles: everything this builds on.
- [Weatherglass TV](https://github.com/faizaldjoo/weatherglass-tv) by faizaldjoo: the TV Status idea (no code from
  it).
- *Glass*, one of the remote's sounds: Kenney's [Interface Sounds](https://kenney.nl/assets/interface-sounds) (CC0),
  by way of Stremio Origin. The other sounds were made for iZsk's own apps.
- Data from [TMDB](https://www.themoviedb.org) (this product uses the TMDB API but is not endorsed or certified by
  TMDB).
