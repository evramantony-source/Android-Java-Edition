# Verdant Launcher — user guide

Short how-tos for the "Minecraft home" tools. Every tool here is optional: **Settings → Features**
turns each one on or off, and none of them is needed to start the game.

**Which Minecraft versions work?** [VERSIONS.md](VERSIONS.md) lists every version and mod loader
tested, with the result of each. In short: every version from the 2009 pre-Classic builds to 26.1.2
reached its screen on the test emulator. 26.2 and newer need a phone GPU the emulator doesn't have.

## Mod loader versions

When you create an instance, the launcher picks the newest finished loader version that works with
your Minecraft version. The words after the number tell you how sure it is:

- **recommended**: a launch test of exactly this version reached the title screen;
- **latest**: the newest one that should work; the test could only follow it part of the way;
- **latest · untested**: the newest one, not launch-tested yet;
- **beta**: only a test version of the loader exists for this Minecraft version, or you chose one;
- **doesn't work**: known to fail with this Minecraft version.

If an instance uses a loader version that can't start its Minecraft version, Play stops with
**Update loader to …**; one tap updates it and starts the game. The same button is on the instance
page, and in its **Settings** tab whenever a newer version exists. Mods and worlds stay in place.

## Modrinth and CurseForge

**Browse** has a **Modrinth | CurseForge** switch at the top, and the app remembers your last choice.
Both work the same way: search, sorting, filters (type, Minecraft version, loader, category), project
pages with description, versions and gallery, and **Install**. CurseForge also offers worlds, which are
added to an instance as a new world. An existing world is never written over.

### Your CurseForge key
CurseForge only answers apps that send an API key, so you need your own. It's free. Modrinth needs none.
1. Open **Settings → CurseForge → Open CurseForge console**, sign in and create an API key.
2. Copy the key, paste it under **API key** and tap **Save**. The app tests it right away.
3. **Test** checks the saved key again. **Remove** deletes it; your installed mods stay.

The key is stored encrypted on this device only and is sent only to CurseForge. It isn't in logs, crash
reports, exported instances or backups, so you enter it again on a second device.

"**CurseForge key missing or invalid**" means CurseForge refused the key. Copy the whole key from the
console again, or create a new one.

### Files you download yourself
Some authors don't allow other apps to download their files. The app respects that:
1. Tap **Open page** and download the file from CurseForge in your browser.
2. Go back and tap **Import file**. You can also do this later on the instance's **Content** tab with
   **Import downloaded files**.

Only the exact file CurseForge lists is accepted; its name doesn't matter.

### Modpacks that need more files from CurseForge
Some Modrinth packs, such as Better MC, can't include mods that are only on CurseForge. They list them for a
mod called Missing Mods Checker, which opens a window that Android can't show. Without those files the game
would wait forever, so **Play** stops and tells you what is missing:
- **Get … files from CurseForge** downloads them with your key. Files whose authors block other apps are left
  for you: open their page from the instance's **Content** tab, then tap **Import downloaded files**.
- No key yet? Add it in **Settings → CurseForge**, then press **Play** again.
- **Disable 1 mod** turns the checker off so you can try without the files. Better MC [FORGE] starts that way;
  Better MC [FABRIC] crashes, because other mods in it need them.

With a key saved, the files are downloaded while the pack installs.

### Dependencies, duplicates and updates
- Required mods are installed along with the one you choose.
- If the same mod is already there from the other site or added by hand, the app doesn't add a second copy.
  It asks before replacing the mod you chose, and it keeps a dependency you already have. If it only notices
  a copy after the download (same mod ID inside the file), it turns the other copy off instead of deleting it.
- Updates for mods installed from CurseForge come from CurseForge. All other mods are looked up on Modrinth.
  If CurseForge can't be asked, the update list says how many files weren't checked.

## In-game quick settings

Open the game menu (the round button over the game) and pick **Quick settings**. The top shows the
renderer and the graphics backend the game is really using (for 26.x, "Vulkan active" or "Vulkan
failed → OpenGL fallback" with the reason).

- **FPS limit**, **Render distance**, **Simulation distance**, **GUI scale** and **Mouse sensitivity**
  change while you play on Minecraft 1.14.4 and newer (vanilla, Fabric, Quilt, NeoForge, and Forge
  when its tables are installed). The game applies them the way its own Video Settings screen does
  and saves them.
- **Resolution scale** and **Performance overlay** always change at once.
- **Shaders** turns Iris (or Oculus) shaders on or off while you play; OptiFine shaders change on
  the next launch.
- A setting marked **Next launch** can't change in this game (older versions, or the game didn't
  answer). Change it, then tap **Apply on next launch**: it's written to the game's options just
  before the instance starts next time. **Discard** forgets those changes.

