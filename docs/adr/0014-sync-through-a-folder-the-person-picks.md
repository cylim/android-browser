---
status: proposed
---

# Sync through encrypted files in a folder the person picks

People who use Okapi on a phone and a tablet want the same bookmarks, Folders, reading list and Profiles on both, and to see the Tabs open on the other device ([#38](https://github.com/cylim/android-browser/issues/38)). Until now the only way was a backup, exported on one device and imported on the other. [ADR 0002](0002-no-proprietary-dependencies-or-telemetry.md) rules out a service run by JRNY, so the question is what carries the data between devices.

## Decision

Each device writes one encrypted file to a folder the person picks with Android's folder picker, and reads the files of the other devices from it. An app the person already uses carries the folder between devices: a cloud drive's app, Syncthing, or a file manager with a network share. Okapi contacts no server for it, and needs no account, library or key.

SPEC, "Sync", says what the person sees. How it works:

- **One file per device.** A device writes only `okapi-sync-<device id>.json`, named by a random id made when sync is first turned on. No two devices write the same file, so a carrier app never has to merge two writes to one file, and Okapi needs no lock. A carrier still keeps a copy under another name when it sees two versions of one file, as Syncthing's `.sync-conflict-…` files: Okapi reads such a copy as the same device and merges it, and the device whose file it is removes it.
- **The Backup format and its encryption.** The file is an encrypted backup ([ADR 0007](0007-backup-file-format.md)): AES-256-GCM under a key that PBKDF2 derives from a passphrase, 600,000 iterations. It holds the Profiles, their bookmarks, Folders and reading list, their history when the person includes it, and the open Tabs. A `sync` block adds the device's name and, for each thing, when it last changed. Every device needs the same passphrase. Import backup can open the file too. A file that holds no Profile, because each of its device's Profiles has a lock, is read only by sync.
- **The passphrase stays on the device**, encrypted with an AES key in Android's keystore that never leaves it. A backup never holds it.
- **Profiles have a stable id**, a random id kept with each Profile and carried in backups. Two devices that never synced before and each have a Profile of the same name, ignoring case, join them at their first meeting: both keep the smaller of the two ids, so every device makes the same choice without asking another.
- **The merge is per thing, and the last change wins.** A thing is a Profile's look, a Folder (by name), a bookmark, a page on the reading list (each by address) or a visit. Each carries a stamp: a time and the device that made the change. The newer stamp wins, and the device id breaks a tie, so every device that has read the same files keeps the same result in any order. A delete is a change too: the file keeps a tombstone, the thing's id and stamp, for 90 days. So an edit after a delete brings the thing back, and a delete after an edit removes it.
- **Joining a folder changes nothing elsewhere.** At a device's first sync, what it already holds that another device's file also holds counts as older than that file's version. So a device that joins with an old backup restored adds what is missing and takes the newer titles.
- **Clocks.** A stamp's time is the device's clock, or one more than the newest stamp the device has read, whichever is later. A change made after reading another device's change always wins over it, even when this device's clock is behind.
- **A file that is half written, damaged or opened with another passphrase is skipped.** AES-GCM refuses any changed or cut-off file. A file that is missing or skipped deletes nothing: only a tombstone deletes.
- **Tombstones name no address.** A thing's id in the `sync` block is a SHA-256 hash of its address, or of its Folder's name, so a deleted page's address doesn't stay behind in the file. The device's own record of what it last synced keeps only these hashes.
- **What stays on the device.** Private Tabs never reach the database, so never the file. A Profile with a lock takes no part: its device neither writes it nor changes it from the other files. Web data, downloads and app settings stay on each device, as each device's own choice. Site settings and Site Rules sync only where the person includes each, and what lets a site do more, or sends links to a Profile, comes in only once the person adds it in the Sync dialog, as an import names it (amended 2026-12-29). They travel in the Profile's `siteSettings` and `siteRules` lists, which an Okapi from before reads nothing of, so it neither takes nor deletes them.
- **Sending a Tab.** A Tab sent to another device goes in the sender's file, in the `sync` block's `sent` list, with the receiving device's id and the Profile's id. The receiver opens it once and lists its id in its own file's `opened` list, and the sender then drops it, or after 14 days. No new file and no message to a server: the same folder carries it, at each device's next sync.
- **A Profile deleted on one device stays on the others.** Deleting a Profile wipes its web data and signs out its Accounts, which a change on another device shouldn't do. The device that deleted it stops syncing it.

## Considered options

- **Firefox Sync through Mozilla accounts.** People already have the accounts, and Mozilla encrypts the data end to end. It adds a Mozilla service and an account sign-in to every device, and Mozilla's sync client for Android comes with Mozilla's Application Services library, a large native dependency. The servers would learn when the person syncs and from where. Rejected for now: it could come later as a choice beside this one, with its own ADR.
- **A server people host themselves**, such as WebDAV. Few people run one, and Okapi would need its own network code, sign-in and conflict handling for it. A folder carried by the person's own app reaches the same servers: a WebDAV or Nextcloud app can carry the folder.
- **Encrypted files in a folder the person picks.** Chosen. It adds no network service, works with any carrier the person trusts, and reuses the Backup format and its tests.

## Consequences

- Okapi contacts nothing for sync. The carrier app sees encrypted files, their names, sizes and when they change. A carrier that keeps old versions keeps old encrypted copies.
- Sync is as fast as the carrier. Okapi syncs when the app opens and when the person leaves it, and on "Sync now". Android gives an app no word when a file in a picked folder changes.
- Two edits to the same thing at about the same time keep only the later one. Edits to different things all stay.
- A tombstone outlives its 90 days while another device's file still holds the thing from before the delete, so a device that was away for months deletes it when it is back. A device that lets a tombstone go keeps the newest such stamp in its own record and takes nothing that old or older that it hasn't seen, so an old copy of a file brings nothing back. A device whose file the others couldn't read for more than 90 days, such as one under another passphrase, can still bring things back.
- A forgotten passphrase can't be recovered. To change it, the person turns sync off on every device, which removes each device's file, then on again with the new one. Nothing on the devices is lost. While another device's file under the old passphrase is still in the folder, Okapi refuses the new one.
- Every file is read in full, and PBKDF2 runs for each, which costs about a second on a phone for each device's file. While the app runs, Okapi reads a file again only once its size or time changes.
