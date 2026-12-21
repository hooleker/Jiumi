# Changelog

Notable changes to Jiumi, newest first. The English in-app update notes come from this file.
Chinese in-app notes are supplied when preparing the release.
Versions follow [Semantic Versioning](https://semver.org).

## [0.9.4] - 2026-12-21

- Identify more accessibility requests, including screenshots, gestures and interactions with on-screen elements.
- Reduce misclassification and double counting in privacy records.
- Clarify clipboard access status and refresh background restrictions when you return to the page.
- Improve wireless debugging connection reliability.
- Fix a problem that could lose recent records when monitoring stopped.

## [0.9.3] - 2026-12-17

- Fixed permission toggles failing or snapping back on some devices, with Root fallback support and clearer ROM restriction hints.
- Faster permission switching and list refreshes with less UI stutter, and fixed the manageable app list occasionally shrinking when using USB fallback without Wi-Fi.
- Added an always-visible "Restore all restrictions in one tap" action with guidance and per-app failure details in the Network Restrictions list after reboot.
- Fixed Root adbd probe startup failures and clarified network ADB connection errors. Improved compatibility and security on Android 11–17.
- Domain logging runs independently. Stopping monitoring leaves Jiumi’s VPN active if domain logging is enabled. To stop it, turn off domain logging in Settings.

## [0.9.2] - 2026-12-13

- If Android blocks disabling or uninstalling an app, you can try suspending it or restrict its network access, background activity, or notifications. Restrictions added by Jiumi can be undone.
- Permission switches respond faster. The result of changing a background activity restriction appears directly below its switch.
- The timeline no longer shows the process-start filter or entries. Existing records and exports are unchanged.

## [0.9.1] - 2026-12-11

- Unified counting across charts, categories, and behavior totals to avoid counting system and monitor records twice. System records are prorated to the selected time range.
- The timeline groups repeated activity from the same app up to one minute apart, including activity with different attribution tags. Groups stop at local midnight, and empty behavior totals are hidden.
- Improved permission counts on devices that restrict app visibility. Permission, network, and background-limit reads can be retried after a timeout.
- Fixed a freeze on Android 17 and other versions when Wireless debugging discovery responds slowly. Improved connection and startup diagnostics, and fixed a crash when requesting notifications or starting pairing with an unavailable permission controller.
- Android 11 now imports the most recent access records kept by the system. Improved compatibility with system access records and domain monitoring.

## [0.9.0] - 2026-12-09

- Added a Permissions tab to review and manage supported access and undo changes made by Jiumi.
- Added background limits and an app profile with version, signing, and component information.
- Added single-app exports with records and APKs, and a summary to make exported data easier to analyze.
- Added a process-start timeline filter and a separate domain-recording bypass list. Domain recording pauses while another VPN is active and resumes afterward.
- Improved page loading and record processing, and fixed monitoring, domain, and app inventory issues.

## [0.8.2] - 2026-12-07

- Fixed an unresponsive Start monitoring button and problems restarting after monitoring stopped recording.
- Monitoring records are kept for 30 days, and switching date ranges is smoother.
- Totals count successful accesses only. Dashed lines show what Android recorded while monitoring was off.

## [0.8.1] - 2026-12-03

- App details now have Timeline, Network, and Categories tabs. Tap a category to see its events.
- Overlapping counts are consolidated, and denied attempts are shown separately. Clear the active filter while scrolling.
- Open matching records directly from attention findings in app details. Past monitoring sessions open in their own report view.

## [0.8.0] - 2026-12-01

- Added app sorting under **Settings → App management**. Choose name order or sort by install, disable, or uninstall time within each group. Entries without a recorded time appear last in their group.
- Fixed the app list header staying hidden after fast-scrolling back to the top. Returning from a network activity or timeline record in app details now preserves your place. Opening Monitor service from Settings also preserves the return path.
- Added **Network** as a top-level view on the Monitor screen, with **App summaries** and **Connection details**. The network restrictions list is now on the main Settings screen.
- Updated the persistent notification. Monitoring durations of a day or more use days and hours, and the start time includes the date when it began on an earlier day. Tap the notification to open the Monitor screen, where you can stop monitoring.
- Moved the app execution identity to the top of **Connection and authorization** and added a **512 MB** log buffer option.

## [0.7.3] - 2026-11-29

- Continuous location sessions count once. Observed location updates are still recorded separately.
- Duplicate records of the same activity are combined to reduce inflated Wi-Fi, Bluetooth, and location counts.
- Screen recording and casting counts reflect observed session starts. Short sessions between checks may be missed.
- Existing activity totals are recalculated, with the original data retained.

## [0.7.2] - 2026-11-29

- Fixed wireless debugging pairing on Android 11 when a valid code would still fail.
- Jiumi looks for the wireless debugging connection port during pairing to improve the connection that follows.
- Fixed a case where pairing codes submitted from notifications could be lost. You can now retry the connection from split screen, a floating window, or the Quick Settings tile.
- Error messages distinguish pairing failure, a missing connection port, and a failed connection to a discovered port. You can also copy pairing diagnostics.

## [0.7.1] - 2026-11-27

- Improved Shizuku startup messages. Jiumi identifies failures in the connection, authorization, helper service, or monitor startup.
- Wireless debugging verifies the Android shell identity before starting the monitor. Both Wireless and Network debugging distinguish a launch command failure from a monitor that does not respond.
- When an AppOps listener fails to register, Jiumi reads the affected system records periodically to reduce missed activity.
- Network debugging can recover an unreadable local ADB key and reports a key error if recovery fails.
- The APK now requires a 64-bit ARM device running Android 11 or later.

## [0.7.0] - 2026-11-25

- The new app network list adds apps when you block network access and removes them when you allow it again. You can choose to restore restrictions when the monitor reconnects after a reboot.
- The timeline keeps your place when switching between All and Background or returning from grouped activity or network record details.
- The notification stop button is smaller, the Settings title stays at the top, and Hide task card now appears above Expert mode.

## [0.6.0] - 2026-11-24

- **Hide Jiumi from recent apps.** Turn on **Hide task card** in **Settings → Advanced** to avoid swiping Jiumi away by accident. You can still open it from your home screen.
- **New system switches in Permissions.** Limit supported operations such as clipboard reads and background activity. Re-enabling a switch restores the setting Jiumi saved for that app. Tap a package name to copy it.
- **Expanded Expert mode.** Manage more default and system apps and change eligible role-granted or shared-UID permissions. Jiumi warns about wider effects and now reads shared-UID permission states more accurately.
- **Fixed Wireless debugging pairing stalls.** An unfinished monitoring session resumes when Wi-Fi and Wireless debugging return and the existing pairing is still valid.
- **Fixed an Android 17 monitoring crash** when reading location providers. Per-app network blocking requires Android 14 or later, and Android clears its rules on restart.

## [0.5.0] - 2026-11-23

- **More ways to enter the wireless pairing code.** If notification entry is unavailable, use split screen, a small window, or the “Jiumi pairing” Quick Settings tile. The setup guide includes animations and steps.
- The code entry screen helps keep both apps visible, can open Wireless debugging alongside Jiumi in split screen, and confirms successful pairing.
- Fixed missing permission accesses on Android 11 by checking system records periodically. Jiumi now recognizes location providers on Android 11.
- Fixed unreadable text in MIUI dark mode and restored system access history on Android 17.
- Clarified when removing a preinstalled app for the current user requires Root.

## [0.4.1] - 2026-11-23

- Improved freeze and unfreeze compatibility. Jiumi tries an alternate method after verifying that the primary method left the app state unchanged.
- Timeline and record details now load in pages. List updates wait until scrolling stops.
- Speeded up grouping repeated events, reducing the time it takes to build large timelines.

## [0.4.0] - 2026-11-22

- **Add activity charts and app rankings.** See access trends, attention heatmaps and per-app charts. Rank apps by all or background accesses.
- **Add network debugging.** Find an existing ADB port on the phone automatically or enter it manually. Use this mode on trusted networks.
- **Improve monitoring recovery.** Retry when Jiumi returns to the foreground, show recovery status and exclude interruptions from monitoring time.
- **Update notifications and settings.** Show access and background counts in the optional notification summary, rename ADB persistence to Backup connection, and link to App management to enable preinstalled app removal.

## [0.3.2]

- **Add a monitoring allowlist.** Find it under Settings → Monitoring. Allowlisted apps appear at the top, generate no new monitoring records, and have their saved records hidden. Removing an app resumes monitoring and shows its saved records. Activity during the excluded period is never backfilled.
- **Standardize app management terms.** Use Disable, Enable, and Uninstall consistently. Confirmation dialogs for disabling and uninstalling explain whether app data is kept.

## [0.3.1]

- Reorganize Settings into four cards, separate connection from monitoring, move Expert mode under Advanced, and show full links on the About page.
- Include system components and APEX modules in the package inventory. Keep the total fixed during search and filtering, and retain the cached list offline.
- Improve foreground and background counts, shared-UID and domain attribution, and access deduplication. Fix history pagination and interrupted writes, and warn when traces could not be fully saved.
- Keep APK backups when an uninstall result is uncertain. Viewing access details no longer starts monitoring. ADB persistence is off by default, and domain recording supports DNS over TCP.

## [0.3.0]

- Use root or Shizuku started with root to freeze and unfreeze apps, or remove and restore preinstalled apps for the current user.
- See when a freeze is lifted and optionally reapply it. Uninstalling apps you installed now affects only the current user.
- The compact notification shows actual monitoring time, excluding interruptions, and has a stop button. It can be turned off. Session counts and attention alerts are optional.
- Automatically resume unfinished sessions when the selected connection is available. Fix stalls after updates and reboots, and defer ADB persistence changes during monitoring.

## [0.2.3]

- Fix setup getting stuck after root access has been granted. Jiumi checks existing grants automatically and reports when switching to the Android shell user fails.

## [0.2.2]

- Verify app freezing and check that preinstalled apps were deleted or restored for the current user.
- Explain when the phone blocks an action and fix freeze status checks on some ColorOS devices.
- Add snowflake and trash badges to frozen and deleted apps while keeping their original icon colors.
- Fix process starts appearing under the wrong app for some system components.

## [0.2.1]

- Streamlined setup for root and Shizuku, with clearer authorization steps.
- Refresh root and Shizuku authorization when returning to Jiumi.
- Improved navigation to Developer options for wireless and USB debugging.
- Fixed stale authorization errors after access is granted.

## [0.2.0]

- Manage permissions from each app’s details. Turn them off individually or together, and restore permissions Jiumi previously revoked.
- Block or restore network access per app on supported devices, without a VPN.
- See why a control is unavailable and check the state reported by Android when a change fails.

## [0.1.0]

The first public release.

### Added

- Monitoring through Wireless debugging, with no root: 56 kinds of personal data in 12 groups, from AppOps records and traced system-service calls, plus network connections; each record notes whether the app was in the foreground and the screen on.
- An overview of what needs a look: sensitive data accessed in the background, frequent access, repeated refused attempts, and data sent in the background (the bytes measured, with nothing inferred about why).
- Three ways to start the monitor: Wireless debugging, root (Magisk, KernelSU, APatch; used only to switch to the shell identity) or Shizuku, chosen on the first page and in Settings.
- Android's own records are read too: its per-access record (about a week, with times) and its long-term counts (about a month, every permission), so an app's page shows what happened before monitoring began and parts of the system that cannot be watched live. Permissions a phone maker added are listed apart as the maker's own.
- Connections appear within seconds of being seen, and are updated while they last.
- An app's page shows how many times its alarms woke the sleeping phone since it was last restarted.
- Monitoring picks itself up again after Jiumi is updated.
- Optional domain recording: a VPN on the phone that receives DNS queries only records the domains each app looks up, and connections show them.
- First-launch pairing guide: one card walks through allowing notifications, turning on Developer options and pairing with Wireless debugging, ticking each step off when done.
- Timeline: an app's network connections close together fold into one line, and the timeline can be narrowed to Background or Refused; Connect to the network sums up by app, each opening the domains and addresses it reached.
- Judgements lean towards missing rather than misreporting: a system call made without the permission it needs is told as refused; calls that return only the app's own information are left out; always-on system processes do not count as background; records with no known caller are not shown; a traced call is shown only when Android's own record confirms the access, since without it what the call returned cannot be told; work an app does for another app, such as a location service scanning Wi‑Fi for the app that asked, is left out.
- ADB persistence, on by default: after one connection over Wireless debugging, monitoring starts through a local channel even offline, until the phone restarts.
- App management: disable, uninstall or remove for this user, with backups to bring apps back, warnings before changing apps the phone relies on, and an expert mode for core system components. On phones that refuse to disable system apps, such as HyperOS, the app is suspended and stopped instead.
- Apps grouped by where they came from (app stores, installed directly, preinstalled, system components), with counts that jump to each group.
- Updates from the project's GitHub releases: checked on opening at most every six hours (can be turned off), offered once, and verified by size, SHA-256 and signing key before installing.
- Export of the records as a ZIP; nothing ever leaves the phone otherwise.
