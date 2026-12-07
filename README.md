# MediaGrab

An Android app for downloading public **TikTok** and **Pinterest** videos and images, built for video editors and content creators. Batch downloads, a media library, and a download manager in one app.

- Kotlin, Jetpack Compose (Material 3), Room, OkHttp, Coil
- Android 8.0 (API 26) and newer
- No account, no ads, no analytics. Everything stays on the device.

> Only download content you have the right to use. Respect creators' copyright and the terms of TikTok and Pinterest. Private, removed or login-only posts cannot be downloaded.

## Features

| Area | What it does |
| --- | --- |
| TikTok | Single videos and photo posts. Clean (no-watermark) and HD versions when available. Shows thumbnail, creator, duration, resolution and size before downloading. |
| Pinterest | Pin videos, images (original resolution), GIFs and multi-page story pins. `pin.it` short links work. |
| Batch | Paste many links or a whole chat message, import a `.txt` file, mixed platforms, automatic duplicate detection, select all or some, export the list of completed downloads. |
| Download manager | Active / Queued / Completed / Failed / History tabs, pause, resume (HTTP Range), cancel, retry, automatic retry with back-off, concurrency limit (1-6), Wi-Fi-only mode, background downloads with a notification, storage usage and low-storage warning. |
| Media options | Quality presets, MP4 video, audio extraction to M4A (no re-encoding), image conversion to JPG / PNG / WebP, custom file-name templates, folders by platform and type, custom save folder. |
| Library | Search, filters (type, platform, favorites, collection), sorting, collections, tags, favorites, in-app preview, metadata viewer (resolution, duration, FPS, bitrate, EXIF), share multiple files, open or edit in another app, copy path, bulk rename, bulk delete. |
| Smart features | Clipboard link detection (opt-in), share-to-app from TikTok / Pinterest, duplicate prevention, automatic file cleanup, presets, statistics dashboard. |
| Look | Dark and light themes, six accent colors, skeleton loaders, animated progress. |

### How downloading works (and its limits)

TikTok and Pinterest have **no public download API**. MediaGrab reads the same public information their web pages expose:

1. TikTok: the data embedded in the public video page. If that fails, the public `tikwm.com` resolver is used as a fallback (your TikTok link is sent to that service in that case).
2. Pinterest: the public pin endpoint, then the data embedded in the pin page, then Open Graph tags.

These are not official APIs. Either site can change its pages or block requests at any time, and downloads may then fail until the app is updated. That is a property of this approach, not something an app can fully prevent. Error messages say what went wrong.

## Project layout

```
app/src/main/java/com/mediagrab/downloader/
  model/      Plain data types (platforms, media info, enums)
  network/    HTTP client, link parser, TikTok and Pinterest extractors
  download/   Queue manager, download engine, storage (MediaStore / folder picker),
              image conversion and audio extraction, notifications, foreground service
  data/       Room database and settings
  ui/         ViewModel, theme, reusable components
  ui/screens/ Home, Batch, Downloads, Library, Settings
.github/workflows/
  android-build.yml     Debug + Release APKs on push, PR, tag and manual run
  android-release.yml   Signed APK attached to a GitHub Release
```

UI, download management and networking are separate packages; the UI only talks to `MainViewModel`, which talks to `DownloadManager` and `MediaResolver`.

## Build it yourself

You need JDK 17 and the Android SDK (platform 35). Android Studio sets both up.

```bash
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease     # app/build/outputs/apk/release/app-release.apk
./gradlew testDebugUnitTest   # unit tests
```

Without signing credentials the release APK is signed with the auto-generated debug key, so it still installs for testing. For a properly signed release see [Release signing](#release-signing).

## GitHub Actions

### 1. Push the project to GitHub

```bash
git add .
git commit -m "Add MediaGrab"
git push origin main
```

### 2. Builds that run automatically

`android-build.yml` runs on:

| Trigger | When |
| --- | --- |
| Push to `main` | every push |
| Pull request | opened, updated or reopened |
| Version tag | pushing a tag that starts with `v`, e.g. `git tag v1.0.0 && git push origin v1.0.0` |
| Manual | **Actions** tab > **Android Build** > **Run workflow** |

Each run: sets up JDK 17, the Android SDK and a cached Gradle, runs the unit tests, builds the **Debug** and **Release** APKs, and uploads both. The run stops with a red X if compilation or tests fail.

### 3. Download the APKs

1. Open your repository on GitHub and click the **Actions** tab.
2. Click the latest **Android Build** run.
3. Scroll to the **Artifacts** section at the bottom of the run page.
4. Download `MediaGrab-debug-apk` or `MediaGrab-release-apk` (each is a zip containing the `.apk`).
5. Unzip and copy the APK to your phone, then open it. Android will ask you to allow installing from your file manager or browser the first time.

Artifacts are kept for 30 days.

### Release signing

A release APK you want to publish or update over time must be signed with **your own key**. Do this once:

**Create a keystore** (keep this file and its passwords safe; if you lose them you can never update the app under the same signature):

```bash
keytool -genkeypair -v -keystore release.jks -alias mediagrab \
  -keyalg RSA -keysize 2048 -validity 10000
```

**Convert it to text** so it can be stored as a secret:

```bash
base64 -w 0 release.jks > release.jks.base64     # Linux
base64 -i release.jks | tr -d '\n' > release.jks.base64   # macOS
```

**Add four repository secrets**: GitHub repo > **Settings** > **Secrets and variables** > **Actions** > **New repository secret**.

| Secret name | Value |
| --- | --- |
| `KEYSTORE_BASE64` | the full contents of `release.jks.base64` |
| `KEYSTORE_PASSWORD` | the keystore password you chose |
| `KEY_ALIAS` | `mediagrab` (the alias from the command above) |
| `KEY_PASSWORD` | the key password you chose |

Never commit `release.jks` or the passwords. `.gitignore` already excludes keystore files.

Once the secrets exist, `android-build.yml` also signs the Release APK with your key for pushes, tags and manual runs. Pull requests never receive the secrets and always get a debug-signed release APK.

### Publishing a release

1. In GitHub, open **Releases** > **Draft a new release**.
2. Create a tag such as `v1.0.0` (the app version becomes `1.0.0`; the version code is calculated from it).
3. Click **Publish release**.

`android-release.yml` then builds the release APK, signs it with your secrets, verifies the signature, and attaches `MediaGrab-1.0.0.apk` to the release. If you left the release description empty, release notes are generated automatically. You can also start it by hand from **Actions** > **Android Release** > **Run workflow** with an existing tag.

If a secret is missing the workflow fails immediately and tells you which one.

## Permissions

| Permission | Why |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Download media and wait for Wi-Fi |
| `POST_NOTIFICATIONS` | Download progress and completion notifications (Android 13+) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | Keep downloads running when the app is in the background |
| `WRITE_EXTERNAL_STORAGE` (Android 9 and older only) | Save into Movies / Pictures / Music |

On Android 10 and newer files are saved with MediaStore, which needs no storage permission. Choosing a custom folder uses the system folder picker.

## License

No license file is included yet. Add one before accepting contributions.
