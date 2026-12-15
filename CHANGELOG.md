# Changelog

## [Rear Lyrics & Code Mirror]

### Added

- **Rear Lyrics** module (Dashboard → Modules).
  - Lyrics are drawn inside the rear screen's stock music card by a hook in `com.xiaomi.subscreencenter`; the stock player's controls come back for 5 s on tap. Falls back to a KuroMix rear screen when the hook is not running.
  - Karaoke and Apple Music styles; LRC, Enhanced LRC, TTML, YRC, QRC, LRCLIB Lyricsfile, plain text and status-bar lyrics.
  - Works with players that only fill the session description (e.g. BitChord).
- **Code Mirror** module (Dashboard → Modules).
  - Finds QR codes and barcodes in Google Wallet and other watched apps through an accessibility service and shows them on the rear screen, re-rendered or mirrored, kept clear of the camera.
  - Clears `FLAG_SECURE` in scoped wallet / bank apps; share-to-rear for images.
- **AOD guard:** the rear launcher no longer covers the lyrics / code screen when the rear display goes to AOD or turns off.
- `kuromix://` automation links.
- **Rear music card fully replaced:** tap the lyrics once to fade in the album art, title, artist, back / play-pause / skip (sent as media keys) and a volume bar; tap again to fade them out. The stock player stays hidden even when the rear screen dims (it used to show its art and title through the lyrics). Songs without lyrics show album art, title and artist in the chosen lyric style instead of the stock player, and skips no longer flash the stock player.
- **Multiple lyric providers** (tick any in Sources): LRCLIB, BetterLyrics (Apple Music TTML), Lyrics+, QQ Music, NetEase Cloud Music, Kugou. All ticked ones are asked at once; word sync beats line sync beats plain text.
- **Romanization** and **translate when there is none** (Google Translate, choice of language), shown under each line in both styles.
- **Code Mirror:** the rear code closes by itself as soon as it's no longer on the main screen (2 scans, or the main screen turning off).
- **Code Mirror:** new rear layout. A gradient in the app's icon colours fills the whole screen, behind the camera too; the app's icon and name sit small at the top left beside the camera; the code fills the rest on a white rounded square. The code-type label is gone. A tap on the rear code no longer closes it (press and hold instead).
- **LRC.RED** lyric provider (word sync, song parts, translations), first in the list.
- Romanization and translation lines fade in and out when turned on or off.
- Smoother rear lyrics: cheaper glow, a cached background, and position corrections eased in.
- Instrumentals from LRCLIB no longer show raw Lyricsfile text.
- **Romanization and translation toggles** in the rear card's controls (also change the app setting).
- **Previous** in the rear card's controls goes to the previous song even mid-song when the player's notification offers "previous item".
- **Hold to show controls** option for the rear card, so a stray touch does nothing; a bar fades in and fills while you hold.
- **Provider priority:** reorder providers with up / down arrows, and choose "Best sync first" (word sync, then line sync, then plain lyrics from any provider) or strict list order.
- **Apple Music style background** remade as a slowly drifting colour gradient from the cover (the rotating cover image left a spinning edge on the left).
- **Black background when dim** option: the rear card fades to black in dim / AOD and fades back on wake.
- **Video titles cleaned for lyric search** ("Song (Music Video) | Artist feat. X" → "Song"), with a looser length match for music videos. Earlier "not found" results are retried.
- **Music apps** list for Rear Lyrics: limit lyrics to chosen players (default: all).

### Changed

- **Telegram posts only new versions:** pushes that don't raise `versionCode` still build but aren't posted; a lower `versionCode` fails the build. `scripts/install-latest.sh` installs the newest CI build over adb.
- **Rear card toggles:** Aa / Translate change at once on the card and send the value shown, so a quick second tap is no longer lost.
- **Code Mirror:** opening KuroMix's own screen counts as leaving the watched app, so the rear code closes at once.
- **Versioning:** the app version now comes from `version.properties` (`versionName`, `versionCode`) instead of `1.0.0-ULTRA-<commit>` and the CI run number. CI builds, APK names and the Telegram post all use it; a manual workflow run can override it for that run, and a `v1.2.0` tag sets the name to `1.2.0`.
- **Rear Screen Mirroring** moved from the dashboard to **Settings → Enable Mirroring**. The Quick Cast tab only shows while it is on.

### Removed

- **HyperIsland / Super Island**: live cards (Charging, Timer, Network, Temperature, Download), the mirror island, the HyperIsland screen, its SystemUI focus-notification hooks and the `hyperisland_kit` dependency.
- The placeholder "Bypass Global Whitelist" switch in Settings (it did nothing).
- Manifest entries for the missing `MediaSessionListenerService`.
- **Google Wallet power-button remap** (Mi Pay double-click → Google Wallet): the dashboard switch, its hooks in Settings, Mi Input, Security Core, NFC, TSM Client and system_server, and those apps' LSPosed scope entries.
- System UI from the LSPosed scope (nothing is hooked there any more).

