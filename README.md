# KuroMix

**KuroMix** is an advanced HyperOS enhancement utility designed to unlock the full potential of Xiaomi devices with dual displays (like Xioami 17 Pro/Pro Max).

Combining **Root-level shell access** with an **LSPosed/Xposed module**, KuroMix bridges the gap between official limitations and a truly "global" user experience.

---

## 🚀 Key Features

### 📺 Intelligent Rear Display Mirroring (Quick Cast)
*   Turn on **Settings → Enable Mirroring** to get the Quick Cast tab and the Mirror tiles.
*   **Global App Mirroring:** Unlike the stock "Subscreen" restricted list, KuroMix allows you to mirror **any** installed application to the rear display.
*   **Precision Layouts:** Customize per-app **DPI** and **Lens Offsets** to ensure content is perfectly framed around camera lenses.
*   **Soft Wake Persistence:** A specialized background service that keeps the rear display alive using high-frequency wake broadcasts and CPU wake locks, preventing aggressive system sleep.

### 🎤 Rear Lyrics
*   **In the stock music card:** live lyrics replace the rear screen's own music player, so paging, AOD, the clock and the home gesture stay native. Tap the lyrics to see the stock player's controls for 5 s. Without the hook, KuroMix opens its own rear lyrics screen instead.
*   **Two styles:** word-by-word **Karaoke** on a gradient from the cover art, and an **Apple Music**-style view with spring motion, distance blur and a moving blurred cover.
*   **Formats:** LRC, Enhanced LRC, TTML (Apple), YRC (NetEase), QRC (QQ, decrypted), LRCLIB's word-timed Lyricsfile, plain text, and Flyme-style status-bar lyrics.
*   **Music apps:** lyrics follow whatever is playing, or only the players you pick.
*   **Stays live in the background:** the System Framework hook keeps HyperOS's app freezer (Greeze) from freezing KuroMix, so lyrics keep updating after you leave the app.
*   **Sources:** on-device cache → your lyrics folder (`Artist - Title.ext`) → [LRCLIB](https://lrclib.net) (can be turned off).

### 📱 Code Mirror
*   **Wallet & bank codes on the rear screen:** open a QR code, boarding pass or barcode in Google Wallet (or any app you add: banks, airlines…) and it appears on the rear screen at full brightness, clear of the camera, so it can be scanned. Codes that refresh are followed.
*   **Screenshot-protected apps:** apps in KuroMix's LSPosed scope have `FLAG_SECURE` cleared so their codes can be read. Only apps you put in scope are affected.
*   **Share to rear:** share any screenshot or photo of a code to KuroMix.

### 🛡️ Aggressive Background Persistence
*   **Process Anti-Kill:** Hooks HyperOS `ProcessPolicy` to whitelist KuroMix and your mirrored apps from being frozen or killed by the system's aggressive battery management.
*   **Home Guard:** Prevents the sub-screen launcher from interrupting your mirrored apps.

---

## 🛠️ Requirements

*   **Device:** Xiaomi device running **HyperOS** or **MIUI** (Optimized for dual-display devices).
*   **Access:** **Root Access** (Magisk / KernelSU / APatch).
*   **Framework:** **LSPosed** (or compatible Xposed framework).

---

## 📦 Installation & Setup

1.  **Install the APK** and open the KuroMix app.
2.  **Grant Root Access** when prompted (or tap the status card in the dashboard to retry).
3.  **Enable the Module** in LSPosed Manager.
4.  **Configure Scope:** Ensure the following are checked in the LSPosed scope for KuroMix:
    *   KuroMix itself (com.kuromify.kuromix) — optional, the dashboard also detects the module through root
    *   System Framework (android)
    *   Back display (com.xiaomi.subscreencenter) — Rear Lyrics music card, AOD guard
    *   Google Wallet (com.google.android.apps.walletnfcrel) and your bank apps — Code Mirror
5.  **Reboot your device.**
6.  For Rear Lyrics and Code Mirror, open their screens from the dashboard and grant notification access / the accessibility service (or use **Grant with root**).
7.  Use the **Restart Scoped Apps** (↻) button in the KuroMix dashboard after making changes to avoid full reboots.

---

## 📜 Credits & References

*   **UI Toolkit:** [Miuix KMP](https://github.com/compose-miuix-ui/miuix) by YuKongA.
*   **Root Shell:** [libsu](https://github.com/topjohnwu/libsu) by topjohnwu.
*   **Lyrics:** [LRCLIB](https://lrclib.net). **Barcodes:** [ZXing](https://github.com/zxing/zxing).
*   **Inspiration:** ZHITool and HyperCeiler for their pioneering work on HyperOS modification.

---

## ⚖️ Disclaimer

KuroMix is a powerful system modification tool. Use it at your own risk. The developer is not responsible for any damage, data loss, bricked devices resulting from the use of this software or even losing Mixue Coupon Code.

---

## 🔗 Automation

`kuromix://lyrics/show`, `kuromix://lyrics/hide`, `kuromix://lyrics/reload`, `kuromix://close`, `kuromix://code?text=…&format=QR_CODE` (any ZXing format name).

## 🏷️ Versioning

The version lives in [`version.properties`](version.properties). Every push to master builds the APKs, but only a push that raises `versionCode` is posted to Telegram; raise it by 1 (and change `versionName` when you like) in the commit you want to ship. A push that lowers `versionCode` fails, because Android won't install a lower one over a higher one.

To build once with another version, run the **Build APK** workflow by hand (Actions → Build APK → Run workflow) and fill in its version fields. Pushing a tag such as `v1.2.0` builds a GitHub release named `1.2.0`.

### Install a build without Telegram

With the phone connected over adb and the [GitHub CLI](https://cli.github.com) logged in:

```sh
scripts/install-latest.sh            # newest master build
scripts/install-latest.sh --debug    # its debug APK
scripts/install-latest.sh <run id>   # a specific Actions run
```

It downloads the APK from GitHub Actions (same signing key as the Telegram builds) and installs it with `adb install -r`.
