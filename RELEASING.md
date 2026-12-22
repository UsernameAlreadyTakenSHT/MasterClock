# Releasing MasterClock

A release touches **fourteen files across five places**, and nothing warns you when one is missed:
the build still succeeds, the tests still pass, and the wrong thing ships. v0.8.13 was tagged with
`CHANGELOG.md` left untouched, so the GitHub Release published the previous version's notes.

Work through the list. Commit as you go rather than in one lump at the end.

`tools/bump_version.py` does the mechanical half of steps 1 and 2:

```sh
python tools/bump_version.py X.Y.Z --fdroid replace   # or append: see the F-Droid row below
```

It bumps every version number in the table below and lays out the seven places the notes go, each
holding a marker where the writing is still to be done. It writes nothing unless every file matched
what it expected, and `--dry-run` lists what it would touch. The notes are still yours to write:
the script ends by printing the `git grep` that has to come back empty before the tag -- the marker
is not spelled out here so that this file does not answer that search for ever. The steps below
stay the reference for what a release needs, and for checking the script's work.

## 1. Version numbers

| File | Change |
|---|---|
| `app/build.gradle.kts` | `versionCode` +1, `versionName = "X.Y.Z"` |
| `paper/build.gradle.kts` | the **same** `versionCode`, `versionName = "X.Y.Z-paper"` |
| `fdroid/metadata/*.yml` (×5) | **add** a `Builds:` entry (`versionName`, `versionCode`, `commit: vX.Y.Z`), then update `CurrentVersion` / `CurrentVersionCode` in place |

Both modules share one `versionCode`; it is also the name of the fastlane changelog files below.
The three reduced flavors add their own `versionNameSuffix` (`-standard`, `-lite`, `-mini`), so
nothing else needs editing for them. Complete has none since 0.8.50: its version name is the bare
`X.Y.Z`, which is what F-Droid's automatic updates need (see `fdroid/README.md`).

The five F-Droid entries are in this table because nothing else updates them and nothing catches it
when they are missed. They drifted five releases behind before anyone noticed, which is what this
row is for. `tools/bump_version.py` writes each entry's version name with its build's suffix, none
for Complete.

**Add** to `Builds:`, never overwrite it. In fdroiddata that list is an accumulating history, one
entry per release, and it is what lets a user on an older Android install a version their device can
run. Rewriting a published entry is also rejected in review. The entries currently hold a single
build because the first submission has not been made yet and F-Droid asks a new app for its latest
version only — from the release after that one, this row means appending.

## 2. The changelog, in all seven places

The same notes have to be written seven times, in three different shapes.

- **`CHANGELOG.md`** — a new `## vX.Y.Z — YYYY-MM-DD` section **at the top of the file**.
  This one is load-bearing: `.github/workflows/build-apks.yml` runs
  `awk '/^## /{n++} n==1{print}' CHANGELOG.md` and puts the result in the GitHub Release body.
  It takes the **first** section, so a missing entry silently republishes the previous release's
  notes. Keep the `### Added` / `### Changed` / `### Fixed` headings.
- **`core/src/main/java/com/masterclock/app/logic/AppInfo.kt`** — bump `BUILD_DATE` and prepend a
  `ChangelogEntry`. This is what the in-app changelog dialog shows, each build reading its own:
  `notes` are every build's, and `perFlavor` gives a build its own list instead -- the same choice
  of notes as its fastlane file below. An empty list is a release with nothing for that build, which
  its dialog still lists, as a shared update -- in an older entry. The newest entry needs a line
  for every build, be it "Nothing changes in this build": `ChangelogTest` fails without one.
  `ChangelogTest` checks that the entry is the version being built and that the five fastlane files
  exist for its `versionCode`.
- **`fastlane*/metadata/android/en-US/changelogs/<versionCode>.txt`** — five files, one per
  listing: `fastlane/` (complete), `fastlane-standard/`, `fastlane-lite/`, `fastlane-mini/`,
  `fastlane-paper/`. Plain text, one note per line, each starting with `- `, and no other
  Markdown. F-Droid shows the file as it is, and lines with nothing before them ran together into
  one block. From 0.8.52 on: the older files are left as they were, since a listing only ever shows
  the notes of its current version. The dashes count towards the 500 characters.

If the release changes stored data in a way users will notice — a renamed serialized enum resets
settings, a schema bump wipes history — say so in the notes rather than letting them find out.
`fallbackToDestructiveMigration(true)` is still set on the Room database.

## 3. Verify before tagging

