# Kids Gallery

A locked-down fork of [Fossify Gallery](https://github.com/FossifyOrg/Gallery) for toddlers and young children. The child can look at photos and videos in folders a parent picked, for a limited time a day. They can't delete, edit, move, share or search. A parent can add folders of pictures from the internet by topic.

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
| Online topics | None | Folders of pictures from Pixabay, see below |
| Pinch to change grid size | Off | |
| Folder columns, Photo columns | From the device | Apply in portrait and landscape |
| Loop videos | Off | |
| Keep the child in the app | Off | Kiosk mode, see below |

Settings close as soon as you leave them, and ask for the unlock again next time.

### Folders

- Only ticked folders show. New folders stay hidden until ticked.
- Subfolders are ticked separately.
- The app needs access to **all** photos, so it can list folders to pick from. With "selected photos only" it asks for full access and shows nothing.

### Online topics

A folder of pictures about something the child likes, such as fire trucks. It looks like any other folder and works without internet.

1. Get a free key: sign in at [pixabay.com/api/docs](https://pixabay.com/api/docs/) and copy the key shown there. The app asks for it once.
2. Tap **Add a topic** and type a word. English finds the most.
3. Untick pictures you don't want. **Save** turns on once you have scrolled past all of them. **Other pictures** shows the next batch.

Under **Your topics**, tap a topic to get new pictures or delete it. New pictures replace the old ones, after the same review. To hide a topic without deleting it, untick it under the folders the child can see.

- **Your review is the real guard.** The app asks Pixabay for photos suitable for all ages and drops ones marked AI-generated or low quality, but those marks are Pixabay's own and can be wrong or missing.
- Pixabay is not for children under 13, so do the searching yourself.
- The app goes online only when you search or save. Pictures are at most 1280 px, up to 30 a topic.
- Pictures are not backed up and don't show in other apps. Uninstalling removes them.
- Prefer Unsplash's photos? Its rules don't allow apps like this to download them. Save them from the website into a folder on the phone and tick that folder.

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
| `helpers/Pixabay.kt` | Search and download: fixed safe search, address checks, size limits |
| `helpers/TopicStore.kt` | Topic folders: names, replacing all pictures at once, recovery |
| `helpers/OnlineTopics.kt` | Ties both to the gallery: search cache, key, folder lists |
| `dialogs/ReviewPicturesDialog.kt` | The parent's review |
| `extensions/ParentAuth.kt` | Unlock prompt, number and text prompts |
| `activities/ParentSettingsActivity.kt` | Parent settings |
| `activities/TimeUpActivity.kt`, `assets/timeup.html` | Time-up screen |
| `activities/SimpleActivity.kt` | Clock, badge, pinning for every screen |
| `values/kids.xml` | All new text, English only |

What was cut:

- **Manifest:** only the splash, main, folder, viewer, parent settings and time-up screens are declared. Everything but the splash screen is closed to other apps. There are no filters for opening, picking or editing files, no widget and no boot receiver.
- **Permissions:** read-only media access. Android itself therefore stops the app from silently changing or deleting media. Internet access is there only for online topics.
- **Menus:** the long-press selection, the search field and the viewer's menu are gone. The viewer keeps the slideshow button.
- **Background job:** `NewPhotoFetcher` no longer runs.
- Upstream code behind these stays in the source but can't be reached.

The whitelist (`Config.whitelistedFolders`, `String.isWhitelisted`) is enforced in `MediaFetcher`, in the cached queries in `Context.kt`, when the folder grid is drawn, and in `ViewPagerActivity`.

Online topics are real folders in `noBackupFilesDir/topics`. MediaStore doesn't list them, so `OnlineTopics` keeps them in `Config.includedFolders`, which makes upstream scan them. Don't move them to `filesDir`: Commons treats that as the recycle bin. Pixabay's API rules to keep: cache searches for 24 hours, name Pixabay where results are shown, download pictures instead of linking to them, no mass downloads.

`SimpleActivity.getPackageName()` returns the source package only while `super.onCreate` runs. Otherwise Fossify Commons warns about a "fake version" because the app ID isn't theirs.

### Merging upstream

```sh
git fetch upstream && git merge upstream/main
```

Then check that:

1. `AndroidManifest.xml` gained no activities, receivers, intent filters or permissions.
2. No new menu, button or long-press leads to editing, sharing or settings.
3. New queries for media go through the whitelist.
4. `MediaFetcher` still scans `includedFolders`, or online topics disappear.

### Build and test

```sh
./gradlew :app:testFossDebugUnitTest --tests '*KidsRulesTest' --tests '*OnlineTopicsTest'
./gradlew :app:assembleFossDebug
./gradlew :app:assembleFossRelease   # unsigned without keystore.properties
```

### Release an update

Signing reads `keystore.properties` in the repo root (git-ignored, format in `keystore.properties_sample`). The key itself is kept outside the repo.

1. Raise `VERSION_CODE` and `VERSION_NAME` in `gradle.properties`.
2. Run `./gradlew :app:assembleFossRelease`.
3. Run `adb install -r --user 0 app/build/outputs/apk/foss/release/gallery-<VERSION_CODE>-foss-release.apk`. This keeps the parent settings.

Every update needs the same key. Without it, Android refuses the update, and the app has to be uninstalled and set up again. Keep a backup of both the key and `keystore.properties`.
