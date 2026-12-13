# PhoneTrack for Android

An Android app that logs your phone's position to the [PhoneTrack app for Nextcloud](https://gitlab.com/eneiluj/phonetrack-oc) or to any server of your own.

This is an updated version of [PhoneTrack-Android](https://gitlab.com/eneiluj/phonetrack-android) by Julien Veyssier (eneiluj), and is still in beta. It isn't an official release of the original project, so please report problems [here](https://github.com/mstewart14/phonetrack-android/issues).

## :heart: Thank you

This app exists because of other people's work, shared freely:

* **Julien Veyssier** created PhoneTrack, both this app and the Nextcloud app it logs to, and looked after them for years. The ideas and features at the heart of this app are Julien's. If you find it useful, please [donate to Julien](https://liberapay.com/eneiluj/donate).
* **Stefan Niedermann** and the contributors to [Nextcloud Notes for Android](https://github.com/nextcloud/notes-android), which PhoneTrack-Android grew from.
* **Bartek Fabiszewski**, whose [µLogger](https://github.com/bfabiszewski/ulogger-android) inspired the logging service.
* Everyone who contributed code, reported bugs, or translated the app on [Crowdin](https://crowdin.com/project/phonetrack).

## What this version changes

* **Kotlin:** all of the app's Java code was moved to Kotlin.
* **New screens:** built with Jetpack Compose.
* **Up to date:** targets Android 17, with current libraries.
* **Security:** HTTPS unless you allow otherwise, control over who can send SMS commands, and personal details kept out of logs.
* **Map:** Can load the whole history, not only the newest points.
* **Battery and storage:** battery-light presets, and limits on saved positions and map images.
* **Private places:** keep home, work or anywhere else out of your history.

The [change log](CHANGELOG.md) has the details.

## :robot: How it was made

The changes in this version were primarily **vibe coded** with [Claude Code](https://claude.com/claude-code), using Claude Opus 5.5: the AI wrote the code, directed and tested on a phone by the maintainer. No professional Android developer or security specialist has reviewed it, so use it with that in mind.

The work was guided by these Android recommendations:

| Area | Guidance | In this app |
|---|---|---|
| Structure | [App architecture](https://developer.android.com/topic/architecture/recommendations), [Compose architecture](https://developer.android.com/develop/ui/compose/architecture) | Compose screens, with view models, Room and WorkManager |
| Security | [Security guidelines](https://developer.android.com/privacy-and-security/security-tips), [common risks](https://developer.android.com/privacy-and-security/risks), [network security](https://developer.android.com/privacy-and-security/security-config) | The [security rules](CONTRIBUTING.md#security-rules) for every change |
| Logging in the background | [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) | Logging runs as a location service with a notification |
| Permissions | [Requesting permissions](https://developer.android.com/training/permissions/requesting) | Asked for one at a time |
| Database upgrades | [Room migrations](https://developer.android.com/training/data-storage/room/migrating-db-versions) | Tests check the database upgrades |

How changes are checked:

* **Automatically:** GitHub runs the unit tests (over 200, some using [Robolectric](https://robolectric.org)) and [Android lint](https://developer.android.com/studio/write/lint), where any new warning fails the build. It also checks the libraries for known vulnerabilities with [OSV-Scanner](https://google.github.io/osv-scanner/).
* **By hand:** on a Pixel 6a running Android 17. There are no automated tests of the screens, and other phones and Android versions are mostly untested.

## Features

PhoneTrack can run several *log jobs* at once, each with its own destination and frequency. For example:

* one position an hour, to keep track of where you've been
* one every five seconds, to record a hike and let others follow it live
* one every five minutes, so friends can find you in a city

It can also:

* log to PhoneTrack for Nextcloud, or to any server that accepts HTTP GET or POST requests
* keep positions while there's no network, and send them later
* show the devices of a Nextcloud PhoneTrack session on a map, or one log job's positions straight from the phone, even without a network
* leave private places, such as home or work, out of the history
* answer SMS commands: send the position, sound an alarm, start or stop log jobs, or create one
* start with the phone
* use a dark theme, and [many languages](https://crowdin.com/project/phonetrack) (text new in this version is in English only)

The **[user guide](docs/README.md)** explains how to set it up and use it.

<img src="docs/images/list.png" width="240" alt="The list of log jobs"> <img src="docs/images/job-phonetrack.png" width="240" alt="Editing a log job"> <img src="docs/images/map.jpg" width="240" alt="Two devices on the map">

## Requirements

* Android 8 or newer
* To log to Nextcloud: a [Nextcloud](https://nextcloud.com/) server with the [PhoneTrack app](https://apps.nextcloud.com/apps/phonetrack)

## Install

Download the APK from the [latest release](https://github.com/mstewart14/phonetrack-android/releases/latest).

It installs as a separate app from the original, which is on [F-Droid](https://f-droid.org/packages/net.eneiluj.nextcloud.phonetrack/). Settings, log jobs and saved positions don't carry over.

## Build

You need JDK 17 and the Android SDK.

``` bash
git clone https://github.com/mstewart14/phonetrack-android
cd phonetrack-android
./gradlew assembleDevDebug
```

This builds "PhoneTrack Dev", which installs beside the released app. The APK is in `app/build/outputs/apk/dev/debug/`.

## Contributing

See the [contributing guide](CONTRIBUTING.md), and the [privacy policy](PRIVACY.md) for what the app does with your data.

## License

[GNU General Public License, version 3](LICENSE), like the original.
