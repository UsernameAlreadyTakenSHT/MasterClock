# F-Droid metadata

The five files in `metadata/` are the app entries for a submission to
[fdroiddata](https://gitlab.com/fdroid/fdroiddata). They are kept here so they can be reviewed and
edited alongside the code they describe; F-Droid itself never reads this directory. To submit, copy
them into a fdroiddata checkout under its own `metadata/`, keeping the file names — F-Droid keys
every app on its application ID, and each flavor has a distinct one.

One file per flavor, because F-Droid indexes them as five separate apps, each with its own listing,
its own version history and its own users.

## Why the descriptions are inlined

F-Droid discovers Fastlane metadata only at `fastlane/metadata/android/` inside the build's
`subdir`. This repository keeps one directory per flavor at the root — `fastlane-lite/`,
`fastlane-mini/` and so on — which is not a layout F-Droid knows how to find. The text therefore
lives in `Summary` and `Description` here, and the two copies have to be kept in step by hand.
Complete's entry is the exception: it is the file as fdroiddata has it, and carries neither.

## Two things that are easy to get wrong

**Complete's version name has no suffix, on purpose.** F-Droid's automatic updates and its
`Binaries` line build the tag to check out (`v%v`) and the release asset to compare against
(`masterclock-complete-v%v.apk`) from the version name. With `versionNameSuffix = "-complete"`,
`%v` was `0.8.49-complete` and named neither, and `fdroid build` fails when the APK's version name
differs from the entry's, so the suffix could not simply be left out of the entry either. The
reviewer of the first submission asked for both (fdroiddata MR 59603), and from 0.8.50 Complete
reports the bare `X.Y.Z`. The reduced builds keep their suffixes; F-Droid lists Complete only.
(fdroidserver reads `versionNameSuffix` correctly today: its CI found `0.8.49-complete`. An older
note here said it could not.)

**Categories are not the ones you would guess.** There is no `Games` and no `Time`; the list in
fdroiddata's `config/categories.yml` is far more granular. A clock for board games is a
`Game Helper` and a `Timer`.

## Linting these locally

`fdroid lint` validates categories and anti-features against fdroiddata's own configuration, so it
needs a copy of it. Two files are enough, minus their `icon:` lines, which point at PNGs that are
not fetched here:

```sh
mkdir -p config
for f in categories antiFeatures; do
  curl -s "https://gitlab.com/fdroid/fdroiddata/-/raw/master/config/$f.yml" \
    | sed '/^  icon: /d' > "config/$f.yml"
done
fdroid lint && fdroid rewritemeta
```

`rewritemeta` must leave the files unchanged; fdroiddata's CI rejects anything that is not in its
canonical form. Note that it cannot write over a `/mnt/c` path from WSL — copy the directory into
the Linux filesystem first.
