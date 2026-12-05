# Building Verdant Launcher

All official builds come from GitHub Actions. You never need a local Android toolchain. Local builds
are described at the end for contributors.

| Workflow | Runs on | Produces |
|---|---|---|
| `.github/workflows/build.yml` | push to `main` or `claude/**`, every pull request, manual "Run workflow" | `apk-arm64-v8a` and `apk-universal` artifacts, plus lint and test reports; on `main` also the **Latest build** release |
| `.github/workflows/release.yml` | push of a tag that starts with `v` (for example `v1.0.0`) | a GitHub Release with both APKs and `SHA256SUMS.txt` attached |

APK names follow `VerdantLauncher-<version>-<shortSHA>-<abi>.apk`, for example
`VerdantLauncher-1.0.0-3fa9c21-arm64.apk`.
- `versionName` comes from the most recent `v*` tag, or `0.1.0` before the first tag.
- `versionCode` is the number of commits on the built branch, so it only grows and is the same in
  every workflow (D-074).

**Builds on `main` must be signed with the permanent release key** (D-079). If any of the four signing
secrets is missing, the Build workflow on `main` stops with the error "Signing secrets missing" and
names them. After signing, CI also checks that every `main` APK carries the release certificate
recorded in `.github/release-cert-sha256.txt`, so a wrong keystore in the secret is caught too.
Every green `main` build replaces the files of the **Latest build** release, so the newest APK is
always at the same link (section 3).

Builds of other branches and pull requests may still use a throw-away debug key; their names end in
`-unsigned-release.apk`. A debug-signed APK can't be installed as an update over a release-signed
one, so install only `main` builds on your phone.

---

## 1. The release keystore

The permanent keystore was generated once, outside the repository, and handed over privately on
2026-12-05 (PKCS12 file `verdant-release.p12`, alias `verdant`, certificate SHA-256 in
`.github/release-cert-sha256.txt`). It is never committed and is not kept in the Actions cache.

> **Keep `verdant-release.p12` and its password backed up privately** (for example in a password
> manager and a cloud drive). If both the file and the `KEYSTORE_BASE64` secret are lost, new builds
> can't update the installed app: you'd have to uninstall it, which deletes the instances. GitHub
> never shows a secret's value again, so the secret is not a backup. `.gitignore` already ignores
> `*.jks`, `*.keystore` and `*.p12`.

To make a new keystore (only if you start over with a new app install):

```bash
keytool -genkeypair -keystore verdant-release.p12 -storetype PKCS12 -alias verdant \
  -keyalg RSA -keysize 4096 -validity 36500
base64 -w0 verdant-release.p12 > verdant-release.p12.b64
```

Then update the four secrets and put the new certificate's SHA-256 (`keytool -list -v`) in
`.github/release-cert-sha256.txt`. PKCS12 keystores use the keystore password as the key password,
so `KEY_PASSWORD` is the same value as `KEYSTORE_PASSWORD`.

## 2. Add the secrets to the repository

On GitHub: **repository → Settings → Secrets and variables → Actions → New repository secret**.
Add each of these:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | the base64 text of the keystore (one long line) |
| `KEYSTORE_PASSWORD` | the keystore password |
| `KEY_ALIAS` | `verdant` (or the alias you chose) |
| `KEY_PASSWORD` | the same password again |
| `MS_CLIENT_ID` | *optional*: an Azure application (client) ID for Microsoft login (see below) |
| `CURSEFORGE_API_KEY` | *optional*: a CurseForge API key, which turns on CurseForge in Browse (see below) |

Step-by-step instructions for doing this on a phone are in `docs/MAINTENANCE.md` (section 4, "Signing
secrets"). Or, with the GitHub CLI from the folder that holds the files:

```bash
gh secret set KEYSTORE_BASE64 < verdant-release.p12.b64
gh secret set KEYSTORE_PASSWORD      # prompts for the value
gh secret set KEY_ALIAS --body verdant
gh secret set KEY_PASSWORD           # prompts for the value
gh secret set MS_CLIENT_ID           # optional
gh secret set CURSEFORGE_API_KEY     # optional
```

You can delete the `.b64` file afterwards. Keep the `.p12` file backed up somewhere private.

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

**Newest build (easiest, works from a phone):** open
`https://github.com/evramantony-source/Android-Java-Edition/releases/tag/latest-build` and tap the
`…-arm64.apk` file under **Assets**. This release is replaced by every green build of `main`.

**From a build run:**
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
