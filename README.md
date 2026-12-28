# Oriel for Android

The Oriel password manager for phones and tablets with Android 10 and later. It opens the same
vault as the browser extension, works offline, and syncs with your own
[Oriel server](https://github.com/Apagafuegos/oriel-server).

- The vault is encrypted on the phone. The server never gets the password or anything readable.
- Fills in passwords, one-time codes, cards and addresses in apps and browsers, and saves new logins.
- Sorts many items at once: folders, tags and favorites.
- Creates and uses passkeys on Android 14 and later.
- Unlock with the master password, a PIN, or a fingerprint or face. The PIN and biometrics use a key
  in the secure hardware of the phone.
- Answers agents on other computers while yours is off. They use a login without ever seeing the password,
  and only after you have allowed it.
- Locks by itself, keeps out of screenshots and backups, and clears copied secrets.

## Install

Open the [latest release](https://github.com/Apagafuegos/oriel-mobile-android/releases/latest) on the
phone, download the `.apk` file and open it. Android asks once whether your browser may install apps.

Oriel then offers to turn on filling in and passkeys. Chrome has a setting of its own for this, which
Oriel opens too.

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
# With ORIEL_AGENT=<path of oriel> as well, a real agent asks the phone.
./gradlew assembleFreeRelease && scripts/test-device.sh                    # on a phone or emulator
```

## Structure

| Module | |
|---|---|
| `core/vault` | The account, the vault and sync. With `core/agents` the only code that uses [oriel-core](https://github.com/Apagafuegos/oriel-core) objects, and the only one that uses the network |
| `core/agents` | Decides what agents on other computers may use while the computer of the user is off |
| `core/autofill` | Understands forms and who shows them. Knows nothing of the vault or the screens |
| `core/security` | Keys in the hardware, biometrics, the PIN and the clipboard |
| `app` | The screens |

The logos of websites come with the app, so that no server learns which sites are in a vault.
`scripts/logos.py` makes the file from [Simple Icons](https://simpleicons.org) (CC0).

`scripts/browsers.sh` updates the list of browsers that are believed about the website they show.

After adding or updating a dependency, run
`./gradlew --write-verification-metadata sha256 ktlint detekt lint assemble assembleAndroidTest testDebugUnitTest`
with an empty `GRADLE_USER_HOME`, because Gradle leaves out some of what it has already.
