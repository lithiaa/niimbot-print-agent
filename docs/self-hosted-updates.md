# Self-hosted Android updates

Releases are stored by the POS legacy backend (`https://api-ijm.lithiaproject.site`). The old `update.lithiaproject.site` server is shut down.

| Method | Endpoint | Access |
|---|---|---|
| `POST` | `/api/app-updates/releases` | POS admin only (`Authorization: Bearer <token>`, role `admin`) |
| `GET` | `/api/app-updates/latest.json` | Public. Latest release manifest, `Cache-Control: no-store`. `404` when nothing is published |
| `GET` | `/api/app-updates/releases/{versionCode}/app-release.apk` | Public. The APK, immutable, supports `Range` |

The app reads `https://api-ijm.lithiaproject.site/api/app-updates/latest.json` on start and from **Pengaturan → Pembaruan Aplikasi → Periksa Pembaruan**. A `404` means no release is published yet; it is not shown as an error. The update requests never send the POS token.

## Manifest contract

The server fills every field: `versionCode` and `versionName` from the APK, `sha256` and `sizeBytes` from the uploaded file, `apkUrl` from `versionCode`, and `minimumVersionCode`, `required`, `releaseNotes` from the upload form.

```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "minimumVersionCode": 1,
  "required": false,
  "apkUrl": "https://api-ijm.lithiaproject.site/api/app-updates/releases/2/app-release.apk",
  "sha256": "64 hexadecimal characters",
  "sizeBytes": 14439917,
  "releaseNotes": "Perubahan pertama\nPerubahan kedua"
}
```

`releaseNotes` is one text with one change per line (an array, as older manifests used, is also accepted). Leading `-`, `*` or `•` markers are removed and the app shows each line as a bullet.

The client rejects metadata unless:

- `versionCode`, `minimumVersionCode`, and `sizeBytes` are positive;
- `minimumVersionCode` is not greater than `versionCode`;
- `sha256` contains exactly 64 hexadecimal characters;
- `apkUrl` is exactly `https://api-ijm.lithiaproject.site/api/app-updates/releases/{versionCode}/app-release.apk`, with no query or fragment.

The app downloads `apkUrl` and, before offering installation, checks the size, the SHA-256, the package name, that `versionCode` matches and is higher than the installed one, and that the APK is signed by the same certificate as the installed app. `required: true`, or an installed version below `minimumVersionCode`, removes the postpone button. Android's installer still asks the user to confirm; nothing installs silently.

## Signing key

Release builds are signed with the production key outside the repository:

- `~/.lithia-signing/lithia-label-printer-release.jks` (PKCS12, alias `lithia-label-printer`)
- `~/.lithia-signing/signing.properties` with `storeFile`, `storePassword`, `keyAlias`, `keyPassword`

`app/build.gradle.kts` loads that file (or the path in `LITHIA_SIGNING_PROPERTIES`). Without it, `assembleRelease` produces an unsigned APK, which the publish script refuses.

Certificate SHA-256: `55d6686ec0895715b583a405fbc46860d23604ff0a54e2754cc275893ac16e24`

**Back up both files somewhere offline (for example an encrypted USB drive and a password manager).** Android accepts an update only if it is signed with the same certificate as the installed app, and the server locks the package and certificate of the first release: it refuses every later APK signed with another key, and the lock cannot be changed through the API. If the key or its password is lost, installed tablets can never be updated again.

Never commit the keystore or `signing.properties` (both are in `.gitignore`), and never send them to the server.

## Publishing a release

1. Increase `versionCode` (and `versionName`) in `app/build.gradle.kts`. It must be higher than the `versionCode` in the current `latest.json`; one `versionCode` can be uploaded only once.
2. On Windows, put the release notes in `tools/release/notes.txt` (one per line) and double-click `tools/release/publish-update.cmd`. Or, from Git Bash (not PowerShell or CMD) in the repository root, try a dry run, then publish:

   ```bash
   tools/release/publish-update.sh --dry-run --notes "Perubahan pertama" --notes "Perubahan kedua"
   tools/release/publish-update.sh --notes "Perubahan pertama" --notes "Perubahan kedua"
   ```

   Options: `--notes-file FILE` (one note per line), `--required` (no postpone button), `--min-version N`.

3. The script asks for a POS admin username and password (the password is hidden). Alternatively set `POS_ADMIN_USERNAME` and `POS_ADMIN_PASSWORD` in the shell first. The password and token are never written to disk, printed, or put on a command line.

The script checks `latest.json` first, builds the release APK, verifies its signature, package and `versionCode` with `apksigner` and `aapt2`, refuses APKs above 95 MiB, logs in, uploads, and finally downloads the public `latest.json` and APK to compare version, SHA-256 and size. A dropped connection or gateway error during the upload is retried, up to 5 attempts; before each retry it checks whether the server already has this APK. The output is also saved to `app/build/update-release/publish.log`, without the password or token.

| Upload status | Meaning | What to do |
|---|---|---|
| `201` | Published; the body is the new `latest.json` | Nothing |
| `401` / `403` | Missing or wrong token, or the user is not an admin | Use a POS admin account |
| `409` "versionCode … harus lebih tinggi" | `versionCode` is not higher than the last release | Raise `versionCode`, build again |
| `409` "Package harus …" | Package differs from the first release | Keep `applicationId` `com.niimbot.printagent` |
| `409` "Sertifikat tanda tangan berbeda…" | Signed with a different key | Sign with the production key above |
| `413` | APK larger than 95 MiB | Make the APK smaller |
| `422` | Not a valid signed APK, or a wrong form field | Check the file and form values |

Finally test on a device that has the previous version installed: it must find the update, download it, and install it as an upgrade, not as a new installation.

## Signing transition

Builds before versionCode 2 were debug-signed. A debug-signed installation cannot be upgraded by the production-signed APK, so each tablet needs a one-time change:

1. Note the POS login and settings, because local data (login, print history, activity log, printer pairing, label settings) is removed.
2. Uninstall the old app.
3. Install the production APK, for example by opening `https://api-ijm.lithiaproject.site/api/app-updates/releases/2/app-release.apk` in the tablet browser.
4. Log in to POS again and pair the printer again.

Every later version installs over the top through **Pengaturan → Pembaruan Aplikasi** without losing data.