The first time you play a version from 1.14.4 to 1.21.11 with this on, the launcher downloads
Mojang's name list for that version (about 10 MB, once, in the background) so it can find the
settings inside the game; until it's ready the settings show "Next launch". Turn the feature off in **Settings → Features →
In-game quick settings**; launches then run exactly as before.

## Controllers

Connect a controller by Bluetooth or USB, before or during a game. Verdant recognises **Xbox**, **PlayStation** and **Switch Pro** controllers (also licensed ones from PowerA, HORI and others, by name). Anything else uses the **Android gamepad** layout. A banner shows which controller and profile are in use. The on-screen touch controls hide while a controller is connected and come back when it disconnects, or when you touch the screen.

**Default buttons** (Xbox names; PlayStation is the same by position):

| In game | Button |
|---|---|
| Jump / Sneak | A / B |
| Inventory / Hide HUD | Y / X |
| Attack / Use | RT / LT |
| Previous / next hotbar slot | LB / RB |
| Sprint | Left stick press |
| Change view, swap hands, drop, chat | D-pad up, left, down, right |
| Pause / Pick block | Menu / View |

In menus, A clicks, B goes back, X right-clicks, LB/RB scroll and the d-pad moves between buttons. Either stick moves the pointer. On a **Switch** controller, the button printed **A** (on the right) jumps and confirms, and **B** (bottom) sneaks and goes back, as on Nintendo consoles.

**Button prompts:** when a controller connects, or you open or close a menu, a strip at the bottom shows the main buttons with the icons printed on your controller. It fades after a few seconds.

**Settings → Controller:**
- the controllers connected right now and the profile each will use;
- hide touch controls while a controller is connected; button prompts on or off;
- which profile each controller type uses;
- **Profiles.** Built-in presets can't be changed: tap **Duplicate** on one to make your own. In your own profile, tap a button to choose what it does **In game** and **In menus**. Pressing a button on the controller highlights its row. You can also set:
  - button icons (Xbox, PlayStation, Switch or plain);
  - dead zone, camera speed and menu pointer speed;
  - invert camera up/down;
  - **Swap A/B and X/Y**, for controllers whose buttons respond the wrong way round.

**Per instance:** an instance's **Settings** tab → **Controller profile** picks a profile for that instance only. Game actions follow your key bindings in Minecraft's own Controls screen, so a rebind there also changes the controller.

Turn the whole feature off in **Settings → Features → Controller presets**: controllers then use the fixed default buttons above, with the sliders in **Settings → Controls**.

## Mod profiles

A mod profile remembers which mods, resource packs and shader packs are switched on in an instance, which shader pack is active, and a few video settings (render distance, frame limit, graphics, clouds, particles and resource pack order). Switching profiles only turns files on and off. Nothing is copied or deleted, so switching is instant and uses no space.

**Starter profiles.** The first time you open an instance with mods, Verdant makes:
- **My setup**: everything as it was, so you can always go back;
- **Performance**: all mods on except shader mods and heavy visual mods (Distant Horizons, physics, 3D skin layers, animation mods and similar); shaders off. Sodium, Lithium and other performance mods stay on, and libraries other mods need are never turned off;
- **Shaders**: everything on with a shader pack selected. This appears only if Iris, Oculus or OptiFine and at least one shader pack are installed;
- **All mods**: every mod, resource pack and shader pack switched on.

**Switching:**
- on the instance page, the **Mod profile** card at the top of the Content tab shows the active profile; tap it to switch or manage;
- **long-press Play** (on the instance page or on a home or library card) to switch in one tap.

After a switch, a message says how many files were turned on and off. It also lists any new mods that aren't in the profile (they stay as they are) and any files the profile lists that are no longer installed. Close the game before switching: profiles can't change while it runs.

**Your own profiles:** **Save current setup as new profile**; **⋮ → Save current setup into this profile**, **Rename**, **Delete** (deleting a profile leaves the files as they are now). If you turn mods on or off by hand, the active profile keeps those changes when you switch away. After installing new mods, **Make starter profiles again** rebuilds Performance, Shaders and All mods.

Turn the feature off in **Settings → Features → Mod profiles**.

## Smart mod advice

Verdant looks over an instance's mods and tells you, in plain words, about anything that would stop the game or that is known not to work on Android, with a button that fixes it.

