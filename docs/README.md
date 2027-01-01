# PhoneTrack user guide

PhoneTrack logs your phone's position and sends it to a server you choose: the [PhoneTrack app for Nextcloud](https://gitlab.com/eneiluj/phonetrack-oc), Nextcloud Maps, or any other web server.

This guide is based on the [original documentation](https://gitlab.com/eneiluj/phonetrack-android/-/wikis/userdoc) by Julien Veyssier. The names and places in the pictures are made up.

* [Getting started](#getting-started)
* [Log jobs](#log-jobs)
* [Configuring a log job](#Pre-configurations-for-types-of-travel)
* [The map](#the-map)
* [Private places](#private-places)
* [Offline maps](#offline-maps)
* [SMS commands](#sms-commands)
* [Settings](#settings)
* [Logging to your own server](#logging-to-your-own-server)
* [If something doesn't work](#if-something-doesnt-work)

## Getting started

### 1. Permissions setting as part of setup

The first time you open PhoneTrack, it asks for these permissions one at a time:

| Question | Recommended Answer | Why |
|---|---|---|
| Location | While using the app, precise | To log where you are |
| Notifications | Allow | To show that it's logging |
| Background location | Yes, then **Allow all the time** | To go on logging when the screen is off |
| Battery optimization | Allow | So Android doesn't hold logging back |

### 2. Connect to Nextcloud

Skip this if you're only logging to [your own server](#logging-to-your-own-server).

<img src="images/account.png" width="240" alt="The account screen">

Open the menu ☰ and tap the account at the top. Then either:

* **With the Nextcloud Files app on your phone:** turn on **Use account from Nextcloud Files app** and choose your account.
* **Without it:** type your server's address, tap **Connect**, and log in on the page that opens.

### 3. Create a session

A *session* is a place on your Nextcloud server where one or more devices share their positions. If you haven't made one on the PhoneTrack web page, tap **New**, then **Create a session**.

### 4. Create a log job and switch it on

<img src="images/new.png" width="240" alt="What you can add"> <img src="images/choose-session.png" width="240" alt="Choosing a session"> <img src="images/job-phonetrack.png" width="240" alt="A PhoneTrack log job">

1. Tap **New**, then **New PhoneTrack log job**.
2. Choose the session. This fills in the server's address and session token.
3. Check the **device name**, which is how this phone appears on the map.
4. Tap **Preconfigured profiles** and choose the one nearest to what you're doing.
5. Tap ✓ to save.
6. In the list, switch the job on.

While any job is on, PhoneTrack shows a notification.

## Log jobs

A *log job* says where to send positions, and how often. You can have several, and switch each on or off by itself: one logging every hour to remember where you've been, say, and another every few seconds for a hike.

<img src="images/list.png" width="240" alt="The list of log jobs"> -- <img src="images/drawer.png" width="240" alt="The menu">

| To | Do this |
|---|---|
| Start or stop a job | Tap its switch, or swipe it right |
| Edit a job | Tap it |
| Delete a job | Swipe it left. **Undo** appears for a few seconds |
| Delete several | Long-press one, tap the others, then tap the bin |
| See its distance and duration | Its ⋮ menu, **Logjob information** |
| See it on the map | Its ⋮ menu, **Map of logjob** (see [The map](#the-map)) |
| Send waiting positions now | Pull the list down |

Under each job, a red number is how many positions are waiting to be sent. They're kept while there's no network. A green number is how many have been sent, if **Show number of synced points** is on in the settings. While a job is on, a target shows whether it has found your position.

### How often it logs

| Setting | What it does |
|---|---|
| **Minimum time** | Seconds between positions |
| **Minimum distance** | Metres to move before logging again |
| **Minimum accuracy** | Positions less accurate than this, in metres, are ignored |
| **Location timeout** | How long to look for a position before giving up, in seconds. It must be less than the minimum time; 0 is no limit. With **Network and GPS**, a network position is used if GPS finds nothing in time, as long as it meets the minimum distance and accuracy |
| **Keep GPS on between fixes** | More accurate, but uses more battery. For minimum times under a minute |
| **Significant motion mode** | Waits until the phone moves before looking for a position. Experimental; not on every phone |
| **Leave out private places** | Positions in your [private places](#private-places) are neither stored nor sent. On unless you turn it off |

With significant motion mode on, two more choices appear:

* **Apply minimum time:** don't log every movement, but at most once per minimum time. This saves battery.
* **Hybrid mode:** log each time the phone moves, and also every so often when it doesn't.

### Other ways to create a job

* **From a logging link:** share a PhoneTrack logging link from another app, and choose **Import PhTrk logging URL**. Or paste it with **Use PhoneTrack logging link** in a job's ⋮ menu. No Nextcloud account is needed.
* **To Nextcloud Maps:** tap **New**, then **New Nextcloud Maps log job**.
* **From quick settings:** add the **New log job** tile to your phone's quick settings.

### Let someone follow you

In a saved PhoneTrack job, choose **Share public PhoneTrack URL** from the ⋮ menu. **Anyone with that link can see this device's positions** without logging in, so be careful who you give it to.

## Pre-configurations for types of travel

<img src="images/presets.png" width="240" alt="The ready-made profiles">

Logging often uses a lot of battery. To use less:

* choose a profile marked **light on battery**, which waits for the phone to move, or **Battery saving profile**, which logs about every five minutes while it does
* raise the minimum time, and leave **Keep GPS on between fixes** off
* set a location timeout, so a weak signal indoors doesn't keep the GPS running

These preconfigurations give you an idea of how you might manage a configuration to balance between batterydrain/storage use and granularity of recorded locations.  

## The map

<img src="images/map.jpg" width="240" alt="Two devices on the map"> -- <img src="images/map-drawer.png" width="240" alt="The map's menu">

There are two maps:

* **A session's map:** open the menu ☰ and tap **Map**. It shows every device in the session, from the server.
* **A log job's map:** in the list, open the job's ⋮ menu and tap **Map of logjob**. It shows only the positions this job has stored on the phone, so it works without a network and for custom jobs too.

<img src="images/job-map.jpg" width="240" alt="A log job's map"> -- <img src="images/job-map-drawer.png" width="240" alt="A log job's map, its menu">

Each device has a marker at its newest position and a line showing where it's been.

**Tap a marker** for its details: when it was there, its latitude and longitude, and its altitude. To show more or less, see **Details on the map** in the settings. From there:

* **Open in maps app** shows the position in another app on the phone, for directions say.
* **Share** sends someone the position: a link to it on OpenStreetMap, which opens in any browser, or just its coordinates.

The buttons, from the top (long-press one to see its name):

| Button | What it does |
|---|---|
| Map source | Choose another map |
| Show my position | Shows where this phone is now |
| Follow my position | Keeps the map on this phone |
| Zoom on all markers | Fits every device on the screen |
| Auto zoom | Does that each time positions arrive |
| Allow rotation | Turn the map with two fingers |

In the map's own menu ☰:

* **Tap a device** to go to it, the **line icon** to hide or show it, or the **phone icon** to change its colour.
* **Phone only:** show only the positions stored on this phone, without asking the server. On a job's map it's always on (greyed out), unless **Whole session** is on. The setting is remembered.
* **Whole session** (a job's map, for a PhoneTrack job): show the rest of the job's session too, from the server. It's off each time the map opens.
* **Set refresh frequency:** how often to look for new positions.
* **Set time filter:** show only the last hours or days. It loads faster than showing everything.
* **Pin map to home screen:** adds a shortcut to this map, as it is when you pin it.

With a long history, the map asks whether to keep loading after about 10,000 points, and stops at about 100,000. A note tells you which dates it's showing if some are left out.

For **OpenCycleMap**, if you don't want the watermark, you can get a free key from [thunderforest.com](https://www.thunderforest.com/). Enter it in the map's ⋮ menu, **Thunderforest key**.

## Private places

Private places keep somewhere out of your history, such as home or work: while you're there, positions are neither stored nor sent. Your history shows you arriving nearby and leaving again, with nothing in between.

<img src="images/places.png" width="240" alt="The list of private places"> <img src="images/place-circle.jpg" width="240" alt="A circle, off to one side of a house"> <img src="images/place-outline.jpg" width="240" alt="Drawing an outline">

To add one, go to **Settings**, **Private places**, and tap **Add a place**. Give it a name, then choose its shape:

* **Circle:** move the map until the circle covers the place, and set the radius with the slider (50 m to 2 km).
* **Outline:** tap the map to put corners around the place; the last corner joins the first. Useful for places that aren't round, such as land along a river.

| To | Do this |
|---|---|
| Move a corner | Touch and hold it, then drag |
| Add a corner along a side | Touch and hold the **+** halfway along it, then drag |
| Delete a corner | Tap it, then **Delete corner** |
| Go back a step | **Undo** |
| Go to where you are | The target button on the map |
| Make more room for the map | Tap the **⌄** bar under the map, or swipe it down. The name and shape hide; the radius slider, or **Delete corner** and **Undo**, stay. Tap **⌃** or swipe up to get them back |

<img src="images/place-outline-hidden.jpg" width="240" alt="The outline, with the name and shape hidden">

Your other places show in grey. To change or delete a place, tap it in the list.

Things to know:

* **Positions near the edge count as inside** if, given their accuracy, they could be inside. A place may keep out a little more than you drew, never less.
* **The centre doesn't have to be your door.** The gap in your history shows the shape of the place, so a circle centred on your house points straight at it. Put it off to one side, or draw an outline.
* **Each log job** leaves private places out unless you turn off **Leave out private places** in its settings.
* **If your phone is lost,** jobs started with the SMS `startlogjobs` command, or created with `createlogjob`, log everywhere, private places too, until they're stopped. The position the phone texts back never leaves anything out.
* **Positions recorded before** you added a place, on the phone and on the server, stay as they are.

## Offline maps

1. Download the region you want, a `.map` file, from [download.mapsforge.org](https://download.mapsforge.org/). The files can be large, so use Wi-Fi.
2. In PhoneTrack, go to **Settings**, **Import Mapsforge offline map tiles file**, and choose the file.
3. On the map, tap the map source button and choose **MapsForge**.

Once it's imported, you can delete the downloaded copy.

## SMS commands

You can text your phone to find it, make it ring, or control logging. This is off until you turn on **Listen to SMS** in the settings. Commands start with a keyword, `phonetrack` unless you change it:

| Text | What the phone does |
|---|---|
| `phonetrack` | Replies with its position, and links to it on a map. If GPS is off or finds nothing within two minutes, it sends the last known position and says how old it is |
| `phonetrack alarm 30` | Rings at full volume for 30 seconds (60 without a number, 600 at most). Send it again to stop, or tap **Stop** on the phone, which works without unlocking it |
| `phonetrack startlogjobs` | Starts every job. Add a job's name to start only that one. Jobs started this way log in [private places](#private-places) and during battery saver too, until they're stopped |
| `phonetrack stoplogjobs` | Stops every job, or the one named |
| `phonetrack createlogjob 60` | Starts a new job in your first session, logging every 60 seconds (10 without a number). It logs in private places and during battery saver too |
| `phonetrack help` | Replies with this list |

<img src="images/sms-commands.png" width="240" alt="The SMS commands, in the settings">

**Who can send commands** decides which numbers are obeyed: your contacts and the numbers you allow (the usual choice), only the numbers you allow, or anyone. Texts from other numbers are ignored without a reply.

<img src="images/allowed-numbers.png" width="240" alt="Allowed numbers, two of them picked from contacts">

To add allowed numbers, open **Allowed numbers** and type a number, or tap **Pick from contacts**. On Android 17 you can pick several contacts at once, and PhoneTrack doesn't need access to all your contacts for it. If a contact has several numbers, you choose which. The contact's name is shown beside the number; names stay on this phone and aren't backed up.

**Stop button for the alarm** is on to begin with. Turn it off if you'd rather nobody holding the phone could silence it; then only another text stops the alarm early. When the phone is locked, the button fills the screen. If you only get a notification, allow PhoneTrack under **Full screen notifications** in Android's special app access settings; tapping the notification stops the alarm too.

> **Choose carefully.** Anyone allowed who knows the keyword can find out where you are. Phone numbers can be faked, so change the keyword to something hard to guess, and avoid **Anyone**. Replies are ordinary texts and may cost money.

## Settings

<img src="images/settings1.png" width="240" alt="Network and logging settings"> <img src="images/settings2.png" width="240" alt="Theme and SMS settings"> <img src="images/settings3.png" width="240" alt="Power and map settings">

| Setting | What it does |
|---|---|
| **Account** | The Nextcloud server you're connected to. You can also get there by opening the menu ☰ and tapping the account at the top |
| **Manage certificates** | The self-signed certificates and unencrypted addresses you've allowed |
| **Location providers** | GPS is the most accurate. Network uses Wi-Fi and phone towers |
| **Private places** | Places kept out of your history. See [Private places](#private-places) |
| **Leave out impossible jumps** | Skips a position if the phone can't have got there in the time since the last one, as when GPS or Wi-Fi is badly off for a moment. If three in a row disagree with the last one, the third is kept. On unless you turn it off |
| **Highest speed** | The fastest believable move: 252 km/h (70 m/s) unless changed. Faster moves are kept if GPS measured about that speed too, as on a flight. Raise it if positions from fast travel are still missing |
| **Highest acceleration** | The hardest believable speeding up: 4 m/s² unless changed |
| **Auto start** | Starts logging when the phone starts, and after the app is updated, for every log job that's on. PhoneTrack asks about it once, when you have a log job on |
| **Low notification importance** | Makes the logging notification less noticeable |
| **Positions kept per job** | How many sent positions stay on the phone. Your server keeps its own copy |
| **Use server color** | Uses your Nextcloud's colour in the app |
| **Respect power saving / offline mode** | Pauses logging during battery saver or airplane mode. Jobs started by SMS log during battery saver all the same. The job list says when battery saver stops logging or limits positions |
| **Send points by bunch of at least** | Waits for several positions before sending, to use less data and battery. Syncing from the job list sends them right away |
| **Wait for a bunch at most** | Sends what's waiting after this many minutes (15 unless changed), even if the bunch isn't full; 0 is no limit. Greyed out unless sending by bunch |
| **Battery optimization** | Should be off for PhoneTrack, or Android may delay logging |
| **Details on the map** | What a tap on a device's marker shows under its name: date and time, latitude and longitude, and altitude, unless changed. Accuracy, speed, bearing, satellites, battery level and user-agent can be added |
| **Space for viewed map images** | How much space cached map images can use; the oldest go first. Downloaded Mapsforge maps are kept until you remove them. |

## Logging to your own server

<img src="images/job-custom.png" width="240" alt="A custom log job">

A *custom log job* sends positions to any web address. Put these placeholders in the address:

| Placeholder | Becomes |
|---|---|
| `%LAT`, `%LON` | Latitude and longitude |
| `%TIMESTAMP` | Time, in seconds since 1970 |
| `%ALT` | Altitude, in metres |
| `%ACC` | Accuracy, in metres |
| `%SPD` | Speed, in metres per second |
| `%DIR` | Direction, in degrees |
| `%SAT` | Number of satellites |
| `%BATT` | Battery level |
| `%UA` | The app's name and version |

For example:

```
https://example.org/log?lat=%LAT&lon=%LON&time=%TIMESTAMP&battery=%BATT
```

* **Use POST method:** write the address in the same way; what follows the `?` is sent as a form instead.
* **Send JSON payload** (appears with POST): sends OwnTracks-style JSON, which OpenHab understands.
* **HTTP login and password:** for a server that asks for basic authentication.

**Test connection** checks that the server can be reached. It doesn't send a position.

## If something doesn't work

| Problem | Try this |
|---|---|
| **It stops logging when the screen is off** | Set location to **Allow all the time** in Android's settings for the app, and check **Battery optimization** in PhoneTrack's. Some phone makers have battery limits of their own |
| **It doesn't start again after a restart** | Turn on **Auto start** |
| **The target never finds a position** | Go outside, raise **Minimum accuracy**, or change **Location providers** to **Network and GPS** |
| **Positions aren't being sent** | Tap **Test connection** in the job. Check **Send points by bunch of at least**, and look for a notification about a certificate |
| **"Unknown certificate"** | Your server's certificate isn't signed by a known authority. Trust it only if the fingerprint matches your server's |
| **"Sending is paused", about HTTP** | The address isn't encrypted. Change it to `https://` if you can |
| **A session is missing** | Pull the list of jobs down to refresh it |
| **SMS commands do nothing** | Check that **Listen to SMS** is on and the sender is allowed. Messages sent over the internet, such as RCS, aren't SMS and don't work |

To see what the app is doing, go to **Settings**, **Activity logs**, and turn them on in the ⋮ menu. Read a log before you share it, in case it contains anything private.

Still stuck? [Report the problem](https://github.com/mstewart14/phonetrack-android/issues), and leave out your server's address, session tokens and positions.
