<div align="center">
  <img src="assets/readme/animelist-logo.png" alt="Animelist logo" width="160" height="160" />
  <h1>Animelist</h1>
  <sub>An open-source media hub for Android phones, tablets, and Android TV.</sub>
  <br />
  <sub>Maintained by <b>Vikas Kumar</b>. Open source under the GPL-3.0 license (see <a href="LICENSE">LICENSE</a>).</sub>
  <p>
    <a href="#download">
      <img src="https://shieldcn.dev/badge/Android-8.0%2B%20%7C%20TV-1c2128.svg?mode=dark&radius=8&font=geist&split=true&height=28&fontSize=13&labelColor=0d1117&labelTextColor=9ca3af&color=1c2128&valueColor=e5e7eb&logo=android&logoColor=34d399" alt="Android 8.0+ and TV" />
    </a>
  </p>
  <p>
    <a href="https://github.com/vikashhkumarr/animelist/releases/download/v1.0.1/animelist-v1.0.1.apk">
      <img src="https://img.shields.io/badge/Download-APK_v1.0.1-2ea44f?style=for-the-badge&logo=android&logoColor=white" alt="Download Animelist APK v1.0.1" />
    </a>
  </p>
  <p><sub>Latest release: <a href="https://github.com/vikashhkumarr/animelist/releases/latest">v1.0.1</a> · or build from source below.</sub></p>
</div>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/divider-dark.svg" />
    <img src="assets/readme/divider-light.svg" alt="" width="100%" />
  </picture>
</p>

### Features


<details>
<summary>Full specs</summary>

- **Categories:** Movies &amp; TV, Anime, Manga, Novels, and Live Sports.
- **Video playback:** Media3 / ExoPlayer supporting HLS, ClearKey-encrypted DASH, MP4, MKV, RTSP, custom request headers, live DVR behind-live indicator, audio/subtitle pickers, intro/outro skips, sleep timer, Picture-in-Picture, and external player handoff.
- **Manga &amp; novel readers:** Manifest-driven chapters, page prefetch and retry tiles, saved reading progress, and customizable novel text view.
- **Library &amp; offline:** Watchlist, Favorites, Continue Watching, History, offline downloads in `Downloads/Animelist/<Title>/`, and one-file JSON backup &amp; restore.
- **Adaptive design:** Single-handed phone UI, widescreen tablet layout, and 10-foot Android TV / Google TV experience with side `NavigationRail`, crisp focus rings, and a Home QR shortcut.
- **Customization &amp; sync:** Material 3 Expressive, Liquid Glass, or Classic styles; Dynamic, Google Default, Gray, and Black/AMOLED themes; Animelist account (email + password, sign-in required) with up to **6 watch profiles** (including Kids Profile), plus built-in two-way sync and discovery for **MDBList**, **SIMKL** (PKCE &amp; TV PIN code), and **Trakt.tv (Beta)**.
- **Safety &amp; diagnostics:** Built-in 18+ content filter (plus `-PsafeOnly=true` safe-only builds), tracker blocking, in-app update checker, and rotating diagnostic logs in `Settings → Diagnostics`.

</details>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/divider-dark.svg" />
    <img src="assets/readme/divider-light.svg" alt="" width="100%" />
  </picture>
</p>

### Sync &amp; Tracker Integrations

All three tracker integrations are grouped under **Settings → Accounts &amp; sync** alongside your Animelist account. Connecting an account automatically syncs your **Watch History**, **Now Watching**, **Watch Later**, **Liked / Favorites**, and **Lists** — and **Sync everything to all apps** transfers your full merged on-device library across every connected service.

| Service | Status | Sign-In | What Syncs &amp; Loads |
| :--- | :--- | :--- | :--- |
| **MDBList** | Supported | PKCE, TV Code, or API Key | Watch History, Currently Watching, Watch Later, Collection/Likes, Rated, User Lists, Liked Lists &amp; Top Lists |
| **SIMKL** | Supported | PKCE (Mobile) &amp; TV PIN Code (TV) | Continue Watching, Watching, Plan to Watch, Recently Watched, On Hold, Dropped, Best &amp; Trending Movies/TV/Anime |
| **Trakt.tv** | **Beta** *(pending production verification)* | OAuth 2.0 PKCE | Watch History, Currently Watching, Watch Later, Favorites/Likes, Collection, Rated, Recommendations, Custom Lists &amp; Trending |

