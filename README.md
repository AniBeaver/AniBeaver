<img alt="Profile Banner" src="https://github.com/user-attachments/assets/62da9a63-7197-44cb-9f36-371509dcbe3c" width="100%" />
&nbsp;


AniBeaver is a simple and straight-forward Anime Tracker for Windows, macOS and Linux. Built with Kotlin and Compose Multiplatform (Work in progress).
We strive to build an application which has good user experience, modern and clean UI and allows syncing your data with AniList.

If you want to help build the project (implementation, design, or just giving feedback/ideas) or want to chat with us, feel free to join our [Discord server](https://discord.gg/fknGNDGKJB). Keep in mind that we are currently in the process of building out an MVP, so we might not accept any external code contributions for the time being.

## Quick Overview

With AniBeaver, you can keep track of anime you watched and manga you've read by adding them as Entries. Along with your own rating and custom information like name, year released, studio/author etc, you can filter your entries by custom tags, set your own cover art, etc, track your episode/chapter progress, etc.
By default, Entries are grouped by your current status like "Watching", "Planning" or "Dropped".

Everything from the animation studios to the cover and banner artworks can be automatically ineferred and from the AniList database via a smart Reference feature. Optionally, an entry can have references to multiple seasons of the same series.

With Quick Add, all you have to do is type in an anime name, and a Reference (along with all inferrable information) will be autocompleted. All that's left is to leave your rating, progress/status and Confirm!

AniBeaver is offline-first, which means it is used locally on your computer and never records or uploads your data - only thing it does with the internet is pull data on anime entries for the autofill from AniList.

This is a Beta version. There are plans for more functionality (sync with AniList, better navigation, UI rework, etc) and more compatability (Android, iOS beside Windows, Linux and MacOS support). Please Export from Settings to back-up your entry collection! Just in case. 

Any and all concerns/suggestions with functionality/user experience/potential bugs are welcome in our Discord.


## Experimental AniList library

Open Settings → AniList sync to try a sample review without an account. To use your own anime list with an authorized AniList client, launch with `ANIBEAVER_ENABLE_ANILIST_SYNC=1` and enter the access token in the app, not on the command line. The token is held only while the account screen is open. Loading your list is read-only. You can import missing titles, apply selected incoming progress or status, or confirm individual changes to publish. Refresh the review if either side has changed. There is no automatic sync or deletion. Local tags, artwork, grouping and manual entries are never sent.

## Download a development build

Open [Desktop CI](https://github.com/AniBeaver/AniBeaver/actions/workflows/desktop.yml), select the run for the commit you want, and download the artifact for Linux x86-64, macOS Intel (x86-64), macOS Apple Silicon (arm64), or Windows x86-64. Extract the GitHub ZIP. On Linux or macOS, extract the `.tar.gz` and keep the bundled runtime with the app. On Windows, choose either the `.msi` or `.exe` installer. These are unsigned development builds, and GitHub keeps them for 14 days.

Pull requests, pushes to `main`, and tag pushes build all four targets. To build a topic branch without a pull request, choose **Run workflow** in Desktop CI and select the branch.

## Upgrading from an older AniBeaver

**From 0.3.0 (beta2):** Close the previous version before starting the new one. AniBeaver opens the same library location and upgrades its database automatically; you do not need to export and reimport. Keep a copy of the old database or a JSON export before upgrading if you may need to go back to an older app version.

**If you have a JSON export:** Choose **Settings → Import Entries**, select your file, and review the counts before selecting **Replace Library**. This replaces the current library rather than merging it. Keep a separate export of your current library before replacing it, especially if the preview says a recovery backup is unavailable. Exports from 0.2.0 and 0.3.0 contain library data but not image files. Artwork no longer in AniBeaver's managed images folder may need to be added again.

**If you have a saved `anibeaver.db`:** Close both versions and keep the original files somewhere safe. Copy the saved database to the directory below only if it has no `anibeaver.db`, `anibeaver.db-wal`, `anibeaver.db-shm`, or `anibeaver.db-journal`. If you already opened the new version and are sure it initialized an empty library, move that database and all of its sidecar files to a separate folder before placing the saved copy. An empty library screen is not proof that these files are absent. Never overwrite a populated library; back it up and use the JSON import preview for a deliberate replacement instead.

Don't copy a live SQLite database. If the saved source still has an accompanying `anibeaver.db-wal`, keep it beside the source and use SQLite's `.backup` command to write a consistent copy that includes those writes. Put only that consistent copy in the clean destination, named `anibeaver.db`, then launch AniBeaver.

| Platform | Library directory |
| --- | --- |
| Windows | `%APPDATA%\AniBeaver` |
| macOS | `~/Library/Application Support/AniBeaver` |
| Linux | `~/.anibeaver` |

On desktop, 0.2.0 (beta) used Java's temporary folder, not these directories. If you still have that database, use a copy of it as described above. AniBeaver does not take ownership of temporary files automatically.

## Linux desktop scaling

If the interface is too small or too large, set `ANIBEAVER_UI_SCALE` from `0.5` to `4` before launching. For example, `ANIBEAVER_UI_SCALE=0.75 ./AniBeaver` makes the interface smaller and `ANIBEAVER_UI_SCALE=1.5 ./AniBeaver` makes it larger. On Linux, whole-number overrides scale the JVM window; fractional overrides scale Compose content without rounding. Explicit Java settings (`-Dsun.java2d.uiScale=…` or `-Dsun.java2d.uiScale.enabled=false`) take priority.

Without an app override, AniBeaver uses the focused monitor's scale at startup on Hyprland when `xwayland:force_zero_scaling` is enabled and `hyprctl` can report the scale. Otherwise it leaves the default unchanged. `QT_SCALE_FACTOR` is not used.

On Hyprland, AniBeaver also corrects XWayland window sizing when the optional `xprop` utility confirms that Hyprland manages the app's X display. This is separate from UI scaling and does not change compositor settings or replace an existing `_JAVA_AWT_WM_NONREPARENTING` setting.

## Roadmap

You can view our detailed roadmap and feature progress on our [GitHub Project Board](https://github.com/AniBeaver/AniBeaver/projects).

**Current action items:**
- [x] Base app setup (Compose Multiplatform)
- [x] Create general navigation (different pages)
- [x] Add Anime entries (title, genre, year, tags, ...) — entry creation popup modal
- [ ] Autocomplete Anime entries with data fetched from AniList API
- [x] Remove Anime entries
- [x] Edit Anime entries

## Tech Stack

- Kotlin (Multiplatform)
- JetBrains Compose Multiplatform
- Ktor (HTTP client)
- kotlinx.serialization (JSON serialization)
- AniList API (GraphQL)
- Material 3 design system

## Contributing

We welcome contributions of all kinds! To get started, check out our [GitHub Project Board](https://github.com/AniBeaver/AniBeaver/projects) for ongoing tasks, or join our [Discord server](https://discord.gg/fknGNDGKJB) for discussions.

---
Licensed under the GPLv3 license.  
Copyright (c) 2026 KaiFireborn, darius-it, MatejMinar-jpg
