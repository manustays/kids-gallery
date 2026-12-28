# Kids Gallery

A locked-down fork of [Fossify Gallery](https://github.com/FossifyOrg/Gallery) for toddlers and young children. The child can look at photos and videos in folders a parent picked, for a limited time a day. They can't delete, edit, move, share or search.

App ID `am.abhi.kidsgallery`. The source package stays `org.fossify.gallery` so upstream merges stay simple.

## For parents

**Hold** the gear on the first screen, then unlock with the phone's fingerprint, face, PIN or pattern. The phone needs a screen lock; without one the settings can't be opened.

| Setting | Default | Notes |
|---|---|---|
| Limit daily viewing time | On | |
| Time left now | - | Change today's remaining time |
| Minutes per session | 5 | |
| Second session each day | Off | Doubles the day's time |
| Hours between sessions | 6 | Counted from the end of the first session |
| Folders the child can see | None | Empty until folders are ticked |
| Pinch to change grid size | Off | |
| Folder columns, Photo columns | From the device | Apply in portrait and landscape |
| Loop videos | Off | |
| Keep the child in the app | Off | Kiosk mode, see below |

Settings close as soon as you leave them, and ask for the unlock again next time.

### Folders

- Only ticked folders show. New folders stay hidden until ticked.
- Subfolders are ticked separately.
- The app needs access to **all** photos, so it can list folders to pick from. With "selected photos only" it asks for full access and shows nothing.

### Screen time

- Time counts while a gallery screen is in front, including the folder grid. It stops in parent settings and during the unlock.
- A 3, 2, 1 badge marks the last minutes. Then the time-up screen replaces everything, even a playing video. Closing or force-stopping the app doesn't reset it.
- **Add time** on that screen needs the unlock. While time is up it is also the way back to parent settings: add time first, then hold the gear.
- The count resets at midnight.

### Kiosk mode

Uses Android's screen pinning: Home, Recents and notifications don't leave the app.

- Android shows its own "App is pinned" message each time. Tap **Got it**. If you decline, the app doesn't ask again until it is next opened.
- In the phone's settings, under App pinning, turn on **asking for the PIN before unpinning**. Without it, the child can unpin with Android's gesture.
- After you turn the switch off, the app unpins when you leave parent settings. The phone may lock itself at that point.

### Known limits

- Changing the phone's clock, or a session that ends just before midnight, gets around the limit.
- With kiosk mode off, the child can leave the app.

## For developers

New code:

| File | Purpose |
|---|---|
| `helpers/ScreenTime.kt` | Time rules, pure functions |
| `extensions/ParentAuth.kt` | Unlock prompt |
| `activities/ParentSettingsActivity.kt` | Parent settings |
| `activities/TimeUpActivity.kt`, `assets/timeup.html` | Time-up screen |
| `activities/SimpleActivity.kt` | Clock, badge, pinning for every screen |
| `values/kids.xml` | All new text, English only |

What was cut:

- **Manifest:** only the splash, main, folder, viewer, parent settings and time-up screens are declared. Everything but the splash screen is closed to other apps. There are no filters for opening, picking or editing files, no widget and no boot receiver.
- **Permissions:** read-only media access. Android itself therefore stops the app from silently changing or deleting media.
- **Menus:** the long-press selection, the search field and the viewer's menu are gone. The viewer keeps the slideshow button.
- **Background job:** `NewPhotoFetcher` no longer runs.
- Upstream code behind these stays in the source but can't be reached.

The whitelist (`Config.whitelistedFolders`, `String.isWhitelisted`) is enforced in `MediaFetcher`, in the cached queries in `Context.kt`, when the folder grid is drawn, and in `ViewPagerActivity`.

`SimpleActivity.getPackageName()` returns the source package only while `super.onCreate` runs. Otherwise Fossify Commons warns about a "fake version" because the app ID isn't theirs.

### Merging upstream

```sh
git fetch upstream && git merge upstream/main
```

Then check that:

1. `AndroidManifest.xml` gained no activities, receivers, intent filters or permissions.
2. No new menu, button or long-press leads to editing, sharing or settings.
3. New queries for media go through the whitelist.

### Build and test

```sh
./gradlew :app:testFossDebugUnitTest --tests '*KidsRulesTest'
./gradlew :app:assembleFossDebug
./gradlew :app:assembleFossRelease   # unsigned without keystore.properties
```

### Release an update

Signing reads `keystore.properties` in the repo root (git-ignored, format in `keystore.properties_sample`). The key itself is kept outside the repo.

1. Raise `VERSION_CODE` and `VERSION_NAME` in `gradle.properties`.
2. Run `./gradlew :app:assembleFossRelease`.
3. Run `adb install -r --user 0 app/build/outputs/apk/foss/release/gallery-<VERSION_CODE>-foss-release.apk`. This keeps the parent settings.

Every update needs the same key. Without it, Android refuses the update, and the app has to be uninstalled and set up again. Keep a backup of both the key and `keystore.properties`.
