# Box Bridge

Zero-Termux, zero-laptop Android 12–17 **MCP Server + Wireless ADB Bridge** built with **Artefact Liquid Glass** (real Kyant Backdrop AGSL lens refraction) and an embedded **Cloudflare Tunnel**.

## What It Does
- **Zero Termux / Zero Laptop**: Uses **Shizuku** (UID 2000 `shell`, paired once via Android Wireless Debugging) or optional Root (`su`) to silently install APKs, launch/stop apps, read `logcat`, dump UI XML, and send touch/key inputs.
- **Streamable HTTP MCP Server (`/mcp`)**: Runs Ktor CIO inside a persistent Android Foreground Service exposing 9 autonomous tools for Gemini (`install_apk_from_url`, `launch_app`, `force_stop_app`, `read_logcat`, `clear_logcat`, `ui_dump`, `input_action`, `device_info`, `run_shell`).
- **Embedded Cloudflare Tunnel**: Bundles `cloudflared` (`arm64-v8a`) as `libcloudflared.so` in `jniLibs` with native Android DNS resolution — supports instant zero-setup **Quick Tunnel** by default and optional permanent **Named Tunnel** tokens in Settings.
- **Artefact Liquid Glass UI**: Authentic `GlassStage` + Kyant Backdrop AGSL lens refraction, `Squircle` + `concentricRadius`, Minimal Studio Dark default (`Crystal` glass + `Minimal` wallpaper), `Outfit` + `JetBrains Mono` typography, spring motion, and rich haptics.