### Fixed

- **Rear lyrics only appeared while KuroMix was open.** HyperOS's freezer (Greeze) froze KuroMix right after leaving it. A system_server hook now keeps KuroMix out of the freezer.
- With "Use the rear music card" on, KuroMix no longer opens its own rear lyrics screen (it covered the stock card). "Show on rear now" is replaced by "Refresh rear music card" in that mode.
- "Add app" / "Add music app" sheets did not open (they were outside the MiuiX Scaffold).
- **Module status always red** when LSPosed was enabled: it relied on KuroMix being in its own LSPosed scope. The dashboard now also checks with root whether KuroMix's hooks loaded this boot (LSPosed log) and whether it is enabled in LSPosed, and shows "restart scope required" when it is enabled but not loaded yet.

## [KuroMix Update]

### Added

- **Super Island live cards** for Charging, Timer, Network Speed, and Temperature.
  - Each module has a **Split Second** (5s auto-dismiss) or **Always On** mode, selectable per module.
  - **Timer** supports a custom duration picker (minutes + seconds) that restarts the countdown on save.
  - **Timer** is always persistent — no auto-dismiss, regardless of the mode selection.
- **Rear Display mirror island.**
  - Mirroring state is now surfaced as a HyperIsland card instead of a plain notification.
  - The card shows the mirrored app's name and includes a **Stop** action.
  - Falls back to a plain notification if HyperIsland is unavailable.
- **HyperIsland notification section** in the Rear Screen settings screen, showing whether HyperIsland is enabled and explaining the consequence for mirrored apps.
- **GitHub links** in the About screen.
  - Developer, Contributors, and project rows open their respective GitHub pages on tap.
  - Uses `ArrowPreference` so the navigational affordance matches the rest of the app.
- **QS tile gating.** Both Mirror and Unmirror tiles now refuse to act when the mirror module is off, and show a toast: *"Please enable Mirroring in the app"*.
- **`SuperIslandManager.ensureChannel()`** for creating the notification channel at app startup.

### Changed

- **`RootShell.setReplaceMipayProp`** now takes a `Context` and no longer writes `double_click_power_key`. The toggle only flips `persist.kuromix.replace_mipay`; MIUI's own gesture setting is left untouched so disabling can never strand the device on `none`.
- **Mi Pay redirect** now reads `persist.kuromix.replace_mipay` instead of the old `persist.sys.kuromix.googlewallet` property.
- **HyperIsland screen.** Test Events card replaced with a Modules card; Media and Downloads entries removed.
- **About screen scroll.** Removed `fillParentMaxHeight()` from the content column, which was silently cutting off the REFERENCES section.
- **Dashboard.** Media Player entry removed; HyperIsland summary now names its actual modules.

### Fixed

- Notification channel `kuromix_hyperisland` was being created lazily and racing the first `notify()` call, producing `No channel found` errors.
- Focus actions and the close button weren't rendering on the mirror island because `notifyHyperIsland` only attached them for `LIVE_NOTIFICATION_ID` and `DOWNLOAD_NOTIFICATION_ID`. Extended the filter to include the mirror notification id.
- Duplicate close affordance on HyperIsland cards — the icon close works, the big text-button close did not. Removed the text-button close from `addFocusActionsToJson`.

### Removed

- **`RearDisplayService`** — deleted entirely. Rear display persistence is now handled by the LSPosed hook reacting to `persist.sys.kuromix.rear_keepawake`, so the foreground wake-lock service, its 250 ms broadcast loop, and its persistent notification are all gone.
- **`MediaControlTweak`** — removed. The SystemUI hook targeted class names and method signatures from HyperOS 2 that no longer exist on HyperOS 4, and the visual style it applied conflicts with Xiaomi's new Liquid Glass direction.
- **Media Player island** — the Media module has been removed from `SuperIslandManager` entirely.
  - `MediaSessionListenerService` deleted.
  - `LiveMode.MEDIA`, `startMediaUpdates`, `updateMediaIsland`, `addMediaAction`, `performMediaToggle`, `performMediaAction`, and their supporting helpers removed.
  - The `"media"` / `"music"` / `"player"` branches in `parseMode` removed.
  - The media-specific JSON branch in `addFocusActionsToJson` removed.
- **Squiggly Progress toggle** in the Media screen — no longer functional after the tweak removal.
- **Media Player row** in the Dashboard's Modules card.

## [0.1.0] - 2026-09-18

### Added

- Rear display mirroring via Quick Settings tiles.
- Per-app DPI and lens offset configuration.
- Google Wallet remapping for Mi Pay double-click.
- Aggressive background persistence (anti-kill, keep-awake).

### Fixed

- Restart scoped apps logic for SystemUI.

## [0.1.0] - 2026-09-12

### Added

- Initial release.
- Root shell wrapper around libsu.
- Xposed module entry point with HyperOS scope registration.
- Dashboard with module status card and scoped-app restart dialog.
- About screen with device info and project references.
