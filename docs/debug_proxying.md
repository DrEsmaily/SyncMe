# Setup a debug mitm proxy to inspect all the app's network traffic

1) Install mitmproxy: `brew install mitmproxy`.
    1) Launch `mitmweb` from a terminal. It will pop up mitmproxy's web interface in a web browser.
1) Configure Android Emulator.
    1) Launch your android emulator.
    1) Open its settings page and go to Settings -> Proxy (nb this tab isn't visible when running the emu inside the Android Studio window, you need to set it so it runs in its own window).
    1) Disable "Use Android Studio HTTP proxy settings" and pick "Manual proxy configuration".
    1) Set `127.0.0.1` as "Host name" and `8080` as "Port number".
    1) Click "Apply" and verify that "Proxy status" is "Success" and close the settings window.
       <img width="932" alt="Screenshot 2023-10-04 at 14 48 47" src="https://github.com/element-hq/element-x-android/assets/1273124/bf99a053-20b0-42a4-91d3-9602f709f684">
    1) Alternatively, set the proxy on the device itself, which the app honours through `DefaultProxyProvider`, and which also works on a physical device:
       ```
       adb shell settings put global http_proxy 10.0.2.2:8080
       ```
       Use `adb shell settings delete global http_proxy` to remove it afterwards. On a physical device, replace `10.0.2.2` with the address of the machine running mitmproxy.
1) Install the mitmproxy CA cert:
    1) **Recommended (works on both `debug` and `release` builds without touching OS trust):** import mitmproxy's public CA certificate (`mitmproxy-ca-cert.pem`) inside SyncMe via **Settings → Custom Root CA** (or **Private server certificate (Custom CA)** before sign-in), and toggle it off or remove it immediately after debugging.
    1) **Debug-build alternative (`debug-overrides` only):** install the CA cert into Android's user store (`mitm.it`). SyncMe's `network_security_config.xml` trusts user-installed OS CAs **only** in debuggable builds (`<debug-overrides>`); production release builds strictly ignore OS user CAs.
1) Build and run the SyncMe debug variant (`./gradlew :app:assembleGplayDebug`). Do **not** commit `.disableSslVerification()` or add `<certificates src="user" />` to `<base-config>`.
1) Inspect traffic in mitmproxy's web interface, and remove the proxy setting and test CA when finished.
   <img width="1110" alt="Screenshot 2023-10-04 at 14 50 03" src="https://github.com/element-hq/element-x-android/assets/1273124/5d039efd-448d-426c-a384-dbbceb9f33ac">
