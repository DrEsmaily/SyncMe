# Android release process

Official APKs are distributed through this repository's [Releases](https://github.com/DrEsmaily/SyncMe/releases) after verification. [Actions](https://github.com/DrEsmaily/SyncMe/actions) artifacts are build outputs and are not an official update channel. Never advertise unsigned output as installable.

## Prepare

- Cut a short-lived `release/<version>` branch from `main`; keep it focused on stabilization. Test the candidate before proposing a PR into `main`. After approval and squash merge, build the exact selected `main` commit for publication.
- Record version name, build number, APK version code, ABI, source commit, and the previous supported release.
- Verify the relevant unit tests, Android lint, and the exact release build variant. Record the results, as well as manual checks for affected functionality.

## Sign and validate

- Use the approved production signing identity. No release keys in source, issue attachments, logs, or ordinary pull-request CI. Key changes require an explicit compatibility plan.
- Verify package name, ABI, version ordering, certificate identity, and SHA-256 from the final signed APK.
- Test an in-place upgrade from an installed release with the same signing certificate. Check login/session continuity, encrypted conversation access, and update download behavior. If Android rejects an older signing identity, document that incompatibility, verify a clean installation, provide recovery guidance, and do not send the APK to that older update channel.

## Publish and verify

- Create a versioned release for the exact source commit with release notes, APK, exact build source and checksums. Verify that downloads resolve and match the final checksum before announcing.
- Change the in-app update channel only after a staged verification. If a rollout fails, pause distribution and revert the affected change through a PR. For existing affected installs, build a forward fix with the same application ID and approved signing identity, and a higher Android versionCode. Keep published tags and assets intact.

## Maintainer signing boundary

Build the exact approved commit in the canonical repository. The release-candidate
workflow checks the package ID, version, ABI, and absence of an APK signature.
The artifact records its source commit, run ID and file checksum. It is not a
release asset. Verify the run and its checksum before signing.

Sign on an owner-controlled machine outside GitHub Actions with
`tools/release/sign-syncme-apk.sh` and an independently recorded SHA-256 for the
dedicated release certificate. This script rejects the previous shared debug
certificate and checks the signature, ZIP alignment, content metadata and ABI
before writing release assets. Keep the keystore and recovery material in
separate protected backups; do not commit them or upload them to Actions.

Upload a draft release with the APK and `SHA256SUMS`. Record the certificate fingerprint and source provenance in the release notes; retain `SIGNER.txt` and `APK-METADATA.txt` as verification records. Verify the draft downloads and install the downloaded APK
on a supported device before publishing. Record an explicit clean-install vs
in-place upgrade result and any migration restrictions in the release notes.
