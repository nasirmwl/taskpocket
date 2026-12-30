# pocket — Taskwarrior tasks and alarms on your phone

**pocket** (repo name: TaskPocket) is a small Android app (also usable as a web app) that puts your
[Taskwarrior](https://taskwarrior.org) tasks on your phone, and keeps your **alarms, timers and
reminders** in step between your phone and your computer.

There is no server and no account. Your tasks live in a single `tasks.json` file in a **private
GitHub repository that you own**. The phone and your computers all read and write that one file.

```
 ┌──────────────┐        tasks.json / alarms.json        ┌──────────────┐
 │   computer   │  ◄──── in your private GitHub repo ───► │    phone     │
 │ Taskwarrior  │                                         │   pocket     │
 │ + tsync      │      (each side pulls, merges, pushes)  │   app        │
 └──────────────┘                                         └──────────────┘
```

<p align="center">
  <img src="screenshots/projects.png" width="200" alt="Projects view: open tasks grouped by project">
  <img src="screenshots/upcoming.png" width="200" alt="Upcoming view: overdue and today's tasks">
  <img src="screenshots/alarms.png" width="200" alt="Alarms tab: alarms, timers and reminders from phone and laptop">
  <img src="screenshots/newalarm.png" width="200" alt="New alarm sheet">
  <img src="screenshots/editor.png" width="200" alt="Task editor">
</p>
<p align="center"><sub>Projects · Upcoming · Alarms · New alarm · Edit task — on a real phone, with demo tasks</sub></p>

---

## Contents

1. [Why this exists](#why-this-exists)
2. [What it does](#what-it-does)
3. [How the sync works](#how-the-sync-works)
4. [Setting up](#setting-up)
5. [Using the app](#using-the-app)
6. [Alarms, timers and reminders](#alarms-timers-and-reminders)
7. [Adding things from the Pocket launcher](#adding-things-from-the-pocket-launcher)
8. [Privacy and security](#privacy-and-security)
9. [Building from source](#building-from-source)
10. [How it is put together](#how-it-is-put-together)
11. [Troubleshooting](#troubleshooting)
12. [FAQ](#faq)

---

## Why this exists

Taskwarrior is an excellent task manager, but it lives in a terminal. Your tasks are stuck on
your computer just when you need them most: on the go, in a meeting, or when you remember
something at 11 pm with only your phone at hand.

The usual fixes all have a catch:

| Option | The catch |
|---|---|
| **Taskwarrior sync server** (taskd / taskchampion-sync-server) | You have to run and maintain a server, set up certificates, and keep it online. |
| **A cloud to-do app** (Todoist, TickTick, …) | Your tasks leave Taskwarrior. You get two systems that drift apart, and a company holds your data. |
| **Terminal apps on the phone** (Termux + task) | Works, but typing `task add …` on a phone keyboard is painful, and there are no reminders. |

pocket goes a different way:

- **No server to run.** GitHub's normal file API is the "server". You already trust it with your
  code, it is always online, and it keeps the full history of every change for free (`git log`).
- **Your data stays plain.** `tasks.json` is ordinary Taskwarrior JSON (the same fields as
  `task export`). You can read it, diff it, back it up, or walk away with it at any time.
- **Works offline.** Everything is stored on the phone first. You can add, edit and complete
  tasks with no signal, and the app syncs when you are back online.
- **Phone-native where it matters.** A real Android app with a fast, touch-first UI and real
  alarms that ring on the lock screen, not just a website.
- **One set of alarms.** Set a timer on the laptop and your phone rings too, or the other way
  around. Stop it on one device and it stops on the other.

It is built for one person with a few devices. It is not a team tool.

---

## What it does

**Tasks**
- See open tasks grouped by **project** (nested projects like `work.reports` fold into a tree).
- **Upcoming** view: what is due, sorted by date (overdue first).
- **Done** view: recently completed tasks, which you can reopen.
- Add and edit tasks: description, project, due date, priority (H / M / L), tags, notes.
- Type Taskwarrior-style words right into the description:
  `call bank project:life due:tomorrow +phone pri:H`
- Search by text, project or `+tag`.
- Swipe-free, one-tap complete with undo.
- Works with no network. Changes are kept on the phone and synced later.

**Alarms, timers and reminders** (Android app only)
- **Alarm**: rings at a time of day (full screen, over the lock screen, until you stop it).
- **Timer**: rings after a duration (10 min, 1 h 30 m, …).
- **Reminder**: a notification with one chime, no ringing.
- All three are shared with the computer's `alarm` / `timer` / `notf` commands, both ways.
- Snooze (5 minutes) and Stop from the ring screen or the notification.
- Survive reboots, app updates, and time-zone changes.

**Launcher integration** (optional)
- The Pocket launcher ([details](#adding-things-from-the-pocket-launcher)) shows your open-task count on the
  home screen. It also lets you type `alarm 7:30`, `timer 10m` or `task call bank due:tomorrow`
  straight into its search box.

---

## How the sync works

Everything goes through two files in your private GitHub repo:

| File | Contains | Written by |
|---|---|---|
| `tasks.json` | All tasks, as a list of Taskwarrior task objects | phone app, `tsync` on each computer |
| `alarms.json` | Alarms, timers and reminders, including recently deleted ones | phone app, `tsync` on each computer |

Each device does the same thing when it syncs:

1. **Download** the file from GitHub (using the GitHub contents API).
2. **Merge** it with what the device has.
3. **Upload** the result, if anything changed.

GitHub rejects an upload when someone else changed the file in the meantime (the "sha" check).
The device then simply downloads again, merges again and retries. So two devices syncing at the
same moment can never overwrite each other.

### Merge rules for tasks

Tasks are matched by their `uuid`. For every task, each side is compared with what it looked
like at the **last sync** (the "base"):

- **Only one side changed it** → that side wins.
- **Both sides changed it** → the one with the newer `modified` time wins.
- **A task only one side has** → it is added on the other side.

Nothing is ever really removed. Deleting a task sets `status: deleted`, exactly as Taskwarrior
does, so a deletion syncs like any other change.

### Merge rules for alarms

An alarm is never edited, only created or deleted. That makes the rules simpler:

- The result is the **union** of both sides (matched by `id`).
- If **either** side deleted an alarm, it is deleted everywhere (deletion wins).
- Old entries are forgotten two days after their time.

An alarm id looks like `1798616484-n20143`: the ring time in Unix seconds, then `a` (alarm),
`t` (timer) or `n` (reminder), then a tag. A tag starting with `p` means it was made on the
phone.

### When does the phone sync?

- When you open the app, and a few seconds after every change you make.
- When you tap the **synced** pill at the top.
- In the background: every ~15 minutes when online (Android picks the exact moment), after a
  reboot or clock change, and each time you press Home if you use the Pocket launcher (at most
  once a minute).

On the computer, `tsync` runs from a systemd user timer every 2 minutes. It also runs right after
you set or stop a timer, so the phone hears about it quickly.

---

## Setting up

You need:
- an Android phone (Android 8.0 or newer) — or any modern browser for the web version;
- a GitHub account;
- on your computer (optional but the whole point): Taskwarrior and a sync script such as `tsync`,
  which follows the same merge rules described above.

### 1. Make a private repository for your data

On GitHub, create a new **private** repository, for example `yourname/tasks`. It can be empty;
the first sync creates `tasks.json`.

> Keep the data repo separate from this code repo, and keep it **private**. Your tasks are
> personal.

### 2. Create a token that can only touch that repository

Open **GitHub → Settings → Developer settings → Fine-grained personal access tokens → Generate
new token** (direct link: <https://github.com/settings/personal-access-tokens/new>) and set:

| Setting | Value |
|---|---|
| Token name | anything, e.g. `pocket phone` |
| Expiration | your choice (when it expires, make a new one and paste it in the app) |
| Repository access | **Only select repositories** → pick your data repo, nothing else |
| Permissions → Repository → **Contents** | **Read and write** |

Leave everything else at "No access". This way, even if the phone were lost, the token can do
nothing except read and write that one repository.

Copy the token (it starts with `github_pat_`). GitHub shows it only once.

### 3. Install the app

- **Android:** build the APK (see [Building from source](#building-from-source)) and install it,
  e.g. `adb install app-debug.apk`.
- **Web:** host `index.html`, `merge.js`, `sw.js`, the icons and `manifest.webmanifest` on any
  static host (GitHub Pages works). Open it in your phone's browser and choose
  **Add to Home screen**. The web version has everything except alarms.

### 4. Connect it

Open the app, tap the **settings** icon (top right, the sliders) and fill in:

- **Repository**: `yourname/tasks` (a full `https://github.com/...` link is fine too)
- **Token**: the `github_pat_…` token
- **File**: leave as `tasks.json`

Tap **Save**. The app syncs right away; the pill at the top turns green and says **synced**.

### 5. Allow alarms to ring (Android)

Open the **Alarms** tab. If anything stops alarms from ringing properly, a yellow bar explains
what and offers a **Fix** button, one step at a time:

1. **Notifications**: without them, nothing can ring.
2. **Alarms & reminders** (exact alarms): so they ring on the exact minute, not "around" it.
3. **Full-screen alerts**: so an alarm takes over the lock screen like a clock app does.

On some phones (OnePlus, Xiaomi, Samsung, …) it also helps to set the app's battery use to
**Unrestricted**, so the background sync is not stopped.

---

## Using the app

### Tabs

| Tab | Shows |
|---|---|
| **Projects** | Open tasks grouped by project. Tap a project to fold or unfold it. **Expand all** opens every group. The **+** on a project adds a task to it. |
| **Upcoming** | Tasks with a due date, soonest first. Overdue tasks are marked. |
| **Done** | Completed tasks, newest first. Tap the check to reopen one. |
| **Alarms** | Alarms, timers and reminders from both the phone and the computer (Android only). |

### Adding and editing a task

Tap **+ New**. Write what needs doing. You can set the fields with the buttons, or type
Taskwarrior words into the description and they are picked out for you:

| You type | Becomes |
|---|---|
| `project:home` or `pro:home` | project `home` (use dots for sub-projects: `home.garden`) |
| `due:today` · `due:tomorrow` / `due:tom` | due date |
| `due:fri` (any weekday) | the next such day |
| `due:3d` · `due:2w` | in 3 days · in 2 weeks |
| `due:2027-01-15` | that date |
| `due:eow` · `due:eom` | end of this week · end of this month |
| `pri:H` · `pri:M` · `pri:L` | priority |
| `+phone` | tag `phone` |

Example: `renew passport project:life due:eom pri:H +errand`.

Tap a task to edit it, add a note, complete it, or delete it. Every change can be undone from
the small bar that appears at the bottom.

### Searching

Tap the magnifier and type. It matches the description, the project and tags (`+phone`).

### The sync pill

The pill at the top shows the sync state: **synced** (green), **syncing**, **offline**, or
**sync error**. Tap it to sync now. If something goes wrong, a message says what (wrong token,
token can't write, repo not found, offline).

---

## Alarms, timers and reminders

### Kinds

| Kind | What happens at the time | Computer command |
|---|---|---|
| ⏰ **Alarm** | Full-screen ring screen with alarm sound, over the lock screen, until you stop or snooze it. Shows in the status bar like a clock alarm. | `alarm 7:30 "message"` |
| ⏱ **Timer** | Same as an alarm, but set by duration. | `timer 10m "message"` |
| 🔔 **Reminder** | A notification with one chime. | `notf 14:00 "message"` or `notf 10m "message"` |

### Setting one on the phone

Open **Alarms → + New**, choose the kind, pick a time (or a duration: 5m, 10m, 15m, … or type
minutes), add an optional message, and tap **Set**. The line under the form tells you exactly
when it rings ("Rings today at 12:00, in 16m. Also on the laptop.").

### Stopping one

- When it rings: **Stop** or **Snooze 5 min** on the ring screen or in the notification.
- Before it rings: the **×** on its row in the Alarms tab.

Stopping on either device stops it on the other at the next sync.

### What the list shows

Each row shows the time, the message, the kind, and where it was made (📱 phone or 💻 laptop).
Alarms that already rang stay in a **Rang** section for a day, then disappear.

---

## Adding things from the Pocket launcher

**Pocket** is a minimal text-based Android home screen made to go with this
app. When both are installed (and signed with the same key), Pocket:

- shows your **open-task count** on the home screen (tap it to open pocket);
- asks pocket to **sync in the background** each time you press Home (at most once a minute);
- understands these commands in its search box (swipe up, type, press Enter):

| Type in Pocket | Result |
|---|---|
| `alarm 7:30` · `alarm 7pm wake up` · `alarm tomorrow 9:00` · `alarm fri 8:00` | an alarm (tomorrow if that time already passed today) |
| `timer 10m` · `timer 1h30m tea` · `timer 45` (minutes) | a timer |
| `notf 10m drink water` · `notf 14:00 standup` · `remind 2h call back` | a reminder |
| `task call bank due:tomorrow project:life +phone` | a task (same words as the editor) |

A preview row shows what you are about to create (e.g. `⏰ 07:30 tomorrow · wake up`) before you
press Enter. Alarms are set on the phone immediately and synced to the computer. Tasks go
straight into `tasks.json`. If you are offline, they wait in a small inbox until the next sync,
or until you open pocket.

The two apps talk through a broadcast that is protected by a **signature permission**, so only
apps signed with the same key as pocket can send commands to it.

---

## Privacy and security

- **No server, no analytics, no tracking.** The app talks only to `api.github.com`.
- **The token stays on the phone.** It is stored in the app's private storage (and, in the web
  version, the browser's local storage for that site). It is never written to the repo, this
  code, or any log.
- **Use a fine-grained token** limited to your one data repo with only *Contents: read and
  write*. That is the least access the app needs.
- **Keep your data repo private.** Anyone who can read it can read your tasks.
- **History is kept.** Every sync is a git commit in your data repo, so you can always see or
  roll back what changed (`git log -p tasks.json`).
- The launcher bridge (task counts, sync poke, commands) is locked to apps signed with the same
  key.

If you lose your phone: delete the token on GitHub
(**Settings → Developer settings → Fine-grained tokens**). The phone can no longer sync.

---

## Building from source

Requirements: JDK 17 or 21, the Android SDK (platform 35, build-tools), and optionally `adb`.

```sh
git clone https://github.com/<you>/taskpocket.git
cd taskpocket/android
# tell Gradle where the SDK is (or set ANDROID_HOME)
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The web app (`index.html`, `merge.js`, icons, manifest) **is** the user interface. The Android
build copies these files into the APK on every build, so there is one UI for both.

To use the Pocket launcher integration, build both apps with the same signing key (the default
debug key on one machine counts).

To try the web version locally:

```sh
python3 -m http.server 8000     # then open http://localhost:8000 (sync needs the token as usual)
```

---

## How it is put together

```
index.html            the whole UI: tasks, editor, settings, alarms tab (plain HTML/CSS/JS, no framework)
merge.js              the task merge rules; must behave exactly like the computer's tsync
sw.js                 offline cache for the web version
manifest.webmanifest  web app name and icons
android/
  app/src/main/java/app/taskpocket/
    MainActivity.kt     WebView host; serves the bundled web files; opens the Alarms tab from notifications
    Bridge.kt           JavaScript ⇄ Android: repo settings, alarms, ring permissions, task counts, task inbox
    Alarms.kt           alarm store, alarms.json sync with GitHub, scheduling with AlarmManager
    AlarmReceiver.kt    fires alarms; notification channels; stop / snooze
    RingActivity.kt     the full-screen ring screen (over the lock screen)
    Background.kt       background sync: launcher poke, launcher commands, boot / time changes, 15-min job
    Tasks.kt            tasks added from the launcher: parse, inbox, append to tasks.json
    CountsProvider.kt   open / due task counts for the launcher (signature-protected)
```

Notes for anyone changing the sync:

- `tasks.json` is written byte-for-byte like Python's
  `json.dump(tasks, indent=1, sort_keys=True, ensure_ascii=False)`, sorted by `(entry, uuid)`.
  All writers (JS, Kotlin, the computer's Python) produce identical output, so syncing does not
  create noise diffs. Keep it that way.
- The fields `id` and `urgency` are computed by Taskwarrior and are never stored.
- `modified` is ignored when deciding whether a task changed, so just re-saving a task doesn't
  count as a change.

---

## Troubleshooting

**The pill says "sync error: the token was rejected".**
The token expired or was deleted. Make a new one (see step 2) and paste it in settings.

**"the token can't write to the repo".**
The token is missing *Contents: Read and write*, or it was not given access to this repo.

**"repo not found, or the token can't see it".**
Check the spelling `owner/name`, and that the token's *Repository access* includes it.

**An alarm rang a minute or two late.**
Android didn't allow exact alarms. Open the Alarms tab and use **Fix** to allow
*Alarms & reminders*.

**Alarms don't show over the lock screen.**
Allow *full-screen alerts* (the Alarms tab's Fix button leads there).

**An alarm made on the computer didn't reach the phone.**
The phone syncs alarms when the app opens, when you press Home (with Pocket), and about every
15 minutes. Open the app to sync at once. If it never arrives, set the app's battery use to
*Unrestricted*: some phones stop background work aggressively.

**A task I added from the launcher doesn't appear.**
If you were offline it is waiting in the inbox. Open pocket, or go online and press Home once.

**I edited the same task on two devices.**
The edit with the newer `modified` time wins for that task. The older edit is still in the data
repo's git history.

---

## FAQ

**Do I need Taskwarrior at all?**
No. The app works on its own, synced through GitHub. Taskwarrior on a computer is what makes it
shine, though.

**Can several people share one list?**
It is designed for one person. Two people could share a repo, but there are no accounts,
permissions or assignment features.

**Does it support recurring tasks?**
Recurring tasks created in Taskwarrior show up as Taskwarrior generates them. The app doesn't
create recurrence rules itself.

**Is GitHub required?**
Yes, the sync uses GitHub's contents API. Any private GitHub repo works, including one on a free
account.

**Why a WebView instead of a fully native UI?**
One UI that also runs as a web app, written once, with no framework and no build step for the
UI. The parts that must be native (alarms, the ring screen, background sync, the launcher
bridge) are native Kotlin.

**Where is my data on the phone?**
In the app's private storage. Uninstalling the app removes it from the phone. Your tasks are
still safe in your GitHub repo.
