# Rust accesses these names and members through JNI, including private result fields.
-keepclassmembers class org.rustls.platformverifier.CertificateVerifier {
    private static org.rustls.platformverifier.VerificationResult verifyCertificateChain(android.content.Context, java.lang.String, java.lang.String, java.lang.String[], byte[], long, byte[][]);
}
-keep class org.rustls.platformverifier.CertificateVerifier
-keep class org.rustls.platformverifier.VerificationResult { *; }
-keep class org.rustls.platformverifier.StatusCode { *; }

# Android X509TrustManagerExtensions resolves the 3-argument hostname-aware method reflectively.
-keepclassmembers class org.rustls.platformverifier.CompositeX509TrustManager {
    public java.util.List checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String);
}
-keepclassmembers class org.rustls.platformverifier.PlatformX509TrustManagerAdapter {
    public java.util.List checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String);
}
