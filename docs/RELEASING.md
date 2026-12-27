# Releasing a new version

## With one tap

Open **Actions → Publish → Run workflow**, check the version, and tap **Run workflow**. It tries the app on a test phone and publishes the release if everything worked. That takes about 35 minutes.

If the test fails because of something outside the app, such as a video site that is down, switch the test off and run it again.

## Without the test phone

1. Optional: write what is new under "Unreleased" in [`CHANGELOG.md`](../CHANGELOG.md).
2. Open **Actions → Release → Run workflow**.
3. Choose **patch**, **minor** or **major** and tap **Run workflow**.

The workflow raises the version, runs the tests, builds and signs the APK, and then tags and publishes the release. If any step fails nothing is published, so it can simply be started again.

## The signing key (one-time setup)

Android only installs an update when it is signed with the same key as the installed app. The key is never stored in this repository. The workflow reads it from a repository secret:

**Settings → Secrets and variables → Actions → New repository secret**

| Secret | Value |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | the keystore file, base64-encoded |
| `ANDROID_KEYSTORE_PASSWORD` | the keystore password |
| `ANDROID_KEY_ALIAS` | the alias of the signing key inside the keystore |
| `ANDROID_KEY_PASSWORD` | the password of that key (often the same as the keystore password) |

Never commit the keystore or any of these values to the repository, and never attach the keystore to a release. Keep a private copy of the key. If it is lost, everyone has to uninstall the app once before installing the next version. If it leaks, someone else could sign a fake update.
