# Windows installer

The download-page setup.exe is a branded window, not the Windows Installer wizard. Microsoft Store builds stay on MSIX (`scripts/make-msix.ps1`). The `.msi` is still built so copies from 2.6.x and 2.7.0 can update themselves, and for winget.

## What you see

- Run `Comfyplay-<version>-setup.exe`: one card with the logo, the install folder, and ticks for the desktop shortcut, Start menu shortcut, and opening video files. **Install** and **Close**. No Next pages.
- The ticks start from what's already installed. The folder starts as the current install location, or `%LOCALAPPDATA%\Comfyplay`.
- A launch update runs the same exe with `--silent --dir <current folder>`. The card stays up and shows copy progress, then the app starts again.
- `/quiet` is the same unattended install (what 2.7.1–2.7.3 would pass).
- Settings in `%APPDATA%\Comfyplay` are left as they are.
- Comfyplay uses its own MSI UpgradeCode (`533f475e-1807-4adc-9378-9c63e2a1ba15`), install folder, shortcuts and uninstall entry, so it installs beside YarmiplayTV 3.7.25. An older Comfyplay MSI is removed first, then the files are copied into its folder. YarmiplayTV's MSI (UpgradeCode `6F0C2B1E-4E59-4C1B-9B7E-2D1A5C3F8E41`) is left alone.
- Opening video files stays off unless the user ticks that box, so a fresh install does not take over YarmiplayTV's file associations.

## How it's built

`packageSetupExe` compiles `SetupStub.cs` and appends the app image. The stub extracts it and runs `Comfyplay.exe --setup`. `version.json` keeps `file` on the `.msi` and adds `setup` for the exe, which 2.7.4 and later download on launch.
