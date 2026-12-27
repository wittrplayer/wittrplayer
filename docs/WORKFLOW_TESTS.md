# Workflow tests

The unit tests and the device tests check one thing at a time. The workflow tests look for faults that only show when settings and real
sequences of use come together: a run plays through several days in the life of one kind of user, with random settings and random
trouble, and checks after every step that certain rules still hold.

This page says how a run works, how to start one, how to replay one, and how to add a persona.

## In short

```
./gradlew :workflow:run --args="--runs 1-30 --personas commuter --android 8,11,17"
```

- A **run** has a number. The number decides everything that is random: the settings, the podcasts, the order of the day and the trouble.
  The same number replays the same run on any PC.
- A **persona** is a kind of user, written as code: what they follow, which settings they might choose, and what their day looks like.
  The first one is the Commuter.
- The **rig** is everything else: the fake podcast server, the emulators, the trouble, the rules and the reports.

## The parts

| Part | Where | What it is |
|---|---|---|
| The rig | `workflow/` | A program for the PC, in Kotlin. It is a Gradle module of its own and no part of the app |
| The workflow build | build type `workflow` of `app/` | The app as a debug build with the app ID `com.wittrplayer.app.workflow`, so a run can never touch an installed WittrPlayer or its data |
| The hook | `app/src/workflow/` | The one piece of test code inside the app, see below. It is in the workflow build only |

Nothing is added to what users install: the `debug` and `release` builds do not contain `app/src/workflow`, and the rig is not an
Android module at all.

### The hook

The rig has to know what the app holds: the database, the settings, the files and what is on screen. The hook (`RigHook`) answers that
over a socket on the device itself (port 47836, for the device alone), which the rig reaches with `adb forward`. It **only reads**. It has three questions: `ping` (is the
main thread alive), `ui` (the Compose nodes of every window, with their places on screen, and any word that is broken over two lines) and
`state` (every table of the database, the settings, the files with their sizes, the free storage, and `ui`).

Everything the rig *does* to the app, it does from outside, the way a user or Android would: taps and swipes (`adb shell input`), the
headset button (a media key), the commands of Android and of the emulator for the network, the clock, calls and restarts.

There is no other hook. In particular the app has no clock of its own for tests: the rig moves the clock of the emulator.

## How a run works

1. **Plan.** From the run number the rig draws the settings, the podcasts and the days of the persona, and the trouble that is mixed in.
   The plan is a list of steps in plain words, and it is written to the run's folder before anything starts.
2. **A clean start.** The rig starts the emulator it needs (and makes it first, if it is missing), removes the workflow build with its
   data, installs it again, sets the clock, and starts the fake podcast server for this run.
