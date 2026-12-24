# Self-hosted Android updates

The application checks this public, read-only manifest:

`https://update.lithiaproject.site/latest.json`

An HTTP `404` means no update has been published yet and is handled silently during the automatic startup check.

## Manifest contract

```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "minimumVersionCode": 1,
  "required": false,
  "apkUrl": "https://update.lithiaproject.site/releases/2/app-release.apk",
  "sha256": "64 lowercase or uppercase hexadecimal characters",
  "sizeBytes": 19340640,
  "releaseNotes": [
    "Ringkasan perubahan pertama",
    "Ringkasan perubahan kedua"
  ]
}
```

The client rejects metadata unless:

- `versionCode`, `minimumVersionCode`, and `sizeBytes` are positive;
- `minimumVersionCode` is not greater than `versionCode`;
- `sha256` contains exactly 64 hexadecimal characters;
- the APK URL is exactly `https://update.lithiaproject.site/releases/{versionCode}/app-release.apk` with no query or fragment.

`required: true` removes the in-app postpone action. It does not silently install an APK; Android still controls installation consent.

## Signing key

Release builds are signed with the production key outside the repository:

- `~/.lithia-signing/lithia-label-printer-release.jks` (PKCS12, alias `lithia-label-printer`)
- `~/.lithia-signing/signing.properties` with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`

`app/build.gradle.kts` loads that file (or the path in `LITHIA_SIGNING_PROPERTIES`). Without it, `assembleRelease` produces an unsigned APK, which the publish script refuses.

Certificate SHA-256: `55d6686ec0895715b583a405fbc46860d23604ff0a54e2754cc275893ac16e24`

**Back up both files somewhere offline (for example an encrypted USB drive and a password manager).** Android accepts an update only if it is signed with the same certificate as the installed app. If the key or its password is lost, installed tablets can never update again; every tablet would have to uninstall the app (losing local data) and install a build signed with a new key.

Never commit the keystore or `signing.properties` (both are in `.gitignore`), and never upload them to the update server.

## Publishing a release

`tools/release/publish-update.sh` runs the whole release order below from Git Bash:

1. Put the server's SSH settings in `~/.lithia-signing/update-server.env`:

   ```bash
   LITHIA_UPDATE_SSH=user@host
   LITHIA_UPDATE_ROOT=/var/www/lithia-updates/public
   # LITHIA_UPDATE_SSH_PORT=22
   ```

2. Increase `versionCode` (and `versionName`) in `app/build.gradle.kts`.
3. Run a dry run, then publish:

   ```bash
   tools/release/publish-update.sh --dry-run --notes "Perubahan pertama" --notes "Perubahan kedua"
   tools/release/publish-update.sh --notes "Perubahan pertama" --notes "Perubahan kedua"
   ```

   Options: `--notes-file FILE` (one note per line), `--required` (no postpone button), `--min-version N`.

The script refuses to run when the server already publishes the same or a higher `versionCode`, when the APK is unsigned, or when `releases/{versionCode}/app-release.apk` already exists on the server. It uploads the APK to a temporary name, checks its hash on the server, renames it, publishes `latest.json` last with an atomic rename, and finally downloads both public files to compare the hash and version. The built APK and manifest are kept in `app/build/update-release/{versionCode}/`.

The SSH user needs write access to the DocumentRoot only; it does not need root.

## Release order

1. Increase `versionCode` and set `versionName` in `app/build.gradle.kts`.
2. Build a production APK with the same application ID and signing certificate as the installed production version.
3. Keep the signing key, passwords, tokens, source, and debug artifacts outside the public DocumentRoot and Git.
4. Upload the APK first to `/var/www/lithia-updates/public/releases/{versionCode}/app-release.apk`. Never overwrite an existing version URL.
5. Calculate SHA-256 and the exact byte length from the uploaded APK.
6. Create and validate `latest.json` outside the DocumentRoot.
7. Publish `latest.json` last using a temporary file and atomic rename.
8. From another device, verify the public APK size/hash and perform a real upgrade test.

Use `Cache-Control: no-store` for `latest.json`. Use `Cache-Control: public, max-age=31536000, immutable` for versioned APKs.

## Signing transition

Builds before versionCode 2 were debug-signed. A debug-signed installation cannot be upgraded by the production-signed APK, so each tablet needs a one-time change:

1. Note the POS login and settings, because local data (login, print history, activity log, printer pairing, label settings) is removed.
2. Uninstall the old app.
3. Install the production APK, for example by opening `https://update.lithiaproject.site/releases/2/app-release.apk` in the tablet browser.
4. Log in to POS again and pair the printer again.

Every later version installs over the top through **Pengaturan → Pembaruan Aplikasi** without losing data.
