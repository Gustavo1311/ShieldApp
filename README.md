# Shield App + Shield OS

**Shield App** is an Android app that runs **Shield OS**, an operating system written from scratch in **C, C++ and Java**, focused on **privacy and security**.

Shield OS comes **preinstalled in a zip file** (`shieldos.zip`). The zip is not inside the APK: on first launch the app downloads it from the [`packages`](https://github.com/Gustavo1311/ShieldApp/tree/packages) branch of this repository and checks the SHA-256 stored in the APK, refusing any other file. The system has a Linux-like file tree and uses the Android hardware through an abstraction layer (HAL). Packages use its own format, **`.spi`** (Shield Package Installer).

The interface is available in Portuguese and English.

## How it works

Android does not let an app boot its own kernel directly on the hardware. Shield OS is therefore a **userspace OS**: its own kernel (`shieldk`) runs inside the app and provides processes, a file system, users and permissions. The hardware arrives through JNI bridges.

The APK only keeps what Android requires: the manifest and its permissions, the loader (JNI and HAL), the installer of the base system, and backup copies. The kernel is updated like any package (`shield-kernel`, applied after restarting). If it is missing, badly signed, does not fit the loader (`kernel_abi.h`) or did not finish starting twice in a row, the app uses the copy of the kernel it carries, and Configurações > Sobre says so.

```
┌──────────────────────── Shield App (Java) ────────────────────────┐
│ Host: Activity, host/ (ShellLoader) · RootfsInstaller · services   │
│ Interface (package shield-shell; a copy in the APK for the boot)   │
│ HAL: battery, sensors, GPS, vibration, network, Keystore, entropy  │
└──────────────────────────────┬─────────────────────────────────────┘
                               │ JNI loader (libshieldloader.so)
                               │ the kernel below comes in the package shield-kernel
┌──────────────────────── Userland (C++) ────────────────────────────┐
│ init · login · shsh (shell) · 70+ commands · spi · vault · fw      │
└──────────────────────────────┬─────────────────────────────────────┘
                               │ system calls (sys_*)
┌──────────────────────── shieldk kernel (C) ────────────────────────┐
│ VFS + jail · rootfs · tmpfs · procfs · devfs · sysfs · processes   │
│ pipes · TTY · users · permissions · audit · firewall · crypto      │
└────────────────────────────────────────────────────────────────────┘
```

## Project structure

Shield OS itself lives in its own repository, [**ShieldOS**](https://github.com/Gustavo1311/ShieldOS), used here as a git submodule in `os/` (clone with `--recurse-submodules`).

| Path | Content |
|---|---|
| `app/src/main/java/com/shield/app/` | Android app: the Activity, the contract with the interface (`host/`), installer of the base system, Java HAL, Keystore. The interface itself is in `os/packages/shield-shell` |
| `app/src/main/cpp/jni/` | The loader: JNI bridge, Android implementation of the HAL, and the choice of the kernel (the one of the package `shield-kernel`, checked with the key of the APK, or the copy inside the APK) |
| `os/` | [ShieldOS](https://github.com/Gustavo1311/ShieldOS) (submodule): kernel, userland, programs, base tree, packages, build tools and host tests |
| `os/shield-tools-src/` | Shield Tools and Shield Compiler, from the [ShieldTools](https://github.com/Gustavo1311/ShieldTools) repository (submodule of ShieldOS) |
| `tests/` | Interface test on the Android emulator and tests of the app's Java |
| `tools/` | Fingerprint of the APK core, check of the interface translations and creation of the signing keys |

## Create apps for Shield OS

The developer tools are not preinstalled. In the Shield OS Terminal:

```bash
spi install shield-tools          # downloads Shield Tools, Shield Compiler and Java
shield-tools new counter          # creates a project from a template
edit counter/Main.java            # write the code
shield-tools run counter          # compiles it and opens it to test
shield-tools install counter      # installs it; the app appears in the menu
shield-compiler counter           # only compiles and creates the .spi
```

Programs are written in Java:

```java
import shield.*;

public class Main extends App {
    int total = Shield.load("total", 0);

    public void screen() {
        text("Total: " + total);
        button("Add", () -> Shield.save("total", ++total));
    }
}
```

It also has text fields, switches, lists, several screens, timers, files, commands, sensors, location and internet. A class with a normal `main` method becomes a command for the Terminal. `man shield-tools` explains all of it, with examples.

When something is wrong, the compiler shows every mistake, where it is, what it means and how to fix it:

```
Error in Main.java, line 8, column 57

  8 |         button("Add", () -> Shield.save("total", ++totl));
    |                                                    ^^^^

"totl" does not exist.
Meaning: the code uses a name that was not created, or that only exists in another block.
How to fix: check the spelling (capital letters count) or create it first, as in: int totl = 0;
```

Each program runs in its own isolated Android process, without files, network or hardware. It asks Shield OS for everything, and the kernel checks the permissions the compiler found in the code. The vault, the keys and `sudo` are always out of reach. To use a program on another phone, trust the author's key there with `sudo spi trust signing.pub`.

## Build

### With GitHub Actions (recommended)

1. Create a GitHub repository and push the project:
   ```bash
   git remote add origin https://github.com/YOUR_USER/ShieldApp.git
   git push -u origin main
   ```
2. The workflow `.github/workflows/build.yml` runs the kernel tests, builds the APK and tests the interface on an emulator.
3. Each build on `main` creates a **Release** (`build-N`) with `ShieldApp-build-N.apk`. The system and the packages go to the folder `build-N` of the `packages` branch, where that APK downloads them from.

### In Android Studio

Open the project folder. The `packRootfs` task creates `shieldos.zip` in `app/build/rootfs/` and stores its URL and SHA-256 in the APK. The computer needs `cmake` and a C/C++ compiler. For a local build to work, publish that zip in the folder `<tag>` of the `packages` branch and pass `-ProotfsTag=<tag>` (and `-ProotfsRepo=user/repo` for another repository).

### Tests and terminal version (Linux)

The tests need Java 17 and Python 3.

```bash
git submodule update --init --recursive
cmake -S os/host -B build/host -DSHIELD_APP="$PWD" && cmake --build build/host -j
ctest --test-dir build/host --output-on-failure
os/tools/build_rootfs.sh os/build/shieldos.zip
./build/host/shieldos-host --zip os/build/shieldos.zip --data shield-data
```

## Using Shield OS

The app opens in a graphical interface for phones, inspired by GNOME. On first launch it asks for the language, downloads the system and sets up an account, the appearance and the privacy options.

- **Permissions:** the app asks for camera, microphone and location when it opens for the first time. If one was refused and you use a feature that needs it, a notice appears and the phone settings open.
- **Home screen:** clock and app bar. The Back button leads to where the app was opened from: the menu, the home screen or another app.
- **App menu:** the last button of the bar opens all apps and the search. Command-line tools are only in the Terminal.
- **Icons and bar:** hold an app in the menu and drag it to the home screen or to the bar. Drag it again to rearrange it or drop it on Remove. The bar only appears on the home screen.
- **Leaving the menu:** pull the app list down.
- **Accounts:** in Settings > Accounts. An administrator installs, removes and changes the system with a password. A regular account only uses the apps and its own files.
- **Fingerprint and face:** in Settings > Account. It uses what is already registered on the phone (Android 9+ for fingerprint, 11+ for face).
- **Open windows:** tap or swipe the thin line at the bottom of the screen. Drag a card up to close the app.
- **Quick settings:** tap the top bar.
- **Lock:** happens when the screen turns off.
- **Files:** separates Downloads, Media and Documents, extracts `.zip`, `.tar` and `.tar.gz` and compresses to `.zip`.
- **Installer:** opening a `.spi` shows what it asks for and lets you choose the installation folder.
- **Gallery:** photos and videos of Shield OS in albums, which are folders inside `Midia`. It imports from the phone and saves copies to it.
- **Camera:** photos and videos with flash, zoom, tap to focus, timer and grid, with a button for each lens the phone lets apps use. The location is never recorded.
- **Video and Music:** music keeps playing with the screen off.
- **Apps:** Files, Terminal, Text Editor, Vault, Monitor, Calculator, Gallery, Camera, Video and Music are `.spi` packages (`os/packages/app-*`) that can be removed and reinstalled in Settings > Apps. Shortcuts live in `/usr/share/applications` and code in `/usr/lib/apps`. Settings and the Installer live in the APK.

Java apps only open if they are signed with the project key, whose public part is stored in the APK.

The interface runs with the identity of whoever logged in. Administrative actions ask for the password, like `sudo`.

In the Terminal, `help` lists the commands and `man security` summarizes the security model. `extract` and `zip` handle compressed files, and `locale pt` or `locale en` changes the language.

## Hidden downloads

```
hdownload <address> [-o file]     # through the Tor network
hdownload --direct <address>      # faster, but the site sees your IP
```

On first use it installs the official Tor, built for Android by the Guardian Project, from a signed package (about 3 MB). Up to 4 connections download the same file through different paths, and repeating the command continues a download that was interrupted.

- **Hidden:** the site sees an IP of the Tor network, and Tor also resolves the name of the site. The command does not go to the history, nor the address to the logs. If Tor fails, nothing is downloaded.
- **Not hidden:** the internet provider notices that Tor is in use, and some sites block it.

## Signing keys

Run `tools/create_signing_key.sh` before the first Release. It creates the key of the APK and the one of the packages. Without the fixed APK key, each build has a different signature, and Android requires uninstalling the app (losing the data) to update it.

## Packages

Every package is published in the [`packages`](https://github.com/Gustavo1311/ShieldApp/tree/packages) branch of this repository, with a signed list (`packages.idx`).

| Command | What it does |
|---|---|
| `spi list repo` | Every package of the repository, and the installed ones |
| `spi search <term>` | Searches the repository |
| `spi install <name>` | Downloads and installs |
| `spi update` | Refreshes the list |
| `spi upgrade` | Installs the newer versions |

Any account can install without a password, as long as the package has a trusted signature, only writes to `/usr/bin`, `/usr/lib`, `/usr/share` or the person's own folder, runs no scripts and does not replace someone else's program. People can also install the isolated apps they create with Shield Tools. Everything else needs `sudo`. The program that does this is `/sbin/spi-user`, the only one the kernel runs as root for ordinary users.

## `.spi` format

```
"SPI1" | version | flags | manifest (key=value) | payload (SAR archive)
       | SHA-256 of everything | Ed25519 public key | Ed25519 signature
```

Manifest example:

```ini
name=my-app
version=1.0.0
description=My app
depends=shield-utils
permissions=net,sensors
relocatable=yes
postinstall=usr/lib/my-app/postinstall
```

To create a package inside Shield OS:

```bash
spi keygen
sudo spi trust ~/.spi/signing.pub
spi build my-app
spi install my-app-1.0.0.spi
```

With `relocatable=yes` the package can go to another folder: `sudo spi install --prefix /opt/my-app my-app-1.0.0.spi`. Its scripts cannot depend on fixed paths in `/usr`.

On a computer, use `os/build/tools/spi-build`.

The installer checks:
- **Integrity:** the SHA-256 hash of the package.
- **Signature:** the Ed25519 signature, made by a trusted key in `/etc/spi/trusted.d`.
- **Dependencies:** all of them must be installed.
- **Paths:** the package only brings files to `/usr`, `/opt`, `/etc` and `/var/lib`, without touching protected files. The `/usr` part can go to the folder you choose.
- **Conflicts:** no file of the system or of another package is overwritten.

After installation, a package program that was modified does not run.

## Security and privacy

- **Kernel:**
  - Path jail and Unix permissions (owner, group, rwx, sticky bit) checked on every call.
  - Passwords with PBKDF2-SHA256, 100 thousand iterations and a delay against brute force.
  - Locked root account, and `sudo` restricted to the `wheel` group (administrator accounts).
  - Biometrics tied to an Android Keystore key. The system only keeps the SHA-256 of a random code, and the Vault still asks for its password.
- **Audit:** `/var/log/audit.log` is written only by the kernel. Not even root can change or delete the log.
- **Vault:** uses ChaCha20-Poly1305. The key combines your password with a secret kept in the **Android Keystore**, so the vault does not open on another device. While open, the content stays in RAM only. It is locked when the session ends and on shutdown.
- **Downloads by the app itself:** the system on first launch and after updates, and the official packages you install by name. They use HTTPS and only GitHub.
- **Network:** the outgoing firewall blocks everything by default and only accepts HTTPS. `hdownload` reaches any site the person types, except the ones blocked with `fw deny`. The app does not trust certificates installed by the user.
- **Hardware:**
  - The privacy switches apply to every program.
  - Packages only use the network, sensors, GPS or vibration with explicit permission (`perms`).
- **App:**
  - `FLAG_SECURE` blocks screenshots and the thumbnail in "recent apps".
  - There is no cloud backup.
  - The keyboard works without suggestions and without learning.
  - The shell history never goes to disk.
- **Integrity:** the downloaded zip must have the size and SHA-256 stored in the APK. The installer then checks each file against `/boot/SHA256SUMS`, and `spi verify` checks the installed packages.

## Known limitations

- Shield OS runs inside the app. It does not replace Android or boot on the hardware, and the Android Linux kernel is still underneath.
- Android 10+ forbids running downloaded binaries (W^X rule), but not libraries. So the kernel and the native commands come as a library in the package `shield-kernel`, and Véu, Shield GL, Python and Tor as libraries of their packages, all signed with the key of the APK. Other `.spi` packages bring shell scripts, Shield language apps, settings and data.
- The shell is its own and simpler than bash. It has `if`, `while`, `for`, pipes, redirections, `$(...)` and `$((...))`, but no functions or `case`.
- Sensors, GPS and vibration only work on the phone. In the terminal version they appear as unavailable.
