# Bundled UI fonts

The app's interface uses two open fonts, both under the SIL Open Font License 1.1 (full texts next to this file).
They are bundled unmodified as variable fonts so the UI looks the same on every device.

| Font | Used for | Source | License |
|---|---|---|---|
| Inter (variable, opsz+wght) | interface text | https://github.com/google/fonts/tree/main/ofl/inter (upstream: https://github.com/rsms/inter) | `OFL-Inter.txt` |
| JetBrains Mono (variable, wght) | code, terminal chrome, numbers | https://github.com/google/fonts/tree/main/ofl/jetbrainsmono (upstream: https://github.com/JetBrains/JetBrainsMono) | `OFL-JetBrainsMono.txt` |

They are copied to `app/src/main/res/font/` as `inter.ttf` and `jetbrains_mono.ttf`.
The terminal view itself uses MesloLGS NF (downloaded at install time for Powerlevel10k), not these.
