# Security policy

Report suspected vulnerabilities privately through this repository's
[security reporting page](https://github.com/DrEsmaily/SyncMe/security/advisories/new)
or by email to `contact@DrEsmaily.com`.
Never post exploit details, logs containing private information, or secrets in a public issue.

Include the app version and build code, Android version, affected feature,
and enough context for maintainers to assess the issue. Remove access tokens,
message contents, and personal details before sharing logs.

Supported releases are the newest signed production release and any version
explicitly listed as still supported in its release notes. Actions artifacts
and development builds are not supported releases.

## TLS certificate verification

SyncMe validates server certificates against Android's platform trust store and
enforces RFC 6125 hostname verification in `rustls`. To prevent unbounded
blocking HTTP fetches on restricted networks and JNI threads, online OCSP and
CRL network lookups are intentionally disabled; stapled OCSP responses provided
during the TLS handshake are evaluated offline when an issuer chain is present.

Users connecting to self-hosted Matrix homeservers may optionally enable
**Custom Root CA** trust inside SyncMe (`CustomCaStore`). This feature is off
by default and never trusts Android user-installed OS certificates. Imported
certificates must pass strict X.509v3 CA validation (rejecting private keys,
non-CA leaf certificates, CA certificates whose `KeyUsage` omits `keyCertSign`,
expired or not-yet-valid certificates, weak RSA `<2048` / ECDSA `<224` / MD5 /
SHA-1 cryptography, oversized inputs, and invalid self-signatures). Accepted DER
files are persisted atomically in app-private internal storage with owner-only
(`0600`) permissions, excluded from Android backups, and re-verified by SHA-256
digest on load. Disabling custom trust or removing a certificate immediately
rebuilds the in-memory trust snapshot and calls `connectionPool.evictAll()` to
close active keep-alive TLS sockets without restarting the app. Certificate
expiry, `serverAuth` EKU, and hostname verification remain strictly enforced,
and official GitHub Release update checks remain isolated on system WebPKI CAs
plus pinned APK signing certificates.
