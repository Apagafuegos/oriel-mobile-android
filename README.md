# Oriel for Android

The Oriel password manager for phones and tablets with Android 10 and later. It opens the same
vault as the browser extension, works offline, and syncs with your own
[Oriel server](https://github.com/Apagafuegos/oriel-server).

- The vault is encrypted on the phone. The server never gets the password or anything readable.
- Unlock with the master password, a PIN, or a fingerprint or face. The PIN and biometrics use a key
  in the secure hardware of the phone.
- Locks by itself, keeps out of screenshots and backups, and clears copied secrets.

## Install

Open the [latest release](https://github.com/Apagafuegos/oriel-mobile-android/releases/latest) on the
phone, download the `.apk` file and open it. Android asks once whether your browser may install apps.

## Build

Needs Java 21 and the Android SDK.

```bash
scripts/fetch.sh                # the core and the design, from their releases
./gradlew assemblePlayDebug     # or assembleFreeDebug
```

`play` is for Google Play. `free` has only free software.

## Test

```bash
./gradlew ktlint detekt lint
scripts/fetch.sh --tests                                                  # needs Rust
scripts/test-server.sh                                                    # in another terminal
ORIEL_SERVER=http://localhost:8080 ./gradlew testDebugUnitTest            # on this computer
./gradlew assembleFreeRelease && scripts/test-device.sh                    # on a phone or emulator
```

## Structure

| Module | |
|---|---|
| `core/vault` | The account, the vault and sync. The only code that uses [oriel-core](https://github.com/Apagafuegos/oriel-core) objects and the network |
| `core/security` | Keys in the hardware, biometrics, the PIN and the clipboard |
| `app` | The screens |

The logos of websites come with the app, so that no server learns which sites are in a vault.
`scripts/logos.py` makes the file from [Simple Icons](https://simpleicons.org) (CC0).

After adding or updating a dependency, run
`./gradlew --write-verification-metadata sha256 ktlint detekt lint assemble assembleAndroidTest testDebugUnitTest`
with an empty `GRADLE_USER_HOME`, because Gradle leaves out some of what it has already.
