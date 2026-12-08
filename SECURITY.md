# Security policy

Sieva reads your whole photo gallery and deletes files from it, so a bug here can cost someone photos
they cannot get back. Thank you for taking the time to report one privately.

## Reporting a vulnerability

Use GitHub's private reporting:
**[Report a vulnerability](https://github.com/loklifay/sieva/security/advisories/new)**
(the Security tab of this repository).

Please do **not** open a public issue, discussion or pull request for it.

A useful report says:

- what an attacker can do, and from where (another app on the device, a crafted image in the gallery,
  a crafted intent or notification action, ...)
- the version, from Settings › About in the app, and the Android version
- steps or a proof of concept. Leave out private photos, a made-up image is enough.

## What happens next

This is a project maintained in spare time, so the promises are modest:

- a first answer usually within a week
- a fix in the next release, sooner for anything serious
- public disclosure once the fix is released, or after 90 days, whichever comes first, unless we agree
  otherwise
- credit in the advisory, if you want it.

There is no bug bounty.

## Supported versions

Only the latest release. Fixes are not backported. Versions follow the build date (`YYYY.M.D`); the
latest one is on the [Releases](https://github.com/loklifay/sieva/releases/latest) page and under
Settings › About.

## Scope

In scope:

- deleting or trashing a photo the user did not select, or doing it without the system's confirmation
  where Android requires one
- the components other apps can reach: the launcher entries, the scan service and its notification
  actions, and the link that opens the results
- the files Sieva keeps in its private storage (hash cache, corrections, settings), and anything that
  makes it read or write outside that storage or the gallery
- handling of images in the gallery: a crafted file that makes Sieva crash on every scan, hang, or
  exhaust memory.

Out of scope:

- bugs in Android's own image decoders, MediaStore or the system trash
- attacks that need root on the user's own device
- two photos grouped as duplicates when they are not: that is a bug, report it in the
  [tracker](https://github.com/loklifay/sieva/issues/new/choose)
- missing hardening with no demonstrated impact.