**What it checks:**
- **Missing mods:** a mod needs another mod that isn't installed. **Install** downloads it from Modrinth with its own dependencies; if the needed mod is installed but turned off (for example by a mod profile), **Turn on** switches it back on instead. Libraries bundled inside other mods count as installed;
- **Mods that clash:** a mod says it can't run with another one. **Disable** turns the other one off;
- **Wrong Minecraft version:** a mod is made for another version. **Disable** turns it off; then look for the right version in Browse;
- **Wrong loader** and **the same mod twice** (these checks were already part of the launch check);
- **Mods known to fail on Android**, from a list Verdant keeps online (it updates without an app update). Depending on the mod, the button disables it, replaces it with an Android-friendly alternative (for example Sodium instead of OptiFine), or switches the instance to the renderer the mod needs.

**Where you see it:**
- **When you tap Play:** problems that would stop or break the game appear in the launch check. Fix them with one tap, or choose **Play anyway**. Mods that only have limits on Android don't interrupt Play;
- **On the instance page:** the **Mod check** card at the top of the Content tab lists every problem, including the smaller ones. Tick **Don't warn before Play** on a problem you know about (for example a mod you only use on servers) and Play stops asking about it;
- **In Browse:** before you install a mod on the Android list, the install dialog says why, and offers **Install … instead** when there's an alternative.

If a needed mod isn't on Modrinth, the fix tells you so and offers a Browse search instead. The checks only read mod files; they never delete anything.

Turn the feature off in **Settings → Features → Smart mod advice**. The wrong-loader and duplicate checks stay on.

## Backup & sync

Back up your worlds and settings to Google Drive, OneDrive, Dropbox or any folder, and bring them to another device, such as a tablet. Verdant uses Android's own folder picker, so there's no extra sign-in and no account linking: if the cloud app is installed and signed in, its drive shows up in the picker.

**Set up:** **Settings → Backup & sync → Choose folder**. In the picker, open the menu (☰) and pick your cloud drive, then a folder. Verdant puts everything in a **Verdant backups** folder inside it.

**What a backup holds:** for each instance, its settings (instance options, `options.txt`, the `config` folder) and its worlds. Optionally its mods, resource packs and shader packs (**Include mods and packs**; much bigger). Also, unless you turn it off, the launcher's own settings: theme, language, default game options and features. **Accounts and passwords are never backed up.**

**Backing up:**
- **Back up now**: pick the instances;
- **After each play session**: when the game closes, that instance is backed up in the background. Nothing is uploaded when nothing changed;
- **Keep N backups**: this device keeps its newest N backups of each instance and deletes older ones. It never deletes another device's backups.

**Restoring (for example on a tablet):** pick the same cloud folder, tap **Find backups**, and choose an instance. You can pick an older backup with **Other backups**. Then choose what to bring over:
- an instance that isn't on this device yet is created with its settings (its game files download on first Play). This device keeps its own memory, Java and renderer choices;
- each world shows how it compares with this device's copy:
  - **Not on this device** and **Newer in the backup** are restored if ticked;
  - **Same** needs nothing;
  - **Changed on this device since the backup** and **Changed on both devices** are never replaced unless you choose. Pick **Keep this device's copy**, **Use the copy from …**, or **Keep both** (the backup's copy is added next to yours with the device name after it);
- when a world is replaced, this device's previous copy is kept in the instance's `.verdant/sync-replaced` folder;
- **Add missing mods and packs** only adds files; it never removes or overwrites any, and mods you turned off stay off;
- **Restore launcher settings from …** applies the newest saved launcher settings. This device keeps its memory setting, storage folder, background picture and accounts.

If you play on two devices without restoring in between, the next backup says so ("also changed on …"). Both copies stay in the folder, and restoring lets you choose.

Turn the feature off in **Settings → Features → Backup & sync**. The instance page's own local backups (⋮ → Backups) are separate and stay available.

## Local server

Host a Minecraft server on your phone so friends on the same Wi-Fi can play with you. Open an instance, tap **⋮ → Host a server**.

