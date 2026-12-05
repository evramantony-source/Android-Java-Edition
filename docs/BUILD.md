# Building Verdant Launcher

All official builds come from GitHub Actions. You never need a local Android toolchain. Local builds
are described at the end for contributors.

| Workflow | Runs on | Produces |
|---|---|---|
| `.github/workflows/build.yml` | push to `main` or `claude/**`, every pull request, manual "Run workflow" | `apk-arm64-v8a` and `apk-universal` artifacts, plus lint and test reports |
| `.github/workflows/release.yml` | push of a tag that starts with `v` (for example `v1.0.0`) | a GitHub Release with both APKs and `SHA256SUMS.txt` attached |

APK names follow `VerdantLauncher-<version>-<shortSHA>-<abi>.apk`, for example
`VerdantLauncher-1.0.0-3fa9c21-arm64.apk`.
- `versionName` comes from the most recent `v*` tag, or `0.1.0` before the first tag.
- `versionCode` is the number of commits on the built branch, so it only grows and is the same in
  every workflow (D-074).

If the signing secrets are missing, branch builds still go green. The APK is then signed with the
CI's debug key and its name ends in `-unsigned-release.apk`. That debug key is kept in the Actions
cache (not in the repository), so one branch build installs over the previous one. A debug-signed
APK can't be installed as an update over a release-signed one, or the other way round: switching
means uninstalling, which deletes the launcher's instances (see D-009 and D-075 in `DECISIONS.md`).
**Releases refuse to build without the signing secrets** for that reason.

---

## 1. Create the release keystore (once, on your own computer)

You need a JDK for `keytool`. Any JDK 17+ works, for example Temurin from adoptium.net.

```bash
keytool -genkeypair -v \
  -keystore verdant-release.jks \
  -storetype PKCS12 \
  -alias verdant \
  -keyalg RSA -keysize 4096 \
  -validity 10000
```

`keytool` asks for:
- **a keystore password**: use a long random password and save it in a password manager.
- your name and organisation: any values work. They show up in the certificate only.

PKCS12 keystores use the keystore password as the key password too, so **`KEY_PASSWORD` is the same
value as `KEYSTORE_PASSWORD`**.

Then convert the keystore to base64 so it fits in a GitHub secret:

```bash
# Linux
base64 -w0 verdant-release.jks > verdant-release.jks.b64
# macOS
base64 -i verdant-release.jks -o verdant-release.jks.b64
```
```powershell
# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("verdant-release.jks")) | Out-File -NoNewline -Encoding ascii verdant-release.jks.b64
```

> **Keep `verdant-release.jks` and its password safe and private, and never commit them.** If you lose
> them you can't ship updates that install over existing installs. `.gitignore` already ignores
> `*.jks`, `*.keystore` and `*.p12`.

## 2. Add the secrets to the repository

On GitHub: **repository → Settings → Secrets and variables → Actions → New repository secret**.
Add each of these:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | the entire contents of `verdant-release.jks.b64` |
| `KEYSTORE_PASSWORD` | the keystore password |
| `KEY_ALIAS` | `verdant` (or the alias you chose) |
| `KEY_PASSWORD` | the same password again |
| `MS_CLIENT_ID` | *optional*: an Azure application (client) ID for Microsoft login (see below) |
| `CURSEFORGE_API_KEY` | *optional*: a CurseForge API key, which turns on CurseForge in Browse (see below) |

Or, with the GitHub CLI from the folder that holds the files:

```bash
gh secret set KEYSTORE_BASE64 < verdant-release.jks.b64
gh secret set KEYSTORE_PASSWORD      # prompts for the value
gh secret set KEY_ALIAS --body verdant
gh secret set KEY_PASSWORD           # prompts for the value
gh secret set MS_CLIENT_ID           # optional
gh secret set CURSEFORGE_API_KEY     # optional
```

You can delete `verdant-release.jks.b64` afterwards. Keep the `.jks` file backed up somewhere private.

### Microsoft login client ID (optional)

Offline accounts work without this. To enable Microsoft sign-in:
1. Register an application in the Azure portal (Microsoft Entra ID → App registrations → New
   registration) with **"Personal Microsoft accounts only"**.
2. Under **Authentication**, enable **"Allow public client flows"** (this is what device-code login needs).
3. Request Minecraft API access for the app through Microsoft's official form. Until Microsoft approves
   it, sign-in fails at the Minecraft step with a clear message.
4. Copy the **Application (client) ID** into the `MS_CLIENT_ID` secret.

### CurseForge API key (optional)

Modrinth needs no key. Without a CurseForge key, Browse offers Modrinth only and CurseForge modpacks
can't be imported. To turn CurseForge on:
1. Sign in at the CurseForge for Studios console (console.curseforge.com) and create an API key. You
   must accept CurseForge's API terms.
2. Put the key in the `CURSEFORGE_API_KEY` secret.

The key is built into the APK, so anyone who unpacks the APK can read it. The app sends it only to
`api.curseforge.com`, never through a mirror (DECISIONS D-036). Revoke it in the console if it leaks.
Builds from forks and pull requests don't get repository secrets, so they have no CurseForge.

## 3. Download an APK

**From a build:**
1. Open the repository's **Actions** tab and choose the **Build** workflow.
2. Open the newest run with a green check.
3. Scroll to **Artifacts** and download **`apk-arm64-v8a`**, which suits almost every phone from 2017
   onwards, or **`apk-universal`**, which also covers 32-bit ARM and x86 emulators.
4. GitHub downloads artifacts as a `.zip`. Unzip it to get the `.apk`.

**From a release:** open **Releases** on the repository page and download the APK under **Assets**.
`SHA256SUMS.txt` lets you check the download.

**Install:** copy the APK to the phone, open it and allow "Install unknown apps" for your file manager
or browser when asked. Or, from a computer: `adb install -r VerdantLauncher-…-arm64.apk`.

## 4. Make a release

```bash
git tag -a v1.0.0 -m "Verdant Launcher 1.0.0"
git push origin v1.0.0
```

`release.yml` first checks that the four signing secrets from step 2 exist and stops with an error if
not. It then builds, signs and publishes the release with `SHA256SUMS.txt`. Tags containing `-alpha`,
`-beta` or `-rc` are published as pre-releases. If the signing check failed, add the secrets and use
**Re-run all jobs** on that workflow run; the tag doesn't need to be pushed again.

## 5. If a CI build fails

1. Open the failed run and the red step. Or, from a terminal: `gh run list --workflow build.yml`, then
   `gh run view <run-id> --log-failed`.
2. The **reports** artifact holds the lint HTML report and unit-test results.
3. **Check JNI-bound classes survived R8** fails when the release build's code shrinker removed or
   renamed a class that a native library looks up by name. The step prints the class; add a `-keep`
   rule for it to `engine/consumer-rules.pro` (or `app/proguard-rules.pro`). Run it locally with
   `scripts/check-jni-classes.sh app/build/outputs/apk/arm64/release/*.apk`.

## Local builds (contributors)

Requirements: JDK 21, Android SDK with platform `android-37.2`, NDK `25.2.9519653`, and git with submodules.

```bash
git clone --recurse-submodules https://github.com/evramantony-source/Android-Java-Edition.git
cd Android-Java-Edition
echo "sdk.dir=$ANDROID_HOME" > local.properties     # never commit this file
./gradlew assembleArm64Debug                        # → app/build/outputs/apk/arm64/debug/
./gradlew lint test assembleRelease                 # what CI runs
```

Debug builds use the application ID `dev.verdant.launcher.debug`, so they can be installed next to a release build.
