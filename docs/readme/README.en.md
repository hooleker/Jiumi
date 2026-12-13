<div align="center">

<img src="../images/jiumi-icon.png" alt="Jiumi icon" width="80" />

# Jiumi 揪咪

See what apps do in the foreground and background, then decide to keep, restrict, disable or uninstall them.
<br>No root or computer needed. Records stay on your phone.

**[Download APK](https://github.com/ybblab/Jiumi/releases/latest)** · [Guide](https://jiumi.ybblab.com/en/download/) · [Website](https://jiumi.ybblab.com/en/)

<sub>Android 11 and later · ARM64 · APK about 4 MB · <a href="../../LICENSE">Apache 2.0</a></sub>

[简体中文](../../README.md) · **English** · [日本語](README.ja.md) · [한국어](README.ko.md) · [Español](README.es.md) · [Deutsch](README.de.md) · [Français](README.fr.md) · [हिन्दी](README.hi.md) · [Bahasa Indonesia](README.id.md) · [Português (Brasil)](README.pt-BR.md) · [Русский](README.ru.md)

</div>

## A quick look at the app

<p align="center">
  <a href="../images/monitor.en.png"><img src="../images/monitor.en.png" width="196" alt="30 days of activity with an attention heatmap" /></a>&nbsp;
  <a href="../images/monitor-week.en.png"><img src="../images/monitor-week.en.png" width="196" alt="7 day trend with an attention heatmap" /></a>&nbsp;
  <a href="../images/by-app.en.png"><img src="../images/by-app.en.png" width="196" alt="Apps ranked by accesses and background activity" /></a>&nbsp;
  <a href="../images/app-detail.en.png"><img src="../images/app-detail.en.png" width="196" alt="An app’s 30 day activity curve" /></a>
</p>

<p align="center">
  <a href="../images/timeline.en.png"><img src="../images/timeline.en.png" width="196" alt="Timeline of app activity and status" /></a>&nbsp;
  <a href="../images/by-type.en.png"><img src="../images/by-type.en.png" width="196" alt="Activity grouped by type with app and record counts" /></a>&nbsp;
  <a href="../images/apps.en.png"><img src="../images/apps.en.png" width="196" alt="App list grouped by installation source" /></a>&nbsp;
  <a href="../images/connection.en.png"><img src="../images/connection.en.png" width="196" alt="Four ways to start: wireless debugging, network debugging, Shizuku and root" /></a>
</p>

<p align="center">
  <a href="../images/permissions.en.png"><img src="../images/permissions.en.png" width="196" alt="The Permissions tab, listing 25 kinds of access in four sections with how many apps have each" /></a>&nbsp;
  <a href="../images/capability.en.png"><img src="../images/capability.en.png" width="196" alt="One access, with apps split into manageable, system managed and not granted" /></a>&nbsp;
  <a href="../images/changed-apps.en.png"><img src="../images/changed-apps.en.png" width="196" alt="Changed apps, listing each change still in effect with Undo" /></a>&nbsp;
  <a href="../images/app-profile.en.png"><img src="../images/app-profile.en.png" width="196" alt="App profile with target SDK, APK size, signing and components" /></a>
</p>

<p align="center"><sub>These screens use sample data. The apps and addresses are invented. Tap an image to enlarge it.</sub></p>

## Features

### Understand activity

| Feature | What you can do |
| --- | --- |
| Activity overview | See the total, trend, average, peak and background count for the **session, today, 7 days or 30 days**. Tap or slide along the curve to read a time span. Spans neither monitored nor recorded are marked No records. |
| Needs attention | Use the **heatmap** to see which days and hours stand out, and review data sent in the background, sensitive activity in the background, repeated reads and repeated attempts after refusal. |
| Ranking by app | Find the most active apps by all or background accesses and compare the data they reached. Routine system work is folded separately. |
| App details | Follow a single app on the same curve. Tap a kind of data to show only that kind in the curve and timeline. |
| Activity records | Browse **56 types of access in 12 groups**, including location, clipboard and device identifiers. View records by time, app or type, and filter for background activity. |
| Network activity | See connection addresses and available traffic measurements by app. With domain recording enabled, matched connections can show a domain. |
| System history | Open an app's details to see the permission access records and totals Android retains, including some activity from before monitoring began. |

### Monitoring and records

| Feature | What you can do |
| --- | --- |
| Monitoring allowlist | Choose apps not to monitor under Settings › Monitoring › Monitoring allowlist. Jiumi makes no new records for them and hides saved ones. Removing an app shows its records again. Activity while excluded is never backfilled. |
| Notifications | While monitoring, a notification shows how long it has run, with a stop button; turn it off in Settings › Notifications. With Show summary on, it shows the session’s **accesses and how many were in the background**, naming no app. With Attention alerts on, you are notified when an app newly raises an item that needs attention, once per app and item in a session. |
| Log export | In Settings › Logs › Export logs, save records for a selected time range as a ZIP containing CSV files and an analysis summary. From an app’s details, export its records, profile and APKs separately. |

## Permissions

The Permissions tab sorts **25 kinds of access** into Common, Network and background, Special access and System managed, and lists which apps have each one on, which the system sets, and which asked for it and were not granted. Every change starts with you, asks first, and can be undone.

<p align="center">
  <a href="../images/access-off.en.png"><img src="../images/access-off.en.png" width="250" alt="Website demo showing the confirmation before turning off an app's location" /></a>&nbsp;
  <a href="../images/access-undo.en.png"><img src="../images/access-undo.en.png" width="250" alt="Website demo listing each change before it is undone" /></a>
</p>

| Feature | What you can do |
| --- | --- |
| Overview | **Common**: location, camera, microphone, contacts, photos and media, phone, SMS, calendar, nearby devices, notifications, health and clipboard. **Network and background**: internet, background activity, battery exemption, exact alarms and starting at boot. **Special access**: overlay, install apps, all files, usage access, modify settings and full-screen notifications. **System managed**: accessibility and notification access. Each has a short explanation and the number of apps that have it on. |
| One access | Shows how many apps have it on and off and which permissions it covers. Apps are grouped as Manageable, System managed and Not granted: switch manageable ones off or back on; those set by the system, the maker or a default app are read only, and the System managed section links to system settings. |
| Confirm first | Before turning access off or restoring it, a dialog names the app and the exact permissions. Background limits, battery exemption and Force stop ask first too. |
| Changed apps | Lists each change Jiumi made that is still in effect: permissions, special access, network, background limits, battery exemption and disabled state. Undo on each app restores them one by one after you confirm, and says what could not be restored. |
| Network restrictions | Lists the apps whose network access Jiumi turned off. |

## Manage apps

Apps are grouped by source. Open an app's details to review its activity and decide whether to make a change. App management actions start with you. After each change, Jiumi reads the state back from Android to confirm it took effect, and shows the reason if Android refuses.

<p align="center">
  <a href="../images/app-disable.en.png"><img src="../images/app-disable.en.png" width="250" alt="Website demo showing the confirmation to disable an app" /></a>&nbsp;
  <a href="../images/app-delete.en.png"><img src="../images/app-delete.en.png" width="250" alt="Website demo showing the uninstall confirmation and backup notice" /></a>&nbsp;
  <a href="../images/app-restore.en.png"><img src="../images/app-restore.en.png" width="250" alt="Website demo showing Restore and Discard backup for an uninstalled app" /></a>
</p>

| Action | What happens |
| --- | --- |
| Permissions | Use the Permissions tab to review apps by access and manage supported permissions, or turn permissions off or on in an app's details. The master switch turns off editable runtime permissions. Turning it back on restores only permissions Jiumi turned off. App operations such as clipboard access have separate switches. Permissions the system locks are shown as read only. |
| Background limits | In an app’s details, see whether it is running, force stop it, put it in Android’s restricted standby bucket, or remove its battery exemption. Only restrictions Jiumi set can be lifted; undo changes still in effect under Permissions › Changed apps. |
| App profile | View read-only version, target SDK, install and update times, APK size, signing certificate, apps with the same signer, native libraries and app components. Filter components by starts at boot, exported (other apps can call them directly) and disabled. |
| Network access | On supported devices, block or restore network access for a single app with Android's own firewall, without using the VPN slot. The switch is locked with a reason when the app shares a UID with other apps, the rule was set by another tool, or Jiumi cannot confirm that only this app is affected. |
| Disable or enable | Disabling applies to the current user and keeps the app and its data. Enable it again under Apps › Disabled. Disabled apps carry a snowflake badge. If Android refuses to disable an app or remove a preinstalled app, you can separately confirm an attempt to suspend it. Suspension limits screens and notifications. The app may still run in the background. |
| Re-enabled | When Jiumi finds an app it disabled has been enabled again, it marks the app Re-enabled in the list and its details. The timeline records when Jiumi detected the change. Turn on Settings › App management › Disable again when re-enabled to have Jiumi disable it again. |
| Uninstall an app you installed | Enter the full package name to confirm. Jiumi backs up the base APK and all split APKs, then uninstalls the matching version. An incomplete backup cancels the uninstall. You can try to reinstall the app from Apps › Uninstalled. **Uninstalling clears app data. The backup contains only the installation files.** |
| Uninstall a preinstalled app | Turn on Allow uninstalling preinstalled apps in Settings › App management to uninstall supported preinstalled apps for the current user. The factory copy and app data are kept. You can try to restore the app from Apps › Uninstalled. Uninstalled apps carry a trash badge. If this setting is off, tapping Uninstall explains it and takes you to App management. |

Settings › App management shows the identity used for package changes. With Root or a root-backed Shizuku session, Jiumi uses root to disable, enable and uninstall apps and to restore preinstalled apps. With wireless or network debugging these operations use the shell. Suspension, lifting a suspension and reinstalling APK backups use the shell. Uninstalling affects only the current user and keeps copies in a work profile or second space.

Core system components are protected by default. Changing a component the phone depends on can affect system features. Jiumi displays a warning before such changes.

## How does Jiumi see background activity without root?

Android provides permission access records, connection tables, system traces and event logs as apps run. The Jiumi monitor reads available system signals as the **shell user**. The app organizes them by rules and stores them in a database on your phone. Monitoring does not inject code into other apps. Actions such as disabling or uninstalling apps, turning off permissions or blocking network access require you to start them in app management.

<p align="center"><img src="../images/how-it-works.en.png" alt="Apps generate Android system signals. The Jiumi monitor reads them as the shell user, and the app organizes and stores the records on the phone. Optional domain recording takes DNS queries through a local VPN." width="900" /></p>

| Signal source | What Jiumi can see |
| --- | --- |
| Permission access records (AppOps) | Which app used a permission and when, along with the history Android retains. |
| Connection tables | Which addresses apps connected to, sampled every five seconds by default. |
| System traces (Perfetto) | Identifiable system service calls and per-connection traffic where the system supports it. |
| Event logs | When a process started and the reason Android recorded. |

### Four ways to connect

| Method | Best for | First setup | After a phone restart |
| --- | --- | --- | --- |
| **Wireless debugging** (recommended) | Most phones, with no root or computer | Connect to Wi-Fi and enter a pairing code once on the phone | Pairing is kept. Wi-Fi and wireless debugging must be on |
| **Network debugging** | Phones with an ADB port already open | Find or enter the port and authorize in Android’s prompt if asked. No pairing code | The phone must open the port again |
| **Shizuku** | People who already use Shizuku | Start Shizuku and allow Jiumi | Shizuku must be running |
| **Root** | Rooted phones | Allow Jiumi in your root manager | Works while the grant remains |

All four run the monitor as the shell user. Only root, or Shizuku started with root, runs the app management actions listed above as root.

> **Network debugging safety:** Jiumi connects only to the phone’s own address and never opens a port for you. A port opened with `adb tcpip` or similar is usually reachable by other devices on the same network. Use it only on networks you trust, never allow a debugging request you don’t recognize, and close the port when you don’t need it.

**Optional domain recording** uses a local VPN to receive DNS queries and forward them unchanged to the current network's DNS servers. Other traffic goes directly to its destination. A separate bypass list excludes selected apps from domain recording. Recording pauses while another VPN is active and resumes afterward. Domain recording occupies the system VPN slot, and queries using an app's own encrypted DNS or a named Private DNS provider may bypass it.

## Download and start monitoring

1. On an ARM64 phone running Android 11 or later, download and install the APK from [GitHub Releases](https://github.com/ybblab/Jiumi/releases/latest).
2. Choose a launch method on first opening Jiumi. For wireless debugging, the recommended method, connect to Wi-Fi and follow the setup to allow notifications, turn on Developer options and enter the six-digit system pairing code in Jiumi's notification. If the notification can’t be used, tap “Can’t type in the notification?” in step 3 and enter the code in split screen, a small window or the Quick Settings tile instead. If an ADB port is already open, you can choose network debugging instead.
3. Tap Start monitoring on the Monitor page. A persistent notification appears while monitoring is running. You can stop monitoring from the notification or the app.

<p align="center">
  <a href="../images/pairing-split.en.png"><img src="../images/pairing-split.en.png" width="196" alt="Other ways to pair: split screen or a small window" /></a>&nbsp;
  <a href="../images/pairing-tile.en.png"><img src="../images/pairing-tile.en.png" width="196" alt="Other ways to pair: the Quick Settings tile" /></a>
</p>

After a phone restart, a Jiumi update or an interruption to the debugging service, Jiumi tries to resume the same session when the selected connection is available, and again when you return to the app. If the card shows Monitoring interrupted, restore the connection and tap Resume. Interrupted time does not count toward monitored time.

If the monitor stops when using network debugging, Jiumi tries the port it last used or looks for a local port again to resume the session. The monitoring card tells you when no port is found or authorization is needed.

When using wireless debugging, turning on USB debugging as well helps keep a running monitor alive if Android turns wireless debugging off when Wi-Fi disconnects. Settings › Connection › Backup connection is off by default and is only for phones whose system already provides an ADB port restricted to the phone. Jiumi verifies and reuses that port and opens no new one. See the [setup guide](https://jiumi.ybblab.com/en/download/) for details.

## Privacy and limitations

- **Records stay on your phone.** Jiumi has no accounts and does not upload monitoring records. The app can check GitHub for updates. If you choose to update, it downloads the APK and verifies its size, SHA-256 and signature. You can turn off update checks.
- **Records describe activity and connections.** Jiumi can show that a permission was used or an access was denied. It cannot see messages, passwords or the contents of network transfers.
- **Coverage depends on the system.** Short connections can end between samples, and actions such as direct file reads may produce no usable signal. Per-connection traffic requires Android 14 or later and system support. Jiumi leaves out some activity it cannot confirm to reduce false reports.
- **The overview and ranking count differently.** The overview adds counts Android keeps by time span, which can include some time before monitoring began. The ranking counts only Jiumi’s individual records. In a session longer than 31 days, the Session overview and notification summary count only the first 31 days; use 30 days instead.
- **Monitoring uses extra battery.** The amount depends on app activity. Stop monitoring from the notification when you no longer need it.

## Build from source

Requires JDK 17 and the Android SDK.

```sh
cd code
./gradlew :app:assembleDebug
```

Monitoring categories, attention rules and protected apps are configured in the [rules directory](../../code/app/src/main/assets/rules/). See [CONTRIBUTING.md](../../CONTRIBUTING.md) for the code layout and contribution process.

## Contributing and license

Issues and pull requests are welcome. Report security issues privately as described in [SECURITY.md](../../SECURITY.md).

Jiumi is licensed under the [Apache License 2.0](../../LICENSE). Third-party components and their licenses are listed in [NOTICE](../../NOTICE). Use Jiumi on devices you own or are authorized to use.

## Star history

<a href="https://www.star-history.com/#ybblab/Jiumi&amp;Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=ybblab/Jiumi&amp;type=Date&amp;theme=dark" />
    <img alt="Jiumi GitHub star history chart" src="https://api.star-history.com/svg?repos=ybblab/Jiumi&amp;type=Date" />
  </picture>
</a>

<div align="center">

**If Jiumi helps you see what your apps are doing, give us a ⭐ on GitHub!**

</div>
