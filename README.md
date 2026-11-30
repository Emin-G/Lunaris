# Lunaris

**Run Windows desktop apps on Android**, with the grace of moonlight through the window.

Lunaris is not a thin launcher. It rebuilds the boundary between Wine and Android (display, input, audio, files, browser) so the small bugs of existing tools go away.

First targets: **MikuMikuDance** and **Synthesizer V Studio 2**.

## Stack

- ARM64 Wine/Proton with FEX-Emu as the ARM64EC/WoW64 translation module
- DXVK / VKD3D-Proton on Turnip (Adreno) or the system Vulkan driver
- Built-in Wayland compositor drawing straight to an Android `SurfaceView`
- Native bridges for IME, clipboard, audio (PulseAudio / AAudio), URLs and video encoding
- Declarative JSON recipes for each supported program

## AI-assisted development

Lunaris is developed with the help of AI (Claude by Anthropic). Every change is reviewed and tested on real devices by the maintainer.

## License

Copyright (C) 2026 Emin-G

Lunaris is licensed under the [GNU General Public License v3.0 or later](LICENSE).
Third-party components keep their own licenses; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Disclaimer

Lunaris is an unofficial project and is not affiliated with, endorsed by, or sponsored by Crypton Future Media, Dreamtonics, the author of MikuMikuDance, Microsoft, or Valve. Lunaris does not distribute any of the supported programs; you must obtain them from their official sources.