```sh
./gradlew :app:assembleCompleteRelease :app:assembleStandardRelease \
          :app:assembleLiteRelease :app:assembleMiniRelease \
          :paper:assembleRelease :core:test \
          :app:lintCompleteRelease :paper:lintRelease
```

Expected: `BUILD SUCCESSFUL`, all core tests green, and lint reporting only the known
`GradleDependency` notice (dependency versions are pinned on purpose).

The two lint tasks cover `core` as well, because both modules set `lint { checkDependencies = true }`.
They did not until v0.8.30, and for as long as they did not, nothing in this list ever read a file
in `core`.

If it stops on `Dependency verification failed`, a dependency moved since
`gradle/verification-metadata.xml` was last written. Regenerate it — the command and the reason it
takes the full task list are in [AGENTS.md](AGENTS.md#when-a-dependency-bump-fails-verification) —
and commit the regenerated file with the bump that caused it, never on its own.

Then install one flavor and read the footer — it shows `versionName` and `BUILD_DATE`, which is the
cheapest way to catch a half-applied version bump.

## 4. Tag and push

```sh
git commit -m "Release vX.Y.Z: ..."
git tag -s vX.Y.Z -m "vX.Y.Z"
git push master HEAD:master
git push master vX.Y.Z
```

The remote is named `master`, not `origin`, and carries two push URLs — one push reaches both
GitHub and GitLab. Never force-push, and never move a tag that has already been pushed: the
workflow builds from the tag, so a moved tag means published APKs that no longer match their
commit.

On Windows, `git tag -s` fails with `gpg: skipped ...: No secret key` even though `gpg` signs fine
from a terminal. Git for Windows ships its own gpg at `/usr/bin/gpg` with an empty keyring, while
the key lives in Gpg4win's. `gpg.program` is set in this repository's local config to point at the
latter — local config is not versioned, so a fresh clone needs it again:

```sh
git config --local gpg.program "C:/Program Files/GnuPG/bin/gpg.exe"
```

`-s` signs the tag. `tag.gpgsign` is set for this repository so a bare `git tag` signs too, but
write it out: it is the difference between a tag anyone can forge and one they cannot, and it should
be visible in the command rather than hidden in a config file. Expect a passphrase prompt — a tag
that goes through without one was not signed.

Verify before pushing:

```sh
git tag -v vX.Y.Z
```

Tags up to and including v0.8.23 are unsigned and stay that way. Signing them now would mean
deleting and recreating published tags, which is exactly what the paragraph above forbids.

## 5. What CI does, and what it does not

Pushing a `v*` tag runs `.github/workflows/build-apks.yml`: it builds the five release APKs, signs
them from the repository secrets, uploads them as artifacts, and creates the GitHub Release with
the changelog section from step 2.

**Rehearse on GitHub, publish on GitLab.** Both pipelines run only on a `v*` tag or a manual
trigger, so ordinary pushes cost nothing — but GitLab's free tier gives the whole namespace 400
compute minutes a month, reset on the 1st, and one release run eats 10–20 of them. GitHub's budget
is separate and far larger. So when a CI change needs trying out, use `workflow_dispatch` on GitHub:
it runs the build and every step up to the release, which is tag-gated and stays skipped. GitLab's
upload block is inside `if [ -n "$CI_COMMIT_TAG" ]` and cannot be rehearsed at all — it is first
exercised by the release itself, which is worth knowing before relying on a change to it.

It does **not** build AABs, and it does **not** touch GitLab releases. Check the run finishes green,
then open the Release page and confirm the notes are the ones you just wrote.

If the notes are wrong, fix `CHANGELOG.md` and correct the already-published body directly — do not
retag:

```sh
awk '/^## /{n++} n==1{print}' CHANGELOG.md > release_notes.md
gh release edit vX.Y.Z --notes-file release_notes.md
```

**Both forges need this, and GitLab is the awkward one.** Each release body is generated from
`CHANGELOG.md` *as it stood at the tagged commit*, so editing the file afterwards fixes neither of
them — every published body has to be corrected in place, twice. GitLab's API refuses it unless the
token carries the `api` scope, which is far broader than the `write_repository` a push needs; the
scope exists to edit anything in the account, and taking it on to reorder a heading is a poor trade.
Edit that one by hand at `/-/releases`.

Better still, read the notes before tagging. Both corrections are avoidable and neither is quick.

## 6. Distribution

Store listings live in the `fastlane*` directories, one per build. `docs/permissions/README.md`
tracks the rights-holder correspondence for the bundled rule documents, and `TRANSLATING.md` is
what contributors follow to add a language.
