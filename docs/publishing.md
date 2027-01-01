# Builds and releases

| Version | Where | Differences |
|---|---|---|
| Full | GitHub, F-Droid | - |
| Google Play (`-Pplay`) | Google Play | No video download, no "Donate" group, no check for updates |

- **Video download:** Google Play [lists it as a violation](https://support.google.com/googleplay/android-developer/answer/9888072) when an app saves copyrighted content without permission.
- **Donation link:** the [payments policy](https://support.google.com/googleplay/android-developer/answer/9858738) forbids links to other ways to pay, also in the store listing. It names exceptions for tips, but not clearly for a Ko-fi link. So the Google Play version has no link. CI fails if the link, the cup of Ko-fi or the downloader is in that build.
- **Check for updates:** a store does this itself. F-Droid gets the same APK as GitHub, so there the app looks at its installer and hides the check. CI fails if the check is in the Google Play build.
- One signing key signs both versions, if the key is also set in the Play Console. An installed GitHub version can then update from Google Play, and the reverse.

## Release

1. A pull request to `main` raises `versionCode` and `versionName`, and adds `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (at most 500 characters).
2. After the merge, CI builds both versions, signs them and makes the tag `v<version>`. This is a development version.
3. Install that APK on a TV box and test it: `gh run download <run> --name luftspiel`.
4. Publish the tested files:

   ```bash
   gh workflow run apk.yml --ref v<version>
   ```

   Always give `--ref`. The workflow makes the GitHub release and sends the bundle to the internal test track of Google Play. The step to the public track is a button in the Play Console. The store listing (texts and pictures) has no track: the workflow updates it for everybody. If only Google Play fails, start "Re-run failed jobs".

GitHub keeps a build for 90 days. After that, publish a new version. Do not use a `skip ci` marker: it also skips the tag.

## Usage statistics and crash reports

- `Telemetry.kt` sends usage to Umami and crashes to GlitchTip, only after a yes. Keep the Drunik privacy notice (section 21), the copy in `docs/privacy.md` for older releases and the Play Data safety form in sync with those fields.
- **Read the numbers in Umami:** each message is a page view. The page tells what is new, and the page title is the model.

  | Question | Where |
  |---|---|
  | Devices on a day | Views of that day |
  | Devices in a month | Views of `/month` and `/new` in that month, added |
  | New devices | Views of `/new` |
  | How often a device uses the app | All views of a month, divided by the devices in that month: days of use |
  | Devices of each model | Page titles, with the filter `/month` and then `/new`, added. Without a filter: days of use of each model |

  "Visitors" for more than one day is not the number of devices, because a message has no ID. Only devices with a yes are in these numbers. A device counts as new again after "off" and "on", or a new installation.
- The release build has the ID of the Umami website and the address (DSN) of the GlitchTip project. Both are public in each APK, so they are not secrets. A debug build has none and writes the statistics to the log. To test the whole way, build with `-PumamiUrl=… -PumamiWebsite=… -PglitchtipDsn=…`.
- A crash report of a release has the real names of classes and functions, but R8 changes the line numbers. To get them back, build the tag with `./gradlew assembleRelease` (add `-Pplay` for a report from Google Play). Then run `retrace app/build/outputs/mapping/release/mapping.txt report.txt`, a tool of the Android command-line tools. The file name in the report, `r8-map-id-…`, must be the same as `pg_map_id` in the mapping file.
- In the GlitchTip project, keep "Scrub IP addresses" on: the privacy policy depends on it.

## Google Play: once, by hand

1. Declare the [trader status](https://support.google.com/googleplay/android-developer/answer/17594752) of the account, before 2027-02-01.
2. Create the app in the Play Console with the package ID `ren.lav.luftspiel`, as a free app. Neither can change later.
3. Replace the app signing key with the own key, before the first upload: "Protected with Play" > "Manage Play app signing" > "Change key". Google makes a key of its own by default, and [allows the change](https://support.google.com/googleplay/android-developer/answer/9842756) only until the first release to open testing or production.
4. Upload the first bundle (`play/luftspiel-play.aab` of the build) to the internal test track. The API accepts uploads only after this.
5. Fill in the forms under "App content":

   | Form | Answer |
   |---|---|
   | Privacy policy | [Luftspiel privacy policy](https://drunik.be/privacy/luftspiel#luftspiel), [necessary for each app](https://support.google.com/googleplay/android-developer/answer/10144311). Change it when the app uses other data. The setup dialog and Settings > Privacy link to the same section |
   | Data safety | "App interactions" (purpose: analytics), and "Crash logs" and "Diagnostics" (purpose: app functionality). Each is collected, not shared, optional, and encrypted in transit. A user can ask for deletion |
   | [Foreground services](https://support.google.com/googleplay/android-developer/answer/13392821) | One entry with a video link for each type in the manifest: only "connected device" from version 1.3.2. Declare only a type that the code uses |
   | Content rating, target audience, ads, sign-in details | The app has no ads and no account, and is not for children |
   | Government, financial features, health | None. Google asks for these forms also when the answer is "none" |

   The help pages name no form for "Display over other apps". If the upload page asks for a reason: the app opens itself when a sender starts, and Android 10 and later allows this only with that permission.
6. Fill in the store listing with the files of `fastlane/metadata/android/en-US`.
7. Turn on Android TV: "Advanced settings" > "Form factors" > "Add release type". Google then checks the [TV quality rules](https://developer.android.com/docs/quality-guidelines/tv-app-quality). At least one TV screenshot must show the current version.
8. Create a service account in Google Cloud and invite it in the Play Console with the permission to release to test tracks and to change the store listing. Its JSON key is the repository secret `PLAY_KEY`. Without this secret, CI skips Google Play.
9. After the first public version, set the repository variable `PLAY_RELEASE_STATUS` to `completed`.

## F-Droid: once

F-Droid builds the full version from the tag. The recipe `metadata/ren.lav.luftspiel.yml` goes to [fdroiddata](https://gitlab.com/fdroid/fdroiddata) as a merge request. The build files hold the checksum and the build date of OpenSSL, so F-Droid can compare its build with the released APK. The two must be the same, byte for byte. CI builds the full version before the Google Play version for that reason: 1.0.0 had the other order, and its `classes.dex` differs from a clean build. So 1.0.1 is the first version for F-Droid.
