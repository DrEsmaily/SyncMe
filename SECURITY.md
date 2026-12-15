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
