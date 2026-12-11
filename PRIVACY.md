# PhoneTrack Privacy Policy

PhoneTrack doesn't collect any personal data for its developers or anyone else.
It contains no analytics, advertising or crash reporting. It's free software,
so you can check this by reading the source code or asking someone to do it.

## Where your data goes

- **Your Nextcloud server.** If you connect a Nextcloud account, sessions are
  synchronised with the server you choose, and log jobs send your positions to it.
- **Other servers you set up.** A custom log job sends your positions (and, if
  the address asks for them, battery level, speed and so on) to the server you
  enter. That server's privacy policy applies.
- **Map providers.** When you look at the map, map images are downloaded from
  the provider you pick (OpenStreetMap, OpenTopoMap, CyclOSM, Thunderforest or
  Esri). Like any website, the provider sees your IP address and which area you
  are looking at. Offline maps don't contact anyone.
- **SMS.** If you turn on SMS commands, PhoneTrack replies by SMS to accepted
  senders, and a position request sends your position to the person who asked.

## What stays on the phone

- Positions waiting to be sent, and up to 10,000 recent positions per log job
  (you can change this), so the map can show them.
- Your log jobs, sessions, settings and the app's own log.
- Map images you have viewed, and offline map files you import.

### Android backup

Android's backup (to your Google account, or to a new phone) includes log jobs,
stored positions, session tokens and settings. It leaves out the Nextcloud
password, custom jobs' passwords, the Nextcloud Files account link, login
cookies and viewed map images. Offline map files go to a new phone but not to
the cloud backup.

## Permissions

* **Location** (precise, approximate and background) is used to record your
  position while log jobs are enabled, and to show it on the map.
* **Notifications** show that logging is running and report problems.
* **Foreground service, wake lock and exact alarms** keep logging going at the
  interval you set while the screen is off.
* **Ignore battery optimisations**: PhoneTrack asks once, so Android doesn't
  stop logging. You can say no, and change it later in Settings.
* **Start at boot** restarts enabled log jobs after the phone restarts.
* **Internet and network state** send positions, and wait for a connection
  when there isn't one.
* **Receive SMS, send SMS and read contacts** are used for SMS commands: to
  receive them, reply, and check whether the sender is in your contacts. Only
  messages starting with your keyword are processed.
* **Accounts** lets the Single Sign-On library use the account from the
  Nextcloud Files app.

Offline map files are imported with the system file picker, so PhoneTrack
doesn't need permission to read your storage.
