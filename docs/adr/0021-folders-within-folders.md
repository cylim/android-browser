---
status: accepted
---

# Folders within Folders, each known by its path

Until now a Folder held only bookmarks and Tabs. A person who imported 400 bookmarks in 30 nested Folders from Chrome got 30 Folders side by side, named "Work / Clients / Acme" and the like. Chrome, Firefox, Edge, Safari and Brave all nest Folders. This decision says how Okapi nests them, and what a Folder is on two devices and in a file.

## Decision

A Folder can hold Folders, bookmarks and open Tabs, in one order. It sits in at most one Folder, its parent, or at the top level.

### A Folder is known by its path

On a device, a Folder is a row with an id and the id of its parent. Between devices and in files, a Folder is known by its path: the names from the top level down to its own, each in lower case. "Work" at the top level and "Work" inside "Clients" are two Folders, since their paths differ. Two Folders of one name, ignoring case, in the same parent are one Folder to sync and to a merge, as two top-level Folders of one name were before.

A path names a top-level Folder exactly as its name did. So every sync file and backup written before names its Folders as before, and the keys a device kept for its Folders and the deletes it remembers stay true.

Moving a Folder to another parent changes its path. Another device then sees the Folder at its old path go, and a Folder at its new path come with the same bookmarks. This is how sync already treated a renamed Folder. When two devices move one Folder at about the same time, its bookmarks follow the later move. The earlier move leaves the Folder, and every Folder inside it, empty at its new place, as two renames leave two Folders. No bookmark is lost or doubled.

### Where each part is kept

| Place | How it names a Folder's parent |
| --- | --- |
| Database (version 31) | `folders.parentId`, a foreign key to `folders.id` that becomes null when the parent row goes |
| Backup and sync file | `BackupFolder.parent`, the place in the Profile's `folders` of the parent, which must come earlier in the list |
| Sync key and value | the key is the hash of the path; the value of a Folder inside another one adds `parents`, the names above it; the value of a bookmark in such a Folder adds `parents` in lower case |
| Bookmark file | the `<DL>` lists inside each other, as other browsers write them |

A Folder at the top level writes no `parent` and no `parents`. Its bytes in a file are the same as before, so a device that updates doesn't send every Folder and bookmark again.

### No Folder within itself, and no Folder without its parent

One function, `FolderTree.canMove`, decides every change of parent on a device, and only `BookmarkDao.moveFolder` changes `parentId`. It refuses a move into the Folder itself or into a Folder inside it, and a move that would make the tree deeper than 8. A new Folder gets a new id, so it can't be its own ancestor.

Sync never changes a Folder's parent. A path names one parent, so another device's move arrives as one Folder gone and another added. A file can't make a cycle either: a parent must come before its child in the list, and `FolderTree.parents` takes any other parent as the top level. Backups, sync files and the reader of a sync file call that one function.

Deleting a Folder gives its bookmarks, its Folders and its open Tabs to its own parent first, in the same transaction, so nothing points at a row that is gone. The same transaction notes which rows it gave away, so "Undo" can put the Folder back under its old id and take back, through `FolderTree.canMove`, only what is still in that parent. The foreign key on `parentId` is the guard for anything that deletes rows another way, such as deleting a Profile: SQLite sets the parent to null, and the Folder comes up at the top level.

A sync can bring a Folder whose parent another device deleted at about the same time. The Folder keeps its path, and its missing parents come back, empty, with the names its value carries. Every device that reads the same files makes the same parents, so they agree. A bookmark whose Folder is gone goes to the top level, as before.

### Bounds

- A Folder is at most 8 deep: a top-level Folder is at depth 1. A Folder deeper than that in a backup or a sync file comes in beside its parent at depth 8. A sync value with a longer path is not a Folder and is skipped. In a bookmark file, Folders deeper than 8 join the 8th, as they joined the 32nd before.
- A Profile keeps at most 1,000 Folders in a backup and an import, as before.

### An older Okapi and a newer file

ADR 0007 asks for a new `version` when an older reader would misread a file. A version-1 reader would take every nested Folder for a top-level one. In sync, that device would then write its flat Folders back as its own newer change, and the other devices would lose their nesting. So a backup or sync file that holds a nested Folder is written as version 2, and one that doesn't stays version 1.

- Okapi of this version reads both.
- An older Okapi refuses a version-2 backup with "made by a later version of Okapi", and skips a version-2 sync file without deleting anything. Its sync dialog counts the file as one it couldn't read.
- Until every device runs this version, a device with nested Folders doesn't reach older devices. An older device's own change to a bookmark in a moved Folder puts that bookmark at the top level on the newer devices, since the older device names the Folder by the name alone.

## Considered options

- **A random id for each Folder, the same on every device.** A rename or a move would keep the Folder, and its bookmarks would not be sent again. But two devices that each made "Work" before they first synced would show two Folders called "Work", where today they join. Backups written before carry no id, so their Folders would match nothing. We rejected it for now. It could come with the next version of the file.
- **Keep Folders flat and name them by their path.** That was the last step. It loses the grouping that other browsers show, and a Folder named "Work / Clients" can't be collapsed with "Work".
- **Within a Folder, its Folders first, then its bookmarks.** It would need fewer changes to the lists. Other browsers keep one order, and their files do too, so an import would reorder what the person arranged. We rejected it.
- **SQLite triggers that refuse a cycle.** They would guard every writer of `parentId`, but Room's automatic migrations don't create triggers, and only one method writes the column.

## Consequences

- The database is at version 31: `folders` has `parentId` with its foreign key and an index.
- Okapi writes version 2 of the backup format only for nested Folders. `BackupFileTest` and `SyncFolderTreeTest` read files of both versions.
- The Sidebar, the Tab Overview, the Start Page, the Bookmarks panel, "Move to Folder…" and drag show and change the tree. A screen reader hears a row's level.
- Bookmark files keep their nesting both ways.