<sub>Animelist uses Trakt but is not endorsed or certified by Trakt.</sub>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/divider-dark.svg" />
    <img src="assets/readme/divider-light.svg" alt="" width="100%" />
  </picture>
</p>

### Download

APK release coming soon. Until the first release is published, build from source below (Android 8.0+, Tablet, and Android TV).

Animelist does not host any copyrighted media. Streams and reading sources come from addons you choose to install and enable.

> **Current status:** Animelist account sign-in (email + password) and cloud sync run on the maintainer's Cloudflare backend. An Animelist account is required to use the app: it opens to the login page, and Home is available after sign-in. Tracker integrations (Trakt, SIMKL, MDBList, AniList) are optional and may need your own client IDs.

### Privacy

An Animelist account is required to use the app. No ads, no trackers. Read the [full Privacy Policy](PRIVACY.md).

- **Local-first storage:** Library, watch progress, downloads, and addon settings live on your device in Room and DataStore.
- **Animelist Account (Required):** Sign-in is required to use the app; your account provides multi-device sync and up to 6 profiles, and each account can only access its own data.
- **External Trackers (Optional):** Connect **MDBList**, **SIMKL**, or **Trakt.tv (Beta)** using OAuth 2.0 PKCE / device PIN flows with no embedded client secrets.
- **Tracker blocking:** Built-in host blocker filters known ad and tracker domains from addon requests and embedded streams.
- **No media permissions spam:** Uses Android's zero-permission Photo Picker for profile avatars and Storage Access Framework for backups and addon imports.

Animelist uses Trakt but is not endorsed or certified by Trakt.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/divider-dark.svg" />
    <img src="assets/readme/divider-light.svg" alt="" width="100%" />
  </picture>
</p>

### FAQ

<details>
<summary><strong>Do I need an account to use Animelist?</strong></summary>
Yes. Animelist opens to the login page and Home, Search, Library, Downloads, Readers, and Playback are available after sign-in. MDBList, SIMKL, and Trakt.tv (Beta) integrations remain optional.
</details>

<details>
<summary><strong>Does turning off Liquid Glass help performance?</strong></summary>
Yes. Switching to Matte / Classic disables live blur shaders on floating bars and menus, reducing GPU overhead on older phones and Android TV boxes.
</details>

### Build from Source

<details>
<summary>Build commands &amp; requirements</summary>

Requires **Android Studio / JDK 17** and **Android SDK 35** (`minSdk 26`, `targetSdk 35`).

```bash
git clone https://github.com/vikashhkumarr/animelist.git
cd animelist

# Run JVM unit tests
./gradlew :app:testDebugUnitTest

# Build Debug APK
./gradlew assembleDebug

# Build Safe-Only Debug APK (18+ filtering locked on)
./gradlew assembleDebug -PsafeOnly=true

# Build R8-minified Release APK
./gradlew assembleRelease
```

See [CONTRIBUTING.md](CONTRIBUTING.md) and [AGENT.md](AGENT.md) for architecture rules and contributor guidelines.

</details>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/readme/divider-dark.svg" />
    <img src="assets/readme/divider-light.svg" alt="" width="100%" />
  </picture>
</p>

<div align="center">
  <a href="https://github.com/vikashhkumarr">
    <img src="https://shieldcn.dev/badge/GitHub-Profile-1c2128.svg?mode=dark&radius=8&font=geist&split=true&height=28&fontSize=12&labelColor=0d1117&labelTextColor=9ca3af&color=1c2128&valueColor=f3f4f6&logo=github&logoColor=f3f4f6" alt="GitHub Profile" />
  </a>
  &nbsp;
  <a href="https://github.com/vikashhkumarr/animelist/issues">
    <img src="https://shieldcn.dev/badge/Issues-Report-1c2128.svg?mode=dark&radius=8&font=geist&split=true&height=28&fontSize=12&labelColor=0d1117&labelTextColor=9ca3af&color=1c2128&valueColor=fbbf24&logo=github&logoColor=fbbf24" alt="Issues" />
  </a>
  <br />
  <br />
  <sub>Animelist is maintained by Vikas Kumar. Open source under GPL-3.0.</sub>
  <br />
  <br />
  <sub>
    <a href="CONTRIBUTING.md">Contributing</a> ·
    <a href="CODE_OF_CONDUCT.md">Code of Conduct</a> ·
    <a href="LICENSE">GPL-3.0</a>
  </sub>
</div>
