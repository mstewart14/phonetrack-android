# Change Log
All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](http://keepachangelog.com/)
and this project adheres to [Semantic Versioning](http://semver.org/).

## 0.6.0 – 2027-01-01

### Added
- the job list says when the phone's Battery Saver stops logging or limits positions, so gaps in a
  track are explained
- positions the phone can't have reached are left out: those needing more than 252 km/h (70 m/s) or
  an acceleration over 4 m/s². Moves as fast as GPS measured, as on a flight, are kept. Settings,
  Logging changes both limits, or turns it off

### Changed
- log jobs share their positions: GPS comes on about as often as for the fastest job alone, and slower
  jobs keep the same positions. A slower job's position may be early or late by up to half the
  fastest job's minimum time
- jobs that wait for significant motion no longer wake the phone after each interval to see if it
  moved, and wait out their interval after a search that finds nothing

### Fixed
- jobs started by SMS (a lost phone) keep logging when Battery Saver is on and the setting "Respect
  power saving mode state" would stop them; startlogjobs also wakes jobs that setting had stopped
- startlogjobs and stoplogjobs reply when no job has the name sent, and startlogjobs says how many
  jobs were already on; before, the reply was "0 logjobs" either way
- the Brazilian Portuguese replies to startlogjobs and stoplogjobs include the number of jobs
- logging stopped by Battery Saver or airplane mode, as set, no longer says the location permission
  is missing

## 0.5.0 – 2026-12-19

### Added
- map: tap a device's marker to open its position in another maps app, or to share
  a link to it or its coordinates
- map: Settings, Details on the map, chooses what a marker's details show. To begin with it's the date
  and time, latitude and longitude, and altitude; speed, battery level and the rest can be added back
- SMS commands: when GPS is off or finds nothing, the phone replies with its last known position and
  how old it is, instead of only saying it failed
- SMS commands: while the alarm rings, a Stop button, which shows over the lock screen and needs no
  unlocking; Settings, Stop button for the alarm, turns it off
- with a log job on and Auto start off, PhoneTrack asks once whether to start logging when the phone
  restarts; before, logging stopped at a restart with nothing to show it

### Fixed
- map: a marker's details, when left open, are those of its newest position; they were one behind
- with GPS and network, a network position used because GPS found nothing in time now has to meet the
  job's minimum accuracy and distance; before, positions kilometres off could be logged

## 0.4.0 – 2026-12-18

### Added
- Wait for a bunch at most (Settings, with "Send points by bunch of at least" on): points are sent
  after this many minutes even if the bunch isn't full; 15 unless changed, 0 for no limit as before

### Changed
- syncing from the job list sends all waiting points, also those waiting for a bunch
- "Map source" and the Auto start description are in English in every language: the old translations
  no longer matched

### Fixed
- a failed upload is retried every five minutes while tracking is on, not just once

## 0.3.0 – 2026-12-13
Updating upgrades the app's data: going back to 0.2.0 means clearing the app's data first.

### Added
- private places: leave home, work or anywhere else out of the history (Settings → Private places).
  A place is a circle, or an outline drawn on the map whose corners can be dragged, added and
  deleted; the controls under the map slide away to make room. Positions that could be inside one, given their accuracy, are neither stored nor sent.
  Each log job can keep them instead. Jobs started or created by SMS log everywhere, in case the
  phone is lost
- map: each log job has a map of its own, with only the positions stored on this phone (custom
  jobs too); a Whole session switch adds the rest of its session
- map: a Phone only switch on the session map shows only this phone's positions, without the
  server
- SMS allowed numbers: pick them from your contacts, several at once on Android 17, with their
  names shown; names aren't backed up

### Changed
- the job menu's map item is now "Map of logjob" and opens that job's map
- map: zooming to the devices stops where the map still has images (no more blank map)

### Security
- the build gets only Nextcloud's Single Sign-On library from JitPack

## 0.2.0 – 2026-12-11
The first release of this fork. It installs as an app of its own, beside the original
PhoneTrack; Android 8 or newer.

### Added
- battery-light presets for log jobs
- log jobs: a Test connection button
- SMS commands: choose who can send them (contacts, listed numbers or anyone), and a help command
- settings: how many sent positions each job keeps (10,000 by default), the space for viewed map
  images, and battery optimization
- map: device colours are saved on the server, for every app that shows them
- log jobs: export positions to GPX (this run, the last 24 hours, the last 7 days or everything on
  the phone), saved with the system file picker

### Changed
- rewritten in Kotlin, with new screens (Jetpack Compose); targets Android 17
- connections are HTTPS only, unless allowed for an address; self-signed certificates can be pinned
- the map loads the whole history, or that of the time filter, instead of a number of points
- the Activity log keeps its newest 10,000 lines and is shared as a file
- an alarm set off by SMS rings for 10 minutes at most
- start-up permission questions come one at a time
- logging starts again after an app update
- About names this version's maintainer and links to this repository and to the original app

### Fixed
- with a Nextcloud Files account, the map only ever got the newest 1,000 points per device
- long position texts weren't sent, as in most non-Latin alphabets
- spaces in session and device names
- the alarm volume stayed up if the app was killed during an SMS alarm
- map images could make the app too big for Android to back it up

### Security
- passwords, tokens and positions stay out of the system log, and passwords out of backups
- asks before logging in to a server other than the one typed
- only the system can deliver SMS commands to the app

## 0.1.0 – 2020-06-25
### Changed
- apply new design (like NC Notes and NC Files)
[#206](https://gitlab.com/eneiluj/phonetrack-android/issues/206) @stefan-niedermann

## 0.0.19 – 2020-06-22
### Added
- ability to import MapsForge files from anywhere and store them in app data
- display device history in map (local+remote data), able to toggle and filter history
[#199](https://gitlab.com/eneiluj/phonetrack-android/issues/199) [#134](https://gitlab.com/eneiluj/phonetrack-android/issues/134) @tgc12 @Valdnet
- option to be able to rotate the map
- export local logjob points to GPX

### Changed
- update OsmDroid to 6.1.6 which fixes display bug and brings MapsForge v5 compat
[#183](https://gitlab.com/eneiluj/phonetrack-android/issues/183) @Valdnet
- improve main sidebar layout
- display NC account avatar in sidebar
- use color gradient everywhere
- remove 'read contacts' permission finally not necessary for SSO
- update SSO lib to 0.5.1

### Fixed
- fix logging with keepGpsOn which was stopped after getting the first point
[#197](https://gitlab.com/eneiluj/phonetrack-android/issues/197) @DavidMndz @huste
- get rid of takisoft stuff and fix some resources to be able to update gradle
- map sidebar display with lots of devices
- keep map sidebar device list scroll state on data update

## 0.0.18 – 2020-04-13
### Added
- system to fix buggy GPS chips time results
[!10](https://gitlab.com/eneiluj/phonetrack-android/-/merge_requests/10) @quite
- logjob config presets (bike, walk, drive, battery, max presicion)
[#184](https://gitlab.com/eneiluj/phonetrack-android/issues/184) @tmannn.24

### Changed
- increase zoom margin in map
[#177](https://gitlab.com/eneiluj/phonetrack-android/issues/177) @huste
- improve LoggerService, drop requestSingleUpdate, use requestLocationUpdates
[#179](https://gitlab.com/eneiluj/phonetrack-android/issues/179) @jgoerzen @roydenyates
- remove passive location provider which was not properly used

### Fixed
- min accuracy field was hidden with sigMotion mode enabled
[#172](https://gitlab.com/eneiluj/phonetrack-android/issues/172) @manuquadrat
- multiple fixes in logjob edition form validity checking

## 0.0.17 – 2020-01-26
### Added

### Changed
- rewrote logger service to radically improve battery life by making it possible to add timeouts
[#132](https://gitlab.com/eneiluj/phonetrack-android/issues/132) @sserkez @Simon\_Garfunkel @Shamp0o @larsfp
- min Android version 4.1 => 4.3
- big improvements around SMSs (timeouts, error responses)
- allow to use and log to session shared with 'me'
[#103](https://gitlab.com/eneiluj/phonetrack-android/issues/103) @markussvn

### Fixed
- now possible to log in if PhoneTrack is not installed on Nextcloud instance
[#160](https://gitlab.com/eneiluj/phonetrack-android/issues/160) @ghost1
- multiple sms listeners running for same sender
- URL validator in settings
[#166](https://gitlab.com/eneiluj/phonetrack-android/issues/166) @huste

## 0.0.16 – 2020-01-03
### Changed
- new launcher icon background
[!8](https://gitlab.com/eneiluj/phonetrack-android/merge_requests/8) @stefan-niedermann

## 0.0.15 – 2019-12-29
### Fixed
- significant motion sensor presence check
- bug when using big numbers for point grouping
[#155](https://gitlab.com/eneiluj/phonetrack-android/issues/155) @Valdnet

## 0.0.14 – 2019-12-29
### Added
- start/stop SMS commands to toggle a specific logjob
- add login/password fields to custom logjobs (basic HTTP auth)
[#144](https://gitlab.com/eneiluj/phonetrack-android/issues/144) @TRS-80
- custom logjobs now able to send JSON payload
[#144](https://gitlab.com/eneiluj/phonetrack-android/issues/144) @TRS-80
- compatibility with OpenHab
[#144](https://gitlab.com/eneiluj/phonetrack-android/issues/144) @TRS-80
- new options to respect power saving mode and offline/airplane mode
[#153](https://gitlab.com/eneiluj/phonetrack-android/issues/153) @amo13
- new option to group point sending to reduce data usage
[#151](https://gitlab.com/eneiluj/phonetrack-android/issues/151) @jangop

### Changed
- bump SSO lib to 0.4.1, working with Nextcloud Files dev
[#140](https://gitlab.com/eneiluj/phonetrack-android/issues/140) @jancborchardt
- adapt background location permission to Android 10 (Q, sdk 29)
- remember last used logjob settings for new ones
[#152](https://gitlab.com/eneiluj/phonetrack-android/issues/152) @florom

### Fixed
- get color when it's compacted
- session creation with special characters
[#136](https://gitlab.com/eneiluj/phonetrack-android/issues/136) @florom
- URLencode GET parameters

## 0.0.13 – 2019-09-29
### Added
- notification when SMS position is sent
- signed release apk production when pushing to release branch
- significant motion mixed mode to record on every motion and also with an interval
[#109](https://gitlab.com/eneiluj/phonetrack-android/issues/109) @MarkLi
- passive location provider setting
[#112](https://gitlab.com/eneiluj/phonetrack-android/issues/112) @helium314
- crosshair under logjob switch, helps to know if at least a point was logged since last activation
[#108](https://gitlab.com/eneiluj/phonetrack-android/issues/108) @markussvn
- new logjob type to log to Nextcloud Maps!

### Changed
- improve CI script
- use minimum distance in significant motion mode
[#109](https://gitlab.com/eneiluj/phonetrack-android/issues/109) @MarkLi
- refresh info dialog on resume and when new point is logged
[#113](https://gitlab.com/eneiluj/phonetrack-android/issues/113) @markussvn
- ask deletion confirmation when trying to delete active logjob
[#114](https://gitlab.com/eneiluj/phonetrack-android/issues/114) @markussvn
- change duration format to hh:mm:ss
[#108](https://gitlab.com/eneiluj/phonetrack-android/issues/108) @markussvn
- logjob edition is now a form

### Fixed
- LoggerService crash on Android <= 4.3 because of unsafe signMotion disabling
[#111](https://gitlab.com/eneiluj/phonetrack-android/issues/111) @florom
- update username in drawer when resuming
- clear sessions just after disabling SSO, update logjob items to make map icon appear/disappear
[#87](https://gitlab.com/eneiluj/phonetrack-android/issues/87) @Valdnet
- bad device name encoding (crash with spaces) on Android <= 6
[#83](https://gitlab.com/eneiluj/phonetrack-android/issues/83) @GURKE
- logjob item buttons alignment
[#115](https://gitlab.com/eneiluj/phonetrack-android/issues/115) @Valdnet
- bug when going to the map without selecting a session
[#116](https://gitlab.com/eneiluj/phonetrack-android/issues/116) @Valdnet
- bug when setting invalid frequency value in map
[#117](https://gitlab.com/eneiluj/phonetrack-android/issues/117) @Valdnet

## 0.0.12 – 2019-07-25
### Added
- new logjob mode: only log if there was a significant move
[#76](https://gitlab.com/eneiluj/phonetrack-android/issues/76) @creywood
[!3](https://gitlab.com/eneiluj/phonetrack-android/merge_requests/3) @creywood
- accuracy circle
[#61](https://gitlab.com/eneiluj/phonetrack-android/issues/61) @creywood
[!4](https://gitlab.com/eneiluj/phonetrack-android/merge_requests/4) @creywood
- now able to receive commands by SMS
(send back location, alarm, startlogjobs, stoplogjobs, createlogjob)
[#17](https://gitlab.com/eneiluj/phonetrack-android/issues/17) @ShareTheKnowledge
- map shortcuts
[!5](https://gitlab.com/eneiluj/phonetrack-android/merge_requests/5) @creywood
- option to get server color
- Nextcloud Maps logjob (not visible for the moment)

### Changed
- format distance in info dialog
[#88](https://gitlab.com/eneiluj/phonetrack-android/issues/88) @markussvn
- enable/disable ability to refresh logjob list layout depending on network availability
- organize settings with categories
- update libs and cert4android
- cleaner logs
- improve map buttons, transparent background

### Fixed
- SSO is now working with all Android versions
- bug with EditTextPreference after theme change
- mapsforge is available right after accepting storage permission
[#102](https://gitlab.com/eneiluj/phonetrack-android/issues/102) @Valdnet
- use local icons instead of system ones
[!6](https://gitlab.com/eneiluj/phonetrack-android/merge_requests/6) @AndyScherzinger
- cert4android crash when accepting certificate

## 0.0.11 – 2019-05-14
### Added
- web login
- SSO login (only on Android 9, 8 and 4 for the moment)
- get device colors from server in map view
[#58](https://gitlab.com/eneiluj/phonetrack-android/issues/58) @markussvn
- ability to create a remote session
- more information/stats in info dialog
- option to reset logjob stats when activated
- map button on logjob list item
[#72](https://gitlab.com/eneiluj/phonetrack-android/issues/72) @markussvn
- option to reduce notification importance
[#64](https://gitlab.com/eneiluj/phonetrack-android/issues/64) @wiktor-k

### Changed
- make dark theme really black
[#53](https://gitlab.com/eneiluj/phonetrack-android/issues/53) @mapcar
- show complete date if now today in map view
[#57](https://gitlab.com/eneiluj/phonetrack-android/issues/57) @markussvn
- use the only session for new PT log jobs if there is only one
[#59](https://gitlab.com/eneiluj/phonetrack-android/issues/59) @markussvn
- update gradle version
- set notification channel
- improved network check
- sync sessions when cert4android gets ready even if it's redundant
- use phone model name as default log job device name
- avoid slashes in log URL, replaced by dash
[#46](https://gitlab.com/eneiluj/phonetrack-android/issues/46) @syntron
- bring marker to front when selected in side menu
[#71](https://gitlab.com/eneiluj/phonetrack-android/issues/71) @markussvn
- if there is only one session, use it for map view
[#59](https://gitlab.com/eneiluj/phonetrack-android/issues/59) @markussvn
[#73](https://gitlab.com/eneiluj/phonetrack-android/issues/73) @markussvn
- when asking for map view, remember last selected session and preselect it
[#59](https://gitlab.com/eneiluj/phonetrack-android/issues/59) @markussvn
[#73](https://gitlab.com/eneiluj/phonetrack-android/issues/73) @markussvn
- session title in map action bar
- marker z-index order by timestamp
[#71](https://gitlab.com/eneiluj/phonetrack-android/issues/71) @markussvn
- improve some icons

### Fixed
- reset last sync error when sync succeeds
[#62](https://gitlab.com/eneiluj/phonetrack-android/issues/62) @markussvn
- sort device name in map sidebar
[#57](https://gitlab.com/eneiluj/phonetrack-android/issues/57) @markussvn
- keyboard behaviour in logjob edition and map
[#63](https://gitlab.com/eneiluj/phonetrack-android/issues/63) @Valdnet
- logger service starts even if OS location is disabled
[#70](https://gitlab.com/eneiluj/phonetrack-android/issues/70) @markussvn
- pressing back in settings now applies app color correctly
[#34](https://gitlab.com/eneiluj/phonetrack-android/issues/34) @Valdnet
- apply logjob minimum accuracy change while running
[!1](https://gitlab.com/eneiluj/phonetrack-android/merge_requests/1) @creywood

## 0.0.10 – 2019-03-11
### Changed
- allow min distance == 0
[#48](https://gitlab.com/eneiluj/phonetrack-android/issues/48) @makuser
- add two flavors, normal and dev, just changes the app icon and ID to install both side by side

### Fixed
- fix speed display in map, convert m/s to km/h
[#49](https://gitlab.com/eneiluj/phonetrack-android/issues/49) @Valdnet

## 0.0.9 – 2019-03-01
### Added
- translations for fastlane descriptions

### Changed
- use another api entry to get map positions, now uses login creds, now shows all sessions
[#38](https://gitlab.com/eneiluj/phonetrack-android/issues/38) @olivier.revelin
- send multiple positions by bunch of 200
[#43](https://gitlab.com/eneiluj/phonetrack-android/issues/43) @florom
- get rid of butterknife
- bump to androidx
- update cert4android
- CI : keep debug apk only

### Fixed

## 0.0.8 – 2019-02-02
### Added
- option to choose app primary color

### Fixed
- crash when getting new sessions while having ones from <=0.0.6
- crash when stopping logginService without calling startForegroundService on Android>=8
- make all UI strings translatable
[#23](https://gitlab.com/eneiluj/phonetrack-android/issues/23) @Valdnet
- avoid loading animation when synced automatically launched
[#31](https://gitlab.com/eneiluj/phonetrack-android/issues/31) @Valdnet
- put units in map popups
[#32](https://gitlab.com/eneiluj/phonetrack-android/issues/32) @Valdnet
- avoid double session sync when getting back from settings
[#28](https://gitlab.com/eneiluj/phonetrack-android/issues/28) @Valdnet
- change session order in UI
[#24](https://gitlab.com/eneiluj/phonetrack-android/issues/24) @Valdnet

## 0.0.7 – 2019-01-28
### Added
- new map feature : watch a session's devices on a map (works with public sessions only)
- map features : show my position, follow me, autozoom, zoom on markers, change tile provider
- able to load tiles from local mapsforge v4 files in /osmdroid/\*.map
- lots of translations (thank you guys)

### Changed
- send multiple point in one request if more than 5 points
- get rid of useless class CloudSession
- less margins in drawer menus
- DBLocation now includes User-agent
- replace URL by link or address in strings
- unified theme accross the app parts

### Fixed
- logjob edition session selection : only show my sessions (not the shared ones)
- get rid of float, now using double
- use cert4android in webTrackService
[#11](https://gitlab.com/eneiluj/phonetrack-android/issues/11) @temrix
- don't update sessions if not necessary when syncing
- fix some icon's color for old android versions
- fix permission requests
- fix Android 6.0 problem with theme changing
[#5](https://gitlab.com/eneiluj/phonetrack-android/issues/5) @Valdnet
- fix info dialog which was not using an up-to-date logjob
[#13](https://gitlab.com/eneiluj/phonetrack-android/issues/13) @Valdnet
- wait 5 seconds when connectivity is back before launching syncService
- remove useless ok button for list select dialog
- map setFrequency field forced to number

## 0.0.6 – 2019-01-11
### Added
- add logjob option to keep gps on between fixes
[#8](https://gitlab.com/eneiluj/phonetrack-android/issues/8) @roydenyates

### Changed
- change behaviour of logjob edit : back=cancel, menuSaveIcon=save
[#6](https://gitlab.com/eneiluj/phonetrack-android/issues/6) @Tobiasff3200
- show session selection dialog when creating phonetrack logjob
[#8](https://gitlab.com/eneiluj/phonetrack-android/issues/8) @roydenyates
- removed splashscreen

### Fixed
- no more double sync on startup
[#5](https://gitlab.com/eneiluj/phonetrack-android/issues/5) @Valdnet

## 0.0.5 – 2019-01-09
### Added
- compatibility with API>=16
[#5](https://gitlab.com/eneiluj/phonetrack-android/issues/5) @Valdnet
- log job fields restrictions

### Changed
- if app is running, launch position sync when network becomes available
- use takisoft fixed preferences
- link to F-Droid in README

### Fixed
- update deprecated network change tracking

## 0.0.4 – 2019-01-05
### Fixed
- color of dialogs buttons
- logjob info dialog
- icon in f-droid
- generate mipmap png for api<=25

## 0.0.3 – 2018-12-19
### Added
- in PT log job : share -> create public share on server and get share URL

### Changed
- improve PT logging URL parsing

## 0.0.2 – 2018-12-14
### Added
- info dialog for log jobs
- translations
- fastlane app descriptions (en and fr)

### Changed
- design improvement

## 0.0.1 – 2018-12-12
### Added
- new app !

### Fixed
- the world