1. Choose the game mode, difficulty, max players, view distance and memory. "Automatic" memory uses a quarter of the phone's RAM (768 MB to 2 GB). The server runs next to the launcher and, if you play too, the game, so leave room for both.
2. **World:** start a new world, or copy one of the instance's singleplayer worlds in. The copy is used on the next start.
3. Tap **Start**. The first time, you agree to Mojang's EULA, and the launcher downloads the server. Vanilla servers come from Mojang, Fabric and Quilt servers from their own meta services, and Forge and NeoForge servers come from their official installer (Forge 1.17 and newer). Every file is checked against the SHA-1 its source publishes.
4. When it says **Running**, the screen shows your phone's address, for example `192.168.1.23`. Friends open **Multiplayer → Add Server** and type it in. The server also appears by itself in their list under LAN games. They need the same Minecraft version and, for modded instances, the same mods.
5. The **console** shows the server's log; type commands without the `/`, e.g. `time set day` or `op Steve`. The player list has quick Make operator and Kick buttons.
6. **Stop** saves the world and stops the server. You can also stop it from its notification. **Restart** stops it and starts it again.

What happens on every start:
- The server world is zipped to `server/backups` first. The newest 5 backups are kept.
- For modded instances, the instance's mods are copied to the server. Mods that say they are client-only (for example Sodium, Iris or minimaps) aren't copied, and the screen lists them. Jars you put straight into `server/mods` yourself are left alone.

**Online mode.** On by default: only players with a real Minecraft account can join, as on any normal server. Offline accounts need it off. With it off, the server checks no accounts at all. Anyone on your network can join with any name, including yours or an operator's, and get that player's inventory and permissions. Only turn it off on a network you trust, and never forward the port to the internet.

The server keeps running while you use other apps (its notification shows it). Everything lives in the instance folder under `server/`: `server.properties`, the world, `logs/latest.log`, `backups/` and the mods copy. Turn the feature off in **Settings → Features → Local server**.

## Skin Studio

**Hub tab → Skin Studio.**

- **See your skin in 3D.** Drag to turn the model, pinch to zoom. Pick **Walk** or **Run** to see it
  move, and **Classic arms** / **Slim arms** for the Steve or Alex model. Switch **Outer layer
  visible** off to see the skin under the hat, jacket, sleeves and trousers.
