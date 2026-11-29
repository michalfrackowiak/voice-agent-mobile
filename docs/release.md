# Release process

Release signing is optional and entirely machine-local. This repository ships **no production
signing key** and commits **no key material**. The key described here is for local development and
testing only; it is not a production key and must not be used as one.

## 1. Generate a keystore outside the repo

Create the keystore somewhere outside this checkout (for example in your home directory) so it can
never be committed accidentally. Use `keytool` from the JDK:

```powershell
keytool -genkeypair -v -keystore C:\path\outside\repo\voiceagent-release.jks `
  -keyalg RSA -keysize 2048 -validity 10000 -alias voiceagent
```

You will be prompted for a store password and a key password. Keep both private and do not put the
keystore file inside `android/` or any other tracked directory.

## 2. Configure the four properties

Copy `android/local.properties.example` to `android/local.properties` and set:

- `voiceagent.release.keystore` — path to the keystore above (outside the repo).
- `voiceagent.release.storePassword` — the store password.
- `voiceagent.release.keyAlias` — the key alias (for example `voiceagent`).
- `voiceagent.release.keyPassword` — the key password.

Use forward slashes or doubled backslashes in Windows paths. `android/local.properties` is
gitignored; the `.example` file is safe to commit. A clean checkout has no `local.properties`, so
release builds stay unsigned until you configure these values.

## 3. Build the signed APK

```powershell
.\gradlew.bat :app:assembleRelease
```

On macOS/Linux use `./gradlew :app:assembleRelease`. The signed APK is written to
`android/app/build/outputs/apk/release/app-release.apk`.

## 4. Verify the signature

Use `apksigner` from the Android SDK build-tools:

```powershell
apksigner verify --print-certs android/app/build/outputs/apk/release/app-release.apk
```

Confirm the printed certificate matches the one you generated in step 1.

## 5. Build and verify a signed AAB (optional, for publishing)

```powershell
.\gradlew.bat :app:bundleRelease
```

The bundle is written to `android/app/build/outputs/bundle/release/app-release.aab`. `apksigner`
only verifies APKs, so verify the bundle with `jarsigner` from the JDK:

```powershell
jarsigner -verify -verbose -certs android/app/build/outputs/bundle/release/app-release.aab
```

Confirm the certificate fingerprint printed for the bundle matches the APK from step 4. An AAB has
no root `AndroidManifest.xml`, which is why `apksigner` rejects it.

## Notes

- The local key is **for development only**. Do not distribute an APK signed with it and do not
  reuse it as a production signing key.
- A release APK signed with your local key has a **different signature than the debug build**.
  Android treats them as different apps: the debug build cannot be updated in place by the signed
  release (and vice versa) without uninstalling first, and shared signature-only permissions will
  not carry over.
- `jarsigner` confirms the bundle's JAR signature and certificate; it does not enroll the app in
  Play App Signing. Publishing still requires a production keystore (and, if applicable, a separate
  upload key).
