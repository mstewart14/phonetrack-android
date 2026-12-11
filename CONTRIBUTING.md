# Contributing guide

## Submitting bug reports

If you find a bug, feel free to [open an issue](https://github.com/mstewart14/phonetrack-android/issues). But please provide these information in the comment:

### Copy & Paste
    **Android version:** e. g. 7.1.2 Nougat

    **Device**: e. g. LG G4

    **System language**: English (US), German, ...

    **App version:** e. g. v0.0.6

    **App source:** self-built, project wiki, F-droid ?

    **Steps to reproduce:**
      1. open the app
      2. click on a log job
      3. use the top left back-arrow
      4. ...

## Adding new features

If you want to contribute on the code, you can fork the project, commit your changes and make a pull request. For bigger features/changes, it's better to first [open an issue](https://github.com/mstewart14/phonetrack-android/issues) and ask if this feature is needed or wanted – it would be very disappointing if you add a new cool feature and your pull request will be rejected by some reasons you didn't thought about.

## Fork conventions

The original project (gitlab.com/eneiluj/phonetrack-android) is no longer
maintained; this fork is where development continues. Keep the existing code
style (see `.editorconfig`), and don't reformat code you aren't otherwise
changing, so diffs stay reviewable. The rules below come from the
fork's security review; the IDs (S1, C1, …) refer to its findings.

### Security rules

- **Components are private by default.** Activities, services and receivers
  get `android:exported="false"` unless another app or the system has to
  reach them. A public one checks the intent action and, where the platform
  has one, requires a permission (e.g. `BROADCAST_SMS`). (S1, C1)
- **Broadcasts stay inside the app.** Internal broadcasts call
  `intent.setPackage(getPackageName())`; runtime receivers are registered with
  `Context.RECEIVER_NOT_EXPORTED`. (P1)
- **No personal data in logs outside debug builds.** Positions, tokens,
  passwords, SMS text, server responses and file paths are only logged inside
  `if (LoggerService.DEBUG)`, which is `BuildConfig.DEBUG`. (N4)
- **Encode and clean input.** Values inserted into URLs are URL-encoded;
  file names or paths from other apps are reduced to a plain file name and
  checked to stay inside the target directory. (N3, P2)
- **TLS through the platform only.** Connections use the platform TLS stack,
  so `network_security_config.xml` applies everywhere; don't install security
  providers or custom trust managers that bypass it. Redirects never go from
  `https` to `http`. (A1, N1)
- **Treat outside intents as hostile.** Extras from other apps (shares,
  launcher intents, results) can be missing or crafted: null-check them and
  don't show or store their content as if it came from PhoneTrack. (D1, B3, P3)

### Checks

- `./gradlew lintDevDebug` must pass. Existing warnings are recorded in
  `app/lint-baseline.xml`; new ones fail the build. Don't add to the
  baseline to get a change through — fix the warning or suppress it at the
  line with a reason.
- `./gradlew testDevDebugUnitTest` must pass. Code that parses or builds
  data from outside the app (URLs, login data, shared text) gets a JVM unit
  test in `app/src/test`.

### Releases

Set `versionName` and `versionCode` in `app/build.gradle` and give the version a
section in `CHANGELOG.md`. Once that's merged, run `scripts/release.sh build` on
master, try the APK, then `scripts/release.sh publish`. Releases are signed with
a key that isn't in the repository: every update needs that same key.

### Commits

One change per commit. If it fixes a review finding, name the ID in the
commit message.
