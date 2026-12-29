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
enforces RFC 6125 hostname verification in `rustls`. Release builds strictly
trust system WebPKI CAs (`network_security_config.xml` `<base-config>` and
`TrustManagerFactory.init(null)` inside `CertificateVerifier`); user-installed
OS certificates are permitted only under `<debug-overrides>` in debuggable
builds. Unauthenticated LAN cleartext suffixes are disabled. To prevent
unbounded blocking HTTP fetches on restricted networks and JNI threads, online
OCSP and CRL network lookups are intentionally disabled; stapled OCSP responses
provided during the TLS handshake are evaluated offline when an issuer chain is
present.

Users connecting to self-hosted Matrix homeservers may optionally enable
**Custom Root CA** trust inside SyncMe (`CustomCaStore`). This feature is off
by default and never trusts Android user-installed OS certificates. Imported
certificates must pass strict X.509v3 CA validation (rejecting private keys,
non-CA leaf certificates, CA certificates whose `KeyUsage` omits `keyCertSign`,
expired or not-yet-valid certificates, weak RSA `<2048` / ECDSA `<224` / MD5 /
SHA-1 cryptography, oversized inputs, invalid self-signatures, and intermediate
CAs whose signature fails against a matching issuer in the bundle or store).
Accepted DER files are persisted atomically in app-private internal storage with
owner-only (`0600`) permissions, excluded from Android backups, and re-verified
by SHA-256 digest on load. Disabling custom trust, removing a certificate, or
passing a saved anchor's expiry timestamp at runtime immediately rebuilds the
in-memory trust snapshot and calls `connectionPool.evictAll()` to close active
keep-alive TLS sockets without restarting the app. Certificate expiry across the
full chain, `serverAuth` EKU, and hostname verification remain strictly
enforced, and official GitHub Release update checks remain isolated on system
WebPKI CAs plus pinned APK signing certificates.

## Additional application hardening

- **Incoming shares and media:** Provider-supplied filenames are sanitized and
  written inside isolated per-upload directories under `cacheDir/uploads/`,
  self-app internal URIs are rejected outside `/cache/temp/media/`, and
  post-share deletions are scoped strictly to `/cache/temp/media/`.
- **In-app updater:** Download URLs enforce strict HTTPS authority/path matching
  without percent-encoded traversal, custom CA TLS applies only to explicitly
  configured self-hosted update hosts (never GitHub/CDN hosts), completed
  downloads are staged into `0600` internal storage before SHA-256/package/signer
  verification, and official release builds pin the production signing
  certificate SHA-256.
- **Calls WebView:** Element Call WebViews disable file/content access, scope
  local assets strictly to `element-call/`, block main-frame navigation outside
  the trusted HTTPS call origin, enforce origin checks on camera/mic permissions
  and widget bridge messages, and serialize `postMessage` payloads safely.
- **Privacy, logging, and lock screen:** Upstream third-party bug-report
  endpoints are disabled by default; OkHttp redacts `Authorization`,
  `Proxy-Authorization`, `Cookie`, and `Set-Cookie` headers and restricts body
  logging to debuggable builds; decryption diagnostics use per-install keyed
  HMAC-SHA256 fingerprints; diagnostic clipboard copies are flagged sensitive;
  and app lock enforces `FLAG_SECURE`, Class 3 strong biometrics, zeroed PIN
  buffers, and fail-closed verification once attempts reach zero.
