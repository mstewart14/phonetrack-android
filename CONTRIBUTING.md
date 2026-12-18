# Contributing guide

## Submitting bug reports

If you find a bug, feel free to [open an issue](https://github.com/mstewart14/phonetrack-android/issues). Please include this information:

### Copy & Paste
    **Android version:** e.g. 16

    **Device**: e.g. Pixel 6a

    **System language**: English (US), German, ...

    **App version:** e.g. 0.2.0 (menu ☰ → About)

    **App source:** GitHub release or self-built

    **Steps to reproduce:**
      1. open the app
      2. click on a log job
      3. use the top left back-arrow
      4. ...

## Adding new features

If you want to contribute on the code, you can fork the project, commit your changes and make a pull request. For bigger features/changes, it's better to first [open an issue](https://github.com/mstewart14/phonetrack-android/issues) and ask whether it's wanted, so you don't put work into something that can't be merged.

## Fork conventions

The original project (gitlab.com/eneiluj/phonetrack-android) hasn't changed
since February 2025; this fork continues from it. Keep the existing code
style (see `.editorconfig`), and don't reformat code you aren't otherwise
changing, so diffs stay reviewable. The rules below come from the
fork's security review.

### Security rules

- **Components are private by default.** Activities, services and receivers
  get `android:exported="false"` unless another app or the system has to
  reach them. A public one checks the intent action and, where the platform
  has one, requires a permission (e.g. `BROADCAST_SMS`).
- **Broadcasts stay inside the app.** Internal broadcasts call
  `intent.setPackage(getPackageName())`; runtime receivers are registered with
  `Context.RECEIVER_NOT_EXPORTED`.
- **No personal data in logs outside debug builds.** Positions, tokens,
  passwords, SMS text, server responses and file paths are only logged inside
  `if (LoggerService.DEBUG)`, which is `BuildConfig.DEBUG`.
- **Encode and clean input.** Values inserted into URLs are URL-encoded;
  file names or paths from other apps are reduced to a plain file name and
  checked to stay inside the target directory.
- **TLS through the platform only.** Connections use the platform TLS stack,
  so `network_security_config.xml` applies everywhere; don't install security
  providers or custom trust managers that bypass it. Redirects never go from
  `https` to `http`.
- **Treat outside intents as hostile.** Extras from other apps (shares,
  launcher intents, results) can be missing or crafted: null-check them and
  don't show or store their content as if it came from PhoneTrack.

### Checks

- `./gradlew lintDevDebug` must pass. Existing issues are recorded in
  `app/lint-baseline.xml`. A new error fails the build; a new warning is
  listed in lint's output and report but doesn't stop the build, so check
  for it. Don't add to the baseline to get a change through — fix
  the warning or suppress it at the line with a reason.
- `./gradlew testDevDebugUnitTest` must pass. Code that parses or builds
  data from outside the app (URLs, login data, shared text) gets a JVM unit
  test in `app/src/test`.

### Translations

The translations come from the original app; text new in this fork is in English only.
A Crowdin project is planned: the setup is in `crowdin.yml` and
`.github/workflows/crowdin.yml`, switched off until the project exists. To keep it ready:

- Put new text in `app/src/main/res/values/strings.xml`, not in the code. Strings that
  mustn't be translated (URLs, keys) get `translatable="false"`.
- When you change what an English string means, or remove it, delete its copies in
  `values-*/strings.xml` in the same pull request, so no outdated translation stays.

### Releases

Set `versionName` and `versionCode` in `app/build.gradle` and give the version a
section in `CHANGELOG.md`. Once that's merged, run `scripts/release.sh build` on
master, try the APK, then `scripts/release.sh publish`. Releases are signed with
a key that isn't in the repository: every update needs that same key.

### Commits

One change per commit, with a message that says what changed and why.