- **Paint.** Choose **Flat** to paint on the 64×64 skin picture, or stay in **3D** and turn on
  **Paint on the model** to paint straight onto the player (one finger paints, two fingers turn
  and zoom). Tools: pencil, eraser, fill (fills one face), pick colour, and **Mirror**, which paints
  the left and right sides together. **Base layer** / **Outer layer** picks which layer you paint.
  Undo and redo keep the last 100 steps. Tap the big colour square for any colour (sliders or a
  #hex code); recent colours appear first in the palette.
- **Start quickly.** **Templates** gives a blank base or a ready-made outfit; **Randomize** makes a
  new look each tap.
- **Import.** **Import → From a player name** loads any Java Edition player's current skin
  (Mojang's official lookup). **From a PNG file** opens a skin from your phone; old 64×32 skins are
  converted the way Minecraft converts them, and HD skins are scaled to 64×64.
- **Save and export.** **Save to library** keeps the skin (give it a name first); **Save as a copy**
  keeps the old one too; **Export PNG** writes the file wherever you choose.
- **Wear it.** **Apply to an account**:
  - offline accounts: the skin shows in your own game only;
  - Microsoft accounts: uploaded to Minecraft, so everyone sees it on servers;
  - authlib-injector accounts: uploaded to that account's skin server (some servers only allow
    changes on their website; the launcher says so).
- **Library tab.** Search by name or tag, filter by tag or **Favourites**, star a skin, and use
  the ⋮ menu to open, apply, rename, tag or delete it. **Recently applied** lists which skin went to
  which account, and when.

## Skin & Cape Search

**Hub tab → Skin & Cape Search.**

- **Player.** Type a Java Edition username (or UUID) and tap search. You see the player's skin on a
  walking 3D model with their cape if they wear one, the arm model, and the UUID (tap the copy
  button). Name history isn't shown: Mojang removed it from its services in 2022.
- **Gallery.** Browse public skins from MineSkin; type a word and search, and **Load more** at the
  bottom pages on. Tap a skin to see it in 3D.
- **Use this skin.** **Open in Skin Studio** saves a copy to your skin library and opens it in the
  editor. **Apply to account** wears it straight away (offline: on this device only; Microsoft and
  authlib-injector: uploaded to the account's service).

## Cape Studio

**Hub tab → Cape Studio.**

- **Who sees your cape.** Custom capes are seen only in your own game on offline accounts, and by
  players on the same skin server on authlib-injector accounts; Microsoft accounts can only wear
  the official capes they own.
- **Design.** Pick **On player** (the cape on a walking player), **Close-up** or **Flat** (the 64×32
  picture). **Cape** / **Elytra** switches the preview to the elytra, which uses the same picture.
  The tools are the same as in Skin Studio: pencil, eraser, fill, pick colour, mirror, undo/redo,
  palette; turn on **Paint on the model** to paint straight onto the 3D cape.
- **Start quickly.** **Templates** has a few ready designs; **Randomize** makes a new one each tap.
  **Import** loads a PNG or a player's current cape by name.
- **Save and export** work as in Skin Studio. The **Library** tab lists saved capes, favourites,
  and which cape went to which account.
- **Apply to an account.** Offline: set for your own game. authlib-injector: uploaded to the
  account's skin server if it accepts capes. Microsoft: a list of your official capes opens instead;
  tap **Wear** on one, or **Hide my cape**. The Library tab's **My official capes** button opens the
  same list.

## Resource Pack Creator

**Hub tab → Resource Pack Creator.** It works from a Minecraft version installed on your phone:
create an instance and play it once first (that downloads the game files).

- **New pack.** Give it a name and description, pick the Minecraft version, and optionally an icon
  (any picture; it is cropped to a square). The pack format is read from that version's own files.
- **Textures.** Browse the game's textures by category (block, item, entity, gui, font, …) or
  search. Tap one to edit it with the pixel tools; animated textures show a frame picker. **Import
  PNG** replaces the picture (same size), **Back to original** removes your change. Changed
  textures are marked with ●, and the **Changed** chip lists only those.
- **Sounds.** Play any game sound, **Replace** it with an `.ogg` file, or go back to the original.
- **Languages.** Pick a language, search keys or text, tap a line to change it. Only the lines you
  change are saved in the pack.
- **Item models.** Make an item use another texture, drawn flat or held like a tool.
- **Pack tab.** Edit the name, description and icon. **Test in game** starts a "Pack test"
  instance for that version with the pack turned on. **Save as .zip**, **Share**, or **Install to an
  instance** (optionally turned on straight away).


## Worlds

**Hub tab → Worlds.** Every world in every instance, newest first; the chips at the top show one
instance's worlds only.

- **Details.** Tap a world for its seed (copy it, or ☆ to save it to Seeds), game mode, play time,
  size on disk and the version it was last opened in.
- **Play this world.** Starts the instance straight into that world on Minecraft 1.20 and newer;
  older versions open at the title screen.
- **Map.** A top-down picture of the explored area around the spawn point, read from the world's
  own files (works for worlds from any version, without starting the game).
- **Back up / Restore.** Backups are zips kept by Verdant. Restoring adds the backup as a new copy
  next to the world; nothing is overwritten.
- **Copy to instance**, **Export** (a .zip to share), and **Import** (the download button at the
  top: pick a world .zip, then the instance).

## Seeds

**Hub tab → Seeds.** Save seeds with a note and, optionally, the version they're for. A seed can
be a number or any text, as in the game; leave it empty for a random one.
**Create world with this seed** asks for the instance, the world name and the game mode, then
either just makes the world or makes it and starts the game straight into it (1.20+).

## Servers

**Hub tab → Servers.** Your saved servers with their icon, message of the day, players online,
ping and version, refreshed each time you open the page (↻ pings again).

- **+ → Add a server** (address with `:port` if it isn't 25565), or **Import from an instance** to
  copy an instance's in-game server list.
- **Tap a server to join it.** The game starts and connects straight away. The first time, choose
  which instance to join with; Verdant remembers it (change it with ⋮ → Edit).

## Screenshots

**Hub tab → Screenshots.** All screenshots from all instances. Tap one to view it (pinch to zoom),
then **Share**, **Set as launcher background** (the palette button; change or remove it in
Settings → Appearance) or **Delete**.

## Play stats

**Hub tab → Play stats.** Total play time, launches (and how many in the last 30 days), your most
played version, the instance you played last, play time per instance and per version, and the
last 50 launches. Launch history starts with this version of Verdant.

## Minecraft news

**Hub tab → Minecraft news.** **Versions** shows the newest release and snapshot from Mojang's
version list and every Java Edition patch note; tap one to read it. **Create instance** opens the
new-instance sheet with that version already chosen. **News** lists minecraft.net articles for
Java Edition; tap one to open it in your browser.

## Home screen widgets

**Hub tab → Widgets**, then **Add to home screen** (or long-press your home screen → Widgets →
Verdant).

- **Continue playing**: the instance you played last; tap to start it.
- **Quick launch**: your pinned instances (or your most played), each one tap to start.
- **Skin of the day**: a different skin from your Skin Studio library each day; tap to open it.

Widgets update after each launch and when you leave the app. Turning Widgets off in Settings →
Features makes placed widgets say so instead of launching anything.