3. **Steps.** Each step is one thing a user does ("play the first episode of My Episodes"), or one piece of trouble ("the internet
   drops"). After every step the rig waits until the app has come to rest, reads the state and checks every rule.
4. **Report.** A run that breaks no rule passes. A run stops at the first broken rule, because what comes after it is no longer the run
   that the number describes. The exception is the rule about looks (rule 10): a broken word spoils nothing that follows, so the rig
   takes a screenshot, reports each such fault once, and the run goes on. It still counts as failed.

A run ends in one of three ways: `PASS`, `FAIL` (a rule was broken) or `RIG` (the rig could not carry the run out, for example because
a tap did not land; this says nothing about the app).

### Random, and still the same every time

Only the run number and the persona go into the random choices: not the time of day, not the PC, not the version of Android and not the
screen size. So run 17 of the Commuter is the same story on Android 8 and on Android 17, and on a second PC. Which device a run uses
follows from its number as well (see "Devices"), unless the command says otherwise.

What cannot be the same every time is timing: how long a download takes, when Android runs a job. The rig waits for the app to come to
rest instead of waiting a fixed time, and the rules are written so that they hold at rest.

### The fake podcast server

The rig brings its own server, which runs on the PC for the length of a run. The emulator reaches it at `10.0.2.2`, which is the PC as
seen from an emulator, so the traffic takes the real network path of the device: when the rig turns Wi-Fi or mobile data off, the server
is out of reach, as the internet would be.

- The podcasts are made up: titles, episodes and notes come from word lists in the rig. There is no real feed address anywhere.
- The audio is a tone, made by the rig, a minute or two long and a few hundred kilobytes.
- The server can add episodes to a feed, remove them, move a feed to a new address (permanently), fail (an error answer), hang (no
  answer) and answer slowly. It writes down every request with its time, which is how the rig knows what the app fetched while the phone
  was on mobile data.

No run uses the internet. The emulators are started without a name server, so they find no host but the fake server. The first start of
the app, with its welcome, happens with the network off: after the welcome the app would otherwise subscribe to its starter podcast,
which is a real one.

### Time

A run covers several days in minutes:

- The rig sets the clock of the emulator forward ("a night passes", "a week passes") and then tells Android that the app's waiting jobs
  are due, without overriding their conditions: a podcast update that waits for Wi-Fi still waits for Wi-Fi.
- Episodes are short, and to finish one the persona skips forward until the end is near, as a user in a hurry would.
- After a restart of the emulator the rig sets the clock again at once, because an emulator takes the time of the PC when it starts.
- The dates in a run are therefore later than today's, by the days that passed in it.

### Trouble

Mixed in at random, each one a step of its own:

| Trouble | How the rig does it |
|---|---|
| The internet drops and returns | Wi-Fi and mobile data off, and on again |
| From Wi-Fi to mobile data, and back | Wi-Fi off with mobile data on. Android then reports a connection with a data limit. Back on Wi-Fi, newer versions of Android have to be told once to join the emulator's network again |
| The app is killed | The process is killed, as Android does when memory is short. Not "Force stop" |
| The phone restarts | The emulator restarts |
| A day or a week passes | The clock moves forward |
| A feed fails, hangs or moves | The fake server does it |
| Storage is nearly full | Two large files fill the storage of the emulator until about 30 MB is free as the app sees it, which is less than the app's minimum, and are removed later. The first file leaves room to spare and the second is measured, because storage that is full to the last byte is another fault, one the app cannot survive: its database can no longer be written |
| Storage is completely full | The app is closed, the storage is filled to the last byte (as root where the image has it), and the app is opened: it has to say that the storage is full. Then the space is freed and the app is opened again. In about a third of the runs |
| The headset goes between two episodes | The signal is sent several times around the end of an episode. Nothing may play afterwards |
| A phone call takes the audio | The emulator rings, the call is taken and ended |
| A headset connects or disconnects | The signals that Android sends for it, and the headset's button as the key a wired headset sends (`input keyevent 79`). After the app has started anew, the rig expects nothing of the button until something has played: Android sends the button only to an app that has played, and the app has no media button receiver, by choice |
| The screen rotates | Android's rotation setting |
| The text size changes | Android's text size setting |

### Slow mode

Some runs are slow on purpose, to catch faults that a fast PC hides. In a slow run the fake server answers late and sends slowly, the
emulator's network is set to a slow mobile connection, and the device is kept busy so that the app gets less of the processor. Whether a
run is slow follows from its number (about one in four), or `--slow all` / `--slow none` decides.

## The rules

Checked after every step, on the state at rest:

1. **Protected.** A protected episode is never deleted automatically: its file stays until the persona deletes it.
2. **Position.** A saved position never jumps back or restarts by itself. Known and allowed: an episode that is finished starts over
   when it is played again.
3. **Limits.** Downloads stay within "How many new episodes to download", "Downloads to keep per podcast" and "Delete episodes older
   than", with the podcast's own settings before the general ones. The exceptions are the documented ones: the episode in the player,
   episodes that wait in Up next, unplayed episodes the user downloaded, protected episodes, and a podcast whose last update failed.
4. **Files.** Nothing shows as downloaded that is not complete on disk, and no file is left behind without an episode.
5. **Lists.** My Episodes and Up next never lose or duplicate an entry without a user action. Known and allowed: a finished episode
   leaves My Episodes, and so does an automatic download whose file is deleted.
6. **Alive.** No crash, no freeze, and no download that stays stuck for good.
7. **Mobile data.** Nothing is downloaded over mobile data when the settings say Wi-Fi only, and nothing streams over it without the
   user's yes.
8. **Playing.** Only one thing plays at a time, and playback pauses when it should: for a call, and for a headset that disconnects when
   the setting says so.
9. **Settings.** A setting shown on screen is the setting the app applies. The rig chooses every setting on the Settings screen and on
   the podcast's own settings screen, reads back what the screen then shows, and the other rules judge the app by what was chosen there.
10. **Screen.** No word is broken in the middle, and nothing is hidden behind the mini player, at the run's text size.

A rule lives in `workflow/src/main/kotlin/.../Rules.kt` and gets the state before the step, the state after it and what the rig knows
about the run (the settings chosen, what the user did, what the server served).

## Devices

The rig makes its own emulators if they are missing, with the standard Android tools (`sdkmanager`, `avdmanager`), so the same devices
exist on any PC:

| Name | Android | System image | Screen |
|---|---|---|---|
| `wf-a8-phone`, `wf-a8-small` | 8 (API 26) | `system-images;android-26;default;x86_64` | phone: 1080 x 2400 at 420 dpi. small: 320 x 640 at 160 dpi |
| `wf-a11-phone`, `wf-a11-small` | 11 (API 30) | `system-images;android-30;default;x86_64` | the same two |
| `wf-a17-phone`, `wf-a17-small` | 17 (API 37.0) | `system-images;android-37.0;google_apis_ps16k;x86_64` | the same two |

The phone is made from the device profile `pixel_6` and the small one from `Nexus 4`, each with the screen of the table. All have 2 GB
of memory, 4 processor cores, 2 GB of storage and a hardware keyboard, so that the on-screen keyboard does not cover what a step needs.
They start without a window, without sound and with their data wiped. These are the images of `docs/TEST_EMULATORS.md`; none has the Play
Store, which the rig needs, because it sets the clock and kills the app as the system would.

Which device a run uses follows from its number: the version of Android in turn (8, 11, 17) and the size in turn (phone, small), among
those the command allows. `--device <serial>` uses a device that is already running instead, for CI.

## Starting runs

```
./gradlew :workflow:run --args="--runs 1-30 --personas commuter --android 8,11,17"
```

| Option | Meaning | Without it |
|---|---|---|
| `--runs 1-30` or `--runs 4,9,17` | The run numbers | required |
| `--personas commuter` | Which personas, separated by commas | all |
| `--android 8,11,17` | Which versions of Android | all three |
| `--sizes phone,small` | Which screen sizes | both |
| `--slow some` | `some` (by run number), `all` or `none` | `some` |
| `--parallel 3` | How many emulators at once | 3 |
| `--days 5` | Fewer days, for a short run | the persona's own |
| `--device emulator-5554` | Use this running device and make none | make and start emulators |
| `--out <folder>` | Where the reports go | see "Settings of the PC" |

The command builds the workflow build first (the `play` flavour; `-Pworkflow.flavour=foss` takes the other). While it runs it keeps the PC awake, and lets it sleep again when it ends, also when it is
stopped with Ctrl+C. It does not change any power setting: it asks the system to stay awake for as long as the rig itself lives.

### Replaying a run

The same command with one number, and with the device the first run had if it matters:

```
./gradlew :workflow:run --args="--runs 17 --personas commuter --android 11 --sizes small --slow all"
```

The summary of every run prints this line, ready to copy.

### How long a run takes

A run of the Commuter, five days and about 140 steps, takes 15 to 20 minutes on the phone size and 20 to 30 minutes on the small size
or in slow mode, on a PC that runs three emulators at once. Thirty runs take about three hours. Most of the time goes into reading the
screen after every step, so a faster PC gains little, and more emulators at once gain more.

## Reports

Each run writes a folder `<out>/<persona>-<number>-a<android>-<size>/`:

- `plan.txt`: the run number, the persona, the device, slow or not, the settings chosen, the podcasts, and every step.
- `steps.txt`: every step as it happened, with the time it took.
- for a failure: `failure.txt` (the rule that was broken and what the rig saw), `screen.png`, `state.json` (what the hook answered),
  `server.txt` (what the app asked the server) and `logcat.txt`. A fault in looks has its own screenshot, `looks-1.png` and so on,
  taken when it was seen.

`<out>/summary.txt` lists all runs with pass or fail, the broken rule, the time taken and the command to replay.

Reports hold only made-up podcasts and the paths of the emulator. They hold no feed address of a real podcast, no folder path of the PC
and no e-mail address: the rig writes paths relative to the run's folder, and the app in a run has never seen real data.

## Settings of the PC

In `local.properties` (which is not in git), or as environment variables:

| `local.properties` | Environment | Meaning | Without it |
|---|---|---|---|
| `sdk.dir` | `ANDROID_HOME` | The Android SDK | required |
| `workflow.out` | `WITTR_WORKFLOW_OUT` | Where the reports go | `build/workflow` in the repository |
| `workflow.avdHome` | `ANDROID_AVD_HOME` | Where the emulators live | Android's own place |

## What a second PC needs

- This repository, and what building the app needs: a JDK 21 and the Android SDK.
- From the SDK: `platform-tools`, `emulator`, `cmdline-tools` and the three system images above. The rig installs missing images with
  `sdkmanager`; the licences of the SDK have to be accepted once by hand (`sdkmanager --licenses`).
- Hardware acceleration for the emulator, as for any emulator.
- Memory: three emulators run at once and each takes about 3 GB. `--parallel 1` or `2` suits a smaller PC.
- Nothing else: no Python, no other tool.

## When a rule fails

1. Replay the run. A fault that comes back with the same number is real; one that does not is a matter of timing, in the rig or in the
   app, and worth a second and third replay.
2. Decide where the fault is. The rig is at fault when the step did not do what its words say (a tap that missed, a wait that was too
   short), or when a rule is stricter than the specification. Fix those in the rig.
3. A fault of the app goes to the owner with the run number, what a user would see, how often it happened, and how serious it looks.
   The rig does not work around it.

Faults of the rig that looked like faults of the app, and what the rig does about them now:

- An emulator that has just started shows "Pixel Launcher isn't responding" over the app, and the dialog takes the taps. The rig turns
  Android's own error dialogs off (`hide_error_dialogs`). A freeze of the app is still found, in Android's log.
- With the storage completely full `uiautomator dump` cannot write its file. The rig reads the screen with `exec-out` to `/dev/tty`.
- Android now and then does not deliver a tap ("Input event injection failed" in the log), more often on a slowed device. Steps that
  check the effect of one tap try it a second time; a button that does nothing still fails.
- A search in a list that fails says how far the list was scrolled, as `v` (down) and `^` (up) with the place and the end.

## Adding a persona

A persona is one file in `workflow/src/main/kotlin/.../personas/`, such as `Commuter.kt`:

1. Make an object that implements `Persona`: a `name`, `podcasts(random)` (how many podcasts the server makes up for it) and
   `plan(random, podcasts, days)`, which returns the steps of the run, the settings first. Draw every choice from the `random` that is
   handed in and from nothing else, or the run cannot be replayed.
2. Build the days from the steps that exist in `Steps.kt` ("play", "headset button", "mark played", "a night passes" and so on). A step
   is planned before the run starts, so where it needs an episode it carries a number drawn for the plan and takes the episode at that
   place of the list it finds.
3. A new kind of step is a function in `Steps.kt` that returns a `Step`: its words for the plan, and what it does on the device. When
   it changes what the rules may expect, it says so in the journal of the run (for example "the user deleted this download").
4. Say which trouble may be mixed in and what has to happen at least once.
5. Add it to the list in `Personas.kt`. `--personas <name>` then runs it.

## CI

CI does not run the long workflow tests. On every push it builds the rig and plays one short run (one day of the Commuter) on the
emulator of the device tests, with `--device`.
